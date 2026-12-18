package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

public class JoinerTest extends JoinerTestSupport {

    @Test
    public void multisetRangeSkipsWholeCountsAndStartsInsideAnEntry() {
        final Multiset<String> elements = new Multiset<>(java.util.LinkedHashMap.class);
        elements.setCount("first", Integer.MAX_VALUE - 1);
        elements.setCount("last", 2);
        assertEquals("first,last", Joiner.with(",").appendAll(elements, Integer.MAX_VALUE - 2, Integer.MAX_VALUE).toString());
    }

    @Test
    public void testAppendEntryObjectValueIsTrimmedAndStrippedLikeTheKey() {
        assertEquals("k=v", Joiner.with(", ").trimBeforeAppend().appendEntry(" k ", (Object) "  v  ").toString());
        assertEquals("k=v", Joiner.with(", ").stripBeforeAppend().appendEntry("\u2003k", (Object) "v\u2003").toString());
        assertEquals("k=  v  ", Joiner.with(", ").appendEntry("k", (Object) "  v  ").toString());
        assertEquals("k=N/A", Joiner.with(", ").useForNull("N/A").trimBeforeAppend().appendEntry("k", (Object) null).toString());
    }

    @Test
    public void reviewFixes20260906_appendToRejectsNullInEveryState() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").appendTo(null));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").setEmptyValue("").appendTo(null));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").append("a").appendTo(null));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(", ", "[", "]").appendTo(null));

        final StringBuilder sb = new StringBuilder("Result: ");
        Joiner.with(", ").append("a").append("b").appendTo(sb);
        assertEquals("Result: a, b", sb.toString());

        final StringBuilder empty = new StringBuilder("x");
        assertSame(empty, Joiner.with(",").appendTo(empty));
        assertEquals("x", empty.toString());

        final StringBuilder withEmptyValue = new StringBuilder();
        Joiner.with(",").setEmptyValue("<none>").appendTo(withEmptyValue);
        assertEquals("<none>", withEmptyValue.toString());
    }

    @Test
    public void testClose() {
        final Joiner skipped = Joiner.with(",").skipNulls();
        skipped.close();
        assertThrows(IllegalStateException.class, () -> skipped.appendAll(new String[0]));
        assertThrows(IllegalStateException.class, () -> skipped.append((String) null));
        assertThrows(IllegalStateException.class, () -> skipped.append((CharSequence) null));
        assertThrows(IllegalStateException.class, () -> skipped.merge(Joiner.with(",")));

        final Joiner closed = Joiner.with(",").reuseBuffer().append("a").append("b");
        closed.close();
        assertEquals("Joiner has been closed", assertThrows(IllegalStateException.class, () -> closed.append("c")).getMessage());

        final Joiner joiner = Joiner.with(",");
        joiner.close();
        joiner.close();
        assertEquals("", joiner.toString());

        final Joiner plain = Joiner.with(",").append("a").append("b");
        plain.close();
        assertEquals("a,b", plain.toString());

        final Joiner reused = Joiner.with(",").reuseBuffer().append("a");
        assertEquals("a", reused.toString());
        reused.close();
        assertEquals("a", reused.toString());
    }

    @Test
    public void testLargeDataset() {
        final String payload = "payload".repeat(1000);
        assertEquals(payload + "|" + payload, Joiner.with("|").appendAll(Arrays.asList(payload, payload)).toString());

        final Joiner joiner = Joiner.with(",");
        for (int i = 0; i < 1000; i++) {
            joiner.append(i);
        }
        final String result = joiner.toString();
        assertTrue(result.startsWith("0,1,2"));
        assertTrue(result.endsWith("997,998,999"));

        final StringBuilder largeBuilder = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            largeBuilder.append("x");
        }
        final String large = Joiner.with(",").append(largeBuilder).append("end").toString();
        assertTrue(large.startsWith("xxxx"));
        assertTrue(large.endsWith("x,end"));
    }

    @Test
    public void testLength() {
        final Joiner joiner = Joiner.with(",");
        assertEquals(0, joiner.length());
        joiner.append("hello");
        assertEquals(5, joiner.length());
        joiner.append("world");
        assertEquals(11, joiner.length());

        final Joiner wrapped = Joiner.with(",", "[", "]");
        assertEquals(2, wrapped.length());
        wrapped.append("a");
        assertEquals(3, wrapped.length());
        wrapped.append("b");
        assertEquals(5, wrapped.length());

        final Joiner afterToString = Joiner.with(",").append("test");
        afterToString.toString();
        assertEquals(4, afterToString.length());
    }

    @Test
    public void testMap() {
        assertEquals(Integer.valueOf(5), Joiner.with(",").append("a").append("b").append("c").map(String::length));
        assertEquals("HELLO,WORLD", Joiner.with(",").append("hello").append("world").map(String::toUpperCase));
        assertEquals(Integer.valueOf(0), Joiner.with(",").map(String::length));
    }

    @Test
    public void testMapIfNotEmpty() {
        assertFalse(Joiner.with(",").mapIfNotEmpty(String::length).isPresent());
        assertTrue(Joiner.with(",").mapIfNotEmpty(s -> s.length()).isEmpty());
        assertFalse(Joiner.with(",", "[", "]").mapIfNotEmpty(String::length).isPresent());

        final Joiner joiner = Joiner.with(",").append("a").append("b");
        assertTrue(joiner.mapIfNotEmpty(String::length).isPresent());
        assertEquals(Integer.valueOf(3), joiner.mapIfNotEmpty(String::length).get());

        final AtomicBoolean emptyCalled = new AtomicBoolean(false);
        assertFalse(Joiner.with(",").mapIfNotEmpty(s -> {
            emptyCalled.set(true);
            return s;
        }).isPresent());
        assertFalse(emptyCalled.get());

        final AtomicBoolean called = new AtomicBoolean(false);
        final u.Optional<String> mapped = Joiner.with(",").append("a").mapIfNotEmpty(s -> {
            called.set(true);
            return "mapped:" + s;
        });
        assertTrue(called.get());
        assertEquals("mapped:a", mapped.get());

        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").append("a").mapIfNotEmpty(null));
    }

    // merge

    @Test
    public void testMerge() {
        final Joiner joiner1 = Joiner.with(",", "[", "]").append("a").append("b");
        joiner1.merge(Joiner.with("-").append("c").append("d"));
        assertEquals("[a,b,c-d]", joiner1.toString());

        final Joiner sameConfig = Joiner.with(",", "[", "]").append("a").append("b");
        sameConfig.merge(Joiner.with(",", "[", "]").append("c").append("d"));
        assertEquals("[a,b,c,d]", sameConfig.toString());

        assertEquals("c|d", Joiner.with(", ").merge(Joiner.with("|").append("c").append("d")).toString());
    }

    // G113-01: merge bulk-copies the other Joiner's content (empty prefix, non-empty prefix, self-merge).
    @Test
    public void testMerge_bulkCopyPrefixSuffixAndOtherState() {
        // empty prefix on the other side
        final Joiner other1 = Joiner.with(";").append("b").append("c");
        assertEquals("a, b;c", Joiner.with(", ").append("a").merge(other1).toString());
        assertEquals("b;c", other1.toString());
        assertEquals(3, other1.length());
        assertEquals("b;c;d", other1.append("d").toString());

        // non-empty (multi-char) prefix and suffix on both sides
        final Joiner other2 = Joiner.with("-", "{{", "}").append("x").append("y");
        final Joiner receiver2 = Joiner.with(", ", "[", "]").append("a");
        assertEquals("[a, x-y]", receiver2.merge(other2).toString());
        assertEquals("{{x-y}", other2.toString());
        assertEquals(6, other2.length());
        assertEquals("{{x-y-z}", other2.append("z").toString());
        assertEquals("[a, x-y, q]", receiver2.append("q").toString());

        // receiver never appended to: its own prefix, then the other's content without its prefix
        assertEquals("<p|q>", Joiner.with(",", "<", ">").merge(Joiner.with("|", "(", ")").append("p").append("q")).toString());

        // other never appended to contributes nothing; other holding one empty element contributes a separator
        assertEquals("[a]", Joiner.with(", ", "[", "]").append("a").merge(Joiner.with(", ", "(", ")").setEmptyValue("E")).toString());
        assertEquals("[a, ]", Joiner.with(", ", "[", "]").append("a").merge(Joiner.with(", ", "(", ")").append("")).toString());
        assertEquals("E", Joiner.with(", ").setEmptyValue("E").merge(Joiner.with(",")).toString());

        // self-merge appends the content before the merge exactly once
        final Joiner self = Joiner.with(", ", "[", "]").append("a").append("b");
        assertEquals("[a, b, a, b]", self.merge(self).toString());
        final Joiner selfNoPrefix = Joiner.with("").append("a").append("b");
        assertEquals("abab", selfNoPrefix.merge(selfNoPrefix).toString());

        // non-Latin-1 text on either side, and a Latin-1 receiver merging a UTF-16 other (and vice versa)
        assertEquals("[a, \u4e2d-\u00e9]",
                Joiner.with(", ", "[", "]").append("a").merge(Joiner.with("-", "\u6587", "!").append("\u4e2d").append("\u00e9")).toString());
        assertEquals("\u4e2d,x-y", Joiner.with(",").append("\u4e2d").merge(Joiner.with("-", "\u00e9", "").append("x").append("y")).toString());

        // pooled (reuseBuffer) other: merged live, after its toString() and after close()
        final Joiner pooled = Joiner.with(",", "(", ")").reuseBuffer().append("m").append("n");
        assertEquals("[k, m,n]", Joiner.with(", ", "[", "]").append("k").merge(pooled).toString());
        assertEquals("(m,n)", pooled.toString());
        assertEquals("[k, m,n]", Joiner.with(", ", "[", "]").append("k").merge(pooled).toString());
        final Joiner closed = Joiner.with(",", "((", ")").reuseBuffer().append("c1").append("c2");
        closed.close();
        assertEquals("[k, c1,c2]", Joiner.with(", ", "[", "]").append("k").merge(closed).toString());

        // large content keeps every character in order
        final Joiner big = Joiner.with(",", "#", "$");
        final StringBuilder expected = new StringBuilder("head");

        for (int i = 0; i < 5000; i++) {
            big.append(i);
            expected.append(',').append(i);
        }

        assertEquals(expected.toString(), Joiner.with(",").append("head").merge(big).toString());
        assertEquals("#" + expected.substring(5) + "$", big.toString());
    }

    @Test
    public void testMerge_EdgeCase() {
        assertEquals("a", Joiner.with(",").append("a").merge(Joiner.with("-")).toString());
        assertEquals("", Joiner.with(",").merge(Joiner.with("-")).toString());
        assertEquals("[a,b,c-EMPTY-d]",
                Joiner.with(",", "[", "]")
                        .skipNulls()
                        .append("a")
                        .append((String) null)
                        .append("b")
                        .merge(Joiner.with("-", "{", "}").useForNull("EMPTY").append("c").append((String) null).append("d"))
                        .toString());
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").merge(null));

        final Joiner other = Joiner.with(",").reuseBuffer().append("x").append("y");
        assertEquals("x,y", other.toString());
        assertEquals("a;x,y", Joiner.with(";").append("a").merge(other).toString());
    }

    @Test
    public void testMethodChaining() {
        final Person person = new Person("John", null, "NYC", null);
        assertEquals("name=John, age=null", Joiner.with(", ").appendBean(person, Arrays.asList("name", "age")).toString());
        assertEquals("name=John", Joiner.with(", ").appendBean(person, true, Collections.singleton("city")).toString());

        assertEquals("a,b", Joiner.with(",").skipNulls().trimBeforeAppend().append("  a  ").append((String) null).append("  b  ").toString());
    }

    /**
     * Pins the scope of the two monitors the class javadoc documents: {@link Joiner#toString()} and
     * {@link Joiner#close()} are {@code synchronized}, so the pooled buffer cannot be released to {@link Objectory}
     * twice, while the {@code append} family deliberately is not - which is why appending concurrently stays
     * unsupported and why the race test above pins only the {@code toString()}/{@code close()} window.
     */
    @Test
    public void onlyToStringAndCloseHoldTheMonitorTheAppendFamilyDoesNot() throws Exception {
        assertTrue(Modifier.isSynchronized(Joiner.class.getDeclaredMethod("toString").getModifiers()));
        assertTrue(Modifier.isSynchronized(Joiner.class.getDeclaredMethod("close").getModifiers()));

        assertFalse(Modifier.isSynchronized(Joiner.class.getMethod("append", String.class).getModifiers()));
        assertFalse(Modifier.isSynchronized(Joiner.class.getMethod("append", Object.class).getModifiers()));
        assertFalse(Modifier.isSynchronized(Joiner.class.getMethod("appendEntry", String.class, String.class).getModifiers()));
    }

    @Test
    public void testRepeat() {
        assertEquals("x,x,x", Joiner.with(",").repeat("x", 3).toString());
        assertEquals("a,a,a,a,a,a,a,a,a,a", Joiner.with(",").repeat("a", 10).toString());
        assertEquals("42,42,42", Joiner.with(",").repeat(42, 3).toString());
        assertEquals("x-x-x", Joiner.with("-").repeat("x", 3).toString());
        assertEquals("5-5-5", Joiner.with("-").repeat(5, 3).toString());
        assertEquals("a, a, a", Joiner.with(", ").repeat("a", 3).toString());
        assertEquals("ha", Joiner.with("").repeat("ha", 1).toString());

        final String large = Joiner.with(",").repeat("x", 15).toString();
        assertEquals(15, large.split(",").length);
        assertEquals("x,x,x,x,x,x,x,x,x,x,x,x,x,x,x", large);
    }

    @Test
    public void testRepeat_EdgeCase() {
        assertEquals("start,end", Joiner.with(",").append("start").repeat("x", 0).append("end").toString());
        assertEquals("start,end", Joiner.with(",").append("start").repeat(42, 0).append("end").toString());
        assertEquals("", Joiner.with(", ").repeat("a", 0).toString());
        assertEquals("null,null,null", Joiner.with(",").repeat((String) null, 3).toString());
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").repeat("x", -1));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").repeat(new Object(), -1));

        final Object unevaluated = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("zero repetitions must not evaluate the value");
            }
        };
        assertEquals("", Joiner.with(",").repeat(unevaluated, 0).toString());

        final String slow = Joiner.with(" ").trimBeforeAppend().repeat(" ", 9).toString();
        final String fast = Joiner.with(" ").trimBeforeAppend().repeat(" ", 10).toString();
        assertEquals(8, slow.length());
        assertEquals(9, fast.length());

        final String nullText = "  NIL  ";
        assertEquals("  NIL  |  NIL  ", Joiner.with("|").trimBeforeAppend().useForNull(nullText).repeat((String) null, 2).toString());
        assertEquals(Strings.repeat(nullText, 10, "|"), Joiner.with("|").trimBeforeAppend().useForNull(nullText).repeat((String) null, 10).toString());
    }

    // reuseBuffer

    @Test
    public void testReuseBuffer() {
        final Joiner joiner = Joiner.with(",").reuseBuffer();
        joiner.append("a").append("b");
        assertEquals("a,b", joiner.toString());
        assertEquals("a,b,c", joiner.append("c").toString());

        try (Joiner pooled = Joiner.with(",").reuseBuffer()) {
            pooled.append("a").append("b").append("c");
            assertEquals("a,b,c", pooled.toString());
        }
    }

    @Test
    public void testReuseBuffer_EdgeCase() {
        final Joiner joiner = Joiner.with(",");
        joiner.append("a");
        assertThrows(IllegalStateException.class, joiner::reuseBuffer);
        assertThrows(IllegalStateException.class, () -> Joiner.with(", ").append("a").reuseBuffer());
    }

    @Test
    public void testReuseBufferObserversAfterToString() {
        final Joiner j = Joiner.with(",").reuseBuffer();
        j.append("a").append("b");

        assertEquals("a,b", j.toString());
        assertEquals("a,b", j.toString());
        assertEquals(3, j.length());
        assertTrue(j.mapIfNotEmpty(String::length).isPresent());

        final StringBuilder sb = new StringBuilder();
        try {
            j.appendTo(sb);
        } catch (final IOException e) {
            throw new RuntimeException(e);
        }
        assertEquals("a,b", sb.toString());

        j.append("c");
        assertEquals("a,b,c", j.toString());
    }

    @Test
    public void testSetEmptyValue() {
        assertEquals("NONE", Joiner.with(", ").setEmptyValue("NONE").toString());
        assertEquals("EMPTY", Joiner.with(", ").setEmptyValue("EMPTY").toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").toString());

        final Joiner joiner = Joiner.with(",");
        assertSame(joiner, joiner.setEmptyValue("EMPTY"));
        assertEquals("EMPTY", joiner.toString());
        joiner.append("test");
        assertEquals("test", joiner.toString());
    }

    @Test
    public void testSetEmptyValue_EdgeCase() {
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",").setEmptyValue(null));
    }

    @Test
    public void testSkipNulls() {
        assertEquals("a,b,c", Joiner.with(",").skipNulls().append("a").append((String) null).append("b").append((Object) null).append("c").toString());
        assertEquals("a, b", Joiner.with(", ").skipNulls().append("a").append((Object) null).append("b").toString());
        assertEquals("", Joiner.with(",").skipNulls().append((String) null).toString());
        assertEquals("null", Joiner.with(",").append((String) null).toString());
        assertEquals("<<key1->value1|key2->null|key3->value3>>",
                Joiner.with("|", "->", "<<", ">>")
                        .trimBeforeAppend()
                        .skipNulls()
                        .appendEntry("  key1  ", "  value1  ")
                        .appendEntry("key2", (String) null)
                        .appendEntry("key3", "value3")
                        .toString());
    }

    @Test
    public void testStripBeforeAppend() {
        final String emSpace = " ";
        assertEquals("a,b,c",
                Joiner.with(",").stripBeforeAppend().append(emSpace + "a" + emSpace).append(" b ").append((Object) (emSpace + "c" + emSpace)).toString());
        assertEquals(emSpace + "a" + emSpace, Joiner.with(",").trimBeforeAppend().append(emSpace + "a" + emSpace).toString());
        assertEquals("key=value",
                Joiner.with(",").stripBeforeAppend().appendEntry(emSpace + "key" + emSpace, new StringBuilder(emSpace + "value" + emSpace)).toString());
        assertEquals(emSpace + "a" + emSpace, Joiner.with(",").stripBeforeAppend().trimBeforeAppend().append(emSpace + "a" + emSpace).toString());
        assertEquals("a", Joiner.with(",").trimBeforeAppend().stripBeforeAppend().append(emSpace + "a" + emSpace).toString());
    }

    /**
     * A {@code toString()} racing a {@code close()} used to hand the SAME pooled {@code StringBuilder} back to
     * {@link Objectory} twice. The pool is process-wide, so the next two {@code Objectory.createStringBuilder()}
     * callers anywhere in the JVM -- in code that never touched a {@code Joiner} -- were handed one builder to
     * share and silently interleaved their content. The same window also let {@code toString()} read a buffer
     * that {@code close()} had already reset, returning {@code ""} and breaking {@link Joiner#close()}'s promise
     * that closing never turns accumulated content into the empty value.
     *
     * <p>{@code Joiner} is still documented <b>not thread-safe</b>, and this pins only the double-release window
     * between {@code toString()} and {@code close()}. An {@code append()} racing a {@code close()} is a second,
     * deliberately open window - {@code append} is not synchronized - and can still hand the shared pool a buffer
     * the appending thread is writing into; that stays unsupported. The check is necessarily statistical: a single
     * race wins the window only now and then - on the unfixed build 19 to 53 of the 4000 trials below did, across
     * eight measured runs - so it is the trial count that makes a false green vanishingly unlikely. With
     * {@code close()}, {@code toString()} and the buffer release all holding the same monitor, both counters are
     * structurally zero.</p>
     */
    @Test
    public void concurrentToStringAndCloseNeverDoubleRecyclesThePooledBuffer() throws Exception {
        final int trials = 4000;

        final Field poolField = Objectory.class.getDeclaredField("stringBuilderPool");
        poolField.setAccessible(true);

        @SuppressWarnings("unchecked")
        final Queue<StringBuilder> pool = (Queue<StringBuilder>) poolField.get(null);

        // Keep one builder circulating so another test's full pool cannot hide a double release.
        // Restore the original contents after all trials.
        final List<StringBuilder> borrowed = new ArrayList<>();

        for (StringBuilder pooled = pool.poll(); pooled != null; pooled = pool.poll()) {
            borrowed.add(pooled);
        }

        try {
            assertTimeoutPreemptively(Duration.ofMinutes(3), () -> {
                int doubleRecycled = 0;
                int wrongValue = 0;

                for (int i = 0; i < trials; i++) {
                    final Joiner joiner = Joiner.with(",").reuseBuffer().append("a").append("b");
                    final CyclicBarrier start = new CyclicBarrier(2);
                    final AtomicReference<String> rendered = new AtomicReference<>();

                    final Thread reader = new Thread(() -> {
                        awaitQuietly(start);
                        rendered.set(joiner.toString());
                    });

                    final Thread closer = new Thread(() -> {
                        awaitQuietly(start);
                        joiner.close();
                    });

                    reader.start();
                    closer.start();
                    reader.join();
                    closer.join();

                    // An identity duplicate in the pool is one StringBuilder waiting in two slots: two later,
                    // unrelated borrowers would be handed the same instance.
                    final IdentityHashMap<StringBuilder, Boolean> seen = new IdentityHashMap<>();
                    boolean duplicated = false;

                    for (final StringBuilder pooled : pool) {
                        if (seen.put(pooled, Boolean.TRUE) != null) {
                            duplicated = true;
                            break;
                        }
                    }

                    if (duplicated) {
                        doubleRecycled++;

                        // Drop the duplicate so one contaminated trial is not re-counted by every later one.
                        pool.clear();
                    }

                    if (!"a,b".equals(rendered.get())) {
                        wrongValue++;
                    }
                }

                // Both counters go into one message: the first failing assertion aborts the method, so the second
                // symptom would otherwise never be reported on a red build.
                final String summary = doubleRecycled + " of " + trials
                        + " toString()/close() races returned the same pooled StringBuilder to Objectory twice, and " + wrongValue + " of " + trials
                        + " racing toString() calls did not return \"a,b\"";

                assertEquals(0, doubleRecycled, summary);
                assertEquals(0, wrongValue, summary);
            });
        } finally {
            pool.clear();

            for (final StringBuilder pooled : borrowed) {
                pool.offer(pooled);
            }
        }
    }

    @Test
    public void testToString() {
        assertEquals("", Joiner.with(", ").toString());
        assertEquals("a", Joiner.with(", ").append("a").toString());
        assertEquals("a,b,c", Joiner.with(",").append("a").append("b").append("c").toString());
        assertEquals("[a, b, c]", Joiner.with(", ", "[", "]").append("a").append("b").append("c").toString());
        assertEquals("[]", Joiner.with(",", "[", "]").toString());
        assertEquals("EMPTY", Joiner.with(",").setEmptyValue("EMPTY").toString());
        assertEquals("", Joiner.with(", ").appendAll(new int[0]).toString());
        assertEquals("", Joiner.with(", ").appendAll((int[]) null).toString());
        assertEquals("", Joiner.with(", ").appendAll(Collections.emptyList()).toString());

        final Joiner joiner = Joiner.with(",").append("a").append("b");
        assertEquals("a,b", joiner.toString());
        assertEquals("a,b,c", joiner.append("c").toString());

        final Joiner reused = Joiner.with(", ", "=", "{", "}").reuseBuffer();
        assertEquals("{a=1}", reused.appendEntry("a", 1).toString());
        assertEquals("{a=1, b=2}", reused.appendEntry("b", 2).toString());
    }

    @Test
    public void testTrimBeforeAppend() {
        assertEquals("a,b,c", Joiner.with(",").trimBeforeAppend().append("  a  ").append("  b  ").append("  c  ").toString());
        assertEquals("text", Joiner.with(",").trimBeforeAppend().append(new StringBuilder("  text  ")).toString());
        assertEquals("padded", Joiner.with(",").trimBeforeAppend().append((Object) "  padded  ").toString());
        assertEquals("hello world", Joiner.with(",").trimBeforeAppend().append("  hello world  ", 0, 15).toString());
    }

    @Test
    public void testUseForNull() {
        assertEquals("a,NULL,b", Joiner.with(",").useForNull("NULL").append("a").append((String) null).append("b").toString());
        assertEquals("a,,b", Joiner.with(",").useForNull("").append("a").append((String) null).append("b").toString());
        assertEquals("null", Joiner.with(",").useForNull(null).append((String) null).toString());
        assertEquals("a, N/A, b", Joiner.with(", ").useForNull("N/A").append("a").append((java.util.List<?>) null).append("b").toString());

        final Joiner joiner = Joiner.with(",");
        assertSame(joiner, joiner.useForNull("N/A"));
        joiner.append((String) null);
        assertEquals("N/A", joiner.toString());
    }

    @Test
    public void testWith() {
        assertEquals("a, b", Joiner.withDefault().append("a").append("b").toString());
        assertEquals("k=v", Joiner.withDefault().appendEntry("k", "v").toString());
        assertEquals("a, b, c", Joiner.withDefault().append("a").append("b").append("c").toString());
        assertEquals("a, b, c", Joiner.with(", ").append("a").append("b").append("c").toString());
        assertEquals("a#b#c", Joiner.with("#").append("a").append("b").append("c").toString());
        assertEquals("x|y|z", Joiner.with("|").append("x").append("y").append("z").toString());
        assertEquals("a --- b --- c", Joiner.with(" --- ").append("a").append("b").append("c").toString());
        assertEquals("k:v,a:1", Joiner.with(",", ":").appendEntry("k", "v").appendEntry("a", 1).toString());
        assertEquals("key1->val1;key2->val2", Joiner.with(";", "->").appendEntry("key1", "val1").appendEntry("key2", "val2").toString());
        assertEquals("[a, b, c]", Joiner.with(", ", "[", "]").append("a").append("b").append("c").toString());
        assertEquals("{a,b,c}", Joiner.with(",", "{", "}").append("a").append("b").append("c").toString());
        assertEquals("START-a|b|c-END", Joiner.with("|", "START-", "-END").append("a").append("b").append("c").toString());
        assertEquals("{a=1, b=2}", Joiner.with(", ", "=", "{", "}").appendEntry("a", 1).appendEntry("b", 2).toString());
        assertEquals("<name:Alice;age:30>", Joiner.with(";", ":", "<", ">").appendEntry("name", "Alice").appendEntry("age", "30").toString());
        assertEquals("a, b, c", Joiner.with(", ").appendAll(Arrays.asList("a", "b", "c")).toString());
        assertEquals("abc", Joiner.with("").append("a").append("b").append("c").toString());
        assertEquals("ab", Joiner.with("", "", "", "").append("a").append("b").toString());
        assertEquals("Hello,世界,🌍", Joiner.with(",").append("Hello").append("世界").append("🌍").toString());
        assertEquals("a\nb\tc\rd\te\tf", Joiner.with("\t").append("a\nb").append("c\rd").append("e\tf").toString());
        assertEquals("false, 0, 3, 5.0, NULL, NULL",
                Joiner.withDefault().useForNull("NULL").append(false).append(0).append(3L).append(5d).append((Boolean) null).append((Double) null).toString());
    }

    @Test
    public void testWith_EdgeCase() {
        assertEquals("<>", Joiner.with(",", "<", ">").toString());
        assertThrows(IllegalArgumentException.class, () -> Joiner.with((CharSequence) null));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(null, "="));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(null, "=", "{", "}"));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",", null, "{", "}"));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",", "=", null, "}"));
        assertThrows(IllegalArgumentException.class, () -> Joiner.with(",", "=", "{", null));
    }

    private static void awaitQuietly(final CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- perf review 2026-09-26 G113 end ----

    @Test
    public void testPrimitiveArrayRangesWithEmptySeparator() {
        assertEquals("23", Joiner.with("").appendAll(new byte[] { 1, 2, 3 }, 1, 3).toString());
        assertEquals("23", Joiner.with("").appendAll(new short[] { 1, 2, 3 }, 1, 3).toString());
        assertEquals("23", Joiner.with("").appendAll(new long[] { 1, 2, 3 }, 1, 3).toString());
        assertEquals("2.03.0", Joiner.with("").appendAll(new float[] { 1, 2, 3 }, 1, 3).toString());
        assertEquals("2.03.0", Joiner.with("").appendAll(new double[] { 1, 2, 3 }, 1, 3).toString());
    }

    @Test
    public void testEmptyRangesAreNoOps() {
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(new Object[] { "a", "b" }, 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(BooleanList.of(true, false), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(CharList.of('a', 'b'), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(ByteList.of((byte) 1, (byte) 2), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(ShortList.of((short) 1, (short) 2), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(IntList.of(1, 2), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(LongList.of(1L, 2L), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(FloatList.of(1f, 2f), 1, 1).toString());
        assertEquals("[]", Joiner.with(", ", "[", "]").appendAll(DoubleList.of(1d, 2d), 1, 1).toString());
        assertEquals("[b]", Joiner.with(", ", "[", "]").appendAll(Arrays.asList("a", "b"), 1, 2).toString());
    }

    @Test
    public void testAppendToStringBuilderFastPathAllStates() throws Exception {
        final Field bufferField = Joiner.class.getDeclaredField("buffer");
        bufferField.setAccessible(true);
        final Field reuseField = Joiner.class.getDeclaredField("reuseBuffer");
        reuseField.setAccessible(true);

        final Joiner plain = Joiner.with(", ", "[", "]").append("a").append("b");
        final StringBuilder sb1 = new StringBuilder("prefix:");
        assertSame(sb1, plain.appendTo(sb1));
        assertEquals("prefix:[a, b]", sb1.toString());
        plain.append("c");
        final StringBuilder sb2 = new StringBuilder();
        plain.appendTo(sb2);
        assertEquals("[a, b, c]", sb2.toString());

        final Joiner reused = Joiner.with(", ", "[", "]").reuseBuffer().append("x").append("y");
        final StringBuilder sbReused = new StringBuilder("out=");
        reused.appendTo(sbReused);
        assertEquals("out=[x, y]", sbReused.toString());
        assertNull(bufferField.get(reused));
        assertFalse((Boolean) reuseField.get(reused));

        final StringBuilder sbAfterRecycle = new StringBuilder();
        reused.appendTo(sbAfterRecycle);
        assertEquals("[x, y]", sbAfterRecycle.toString());
        assertEquals("[x, y, z]", reused.append("z").toString());

        final Joiner closedReused = Joiner.with("-", "<", ">").reuseBuffer().append(1).append(2);
        closedReused.close();
        final StringBuilder sbClosed = new StringBuilder();
        closedReused.appendTo(sbClosed);
        assertEquals("<1-2>", sbClosed.toString());

        final StringBuilder sbEmpty = new StringBuilder("init");
        Joiner.with(", ", "{", "}").appendTo(sbEmpty);
        assertEquals("init{}", sbEmpty.toString());
    }

    @Test
    public void testAppendCharSequenceSubRangeFastPath() {
        assertEquals("a,ell,b", Joiner.with(",").append("a").append("hello", 1, 4).append("b").toString());
        assertEquals("a,ell,b", Joiner.with(",").append("a").append(new StringBuilder("hello"), 1, 4).append("b").toString());
        assertEquals("a,ell,b", Joiner.with(",").trimBeforeAppend().append("a").append("  ell  ", 1, 6).append("b").toString());
        assertEquals("a,ell,b", Joiner.with(",").stripBeforeAppend().append("a").append(new StringBuilder("\u2003ell\u2003"), 0, 5).append("b").toString());

        final CharSequence custom = new CharSequence() {
            private final String s = "012345";

            @Override
            public int length() {
                return s.length();
            }

            @Override
            public char charAt(final int index) {
                return s.charAt(index);
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                return s.subSequence(start, end);
            }

            @Override
            public String toString() {
                return s;
            }
        };
        assertEquals("123", Joiner.with(",").append(custom, 1, 4).toString());
    }

    @Test
    public void testAppendAllRandomAccessListAndCharRange() {
        final List<String> arrayList = new ArrayList<>(Arrays.asList("a", null, "b", "c", null));
        assertEquals("a,b", Joiner.with(",").skipNulls().appendAll(arrayList, 0, 3).toString());
        assertEquals("null,b,c", Joiner.with(",").appendAll(arrayList, 1, 4).toString());
        assertEquals("a,b,c", Joiner.with(",").skipNulls().appendAll((Iterable<String>) arrayList).toString());
        assertEquals("a,N/A,b,c,N/A", Joiner.with(",").useForNull("N/A").appendAll((Iterable<String>) arrayList).toString());
        assertEquals("b,c", Joiner.with(",").appendAll((Iterable<String>) arrayList, s -> s != null && !"a".equals(s)).toString());

        final List<String> linkedList = new LinkedList<>(Arrays.asList("p", null, "q", "r"));
        assertEquals("p,q", Joiner.with(",").skipNulls().appendAll(linkedList, 0, 3).toString());
        assertEquals("p,q,r", Joiner.with(",").skipNulls().appendAll((Iterable<String>) linkedList).toString());

        assertEquals("bcd", Joiner.with("").appendAll(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 4).toString());
        assertEquals("b-c-d", Joiner.with("-").appendAll(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 4).toString());
    }

    @Test
    public void testRepeatDirectAppendAndOverflowGuard() {
        assertEquals("head, ha, ha, ha", Joiner.with(", ").append("head").repeat("ha", 3).toString());
        assertEquals("haha", Joiner.with("").repeat("ha", 2).toString());
        assertEquals("[]", Joiner.with("", "[", "]").setEmptyValue("EMPTY").repeat("", 1000).toString());
        assertEquals(",,", Joiner.with(",").repeat("", 3).toString());
        assertEquals("7|7", Joiner.with("|").repeat((Object) 7, 2).toString());

        final Joiner joiner = Joiner.with(", ").append("ok");
        assertThrows(OutOfMemoryError.class, () -> joiner.repeat("abcd", Integer.MAX_VALUE));
        assertEquals("ok", joiner.toString());
    }

    @Test
    public void testRecycleBufferClearsStateOnClose() throws Exception {
        final Field bufferField = Joiner.class.getDeclaredField("buffer");
        bufferField.setAccessible(true);
        final Field reuseField = Joiner.class.getDeclaredField("reuseBuffer");
        reuseField.setAccessible(true);

        final Joiner joiner = Joiner.with(",").reuseBuffer().append("a").append("b");
        joiner.close();
        assertNull(bufferField.get(joiner));
        assertFalse((Boolean) reuseField.get(joiner));
        assertEquals("a,b", joiner.toString());
    }

    @Test
    public void testAppendAllIterable_DoesNotCallSizeOnNonRandomAccessCollection() {
        final List<String> backing = Arrays.asList("a", null, "b", "c");
        final java.util.Collection<String> sizeForbidden = new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<String> iterator() {
                return backing.iterator();
            }

            @Override
            public int size() {
                throw new AssertionError("appendAll(Iterable) must not call size() on non-RandomAccess collections");
            }
        };

        assertEquals("a,b,c", Joiner.with(",").skipNulls().appendAll((Iterable<String>) sizeForbidden).toString());
        assertEquals("a,N/A,b,c", Joiner.with(",").useForNull("N/A").appendAll((Iterable<String>) sizeForbidden).toString());

        final java.util.concurrent.ConcurrentLinkedQueue<String> queue = new java.util.concurrent.ConcurrentLinkedQueue<>(Arrays.asList("x", "y", "z"));
        assertEquals("x|y|z", Joiner.with("|").appendAll((Iterable<String>) queue).toString());

        // A plain ArrayList is read by index (InternalUtil.isIndexReadable), not through its fail-fast iterator. Without
        // a subclass that is observable in one way only: an element whose toString() structurally modifies the list
        // makes an iterator throw ConcurrentModificationException on its next step, while the index loop finishes
        // against the size it read once.
        final List<Object> plainArrayList = new ArrayList<>();
        plainArrayList.add("1");
        plainArrayList.add(new Object() {
            @Override
            public String toString() {
                plainArrayList.add("late");
                return "x";
            }
        });
        plainArrayList.add(null);
        plainArrayList.add("2");
        assertEquals("1,x,2", Joiner.with(",").skipNulls().appendAll((Iterable<Object>) plainArrayList).toString());
        assertEquals(5, plainArrayList.size());

        // An ArrayList subclass is not on the allow-list (it may override iterator()): its iterator is honoured.
        final List<String> customIteration = new ArrayList<>(Arrays.asList("1", null, "2")) {
            private static final long serialVersionUID = 1L;

            @Override
            public java.util.Iterator<String> iterator() {
                return Arrays.asList("2", null, "1").iterator();
            }
        };
        assertEquals("2,1", Joiner.with(",").skipNulls().appendAll((Iterable<String>) customIteration).toString());
        assertEquals("2,1", Joiner.with(",").appendAll((Iterable<String>) customIteration, e -> e != null).toString());
        // The ranged overload positions a list iterator (listIterator(fromIndex)) and never used iterator() for a List.
        assertEquals("1,2", Joiner.with(",").skipNulls().appendAll(customIteration, 0, 3).toString());
        assertEquals("", Joiner.with(",").appendAll((Iterable<String>) new ArrayList<String>()).toString());
        assertEquals("", Joiner.with(",").appendAll((Iterable<?>) null).toString());
    }

    @Test
    public void testRepeatOverflowGuard_AccountsForExistingBufferPrefixAndSnapshot() {
        final Joiner withSuffix = Joiner.with("", "", "x").setEmptyValue("EMPTY");
        final OutOfMemoryError overflow = assertThrows(OutOfMemoryError.class, () -> withSuffix.repeat("a", N.MAX_ARRAY_SIZE));
        assertTrue(overflow.getMessage().contains("exceeds implementation limit"));
        assertEquals("EMPTY", withSuffix.toString());

        final Joiner withPrefix = Joiner.with("", "1234567890", "").setEmptyValue("EMPTY");
        assertThrows(OutOfMemoryError.class, () -> withPrefix.repeat("a", Integer.MAX_VALUE - 8));
        assertEquals("EMPTY", withPrefix.toString());

        final Joiner withExisting = Joiner.with(",").append("hello");
        // addedLen = 1 * 1_073_741_820 + 1 * 1_073_741_819 == Integer.MAX_VALUE - 8,
        // while baseLen = "hello".length() + ",".length() = 6 pushes requiredLen past the limit.
        assertThrows(OutOfMemoryError.class, () -> withExisting.repeat("a", 1_073_741_820));
        assertEquals("hello", withExisting.toString());

        final Joiner reused = Joiner.with(",").reuseBuffer().append("hello");
        assertEquals("hello", reused.toString());
        assertThrows(OutOfMemoryError.class, () -> reused.repeat("a", 1_073_741_820));
        assertEquals("hello", reused.toString());

        final Joiner closingJoiner = Joiner.with(",");
        final Object closingObj = new Object() {
            @Override
            public String toString() {
                closingJoiner.close();
                return "abcd";
            }
        };
        assertThrows(IllegalStateException.class, () -> closingJoiner.repeat(closingObj, Integer.MAX_VALUE));
    }

    @Test
    public void testAppendAll_copyOnWriteArrayListShrunkDuringJoinUsesSnapshot() {
        // An element whose toString() removes the last element of the CopyOnWriteArrayList being joined.
        final java.util.concurrent.CopyOnWriteArrayList<Object> list = new java.util.concurrent.CopyOnWriteArrayList<>();
        final Object shrinking = new Object() {
            @Override
            public String toString() {
                if (list.size() == 3) {
                    list.remove(2);
                }

                return "a";
            }
        };

        list.addAll(Arrays.asList(shrinking, "b", "c"));
        assertEquals("a,b,c", Joiner.with(",").appendAll(list).toString());

        list.clear();
        list.addAll(Arrays.asList(shrinking, "b", "c"));
        assertEquals("a,b,c", Joiner.with(",").appendAll((Iterable<?>) list, e -> true).toString());

        list.clear();
        list.addAll(Arrays.asList(shrinking, "b", "c"));
        assertEquals("a,b,c", Joiner.with(",").appendAll(list, 0, 3).toString());

        // An ArrayList (not a snapshot) keeps the index fast path.
        assertEquals("b,c", Joiner.with(",").appendAll(new ArrayList<>(Arrays.asList("a", "b", "c")), 1, 3).toString());
    }

    @Test
    public void testAppendAll_wrappedCopyOnWriteArrayListShrunkDuringJoinUsesSnapshot() {
        // Collections.unmodifiableList/synchronizedList of a CopyOnWriteArrayList are RandomAccess but are not a
        // CopyOnWriteArrayList themselves; they must still be iterated (one snapshot), not read by index.
        final java.util.concurrent.CopyOnWriteArrayList<Object> cow = new java.util.concurrent.CopyOnWriteArrayList<>();
        final Object shrinking = new Object() {
            @Override
            public String toString() {
                if (cow.size() == 3) {
                    cow.remove(2);
                }

                return "a";
            }
        };

        final List<java.util.function.UnaryOperator<List<Object>>> wrappers = List.of(Collections::unmodifiableList, Collections::synchronizedList);

        for (final java.util.function.UnaryOperator<List<Object>> wrapper : wrappers) {
            cow.clear();
            cow.addAll(Arrays.asList(shrinking, "b", "c"));
            assertEquals("a,b,c", Joiner.with(",").appendAll(wrapper.apply(cow)).toString());

            cow.clear();
            cow.addAll(Arrays.asList(shrinking, "b", "c"));
            assertEquals("a,b,c", Joiner.with(",").appendAll((Iterable<?>) wrapper.apply(cow)).toString());

            cow.clear();
            cow.addAll(Arrays.asList(shrinking, "b", "c"));
            assertEquals("a,b,c", Joiner.with(",").appendAll((Iterable<?>) wrapper.apply(cow), e -> true).toString());

            cow.clear();
            cow.addAll(Arrays.asList(shrinking, "b", "c"));
            assertEquals("a,b,c", Joiner.with(",").appendAll(wrapper.apply(cow), 0, 3).toString());
        }

        // Any other RandomAccess list is iterated: a Vector (whose iterator does not call get()) is never read by index.
        final List<String> iterateOnly = new java.util.Vector<>(Arrays.asList("a", "b", "c")) {
            private static final long serialVersionUID = 1L;

            @Override
            public String get(final int index) {
                throw new AssertionError("read by index");
            }
        };

        assertEquals("a,b,c", Joiner.with(",").appendAll(iterateOnly).toString());
        assertEquals("a,b,c", Joiner.with(",").appendAll((Iterable<?>) iterateOnly).toString());
        assertEquals("a,c", Joiner.with(",").appendAll((Iterable<String>) iterateOnly, e -> !"b".equals(e)).toString());
        assertEquals("b,c", Joiner.with(",").appendAll(iterateOnly, 1, 3).toString());

        // The allowed classes give the same results through the index path.
        assertEquals("b,c", Joiner.with(",").appendAll(Arrays.asList("a", "b", "c"), 1, 3).toString());
        assertEquals("b,c", Joiner.with(",").appendAll(List.of("a", "b", "c"), 1, 3).toString());
        assertEquals("a", Joiner.with(",").appendAll((Iterable<?>) List.of("a")).toString());
        assertEquals("a,b", Joiner.with(",").appendAll((Iterable<String>) List.of("a", "b"), e -> true).toString());
    }

    public static class SensitiveUserBean {
        private String userId = "u1";
        private String firstName = "Alice";
        private String password = "secret";

        public String getUserId() {
            return userId;
        }

        public void setUserId(final String userId) {
            this.userId = userId;
        }

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(final String firstName) {
            this.firstName = firstName;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(final String password) {
            this.password = password;
        }
    }

    @Test
    public void testAppendBeanIgnoredPropNamesResolvesCaseInsensitiveAndSnakeCaseNames() {
        final SensitiveUserBean user = new SensitiveUserBean();
        assertEquals("userId=u1", Joiner.with(", ").appendBean(user, true, java.util.Set.of("PASSWORD", "first_name")).toString());
    }
}
