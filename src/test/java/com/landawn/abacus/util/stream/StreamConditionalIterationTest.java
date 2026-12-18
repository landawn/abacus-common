package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.u;

@Tag("unit")
class StreamConditionalIterationTest {
    private enum Selection {
        FILTER, TAKE, DROP, SKIP
    }

    @Test
    void callbackAfterDropWhileCannotOverwriteThePendingObject() {
        final Iterator<?>[] view = new Iterator<?>[1];
        try (Stream<Integer> selected = Stream.of(1, 2, 3).map(x -> {
            if (x == 2) {
                assertThrows(IllegalStateException.class, view[0]::hasNext);
            }
            return x;
        }).dropWhile(x -> false)) {
            view[0] = selected.iterator();
            assertEquals(1, view[0].next());
            assertEquals(2, view[0].next());
            assertEquals(3, view[0].next());
            assertFalse(view[0].hasNext());
        }
    }

    private enum Traversal {
        ITERATE, RETRY, COUNT, ARRAY
    }

    private static final class Probe {
        final Selection selection;
        final Traversal traversal;
        IteratorEx<?> view;
        int calls;

        Probe(final Selection selection, final Traversal traversal) {
            this.selection = selection;
            this.traversal = traversal;
        }

        <V> V inspected(final V value) {
            test(number(value));
            return value;
        }

        boolean test(final double value) {
            if (calls++ == 0) {
                if (traversal == Traversal.RETRY) {
                    view.hasNext(); // let the recursive-read failure reach the caller
                } else {
                    assertThrows(IllegalStateException.class, view::hasNext);
                    assertThrows(IllegalStateException.class, view::next);
                    assertThrows(IllegalStateException.class, view::count);
                }
            }

            return switch (selection) {
                case FILTER, TAKE -> true;
                case DROP -> value == 1;
                case SKIP -> value != 1;
            };
        }

        <P> BaseStream<?, ?, ?, ?, ?, ?, ?, ?> select(final BaseStream<?, ?, P, ?, ?, ?, ?, ?> source, final P predicate) {
            return switch (selection) {
                case FILTER -> source.filter(predicate);
                case TAKE -> source.takeWhile(predicate);
                case DROP -> source.dropWhile(predicate);
                case SKIP -> source.skipUntil(predicate);
            };
        }

        Stream<Integer> sequence() {
            final Seq<Integer, Exception> source = Seq.of(1, 2, 3);
            return (switch (selection) {
                case FILTER -> source.filter(this::test);
                case TAKE -> source.takeWhile(this::test);
                case DROP -> source.dropWhile(this::test);
                case SKIP -> source.skipUntil(this::test);
            }).stream();
        }

        void verify(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            final boolean dropsFirst = selection == Selection.DROP || selection == Selection.SKIP;
            final int first = traversal == Traversal.RETRY || dropsFirst ? 2 : 1;
            try (stream) {
                calls = 0;
                view = (IteratorEx<?>) stream.iterator();
                if (traversal == Traversal.RETRY) {
                    assertThrows(IllegalStateException.class, view::hasNext);
                }

                if (traversal == Traversal.COUNT) {
                    assertEquals(4 - first, view.count());
                } else if (traversal == Traversal.ARRAY) {
                    final Object values = stream.toArray();
                    assertEquals(4 - first, Array.getLength(values));
                    for (int i = first; i <= 3; i++) {
                        assertEquals(i, number(Array.get(values, i - first)));
                    }
                } else {
                    for (int i = first; i <= 3; i++) {
                        assertTrue(view.hasNext());
                        assertTrue(view.hasNext());
                        assertEquals(i, number(view.next()));
                    }
                }
                assertFalse(view.hasNext());
                assertEquals(dropsFirst ? 2 : 3, calls);
            }
        }

        private static int number(final Object value) {
            return value instanceof Character c ? c : ((Number) value).intValue();
        }
    }

    @Test
    void recursiveSelectionCannotReplaceLookaheadOrConsumeAnotherCandidate() {
        for (final Selection selection : Selection.values()) {
            for (final Traversal traversal : Traversal.values()) {
                final Probe p = new Probe(selection, traversal);
                p.verify(p.sequence());
                p.verify(p.select(Stream.of(1, 2, 3), p::test));
                p.verify(p.select(Stream.of(List.of(1, 2, 3).iterator()), p::test));
                p.verify(p.select(ByteStream.of((byte) 1, (byte) 2, (byte) 3), p::test));
                p.verify(p.select(ByteStream.range((byte) 1, (byte) 4), p::test));
                p.verify(p.select(CharStream.of((char) 1, (char) 2, (char) 3), p::test));
                p.verify(p.select(CharStream.range((char) 1, (char) 4), p::test));
                p.verify(p.select(ShortStream.of((short) 1, (short) 2, (short) 3), p::test));
                p.verify(p.select(ShortStream.range((short) 1, (short) 4), p::test));
                p.verify(p.select(IntStream.of(1, 2, 3), p::test));
                p.verify(p.select(IntStream.range(1, 4), p::test));
                p.verify(p.select(LongStream.of(1, 2, 3), p::test));
                p.verify(p.select(LongStream.range(1, 4), p::test));
                p.verify(p.select(FloatStream.of(1, 2, 3), p::test));
                p.verify(p.select(FloatStream.of(FloatIteratorEx.of(1, 2, 3)), p::test));
                p.verify(p.select(DoubleStream.of(1, 2, 3), p::test));
                p.verify(p.select(DoubleStream.of(DoubleIteratorEx.of(1, 2, 3)), p::test));
            }
        }
    }

    @Test
    void recursivePartialMapperCannotReplaceThePendingValue() {
        for (final Traversal traversal : Traversal.values()) {
            final Probe p = new Probe(Selection.FILTER, traversal);
            p.verify(Seq.of(1, 2, 3).mapPartial(x -> u.Optional.of(p.inspected(x))).stream());
            p.verify(Seq.of(1, 2, 3).mapPartialToInt(x -> u.OptionalInt.of(p.inspected(x))).stream());
            p.verify(Seq.of(1, 2, 3).mapPartialToLong(x -> u.OptionalLong.of(p.inspected(x))).stream());
            p.verify(Seq.of(1, 2, 3).mapPartialToDouble(x -> u.OptionalDouble.of(p.inspected(x))).stream());

            p.verify(Stream.of(1, 2, 3).mapPartial(x -> u.Optional.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToInt(x -> u.OptionalInt.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToLong(x -> u.OptionalLong.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToDouble(x -> u.OptionalDouble.of(p.inspected(x))));

            p.verify(Stream.of(1, 2, 3).mapPartialJdk(x -> java.util.Optional.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToIntJdk(x -> java.util.OptionalInt.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToLongJdk(x -> java.util.OptionalLong.of(p.inspected(x))));
            p.verify(Stream.of(1, 2, 3).mapPartialToDoubleJdk(x -> java.util.OptionalDouble.of(p.inspected(x))));

            p.verify(ByteStream.of((byte) 1, (byte) 2, (byte) 3).mapPartial(x -> u.OptionalByte.of(p.inspected(x))));
            p.verify(CharStream.of((char) 1, (char) 2, (char) 3).mapPartial(x -> u.OptionalChar.of(p.inspected(x))));
            p.verify(ShortStream.of((short) 1, (short) 2, (short) 3).mapPartial(x -> u.OptionalShort.of(p.inspected(x))));
            p.verify(IntStream.of(1, 2, 3).mapPartial(x -> u.OptionalInt.of(p.inspected(x))));
            p.verify(LongStream.of(1, 2, 3).mapPartial(x -> u.OptionalLong.of(p.inspected(x))));
            p.verify(FloatStream.of(1, 2, 3).mapPartial(x -> u.OptionalFloat.of(p.inspected(x))));
            p.verify(DoubleStream.of(1, 2, 3).mapPartial(x -> u.OptionalDouble.of(p.inspected(x))));
            p.verify(IntStream.of(1, 2, 3).mapPartialJdk(x -> java.util.OptionalInt.of(p.inspected(x))));
            p.verify(LongStream.of(1, 2, 3).mapPartialJdk(x -> java.util.OptionalLong.of(p.inspected(x))));
            p.verify(DoubleStream.of(1, 2, 3).mapPartialJdk(x -> java.util.OptionalDouble.of(p.inspected(x))));
        }
    }

    private record Key(int value, Runnable onHash) {
        @Override
        public int hashCode() {
            onHash.run();
            return value;
        }
    }

    private static final class DistinctProbe {
        final Traversal traversal;
        ObjIteratorEx<Key> view;
        boolean first = true;

        DistinctProbe(final Traversal traversal) {
            this.traversal = traversal;
        }

        void probe() {
            if (first) {
                first = false;
                if (traversal == Traversal.RETRY) {
                    view.hasNext();
                } else {
                    assertThrows(IllegalStateException.class, view::hasNext);
                    assertThrows(IllegalStateException.class, view::next);
                    assertThrows(IllegalStateException.class, view::count);
                    assertThrows(IllegalStateException.class, view::toList);
                }
            }
        }

        int key(final Key candidate) {
            probe();
            return candidate.value();
        }

        void verify(final Stream<Key> result) {
            try (result) {
                first = true;
                view = result.iteratorEx();
                if (traversal == Traversal.RETRY) {
                    assertThrows(IllegalStateException.class, view::hasNext);
                }
                final int start = traversal == Traversal.RETRY ? 2 : 1;

                if (traversal == Traversal.COUNT) {
                    assertEquals(4 - start, view.count());
                } else if (traversal == Traversal.ARRAY) {
                    final Object[] keys = view.toArray();
                    assertEquals(4 - start, keys.length);
                    for (int i = start; i <= 3; i++) {
                        assertEquals(i, ((Key) keys[i - start]).value());
                    }
                } else {
                    for (int i = start; i <= 3; i++) {
                        assertTrue(view.hasNext());
                        assertTrue(view.hasNext());
                        assertEquals(i, view.next().value());
                    }
                }
                assertFalse(first);
                assertFalse(view.hasNext());
            }
        }
    }

    @Test
    void keyMapperOrHashCodeCannotAdvanceTheSameDistinctIterator() {
        for (final Traversal traversal : Traversal.values()) {
            final DistinctProbe probe = new DistinctProbe(traversal);
            final Runnable onHash = probe::probe;
            final Key one = new Key(1, onHash);
            final Key two = new Key(2, onHash);
            final Key[] keys = { one, two, two, new Key(3, onHash), two };

            probe.verify(Stream.of(keys).distinct());
            probe.verify(Stream.of(keys).distinctBy(probe::key));
            probe.verify(Stream.of(List.of(keys).iterator()).distinct());
            probe.verify(Stream.of(List.of(keys).iterator()).distinctBy(probe::key));
            probe.verify(Seq.of(keys).distinct().stream());
            probe.verify(Seq.of(keys).distinctBy(probe::key).stream());
        }
    }

    private static final class Gate implements BooleanSupplier {
        final IllegalStateException failure = new IllegalStateException("transient");
        final int permitted;
        int checks;
        int attempts;

        Gate(final int permitted) {
            this.permitted = permitted;
        }

        @Override
        public boolean getAsBoolean() {
            return checks++ < permitted;
        }

        int read() {
            if (attempts++ == 0) {
                throw failure;
            }
            return 2;
        }
    }

    private static void check(final Function<Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> create, final Object seed, final Object expected)
            throws IllegalAccessException {
        final Gate gate = new Gate(seed == null ? 1 : 2);
        try (var stream = create.apply(gate)) {
            final Iterator<?> iter = stream.iterator();
            assertEquals(0, gate.checks);
            if (seed != null) {
                assertEquals(seed, iter.next());
            }
            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertSame(gate.failure, assertThrows(IllegalStateException.class, iter::next));
            assertTrue(iter.hasNext());
            assertEquals(expected, iter.next());
            assertEquals(gate.permitted, gate.checks);
            assertEquals(2, gate.attempts);
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(gate.permitted + 1, gate.checks);
            assertReleased(iter, gate, 4);
        }
    }

    private static void assertReleased(final Object owner, final Object reference, final int depth) throws IllegalAccessException {
        for (final Field field : owner.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                continue;
            }
            field.setAccessible(true);
            final Object child = field.get(owner);
            assertNotSame(reference, child, field::toString);
            if (depth > 1 && child != null && child.getClass().getPackageName().startsWith("com.landawn.abacus.util")) {
                assertReleased(child, reference, depth - 1);
            }
        }
    }

    @Test
    void valueSupplierFailureKeepsTheSuccessfulConditionCheck() throws IllegalAccessException {
        check(g -> Stream.iterate(g, g::read), null, 2);
        check(g -> ByteStream.iterate(g, () -> (byte) g.read()), null, (byte) 2);
        check(g -> CharStream.iterate(g, () -> (char) g.read()), null, (char) 2);
        check(g -> ShortStream.iterate(g, () -> (short) g.read()), null, (short) 2);
        check(g -> IntStream.iterate(g, g::read), null, 2);
        check(g -> LongStream.iterate(g, g::read), null, 2L);
        check(g -> FloatStream.iterate(g, g::read), null, 2f);
        check(g -> DoubleStream.iterate(g, g::read), null, 2d);
    }

    @Test
    void failedRecurrenceRetriesTheSameStepWithItsOriginalPredecessor() throws IllegalAccessException {
        check(g -> Stream.iterate(1, g, i -> i + g.read()), 1, 3);
        check(g -> ByteStream.iterate((byte) 1, g, i -> (byte) (i + g.read())), (byte) 1, (byte) 3);
        check(g -> CharStream.iterate((char) 1, g, i -> (char) (i + g.read())), (char) 1, (char) 3);
        check(g -> ShortStream.iterate((short) 1, g, i -> (short) (i + g.read())), (short) 1, (short) 3);
        check(g -> IntStream.iterate(1, g, i -> i + g.read()), 1, 3);
        check(g -> LongStream.iterate(1L, g, i -> i + g.read()), 1L, 3L);
        check(g -> FloatStream.iterate(1f, g, i -> i + g.read()), 1f, 3f);
        check(g -> DoubleStream.iterate(1d, g, i -> i + g.read()), 1d, 3d);
    }

    @Test
    void advancingPastTheOriginalSeedReleasesItEvenIfTheNextValueIsNull() throws IllegalAccessException {
        final Object seed = new Object();
        for (final var stream : java.util.List.of(Stream.iterate(seed, () -> true, previous -> null), Stream.iterate(seed, previous -> true, previous -> null),
                Stream.iterate(seed, previous -> null))) {
            try (stream) {
                final var iter = stream.iteratorEx();
                assertSame(seed, iter.next());
                assertNull(iter.next());
                assertReleased(iter, seed, 5);
                assertNull(iter.next());
            }
        }
    }

    private static final class FlatProbe {
        final Traversal traversal;
        IteratorEx<?> view;
        int calls;

        FlatProbe(final Traversal traversal) {
            this.traversal = traversal;
        }

        int map(final double input) {
            if (++calls == 1) {
                if (traversal == Traversal.RETRY) {
                    view.next();
                } else {
                    assertThrows(IllegalStateException.class, view::next);
                    assertThrows(IllegalStateException.class, view::hasNext);
                    assertThrows(IllegalStateException.class, view::count);
                }
            }
            return (int) input;
        }

        Integer[] objects(final double input) {
            return new Integer[] { map(input), (int) input + 1 };
        }

        void verify(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            try (stream) {
                calls = 0;
                view = (IteratorEx<?>) stream.iterator();
                if (traversal == Traversal.RETRY) {
                    // The mapper consumed the first input before throwing. A retry starts at the next input.
                    assertThrows(IllegalStateException.class, view::hasNext);
                }

                if (traversal == Traversal.COUNT) {
                    assertEquals(1, Probe.number(view.next()));
                    assertEquals(5, view.count());
                    assertEquals(0, view.count());
                } else if (traversal == Traversal.ARRAY) {
                    final Object array = stream.toArray();
                    assertEquals(6, Array.getLength(array));
                    for (int i = 0; i < 6; i++) {
                        assertEquals(i + 1, Probe.number(Array.get(array, i)));
                    }
                } else {
                    for (int i = traversal == Traversal.RETRY ? 3 : 1; i <= 6; i++) {
                        assertTrue(view.hasNext());
                        assertTrue(view.hasNext());
                        assertEquals(i, Probe.number(view.next()));
                    }
                }
                assertFalse(view.hasNext());
                assertEquals(3, calls);
            }
        }
    }

    @Test
    void recursiveArrayMappersCannotReplaceAnUnreadArray() {
        for (final Traversal traversal : Traversal.values()) {
            final FlatProbe p = new FlatProbe(traversal);
            p.verify(Seq.of(1, 3, 5).flatMapArray(p::objects).stream());
            p.verify(Stream.of(1, 3, 5).flatMapArray(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToByte(v -> new byte[] { (byte) p.map(v), (byte) (v + 1) }));
            p.verify(ByteStream.of((byte) 1, (byte) 3, (byte) 5).flatMapArray(v -> new byte[] { (byte) p.map(v), (byte) (v + 1) }));
            p.verify(ByteStream.of((byte) 1, (byte) 3, (byte) 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToChar(v -> new char[] { (char) p.map(v), (char) (v + 1) }));
            p.verify(CharStream.of((char) 1, (char) 3, (char) 5).flatMapArray(v -> new char[] { (char) p.map(v), (char) (v + 1) }));
            p.verify(CharStream.of((char) 1, (char) 3, (char) 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToShort(v -> new short[] { (short) p.map(v), (short) (v + 1) }));
            p.verify(ShortStream.of((short) 1, (short) 3, (short) 5).flatMapArray(v -> new short[] { (short) p.map(v), (short) (v + 1) }));
            p.verify(ShortStream.of((short) 1, (short) 3, (short) 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToInt(v -> new int[] { p.map(v), v + 1 }));
            p.verify(IntStream.of(1, 3, 5).flatMapArray(v -> new int[] { p.map(v), v + 1 }));
            p.verify(IntStream.of(1, 3, 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToLong(v -> new long[] { p.map(v), v + 1 }));
            p.verify(LongStream.of(1, 3, 5).flatMapArray(v -> new long[] { p.map(v), v + 1 }));
            p.verify(LongStream.of(1, 3, 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToFloat(v -> new float[] { p.map(v), v + 1 }));
            p.verify(FloatStream.of(1, 3, 5).flatMapArray(v -> new float[] { p.map(v), v + 1 }));
            p.verify(FloatStream.of(1, 3, 5).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(1, 3, 5).flatMapArrayToDouble(v -> new double[] { p.map(v), v + 1 }));
            p.verify(DoubleStream.of(1, 3, 5).flatMapArray(v -> new double[] { p.map(v), v + 1 }));
            p.verify(DoubleStream.of(1, 3, 5).flatMapArrayToObj(p::objects));

            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArray(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToByte(v -> new byte[] { (byte) p.map(v), (byte) (v + 1) }));
            p.verify(ByteStream.of(ByteIteratorEx.of((byte) 1, (byte) 3, (byte) 5)).flatMapArray(v -> new byte[] { (byte) p.map(v), (byte) (v + 1) }));
            p.verify(ByteStream.of(ByteIteratorEx.of((byte) 1, (byte) 3, (byte) 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToChar(v -> new char[] { (char) p.map(v), (char) (v + 1) }));
            p.verify(CharStream.of(CharIteratorEx.of((char) 1, (char) 3, (char) 5)).flatMapArray(v -> new char[] { (char) p.map(v), (char) (v + 1) }));
            p.verify(CharStream.of(CharIteratorEx.of((char) 1, (char) 3, (char) 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToShort(v -> new short[] { (short) p.map(v), (short) (v + 1) }));
            p.verify(ShortStream.of(ShortIteratorEx.of((short) 1, (short) 3, (short) 5)).flatMapArray(v -> new short[] { (short) p.map(v), (short) (v + 1) }));
            p.verify(ShortStream.of(ShortIteratorEx.of((short) 1, (short) 3, (short) 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToInt(v -> new int[] { p.map(v), v + 1 }));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatMapArray(v -> new int[] { p.map(v), v + 1 }));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToLong(v -> new long[] { p.map(v), v + 1 }));
            p.verify(LongStream.of(LongIteratorEx.of(1, 3, 5)).flatMapArray(v -> new long[] { p.map(v), v + 1 }));
            p.verify(LongStream.of(LongIteratorEx.of(1, 3, 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToFloat(v -> new float[] { p.map(v), v + 1 }));
            p.verify(FloatStream.of(FloatIteratorEx.of(1, 3, 5)).flatMapArray(v -> new float[] { p.map(v), v + 1 }));
            p.verify(FloatStream.of(FloatIteratorEx.of(1, 3, 5)).flatMapArrayToObj(p::objects));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapArrayToDouble(v -> new double[] { p.map(v), v + 1 }));
            p.verify(DoubleStream.of(DoubleIteratorEx.of(1, 3, 5)).flatMapArray(v -> new double[] { p.map(v), v + 1 }));
            p.verify(DoubleStream.of(DoubleIteratorEx.of(1, 3, 5)).flatMapArrayToObj(p::objects));
        }
    }

    @Test
    void recursiveOuterSourceCannotAdvanceAnArrayMappingDuringRefill() {
        for (final boolean onProbe : new boolean[] { true, false }) {
            final Iterator<?>[] view = new Iterator<?>[1];
            final var input = new IntIteratorEx() {
                int value = 1;
                boolean triggered;

                void reenter() {
                    if (!triggered) {
                        triggered = true;
                        assertThrows(IllegalStateException.class, view[0]::next);
                        assertThrows(IllegalStateException.class, view[0]::hasNext);
                    }
                }

                @Override
                public boolean hasNext() {
                    if (onProbe) {
                        reenter();
                    }
                    return value < 4;
                }

                @Override
                public int nextInt() {
                    final int next = value++;
                    if (!onProbe) {
                        reenter();
                    }
                    return next;
                }
            };

            try (Stream<Integer> stream = IntStream.of(input).flatMapArrayToObj(v -> new Integer[] { v, -v })) {
                view[0] = stream.iteratorEx();
                assertEquals(List.of(1, -1, 2, -2, 3, -3), stream.toList());
                assertTrue(input.triggered);
            }
        }
    }

    @Test
    void countMappedArraysAddsLengthsAsLongsAndKeepsMapperCalls() {
        final int[] input = new int[65_537];
        final int[] ints = new int[65_536];
        final Integer[] objects = new Integer[ints.length];
        final long expected = (long) input.length * ints.length;
        final int[] calls = { 0 };

        assertEquals(expected, IntStream.of(input).flatMapArray(v -> {
            calls[0]++;
            return ints;
        }).count());
        assertEquals(input.length, calls[0]);
        assertEquals(expected, IntStream.range(0, input.length).flatMapArray(v -> ints).count());
        assertEquals(expected, IntStream.range(0, input.length).flatMapArrayToObj(v -> objects).count());
        assertEquals((long) objects.length * objects.length, Seq.<Integer, RuntimeException> of(objects).flatMapArray(v -> objects).count());
    }

    @Test
    void countingAfterAMapperFailureStartsWithTheNextUnreadArray() {
        final int[] calls = { 0 };
        try (var stream = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).flatMapArrayToInt(v -> {
            calls[0]++;
            return switch (v) {
                case 1 -> new int[] { 1, 2, 3 };
                case 2 -> throw new ArithmeticException("mapper");
                case 3 -> null;
                case 4 -> new int[0];
                default -> new int[] { 4, 5 };
            };
        })) {
            final var cursor = stream.iteratorEx();
            assertEquals(1, cursor.nextInt());
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(2, cursor.count());
            assertEquals(0, cursor.count());
            assertFalse(cursor.hasNext());
            assertEquals(5, calls[0]);
        }
    }

    @Test
    void recursiveFlatMappersCannotReplaceAnUnreadGroup() {
        for (final Traversal traversal : Traversal.values()) {
            final FlatProbe p = new FlatProbe(traversal);
            p.verify(Seq.of(1, 3, 5).flatmap(v -> List.of(p.map(v), v + 1)).stream());
            p.verify(Seq.of(1, 3, 5).flatMap(v -> Seq.of(p.map(v), v + 1)).stream());
            p.verify(Stream.of(1, 3, 5).flatmap(v -> List.of(p.map(v), v + 1)));
            p.verify(Stream.of(1, 3, 5).flatMap(v -> Stream.of(p.map(v), v + 1)));
            p.verify(Stream.of(1, 3, 5).flatmapToInt(v -> List.of(p.map(v), v + 1)));
            p.verify(Stream.of(1, 3, 5).flatMapToInt(v -> IntStream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(1, 3, 5).flatmap(v -> List.of(p.map(v), v + 1)));
            p.verify(IntStream.of(1, 3, 5).flatMap(v -> IntStream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(1, 3, 5).flatmapToObj(v -> List.of(p.map(v), v + 1)));
            p.verify(IntStream.of(1, 3, 5).flatMapToObj(v -> Stream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(1, 3, 5).flatMapToLong(v -> LongStream.of(p.map(v), v + 1)));

            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatmap(v -> List.of(p.map(v), v + 1)));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMap(v -> Stream.of(p.map(v), v + 1)));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatmapToInt(v -> List.of(p.map(v), v + 1)));
            p.verify(Stream.of(List.of(1, 3, 5).iterator()).flatMapToInt(v -> IntStream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatmap(v -> List.of(p.map(v), v + 1)));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatMap(v -> IntStream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatmapToObj(v -> List.of(p.map(v), v + 1)));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatMapToObj(v -> Stream.of(p.map(v), v + 1)));
            p.verify(IntStream.of(IntIteratorEx.of(1, 3, 5)).flatMapToLong(v -> LongStream.of(p.map(v), v + 1)));
        }
    }

    @Test
    void childCloseCallbacksCannotOverwriteTheNextOwnedChild() {
        final Iterator<?>[] view = new Iterator<?>[1];
        final List<Integer> closed = new ArrayList<>();
        try (Stream<Integer> result = Stream.of(1, 3, 5).flatMap(v -> {
            if (v == 1) {
                assertThrows(IllegalStateException.class, view[0]::next);
            }
            return Stream.of(v, v + 1).onClose(() -> {
                closed.add(v);
                assertThrows(IllegalStateException.class, view[0]::hasNext);
            });
        })) {
            view[0] = result.iteratorEx();
            for (int i = 1; i <= 6; i++) {
                assertEquals(i, view[0].next());
            }
            assertFalse(view[0].hasNext()); // Exhaust the last child before the explicit close.
        }
        assertEquals(List.of(1, 3, 5), closed);
    }

    @Test
    void failedProbeOfANewGroupRetainsTheGroupForRetry() {
        for (final boolean collection : List.of(false, true)) {
            final Iterator<?>[] view = new Iterator<?>[1];
            final List<Integer> groups = new ArrayList<>();
            final Function<Integer, List<Integer>> open = value -> {
                groups.add(value);
                return new ArrayList<>(List.of(value, value + 1)) {
                    @Override
                    public Iterator<Integer> iterator() {
                        assertThrows(IllegalStateException.class, view[0]::next);
                        final Iterator<Integer> source = super.iterator();
                        return new Iterator<>() {
                            boolean first = true;

                            @Override
                            public boolean hasNext() {
                                if (first) {
                                    first = false;
                                    view[0].next(); // Let the recursive read fail before reading this group.
                                }
                                return source.hasNext();
                            }

                            @Override
                            public Integer next() {
                                return source.next();
                            }
                        };
                    }
                };
            };

            try (Stream<Integer> result = collection ? Stream.of(1, 3).flatmap(open) : Stream.of(1, 3).flatMap(v -> Stream.of(open.apply(v).iterator()))) {
                view[0] = result.iteratorEx();
                for (final int i : List.of(1, 3)) {
                    assertThrows(IllegalStateException.class, view[0]::hasNext);
                    assertEquals(i, view[0].next());
                    assertEquals(i + 1, view[0].next());
                }
                assertFalse(view[0].hasNext());
            }
            assertEquals(List.of(1, 3), groups);
        }
    }

    @Test
    void flatMapCountUsesTheUnreadPartOfEachSizedChild() {
        final List<Integer> closed = new ArrayList<>();
        try (Stream<Integer> result = Stream.of(1, 2, 3).flatMap(v -> Stream.repeat(v, 7).onClose(() -> closed.add(v)))) {
            final ObjIteratorEx<Integer> view = result.iteratorEx();
            assertEquals(1, view.next());
            assertTrue(view.hasNext());
            assertEquals(20, view.count());
            assertEquals(0, view.count());
            assertFalse(view.hasNext());
        }
        assertEquals(List.of(1, 2, 3), closed);
    }

    @Test
    void flatMapCountVisitsUnsizedChildrenAndRunsTheirCallbacks() {
        final List<Integer> visits = new ArrayList<>();
        final ObjIteratorEx<Integer> child = new ObjIteratorEx<>() {
            private int next;

            @Override
            public boolean hasNext() {
                return next < 4;
            }

            @Override
            public Integer next() {
                visits.add(next);
                return next++;
            }

            @Override
            public long count() {
                throw new AssertionError("Counting this child directly would skip callbacks");
            }
        };
        assertEquals(8, Stream.of(1, 2).flatMap(v -> v == 1 ? Stream.of(child) : Stream.repeat(0, 4)).count());
        assertEquals(List.of(0, 1, 2, 3), visits);
    }

    @Test
    void flatMapCountResumesAfterTheElementWhoseCallbackThrew() {
        final List<Integer> seen = new ArrayList<>();
        try (var result = IntStream.of(1, 4).flatMap(v -> IntStream.range(v, v + 3).map(x -> {
            seen.add(x);
            if (x == 2) {
                throw new IllegalArgumentException();
            }
            return x;
        }))) {
            final var view = result.iteratorEx();
            assertThrows(IllegalArgumentException.class, view::count);
            assertEquals(4, view.count());
            assertEquals(List.of(1, 2, 3, 4, 5, 6), seen);
        }
    }

    @Test
    void flatMapCountAccumulatesLargeChildSizesAndClosesAfterOverflow() {
        final List<Integer> closed = new ArrayList<>();
        final Function<Integer, Stream<Integer>> map = value -> Stream.of(new ObjIteratorEx<Integer>() {
            long size = value == 1 ? Long.MAX_VALUE - 2 : value;

            @Override
            public boolean hasNext() {
                return size != 0;
            }

            @Override
            long remainingForCount() {
                return size;
            }

            @Override
            public void advance(final long n) {
                assertEquals(size, n);
                size = 0;
            }

            @Override
            public Integer next() {
                throw new AssertionError("A known child size permits a bulk count");
            }
        }).onClose(() -> closed.add(value));

        assertEquals(Long.MAX_VALUE, Stream.of(1, 2).flatMap(map).count());
        assertEquals(List.of(1, 2), closed);
        closed.clear();
        assertEquals(Long.MAX_VALUE, Stream.of(1, 3).flatMap(map).skip(1).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();
        assertEquals(Long.MAX_VALUE, Stream.of(1, 3).flatMap(map).skipLast(1).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();
        assertEquals(2, Stream.of(1, 3).flatMap(map).takeLast(2).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();
        assertThrows(ArithmeticException.class, () -> Stream.of(1, 3).flatMap(map).count());
        assertEquals(List.of(1, 3), closed);
    }

    @Test
    void sequentialCollectionUnboxingPreservesNullsAndShortCircuiting() {
        final List<Integer> reads = new ArrayList<>();
        final ArrayList<Integer> child = new ArrayList<>() {
            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> source = super.iterator();

                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return source.hasNext();
                    }

                    @Override
                    public Integer next() {
                        final Integer value = source.next();
                        reads.add(value);
                        return value;
                    }
                };
            }
        };

        child.add(2);
        child.add(null);
        assertEquals(List.of(2, 0, 2), Stream.of(1, 2).flatmapToInt(v -> child).limit(3).boxed().toList());
        assertEquals(java.util.Arrays.asList(2, null, 2), reads);
    }

    @Test
    void flatMapCountHonorsCancellationDuringAChildProbe() {
        final Stream<?>[] current = new Stream<?>[1];
        final List<Integer> reads = new ArrayList<>();
        final Stream<Integer> result = Stream.of(1, 2).flatMap(v -> Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                current[0].close();
                return true;
            }

            @Override
            public Integer next() {
                reads.add(v);
                return v;
            }

            @Override
            long remainingForCount() {
                throw new AssertionError("Only the pending read is permitted after cancellation");
            }
        }));
        current[0] = result;
        assertEquals(1, result.count());
        assertEquals(List.of(1), reads);
    }

    @Test
    void flatMapSequenceCountsEachSizedChildAndVisitsUnsizedChildren() {
        final List<Integer> closed = new ArrayList<>();
        final List<Integer> visits = new ArrayList<>();
        assertEquals(23, Seq.<Integer, RuntimeException> of(1, 2, 3).flatMap(v -> {
            final Seq<Integer, RuntimeException> child = v == 2 ? Seq.<Integer, RuntimeException> of(2, 4, 6).onEach(visits::add) : Seq.repeat(v, 10);
            return child.onClose(() -> closed.add(v));
        }).count());
        assertEquals(List.of(2, 4, 6), visits);
        assertEquals(List.of(1, 2, 3), closed);
    }

    @Test
    void sequentialCollectionUnboxingPreservesOnlyOnePendingReadAfterClose() {
        for (final boolean array : List.of(true, false)) {
            final Stream<Integer> source = array ? Stream.of(1, 2) : Stream.of(List.of(1, 2).iterator());
            final IntStream result = source.flatmapToInt(v -> List.of(v, v + 2));
            final IntIteratorEx view = result.iteratorEx();
            assertTrue(view.hasNext());
            result.close();
            assertEquals(1, view.nextInt());
            assertFalse(view.hasNext());
            assertThrows(NoSuchElementException.class, view::nextInt);
        }
    }

    @Test
    void sequentialCollectionUnboxingStopsOpeningAGroupAfterCancellation() {
        for (final boolean closeInMapper : List.of(true, false)) {
            final IntStream[] current = new IntStream[1];
            final List<Integer> input = new ArrayList<>() {
                @Override
                public boolean isEmpty() {
                    assertFalse(closeInMapper);
                    current[0].close();
                    return false;
                }

                @Override
                public Iterator<Integer> iterator() {
                    throw new AssertionError("Opening a collection after cancellation");
                }
            };
            input.add(1);
            current[0] = Stream.of(1, 2).flatmapToInt(v -> {
                if (closeInMapper) {
                    current[0].close();
                }
                return input;
            });
            assertEquals(0, current[0].count());
        }
    }

    @Test
    void flatMapTailCountsStillVisitAllChildrenAndLimitStopsEarly() {
        final List<Integer> visits = new ArrayList<>();
        final List<Integer> closed = new ArrayList<>();
        final Function<Integer, IntStream> child = value -> IntStream.range(value, value + 2).map(x -> {
            visits.add(x);
            return x;
        }).onClose(() -> closed.add(value));

        assertEquals(2, Stream.of(1, 3, 5).flatMapToInt(child).boxed().skip(1).takeLast(2).count());
        assertEquals(List.of(1, 2, 3, 4, 5, 6), visits);
        assertEquals(List.of(1, 3, 5), closed);
        visits.clear();
        closed.clear();

        assertEquals(3, Stream.of(1, 3, 5).flatMapToInt(child).limit(3).count());
        assertEquals(List.of(1, 2, 3), visits);
        assertEquals(List.of(1, 3), closed);
        visits.clear();
        closed.clear();

        assertEquals(2,
                Seq.<Integer, RuntimeException> of(1, 3, 5)
                        .flatMap(v -> Seq.<Integer, RuntimeException> of(v, v + 1).onEach(visits::add).onClose(() -> closed.add(v)))
                        .skipLast(1)
                        .takeLast(2)
                        .count());
        assertEquals(List.of(1, 2, 3, 4, 5, 6), visits);
        assertEquals(List.of(1, 3, 5), closed);
    }

    @Test
    void flatMapForEachAllowsDownstreamReadsAndClosesChildrenBeforeCompletion() {
        final List<Integer> visits = new ArrayList<>();
        final Stream<Integer> result = Stream.of(1, 3).flatMap(v -> Stream.of(v, v + 1).onClose(() -> visits.add(-v)));
        final ObjIteratorEx<Integer> view = result.iteratorEx();
        result.forEach(value -> {
            visits.add(value);
            visits.add(view.next());
        }, () -> visits.add(0));
        assertEquals(List.of(1, 2, -1, 3, 4, -3, 0), visits);

        visits.clear();
        final IllegalArgumentException failure = new IllegalArgumentException();
        final IntStream primitive = IntStream.of(1, 3).flatMap(v -> IntStream.of(v, v + 1).onClose(() -> visits.add(-v)));
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> primitive.forEach(value -> {
            visits.add(value);
            if (value == 3) {
                throw failure;
            }
        })));
        assertEquals(List.of(1, 2, -1, 3, -3), visits);
    }

    @Test
    void collectionFlatmapCountObservesIteratorReadsAndResumesAfterFailure() {
        final List<Integer> reads = new ArrayList<>();
        final ArrayList<Integer> values = new ArrayList<>(List.of(1, 2, 3)) {
            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> source = super.iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return source.hasNext();
                    }

                    @Override
                    public Integer next() {
                        final Integer result = source.next();
                        reads.add(result);
                        if (reads.size() == 2) {
                            throw new IllegalArgumentException();
                        }
                        return result;
                    }
                };
            }
        };

        try (Stream<Integer> result = IntStream.of(1, 2).flatmapToObj(v -> values)) {
            final ObjIteratorEx<Integer> view = result.iteratorEx();
            assertThrows(IllegalArgumentException.class, view::count);
            assertEquals(4, view.count());
            assertEquals(List.of(1, 2, 3, 1, 2, 3), reads);
        }

        reads.clear();
        try (IntStream result = IntStream.of(IntIteratorEx.of(1, 2)).flatmap(v -> values)) {
            final IntIteratorEx view = result.iteratorEx();
            assertThrows(IllegalArgumentException.class, view::count);
            assertEquals(4, view.count());
            assertEquals(List.of(1, 2, 3, 1, 2, 3), reads);
        }
    }

    @Test
    void collectionFlatmapForEachAllowsDownstreamReadsAndPreservesNulls() {
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> objects = Stream.of(1, 2).flatmap(v -> java.util.Arrays.asList(v, null));
        final ObjIteratorEx<Integer> elements = objects.iteratorEx();
        objects.forEach(value -> {
            seen.add(value);
            seen.add(elements.next());
        });
        assertEquals(java.util.Arrays.asList(1, null, 2, null), seen);

        seen.clear();
        final IntStream primitives = IntStream.of(1, 2).flatmap(v -> java.util.Arrays.asList(v, null));
        final IntIteratorEx ints = primitives.iteratorEx();
        primitives.forEach(value -> {
            seen.add(value);
            seen.add(ints.nextInt());
        });
        assertEquals(List.of(1, 0, 2, 0), seen);
    }

    private static final class RecursiveStep {
        final boolean duringTest;
        final boolean propagate;
        Iterator<?> input;
        boolean bounded;
        boolean attempted;
        int steps;
        int tests;

        RecursiveStep(final boolean duringTest, final boolean propagate) {
            this.duringTest = duringTest;
            this.propagate = propagate;
        }

        void readAgain() {
            if (!attempted) {
                attempted = true;
                if (propagate) {
                    input.next();
                } else {
                    assertThrows(IllegalStateException.class, input::next);
                    if (bounded) {
                        assertThrows(IllegalStateException.class, input::hasNext);
                    }
                }
            }
        }

        boolean accept(final double candidate) {
            tests++;
            if (duringTest && candidate == 2) {
                readAgain();
            }
            return candidate <= 3;
        }

        int next(final double value) {
            steps++;
            if (!duringTest) {
                readAgain();
            }
            return (int) value + 1;
        }

        void check(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream, final boolean bounded) {
            try (stream) {
                input = stream.iterator();
                this.bounded = bounded;
                attempted = false;
                tests = 0;
                steps = 0;

                assertEquals(1, Probe.number(input.next()));
                if (propagate) {
                    assertThrows(IllegalStateException.class, input::next);
                }
                assertTrue(input.hasNext());
                assertTrue(input.hasNext());
                assertEquals(2, Probe.number(input.next()));
                assertTrue(attempted);
                assertEquals(3, Probe.number(input.next()));
                assertEquals(!bounded, input.hasNext());
                assertEquals((bounded ? 3 : 2) + (propagate && !duringTest ? 1 : 0), steps);
                assertEquals(bounded ? 4 + (propagate && duringTest ? 1 : 0) : 0, tests);
            }
        }
    }

    @Test
    void recursiveConditionalReadsCannotReplaceACandidateOrComputeTheSameStepTwice() {
        for (final boolean duringTest : List.of(true, false)) {
            for (final boolean propagate : List.of(true, false)) {
                final var p = new RecursiveStep(duringTest, propagate);
                p.check(Stream.<Integer> iterate(1, p::accept, p::next), true);
                p.check(ByteStream.iterate((byte) 1, p::accept, v -> (byte) p.next(v)), true);
                p.check(CharStream.iterate((char) 1, p::accept, v -> (char) p.next(v)), true);
                p.check(ShortStream.iterate((short) 1, p::accept, v -> (short) p.next(v)), true);
                p.check(IntStream.iterate(1, p::accept, p::next), true);
                p.check(LongStream.iterate(1L, p::accept, p::next), true);
                p.check(FloatStream.iterate(1f, p::accept, p::next), true);
                p.check(DoubleStream.iterate(1d, p::accept, p::next), true);
            }
        }
    }

    @Test
    void recursiveUnboundedReadsCannotComputeTheSameStepTwice() {
        for (final boolean propagate : List.of(true, false)) {
            final var p = new RecursiveStep(false, propagate);
            p.check(Stream.<Integer> iterate(1, p::next), false);
            p.check(ByteStream.iterate((byte) 1, v -> (byte) p.next(v)), false);
            p.check(CharStream.iterate((char) 1, v -> (char) p.next(v)), false);
            p.check(ShortStream.iterate((short) 1, v -> (short) p.next(v)), false);
            p.check(IntStream.iterate(1, p::next), false);
            p.check(LongStream.iterate(1L, p::next), false);
            p.check(FloatStream.iterate(1f, p::next), false);
            p.check(DoubleStream.iterate(1d, p::next), false);
        }
    }

    @Test
    void recursiveReadsDoNotStealTheNextPermit() throws IllegalAccessException {
        final Iterator<?>[] input = new Iterator<?>[1];
        final int[] checks = { 0 };
        final int[] steps = { 0 };
        final BooleanSupplier condition = () -> {
            if (++checks[0] == 1) {
                assertThrows(IllegalStateException.class, input[0]::next);
                assertThrows(IllegalStateException.class, input[0]::hasNext);
            }
            return checks[0] <= 2;
        };
        try (Stream<Integer> values = Stream.iterate(1, condition, previous -> {
            if (++steps[0] == 1) {
                assertTrue(input[0].hasNext());
                input[0].next();
            }
            return previous + 1;
        })) {
            input[0] = values.iteratorEx();
            assertEquals(1, input[0].next());
            assertThrows(IllegalStateException.class, input[0]::next);
            assertEquals(2, input[0].next());
            assertFalse(input[0].hasNext());
            assertEquals(3, checks[0]);
            assertEquals(2, steps[0]);
            assertReleased(input[0], condition, 4);
        }
    }

    @Test
    void predicateIterationDiscardsItsCallbacksAfterTestingTheLastCandidate() throws IllegalAccessException {
        final Gate gate = new Gate(1);
        for (final var stream : java.util.List.<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> of(Stream.iterate(1, n -> gate.getAsBoolean(), n -> n + 1),
                ByteStream.iterate((byte) 1, n -> gate.getAsBoolean(), n -> (byte) (n + 1)),
                CharStream.iterate((char) 1, n -> gate.getAsBoolean(), n -> (char) (n + 1)),
                ShortStream.iterate((short) 1, n -> gate.getAsBoolean(), n -> (short) (n + 1)), IntStream.iterate(1, n -> gate.getAsBoolean(), n -> n + 1),
                LongStream.iterate(1L, n -> gate.getAsBoolean(), n -> n + 1), FloatStream.iterate(1f, n -> gate.getAsBoolean(), n -> n + 1),
                DoubleStream.iterate(1d, n -> gate.getAsBoolean(), n -> n + 1))) {
            try (stream) {
                gate.checks = 0;
                final var iter = stream.iterator();
                assertTrue(iter.hasNext());
                iter.next();
                assertFalse(iter.hasNext());
                assertEquals(2, gate.checks);
                assertReleased(iter, gate, 4);
            }
        }
    }
}
