package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.IndexedChar;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.function.CharBiPredicate;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.CharTriPredicate;

public class AbstractCharStreamTest extends TestBase {

    @Test
    public void testScanInitializesOnlyAfterSuccessfulSourceRead() {
        final IllegalStateException failure = new IllegalStateException("first read failed");
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger accumulatorCalls = new java.util.concurrent.atomic.AtomicInteger();

        try (CharStream stream = CharStream.of(new char[] { 1, 2, 3 }).map(value -> {
            if (attempts.getAndIncrement() == 0) {
                throw failure;
            }
            return value;
        }).scan((left, right) -> {
            accumulatorCalls.incrementAndGet();
            return (char) (left + right);
        })) {
            final com.landawn.abacus.util.CharIterator iter = stream.iterator();
            org.junit.jupiter.api.Assertions.assertSame(failure, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::nextChar));
            org.junit.jupiter.api.Assertions.assertEquals((char) 2, iter.nextChar());
            org.junit.jupiter.api.Assertions.assertEquals(0, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertEquals((char) 5, iter.nextChar());
            org.junit.jupiter.api.Assertions.assertEquals(1, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertFalse(iter.hasNext());
        }
    }

    private static final char[] TEST_ARRAY = new char[] { 'a', 'b', 'c', 'd', 'e' };
    private CharStream stream;
    private CharStream stream2;

    protected CharStream createCharStream(char[] array) {
        return CharStream.of(array);
    }

    @BeforeEach
    public void setUp() {
        stream = createCharStream(TEST_ARRAY);
        stream2 = createCharStream(TEST_ARRAY);
    }

    @Test
    public void testRateLimited() {
        RateLimiter rateLimiter = RateLimiter.create(100);
        long startTime = System.nanoTime();
        createCharStream(
                new char[] { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't', 'u', 'v', 'w', 'x', 'y', 'z' })
                        .rateLimited(rateLimiter)
                        .forEach(c -> {
                        });
        long endTime = System.nanoTime();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(endTime - startTime) > 200);
    }

    @Test
    public void testDelay() {
        long startTime = System.nanoTime();
        createCharStream(new char[] { 'a', 'b', 'c' }).delay(Duration.ofMillis(100)).forEach(c -> {
        });
        long endTime = System.nanoTime();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(endTime - startTime) < 300);
    }

    @Test
    public void testSkipUntil() {
        char[] data = { 'a', 'b', 'c', 'd', 'e' };
        CharStream s = createCharStream(data);
        List<Character> result = s.skipUntil(c -> c == 'c').boxed().toList();
        assertEquals(Arrays.asList('c', 'd', 'e'), result);

        result = createCharStream(data).skipUntil(c -> c == 'z').boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] {}).skipUntil(c -> c == 'c').boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testDistinct() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'a', 'c', 'b', 'd' }).distinct().boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);

        result = createCharStream(new char[] {}).distinct().boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a', 'a', 'a' }).distinct().boxed().toList();
        assertEquals(Arrays.asList('a'), result);
    }

    @Test
    public void testFlatmapCharArray() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).flatMapArray(c -> new char[] { c, Character.toUpperCase(c) }).boxed().toList();
        assertEquals(Arrays.asList('a', 'A', 'b', 'B'), result);

        result = createCharStream(new char[] {}).flatMapArray(c -> new char[] { c }).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testFlatmapWithCharArray() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<char[]> mapper = c -> new char[] { c, Character.toUpperCase(c) };
        char[] result = stream.flatMapArray(mapper).toArray();
        assertArrayEquals(new char[] { 'a', 'A', 'b', 'B' }, result);
    }

    @Test
    public void testFlatmapToObjCollection() {
        List<String> result = createCharStream(new char[] { 'a', 'b' })
                .flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertEquals(Arrays.asList("a", "A", "b", "B"), result);

        result = createCharStream(new char[] {}).flatmapToObj(c -> Arrays.asList(String.valueOf(c))).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testFlatmapToObj() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<List<String>> mapper = c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c)));
        List<String> result = stream.flatmapToObj(mapper).toList();
        assertEquals(Arrays.asList("a", "A", "b", "B"), result);
    }

    @Test
    public void testFlattMapToObjArray() {
        List<String> result = createCharStream(new char[] { 'a', 'b' })
                .flatMapArrayToObj(c -> new String[] { String.valueOf(c), String.valueOf(Character.toUpperCase(c)) })
                .toList();
        assertEquals(Arrays.asList("a", "A", "b", "B"), result);

        result = createCharStream(new char[] {}).flatMapArrayToObj(c -> new String[] { String.valueOf(c) }).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testFlattMapToObj() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<String[]> mapper = c -> new String[] { String.valueOf(c), String.valueOf(Character.toUpperCase(c)) };
        List<String> result = stream.flatMapArrayToObj(mapper).toList();
        assertEquals(Arrays.asList("a", "A", "b", "B"), result);
    }

    @Test
    public void testMapPartial() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c' })
                .mapPartial(c -> c == 'b' ? OptionalChar.empty() : OptionalChar.of(Character.toUpperCase(c)))
                .boxed()
                .toList();
        assertEquals(Arrays.asList('A', 'C'), result);

        result = createCharStream(new char[] {}).mapPartial(OptionalChar::of).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testRangeMap() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c', 'e', 'f', 'g', 'i' })
                .rangeMap((c1, c2) -> (c2 - c1) == 1, (first, last) -> (char) (first + last))
                .boxed()
                .toList();
        assertEquals(Arrays.asList((char) ('a' + 'b'), (char) ('c' + 'c'), (char) ('e' + 'f'), (char) ('g' + 'g'), (char) ('i' + 'i')), result);

        result = createCharStream(new char[] { '1', '2', '3', ':', ';', '>', 'A' })
                .rangeMap((c1, c2) -> (c2 - c1) == 1, (first, last) -> (char) ((last - '0') - (first - '0') + '0'))
                .boxed()
                .toList();
        assertEquals(Arrays.asList((char) (('2' - '0') - ('1' - '0') + '0'), (char) (('3' - '0') - ('3' - '0') + '0'), (char) ((';' - '0') - (':' - '0') + '0'),
                (char) (('>' - '0') - ('>' - '0') + '0'), (char) (('A' - '0') - ('A' - '0') + '0')), result);
    }

    @Test
    public void testRangeMapToObj() {
        List<String> result = createCharStream(new char[] { 'a', 'b', 'c', 'e', 'f', 'g', 'i' })
                .rangeMapToObj((c1, c2) -> (c2 - c1) == 1, (first, last) -> String.format("%c-%c", first, last))
                .toList();
        assertEquals(Arrays.asList("a-b", "c-c", "e-f", "g-g", "i-i"), result);

        result = createCharStream(new char[] {}).rangeMapToObj((c1, c2) -> true, (c1, c2) -> "").toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCollapseCharList() {
        List<CharList> result = createCharStream(new char[] { 'a', 'b', 'd', 'e', 'f', 'h' }).collapse((c1, c2) -> (c2 - c1) <= 1).toList();
        assertEquals(Arrays.asList(CharList.of('a', 'b'), CharList.of('d', 'e', 'f'), CharList.of('h')), result);

        result = createCharStream(new char[] {}).collapse((c1, c2) -> true).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCollapseBinaryOperator() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'd', 'e', 'f', 'h' })
                .collapse((c1, c2) -> (c2 - c1) <= 1, (c1, c2) -> (char) (c1 + c2))
                .boxed()
                .toList();
        assertEquals(Arrays.asList((char) ('a' + 'b'), (char) ('d' + 'e' + 'f'), 'h'), result);

        result = createCharStream(new char[] {}).collapse((c1, c2) -> true, (c1, c2) -> c1).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCollapseTriPredicate() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'f', 'g', 'h', 'i' })
                .collapse((first, prev, current) -> (current - prev) == 1 && (current - first) < 3, (prev, current) -> (char) (prev + current))
                .boxed()
                .toList();
        assertEquals(Arrays.asList((char) ('a' + 'b' + 'c'), 'd', (char) ('f' + 'g' + 'h'), 'i'), result);

        result = createCharStream(new char[] {}).collapse((f, p, c) -> true, (p, c) -> p).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCollapse() {
        CharStream stream = createCharStream(new char[] { 'a', 'a', 'b', 'b', 'c' });
        CharBiPredicate collapsible = (a, b) -> a == b;
        List<CharList> result = stream.collapse(collapsible).toList();
        assertEquals(3, result.size());
        assertEquals(CharList.of('a', 'a'), result.get(0));
        assertEquals(CharList.of('b', 'b'), result.get(1));
        assertEquals(CharList.of('c'), result.get(2));
    }

    @Test
    public void testCollapseWithMergeFunction() {
        CharStream stream = createCharStream(new char[] { 'a', 'a', 'b', 'b', 'c' });
        CharBiPredicate collapsible = (a, b) -> a == b;
        CharBinaryOperator mergeFunction = (a, b) -> b;
        char[] result = stream.collapse(collapsible, mergeFunction).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testCollapseWithTriPredicate() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' });
        CharTriPredicate collapsible = (first, prev, curr) -> Math.abs(curr - prev) == 1;
        CharBinaryOperator mergeFunction = (a, b) -> b;
        char[] result = stream.collapse(collapsible, mergeFunction).toArray();
        assertEquals(1, result.length);
        assertEquals('e', result[0]);
    }

    @Test
    public void testCollapseCharBinaryOperator() {
        stream = CharStream.of(new char[] { 'a', 'b', 'c', 'f', 'g', 'h' });
        CharBiPredicate collapsible = (c1, c2) -> c2 == (char) (c1 + 1);
        CharBinaryOperator mergeFunction = (c1, c2) -> Character.MAX_VALUE;

        List<Character> result = stream.collapse(collapsible, mergeFunction).boxed().toList();
        assertEquals(Arrays.asList(Character.MAX_VALUE, Character.MAX_VALUE), result);

        stream = CharStream.of(new char[] { 'a', 'e', 'f' });
        result = stream.collapse(collapsible, mergeFunction).boxed().toList();
        assertEquals(Arrays.asList('a', Character.MAX_VALUE), result);

        result = CharStream.of(new char[] {}).collapse(collapsible, mergeFunction).boxed().toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testCollapseCharTriPredicate() {
        stream = CharStream.of(new char[] { 'a', 'b', 'c', 'f', 'g', 'h' });
        CharTriPredicate collapsible = (firstInGroup, current, next) -> {
            return (next - firstInGroup) < 3;
        };
        CharBinaryOperator mergeFunction = (c1, c2) -> (char) (c1 + c2);

        List<Character> result = stream.collapse(collapsible, mergeFunction).boxed().toList();
        assertEquals(Arrays.asList((char) 294, (char) 309), result);

        result = CharStream.of(new char[] {}).collapse(collapsible, mergeFunction).boxed().toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testSkipWithAction() {
        CharList droppedItems = new CharList();
        CharStream s = createCharStream(TEST_ARRAY);
        List<Character> result = s.skip(2, c -> droppedItems.add(c)).boxed().toList();

        assertEquals(Arrays.asList('c', 'd', 'e'), result);
        assertEquals(CharList.of('a', 'b'), droppedItems);

        droppedItems.clear();
        result = createCharStream(new char[] { 'a' }).skip(1, c -> droppedItems.add(c)).boxed().toList();
        assertEquals(0, result.size());
        assertEquals(CharList.of('a'), droppedItems);

        droppedItems.clear();
        result = createCharStream(new char[] {}).skip(1, c -> droppedItems.add(c)).boxed().toList();
        assertEquals(0, result.size());
        assertEquals(0, droppedItems.size());
    }

    @Test
    public void testFilterWithDroppedItemAction() {
        CharList droppedItems = new CharList();
        CharStream s = createCharStream(TEST_ARRAY);
        List<Character> result = s.filter(c -> c % 2 == 1, c -> droppedItems.add(c)).boxed().toList();

        assertEquals(Arrays.asList('a', 'c', 'e'), result);
        assertEquals(CharList.of('b', 'd'), droppedItems);

        droppedItems.clear();
        result = createCharStream(new char[] {}).filter(c -> true, c -> droppedItems.add(c)).boxed().toList();
        assertEquals(0, result.size());
        assertEquals(0, droppedItems.size());
    }

    @Test
    public void testFilterWithAction() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c', 'd' });
        List<Character> dropped = new ArrayList<>();
        CharPredicate predicate = c -> c > 'b';
        CharConsumer action = dropped::add;
        char[] result = stream.filter(predicate, action).toArray();
        assertArrayEquals(new char[] { 'c', 'd' }, result);
        assertEquals(Arrays.asList('a', 'b'), dropped);
    }

    @Test
    public void testFilterWithActionOnDroppedItem() {
        CharList dropped = new CharList();
        CharConsumer onDrop = dropped::add;
        CharPredicate predicate = c -> c != 'b' && c != 'd';

        CharStream newStream = stream.filter(predicate, onDrop);
        List<Character> result = newStream.boxed().toList();

        assertEquals(Arrays.asList('a', 'c', 'e'), result);
        assertEquals(Arrays.asList('b', 'd'), dropped.boxed());

        dropped.clear();
        newStream = CharStream.of(new char[] {}).filter(predicate, onDrop);
        result = newStream.boxed().toList();
        assertTrue(result.isEmpty());
        assertTrue(dropped.isEmpty());
    }

    @Test
    public void testDropWhileWithAction() {
        CharList droppedItems = new CharList();
        CharStream s = createCharStream(TEST_ARRAY);
        List<Character> result = s.dropWhile(c -> c != 'c', c -> droppedItems.add(c)).boxed().toList();

        assertEquals(Arrays.asList('c', 'd', 'e'), result);
        assertEquals(CharList.of('a', 'b'), droppedItems);

        droppedItems.clear();
        result = createCharStream(new char[] { 'a', 'b' }).dropWhile(c -> c == 'a', c -> droppedItems.add(c)).boxed().toList();
        assertEquals(Arrays.asList('b'), result);
        assertEquals(CharList.of('a'), droppedItems);

        droppedItems.clear();
        result = createCharStream(new char[] {}).dropWhile(c -> true, c -> droppedItems.add(c)).boxed().toList();
        assertEquals(0, result.size());
        assertEquals(0, droppedItems.size());
    }

    @Test
    public void testDropWhileWithActionOnDroppedItem() {
        CharList dropped = new CharList();
        CharConsumer onDrop = dropped::add;
        CharPredicate predicate = c -> c != 'c';

        CharStream newStream = stream.dropWhile(predicate, onDrop);
        List<Character> result = newStream.boxed().toList();

        assertEquals(Arrays.asList('c', 'd', 'e'), result);
        assertEquals(Arrays.asList('a', 'b'), dropped.boxed());

        dropped.clear();
        newStream = CharStream.of(new char[] {}).dropWhile(predicate, onDrop);
        result = newStream.boxed().toList();
        assertTrue(result.isEmpty());
        assertTrue(dropped.isEmpty());

        dropped.clear();
        newStream = CharStream.of(new char[] { 'a', 'b', 'c' }).dropWhile(c -> c < 'z', onDrop);
        result = newStream.boxed().toList();
        assertTrue(result.isEmpty());
        assertEquals(Arrays.asList('a', 'b', 'c'), dropped.boxed());
    }

    @Test
    public void testStep() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e', 'f', 'g' }).step(2).boxed().toList();
        assertEquals(Arrays.asList('a', 'c', 'e', 'g'), result);

        result = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e', 'f', 'g' }).step(3).boxed().toList();
        assertEquals(Arrays.asList('a', 'd', 'g'), result);

        result = createCharStream(new char[] { 'a' }).step(1).boxed().toList();
        assertEquals(Arrays.asList('a'), result);

        result = createCharStream(new char[] {}).step(1).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testStepWithZero() {
        assertThrows(IllegalArgumentException.class, () -> createCharStream(new char[] { 'a', 'b' }).step(0));
    }

    @Test
    public void testStepWithNegative() {
        assertThrows(IllegalArgumentException.class, () -> createCharStream(new char[] { 'a', 'b' }).step(-1));
    }

    @Test
    public void testScanAccumulator() {
        List<Character> result = createCharStream(new char[] { '1', '2', '3' }).scan((c1, c2) -> (char) (c1 + c2 - '0')).boxed().toList();
        assertEquals(Arrays.asList('1', (char) ('1' + '2' - '0'), (char) ('1' + '2' + '3' - '0' - '0')), result);

        result = createCharStream(new char[] {}).scan((c1, c2) -> c1).boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a' }).scan((c1, c2) -> c1).boxed().toList();
        assertEquals(Arrays.asList('a'), result);
    }

    @Test
    public void testScanInitAccumulator() {
        List<Character> result = createCharStream(new char[] { '1', '2', '3' }).scan('0', (c1, c2) -> (char) (c1 + c2 - '0')).boxed().toList();
        assertEquals(Arrays.asList((char) ('0' + '1' - '0'), (char) ('0' + '1' + '2' - '0' - '0'), (char) ('0' + '1' + '2' + '3' - '0' - '0' - '0')), result);

        result = createCharStream(new char[] {}).scan('x', (c1, c2) -> c1).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testScanInitIncludedAccumulator() {
        List<Character> result = createCharStream(new char[] { '1', '2', '3' }).scan('0', true, (c1, c2) -> (char) (c1 + c2 - '0')).boxed().toList();
        assertEquals(Arrays.asList('0', (char) ('0' + '1' - '0'), (char) ('0' + '1' + '2' - '0' - '0'), (char) ('0' + '1' + '2' + '3' - '0' - '0' - '0')),
                result);

        result = createCharStream(new char[] {}).scan('x', true, (c1, c2) -> c1).boxed().toList();
        assertEquals(Arrays.asList('x'), result);
    }

    @Test
    public void testScanInitInitIncludedAccumulator() {
        CharBinaryOperator accumulator = (c1, c2) -> (char) (c1 + c2);
        List<Character> result = CharStream.of(new char[] { 'b', 'c' }).scan('a', true, accumulator).boxed().toList();
        assertEquals(Arrays.asList('a', (char) 195, (char) 294), result);

        result = CharStream.of(new char[] {}).scan('z', true, accumulator).boxed().toList();
        assertEquals(Arrays.asList('z'), result);

        result = CharStream.of(new char[] {}).scan('z', false, accumulator).boxed().toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testScan() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        CharBinaryOperator accumulator = (a, b) -> (char) Math.max(a, b);
        char[] result = stream.scan(accumulator).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testScanWithInit() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        char init = 'z';
        CharBinaryOperator accumulator = (a, b) -> (char) Math.max(a, b);
        char[] result = stream.scan(init, accumulator).toArray();
        assertArrayEquals(new char[] { 'z', 'z', 'z' }, result);
    }

    @Test
    public void testScanWithInitIncluded() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        char init = 'z';
        CharBinaryOperator accumulator = (a, b) -> (char) Math.max(a, b);

        char[] result = stream.scan(init, true, accumulator).toArray();
        assertArrayEquals(new char[] { 'z', 'z', 'z', 'z' }, result);

        stream = createCharStream(new char[] { 'a', 'b', 'c' });
        result = stream.scan(init, false, accumulator).toArray();
        assertArrayEquals(new char[] { 'z', 'z', 'z' }, result);
    }

    @Test
    public void testIntersection() {
        Collection<Character> other = Arrays.asList('b', 'd', 'f');
        List<Character> result = createCharStream(TEST_ARRAY).intersection(other).boxed().toList();
        assertEquals(Arrays.asList('b', 'd'), result);

        result = createCharStream(new char[] {}).intersection(other).boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a', 'b' }).intersection(Arrays.asList()).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testDifference() {
        Collection<Character> other = Arrays.asList('b', 'd', 'f');
        List<Character> result = createCharStream(TEST_ARRAY).difference(other).boxed().toList();
        assertEquals(Arrays.asList('a', 'c', 'e'), result);

        result = createCharStream(new char[] {}).difference(other).boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a', 'b' }).difference(Arrays.asList()).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testSymmetricDifference() {
        Collection<Character> other = Arrays.asList('b', 'd', 'f', 'g');
        List<Character> result = createCharStream(TEST_ARRAY).symmetricDifference(other).boxed().toList();
        assertEquals(Arrays.asList('a', 'c', 'e', 'f', 'g'), result);

        result = createCharStream(new char[] {}).symmetricDifference(other).boxed().toList();
        assertEquals(Arrays.asList('b', 'd', 'f', 'g'), result);

        result = createCharStream(new char[] { 'a', 'b' }).symmetricDifference(Arrays.asList()).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testReversed() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c' }).reversed().boxed().toList();
        assertEquals(Arrays.asList('c', 'b', 'a'), result);

        result = createCharStream(new char[] {}).reversed().boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testRotated() {
        List<Character> result = createCharStream(TEST_ARRAY).rotated(2).boxed().toList();
        assertEquals(Arrays.asList('d', 'e', 'a', 'b', 'c'), result);

        result = createCharStream(TEST_ARRAY).rotated(-2).boxed().toList();
        assertEquals(Arrays.asList('c', 'd', 'e', 'a', 'b'), result);

        result = createCharStream(new char[] {}).rotated(1).boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a' }).rotated(1).boxed().toList();
        assertEquals(Arrays.asList('a'), result);
    }

    @Test
    public void testShuffled() {
        char[] original = { 'a', 'b', 'c', 'd', 'e' };
        List<Character> result = createCharStream(original).shuffled(new Random(0)).boxed().toList();
        assertEquals(original.length, result.size());
        assertTrue(result.containsAll(Arrays.asList('a', 'b', 'c', 'd', 'e')));
        assertTrue(Arrays.asList('a', 'b', 'c', 'd', 'e').containsAll(result));
        assertNotEquals(Arrays.asList('a', 'b', 'c', 'd', 'e'), result);
    }

    @Test
    public void testSorted() {
        List<Character> result = createCharStream(new char[] { 'c', 'a', 'e', 'b', 'd' }).sorted().boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd', 'e'), result);

        result = createCharStream(new char[] {}).sorted().boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a', 'b', 'c' }).sorted().boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c'), result);
    }

    @Test
    public void testReverseSorted() {
        List<Character> result = createCharStream(new char[] { 'c', 'a', 'e', 'b', 'd' }).reverseSorted().boxed().toList();
        assertEquals(Arrays.asList('e', 'd', 'c', 'b', 'a'), result);

        result = createCharStream(new char[] {}).reverseSorted().boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCycled() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).cycled().limit(5).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'a', 'b', 'a'), result);

        result = createCharStream(new char[] {}).cycled().limit(5).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCycledRounds() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).cycled(3).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'a', 'b', 'a', 'b'), result);

        result = createCharStream(new char[] { 'a', 'b' }).cycled(0).boxed().toList();
        assertEquals(0, result.size());

        result = createCharStream(new char[] { 'a', 'b' }).cycled(1).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);

        result = createCharStream(new char[] {}).cycled(5).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCycled_long() {
        CharStream stream = CharStream.of('a', 'b');
        List<Character> result = stream.cycled(3).collect(ArrayList::new, (list, value) -> list.add(value));
        assertEquals(Arrays.asList('a', 'b', 'a', 'b', 'a', 'b'), result);
    }

    @Test
    public void testCycledWithRounds() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });

        char[] result = stream.cycled(2).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'a', 'b', 'c' }, result);

        stream = createCharStream(new char[] { 'a', 'b', 'c' });
        result = stream.cycled(0).toArray();
        assertArrayEquals(new char[] {}, result);

        stream = createCharStream(new char[] { 'a', 'b', 'c' });
        result = stream.cycled(1).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);

        assertThrows(IllegalArgumentException.class, () -> {
            createCharStream(new char[] { 'a' }).cycled(-1);
        });
    }

    @Test
    public void testIndexed() {
        List<IndexedChar> result = createCharStream(new char[] { 'a', 'b', 'c' }).indexed().toList();
        assertEquals(3, result.size());
        assertEquals(IndexedChar.of('a', 0), result.get(0));
        assertEquals(IndexedChar.of('b', 1), result.get(1));
        assertEquals(IndexedChar.of('c', 2), result.get(2));

        result = createCharStream(new char[] {}).indexed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testBoxed() {
        List<Character> result = createCharStream(new char[] { 'a', 'b', 'c' }).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c'), result);

        result = createCharStream(new char[] {}).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testPrependAppend_Stream_Parallel() {
        char[] result = createCharStream(new char[] { 'c', 'd' }).parallel().prepend(CharStream.of('a', 'b')).append(CharStream.of('e')).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, result);
    }

    @Test
    public void testPrependChars() {
        List<Character> result = createCharStream(new char[] { 'c', 'd' }).prepend('a', 'b').boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);

        result = createCharStream(new char[] {}).prepend('a', 'b').boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);

        result = createCharStream(new char[] { 'c', 'd' }).prepend().boxed().toList();
        assertEquals(Arrays.asList('c', 'd'), result);
    }

    @Test
    public void testPrependCharStream() {
        List<Character> result = createCharStream(new char[] { 'c', 'd' }).prepend(createCharStream(new char[] { 'a', 'b' })).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);

        result = createCharStream(new char[] {}).prepend(createCharStream(new char[] { 'a', 'b' })).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);

        result = createCharStream(new char[] { 'c', 'd' }).prepend(createCharStream(new char[] {})).boxed().toList();
        assertEquals(Arrays.asList('c', 'd'), result);
    }

    @Test
    public void testPrependCharArray() {
        CharStream newStream = stream.prepend('x', 'y');
        List<Character> result = newStream.boxed().toList();
        assertEquals(Arrays.asList('x', 'y', 'a', 'b', 'c', 'd', 'e'), result);

        newStream = CharStream.of(new char[] {}).prepend('x');
        result = newStream.boxed().toList();
        assertEquals(Arrays.asList('x'), result);
    }

    @Test
    public void testPrependArray() {
        CharStream stream = createCharStream(new char[] { 'c', 'd', 'e' });
        char[] result = stream.prepend('a', 'b').toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, result);
    }

    @Test
    public void testPrependStream() {
        CharStream stream = createCharStream(new char[] { 'c', 'd', 'e' });
        CharStream toPrePend = createCharStream(new char[] { 'a', 'b' });
        char[] result = stream.prepend(toPrePend).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, result);
    }

    @Test
    public void testPrependOptionalChar() {
        List<Character> result = createCharStream(new char[] { 'b', 'c' }).prepend(OptionalChar.of('a')).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c'), result);

        result = createCharStream(new char[] { 'a', 'b' }).prepend(OptionalChar.empty()).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testPrependOptional() {
        CharStream stream = createCharStream(new char[] { 'b', 'c' });

        char[] result = stream.prepend(OptionalChar.of('a')).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);

        stream = createCharStream(new char[] { 'b', 'c' });
        result = stream.prepend(OptionalChar.empty()).toArray();
        assertArrayEquals(new char[] { 'b', 'c' }, result);
    }

    @Test
    public void testAppendChars() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).append('c', 'd').boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);

        result = createCharStream(new char[] {}).append('a', 'b').boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);

        result = createCharStream(new char[] { 'a', 'b' }).append().boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testAppendCharStream() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).append(createCharStream(new char[] { 'c', 'd' })).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);

        result = createCharStream(new char[] {}).append(createCharStream(new char[] { 'c', 'd' })).boxed().toList();
        assertEquals(Arrays.asList('c', 'd'), result);

        result = createCharStream(new char[] { 'a', 'b' }).append(createCharStream(new char[] {})).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testAppendCharArray() {
        CharStream newStream = stream.append('x', 'y');
        List<Character> result = newStream.boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd', 'e', 'x', 'y'), result);

        newStream = CharStream.of(new char[] {}).append('x');
        result = newStream.boxed().toList();
        assertEquals(Arrays.asList('x'), result);
    }

    @Test
    public void testAppendArray() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        char[] result = stream.append('d', 'e').toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, result);
    }

    @Test
    public void testAppendStream() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream toAppend = createCharStream(new char[] { 'd', 'e' });
        char[] result = stream.append(toAppend).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, result);
    }

    @Test
    public void testAppendOptionalChar() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).append(OptionalChar.of('c')).boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c'), result);

        result = createCharStream(new char[] { 'a', 'b' }).append(OptionalChar.empty()).boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testAppendOptional() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });

        char[] result = stream.append(OptionalChar.of('c')).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);

        stream = createCharStream(new char[] { 'a', 'b' });
        result = stream.append(OptionalChar.empty()).toArray();
        assertArrayEquals(new char[] { 'a', 'b' }, result);
    }

    @Test
    public void testAppendIfEmptyChars() {
        List<Character> result = createCharStream(new char[] {}).appendIfEmpty('a', 'b').boxed().toList();
        assertEquals(Arrays.asList('a', 'b'), result);

        result = createCharStream(new char[] { 'x', 'y' }).appendIfEmpty('a', 'b').boxed().toList();
        assertEquals(Arrays.asList('x', 'y'), result);

        result = createCharStream(new char[] {}).appendIfEmpty().boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testAppendIfEmptyCharArray() {
        CharStream newStream = stream.appendIfEmpty('x', 'y');
        List<Character> result = newStream.boxed().toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd', 'e'), result);

        newStream = CharStream.of(new char[] {}).appendIfEmpty('x', 'y');
        result = newStream.boxed().toList();
        assertEquals(Arrays.asList('x', 'y'), result);
    }

    @Test
    public void testAppendIfEmpty() {
        CharStream stream = createCharStream(new char[] {});
        char[] result = stream.appendIfEmpty('a', 'b').toArray();
        assertArrayEquals(new char[] { 'a', 'b' }, result);

        stream = createCharStream(new char[] { 'x', 'y' });
        result = stream.appendIfEmpty('a', 'b').toArray();
        assertArrayEquals(new char[] { 'x', 'y' }, result);
    }

    @Test
    public void testMergeWith() {
        CharStream s1 = createCharStream(new char[] { '1', '3', '5' });
        CharStream s2 = createCharStream(new char[] { '2', '4', '6' });

        List<Character> result = s1.mergeWith(s2, (c1, c2) -> c1 < c2 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).boxed().toList();
        assertEquals(Arrays.asList('1', '2', '3', '4', '5', '6'), result);

        result = createCharStream(new char[] { 'a' }).mergeWith(createCharStream(new char[] {}), (c1, c2) -> MergeResult.TAKE_FIRST).boxed().toList();
        assertEquals(Arrays.asList('a'), result);

        result = createCharStream(new char[] {}).mergeWith(createCharStream(new char[] { 'b' }), (c1, c2) -> MergeResult.TAKE_FIRST).boxed().toList();
        assertEquals(Arrays.asList('b'), result);
    }

    @Test
    public void testZipWithBinaryOperator() {
        CharStream s1 = createCharStream(new char[] { '1', '2', '3' });
        CharStream s2 = createCharStream(new char[] { 'a', 'b', 'c', 'd' });

        List<Character> result = s1.zipWith(s2, (c1, c2) -> (char) (c1 + c2)).boxed().toList();
        assertEquals(Arrays.asList((char) ('1' + 'a'), (char) ('2' + 'b'), (char) ('3' + 'c')), result);

        result = createCharStream(new char[] { '1' }).zipWith(createCharStream(new char[] {}), (c1, c2) -> c1).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testZipWithTernaryOperator() {
        CharStream s1 = createCharStream(new char[] { '1', '2', '3' });
        CharStream s2 = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream s3 = createCharStream(new char[] { 'x', 'y' });

        List<Character> result = s1.zipWith(s2, s3, (c1, c2, c3) -> (char) (c1 + c2 + c3)).boxed().toList();
        assertEquals(Arrays.asList((char) ('1' + 'a' + 'x'), (char) ('2' + 'b' + 'y')), result);

        result = createCharStream(new char[] {})
                .zipWith(createCharStream(new char[] { 'a', 'b', 'c' }), createCharStream(new char[] { 'x', 'y' }), (c1, c2, c3) -> c1)
                .boxed()
                .toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testZipWithThreeStreams() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream streamB = createCharStream(new char[] { 'x', 'y', 'z' });
        CharStream streamC = createCharStream(new char[] { '1', '2', '3' });
        CharTernaryOperator zipFunction = (a, b, c) -> c;
        char[] result = streamA.zipWith(streamB, streamC, zipFunction).toArray();
        assertArrayEquals(new char[] { '1', '2', '3' }, result);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        CharStream s1 = createCharStream(new char[] { '1', '2' });
        CharStream s2 = createCharStream(new char[] { 'a', 'b', 'c' });

        List<Character> result = s1.zipWith(s2, 'X', 'Y', (c1, c2) -> (char) (c1 + c2)).boxed().toList();
        assertEquals(Arrays.asList((char) ('1' + 'a'), (char) ('2' + 'b'), (char) ('X' + 'c')), result);

        result = createCharStream(new char[] {}).zipWith(createCharStream(new char[] {}), 'X', 'Y', (c1, c2) -> c1).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        CharStream s1 = createCharStream(new char[] { '1', '2' });
        CharStream s2 = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream s3 = createCharStream(new char[] { 'x' });

        List<Character> result = s1.zipWith(s2, s3, 'X', 'Y', 'Z', (c1, c2, c3) -> (char) (c1 + c2 + c3)).boxed().toList();
        assertEquals(Arrays.asList((char) ('1' + 'a' + 'x'), (char) ('2' + 'b' + 'Z'), (char) ('X' + 'c' + 'Z')), result);

        result = createCharStream(new char[] {}).zipWith(createCharStream(new char[] {}), createCharStream(new char[] {}), 'X', 'Y', 'Z', (c1, c2, c3) -> c1)
                .boxed()
                .toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testZipWith() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream streamB = createCharStream(new char[] { 'x', 'y', 'z' });
        CharBinaryOperator zipFunction = (a, b) -> (char) Math.max(a, b);
        char[] result = streamA.zipWith(streamB, zipFunction).toArray();
        assertArrayEquals(new char[] { 'x', 'y', 'z' }, result);
    }

    @Test
    public void testZipWithDefaultValues() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b' });
        CharStream streamB = createCharStream(new char[] { 'x', 'y', 'z' });
        char valueForNoneA = '0';
        char valueForNoneB = '9';
        CharBinaryOperator zipFunction = (a, b) -> (char) Math.max(a, b);
        char[] result = streamA.zipWith(streamB, valueForNoneA, valueForNoneB, zipFunction).toArray();
        assertArrayEquals(new char[] { 'x', 'y', 'z' }, result);
    }

    @Test
    public void testZipWithThreeStreamsAndDefaultValues() {
        CharStream streamA = createCharStream(new char[] { 'a' });
        CharStream streamB = createCharStream(new char[] { 'x', 'y' });
        CharStream streamC = createCharStream(new char[] { '1', '2', '3' });
        char valueForNoneA = '0';
        char valueForNoneB = '9';
        char valueForNoneC = '#';
        CharTernaryOperator zipFunction = (a, b, c) -> c;
        char[] result = streamA.zipWith(streamB, streamC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).toArray();
        assertArrayEquals(new char[] { '1', '2', '3' }, result);
    }

    @Test
    public void testToMapKeyAndValueMapperAndMapFactory() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'c' }).toMap(c -> String.valueOf(c), c -> (int) c, () -> N.newHashMap());
        assertEquals(3, result.size());
    }

    @Test
    public void testToMapKeyAndValueMapperAndMergeFunction() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c, (v1, v2) -> v1 + v2);
        assertEquals(2, result.size());
        assertEquals(97 + 97, (int) result.get("a"));
        assertEquals(98, (int) result.get("b"));
    }

    @Test
    public void testToMapKeyAndValueMapperMergeFunctionAndMapFactory() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c, (v1, v2) -> v1 + v2,
                () -> N.newLinkedHashMap());
        assertEquals(2, result.size());
    }

    @Test
    public void testToMap() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        Map<Character, String> result = stream.toMap(c -> c, c -> String.valueOf(c));
        assertEquals(3, result.size());
        assertEquals("a", result.get('a'));
        assertEquals("b", result.get('b'));
        assertEquals("c", result.get('c'));
    }

    @Test
    public void testToMapWithMapFactory() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        Map<Character, String> result = stream.toMap(c -> c, c -> String.valueOf(c), Suppliers.ofLinkedHashMap());
        assertTrue(result instanceof LinkedHashMap);
        assertEquals(3, result.size());
    }

    @Test
    public void testToMapWithMergeFunction() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'a' });
        Map<Character, String> result = stream.toMap(c -> c, c -> String.valueOf(c), (v1, v2) -> v1 + v2);
        assertEquals(2, result.size());
        assertEquals("aa", result.get('a'));
        assertEquals("b", result.get('b'));
    }

    @Test
    public void testToMapKeyAndValueMapper() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'c' }).toMap(c -> String.valueOf(c), c -> (int) c);
        assertEquals(3, result.size());
        assertEquals(97, (int) result.get("a"));
        assertEquals(98, (int) result.get("b"));
        assertEquals(99, (int) result.get("c"));

        result = createCharStream(new char[] {}).toMap(c -> String.valueOf(c), c -> (int) c);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testToMapKeyAndValueMapperDuplicateKeys() {
        assertThrows(IllegalStateException.class, () -> createCharStream(new char[] { 'a', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c));
    }

    @Test
    public void testToMapKeyMapperValueMapper() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'c' });
        Map<String, Integer> map = stream.toMap(c -> String.valueOf(c), c -> (int) c);
        assertEquals(3, map.size());
        assertEquals(Integer.valueOf(97), map.get("a"));
        assertEquals(Integer.valueOf(98), map.get("b"));
        assertEquals(Integer.valueOf(99), map.get("c"));

        map = CharStream.of(new char[] {}).toMap(c -> String.valueOf(c), c -> (int) c);
        assertTrue(map.isEmpty());

        try {
            CharStream.of(new char[] { 'a', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c);
            fail("Expected IllegalStateException for duplicate keys");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("Duplicate key"));
        }
    }

    @Test
    public void testToMapKeyMapperValueMapperMapFactory() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'c' });
        Map<String, Integer> map = stream.toMap(c -> String.valueOf(c), c -> (int) c, () -> new java.util.LinkedHashMap<>());
        assertEquals(3, map.size());
        assertEquals(Integer.valueOf(97), map.get("a"));
        assertEquals(Integer.valueOf(98), map.get("b"));
        assertEquals(Integer.valueOf(99), map.get("c"));
        assertTrue(map instanceof java.util.LinkedHashMap);
    }

    @Test
    public void testToMapKeyMapperValueMapperMergeFunction() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'a' });
        BinaryOperator<Integer> mergeFunction = (v1, v2) -> v1 + v2;
        Map<String, Integer> map = stream.toMap(c -> String.valueOf(c), c -> (int) c, mergeFunction);
        assertEquals(2, map.size());
        assertEquals(Integer.valueOf(97 + 97), map.get("a"));
        assertEquals(Integer.valueOf(98), map.get("b"));
    }

    @Test
    public void testToMapKeyMapperValueMapperMergeFunctionMapFactory() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'a' });
        BinaryOperator<Integer> mergeFunction = (v1, v2) -> v1 + v2;
        Map<String, Integer> map = stream.toMap(c -> String.valueOf(c), c -> (int) c, mergeFunction, () -> new java.util.TreeMap<>());
        assertEquals(2, map.size());
        assertEquals(Integer.valueOf(97 + 97), map.get("a"));
        assertEquals(Integer.valueOf(98), map.get("b"));
        assertTrue(map instanceof java.util.TreeMap);
    }

    @Test
    public void testGroupToWithMapFactory() {
        Map<Boolean, List<Character>> result = createCharStream(new char[] { 'a', 'b', 'c', 'd' }).groupTo(c -> c % 2 == 0,
                java.util.stream.Collectors.toList(), Suppliers.ofTreeMap());
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupTo() {
        Map<Boolean, List<Character>> result = createCharStream(new char[] { 'a', 'b', 'c', 'd' }).groupTo(c -> c % 2 == 0,
                java.util.stream.Collectors.toList());
        assertEquals(2, result.size());
        assertEquals(Arrays.asList('b', 'd'), result.get(true));
        assertEquals(Arrays.asList('a', 'c'), result.get(false));

        result = createCharStream(new char[] {}).groupTo(c -> true, java.util.stream.Collectors.toList());
        assertTrue(result.isEmpty());
    }

    @Test
    public void testGroupToCollector() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'a', 'c' });
        Map<String, List<Character>> map = stream.groupTo(c -> String.valueOf(c), Collectors.toList());
        assertEquals(3, map.size());
        assertEquals(Arrays.asList('a', 'a'), map.get("a"));
        assertEquals(Arrays.asList('b'), map.get("b"));
        assertEquals(Arrays.asList('c'), map.get("c"));

        map = CharStream.of(new char[] {}).groupTo(c -> String.valueOf(c), Collectors.toList());
        assertTrue(map.isEmpty());
    }

    @Test
    public void testGroupToCollectorMapFactory() throws Exception {
        stream = CharStream.of(new char[] { 'a', 'b', 'a', 'c' });
        Map<String, Set<Character>> map = stream.groupTo(c -> String.valueOf(c), Collectors.toSet(), () -> new LinkedHashMap<>());
        assertEquals(3, map.size());
        assertEquals(N.toSet('a'), map.get("a"));
        assertEquals(N.toSet('b'), map.get("b"));
        assertEquals(N.toSet('c'), map.get("c"));
        assertTrue(map instanceof java.util.LinkedHashMap);
    }

    @Test
    public void testForEachIndexed() {
        CharList processed = new CharList();
        createCharStream(new char[] { 'a', 'b', 'c' }).forEachIndexed((idx, c) -> processed.add((char) (c + idx)));
        assertEquals(CharList.of('a', (char) ('b' + 1), (char) ('c' + 2)), processed);

        processed.clear();
        createCharStream(new char[] {}).forEachIndexed((idx, c) -> processed.add(c));
        assertEquals(0, processed.size());
    }

    @Test
    public void testFirst() {
        OptionalChar first = createCharStream(new char[] { 'a', 'b', 'c' }).first();
        assertTrue(first.isPresent());
        assertEquals('a', first.get());

        first = createCharStream(new char[] {}).first();
        assertFalse(first.isPresent());
    }

    @Test
    public void testFirst_MultipleElements() {
        CharStream stream = CharStream.of('a', 'b', 'c');
        OptionalChar result = stream.first();
        assertTrue(result.isPresent());
        assertEquals('a', result.getAsChar());
    }

    @Test
    public void testLast() {
        OptionalChar last = createCharStream(new char[] { 'a', 'b', 'c' }).last();
        assertTrue(last.isPresent());
        assertEquals('c', last.get());

        last = createCharStream(new char[] { 'x' }).last();
        assertTrue(last.isPresent());
        assertEquals('x', last.get());

        last = createCharStream(new char[] {}).last();
        assertFalse(last.isPresent());
    }

    @Test
    public void testOnlyOne() {
        OptionalChar one = createCharStream(new char[] { 'a' }).onlyOne();
        assertTrue(one.isPresent());
        assertEquals('a', one.get());

        one = createCharStream(new char[] {}).onlyOne();
        assertFalse(one.isPresent());
    }

    @Test
    public void testOnlyOneTooManyElements() {
        assertThrows(TooManyElementsException.class, () -> createCharStream(new char[] { 'a', 'b' }).onlyOne());
    }

    @Test
    public void testFindAny() {
        OptionalChar result = createCharStream(new char[] { 'a', 'b', 'c' }).findAny(c -> c == 'b');
        assertTrue(result.isPresent());
        assertEquals('b', result.get());

        result = createCharStream(new char[] { 'a', 'b', 'c' }).findAny(c -> c == 'x');
        assertFalse(result.isPresent());

        result = createCharStream(new char[] {}).findAny(c -> true);
        assertFalse(result.isPresent());
    }

    @Test
    public void testPercentiles() {
        stream = CharStream.of(new char[] { 'a', 'e', 'c', 'd', 'b' });
        Optional<Map<Percentage, Character>> percentiles = stream.percentiles();
        assertTrue(percentiles.isPresent());
        Map<Percentage, Character> percentileMap = percentiles.get();

        assertEquals(43, percentileMap.values().size());

        Optional<Map<Percentage, Character>> emptyPercentiles = CharStream.of(new char[] {}).percentiles();
        assertFalse(emptyPercentiles.isPresent());
    }

    @Test
    public void testsummaryStatisticsAndPercentiles() {
        Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> summary = createCharStream(new char[] { '1', '2', '3', '4', '5' })
                .summaryStatisticsAndPercentiles();
        CharSummaryStatistics stats = summary.left();
        Optional<Map<Percentage, Character>> percentiles = summary.right();

        assertEquals(5, stats.getCount());
        assertEquals('1', stats.getMin());
        assertEquals('5', stats.getMax());
        assertEquals('1' + '2' + '3' + '4' + '5', stats.getSum());
        assertTrue(percentiles.isPresent());

        summary = createCharStream(new char[] {}).summaryStatisticsAndPercentiles();
        stats = summary.left();
        percentiles = summary.right();
        assertEquals(0, stats.getCount());
        assertFalse(percentiles.isPresent());
    }

    @Test
    public void testJoinDelimiterPrefixSuffix() {
        String result = createCharStream(new char[] { 'a', 'b', 'c' }).join("-", "[", "]");
        assertEquals("[a-b-c]", result);

        result = createCharStream(new char[] { 'a' }).join("-", "[", "]");
        assertEquals("[a]", result);

        result = createCharStream(new char[] {}).join("-", "[", "]");
        assertEquals("[]", result);
    }

    @Test
    public void testJoinCharSequenceCharSequenceCharSequence() {
        String result = stream.join(",", "[", "]");
        assertEquals("[a,b,c,d,e]", result);

        result = stream2.join("", "(", ")");
        assertEquals("(abcde)", result);

        result = CharStream.of(new char[] {}).join(",", "[", "]");
        assertEquals("[]", result);

        result = CharStream.of(new char[] { 'x' }).join(",", "[", "]");
        assertEquals("[x]", result);
    }

    @Test
    public void testJoin() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        String result = stream.join(", ", "[", "]");
        assertEquals("[a, b, c]", result);

        stream = createCharStream(new char[] { 'a', 'b', 'c' });
        result = stream.join("", "", "");
        assertEquals("abc", result);
    }

    @Test
    public void testJoinToJoiner() {
        Joiner joiner = Joiner.with(" - ", "<<", ">>");
        Joiner resultJoiner = createCharStream(new char[] { 'a', 'b', 'c' }).joinTo(joiner);
        assertEquals("<<a - b - c>>", resultJoiner.toString());

        joiner = Joiner.with(" - ", "<<", ">>");
        resultJoiner = createCharStream(new char[] {}).joinTo(joiner);
        assertEquals("<<>>", resultJoiner.toString());
    }

    @Test
    public void testJoinTo() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        Joiner joiner = Joiner.with(", ");
        Joiner result = stream.joinTo(joiner);
        assertEquals("a, b, c", result.toString());
    }

    @Test
    public void testJoinToRejectsNullForEmptyStream() {
        assertThrows(IllegalArgumentException.class, () -> createCharStream(new char[0]).joinTo(null));
    }

    @Test
    public void testCollectSupplierAccumulator() {
        StringBuilder sb = createCharStream(new char[] { 'a', 'b', 'c' }).collect(StringBuilder::new, StringBuilder::append);
        assertEquals("abc", sb.toString());

        sb = createCharStream(new char[] {}).collect(StringBuilder::new, StringBuilder::append);
        assertEquals("", sb.toString());
    }

    @Test
    public void testCollect() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        StringBuilder result = stream.collect(StringBuilder::new, (sb, c) -> sb.append(c));
        assertEquals("abc", result.toString());
    }

    @Test
    public void testCollectSupplierObjCharConsumer() {
        CharList charList = stream.collect(CharList::new, (c, e) -> c.add(e));
        assertEquals(Arrays.asList('a', 'b', 'c', 'd', 'e'), charList.boxed());

        charList = CharStream.of(new char[] {}).collect(CharList::new, CharList::add);
        assertTrue(charList.isEmpty());
    }

    @Test
    public void testIterator() {
        CharIterator iterator = createCharStream(new char[] { 'x', 'y', 'z' }).iterator();
        assertTrue(iterator.hasNext());
        assertEquals('x', iterator.nextChar());
        assertTrue(iterator.hasNext());
        assertEquals('y', iterator.nextChar());
        assertTrue(iterator.hasNext());
        assertEquals('z', iterator.nextChar());
        assertFalse(iterator.hasNext());
    }

    @Test
    public void testReversedRotatedReverseSorted_CountExhaustsIterator() {
        // reversed(): count() must consume all remaining elements
        CharIteratorEx revIter = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }).map(c -> c).reversed().iteratorEx();
        assertEquals(5L, revIter.count());
        assertFalse(revIter.hasNext());

        // rotated(): count() must consume all remaining elements
        CharIteratorEx rotIter = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }).map(c -> c).rotated(2).iteratorEx();
        assertEquals(5L, rotIter.count());
        assertFalse(rotIter.hasNext());

        // reverseSorted(): count() must consume all remaining elements
        CharIteratorEx rsIter = createCharStream(new char[] { 'c', 'a', 'd', 'a', 'e' }).map(c -> c).reverseSorted().iteratorEx();
        assertEquals(5L, rsIter.count());
        assertFalse(rsIter.hasNext());

        // After consuming a few elements first, count() returns the remaining count and exhausts the iterator
        CharIteratorEx revIter2 = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }).map(c -> c).reversed().iteratorEx();
        revIter2.nextChar();
        revIter2.nextChar();
        assertEquals(3L, revIter2.count());
        assertFalse(revIter2.hasNext());
    }

    @Test
    public void testReversedRotatedReverseSorted_ToArrayExhaustsIterator() {
        CharIteratorEx reversed = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }).map(c -> c).reversed().iteratorEx();
        assertEquals(5, reversed.toArray().length);
        assertFalse(reversed.hasNext());
        assertEquals(0, reversed.toArray().length);

        CharIteratorEx rotated = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }).map(c -> c).rotated(2).iteratorEx();
        rotated.nextChar();
        assertEquals(4, rotated.toArray().length);
        assertFalse(rotated.hasNext());
        assertEquals(0, rotated.toArray().length);

        CharIteratorEx reverseSorted = createCharStream(new char[] { 'c', 'a', 'd', 'a', 'e' }).map(c -> c).reverseSorted().iteratorEx();
        reverseSorted.nextChar();
        reverseSorted.nextChar();
        assertEquals(3, reverseSorted.toArray().length);
        assertFalse(reverseSorted.hasNext());
        assertEquals(0, reverseSorted.toArray().length);
    }

    @Test
    public void testDebounce_emptyEmitsNothing() {
        org.junit.jupiter.api.Assertions.assertEquals(0,
                createCharStream(new char[] {}).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray().length);
    }

    @Test
    public void testDebounce_singleElementSurvives() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { (char) 42 },
                createCharStream(new char[] { (char) 42 }).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray());
    }

    @Test
    public void testDebounce_coldStreamEmitsOnlyLastElement() {
        // A cold in-memory stream yields all elements with ~0 inter-arrival gap, so every element
        // except the last is superseded within the quiet window; only the final element survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { (char) 5 },
                createCharStream(new char[] { (char) 1, (char) 2, (char) 3, (char) 4, (char) 5 }).debounce(com.landawn.abacus.util.Duration.ofSeconds(1))
                        .toArray());
    }

    @Test
    public void testDebounce_slowSourceAllSurviveWhenGapAtLeastDuration() {
        // delay() makes each element arrive >= 60ms after the previous; with a 20ms quiet window
        // every element clears the window and survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { (char) 1, (char) 2, (char) 3 },
                createCharStream(new char[] { (char) 1, (char) 2, (char) 3 }).delay(com.landawn.abacus.util.Duration.ofMillis(60))
                        .debounce(com.landawn.abacus.util.Duration.ofMillis(20))
                        .toArray());
    }

    @Test
    public void testDebounce_invalidDurationThrows() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createCharStream(new char[] { (char) 1, (char) 2, (char) 3 }).debounce((com.landawn.abacus.util.Duration) null).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createCharStream(new char[] { (char) 1, (char) 2, (char) 3 }).debounce(com.landawn.abacus.util.Duration.ofMillis(0)).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createCharStream(new char[] { (char) 1, (char) 2, (char) 3 }).debounce(com.landawn.abacus.util.Duration.ofMillis(-100)).toArray());
    }

    // ---- perf review 2026-09-26 G085 begin ----
    // G085-01: rotated() nextX()/toArray() replaced the per-element modulo with a conditional subtraction and two bulk copies.
    @Test
    public void testRotated_nextAndToArrayMatchModuloOracle() {
        final int[] distances = { 0, 1, 2, 3, 5, 7, 8, 13, -1, -2, -3, -7, -8, -13, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE + 1 };

        for (int len = 0; len <= 8; len++) {
            final int from = 2;
            final char[] backing = new char[len + 5];

            for (int i = 0; i < backing.length; i++) {
                backing[i] = (char) ('a' + i * 3);
            }

            for (final int distance : distances) {
                final char[] expected = new char[len];

                for (int i = 0; i < len; i++) {
                    expected[i] = backing[from + (int) Math.floorMod((long) i - distance, (long) len)];
                }

                for (int source = 0; source < 2; source++) {
                    final String msg = "len=" + len + ", distance=" + distance + ", source=" + source;
                    final char[] copy = Arrays.copyOfRange(backing, from, from + len);

                    // full toArray()
                    assertArrayEquals(expected,
                            (source == 0 ? CharStream.of(backing, from, from + len) : CharStream.of(CharIterator.of(copy))).rotated(distance).toArray(), msg);

                    // next() for every element, then partial consumption followed by toArray() / advance() followed by toArray()
                    for (int k = 0; k <= len + 1; k++) {
                        final CharIteratorEx byNext = (source == 0 ? CharStream.of(backing, from, from + len) : CharStream.of(CharIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();

                        for (int j = 0; j < Math.min(k, len); j++) {
                            assertEquals(expected[j], byNext.nextChar(), msg + ", k=" + k + ", j=" + j);
                        }

                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byNext.toArray(), msg + ", k=" + k);
                        org.junit.jupiter.api.Assertions.assertFalse(byNext.hasNext(), msg);

                        final CharIteratorEx byAdvance = (source == 0 ? CharStream.of(backing, from, from + len) : CharStream.of(CharIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();
                        byAdvance.advance(k);
                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byAdvance.toArray(), msg + ", advance=" + k);
                    }
                }
            }
        }
    }
    // ---- perf review 2026-09-26 G085 end ----

    // ---- deep review 2026-11-02b G090 begin ----
    // G090-01 (perf pin): sorted()/shuffled(Random) results read through toArray() - empty, single and several elements;
    // array, iterator, mapped and parallel sources; and the reversed()/skip()/limit() stages that read the snapshot again.
    @Test
    public void testSortedShuffledToArray_sourcesAndSizes_g090b() {
        final char[][] inputs = { {}, { 'h' }, { 'c', '0', 'b', '0', 'j', 'a' }, { 'f', 'e', 'd', 'c', 'b', 'a', 'Z', 'Y', 'X', 'W', 'V', 'q' } };

        for (final char[] a : inputs) {
            final char[] expected = a.clone();
            java.util.Arrays.sort(expected);
            final char[] descending = new char[expected.length];

            for (int i = 0; i < expected.length; i++) {
                descending[i] = expected[expected.length - 1 - i];
            }

            final int k = Math.min(2, a.length);
            final char[] original = a.clone();

            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, CharStream.of(a).sorted().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(original, a);
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, CharStream.of(com.landawn.abacus.util.CharIterator.of(a.clone())).sorted().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, CharStream.of(a.clone()).map(x -> x).sorted().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, CharStream.of(a.clone()).parallel(2).sorted().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(descending, CharStream.of(a.clone()).map(x -> x).sorted().reversed().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(java.util.Arrays.copyOfRange(expected, k, expected.length),
                    CharStream.of(a.clone()).sorted().skip(2).toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(java.util.Arrays.copyOf(expected, k), CharStream.of(a.clone()).sorted().limit(2).toArray());

            final char[] shuffledExpected = a.clone();
            com.landawn.abacus.util.N.shuffle(shuffledExpected, new Random(42));
            org.junit.jupiter.api.Assertions.assertArrayEquals(shuffledExpected, CharStream.of(a.clone()).shuffled(new Random(42)).toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(shuffledExpected,
                    CharStream.of(com.landawn.abacus.util.CharIterator.of(a.clone())).shuffled(new Random(42)).toArray());
        }
    }

    // G090-01 (perf pin): toArray() on a partially consumed sorted() iterator returns exactly the remaining elements and
    // exhausts the iterator; an exhausted or empty one returns an empty array.
    @Test
    public void testSortedIterator_toArrayAfterPartialConsumption_g090b() {
        final com.landawn.abacus.util.CharIterator iter = CharStream.of('f', 'd', 'j', 'b', 'h').map(x -> x).sorted().iterator();
        org.junit.jupiter.api.Assertions.assertEquals('b', iter.nextChar());
        org.junit.jupiter.api.Assertions.assertTrue(iter.hasNext());
        org.junit.jupiter.api.Assertions.assertEquals('d', iter.nextChar());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { 'f', 'h', 'j' }, iter.toArray());
        org.junit.jupiter.api.Assertions.assertFalse(iter.hasNext());
        org.junit.jupiter.api.Assertions.assertEquals(0, iter.toArray().length);
        org.junit.jupiter.api.Assertions.assertThrows(java.util.NoSuchElementException.class, iter::nextChar);

        final com.landawn.abacus.util.CharIterator emptyIter = CharStream.of(com.landawn.abacus.util.CharIterator.of(new char[0])).sorted().iterator();
        org.junit.jupiter.api.Assertions.assertEquals(0, emptyIter.toArray().length);
        org.junit.jupiter.api.Assertions.assertFalse(emptyIter.hasNext());
    }

    // G090-01 (perf pin): sorted() stays lazy, and a failure while loading its snapshot is rethrown as the same instance by
    // every later access (toArray() included) without reading the source again.
    @Test
    public void testSortedIterator_loadFailureRethrownByEveryAccess_g090b() {
        final int[] calls = { 0 };
        final com.landawn.abacus.util.CharIterator iter = CharStream.of('b', 'c', 'd').map(x -> {
            calls[0]++;

            if (x == 'c') {
                throw new IllegalStateException("load failed");
            }

            return x;
        }).sorted().iterator();

        org.junit.jupiter.api.Assertions.assertEquals(0, calls[0]);

        final IllegalStateException first = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::toArray);
        org.junit.jupiter.api.Assertions.assertEquals("load failed", first.getMessage());
        org.junit.jupiter.api.Assertions.assertSame(first, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::toArray));
        org.junit.jupiter.api.Assertions.assertSame(first, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::hasNext));
        org.junit.jupiter.api.Assertions.assertSame(first, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::nextChar));
        org.junit.jupiter.api.Assertions.assertEquals(2, calls[0]);
    }

    // G090-01 (perf pin): the snapshot is loaded once on the terminal toArray() and the source's close handler runs once.
    @Test
    public void testSortedToArray_loadsOnceAndClosesSourceOnce_g090b() {
        final int[] closed = { 0 };
        final int[] calls = { 0 };
        final CharStream sorted = CharStream.of('d', 'b', 'c').map(x -> {
            calls[0]++;
            return x;
        }).onClose(() -> closed[0]++).sorted();

        org.junit.jupiter.api.Assertions.assertEquals(0, calls[0]);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { 'b', 'c', 'd' }, sorted.toArray());
        org.junit.jupiter.api.Assertions.assertEquals(3, calls[0]);
        org.junit.jupiter.api.Assertions.assertEquals(1, closed[0]);
    }

    // ---- deep review 2026-11-02b G090 end ----
    // ---- deep review 2026-11-02b G123 begin ----
    private static CharList drainG123(final CharIterator iter) {
        final CharList result = new CharList();

        while (iter.hasNext()) {
            result.add(iter.nextChar());
        }

        return result;
    }

    private static String outcomeG123(final java.util.function.Supplier<CharList> action) {
        try {
            return "OK " + Arrays.toString(action.get().toArray());
        } catch (final RuntimeException e) {
            return "EX " + e.getClass().getName();
        }
    }

    private static CharIterator brokenSourceOpG123(final int op) {
        final CharIterator failingSource = new CharIterator() {
            private int cnt = 0;

            @Override
            public boolean hasNext() {
                if (cnt >= 2) {
                    throw new IllegalStateException("source failure");
                }

                return true;
            }

            @Override
            public char nextChar() {
                return (char) cnt++;
            }
        };

        final CharStream stream = CharStream.of(failingSource);

        return (op == 0 ? stream.reversed() : op == 1 ? stream.reverseSorted() : stream.rotated(1)).iteratorEx();
    }

    // G123-01 (perf pin, port of G091-03): reversed()/rotated()/reverseSorted() iterators build toList() (used by toCharList())
    // from an exactly sized copy; pin it against the element-by-element walk for empty/single/partially consumed/sub-range/
    // iterator/parallel sources and rotate distances beyond the size.
    @Test
    public void testReversedRotatedReverseSorted_toCharList_g123() {
        assertArrayEquals(new char[] { 'e', 'd', 'c', 'b', 'a' }, CharStream.of('a', 'b', 'c', 'd', 'e').reversed().toCharList().toArray());
        assertArrayEquals(new char[] { 'd', 'e', 'a', 'b', 'c' }, CharStream.of('a', 'b', 'c', 'd', 'e').rotated(2).toCharList().toArray());
        assertArrayEquals(new char[] { 'b', 'c', 'd', 'e', 'a' }, CharStream.of('a', 'b', 'c', 'd', 'e').rotated(-1).toCharList().toArray());
        assertArrayEquals(new char[] { 'c', 'b', 'a' }, CharStream.of('c', 'a', 'b').reverseSorted().toCharList().toArray());
        assertTrue(CharStream.empty().reversed().toCharList().isEmpty());
        assertTrue(CharStream.empty().rotated(3).toCharList().isEmpty());
        assertTrue(CharStream.empty().reverseSorted().toCharList().isEmpty());
        final char[] source = { 'c', 'a', 'b' };
        final CharList reversed = CharStream.of(source).reversed().toCharList();
        reversed.set(0, 'z');
        reversed.add('g');
        final CharList rotated = CharStream.of(source).rotated(1).toCharList();
        rotated.set(0, 'z');
        final CharList reverseSorted = CharStream.of(source).reverseSorted().toCharList();
        reverseSorted.set(0, 'z');
        assertArrayEquals(new char[] { 'c', 'a', 'b' }, source);
        assertArrayEquals(new char[] { 'z', 'a', 'c', 'g' }, reversed.toArray());

        final int[] distances = { Integer.MIN_VALUE, -7, -1, 0, 1, 2, 6, Integer.MAX_VALUE };
        final List<java.util.function.UnaryOperator<CharStream>> ops = new ArrayList<>();
        ops.add(CharStream::reversed);
        ops.add(CharStream::reverseSorted);

        for (final int distance : distances) {
            ops.add(s -> s.rotated(distance));
        }

        for (int len = 0; len <= 6; len++) {
            final int n = len;
            final char[] padded = new char[n + 2];

            for (int i = 0; i < padded.length; i++) {
                padded[i] = (char) ('a' + (i * 5) % 7);
            }

            final char[] a = Arrays.copyOfRange(padded, 1, 1 + n);
            final List<java.util.function.Supplier<CharStream>> sources = List.of(() -> CharStream.of(a.clone()), () -> CharStream.of(padded, 1, 1 + n),
                    () -> CharStream.of(CharList.of(a.clone()).iterator()), () -> CharStream.of(a.clone()).parallel(2));

            for (final java.util.function.Supplier<CharStream> src : sources) {
                for (final java.util.function.UnaryOperator<CharStream> op : ops) {
                    assertArrayEquals(drainG123(op.apply(src.get()).iteratorEx()).toArray(), op.apply(src.get()).toCharList().toArray());

                    for (int consumed = 0; consumed <= n + 1; consumed++) {
                        final CharIterator expectedIter = op.apply(src.get()).iteratorEx();
                        final CharIterator iter = op.apply(src.get()).iteratorEx();

                        for (int i = 0; i < consumed && iter.hasNext(); i++) {
                            assertEquals(expectedIter.nextChar(), iter.nextChar());
                        }

                        final CharList rest = iter.toList();
                        assertArrayEquals(drainG123(expectedIter).toArray(), rest.toArray());
                        assertFalse(iter.hasNext());
                        assertTrue(iter.toList().isEmpty());
                        rest.add('g');
                        assertEquals('g', rest.get(rest.size() - 1));
                    }
                }
            }
        }
    }

    // G123-01 (perf pin): after a failed materialization, toList() must keep behaving like the element-by-element walk on every
    // retry (reversed() keeps the inherited walk while its backing array is still null).
    @Test
    public void testReversedRotatedReverseSorted_toListRetryAfterFailure_g123() {
        for (int op = 0; op < 3; op++) {
            final CharIterator viaToList = brokenSourceOpG123(op);
            final CharIterator viaWalk = brokenSourceOpG123(op);

            assertEquals("EX java.lang.IllegalStateException", outcomeG123(viaToList::toList));
            assertEquals("EX java.lang.IllegalStateException", outcomeG123(() -> drainG123(viaWalk)));

            for (int retry = 0; retry < 3; retry++) {
                assertEquals(outcomeG123(() -> drainG123(viaWalk)), outcomeG123(viaToList::toList), "op=" + op + ", retry=" + retry);
            }
        }
    }
    // ---- deep review 2026-11-02b G123 end ----

    private static CharStream par(final char... a) {
        return CharStream.of(a).parallel(2);
    }

    @Test
    public void testRateLimitedOnParallelStream() {
        final CharStream s = par('c', 'a', 'b').rateLimited(RateLimiter.create(100000));
        assertTrue(s.isParallel());
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, s.sorted().toArray());
    }

    @Test
    public void testDelayOnParallelStream() {
        final CharStream s = par('x', 'y').delay(java.time.Duration.ofMillis(1));
        assertTrue(s.isParallel());
        assertArrayEquals(new char[] { 'x', 'y' }, s.sorted().toArray());
    }

    @Test
    public void testDebounceIteratorExhaustion() {
        final CharIterator it = CharStream.of('a').debounce(com.landawn.abacus.util.Duration.ofMillis(1)).iterator();
        assertEquals('a', it.nextChar());
        assertThrows(NoSuchElementException.class, it::nextChar);
    }

    @Test
    public void testStepOne() {
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, CharStream.of(CharIterator.of('a', 'b', 'c')).step(1).toArray());
    }

    @Test
    public void testCycledHasNextAfterAllRounds() {
        final CharIterator it = CharStream.of('a', 'b').cycled(2).iterator();
        final StringBuilder sb = new StringBuilder();
        while (it.hasNext()) {
            sb.append(it.nextChar());
        }
        assertEquals("abab", sb.toString());
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
    }

    @Test
    public void testMergeWithOnParallelStream() {
        final CharStream s = par('a', 'c').mergeWith(CharStream.of('b', 'd'), (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        assertTrue(s.isParallel());
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, s.sorted().toArray());
    }

    @Test
    public void testPercentilesOnParallelUnsortedStream() {
        final Optional<Map<Percentage, Character>> p = par('c', 'a', 'b').percentiles();
        assertTrue(p.isPresent());
        assertEquals(Character.valueOf('a'), p.get().get(Percentage._0_0001));

        final var stats = par('z', 'm', 'a').summaryStatisticsAndPercentiles();
        assertEquals(3, stats.left().getCount());
        assertEquals(Character.valueOf('a'), stats.right().get().get(Percentage._0_0001));
    }

    @Test
    public void testCycledRoundsEndsOnFinalElement() {
        final CharIterator iter = CharStream.of(CharIterator.of('a', 'b')).cycled(2).iterator();

        assertEquals('a', iter.nextChar());
        assertEquals('b', iter.nextChar());
        assertEquals('a', iter.nextChar());
        assertEquals('b', iter.nextChar());

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);

        final CharIterator emptyIter = CharStream.of(CharIterator.of(new char[0])).cycled(3).iterator();
        assertFalse(emptyIter.hasNext());
    }

    @Test
    public void testSetOpsCloseStreamOnFailingCollection() {
        final RuntimeException boom = new RuntimeException("collection boom");
        final Collection<Character> failing = new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<Character> iterator() {
                throw boom;
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final java.util.concurrent.atomic.AtomicBoolean closed1 = new java.util.concurrent.atomic.AtomicBoolean();
        final CharStream s1 = CharStream.of(CharIterator.of('a', 'b')).onClose(() -> closed1.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s1.intersection(failing)));
        assertTrue(closed1.get());
        assertTrue(s1.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed2 = new java.util.concurrent.atomic.AtomicBoolean();
        final CharStream s2 = CharStream.of(CharIterator.of('a', 'b')).onClose(() -> closed2.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s2.difference(failing)));
        assertTrue(closed2.get());
        assertTrue(s2.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed3 = new java.util.concurrent.atomic.AtomicBoolean();
        final CharStream s3 = CharStream.of(CharIterator.of('a', 'b')).onClose(() -> closed3.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s3.symmetricDifference(failing)));
        assertTrue(closed3.get());
        assertTrue(s3.isClosed());
    }

    @Test
    public void testWave6DelayRotatedFlatMapArraySetOpsAndReverseSorted() {
        final CharStream base = CharStream.of(CharIterator.of('a', 'b', 'c'));
        org.junit.jupiter.api.Assertions.assertSame(base, base.delay(Duration.ZERO));
        org.junit.jupiter.api.Assertions.assertSame(base, base.rotated(0));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, base.toArray());

        try (CharStream s = CharStream.of(CharIterator.of('a', 'b')).flatMapArray(c -> new char[] { c, Character.toUpperCase(c) })) {
            final CharIteratorEx it = s.iteratorEx();
            assertEquals('a', it.nextChar());
            s.close();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextChar);
        }

        // Empty intersection still drains upstream; ASCII + non-ASCII + null -> '\0'
        final java.util.concurrent.atomic.AtomicInteger drained = new java.util.concurrent.atomic.AtomicInteger(0);
        assertArrayEquals(new char[0],
                CharStream.of(CharIterator.of('a', '中')).peek(c -> drained.incrementAndGet()).intersection(java.util.Collections.emptyList()).toArray());
        assertEquals(2, drained.get());

        assertArrayEquals(new char[] { 'a', '中', Character.MAX_VALUE },
                CharStream.of(CharIterator.of('\0', 'a', 'b', '中', Character.MAX_VALUE))
                        .intersection(Arrays.asList(null, 'a', '中', Character.MAX_VALUE))
                        .toArray());
        assertArrayEquals(new char[] { '\0', 'b' }, CharStream.of(CharIterator.of('\0', 'a', 'b', '中')).difference(Arrays.asList(null, 'a', '中')).toArray());

        final List<Character> right = Arrays.asList('a', null, 'Ω');
        final java.util.concurrent.atomic.AtomicBoolean parentClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (CharStream sym = CharStream.of(CharIterator.of('a', '\0', 'x')).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final CharIteratorEx it = sym.iteratorEx();
            assertEquals('\0', it.nextChar());
            assertEquals('x', it.nextChar());
            assertFalse(parentClosed.get());
            assertEquals('\0', it.nextChar());
            assertEquals('Ω', it.nextChar());
            assertFalse(it.hasNext());
        }
        assertTrue(parentClosed.get());

        assertArrayEquals(new char[] { 'z', 'm', 'a' }, CharStream.of(CharIterator.of('m', 'a', 'z')).reverseSorted().toArray());
        try (CharStream rs = CharStream.of(CharIterator.of('m', 'a', 'z')).reverseSorted()) {
            final CharIteratorEx it = rs.iteratorEx();
            assertEquals('z', it.nextChar());
            assertArrayEquals(new char[] { 'm', 'a' }, it.toArray());
        }
    }

    @Test
    public void testEmptyVarargsPrependAppendAndNonAsciiMultisetSetOps() {
        final CharStream sorted = CharStream.of(CharIterator.of('a', 'b', 'c')).sorted();
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.prepend());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.prepend((char[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.append());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.append((char[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.appendIfEmpty());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.appendIfEmpty((char[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.sorted());
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, sorted.toArray());

        try (CharStream par = CharStream.of(CharIterator.of('a', 'b')).parallel(2)) {
            org.junit.jupiter.api.Assertions.assertSame(par, par.prepend());
            org.junit.jupiter.api.Assertions.assertSame(par, par.append());
            org.junit.jupiter.api.Assertions.assertSame(par, par.appendIfEmpty());
            assertTrue(par.isParallel());
        }

        final CharStream closed = CharStream.of(CharIterator.of('a'));
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.prepend());
        assertThrows(IllegalStateException.class, () -> closed.append());
        assertThrows(IllegalStateException.class, () -> closed.appendIfEmpty());

        final List<Object> mixedTarget = Arrays.asList('中', '中', 'a', "notAChar", null);
        assertArrayEquals(new char[] { '中', 'a', '中' }, CharStream.of(CharIterator.of('中', 'x', 'a', '中', '中', 'Ω')).intersection(mixedTarget).toArray());
        assertArrayEquals(new char[] { 'x', '中', 'Ω' }, CharStream.of(CharIterator.of('中', 'x', 'a', '中', '中', 'Ω')).difference(mixedTarget).toArray());

        final com.landawn.abacus.util.Multiset<Character> rightMs = new com.landawn.abacus.util.Multiset<>(LinkedHashMap.class);
        rightMs.add('中', 2);
        rightMs.add('Ω', 2);
        rightMs.add('a', 1);
        assertArrayEquals(new char[] { 'x', '中', 'Ω' }, CharStream.of(CharIterator.of('中', 'x', 'a', '中', '中', 'Ω')).symmetricDifference(rightMs).toArray());
    }
}
