package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Pins ImmutableList.Builder / ImmutableSet.Builder addAll(Iterator) on every dispatch branch: plain
 * sources, the cursor itself, the leaf below skip/limit/read-only views, and huge runs.
 */
public class LocalChangesFix20261217A1Test extends TestBase {

    private static final class Key {
        private final int value;
        private final AtomicInteger hashes;

        Key(final int value, final AtomicInteger hashes) {
            this.value = value;
            this.hashes = hashes;
        }

        @Override
        public int hashCode() {
            hashes.incrementAndGet();
            return value;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof Key other && other.value == value;
        }
    }

    private static final class Recording implements Iterator<String> {
        private final List<String> data;
        private final StringBuilder log;
        private int position;

        Recording(final StringBuilder log, final String... data) {
            this.data = Arrays.asList(data);
            this.log = log;
        }

        @Override
        public boolean hasNext() {
            log.append('?');
            return position < data.size();
        }

        @Override
        public String next() {
            log.append('!');
            return data.get(position++);
        }
    }

    @Test
    public void runSourceClassifiesViewChains() {
        final ObjIterator<Integer> array = ObjIterator.of(1, 2, 3);
        assertSame(array, ImmutableList.runSource(array));
        assertSame(array, ImmutableList.runSource(Iterators.skip(Iterators.limit(array, 2), 1)));
        assertSame(array, ImmutableList.runSource(ObjIterator.of(Iterators.limit(array, 2))));

        assertNull(ImmutableList.runSource(ObjIterator.of(List.of(1, 2).iterator())));
        assertNull(ImmutableList.runSource(Iterators.limit(List.of(1, 2).iterator(), 5)));
        assertNull(ImmutableList.runSource(Iterators.skip(Iterators.limit(ObjIterator.of(List.of(1, 2).iterator()), 5), 1)));
        assertNull(ImmutableList.runSource(ObjListIterator.of(new ArrayList<>(List.of(1)).listIterator())));

        // A deferred view can open a new source later: keep asking the cursor itself.
        final ObjIterator<Integer> overDeferred = Iterators.limit(ObjIterator.defer(() -> List.of(1).iterator()), 3);
        assertSame(overDeferred, ImmutableList.runSource(overDeferred));

        // An exhausted limit releases its input.
        final ObjIterator<Integer> exhausted = Iterators.limit(ObjIterator.of(List.of(1, 2).iterator()), 1);
        assertEquals(1, exhausted.next());
        assertFalse(exhausted.hasNext());
        assertSame(exhausted, ImmutableList.runSource(exhausted));
    }

    @Test
    public void runSourceStopsAtACycle() throws Exception {
        final ObjIterator<Integer> first = Iterators.limit(List.of(1).iterator(), 5);
        final ObjIterator<Integer> second = Iterators.limit(first, 5);
        final Field input = first.getClass().getDeclaredField("iter");
        input.setAccessible(true);

        input.set(first, second);
        assertSame(second, ImmutableList.runSource(second));
        assertSame(first, ImmutableList.runSource(first));

        input.set(first, first);
        assertSame(first, ImmutableList.runSource(first));
    }

    @Test
    public void listBuilderPlainSources() {
        final ImmutableList.Builder<Object> builder = ImmutableList.builder();
        builder.add(0);
        builder.addAll((Iterator<Object>) null);
        builder.addAll(List.<Object> of(1, 2).iterator());
        builder.addAll(ObjIterator.of(List.<Object> of(3).iterator()));

        final Iterator<Object> shared = List.<Object> of(4, 5, 6, 7).iterator();
        builder.addAll(Iterators.skip(Iterators.limit(ObjIterator.of(shared), 3), 1));
        assertEquals(List.of(0, 1, 2, 3, 5, 6), builder.build());
        assertEquals(7, shared.next());

        final StringBuilder log = new StringBuilder();
        final ImmutableList.Builder<String> logged = ImmutableList.builder();
        logged.addAll(Iterators.limit(ObjIterator.of(new Recording(log, "a", "b", "c")), 2));
        assertEquals(List.of("a", "b"), logged.build());
        assertEquals("?!?!", log.toString());
    }

    @Test
    public void listBuilderCursorAndLeafPaths() {
        final Integer[] values = { 10, 11, 12, 13, 14 };

        assertEquals(List.of(10, 11, 12, 13, 14), ImmutableList.builder().addAll(ObjIterator.of(values)).build());
        assertEquals(List.of(10, 11, 12), ImmutableList.builder().addAll(Iterators.limit(ObjIterator.of(values), 3)).build());
        assertEquals(List.of(11, 12), ImmutableList.builder().addAll(Iterators.skip(Iterators.limit(ObjIterator.of(values), 3), 1)).build());
        assertEquals(List.of(10), ImmutableList.builder().addAll(Iterators.limit(ObjIterator.of(values), 1)).build());
        assertEquals(List.of(), ImmutableList.builder().addAll(Iterators.skip(Iterators.limit(ObjIterator.of(values), 2), 5)).build());
        assertEquals(List.of(1, 10, 11), ImmutableList.builder().add(1).addAll(Iterators.limit(ObjIterator.of(values), 2)).build());

        final ObjIterator<Integer> overDeferred = Iterators.limit(ObjIterator.defer(() -> ObjIterator.of(values)), 2);
        assertEquals(List.of(10, 11), ImmutableList.builder().addAll(overDeferred).build());
    }

    @Test
    public void listBuilderLeafRuns() {
        final String x = new String("x");

        final ImmutableList<Object> copies = ImmutableList.builder().addAll(Iterators.limit(Iterators.repeat(x, 10), 4)).build();
        assertEquals(4, copies.size());
        copies.forEach(e -> assertSame(x, e));

        final Iterator<String> mixed = Iterators.limit(Iterators.concat(ObjIterator.of(List.of("a").iterator()), Iterators.repeat(x, 3)), 10);
        assertEquals(List.of("a", "x", "x", "x"), ImmutableList.builder().addAll(mixed).build());
        assertFalse(mixed.hasNext());

        final Iterator<String> cut = Iterators.skip(Iterators.limit(Iterators.concat(ObjIterator.of(new String[] { "a", "b" }), Iterators.repeat(x, 5)), 4), 1);
        assertEquals(List.of("b", "x", "x"), ImmutableList.builder().addAll(cut).build());
    }

    @Test
    public void listBuilderHugeRunsFailBeforeReadingTheRun() {
        final Iterator<String> known = Iterators.limit(Iterators.repeat("x", Long.MAX_VALUE), Long.MAX_VALUE);
        final ImmutableList.Builder<String> first = ImmutableList.builder();
        assertThrows(ArithmeticException.class, () -> first.addAll(known));
        assertTrue(known.hasNext());
        assertEquals(List.of(), first.build());

        final Iterator<String> unknown = Iterators.limit(Iterators.concat(ObjIterator.of(List.of("a").iterator()), Iterators.repeat("x", 3_000_000_000L)),
                Long.MAX_VALUE);
        final ImmutableList.Builder<String> second = ImmutableList.builder();
        assertThrows(ArithmeticException.class, () -> second.addAll(unknown));
        assertEquals("x", unknown.next());
        assertEquals(List.of("a"), second.build());
    }

    @Test
    public void listBuilderOverHolderUsesThePlainLoop() {
        final List<Object> holder = new ArrayList<>();
        final ImmutableList.Builder<Object> builder = ImmutableList.builder(holder);
        builder.addAll(Iterators.limit(Iterators.repeat("r", 100), 3));
        builder.addAll(Iterators.limit(ObjIterator.of(new Object[] { 1, 2 }), 5));
        assertEquals(List.of("r", "r", "r", 1, 2), holder);
    }

    @Test
    public void setBuilderPlainSources() {
        final ImmutableSet.Builder<Object> builder = ImmutableSet.builder();
        builder.add(0);
        builder.addAll((Iterator<Object>) null);
        builder.addAll(List.<Object> of(1, 2, 1).iterator());
        builder.addAll(ObjIterator.of(List.<Object> of(3, 3).iterator()));

        final Iterator<Object> shared = List.<Object> of(4, 5, 5, 6, 7).iterator();
        builder.addAll(Iterators.skip(Iterators.limit(ObjIterator.of(shared), 4), 1));
        assertEquals(Set.of(0, 1, 2, 3, 5, 6), builder.build());
        assertEquals(7, shared.next());

        final Set<Object> holder = new LinkedHashSet<>();
        final Iterator<Object> repeated = Iterators.limit(Iterators.repeat(9, 1000), 500);
        ImmutableSet.builder(holder).addAll(repeated);
        assertEquals(Set.of(9), holder);
        assertFalse(repeated.hasNext());
    }

    @Test
    public void setBuilderCursorAndLeafPaths() {
        final Integer[] values = { 1, 2, 1, 3, 2, 4 };

        assertEquals(Set.of(1, 2, 3, 4), ImmutableSet.builder().addAll(ObjIterator.of(values)).build());
        assertEquals(Set.of(1, 2, 3), ImmutableSet.builder().addAll(Iterators.limit(ObjIterator.of(values), 4)).build());
        assertEquals(Set.of(2, 1, 3), ImmutableSet.builder().addAll(Iterators.skip(Iterators.limit(ObjIterator.of(values), 5), 1)).build());

        final Iterator<Integer> endless = Iterators.limit(Iterators.repeat(7, Long.MAX_VALUE), Long.MAX_VALUE);
        assertEquals(Set.of(7), ImmutableSet.builder().addAll(endless).build());
        assertFalse(endless.hasNext());

        final Iterator<Integer> mixed = Iterators
                .skip(Iterators.limit(Iterators.concat(ObjIterator.of(new Integer[] { 1, 2 }), Iterators.repeat(3, 1L << 40)), Long.MAX_VALUE), 1);
        assertEquals(Set.of(2, 3), ImmutableSet.builder().addAll(mixed).build());
        assertFalse(mixed.hasNext());
    }

    @Test
    public void setBuilderReadsEveryCopyOfANonScalarRun() {
        final AtomicInteger hashes = new AtomicInteger();
        final Key key = new Key(5, hashes);
        final Iterator<Key> run = Iterators.limit(Iterators.repeat(key, 8), 5);
        final ImmutableSet<Object> built = ImmutableSet.builder().addAll(run).build();
        assertEquals(5, hashes.get());
        assertFalse(run.hasNext());
        assertEquals(1, built.size());
        assertSame(key, built.iterator().next());
    }
}
