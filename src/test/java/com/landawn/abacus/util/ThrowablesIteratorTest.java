package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.util.Throwables.Iterator;
import com.landawn.abacus.util.u.Nullable;

public class ThrowablesIteratorTest extends ThrowablesTestSupport {

    @ParameterizedTest
    @ValueSource(strings = { "filter", "map", "defer", "count", "advance" })
    void exhaustedWrappersDoNotReopenTheSourceOrCloseItPrematurely(final String operation) throws IOException {
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<Integer, IOException> source = new Iterator<>() {
            private int probes;

            @Override
            public boolean hasNext() throws IOException {
                return switch (++probes) {
                    case 1 -> throw new IOException("transient failure");
                    case 2 -> false;
                    default -> throw new AssertionError("Source polled after exhaustion");
                };
            }

            @Override
            public Integer next() {
                throw new AssertionError("No value to read");
            }

            @Override
            protected void closeResourceInternal() {
                closes.incrementAndGet();
            }
        };

        final Iterator<Integer, IOException> wrapped = switch (operation) {
            case "filter" -> source.filter(x -> true);
            case "map" -> source.map(x -> x);
            default -> Iterator.defer(() -> source);
        };

        assertThrows(IOException.class, wrapped::hasNext);
        if ("count".equals(operation)) {
            assertEquals(0, wrapped.count());
        } else if ("advance".equals(operation)) {
            wrapped.advance(1);
        } else {
            assertFalse(wrapped.hasNext());
        }
        assertFalse(wrapped.hasNext());
        assertThrows(NoSuchElementException.class, wrapped::next);
        assertEquals(0, wrapped.count());
        assertEquals(0, closes.get());
        wrapped.closeResource();
        wrapped.closeResource();
        assertEquals(1, closes.get());
    }

    private static final class ProbeSource extends Iterator<Integer, IOException> {
        private boolean available;
        private Throwables.Runnable<IOException> onProbe;
        private int probes;
        private int closes;

        private ProbeSource(final boolean available) {
            this.available = available;
        }

        @Override
        public boolean hasNext() throws IOException {
            probes++;
            final boolean before = available;
            if (onProbe != null) {
                final Throwables.Runnable<IOException> callback = onProbe;
                onProbe = null;
                callback.run();
            }
            return before;
        }

        @Override
        public Integer next() {
            if (!available) {
                throw new NoSuchElementException();
            }
            available = false;
            return 1;
        }

        @Override
        protected void closeResourceInternal() {
            closes++;
        }
    }

    @Test
    void repeatedInputSupportsLargeExactSkipsAndCountsWithoutLosingNulls() throws IOException {
        final Iterator<String, IOException> values = Iterator.of(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, (String) null)));
        assertEquals(Integer.MAX_VALUE, values.remainingForCount());
        values.advance(Integer.MAX_VALUE - 3L);
        values.closeResource(); // Like the array factory, this view owns no external resource.
        assertNull(values.next());
        assertEquals(2, values.count());
        assertEquals(0, values.remainingForCount());
        assertThrows(NoSuchElementException.class, values::next);
        final Iterator<String, IOException> skipped = Iterator.of(Collections.nCopies(5, "value"));
        skipped.advance(-1);
        assertEquals("value", skipped.next());
        skipped.advance(Long.MAX_VALUE);
        assertFalse(skipped.hasNext());
    }

    @Test
    void repeatedValuesRespectTheRemainingCountAndTypedArrayContract() throws IOException {
        final Iterator<String, IOException> values = Iterator.of(Collections.nCopies(5, "x"));
        values.advance(2);
        assertThrows(IllegalArgumentException.class, () -> values.toArray(null));
        final String[] target = { "a", "b", "c", "d", "e" };
        assertSame(target, values.toArray(target));
        assertArrayEquals(new String[] { "x", "x", "x", null, "e" }, target);
        assertSame(target, values.toArray(target));
        assertArrayEquals(new String[] { null, "x", "x", null, "e" }, target);

        final String[] small = { "unchanged" };
        final String[] copies = Iterator.<String, IOException> of(Collections.nCopies(3, (String) null)).toArray(small);
        assertArrayEquals(new String[3], copies);
        assertEquals("unchanged", small[0]);
        assertArrayEquals(new Object[] { 7 }, Iterator.<Integer, IOException> just(7).toArray());

        final Iterator<Object, IOException> incompatible = Iterator.of(Collections.nCopies(4, (Object) 1));
        assertThrows(ArrayStoreException.class, () -> incompatible.toArray(new String[2]));
        assertFalse(incompatible.hasNext());
    }

    @Test
    void repeatedListsAreIndependentAndModifiableEvenWhenEmpty() throws IOException {
        final Object item = new Object();
        final Iterator<Object, IOException> input = Iterator.of(Collections.nCopies(4, item));
        assertSame(item, input.next());
        final List<Object> list = input.toList();
        assertEquals(3, list.size());
        assertSame(item, list.get(2));
        list.clear();
        list.add(null);
        final List<Object> empty = input.toList();
        empty.add(item);
        assertEquals(Collections.singletonList(null), list);
        assertEquals(List.of(item), empty);
        assertEquals(0, input.count());
    }

    @Test
    void concatSnapshotsRepeatedReferencesWithoutExpandingThem() throws IOException {
        final ProbeSource first = new ProbeSource(true);
        final Iterator<Integer, IOException> repeated = Iterator.concat(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, first.map(x -> x))));
        assertEquals(List.of(1), repeated.toList());
        repeated.closeResource();
        assertEquals(1, first.closes);

        final Multiset<Iterator<Integer, IOException>> inputs = new Multiset<>(LinkedHashMap.class);
        inputs.add(Iterator.just(3), Integer.MAX_VALUE);
        inputs.add(null, 4);
        inputs.add(Iterator.of(4, 5), 2);
        final Iterator<Integer, IOException> snapshot = Iterator.concat(inputs);
        inputs.clear();
        assertEquals(List.of(3, 4, 5), snapshot.toList());
        snapshot.closeResource();
    }

    @Test
    void concatCapturesNewMultisetEntriesBetweenTheSizeHintAndIteration() throws IOException {
        // Simulate the backing map growing after the distinct count was measured but before
        // the snapshot's iterator is opened. No mutation occurs during iteration.
        class GrowingMap extends LinkedHashMap<Iterator<Integer, IOException>, MutableInt> {
            boolean armed;

            @Override
            public java.util.Set<java.util.Map.Entry<Iterator<Integer, IOException>, MutableInt>> entrySet() {
                if (armed) {
                    armed = false;
                    put(Iterator.just(2), MutableInt.of(2));
                }
                return super.entrySet();
            }
        }
        final GrowingMap map = new GrowingMap();
        final Multiset<Iterator<Integer, IOException>> inputs = new Multiset<>(map);
        inputs.add(Iterator.just(1), 2);
        map.armed = true;
        final Iterator<Integer, IOException> snapshot = Iterator.concat(inputs);
        inputs.clear();
        assertEquals(List.of(1, 2), snapshot.toList());
        snapshot.closeResource();
    }

    @Test
    void concatStillProbesEveryOccurrenceOfACustomIteratorAndClosesItOnce() throws IOException {
        final ProbeSource source = new ProbeSource(false);
        source.onProbe = () -> source.available = true;
        final Iterator<Integer, IOException> repeated = Iterator.concat(Collections.nCopies(3, source));
        assertEquals(List.of(1), repeated.toList());
        assertEquals(4, source.probes);
        repeated.closeResource();
        assertEquals(1, source.closes);
    }

    @ParameterizedTest
    @ValueSource(strings = { "map", "filter", "defer", "mixed" })
    void nestedConcatTraversesAndClosesThroughInterveningWrappers(final String operation) throws IOException {
        final ProbeSource head = new ProbeSource(true);
        final ProbeSource tail = new ProbeSource(true);
        Iterator<Integer, IOException> output = Iterator.concat(head, Iterator.just(2));
        final int depth = 12_000;
        for (int i = 0; i < depth; i++) {
            final Iterator<Integer, IOException> previous = output;
            output = switch (operation) {
                case "map" -> Iterator.concat(previous.map(x -> x + 1));
                case "filter" -> Iterator.concat(previous.filter(x -> x > 0));
                case "defer" -> Iterator.defer(() -> Iterator.concat(previous));
                default -> Iterator.concat(Iterator.defer(() -> previous.map(x -> x + 1).filter(x -> x > 0)));
            };
        }
        final Iterator<Integer, IOException> joined = Iterator.concat(output, tail);
        final int increments = "map".equals(operation) || "mixed".equals(operation) ? depth : 0;
        assertEquals(1 + increments, joined.next());
        assertTrue(joined.hasNext());
        assertTrue(joined.hasNext());
        assertEquals(2 + increments, joined.next());
        assertEquals(1, joined.next());
        assertFalse(joined.hasNext());
        assertEquals(0, head.closes);
        joined.closeResource();
        output.closeResource();
        assertEquals(1, head.closes);
        assertEquals(1, tail.closes);
    }

    @Test
    void mixedConcatRetriesAfterARejectedValueAndCheckedFailures() throws IOException {
        final IOException mapperFailure = new IOException("mapper");
        final IOException filterFailure = new IOException("predicate");
        final Iterator<Integer, IOException> source = Iterator.of(1, 2, 3, 4, 5);
        Iterator<Integer, IOException> values = source.map(x -> {
            if (x == 1) {
                throw mapperFailure;
            }
            return x;
        }).filter(x -> {
            if (x == 3) {
                throw filterFailure;
            }
            return x != 2;
        });
        for (int i = 0; i < 256; i++) {
            final Iterator<Integer, IOException> previous = values;
            values = Iterator.concat(Iterator.defer(() -> previous.map(Object::toString)), Iterator.empty()).map(Integer::valueOf);
        }

        assertSame(mapperFailure, assertThrows(IOException.class, values::hasNext));
        assertSame(filterFailure, assertThrows(IOException.class, values::next));
        assertEquals(4, values.next());
        assertEquals(List.of(5), values.toList());
        values.closeResource();
    }

    @Test
    void closingUnvisitedWrappedConcatsReachesEverySourceEvenAfterFailure() {
        final RuntimeException first = new IllegalStateException("first");
        final RuntimeException last = new IllegalArgumentException("last");
        final AtomicInteger closes = new AtomicInteger();
        Iterator<String, Exception> result = closeFailingIterator(closes, first);
        for (int i = 0; i < 12_000; i++) {
            result = Iterator.concat(result.map(String::trim).filter(x -> true), closeTrackingIterator(closes));
        }
        final Iterator<String, Exception> joined = Iterator.concat(result, closeFailingIterator(closes, last));
        assertSame(first, assertThrows(IllegalStateException.class, joined::closeResource));
        assertArrayEquals(new Throwable[] { last }, first.getSuppressed());
        assertEquals(12_002, closes.get());
        joined.closeResource();
        assertEquals(12_002, closes.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void concatResumesAfterAProbeReadsThroughANestedOrOuterAlias(final boolean firstPresent) throws IOException {
        for (final boolean nested : new boolean[] { false, true }) {
            final ProbeSource source = new ProbeSource(firstPresent);
            final Iterator<Integer, IOException> child = Iterator.concat(source, Iterator.of(2, 3));
            final Iterator<Integer, IOException> outer = Iterator.concat(List.of(child, Iterator.of(4)));
            source.onProbe = () -> assertEquals(firstPresent ? 1 : 2, (nested ? child : outer).next());

            assertTrue(outer.hasNext());
            assertTrue(outer.hasNext());
            assertEquals(firstPresent ? List.of(2, 3, 4) : List.of(3, 4), outer.toList());
            assertEquals(0, source.closes);
            outer.closeResource();
            child.closeResource();
            assertEquals(1, source.closes);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void concatHandlesAProbeThatExhaustsTheNestedPath(final boolean closeChild) throws IOException {
        final ProbeSource source = new ProbeSource(false);
        final Iterator<Integer, IOException> child = Iterator.concat(source);
        final Iterator<Integer, IOException> outer = Iterator.concat(child);
        source.onProbe = () -> {
            if (closeChild) {
                child.closeResource();
            }
            assertFalse(outer.hasNext());
        };

        assertFalse(outer.hasNext());
        assertThrows(NoSuchElementException.class, outer::next);
        assertEquals(closeChild ? 1 : 2, source.probes);
        outer.closeResource();
        assertEquals(1, source.closes);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void caughtNestedProbeFailureDoesNotDiscardTheOriginalAnswer(final boolean firstPresent) throws IOException {
        final IOException failure = new IOException("nested check");
        final ProbeSource source = new ProbeSource(firstPresent);
        final Iterator<Integer, IOException> child = Iterator.concat(source);
        final Iterator<Integer, IOException> outer = Iterator.concat(child, Iterator.of(2));
        final Iterator<Integer, IOException> wrapper = Iterator.concat(outer);
        source.onProbe = () -> {
            source.onProbe = () -> {
                throw failure;
            };
            assertSame(failure, assertThrows(IOException.class, wrapper::hasNext));
        };

        assertEquals(firstPresent ? 1 : 2, outer.next());
        assertEquals(2, source.probes);
        assertEquals(firstPresent ? List.of(2) : List.of(), wrapper.toList());
        wrapper.closeResource();
    }

    @Test
    void concatKeepsTheNestedPositiveProbeIfTheOuterCheckThrows() throws IOException {
        final IOException transientFailure = new IOException("retry");
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> child = Iterator.concat(source);
        final Iterator<Integer, IOException> outer = Iterator.concat(child, Iterator.of(2));
        source.onProbe = () -> {
            assertTrue(child.hasNext());
            throw transientFailure;
        };

        assertSame(transientFailure, assertThrows(IOException.class, outer::hasNext));
        assertTrue(outer.hasNext());
        assertEquals(1, outer.next());
        assertEquals(2, source.probes);
        assertEquals(2, outer.next());
        assertFalse(outer.hasNext());
        assertEquals(3, source.probes);
        outer.closeResource();
    }

    @Test
    public void concatRemembersEndOfLastSourceUntilClosed() throws Exception {
        final AtomicInteger checks = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<String, IOException> tail = new Iterator<>() {
            @Override
            public boolean hasNext() throws IOException {
                if (checks.incrementAndGet() != 1) {
                    throw new IOException("source already exhausted");
                }
                return false;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }

            @Override
            protected void closeResourceInternal() {
                closes.incrementAndGet();
            }
        };

        final Iterator<String, IOException> joined = Iterator.concat(Iterator.of("first"), tail);
        assertEquals("first", joined.next());
        assertFalse(joined.hasNext());
        assertFalse(joined.hasNext());
        assertThrows(NoSuchElementException.class, joined::next);
        assertEquals(1, checks.get());
        assertEquals(0, closes.get());
        joined.closeResource();
        assertEquals(1, closes.get());
    }

    private static Iterator<Integer, IOException> checkedChain(Iterator<Integer, IOException> source, final int depth, final String kind) {
        for (int i = 0; i < depth; i++) {
            source = "map".equals(kind) || ("mixed".equals(kind) && (i & 1) == 0) ? source.map(value -> value) : source.filter(value -> true);
        }
        return source;
    }

    @ParameterizedTest
    @ValueSource(strings = { "map", "filter", "mixed" })
    void deepTransformChainsReadAndCloseAnOwnedSourceExactlyOnce(final String kind) throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> middle = checkedChain(source, 15_000, kind);
        final Iterator<Integer, IOException> output = checkedChain(middle, 15_000, kind);
        assertEquals(1, output.next());
        assertEquals("map".equals(kind) ? 0 : 1, source.probes);
        assertFalse(output.hasNext());
        assertFalse(middle.hasNext());
        assertFalse(output.hasNext());
        assertEquals("map".equals(kind) ? 1 : 2, source.probes);
        assertEquals(0, source.closes);

        output.closeResource();
        middle.closeResource();
        assertEquals(1, source.closes);
        assertThrows(NoSuchElementException.class, output::next);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 200 })
    void recursiveSelectionCannotStealAnotherMatchOrClearAnOuterClaim(final int depth) throws IOException {
        final AtomicReference<Iterator<Integer, IOException>> outer = new AtomicReference<>();
        final AtomicReference<Iterator<Integer, IOException>> sibling = new AtomicReference<>();
        final Iterator<Integer, IOException> shared = checkedChain(Iterator.of(1, 2, 3), depth, "mixed").filter(value -> {
            assertThrows(IllegalStateException.class, outer.get()::hasNext);
            assertThrows(IllegalStateException.class, sibling.get()::next);
            return value != 2;
        });
        outer.set(checkedChain(shared, depth, "mixed"));
        sibling.set(checkedChain(shared, depth, "filter"));

        assertEquals(1, outer.get().next());
        assertEquals(3, sibling.get().next());
        assertFalse(outer.get().hasNext());
        outer.get().closeResource();
        sibling.get().closeResource();
    }

    @Test
    void deepSelectionPreservesEarlierPrefetchAfterRejectionAndCheckedFailure() throws IOException {
        final IOException failure = new IOException("predicate");
        final Iterator<Integer, IOException> earlier = checkedChain(Iterator.of(1, 2, 3, null, 5), 200, "mixed");
        final Iterator<Integer, IOException> output = checkedChain(earlier.filter(value -> {
            if (value != null && (value == 1 || value == 3)) {
                assertTrue(earlier.hasNext());
                if (value == 3) {
                    throw failure;
                }
                return false;
            }
            return true;
        }), 200, "mixed");

        assertEquals(2, output.next());
        assertSame(failure, assertThrows(IOException.class, output::next));
        assertTrue(output.hasNext());
        assertEquals(5, earlier.next());
        assertNull(output.next());
        assertFalse(output.hasNext());
        output.closeResource();
    }

    @Test
    void deepMapPreservesDirectReadsAndTheResultOfASelfClosingMapper() throws IOException {
        final IOException failure = new IOException("mapper");
        final AtomicReference<Iterator<Integer, IOException>> outer = new AtomicReference<>();
        final Iterator<Integer, IOException> source = Iterator.of(1, 2, 3);
        final Iterator<Integer, IOException> middle = checkedChain(source, 300, "map").map(value -> {
            if (value == 1) {
                throw failure;
            }
            return value + 10;
        });
        outer.set(checkedChain(middle, 300, "map").map(value -> {
            outer.get().closeResource();
            return value + 20;
        }));

        assertSame(failure, assertThrows(IOException.class, outer.get()::next));
        assertEquals(32, outer.get().next());
        assertFalse(outer.get().hasNext());
        assertFalse(middle.hasNext());
        assertEquals(3, source.next());
    }

    @Test
    void deepFilterReleasesActiveSelectionsAfterASourceFailure() throws IOException {
        final IOException failure = new IOException("source");
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> lower = checkedChain(source, 500, "mixed");
        final Iterator<Integer, IOException> upper = checkedChain(lower, 500, "filter");
        source.onProbe = () -> {
            assertThrows(IllegalStateException.class, lower::next);
            throw failure;
        };

        assertSame(failure, assertThrows(IOException.class, upper::hasNext));
        assertTrue(lower.hasNext());
        assertEquals(1, upper.count());
        assertFalse(lower.hasNext());
        upper.closeResource();
        assertEquals(1, source.closes);
    }

    @Test
    void deepMapProbeSeesAnAliasClosedByTheSource() throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> middle = checkedChain(source, 100, "map");
        final Iterator<Integer, IOException> outer = checkedChain(middle, 200, "map");
        source.onProbe = middle::closeResource;

        assertFalse(outer.hasNext());
        assertThrows(NoSuchElementException.class, outer::next);
        assertEquals(1, source.probes);
        outer.closeResource();
        assertEquals(1, source.closes);
    }

    @Test
    void directMapAppliesEachTypeChangingFunctionInOrderAcrossBlocks() throws IOException {
        Iterator<String, IOException> output = Iterator.of("0");
        final AtomicInteger calls = new AtomicInteger();
        for (int i = 0; i < 130; i++) {
            final int index = i;
            output = output.map(Integer::parseInt).map(value -> {
                assertEquals(index, value);
                calls.incrementAndGet();
                return Integer.toString(value + 1);
            });
        }
        assertEquals("130", output.next());
        assertEquals(130, calls.get());
        output.closeResource();
    }

    @Test
    void deepFilterCloseReleasesTheUnresolvedChainEvenWhenCleanupFails() throws IOException {
        final AtomicReference<Iterator<Integer, IOException>> outer = new AtomicReference<>();
        final IllegalStateException failure = new IllegalStateException("cleanup");
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<Integer, IOException> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                outer.get().closeResource();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Closed source read");
            }

            @Override
            protected void closeResourceInternal() {
                closes.incrementAndGet();
                assertThrows(NoSuchElementException.class, outer.get()::next);
                throw failure;
            }
        };

        outer.set(checkedChain(source, 30_000, "mixed"));
        assertSame(failure, assertThrows(IllegalStateException.class, outer.get()::hasNext));
        assertFalse(outer.get().hasNext());
        outer.get().closeResource();
        assertEquals(1, closes.get());
    }

    @Test
    public void testAdvanceAndCount() throws Exception {
        Iterator<String, Exception> iter = Iterator.of("one", "two", "three", "four");
        iter.advance(2);
        assertEquals("three", iter.next());
        Iterator<String, Exception> zero = Iterator.of("one", "two");
        zero.advance(0);
        assertEquals("one", zero.next());
        Iterator<String, Exception> negative = Iterator.of("one", "two");
        negative.advance(-1);
        assertEquals("one", negative.next());
        Iterator<String, Exception> pastEnd = Iterator.of("one", "two");
        pastEnd.advance(10);
        assertFalse(pastEnd.hasNext());
        Iterator<String, Exception> exact = Iterator.of("one", "two", "three");
        exact.advance(3);
        assertFalse(exact.hasNext());

        assertEquals(0, Iterator.<String, Exception> empty().count());
        Iterator<String, Exception> partial = Iterator.of("one", "two", "three", "four");
        partial.next();
        partial.next();
        assertEquals(2, partial.count());
        Iterator<String, Exception> consumed = Iterator.of("one", "two");
        consumed.count();
        assertEquals(0, consumed.count());
        Iterator<String, Exception> afterAdvance = Iterator.of("A", "B", "C", "D", "E");
        afterAdvance.advance(2);
        assertEquals(3, afterAdvance.count());
    }

    @Test
    public void testClose() throws Exception {
        AtomicInteger closeCount = new AtomicInteger();
        Iterator<String, Exception> iter = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }

            @Override
            protected void closeResourceInternal() {
                closeCount.incrementAndGet();
            }
        };
        iter.closeResource();
        iter.closeResource();
        iter.closeResource();
        assertEquals(1, closeCount.get());

        AtomicBoolean closed = new AtomicBoolean();
        Iterator<Integer, Exception> closable = new Iterator<>() {
            private final Iterator<Integer, Exception> internal = Iterator.of(1, 2, 3);

            @Override
            public boolean hasNext() throws Exception {
                return internal.hasNext();
            }

            @Override
            public Integer next() throws Exception {
                return internal.next();
            }

            @Override
            protected void closeResourceInternal() {
                closed.set(true);
            }
        };
        try {
            assertEquals(3, closable.count());
            closable.closeResource();
        } catch (Throwable e) {
            fail("Should not throw exception on close");
        }
        assertTrue(closed.get());
    }

    @Test
    public void testConcat() throws Exception {
        @SuppressWarnings("unchecked")
        Iterator<String, Exception> empty = Iterator.concat();
        assertFalse(empty.hasNext());
        assertEquals(List.of("one", "two"), Iterator.concat(Iterator.of("one", "two")).toList());
        assertEquals(List.of("one", "two", "three", "four", "five"),
                Iterator.concat(Iterator.of("one", "two"), Iterator.of("three"), Iterator.of("four", "five")).toList());
        assertEquals(List.of("one", "two"),
                Iterator.concat(Iterator.empty(), Iterator.of("one"), Iterator.empty(), Iterator.of("two"), Iterator.empty()).toList());
        assertFalse(Iterator.concat((List<Iterator<String, Exception>>) null).hasNext());
        assertFalse(Iterator.concat(Collections.emptyList()).hasNext());
        assertEquals(List.of("one", "two", "three", "four", "five"),
                Iterator.concat(Arrays.asList(Iterator.of("one", "two"), Iterator.of("three"), Iterator.of("four", "five"))).toList());
        assertEquals(List.of("one"), Iterator.concat(null, Iterator.of("one"), null).toList());
        assertEquals(List.of("two"), Iterator.concat(Arrays.asList(null, Iterator.of("two"), null)).toList());

        Iterator<String, Exception> multiHasNext = Iterator.concat(Arrays.asList(Iterator.of("one"), Iterator.of("two")));
        assertTrue(multiHasNext.hasNext());
        assertTrue(multiHasNext.hasNext());
        assertEquals("one", multiHasNext.next());

        AtomicInteger closeCount = new AtomicInteger();
        Iterator<String, Exception> concatenated = Iterator.concat(closeTrackingIterator(closeCount), closeTrackingIterator(closeCount));
        assertTrue(concatenated.hasNext());
        concatenated.closeResource();
        assertEquals(2, closeCount.get());
        assertFalse(concatenated.hasNext());
        assertThrows(NoSuchElementException.class, concatenated::next);

        AtomicInteger failingCloses = new AtomicInteger();
        RuntimeException primary = new RuntimeException("primary");
        RuntimeException secondary = new RuntimeException("secondary");
        Iterator<String, Exception> failing = Iterator.concat(closeFailingIterator(failingCloses, primary), closeFailingIterator(failingCloses, primary),
                closeFailingIterator(failingCloses, secondary), closeTrackingIterator(failingCloses));
        RuntimeException thrown = assertThrows(RuntimeException.class, failing::closeResource);
        assertSame(primary, thrown);
        assertEquals(4, failingCloses.get());
        assertArrayEquals(new Throwable[] { secondary }, thrown.getSuppressed());
    }

    // defer

    private static Iterator<Integer, IOException> deferredLayers(Iterator<Integer, IOException> source, final int count) {
        for (int i = 0; i < count; i++) {
            final Iterator<Integer, IOException> previous = source;
            source = Iterator.defer(() -> previous);
        }
        return source;
    }

    private static Object readDeferred(final Iterator<Integer, IOException> source, final String operation) throws IOException {
        return switch (operation) {
            case "hasNext" -> source.hasNext();
            case "next" -> source.next();
            case "advance" -> source.advanceReportingEnd(2);
            case "count" -> source.count();
            case "remaining" -> source.remainingForCount();
            case "atomic" -> source.supportsFailureAtomicAdvance();
            case "cycle" -> source.tryCountCyclePrefix(1, 2);
            default -> throw new AssertionError(operation);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = { "hasNext", "next", "advance", "count", "remaining", "atomic", "cycle" })
    void deepDeferredLayersRetainTheirAliasesAndBulkOperations(final String operation) throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> middle = deferredLayers(source, 15_000);
        final Iterator<Integer, IOException> outer = deferredLayers(middle, 15_000);
        final Object expected = switch (operation) {
            case "hasNext", "advance" -> true;
            case "next" -> 1;
            case "count" -> 1L;
            case "atomic" -> false;
            default -> -1L;
        };

        assertEquals(expected, readDeferred(outer, operation));
        assertEquals(0, source.closes);
        if ("hasNext".equals(operation)) {
            assertEquals(1, middle.next(), "A warm outer layer does not own the middle layer's cursor");
        }
        outer.closeResource();
        assertFalse(middle.hasNext());
        middle.closeResource();
        assertEquals(1, source.closes);
    }

    @ParameterizedTest
    @ValueSource(strings = { "hasNext", "next", "advance", "count", "remaining", "atomic", "cycle" })
    void deferredCycleRetriesOnlyTheSupplierClosingTheLoop(final String operation) throws IOException {
        final AtomicReference<Iterator<Integer, IOException>> owner = new AtomicReference<>();
        final AtomicInteger outerCalls = new AtomicInteger();
        final AtomicInteger innerCalls = new AtomicInteger();
        final Iterator<Integer, IOException> inner = Iterator.defer(() -> innerCalls.incrementAndGet() == 1 ? owner.get() : Iterator.of(1, 2));
        final Iterator<Integer, IOException> middle = deferredLayers(inner, 120);
        final Iterator<Integer, IOException> outer = Iterator.defer(() -> {
            outerCalls.incrementAndGet();
            return middle;
        });
        owner.set(outer);

        outer.advance(0);
        assertEquals(0, outerCalls.get());
        assertThrows(IllegalStateException.class, () -> readDeferred(outer, operation));
        assertEquals(1, middle.next());
        assertEquals(2, outer.next());
        assertEquals(1, outerCalls.get());
        assertEquals(2, innerCalls.get());
        outer.closeResource();
    }

    @Test
    void deferredCycleThroughAMapAndFilterDoesNotCloseTheRetryableOwner() throws IOException {
        final AtomicReference<Iterator<Integer, IOException>> owner = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer, IOException> outer = Iterator
                .defer(() -> calls.incrementAndGet() == 1 ? owner.get().filter(value -> true).map(value -> value) : Iterator.just(7));
        owner.set(outer);
        assertThrows(IllegalStateException.class, outer::hasNext);
        assertEquals(7, outer.next());
        assertEquals(2, calls.get());
        outer.closeResource();
    }

    @Test
    void deferredConcatDeliversTheValidPrefixBeforeRejectingACyclicSuffix() throws IOException {
        final AtomicReference<Iterator<Integer, IOException>> owner = new AtomicReference<>();
        final ProbeSource suffix = new ProbeSource(true);
        final Iterator<Integer, IOException> outer = Iterator.defer(() -> Iterator.concat(Iterator.just(7), owner.get().map(value -> value), suffix));
        owner.set(outer);
        assertEquals(7, outer.next());
        assertThrows(IllegalStateException.class, outer::hasNext);
        assertThrows(IllegalStateException.class, outer::next);
        assertEquals(0, suffix.probes);
        outer.closeResource();
        assertFalse(outer.hasNext());
        assertEquals(1, suffix.closes);
    }

    @Test
    void deferredConcatStillAllowsAProbeToAdvanceTheOuterCursor() throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> outer = Iterator.concat(deferredLayers(source, 120), Iterator.just(2));
        source.onProbe = () -> assertEquals(1, outer.next());
        assertEquals(2, outer.next());
        assertFalse(outer.hasNext());
        outer.closeResource();
        assertEquals(1, source.closes);
    }

    @Test
    void closingAMiddleDeferredAliasDuringAProbeInvalidatesTheResolvedTail() throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final Iterator<Integer, IOException> middle = deferredLayers(source, 120);
        final Iterator<Integer, IOException> outer = deferredLayers(middle, 120);
        assertEquals(-1, outer.remainingForCount());
        source.onProbe = middle::closeResource;
        assertFalse(outer.hasNext());
        assertThrows(NoSuchElementException.class, outer::next);
        assertEquals(0, outer.count());
        assertEquals(1, source.probes);
        assertEquals(1, source.closes);
        outer.closeResource();
    }

    @Test
    void closingAMiddleDeferredAliasAfterFailedAcquisitionDoesNotRetryIt() {
        final AtomicInteger attempts = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException();
        final Iterator<Integer, IOException> middle = Iterator.defer(() -> {
            attempts.incrementAndGet();
            throw failure;
        });
        final Iterator<Integer, IOException> outer = deferredLayers(middle, 120);
        assertSame(failure, assertThrows(IllegalStateException.class, outer::next));
        middle.closeResource();
        assertThrows(NoSuchElementException.class, outer::next);
        assertEquals(1, attempts.get());
        outer.closeResource();
    }

    @ParameterizedTest
    @ValueSource(strings = { "map", "filter", "mixed" })
    void deepDeferredMapsAndFiltersSelectInSourceOrder(final String kind) throws IOException {
        final ProbeSource source = new ProbeSource(true);
        Iterator<Integer, IOException> outer = source;
        int expected = 1;
        for (int i = 0; i < 30_000; i++) {
            final Iterator<Integer, IOException> previous = outer;
            final boolean mapped = "map".equals(kind) || ("mixed".equals(kind) && (i & 1) == 0);
            if (mapped) {
                expected++;
            }
            outer = Iterator.defer(() -> mapped ? previous.map(value -> value + 1) : previous.filter(value -> value > 0));
        }

        assertEquals(expected, outer.next());
        assertEquals("map".equals(kind) ? 0 : 1, source.probes);
        assertFalse(outer.hasNext());
        outer.closeResource();
        assertEquals(1, source.closes);
    }

    @Test
    void recursiveSupplierReturningAMappedAliasDoesNotCloseItsOwnRetry() {
        final AtomicReference<Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
        final AtomicReference<Iterator<Integer, RuntimeException>> alias = new AtomicReference<>();
        final AtomicReference<IllegalStateException> recursive = new AtomicReference<>();
        final AtomicInteger attempts = new AtomicInteger();
        owner.set(Iterator.defer(() -> {
            if (attempts.incrementAndGet() == 1) {
                recursive.set(assertThrows(IllegalStateException.class, owner.get()::hasNext));
                return alias.get();
            }
            return Iterator.just(7);
        }));
        alias.set(owner.get().map(value -> value + 1));

        final IllegalStateException first = assertThrows(IllegalStateException.class, owner.get()::next);
        assertSame(recursive.get(), first);
        assertEquals(8, alias.get().next());
        assertEquals(2, attempts.get());
        alias.get().closeResource();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void deferredGapSkipsObserveCloseOfAnActiveParentDuringAcquisition(final boolean closeParent) throws IOException {
        final ProbeSource source = new ProbeSource(true);
        final AtomicReference<Iterator<Integer, IOException>> toClose = new AtomicReference<>();
        final Iterator<Integer, IOException> inner = Iterator.defer(() -> {
            toClose.get().closeResource();
            return source;
        });
        final Iterator<Integer, IOException> middle = deferredLayers(inner, 12);
        final Iterator<Integer, IOException> outer = deferredLayers(middle, 12);
        toClose.set(closeParent ? middle : inner);

        assertEquals(closeParent, outer.advanceReportingEnd(1));
        assertEquals(0, source.probes);
        assertEquals(1, source.closes);
        assertFalse(outer.hasNext());
        outer.closeResource();
    }

    @Test
    void mixedDeferredWrappersPreserveNarrowedTypesAndCheckedFailures() throws Exception {
        final IOException failure = new IOException("mapper");
        final Iterator<Integer, IOException> source = Iterator.of(1, 2);
        final Iterator<Number, IOException> numbers = Iterator.defer(() -> source.map(value -> {
            if (value == 1) {
                throw failure;
            }
            return value;
        }));
        final Iterator<Object, Exception> objects = Iterator.defer(() -> numbers.filter(value -> value.intValue() > 0));
        final Iterator<String, Exception> text = objects.map(Object::toString);

        assertSame(failure, assertThrows(IOException.class, text::hasNext));
        assertEquals("2", text.next());
        assertFalse(text.hasNext());
        text.closeResource();
    }

    @Test
    public void testDefer() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Iterator<String, Exception> iter = Iterator.defer(() -> {
            calls.incrementAndGet();
            return Iterator.of("one", "two");
        });
        assertEquals(0, calls.get());
        assertTrue(iter.hasNext());
        assertEquals(1, calls.get());
        assertEquals("one", iter.next());
        assertEquals(List.of("two"), iter.toList());
        assertEquals(1, calls.get());

        AtomicBoolean onNext = new AtomicBoolean();
        Iterator<String, Exception> nextInit = Iterator.defer(() -> {
            onNext.set(true);
            return Iterator.of("one");
        });
        assertEquals("one", nextInit.next());
        assertTrue(onNext.get());

        AtomicBoolean onAdvance = new AtomicBoolean();
        Iterator<String, Exception> advanceInit = Iterator.defer(() -> {
            onAdvance.set(true);
            return Iterator.of("one", "two", "three");
        });
        advanceInit.advance(1);
        assertTrue(onAdvance.get());
        assertEquals("two", advanceInit.next());

        AtomicBoolean onCount = new AtomicBoolean();
        Iterator<String, Exception> countInit = Iterator.defer(() -> {
            onCount.set(true);
            return Iterator.of("one", "two");
        });
        assertEquals(2, countInit.count());
        assertTrue(onCount.get());

        AtomicBoolean skipAdvance = new AtomicBoolean();
        Iterator<String, Exception> advanceZero = Iterator.defer(() -> {
            skipAdvance.set(true);
            return Iterator.of("one");
        });
        advanceZero.advance(0);
        assertFalse(skipAdvance.get());

        Iterator<String, Exception> deferred = Iterator.defer(() -> Iterator.of("A", "B", "C", "D"));
        deferred.advance(1);
        assertEquals("B", deferred.next());
        assertEquals(2, deferred.count());

        AtomicInteger attempts = new AtomicInteger();
        Iterator<String, Exception> retry = Iterator.defer(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return Iterator.just("value");
        });
        assertEquals("first attempt", assertThrows(IllegalStateException.class, retry::hasNext).getMessage());
        assertTrue(retry.hasNext());
        assertEquals("value", retry.next());
        assertEquals(2, attempts.get());

        IllegalStateException nullResult = assertThrows(IllegalStateException.class, () -> Iterator.defer(() -> null).hasNext());
        assertEquals("Iterator supplier returned null", nullResult.getMessage());
        assertThrows(IllegalArgumentException.class, () -> Iterator.defer(null));

        AtomicBoolean initialized = new AtomicBoolean();
        AtomicBoolean closed = new AtomicBoolean();
        Iterator<String, Exception> closedBeforeInit = Iterator.defer(() -> {
            initialized.set(true);
            return new Iterator<String, Exception>() {
                @Override
                public boolean hasNext() {
                    return false;
                }

                @Override
                public String next() {
                    throw new NoSuchElementException();
                }

                @Override
                protected void closeResourceInternal() {
                    closed.set(true);
                }
            };
        });
        closedBeforeInit.closeResource();
        assertFalse(initialized.get());
        assertFalse(closed.get());
        // After close a deferred iterator reports itself exhausted, exactly as concat/filter/map do,
        // and it still must never invoke the supplier.
        assertFalse(closedBeforeInit.hasNext());
        assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, assertThrows(NoSuchElementException.class, closedBeforeInit::next).getMessage());
        closedBeforeInit.advance(5);
        assertEquals(0, closedBeforeInit.count());
        assertFalse(initialized.get());

        AtomicBoolean closedAfterInit = new AtomicBoolean();
        Iterator<String, Exception> afterInit = Iterator.defer(() -> new Iterator<String, Exception>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }

            @Override
            protected void closeResourceInternal() {
                closedAfterInit.set(true);
            }
        });
        afterInit.hasNext();
        afterInit.closeResource();
        assertTrue(closedAfterInit.get());
        assertFalse(afterInit.hasNext());
        assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, assertThrows(NoSuchElementException.class, afterInit::next).getMessage());
        afterInit.advance(3);
        assertEquals(0, afterInit.count());
    }

    @Test
    public void testDeferClosesResourceWhenSupplierClosesWrapper() throws Exception {
        for (int operation = 0; operation < 5; operation++) {
            final AtomicInteger closed = new AtomicInteger();
            final AtomicInteger accessed = new AtomicInteger();
            final AtomicReference<Iterator<String, RuntimeException>> reference = new AtomicReference<>();
            final Iterator<String, RuntimeException> deferred = Iterator.defer(() -> {
                reference.get().closeResource();
                // Explicit types keep supplier inference compatible with the Eclipse compiler.
                return new Iterator<String, RuntimeException>() {
                    @Override
                    public boolean hasNext() {
                        accessed.incrementAndGet();
                        return false;
                    }

                    @Override
                    public String next() {
                        accessed.incrementAndGet();
                        return "unexpected";
                    }

                    @Override
                    protected void closeResourceInternal() {
                        closed.incrementAndGet();
                    }
                };
            });
            reference.set(deferred);
            switch (operation) {
                case 0 -> assertFalse(deferred.hasNext());
                case 1 -> assertThrows(NoSuchElementException.class, deferred::next);
                case 2 -> deferred.advance(1);
                case 3 -> assertEquals(0, deferred.count());
                case 4 -> assertFalse(deferred.supportsFailureAtomicAdvance());
                default -> throw new AssertionError();
            }
            deferred.closeResource();
            assertEquals(1, closed.get(), "Newly acquired resource must be closed exactly once");
            assertEquals(0, accessed.get(), "Closed wrapper must not access the supplied iterator");
            assertFalse(deferred.hasNext());
        }
    }

    @Test
    public void testDeferPreservesCleanupFailureAfterSupplierClosesWrapper() {
        for (int operation = 0; operation < 5; operation++) {
            final AtomicInteger closed = new AtomicInteger();
            final AssertionError closeFailure = new AssertionError("Abandoned iterator close failed");
            final AtomicReference<Iterator<String, RuntimeException>> reference = new AtomicReference<>();
            final Iterator<String, RuntimeException> deferred = Iterator.defer(() -> {
                reference.get().closeResource();
                return new Iterator<String, RuntimeException>() {
                    @Override
                    public boolean hasNext() {
                        throw new AssertionError("Closed wrapper must not access the supplied iterator");
                    }

                    @Override
                    public String next() {
                        throw new AssertionError("Closed wrapper must not access the supplied iterator");
                    }

                    @Override
                    protected void closeResourceInternal() {
                        closed.incrementAndGet();
                        throw closeFailure;
                    }
                };
            });
            reference.set(deferred);
            final AssertionError failure = switch (operation) {
                case 0 -> assertThrows(AssertionError.class, deferred::hasNext);
                case 1 -> assertThrows(AssertionError.class, deferred::next);
                case 2 -> assertThrows(AssertionError.class, () -> deferred.advance(1));
                case 3 -> assertThrows(AssertionError.class, deferred::count);
                case 4 -> assertThrows(AssertionError.class, deferred::supportsFailureAtomicAdvance);
                default -> throw new AssertionError();
            };
            assertSame(closeFailure, failure);
            deferred.closeResource();
            assertEquals(1, closed.get());
            assertFalse(deferred.hasNext());
            assertThrows(NoSuchElementException.class, deferred::next);
            deferred.advance(1);
            assertEquals(0, deferred.count());
        }
    }

    @Test
    public void testDeferRejectsRecursiveInitializationAndCanRetry() {
        for (int scenario = 0; scenario < 5; scenario++) {
            final boolean catchRecursiveFailure = scenario != 0;
            final boolean returnSelf = scenario == 3;
            final boolean returnNull = scenario == 4;
            final AssertionError closeFailure = scenario == 2 ? new AssertionError("Abandoned iterator close failed") : null;
            final AtomicInteger attempts = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final AtomicReference<Iterator<String, RuntimeException>> reference = new AtomicReference<>();
            final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
            final Iterator<String, RuntimeException> deferred = Iterator.defer(() -> {
                if (attempts.incrementAndGet() > 1) {
                    return Iterator.just("recovered");
                }
                try {
                    reference.get().hasNext();
                    fail("Recursive initialization must throw before reinvoking the supplier");
                } catch (final IllegalStateException failure) {
                    recursiveFailure.set(failure);
                    if (!catchRecursiveFailure) {
                        throw failure;
                    }
                }
                if (returnSelf) {
                    return reference.get();
                }
                if (returnNull) {
                    return null;
                }
                return new Iterator<String, RuntimeException>() {
                    @Override
                    public boolean hasNext() {
                        return false;
                    }

                    @Override
                    public String next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected void closeResourceInternal() {
                        closed.incrementAndGet();
                        if (closeFailure != null) {
                            throw closeFailure;
                        }
                    }
                };
            });
            reference.set(deferred);
            final IllegalStateException failure = assertThrows(IllegalStateException.class, deferred::hasNext);
            assertSame(recursiveFailure.get(), failure);
            assertEquals(1, attempts.get());
            assertEquals(catchRecursiveFailure && !returnSelf && !returnNull ? 1 : 0, closed.get());
            assertArrayEquals(closeFailure == null ? new Throwable[0] : new Throwable[] { closeFailure }, failure.getSuppressed());
            assertEquals("recovered", deferred.next());
            assertEquals(2, attempts.get());
            deferred.closeResource();
            assertEquals(catchRecursiveFailure && !returnSelf && !returnNull ? 1 : 0, closed.get());
        }
    }

    // A fatal failure while closing the abandoned iterator propagates instead of being suppressed, as in ObjIteratorEx.defer.
    @Test
    @SuppressWarnings("removal")
    public void testDeferFatalAbandonedCloseFailurePropagatesWithRecursiveFailure() {
        // Construct sentinels directly; never exhaust heap/stack space or stop a real thread.
        for (final Error closeFailure : new Error[] { new ThreadDeath(), new OutOfMemoryError("close failed"), new StackOverflowError("close failed") }) {
            final AtomicInteger attempts = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final AtomicReference<Iterator<String, RuntimeException>> reference = new AtomicReference<>();
            final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
            final Iterator<String, RuntimeException> deferred = Iterator.defer(() -> {
                if (attempts.incrementAndGet() > 1) {
                    return Iterator.just("recovered");
                }
                recursiveFailure.set(assertThrows(IllegalStateException.class, reference.get()::hasNext));
                return new Iterator<String, RuntimeException>() {
                    @Override
                    public boolean hasNext() {
                        return false;
                    }

                    @Override
                    public String next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected void closeResourceInternal() {
                        closed.incrementAndGet();
                        throw closeFailure;
                    }
                };
            });
            reference.set(deferred);

            assertSame(closeFailure, assertThrows(Error.class, deferred::hasNext));
            assertArrayEquals(new Throwable[] { recursiveFailure.get() }, closeFailure.getSuppressed());
            assertEquals(0, recursiveFailure.get().getSuppressed().length);
            assertEquals(1, closed.get());
            // Creation stays retryable after a fatal close failure, exactly as after an ordinary one.
            assertEquals("recovered", deferred.next());
            assertEquals(2, attempts.get());
            deferred.closeResource();
            assertEquals(1, closed.get());
        }
    }

    @Test
    public void testDeferRejectsSelfReturnAndCanRetry() {
        for (int operation = 0; operation < 5; operation++) {
            final AtomicInteger attempts = new AtomicInteger();
            final AtomicReference<Iterator<String, RuntimeException>> reference = new AtomicReference<>();
            final Iterator<String, RuntimeException> deferred = Iterator
                    .defer(() -> attempts.incrementAndGet() == 1 ? reference.get() : Iterator.just("recovered"));
            reference.set(deferred);

            // No-op advances must leave the supplier untouched, including an invalid first result.
            deferred.advance(0);
            deferred.advance(-1);
            assertEquals(0, attempts.get());
            switch (operation) {
                case 0 -> assertThrows(IllegalStateException.class, deferred::hasNext);
                case 1 -> assertThrows(IllegalStateException.class, deferred::next);
                case 2 -> assertThrows(IllegalStateException.class, () -> deferred.advance(1));
                case 3 -> assertThrows(IllegalStateException.class, deferred::count);
                case 4 -> assertThrows(IllegalStateException.class, deferred::supportsFailureAtomicAdvance);
                default -> throw new AssertionError();
            }
            assertEquals(1, attempts.get());
            assertEquals("recovered", deferred.next());
            assertEquals(2, attempts.get());
            assertFalse(deferred.hasNext());
            deferred.closeResource();
        }
    }

    @Test
    public void testEmpty() throws Exception {
        Iterator<String, Exception> iter = Iterator.empty();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testEmpty_SharedInstanceHoldsNoUserDataAndClosingItReleasesNothing() throws Exception {
        final Iterator<String, Exception> first = Iterator.empty();
        final Iterator<String, Exception> second = Iterator.empty();
        assertSame(first, second);

        final List<String> fieldNames = new ArrayList<>();
        for (final java.lang.reflect.Field field : Throwables.Iterator.class.getDeclaredFields()) {
            if (!field.isSynthetic()) {
                fieldNames.add(field.getName());
            }
        }
        assertEquals(1, fieldNames.size());
        assertEquals("isClosed", fieldNames.get(0));

        // The anonymous empty subclass adds no state of its own, so `isClosed` is the entire mutable state of
        // the shared instance - which is both the "holds no user data" half of the contract and what makes the
        // reset in the finally below a complete undo.
        for (final java.lang.reflect.Field field : first.getClass().getDeclaredFields()) {
            assertTrue(field.isSynthetic(), "the shared empty iterator must hold no state of its own: " + field);
        }

        final java.lang.reflect.Field isClosed = Throwables.Iterator.class.getDeclaredField("isClosed");
        isClosed.setAccessible(true);

        // Iterator.empty() hands the SAME instance to every caller in the JVM, and Seq.empty() wraps that very
        // instance - so by the time this test runs, any earlier test that closed an empty Seq has already set the
        // flag. The incoming value is therefore not ours to assert; capture it, drive the flag ourselves, and put
        // it back, so the test neither depends on execution order nor changes it for anyone else.
        final boolean flagOnEntry = (Boolean) isClosed.get(first);
        try {
            isClosed.set(first, Boolean.FALSE);
            assertFalse((Boolean) isClosed.get(first));

            first.closeResource();
            assertTrue((Boolean) isClosed.get(first));

            assertFalse(second.hasNext());
            assertThrows(NoSuchElementException.class, second::next);
            assertEquals(0, second.count());
            assertEquals(0, second.toArray().length);

            second.closeResource();
            assertFalse(second.hasNext());
        } finally {
            isClosed.set(first, flagOnEntry);
        }

        assertEquals(flagOnEntry, isClosed.get(Iterator.empty()));
    }

    @Test
    public void testFilter() throws Exception {
        assertEquals(List.of(2, 4, 6, 8), Iterator.of(2, 4, 6, 8).filter(n -> n % 2 == 0).toList());
        assertEquals(List.of(2, 4, 6), Iterator.of(1, 2, 3, 4, 5, 6).filter(n -> n % 2 == 0).toList());
        assertFalse(Iterator.of(1, 3, 5, 7).filter(n -> n % 2 == 0).hasNext());
        assertFalse(Iterator.<Integer, Exception> empty().filter(n -> true).hasNext());
        assertThrows(IllegalArgumentException.class, () -> Iterator.empty().filter(null));

        Iterator<Integer, Exception> filtered = Iterator.of(1, 2, 3).filter(n -> n == 2);
        assertTrue(filtered.hasNext());
        assertTrue(filtered.hasNext());
        assertEquals(2, filtered.next());

        Object sentinel = ClassUtil.newNullSentinel();
        Iterator<Object, Exception> sentinelIter = Iterator.of(sentinel).filter(value -> true);
        assertTrue(sentinelIter.hasNext());
        assertSame(sentinel, sentinelIter.next());
        assertFalse(sentinelIter.hasNext());

        AtomicInteger closeCount = new AtomicInteger();
        Iterator<String, Exception> closed = closeTrackingIterator(closeCount).filter(value -> true);
        assertTrue(closed.hasNext());
        closed.closeResource();
        assertEquals(1, closeCount.get());
        assertFalse(closed.hasNext());
        assertThrows(NoSuchElementException.class, closed::next);
    }

    @Test
    public void testFirstAndLast() throws Exception {
        Nullable<String> first = Iterator.of("one", "two", "three").first();
        assertTrue(first.isPresent());
        assertEquals("one", first.get());
        assertFalse(Iterator.<String, Exception> empty().first().isPresent());
        Nullable<String> nullFirst = Iterator.<String, Exception> just(null).first();
        assertTrue(nullFirst.isPresent());
        assertNull(nullFirst.get());

        assertEquals("one", Iterator.of("one", "two", "three").firstNonNull().get());
        assertEquals("three", Iterator.of(null, null, "three", "four").firstNonNull().get());
        assertFalse(Iterator.of(null, null, null).firstNonNull().isPresent());
        assertFalse(Iterator.<String, Exception> empty().firstNonNull().isPresent());

        Nullable<String> last = Iterator.of("one", "two", "three").last();
        assertTrue(last.isPresent());
        assertEquals("three", last.get());
        assertFalse(Iterator.<String, Exception> empty().last().isPresent());
        assertEquals("one", Iterator.<String, Exception> just("one").last().get());
        Nullable<String> nullLast = Iterator.of("one", null).last();
        assertTrue(nullLast.isPresent());
        assertNull(nullLast.get());
    }

    @Test
    public void testForeachIndexed() throws Exception {
        List<Pair<Integer, String>> collected = new ArrayList<>();
        Iterator.of("one", "two", "three").foreachIndexed((idx, val) -> collected.add(Pair.of(idx, val)));
        assertEquals(3, collected.size());
        assertEquals(0, collected.get(0).left());
        assertEquals("one", collected.get(0).right());
        assertEquals(2, collected.get(2).left());
        assertEquals("three", collected.get(2).right());

        Iterator<String, Exception> partial = Iterator.of("one", "two", "three");
        partial.next();
        List<Pair<Integer, String>> remaining = new ArrayList<>();
        partial.foreachIndexed((idx, val) -> remaining.add(Pair.of(idx, val)));
        assertEquals(0, remaining.get(0).left());
        assertEquals("two", remaining.get(0).right());
        assertEquals(1, remaining.get(1).left());
        assertEquals("three", remaining.get(1).right());

        List<Pair<Integer, String>> empty = new ArrayList<>();
        Iterator.<String, Exception> empty().foreachIndexed((idx, val) -> empty.add(Pair.of(idx, val)));
        assertTrue(empty.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Iterator.empty().foreachIndexed(null));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testForeachRemaining() throws Exception {
        List<String> boxed = new ArrayList<>();
        Iterator.of("one", "two", "three").forEachRemaining(boxed::add);
        assertEquals(List.of("one", "two", "three"), boxed);

        List<String> values = new ArrayList<>();
        Iterator.of("one", "two", "three").foreachRemaining(values::add);
        assertEquals(List.of("one", "two", "three"), values);

        Iterator<String, Exception> partial = Iterator.of("one", "two", "three");
        partial.next();
        List<String> remaining = new ArrayList<>();
        partial.forEachRemaining(remaining::add);
        assertEquals(List.of("two", "three"), remaining);

        List<String> emptyBoxed = new ArrayList<>();
        Iterator.<String, Exception> empty().forEachRemaining(emptyBoxed::add);
        Iterator.<String, Exception> empty().foreachRemaining(emptyBoxed::add);
        assertTrue(emptyBoxed.isEmpty());

        assertThrows(IOException.class, () -> Iterator.of("one", "two").foreachRemaining(s -> {
            throw new IOException("Test");
        }));
        assertThrows(IllegalArgumentException.class, () -> Iterator.empty().forEachRemaining(null));
        assertThrows(IllegalArgumentException.class, () -> Iterator.empty().foreachRemaining(null));
    }

    @Test
    public void testIterator_HasNextAndAdvanceJavadocExamples() {
        // Deliberately declares no `throws` clause: these are the hasNext()/advance() javadoc examples, and the
        // point of the fix is that they bind E through a variable so they compile in an ordinary method body.
        final Throwables.Iterator<String, RuntimeException> none = Throwables.Iterator.empty();
        assertFalse(none.hasNext());

        final Throwables.Iterator<Integer, RuntimeException> unmoved = Throwables.Iterator.of(1, 2, 3);
        unmoved.advance(0);
        assertEquals(1, unmoved.next());
    }

    @Test
    public void testJust() throws Exception {
        Iterator<String, Exception> iter = Iterator.just("value");
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals("value", iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(Iterator.just("value") instanceof Immutable);
        assertEquals(1, Iterator.<String, Exception> just("value").count());

        Iterator<String, Exception> nil = Iterator.just(null);
        assertTrue(nil.hasNext());
        assertNull(nil.next());
    }

    @Test
    public void testMap() throws Exception {
        assertEquals(List.of("num1", "num2", "num3"), Iterator.of(1, 2, 3).map(n -> "num" + n).toList());
        assertFalse(Iterator.<Integer, Exception> empty().map(n -> "num" + n).hasNext());
        Iterator<String, Exception> toNull = Iterator.of(1, 2).map(n -> null);
        assertNull(toNull.next());
        assertNull(toNull.next());
        assertFalse(toNull.hasNext());
        assertEquals(List.of(1, 2, 3), Iterator.of("1", "2", "3").map(Integer::parseInt).toList());
        assertThrows(IllegalArgumentException.class, () -> Iterator.empty().map(null));

        AtomicInteger closeCount = new AtomicInteger();
        Iterator<Integer, Exception> mapped = closeTrackingIterator(closeCount).map(String::length);
        mapped.closeResource();
        assertEquals(1, closeCount.get());
        assertFalse(mapped.hasNext());
        assertThrows(NoSuchElementException.class, mapped::next);
    }

    @Test
    public void testOf() throws Exception {
        Iterator<String, Exception> iter = Iterator.of("one", "two", "three");
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals("one", iter.next());
        assertEquals("two", iter.next());
        assertEquals("three", iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(Iterator.of().hasNext());
        assertFalse(Iterator.of((String[]) null).hasNext());
        assertEquals("one", Iterator.of("one").next());
        assertEquals(3, Iterator.of("one", "two", "three").count());

        Iterator<String, Exception> withNulls = Iterator.of("One", null, "Three");
        assertEquals("One", withNulls.next());
        assertNull(withNulls.next());
        assertEquals("Three", withNulls.next());

        assertEquals(List.of("one", "two", "three"), Iterator.<String, Exception> of(Arrays.asList("one", "two", "three")).toList());
        assertFalse(Iterator.<String, Exception> of((Iterable<String>) null).hasNext());
        assertFalse(Iterator.<String, Exception> of(Collections.emptyList()).hasNext());
        assertEquals(List.of("one", "two", "three"), Iterator.of(Arrays.asList("one", "two", "three").iterator()).toList());
        assertFalse(Iterator.of((java.util.Iterator<String>) null).hasNext());
        assertFalse(Iterator.of(Collections.emptyIterator()).hasNext());
    }

    @Test
    public void testOf_Range() throws Exception {
        String[] arr = { "zero", "one", "two", "three", "four" };
        Iterator<String, Exception> iter = Iterator.of(arr, 1, 4);
        assertEquals("one", iter.next());
        assertEquals("two", iter.next());
        assertEquals("three", iter.next());
        assertFalse(iter.hasNext());
        assertFalse(Iterator.of(arr, 1, 1).hasNext());
        assertEquals(3, Iterator.of(arr, 1, 4).count());
        assertThrows(IndexOutOfBoundsException.class, () -> Iterator.of(arr, 1, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> Iterator.of(arr, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> Iterator.of(arr, 2, 1));

        Iterator<String, Exception> advanced = Iterator.of(arr, 0, 5);
        advanced.advance(2);
        assertEquals("two", advanced.next());
        advanced.advance(10);
        assertFalse(advanced.hasNext());
        Iterator<String, Exception> zero = Iterator.of(arr, 0, 3);
        zero.advance(0);
        assertEquals("zero", zero.next());
        zero.advance(-5);
        assertEquals("one", zero.next());
    }

    @Test
    public void testOfLines() throws Exception {
        assertFalse(Iterator.ofLines(null).hasNext());
        assertFalse(Iterator.ofLines(new StringReader("")).hasNext());
        assertThrows(NoSuchElementException.class, () -> Iterator.ofLines(new StringReader("")).next());

        Iterator<String, IOException> single = Iterator.ofLines(new StringReader("line1"));
        assertTrue(single.hasNext());
        assertTrue(single.hasNext());
        assertEquals("line1", single.next());
        assertFalse(single.hasNext());
        assertEquals("line1", Iterator.ofLines(new StringReader("line1")).next());

        Iterator<String, IOException> lines = Iterator.ofLines(new StringReader("line1\nline2\nline3"));
        assertEquals("line1", lines.next());
        assertEquals("line2", lines.next());
        assertEquals("line3", lines.next());
        assertFalse(lines.hasNext());

        Iterator<String, IOException> emptyLines = Iterator.ofLines(new StringReader("\n\n"));
        assertEquals("", emptyLines.next());
        assertEquals("", emptyLines.next());
        assertFalse(emptyLines.hasNext());

        Iterator<String, IOException> afterEnd = Iterator.ofLines(new StringReader("Single line"));
        afterEnd.next();
        assertThrows(NoSuchElementException.class, afterEnd::next);

        Iterator<String, IOException> closable = Iterator.ofLines(new StringReader("line1\nline2\nline3"));
        closable.next();
        closable.closeResource();
        closable.closeResource();
        assertNotNull(closable);

        IOException closeFailure = new IOException("close");
        Reader reader = new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                return -1;
            }

            @Override
            public void close() throws IOException {
                throw closeFailure;
            }
        };
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> Iterator.ofLines(reader).closeResource());
        assertSame(closeFailure, thrown.getCause());
    }

    @Test
    public void testPostCloseContractIsUniformAcrossCombinators() throws Exception {
        // concat/defer/filter/map must agree on what a closed iterator reports; defer used to throw
        // IllegalStateException where the other three reported exhaustion.
        final Iterator<String, Exception> concatenated = Iterator.<String, Exception> concat(Iterator.<String, Exception> of("a", "b"));
        final Iterator<String, Exception> deferred = Iterator.defer(() -> Iterator.<String, Exception> of("a", "b"));
        final Iterator<String, Exception> filtered = Iterator.<String, Exception> of("a", "b").filter(s -> true);
        final Iterator<String, Exception> mapped = Iterator.<String, Exception> of("a", "b").map(String::toUpperCase);

        for (final Iterator<String, Exception> iter : Arrays.asList(concatenated, deferred, filtered, mapped)) {
            assertTrue(iter.hasNext());
            iter.closeResource();

            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            iter.advance(2);
            assertEquals(0, iter.count());
            assertTrue(iter.toList().isEmpty());
        }
    }

    @Test
    public void testToArrayAndToList() throws Exception {
        assertArrayEquals(new Object[] { "one", "two", "three" }, Iterator.of("one", "two", "three").toArray());
        assertEquals(0, Iterator.<String, Exception> empty().toArray().length);
        assertArrayEquals(new String[] { "one", "two", "three" }, Iterator.of("one", "two", "three").toArray(new String[0]));
        assertEquals(0, Iterator.<String, Exception> empty().toArray(new String[0]).length);
        String[] larger = Iterator.of("one", "two").toArray(new String[5]);
        assertEquals(5, larger.length);
        assertEquals("one", larger[0]);
        assertEquals("two", larger[1]);
        assertNull(larger[2]);

        Iterator<String, Exception> validates = Iterator.of("one", "two");
        assertThrows(IllegalArgumentException.class, () -> validates.toArray(null));
        assertEquals("one", validates.next());

        assertEquals(List.of("one", "two", "three"), Iterator.of("one", "two", "three").toList());
        List<String> withNulls = Iterator.of("one", null, "three").toList();
        assertEquals(3, withNulls.size());
        assertNull(withNulls.get(1));
    }

    @Test
    public void testDeferPropagatesAdvanceReportingEndAcrossGapSkips() throws Exception {
        final java.util.function.Supplier<Iterator<Integer, Exception>> singleExhaustionSource = () -> new Iterator<>() {
            private int next = 0;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    throw new AssertionError("hasNext() polled again after reporting exhaustion inside skipped gap");
                }
                if (next < 3) {
                    return true;
                }
                exhausted = true;
                return false;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return next++;
            }
        };

        final List<String> pairs = new ArrayList<>();
        Seq.of(Iterator.defer(singleExhaustionSource::get)).forEachPair(4, (a, b) -> pairs.add(a + ":" + b));
        assertEquals(List.of("0:1"), pairs);

        final List<String> triples = new ArrayList<>();
        Seq.of(Iterator.defer(singleExhaustionSource::get)).forEachTriple(5, (a, b, c) -> triples.add(a + ":" + b + ":" + c));
        assertEquals(List.of("0:1:2"), triples);
    }

}
