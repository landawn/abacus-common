package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.lang.ProcessBuilder.Redirect;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;

/**
 * Tests for {@link InternalUtil} — its members are deprecated/internal, but the helpers are
 * still exercised across the framework, so we cover the contracts here.
 */
@SuppressWarnings("deprecation")
public class InternalUtilTest extends TestBase {

    @Test
    public void countAppliesTheSkipAndLimitBeforeCheckingForOverflow() {
        final long max = Long.MAX_VALUE;
        final BigInteger aboveMax = BigInteger.ONE.shiftLeft(63);
        assertEquals(0, InternalUtil.countAfterSkipping(BigInteger.TEN, max, max));
        assertEquals(4, InternalUtil.countAfterSkipping(BigInteger.TEN, 1, 4));
        assertEquals(max, InternalUtil.countAfterSkipping(aboveMax, 1, max));
        assertEquals(1, InternalUtil.countAfterSkipping(aboveMax, max, max));
        assertEquals(5, InternalUtil.countAfterSkipping(aboveMax.shiftLeft(1), max, 5));
        assertThrows(ArithmeticException.class, () -> InternalUtil.countAfterSkipping(aboveMax.shiftLeft(1), max, max));
    }

    @Test
    public void checkedPrintDestinationsRespectOwnershipAndReportCloseErrors() throws IOException {
        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream() {
            @Override
            public void close() throws IOException {
                throw new IOException("failed to close bytes");
            }
        };
        final java.io.StringWriter chars = new java.io.StringWriter() {
            @Override
            public void close() throws IOException {
                throw new IOException("failed to close text");
            }
        };
        assertSame(bytes, InternalUtil.checkedOutput(bytes, true));
        assertSame(chars, InternalUtil.checkedOutput(chars, false));

        final PrintStream stream = new PrintStream(bytes, false, StandardCharsets.UTF_8);
        final PrintWriter writer = new PrintWriter(chars);
        try (OutputStream borrowedStream = InternalUtil.checkedOutput(stream);
             Writer borrowedWriter = InternalUtil.checkedOutput(writer)) {
            borrowedStream.write('a');
            borrowedWriter.write('a');
            borrowedStream.flush();
            borrowedWriter.flush();
        }

        final OutputStream ownedStream = InternalUtil.checkedOutput(stream, true);
        final Writer ownedWriter = InternalUtil.checkedOutput(writer, true);
        ownedStream.write('b');
        ownedWriter.write('b');
        assertEquals("ab", bytes.toString(StandardCharsets.UTF_8));
        assertEquals("ab", chars.toString());
        assertThrows(UncheckedIOException.class, ownedStream::close);
        assertThrows(UncheckedIOException.class, ownedWriter::close);
    }

    @Test
    public void concatSourcesSnapshotWithoutOpeningOrExpandingTheInputs() {
        final List<String> inputs = new ArrayList<>(List.of("a", "a", "b"));
        final InternalUtil.ConcatSources<String> snapshot = new InternalUtil.ConcatSources<>(inputs);
        inputs.clear();
        assertEquals(List.of("a", "a", "b"), snapshot);
        assertFalse(snapshot.hasRepetitions());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.set(0, "c"));
        assertEquals("a", snapshot.take());
        assertNull(snapshot.get(0));
        assertEquals("a", snapshot.take());
        assertEquals("b", snapshot.take());
        assertFalse(snapshot.hasInput());
        assertThrows(java.util.NoSuchElementException.class, snapshot::take);

        final InternalUtil.ConcatSources<String> repeated = new InternalUtil.ConcatSources<>(
                ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "b")));
        assertEquals(1, repeated.size());
        assertTrue(repeated.hasRepetitions());
        assertEquals(Integer.MAX_VALUE, repeated.outstanding(0));
        assertEquals("b", repeated.take());
        assertEquals(Integer.MAX_VALUE - 1, repeated.outstanding(0));
        assertTrue(repeated.hasInput());

        assertFalse(new InternalUtil.ConcatSources<>(Collections.nCopies(0, "empty")).hasInput());
        assertFalse(new InternalUtil.ConcatSources<>(Collections.nCopies(Integer.MAX_VALUE, null)).hasInput());
        assertThrows(NullPointerException.class, () -> new InternalUtil.ConcatSources<>(null));
        // A subclass may change traversal and must be snapshotted through its public collection contract.
        assertEquals(2, new InternalUtil.ConcatSources<>(new ImmutableCollection<>(Collections.nCopies(2, "a")) {
        }).size());
    }

    @Test
    public void releasingPartOfARepeatedInputDoesNotChangeTheNextRun() {
        final Multiset<String> inputs = new Multiset<>(java.util.LinkedHashMap.class);
        inputs.add("a", Integer.MAX_VALUE);
        inputs.add("b", 2);
        final InternalUtil.ConcatSources<String> snapshot = new InternalUtil.ConcatSources<>(inputs);
        final int active = snapshot.claimSlot();
        assertEquals("a", snapshot.releaseAll(active));
        assertNull(snapshot.releaseAll(active));
        assertEquals(0, snapshot.outstanding(active));
        assertNull(snapshot.take());
        assertEquals("b", snapshot.take());
        assertEquals("b", snapshot.take());
        assertFalse(snapshot.hasInput());
        assertNull(snapshot.releaseAll(1));
        assertThrows(IndexOutOfBoundsException.class, () -> snapshot.releaseAll(2));
    }

    @Test
    public void runSnapshotRetainsSeparateIdentityKeysAndCountsWhenTheMapShrinks() {
        final String first = new String("same");
        final String second = new String("same");
        final Multiset<String> occurrences = new Multiset<>(java.util.IdentityHashMap.class);
        occurrences.add(first, 1);
        occurrences.add(second, Integer.MAX_VALUE);
        final InternalUtil.RunSnapshot<String> runs = InternalUtil.RunSnapshot.compact(ImmutableCollection.wrap(occurrences));
        occurrences.clear();
        assertEquals(2, runs.size());
        for (int i = 0; i < runs.size(); i++) {
            assertEquals(runs.get(i) == first ? 1 : Integer.MAX_VALUE, runs.count(i));
        }

        class ShrinkingMap extends java.util.LinkedHashMap<String, MutableInt> {
            boolean armed;

            @Override
            public java.util.Set<java.util.Map.Entry<String, MutableInt>> entrySet() {
                if (armed) {
                    armed = false;
                    remove("removed");
                }
                return super.entrySet();
            }
        }
        final ShrinkingMap backing = new ShrinkingMap();
        final Multiset<String> mutable = new Multiset<>(backing);
        mutable.add(first, 3);
        mutable.add("removed");
        backing.armed = true;
        final InternalUtil.ConcatSources<String> snapshot = new InternalUtil.ConcatSources<>(mutable);
        assertEquals(1, snapshot.size());
        assertEquals(3, snapshot.outstanding(0));
        assertSame(first, snapshot.take());
        assertSame(first, snapshot.take());
        assertSame(first, snapshot.take());
        assertFalse(snapshot.hasInput());
    }

    @Test
    public void concatSourcesHoldEachRunUntilAllNestedClaimsAreReleased() {
        final Multiset<String> inputs = new Multiset<>(java.util.LinkedHashMap.class);
        inputs.add("a", 3);
        inputs.add(null, 2);
        inputs.add("b");
        final InternalUtil.ConcatSources<String> snapshot = new InternalUtil.ConcatSources<>(ImmutableCollection.wrap(inputs));
        inputs.clear();

        assertEquals(3, snapshot.size());
        assertTrue(snapshot.hasRepetitions());
        final int outer = snapshot.claimSlot();
        assertEquals(0, outer);
        assertEquals(3, snapshot.outstanding(outer));
        assertEquals("a", snapshot.take());
        assertEquals(2, snapshot.outstanding(outer));
        assertEquals("a", snapshot.take());
        assertEquals(1, snapshot.outstanding(outer));
        assertEquals(0, snapshot.outstanding(1));
        assertNull(snapshot.take());
        assertEquals("b", snapshot.take());
        assertFalse(snapshot.hasInput());
        assertEquals("a", snapshot.get(outer));
        snapshot.release(outer);
        assertEquals(0, snapshot.outstanding(outer));
        assertNull(snapshot.get(outer));
        assertThrows(java.util.NoSuchElementException.class, snapshot::claimSlot);
    }

    @Test
    public void symmetricDifferenceBuffersRunsThroughPlainImmutableViews() {
        final String value = new String("kept");
        final Multiset<String> multiset = new Multiset<>();
        multiset.add(value, 4096);

        for (final ImmutableCollection<String> right : List.of(ImmutableCollection.wrap(Collections.nCopies(4096, value)),
                ImmutableCollection.wrap(multiset))) {
            final InternalUtil.SymmetricDifferenceIterator<String, RuntimeException> cursor = new InternalUtil.SymmetricDifferenceIterator<>(
                    Throwables.Iterator.of(new String("kept")), right, new Multiset<>(right), () -> false);
            assertTrue(cursor.hasNext());
            assertEquals(4094, cursor.skipBuffered(4094));
            assertSame(value, cursor.next());
            assertEquals(0, cursor.count());
        }
    }

    @Test
    public void topCandidatesMatchPriorityQueueComparisonOrderAndObjectIdentity() {
        record Item(int id, int rank) {
        }
        record Box(Item value) {
        }

        final Comparator<Item> order = Comparator.nullsFirst((a, b) -> a.rank() == b.rank() ? 0 : a.rank() < b.rank() ? Integer.MIN_VALUE : Integer.MAX_VALUE);
        for (final int limit : new int[] { 1, 3, 7, 16, 31, Integer.MAX_VALUE }) {
            final List<Item> expectedCalls = new ArrayList<>();
            final List<Item> actualCalls = new ArrayList<>();
            final Comparator<Item> expectedOrder = (a, b) -> {
                expectedCalls.add(a);
                expectedCalls.add(b);
                return order.compare(a, b);
            };
            final PriorityQueue<Box> expected = new PriorityQueue<>((a, b) -> expectedOrder.compare(a.value(), b.value()));
            final Comparator<Item> actualOrder = (a, b) -> {
                actualCalls.add(a);
                actualCalls.add(b);
                return order.compare(a, b);
            };
            final InternalUtil.TopCandidates<Item> selected = new InternalUtil.TopCandidates<>(limit, actualOrder);

            for (int i = 0; i < 128; i++) {
                final Item value = i % 23 == 0 ? null : new Item(i, (i * 17 + i / 5) % 29);
                if (expected.size() < limit) {
                    expected.offer(new Box(value));
                } else if (expectedOrder.compare(value, expected.peek().value()) > 0) {
                    expected.poll();
                    expected.offer(new Box(value));
                }
                if (selected.size() < limit || actualOrder.compare(value, selected.get(0)) > 0) {
                    selected.addSelected(value);
                }
            }

            assertEquals(expectedCalls, actualCalls);
            assertEquals(expected.size(), selected.size());
            int i = 0;
            for (final Box box : expected) {
                assertSame(box.value(), selected.get(i++));
            }

            final Object[] transferred = selected.takeArray();
            assertEquals(expected.size(), transferred.length);
            assertEquals(0, selected.size());
            assertThrows(IndexOutOfBoundsException.class, () -> selected.get(0));
            final Item fresh = new Item(-1, -1);
            selected.addSelected(fresh);
            assertSame(fresh, selected.get(0));
            i = 0;
            for (final Box box : expected) {
                assertSame(box.value(), transferred[i++]);
            }
        }
    }

    @Test
    public void closeWaitRequiresAnOwnerThatCanFinishIt() {
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.newCloseWait(null, false));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.newCloseWait(null, true));
    }

    @Test
    public void testErrorMessages() {
        assertNotNull(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        assertTrue(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX.contains("does not exist"));

        assertNotNull(InternalUtil.ERROR_MSG_FOR_NULL_ELEMENT_EX);
        assertTrue(InternalUtil.ERROR_MSG_FOR_NULL_ELEMENT_EX.contains("null"));
    }

    @Test
    public void testPoolSizeWithinDocumentedBounds() {
        // Documented range: [1000, 8192]
        assertTrue(InternalUtil.POOL_SIZE >= 1000, "POOL_SIZE must be >= 1000");
        assertTrue(InternalUtil.POOL_SIZE <= 8192, "POOL_SIZE must be <= 8192");
    }

    @Test
    public void testGetCharsForReadOnly_NormalString() {
        char[] chars = InternalUtil.getCharsForReadOnly("Hello");
        assertEquals(5, chars.length);
        assertEquals('H', chars[0]);
        assertEquals('o', chars[4]);
    }

    @Test
    public void testGetCharsForReadOnly_EmptyString() {
        char[] chars = InternalUtil.getCharsForReadOnly("");
        assertSame(CommonUtil.EMPTY_CHAR_ARRAY, chars);
    }

    @Test
    public void testGetCharsForReadOnly_NullString() {
        char[] chars = InternalUtil.getCharsForReadOnly(null);
        assertSame(CommonUtil.EMPTY_CHAR_ARRAY, chars);
    }

    @Test
    public void testGetCharsForReadOnly_UnicodeString() {
        char[] chars = InternalUtil.getCharsForReadOnly("éà");
        assertEquals(2, chars.length);
        assertEquals('é', chars[0]);
    }

    /**
     * The static initializer must leave {@code isListElementDataFieldGettable} agreeing with whether
     * {@code ArrayList.elementData} is actually readable.
     *
     * <p>This JVM can only ever exercise one of the two branches: the Surefire {@code argLine} in {@code pom.xml}
     * opens {@code java.lang}, {@code java.lang.reflect}, {@code java.io}, {@code java.nio} and
     * {@code sun.nio.ch}, but NOT {@code java.util}, so {@code setAccessible} is refused here and the flag is
     * legitimately {@code false} - the JDK 16 default. Both branches are therefore covered by launching a child
     * JVM twice, once without {@code --add-opens java.base/java.util} and once with it.
     */
    @Test
    public void testListElementDataFieldFlagAgreesWithActualAccessibility() throws Exception {
        Path dir = Files.createTempDirectory("abacus-internalutil-probe");
        Path src = dir.resolve("InternalUtilFlagProbe.java");
        Files.writeString(src, String.join("\n", //
                "import java.lang.reflect.Field;", //
                "public class InternalUtilFlagProbe {", //
                "    public static void main(String[] args) throws Exception {", //
                "        Class<?> c = Class.forName(\"com.landawn.abacus.util.InternalUtil\");", //
                "        Field flag = c.getDeclaredField(\"isListElementDataFieldGettable\");", //
                "        flag.setAccessible(true);", //
                "        boolean valueBeforeAnyCall = flag.getBoolean(null);", //
                "        boolean readable;", //
                "        try {", //
                "            java.util.ArrayList.class.getDeclaredField(\"elementData\").setAccessible(true);", //
                "            readable = true;", //
                "        } catch (Throwable t) {", //
                "            readable = false;", //
                "        }", //
                "        System.out.println(\"READABLE=\" + readable + \" FLAG=\" + valueBeforeAnyCall);", //
                "    }", //
                "}"), StandardCharsets.UTF_8);

        try {
            assertEquals("READABLE=false FLAG=false", runFlagProbe(dir, src),
                    "setAccessible was refused, so the static initializer must record the field as unreadable");
            assertEquals("READABLE=true FLAG=true", runFlagProbe(dir, src, "--add-opens", "java.base/java.util=ALL-UNNAMED"),
                    "setAccessible succeeds, so the static initializer must record the field as readable");
        } finally {
            Files.deleteIfExists(src);
            Files.deleteIfExists(dir);
        }
    }

    private static String runFlagProbe(final Path dir, final Path src, final String... vmArgs) throws Exception {
        String javaExe = ProcessHandle.current().info().command().orElse(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
        // Run against exactly the classes this test is running against, keeping the child command line short.
        String classpath = new File(InternalUtil.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath();

        List<String> command = new ArrayList<>();
        command.add(javaExe);
        command.addAll(List.of(vmArgs));
        command.addAll(List.of("-cp", classpath, src.toString()));

        // Redirect to a file rather than read the pipe: waitFor has to come first for its timeout to bound a hung
        // child (with redirectErrorStream the child's stdout closes only when it exits, so readAllBytes() would
        // block forever and the timeout would never fire), and waiting first on a pipe risks the opposite
        // deadlock - a child blocked writing into a full buffer never exits.
        Path out = dir.resolve("probe-out.txt");
        Process proc = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(Redirect.to(out.toFile())).start();
        String output;
        try {
            assertTrue(proc.waitFor(120, TimeUnit.SECONDS), "probe JVM did not terminate");
            output = Files.readString(out, StandardCharsets.UTF_8);
        } finally {
            proc.destroyForcibly();
            Files.deleteIfExists(out);
        }

        String result = output.lines().filter(line -> line.startsWith("READABLE=")).findFirst().orElse(null);
        assertNotNull(result, "probe JVM produced no result. Output was:\n" + output);

        return result;
    }

    @Test
    public void testGetInternalArrayOfNull() {
        assertNull(InternalUtil.getInternalArray(null));
    }

    @Test
    public void testGetInternalArray_NonArrayListReturnsNull() {
        assertNull(InternalUtil.getInternalArray(List.of("a", "b")));
        assertNull(InternalUtil.getInternalArray(new java.util.LinkedList<>(List.of("a"))));
    }

    @Test
    public void testCalculatePoolSize_MemoryScalingAndOverflow() {
        final long unit = 256L * 1024 * 1024;
        assertEquals(1000, InternalUtil.calculatePoolSize(-1L));
        assertEquals(1000, InternalUtil.calculatePoolSize(0L));
        assertEquals(1000, InternalUtil.calculatePoolSize(unit));
        assertEquals(2000, InternalUtil.calculatePoolSize(2 * unit));
        assertEquals(8000, InternalUtil.calculatePoolSize(8 * unit));
        assertEquals(8192, InternalUtil.calculatePoolSize(9 * unit));
        assertEquals(8192, InternalUtil.calculatePoolSize(600L * 1024 * 1024 * 1024 * 1024));
        assertEquals(8192, InternalUtil.calculatePoolSize(Long.MAX_VALUE));
    }

    @Test
    public void testCreateListWithNoElements() {
        final List<String> list = InternalUtil.createList();
        assertTrue(list.isEmpty());
        assertTrue(list instanceof ArrayList);
        list.add("x");
        assertEquals(1, list.size());
    }

    @Test
    public void testCreateList_NullAndNonEmptyIndependentCopy() {
        final List<String> fromNull = InternalUtil.createList((String[]) null);
        assertTrue(fromNull.isEmpty());
        assertTrue(fromNull instanceof ArrayList);

        final String[] array = { "a", "b", "c" };
        final List<String> list = InternalUtil.createList(array);
        assertEquals(List.of("a", "b", "c"), list);
        array[0] = "mutated";
        assertEquals("a", list.get(0));
        list.add("d");
        assertEquals(4, list.size());
    }

    @Test
    public void testIsIndexReadable() {
        // Exactly ArrayList, Arrays.asList(..) and List.of(..): reading these by index equals iterating them.
        assertTrue(InternalUtil.isIndexReadable(new ArrayList<>()));
        assertTrue(InternalUtil.isIndexReadable(new ArrayList<>(List.of(1, 2))));
        assertTrue(InternalUtil.isIndexReadable(java.util.Arrays.asList()));
        assertTrue(InternalUtil.isIndexReadable(java.util.Arrays.asList(1, null)));
        assertTrue(InternalUtil.isIndexReadable(List.of()));
        assertTrue(InternalUtil.isIndexReadable(List.of(1)));
        assertTrue(InternalUtil.isIndexReadable(List.of(1, 2)));
        assertTrue(InternalUtil.isIndexReadable(List.of(1, 2, 3)));
        assertTrue(InternalUtil.isIndexReadable(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)));

        // Not a subclass: it may override iterator() or get(int).
        assertTrue(!InternalUtil.isIndexReadable(new ArrayList<Integer>() {
            private static final long serialVersionUID = 1L;
        }));

        // RandomAccess is not enough: only the iterator of a CopyOnWriteArrayList is a consistent snapshot, and a
        // wrapper around one cannot be seen through.
        final List<Integer> cow = new java.util.concurrent.CopyOnWriteArrayList<>(List.of(1, 2));
        assertTrue(!InternalUtil.isIndexReadable(cow));
        assertTrue(!InternalUtil.isIndexReadable(java.util.Collections.synchronizedList(cow)));
        assertTrue(!InternalUtil.isIndexReadable(java.util.Collections.unmodifiableList(cow)));
        assertTrue(!InternalUtil.isIndexReadable(java.util.Collections.unmodifiableList(new ArrayList<>(cow))));
        assertTrue(!InternalUtil.isIndexReadable(new java.util.Vector<>(cow)));
        assertTrue(!InternalUtil.isIndexReadable(new java.util.LinkedList<>(cow)));
        assertTrue(!InternalUtil.isIndexReadable(new ArrayList<>(cow).subList(0, 1)));
        assertTrue(!InternalUtil.isIndexReadable(java.util.Collections.emptyList()));
        assertTrue(!InternalUtil.isIndexReadable(java.util.Collections.singletonList(1)));

        assertTrue(!InternalUtil.isIndexReadable(new java.util.HashSet<>(cow)));
        assertTrue(!InternalUtil.isIndexReadable(new Object[0]));
        assertTrue(!InternalUtil.isIndexReadable("abc"));
        assertTrue(!InternalUtil.isIndexReadable(null));
    }
}
