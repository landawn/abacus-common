package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Writer;
import java.time.Duration;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.http.HttpHeaders;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.JaxbParserTest;
import com.landawn.abacus.pool.ActivityPrint;
import com.landawn.abacus.pool.ObjectPool;
import com.landawn.abacus.pool.PoolFactory;
import com.landawn.abacus.pool.Poolable;
import com.landawn.abacus.pool.Poolable.Caller;
import com.landawn.abacus.util.stream.ByteStream;
import com.landawn.abacus.util.stream.CharStream;
import com.landawn.abacus.util.stream.DoubleStream;
import com.landawn.abacus.util.stream.FloatStream;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.LongStream;
import com.landawn.abacus.util.stream.ShortStream;
import com.landawn.abacus.util.stream.Stream;

// Review fixes 2026-11-26 for eight findings of an external review of the working copy on r148: pool poll() with a
// reentrant activityPrint(), the flatMapArrayToObj close contract (kept as in r148), Multiset bulk removal over a view-backed
// map, HttpHeaders.equals on access-ordered maps, case-insensitive/quadratic wildcard matching, self-suppression in XML
// writer cleanup, and Enumerations.concat(Collection) look-ahead.
public class ReviewFixes20261126Test extends TestBase {

    static final class Res implements Poolable {
        final String name;
        final ActivityPrint activityPrint = ActivityPrint.of(1_000_000, 1_000_000);
        Runnable onPrint;
        RuntimeException failure;
        boolean destroyed;
        int destroyCount;

        Res(final String name) {
            this.name = name;
        }

        @Override
        public ActivityPrint activityPrint() {
            // Taken before onPrint runs: an add() made by onPrint calls activityPrint() again, and that inner call must
            // not throw the failure meant for the outer one.
            final RuntimeException f = failure;
            failure = null;

            if (onPrint != null) {
                final Runnable r = onPrint;
                onPrint = null;
                r.run();
            }

            if (f != null) {
                throw f;
            }

            return activityPrint;
        }

        @Override
        public void destroy(final Caller caller) {
            destroyed = true;
            destroyCount++;
        }
    }

    // #1 poll() pops before calling activityPrint(): a callback that adds another element and then throws leaves that element
    // available (before: the added element was popped, and the destroyed one stayed in the pool and was returned by the next
    // poll()). The broken element is dropped without being destroyed, as in r148.
    @Test
    public void testPollWithReentrantAddAndFailingActivityPrint() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            final Res b = new Res("B");
            pool.add(a);
            a.onPrint = () -> pool.add(b);
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> {
                if (timed) {
                    pool.poll(1, TimeUnit.SECONDS);
                } else {
                    pool.poll();
                }
            });
            assertFalse(a.destroyed);
            assertFalse(b.destroyed);
            assertEquals(1, pool.size());
            assertSame(b, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            assertEquals(0, pool.size());
            pool.close();
        }
    }

    // #1 Without a failure, the element whose activityPrint() ran is the one returned (before: the element the callback
    // added was returned first).
    @Test
    public void testPollWithReentrantAddReturnsInspectedElement() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            final Res b = new Res("B");
            pool.add(a);
            a.onPrint = () -> pool.add(b);

            assertSame(a, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            assertSame(b, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            pool.close();
        }
    }

    // #1 follow-up: a callback that adds back the very instance being polled and then throws leaves that new admission in
    // the pool, not destroyed (before the fix: the outer poll destroyed it while it stayed pooled, and the next poll returned
    // the destroyed object). Both overloads.
    @Test
    public void testPollWithCallbackReaddingSameInstanceAndThrowing() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            pool.add(a);
            a.onPrint = () -> pool.add(a);
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> {
                if (timed) {
                    pool.poll(1, TimeUnit.SECONDS);
                } else {
                    pool.poll();
                }
            });
            assertFalse(a.destroyed);
            assertEquals(1, pool.size());
            assertSame(a, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            assertFalse(a.destroyed);
            pool.close();
        }
    }

    private static void pollOnce(final ObjectPool<Res> pool, final boolean timed) throws Exception {
        if (timed) {
            pool.poll(1, TimeUnit.SECONDS);
        } else {
            pool.poll();
        }
    }

    // #1 An element whose activityPrint() throws is dropped from the pool (so the next poll gets the next element) but not
    // destroyed, as in r148: the pool cannot tell whether the same instance is still in use elsewhere. Both overloads.
    @Test
    public void testPollDropsBrokenElementWithoutDestroying() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            final Res b = new Res("B");
            pool.add(b);
            pool.add(a);
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> pollOnce(pool, timed));
            assertEquals(0, a.destroyCount);
            assertEquals(1, pool.size());
            assertSame(b, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            pool.close();
        }
    }

    // #1 An instance admitted twice stays live when the poll of one occurrence fails (before: destroyed while the other
    // occurrence stayed pooled, and the next poll returned it destroyed; r148 left it live).
    @Test
    public void testPollKeepsBrokenElementAdmittedTwice() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            pool.add(a);
            pool.add(a);
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> pollOnce(pool, timed));
            assertFalse(a.destroyed);
            assertSame(a, timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll());
            assertFalse(a.destroyed);
            pool.close();
        }
    }

    // #1 A callback that admits the instance again and borrows it with a nested poll keeps it live for the borrower (before:
    // the outer poll destroyed the borrowed object; r148 left it live).
    @Test
    public void testPollKeepsBrokenElementBorrowedByNestedPoll() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            final Res[] borrowed = new Res[1];
            pool.add(a);
            a.onPrint = () -> {
                pool.add(a);
                borrowed[0] = pool.poll();
            };
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> pollOnce(pool, timed));
            assertSame(a, borrowed[0]);
            assertFalse(a.destroyed);
            assertEquals(0, pool.size());
            pool.close();
        }
    }

    // #1 A callback that admits the instance again and clears the pool destroys it once, in clear() (before: the outer poll
    // destroyed it a second time; r148 destroyed it once).
    @Test
    public void testPollDoesNotDestroyTwiceAfterNestedClear() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final ObjectPool<Res> pool = PoolFactory.createObjectPool(10);
            final Res a = new Res("A");
            pool.add(a);
            a.onPrint = () -> {
                pool.add(a);
                pool.clear();
            };
            a.failure = new IllegalStateException("A broken");

            assertThrows(IllegalStateException.class, () -> pollOnce(pool, timed));
            assertEquals(1, a.destroyCount);
            assertEquals(0, pool.size());
            pool.close();
        }
    }

    // #1 An instance admitted twice and borrowed by an earlier, successful poll stays live for that borrower when polling
    // the other occurrence fails (before: destroyed under the borrower; r148 left it live). Both overloads, with and without
    // a memory measure (whose charge for the failed occurrence is still released).
    @Test
    public void testPollKeepsEarlierBorrowedDuplicateLive() throws Exception {
        for (final boolean measured : new boolean[] { false, true }) {
            for (final boolean timed : new boolean[] { false, true }) {
                final ObjectPool<Res> pool = measured
                        ? PoolFactory.createObjectPool(10, 0, com.landawn.abacus.pool.EvictionPolicy.LAST_ACCESS_TIME, 100, e -> 3)
                        : PoolFactory.createObjectPool(10);
                final Res a = new Res("A");
                pool.add(a);
                pool.add(a);

                final Res borrowed = timed ? pool.poll(1, TimeUnit.SECONDS) : pool.poll();
                assertSame(a, borrowed);

                a.failure = new IllegalStateException("A broken");
                assertThrows(IllegalStateException.class, () -> pollOnce(pool, timed));
                assertFalse(a.destroyed, "measured=" + measured + " timed=" + timed);
                assertEquals(0, pool.size());

                if (measured) {
                    assertEquals(0, pool.stats().dataSize());
                }

                pool.close();
                assertFalse(a.destroyed);
            }
        }
    }

    // #1 follow-up: the polled admission's memory charge is released before the callback runs, so an admission of the same
    // instance made by the callback keeps its own charge (before: the newer charge was subtracted and the older one stayed,
    // under-reporting dataSize and letting the pool exceed its memory limit; r148 had the same accounting error).
    @Test
    public void testPollReleasesPolledChargeBeforeCallback() throws Exception {
        final long[] size = { 1 };
        final ObjectPool<Res> pool = PoolFactory.createObjectPool(10, 0, com.landawn.abacus.pool.EvictionPolicy.LAST_ACCESS_TIME, 10, e -> size[0]);
        final Res a = new Res("A");
        assertTrue(pool.add(a));
        assertEquals(1, pool.stats().dataSize());

        size[0] = 5;
        a.onPrint = () -> pool.add(a);
        assertSame(a, pool.poll());
        assertEquals(1, pool.size());
        assertEquals(5, pool.stats().dataSize());

        // Polling the re-admitted instance releases exactly its charge.
        assertSame(a, pool.poll());
        assertEquals(0, pool.stats().dataSize());
        pool.close();
    }

    // #2 (revised again 2026-11-26: the owner lifted the V6 exemption) flatMapArrayToObj follows the I4d rule: closing the
    // result stream stops it, and an iterator taken before close() reports no further elements. All seven primitive streams.
    @Test
    public void testFlatMapArrayToObjCloseStopsTheIterator() {
        final List<Supplier<Stream<String>>> streams = List.of( //
                () -> IntStream.of(1, 2, 3).flatMapArrayToObj(v -> pair(String.valueOf(v))),
                () -> LongStream.of(1, 2, 3).flatMapArrayToObj(v -> pair(String.valueOf(v))),
                () -> DoubleStream.of(1, 2, 3).flatMapArrayToObj(v -> pair(String.valueOf((int) v))),
                () -> FloatStream.of(1, 2, 3).flatMapArrayToObj(v -> pair(String.valueOf((int) v))),
                () -> ShortStream.of((short) 1, (short) 2, (short) 3).flatMapArrayToObj(v -> pair(String.valueOf(v))),
                () -> CharStream.of('1', '2', '3').flatMapArrayToObj(v -> pair(String.valueOf(v))),
                () -> ByteStream.of((byte) 1, (byte) 2, (byte) 3).flatMapArrayToObj(v -> pair(String.valueOf(v))));

        for (int i = 0; i < streams.size(); i++) {
            final Stream<String> stream = streams.get(i).get();
            final Iterator<String> iter = stream.iterator();
            assertEquals("a1", iter.next(), "stream " + i);
            stream.close();

            final List<String> rest = new ArrayList<>();
            iter.forEachRemaining(rest::add);
            assertEquals(List.of(), rest, "stream " + i); // before: [a2, b2, a3, b3]
        }
    }

    private static String[] pair(final String v) {
        return new String[] { "a" + v, "b" + v };
    }

    // #3 Bulk removal with an argument whose backing map shares entries with this one (a descendingMap() view of the same
    // TreeMap) removes every element (before: ConcurrentModificationException after removing some of them).
    @Test
    public void testMultisetBulkRemovalWithViewBackedArgument() {
        for (int method = 0; method < 2; method++) {
            final TreeMap<String, Object> backing = new TreeMap<>();
            final Multiset<String> multiset = new Multiset<>(() -> backing);
            final Multiset<String> view = new Multiset<>(() -> backing.descendingMap());
            multiset.add("a", 2);
            multiset.add("b", 3);

            if (method == 0) {
                assertTrue(multiset.removeOccurrences(view, 1));
            } else {
                assertTrue(multiset.removeAllOccurrencesOf(view));
            }

            assertTrue(multiset.isEmpty(), "method " + method + ": " + backing);
        }

        // The ordinary cases keep their results.
        final Multiset<String> m = Multiset.of("a", "a", "b", "c");
        assertTrue(m.removeOccurrences(Multiset.of("a", "c", "x"), 1));
        assertEquals(1, m.count("a"));
        assertEquals(1, m.count("b"));
        assertEquals(0, m.count("c"));
        assertTrue(m.removeAllOccurrencesOf(Multiset.of("a")));
        assertEquals(Collections.singleton("b"), m.elementSet());
    }

    // #4 HttpHeaders.equals never looks keys up in an access-ordered LinkedHashMap: two wrappers of the same such map are
    // equal (before: ConcurrentModificationException), and comparing does not reorder the other map.
    @Test
    public void testHttpHeadersEqualsOnAccessOrderedMaps() {
        final Map<String, Object> shared = new LinkedHashMap<>(16, 0.75f, true);
        shared.put("A", "1");
        shared.put("B", "2");
        assertTrue(HttpHeaders.wrap(shared).equals(HttpHeaders.wrap(shared)));

        final Map<String, Object> insertionOrdered = new LinkedHashMap<>();
        insertionOrdered.put("B", "2");
        insertionOrdered.put("A", "1");
        final Map<String, Object> accessOrdered = new LinkedHashMap<>(16, 0.75f, true);
        accessOrdered.put("A", "1");
        accessOrdered.put("B", "2");
        assertTrue(HttpHeaders.wrap(insertionOrdered).equals(HttpHeaders.wrap(accessOrdered)));
        assertEquals(List.of("A", "B"), new ArrayList<>(accessOrdered.keySet()));

        // The HashMap fast path and the case-insensitive comparison keep their results.
        final Map<String, Object> hash = new HashMap<>(Map.of("Content-Type", "text/plain", "Accept", "*/*"));
        final Map<String, Object> linked = new LinkedHashMap<>(Map.of("Content-Type", "text/plain", "Accept", "*/*"));
        assertTrue(HttpHeaders.wrap(hash).equals(HttpHeaders.wrap(linked)));
        assertTrue(HttpHeaders.wrap(linked).equals(HttpHeaders.wrap(hash)));
        assertTrue(HttpHeaders.wrap(Map.of("content-type", "text/plain")).equals(HttpHeaders.wrap(new HashMap<>(Map.of("Content-Type", "text/plain")))));
        assertFalse(HttpHeaders.wrap(hash).equals(HttpHeaders.wrap(new HashMap<>(Map.of("Content-Type", "text/html", "Accept", "*/*")))));
    }

    // #5 Case-insensitive wildcard matching folds supplementary letters (U+10428 / U+10400) also next to '*' and '?'
    // (before: false; true without a wildcard).
    @Test
    public void testWildcardMatchFoldsSupplementaryLetters() {
        final String lower = new String(Character.toChars(0x10428));
        final String upper = new String(Character.toChars(0x10400));

        assertTrue(FilenameUtil.wildcardMatch("x" + lower, "*" + upper, IOCase.INSENSITIVE));
        assertTrue(FilenameUtil.wildcardMatch("x" + lower + ".txt", "?" + upper + "*.TXT", IOCase.INSENSITIVE));
        assertFalse(FilenameUtil.wildcardMatch("x" + lower, "*" + upper, IOCase.SENSITIVE));
    }

    // #6 A literal after '*' that cannot fit the rest of the text fails at once, not after retrying it from every text
    // position (before: quadratic, about 400 ms at 16,000 characters and over a minute at 200,000).
    @Test
    public void testWildcardMatchLiteralThatCannotFitIsLinear() {
        final String prefix = Strings.repeat('a', 200_000);
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(10), () -> FilenameUtil.wildcardMatch(prefix + "c", "*" + prefix + "ab")));
        assertTrue(FilenameUtil.wildcardMatch(prefix + "ab", "*" + prefix + "ab"));
    }

    // #7 A writer that throws the same exception instance again while the buffered writer is recycled: the caller sees that
    // exception (before: IllegalArgumentException "Self-suppression not permitted" from addSuppressed).
    @Test
    public void testJaxbSerializeWriterFailingTwiceWithSameInstance() {
        final IllegalStateException broken = new IllegalStateException("writer broken");
        final Writer failing = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) {
                throw broken;
            }

            @Override
            public void flush() {
                throw broken;
            }

            @Override
            public void close() {
            }
        };

        final JaxbParserTest.Person person = new JaxbParserTest.Person(Strings.repeat('n', 100_000), 1);
        final Throwable thrown = assertThrows(Throwable.class, () -> ParserFactory.createJaxbParser().serialize(person, null, failing));
        assertNotSame(IllegalArgumentException.class, thrown.getClass(), String.valueOf(thrown));

        Throwable root = thrown;
        while (root.getCause() != null && root != broken) {
            root = root.getCause();
        }

        assertSame(broken, root, String.valueOf(thrown));
    }

    // #7 The same guard on the embedded-JSON writer cleanup in AbstractXmlParser. Reaching it needs the XML buffer of a
    // caller-supplied BufferedXmlWriter (which the parser does not recycle itself) to be exactly full when a tuple is
    // written as embedded JSON: the JSON flush and then its cleanup both fail with the writer's same exception instance.
    // The prefix length that fills the buffer depends on the markup, so a range below the buffer size is tried.
    @Test
    public void testEmbeddedJsonWriterFailingTwiceWithSameInstance() {
        for (final com.landawn.abacus.parser.XmlParser parser : new com.landawn.abacus.parser.XmlParser[] { ParserFactory.createXmlParser(),
                ParserFactory.createAbacusXmlParser() }) {
            for (int k = Objectory.BUFFER_SIZE - 200; k <= Objectory.BUFFER_SIZE; k++) {
                final IllegalStateException broken = new IllegalStateException("writer broken");
                final Writer failing = new Writer() {
                    @Override
                    public void write(final char[] cbuf, final int off, final int len) {
                        throw broken;
                    }

                    @Override
                    public void flush() {
                        throw broken;
                    }

                    @Override
                    public void close() {
                    }
                };

                final Map<String, Object> value = new LinkedHashMap<>();
                value.put("a", Strings.repeat('p', k));
                value.put("h", Tuple.of("x", 1));

                final Throwable thrown = assertThrows(Throwable.class, () -> parser.serialize(value, null, Objectory.createBufferedXmlWriter(failing)));
                assertSame(broken, thrown, parser.getClass().getSimpleName() + " k=" + k + ": " + thrown);
            }
        }
    }

    // #8 Enumerations.concat(Collection) asks for the next source only once the current one is used up: a lazily evaluated
    // collection whose later source fails still yields the earlier elements first (before: the first nextElement() threw).
    @Test
    public void testEnumerationsConcatDoesNotLookAhead() {
        final List<Supplier<Enumeration<Integer>>> sources = List.of(() -> Collections.enumeration(List.of(1, 2)), () -> {
            throw new IllegalStateException("second source evaluated");
        });

        final Collection<Enumeration<Integer>> lazy = new AbstractCollection<>() {
            @Override
            public Iterator<Enumeration<Integer>> iterator() {
                final Iterator<Supplier<Enumeration<Integer>>> it = sources.iterator();

                // Like a lazily filtered view: hasNext() evaluates the next source.
                return new Iterator<>() {
                    private Enumeration<Integer> buffered;

                    @Override
                    public boolean hasNext() {
                        if (buffered == null && it.hasNext()) {
                            buffered = it.next().get();
                        }

                        return buffered != null;
                    }

                    @Override
                    public Enumeration<Integer> next() {
                        hasNext();
                        final Enumeration<Integer> result = buffered;
                        buffered = null;
                        return result;
                    }
                };
            }

            @Override
            public int size() {
                return sources.size();
            }
        };

        final Enumeration<Integer> concat = Enumerations.concat(lazy);
        assertEquals(1, concat.nextElement());
        assertEquals(2, concat.nextElement());
        assertThrows(IllegalStateException.class, concat::hasMoreElements);

        // Ordinary concatenation is unchanged, including empty and exhausted sources.
        final Enumeration<Integer> plain = Enumerations
                .concat(List.of(Collections.enumeration(List.of(1)), Collections.emptyEnumeration(), Collections.enumeration(List.of(2, 3))));
        assertEquals(List.of(1, 2, 3), Collections.list(plain));
        assertFalse(plain.hasMoreElements());
    }
}
