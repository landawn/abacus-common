package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.u.Optional;

/**
 * Tests of the deep review 2026-12-04, group G07: Collectors.java, base lines 1-4587 (create, toCollection .. toArray, the
 * primitive list/array collectors, onlyOne/first/last, joining, filtering/mapping/flatMapping, collectingAndThen,
 * collectingOr*, distinctBy*, counting, min/minBy and max(Comparator)).
 */
public class DeepReview20261204G07Test extends TestBase {

    /** A collector whose components can be null, to check how the composing collectors validate a downstream. */
    private static final class RawCollector<T, A, R> implements Collector<T, A, R> {
        private final Supplier<A> supplier;
        private final BiConsumer<A, T> accumulator;
        private final BinaryOperator<A> combiner;
        private final Function<A, R> finisher;
        private final Set<Characteristics> characteristics;

        RawCollector(final Supplier<A> supplier, final BiConsumer<A, T> accumulator, final BinaryOperator<A> combiner, final Function<A, R> finisher,
                final Set<Characteristics> characteristics) {
            this.supplier = supplier;
            this.accumulator = accumulator;
            this.combiner = combiner;
            this.finisher = finisher;
            this.characteristics = characteristics;
        }

        @Override
        public Supplier<A> supplier() {
            return supplier;
        }

        @Override
        public BiConsumer<A, T> accumulator() {
            return accumulator;
        }

        @Override
        public BinaryOperator<A> combiner() {
            return combiner;
        }

        @Override
        public Function<A, R> finisher() {
            return finisher;
        }

        @Override
        public Set<Characteristics> characteristics() {
            return characteristics;
        }
    }

    private static <T, A, R> void assertCollectorParts(final Collector<T, A, R> collector, final Class<?> containerType, final List<T> left,
            final List<T> right) {
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), collector.characteristics());

        final A a = collector.supplier().get();
        final A b = collector.supplier().get();
        assertSame(containerType, a.getClass());
        assertTrue(a != b, "every container is a new one");

        for (final T t : left) {
            collector.accumulator().accept(a, t);
        }

        for (final T t : right) {
            collector.accumulator().accept(b, t);
        }

        // the combiner keeps the left container and appends the right one (left-preserving, as toCollection(Supplier))
        final A combined = collector.combiner().apply(a, b);
        assertSame(a, combined);

        final List<T> expected = new LinkedList<>(left);
        expected.addAll(right);
        assertEquals(expected, new LinkedList<>((Collection<?>) combined));
    }

    // G07-1: toLinkedList() / toQueue() / toDeque() are built directly (as toList() is), without the null-checking supplier
    // wrapper of toCollection(Supplier). The results, the container types, null elements, the characteristics and the
    // left-preserving combiner are unchanged.
    @Test
    public void testToLinkedListQueueDeque_builtDirectly() {
        final List<String> left = Arrays.asList("a", null, "b");
        final List<String> right = Arrays.asList("c", null);

        assertCollectorParts(Collectors.<String> toLinkedList(), LinkedList.class, left, right);
        assertCollectorParts(Collectors.<String> toQueue(), LinkedList.class, left, right);
        assertCollectorParts(Collectors.<String> toDeque(), LinkedList.class, left, right);

        final LinkedList<String> linkedList = Stream.of("x", null, "y").collect(Collectors.toLinkedList());
        assertEquals(Arrays.asList("x", null, "y"), linkedList);

        final Queue<String> queue = Stream.of("x", null, "y").collect(Collectors.toQueue());
        assertEquals("x", queue.poll());
        assertEquals(null, queue.poll());
        assertEquals("y", queue.poll());
        assertTrue(queue.isEmpty());

        final Deque<String> deque = Stream.of("x", "y", "z").collect(Collectors.toDeque());
        assertEquals("z", deque.pollLast());
        assertEquals("x", deque.pollFirst());
        assertEquals("y", deque.peek());

        assertTrue(Stream.<String> empty().collect(Collectors.toLinkedList()).isEmpty());
        assertTrue(Stream.<String> empty().collect(Collectors.toQueue()).isEmpty());
        assertTrue(Stream.<String> empty().collect(Collectors.toDeque()).isEmpty());

        // JDK parallel streams combine partial results in encounter order
        final List<Integer> expected = IntStream.range(0, 10_000).boxed().toList();
        assertEquals(expected, java.util.stream.IntStream.range(0, 10_000).boxed().parallel().collect(Collectors.toLinkedList()));
        assertEquals(expected, new LinkedList<>(java.util.stream.IntStream.range(0, 10_000).boxed().parallel().collect(Collectors.toQueue())));
        assertEquals(expected, new LinkedList<>(java.util.stream.IntStream.range(0, 10_000).boxed().parallel().collect(Collectors.toDeque())));

        // abacus parallel streams: every element arrives once (order unspecified)
        final List<Integer> parallel = new LinkedList<>(Stream.range(0, 10_000).parallel(4).collect(Collectors.toLinkedList()));
        parallel.sort(null);
        assertEquals(expected, parallel);

        // as a downstream collector
        assertEquals(Arrays.asList(1, 3, 5), Stream.of(1, 2, 3, 4, 5).collect(Collectors.groupingBy(i -> i % 2, Collectors.toLinkedList())).get(1));
    }

    // G07-2 (Javadoc): filtering / mapping / flatMapping / flatmapping reject a downstream whose supplier, accumulator or
    // combiner (or, without IDENTITY_FINISH, finisher) is null with IllegalArgumentException when the collector is created;
    // collectingAndThen rejects a null supplier, accumulator or combiner there. Pins the documented @throws.
    @Test
    public void testComposingCollectors_rejectBrokenDownstreamAtCreation() {
        final Supplier<List<Object>> supplier = LinkedList::new;
        final BiConsumer<List<Object>, Object> accumulator = List::add;
        final BinaryOperator<List<Object>> combiner = (a, b) -> {
            a.addAll(b);
            return a;
        };
        final Function<List<Object>, Object> finisher = List::size;
        final Set<Characteristics> none = EnumSet.noneOf(Characteristics.class);
        final Set<Characteristics> id = EnumSet.of(Characteristics.IDENTITY_FINISH);

        final List<Collector<Object, List<Object>, Object>> broken = Arrays.asList(new RawCollector<>(null, accumulator, combiner, finisher, none),
                new RawCollector<>(supplier, null, combiner, finisher, none), new RawCollector<>(supplier, accumulator, null, finisher, none),
                new RawCollector<>(supplier, accumulator, combiner, null, none), new RawCollector<>(null, accumulator, combiner, null, id),
                new RawCollector<>(supplier, null, combiner, null, id), new RawCollector<>(supplier, accumulator, null, null, id));

        for (final Collector<Object, List<Object>, Object> downstream : broken) {
            assertThrows(IllegalArgumentException.class, () -> Collectors.filtering(x -> true, downstream));
            assertThrows(IllegalArgumentException.class, () -> Collectors.mapping(x -> x, downstream));
            assertThrows(IllegalArgumentException.class, () -> Collectors.flatMapping(x -> Stream.<Object> empty(), downstream));
            assertThrows(IllegalArgumentException.class, () -> Collectors.flatmapping(x -> Arrays.asList(x), downstream));
        }

        for (final Collector<Object, List<Object>, Object> downstream : Arrays.asList(broken.get(0), broken.get(1), broken.get(2))) {
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingAndThen(downstream, x -> x));
        }

        // an IDENTITY_FINISH downstream with a null finisher is accepted: its finisher() is never called
        final Collector<Object, List<Object>, Object> identity = new RawCollector<>(supplier, accumulator, combiner, null, id);
        assertEquals(Arrays.asList(2, 3), Stream.of(1, 2, 3).collect(Collectors.filtering(x -> (Integer) x > 1, identity)));
        assertEquals(Arrays.asList(2, 3, 4), Stream.of(1, 2, 3).collect(Collectors.mapping(x -> (Integer) x + 1, identity)));
    }

    // G07-3 (Javadoc): distinctByToList / distinctByToCollection compare keys with equals(): two equal arrays are two
    // keys (identity), unlike Stream.distinctBy, which compares array keys by content.
    @Test
    public void testDistinctByCollectors_arrayKeysByIdentity() {
        final int[] k1 = { 1, 2 };
        final int[] k2 = { 1, 2 };
        final Function<String, int[]> keyMapper = s -> s.startsWith("x") ? k1 : k2;

        assertEquals(Arrays.asList("x1", "y1"), Stream.of("x1", "y1", "x2", "y2").collect(Collectors.distinctByToList(keyMapper)));
        assertEquals(Arrays.asList("x1", "y1"), Stream.of("x1", "y1", "x2", "y2").collect(Collectors.distinctByToCollection(keyMapper, LinkedList::new)));
        assertEquals(Integer.valueOf(2), Stream.of("x1", "y1", "x2", "y2").collect(Collectors.distinctByToCounting(keyMapper)));

        // Stream.distinctBy compares the same keys by content
        assertEquals(Arrays.asList("x1"), Stream.of("x1", "y1", "x2", "y2").distinctBy(keyMapper).toList());
    }

    // G07-4 (Javadoc, mirrors g08's maxOrElse*): the natural-order minOrElse(T) / minOrElseGet(Supplier) / minOrElseThrow()
    // order nulls last, so a stream holding only null elements gives null; the default, the supplier and the exception
    // are for an empty stream only.
    @Test
    public void testNaturalMinOrElse_onlyNullElements() {
        final int[] supplierCalls = { 0 };
        final Supplier<Integer> supplier = () -> {
            supplierCalls[0]++;
            return 7;
        };

        assertEquals(null, Stream.of((Integer) null, null).collect(Collectors.minOrElse(7)));
        assertEquals(null, Stream.of((Integer) null, null).collect(Collectors.minOrElseGet(supplier)));
        assertEquals(null, Stream.of((Integer) null, null).collect(Collectors.minOrElseThrow()));
        assertEquals(0, supplierCalls[0]);

        assertEquals(Integer.valueOf(1), Stream.of(3, null, 1).collect(Collectors.minOrElse(7)));
        assertEquals(Integer.valueOf(1), Stream.of((Integer) null, 3, 1).collect(Collectors.minOrElseGet(supplier)));
        assertEquals(Integer.valueOf(2), Stream.of((Integer) null, 2).collect(Collectors.minOrElseThrow()));
        assertEquals(0, supplierCalls[0]);

        assertEquals(Integer.valueOf(7), Stream.<Integer> empty().collect(Collectors.minOrElse(7)));
        assertEquals(Integer.valueOf(7), Stream.<Integer> empty().collect(Collectors.minOrElseGet(supplier)));
        assertEquals(1, supplierCalls[0]);
        assertThrows(java.util.NoSuchElementException.class, () -> Stream.<Integer> empty().collect(Collectors.minOrElseThrow()));
    }

    private static String onlyOneMessage(final java.util.stream.Stream<?> source) {
        return assertThrows(TooManyElementsException.class, () -> source.collect(Collectors.onlyOne())).getMessage();
    }

    private static String streamOnlyOneMessage(final Object... elements) {
        return assertThrows(TooManyElementsException.class, () -> Stream.of(elements).onlyOne()).getMessage();
    }

    // G07-5: Collectors.onlyOne() / onlyOne(Predicate) report a second element with the message of Stream.onlyOne and
    // Seq.onlyOne, "There are at least two elements: a, b", each element's N.toString(..) abbreviated to 128 characters
    // (r175: "More than one element"), from the accumulator (sequential) and from the combiner (two partial results).
    @Test
    public void testOnlyOne_tooManyElementsMessage() {
        assertEquals("There are at least two elements: a, b",
                assertThrows(TooManyElementsException.class, () -> Stream.of("a", "b", "c").collect(Collectors.onlyOne())).getMessage());
        assertEquals("There are at least two elements: 2, 3",
                assertThrows(TooManyElementsException.class, () -> Stream.of(1, 2, 3).collect(Collectors.onlyOne(i -> i > 1))).getMessage());

        // null elements and arrays: rendered by N.toString, as Stream.onlyOne
        assertEquals("There are at least two elements: null, x", onlyOneMessage(java.util.stream.Stream.of(null, "x")));
        assertEquals("There are at least two elements: x, null", onlyOneMessage(java.util.stream.Stream.of("x", null)));
        assertEquals("There are at least two elements: null, null", onlyOneMessage(java.util.stream.Stream.of(null, null)));
        assertEquals("There are at least two elements: [1, 2], [3]", onlyOneMessage(java.util.stream.Stream.of(new int[] { 1, 2 }, new int[] { 3 })));

        // long elements: the first 125 characters and "..." (128 in all); an element of exactly 128 characters is kept whole
        final String longA = "a".repeat(300);
        final String longB = "b".repeat(129);
        final String exact = "c".repeat(128);
        assertEquals("There are at least two elements: " + "a".repeat(125) + "..., " + "b".repeat(125) + "...",
                onlyOneMessage(java.util.stream.Stream.of(longA, longB)));
        assertEquals("There are at least two elements: " + exact + ", x", onlyOneMessage(java.util.stream.Stream.of(exact, "x")));

        // the same text as Stream.onlyOne for the same elements
        for (final Object[] elements : Arrays.asList(new Object[] { "a", "b" }, new Object[] { null, "x" }, new Object[] { longA, longB },
                new Object[] { new int[] { 1, 2 }, new int[] { 3 } })) {
            assertEquals(streamOnlyOneMessage(elements), onlyOneMessage(Arrays.stream(elements)));
        }

        // combiner: two nonempty partial results; one empty side is no failure
        @SuppressWarnings({ "rawtypes", "unchecked" })
        final Collector<Object, Object, Object> collector = (Collector) Collectors.onlyOne();
        final Object left = collector.supplier().get();
        final Object right = collector.supplier().get();
        final Object empty = collector.supplier().get();
        collector.accumulator().accept(left, "L");
        collector.accumulator().accept(right, null);
        assertEquals("There are at least two elements: L, null",
                assertThrows(TooManyElementsException.class, () -> collector.combiner().apply(left, right)).getMessage());
        assertEquals(Optional.of("L"), collector.finisher().apply(collector.combiner().apply(empty, left)));

        // parallel streams: the message names two of the elements
        final String parallel = assertThrows(TooManyElementsException.class, () -> Stream.of("p", "q", "r", "s").parallel(2).collect(Collectors.onlyOne()))
                .getMessage();
        assertTrue(parallel.matches("There are at least two elements: [pqrs], [pqrs]"), parallel);
        final TooManyElementsException jdkParallel = assertThrows(TooManyElementsException.class,
                () -> java.util.stream.Stream.of("p", "q").parallel().collect(Collectors.onlyOne()));
        // ForkJoinTask can wrap an exception raised on a different worker in another exception of the same type.
        final TooManyElementsException original = jdkParallel.getCause() instanceof TooManyElementsException cause ? cause : jdkParallel;
        assertEquals("There are at least two elements: p, q", original.getMessage());
    }

    @Test
    public void testOnlyOneAbbreviatesTheFallbackWhenFormattingThrowsAnError() {
        // The qualified class name alone exceeds the 128-character limit.
        class ElementWhoseToStringThrowsAnAssertionErrorWhileFormattingTheDuplicateElementMessage {
            @Override
            public String toString() {
                throw new AssertionError("formatting failed");
            }
        }

        final Object element = new ElementWhoseToStringThrowsAnAssertionErrorWhileFormattingTheDuplicateElementMessage();
        final String name = element.getClass().getName();
        assertTrue(name.length() > 128);
        final String abbreviated = name.substring(0, 125) + "...";
        assertEquals("There are at least two elements: " + abbreviated + ", ok", onlyOneMessage(java.util.stream.Stream.of(element, "ok")));
        assertOnlyOneCombinerMessage(Collectors.onlyOne(x -> true), element, "There are at least two elements: ok, " + abbreviated);
    }

    private static <A> void assertOnlyOneCombinerMessage(final Collector<Object, A, ?> collector, final Object element, final String expected) {
        final A left = collector.supplier().get();
        final A right = collector.supplier().get();
        collector.accumulator().accept(left, "ok");
        collector.accumulator().accept(right, element);
        assertEquals(expected, assertThrows(TooManyElementsException.class, () -> collector.combiner().apply(left, right)).getMessage());
    }

    @Test
    public void testOnlyOnePropagatesFatalFormattingFailure() {
        final InternalError fatal = new InternalError("formatting failed");
        final Object element = new Object() {
            @Override
            public String toString() {
                throw fatal;
            }
        };
        assertSame(fatal, assertThrows(InternalError.class, () -> java.util.stream.Stream.of("ok", element).collect(Collectors.onlyOne())));
    }
}
