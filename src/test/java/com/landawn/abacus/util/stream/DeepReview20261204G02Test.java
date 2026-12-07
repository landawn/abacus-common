package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G02: Stream.java base lines 6342-12682 (last(int) .. transformViaJdkStream(Function)).
 * The slice holds Javadoc of operations implemented elsewhere plus a few concrete methods; these tests pin the
 * documented behaviour of those concrete methods (minBy/maxBy, peekIf, cartesianProduct(varargs), prepend/append/
 * defaultIfEmpty, findFirst/findAny, reduce(identity, accumulator), toImmutableMap, transformViaJdkStream).
 */
@Tag("unit")
class DeepReview20261204G02Test extends TestBase {

    @Test
    void minByAndMaxByExtractEachKeyOnceOnSequentialStreams() {
        final AtomicInteger calls = new AtomicInteger();
        final Function<String, Integer> length = s -> {
            calls.incrementAndGet();
            return s.length();
        };

        assertEquals("a", Stream.of("ccc", "a", "bb", "b").minBy(length).orElseThrow());
        assertEquals(4, calls.get());

        calls.set(0);
        assertEquals("ccc", Stream.of(Arrays.asList("ccc", "a", "ddd", "bb").iterator()).maxBy(length).orElseThrow());
        assertEquals(4, calls.get());
    }

    @Test
    void minByAndMaxByKeepTheFirstOfEqualKeysAndSkipTheKeyMapperForOneElement() {
        assertEquals("aa", Stream.of("aa", "bb", "c").maxBy(String::length).orElseThrow());
        assertEquals("c", Stream.of("aa", "c", "d").minBy(String::length).orElseThrow());

        final AtomicInteger calls = new AtomicInteger();
        assertEquals("x", Stream.of("x").minBy(s -> {
            calls.incrementAndGet();
            return s.length();
        }).orElseThrow());
        assertEquals(0, calls.get());
        assertFalse(Stream.<String> empty().maxBy(String::length).isPresent());
    }

    @Test
    void minByAndMaxByOrderNullKeysOutOfTheWay() {
        final Function<String, Integer> nullTolerantLength = s -> s == null ? null : s.length();

        // A null key is the largest for minBy and the smallest for maxBy, sequential and parallel alike.
        assertEquals("c", Stream.of(null, "bb", "c").minBy(nullTolerantLength).orElseThrow());
        assertEquals("bb", Stream.of("bb", null, "c").maxBy(nullTolerantLength).orElseThrow());
        assertEquals("c", Stream.of(null, "bb", "c").parallel(2).minBy(nullTolerantLength).orElseThrow());
        assertEquals("bb", Stream.of("bb", null, "c").parallel(2).maxBy(nullTolerantLength).orElseThrow());

        // Only when every key is null is the first element selected; a null element selected that way is an NPE (strict Optional).
        assertEquals("x", Stream.of("x", "y").minBy(s -> null).orElseThrow());
        assertThrows(NullPointerException.class, () -> Stream.of((String) null, null).minBy(nullTolerantLength));
    }

    @Test
    void minByClosesTheStreamWhenTheKeyMapperFails() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<String> s = Stream.of("a", "b", "c").onClose(closed::incrementAndGet);

        assertThrows(IllegalStateException.class, () -> s.minBy(x -> {
            throw new IllegalStateException("boom");
        }));
        assertEquals(1, closed.get());
        assertTrue(s.isClosed());
    }

    @Test
    void peekIfWithCountStartsCountingAtOne() {
        final List<String> seen = new ArrayList<>();

        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), Stream.of("a", "b", "c", "d", "e").peekIf((e, count) -> count % 2 == 0, seen::add).toList());
        assertEquals(Arrays.asList("b", "d"), seen);

        final List<Long> counts = Collections.synchronizedList(new ArrayList<>());
        assertEquals(100, IntStream.range(0, 100).boxed().parallel(4).peekIf((e, count) -> {
            counts.add(count);
            return false;
        }, e -> {
        }).toList().size());
        Collections.sort(counts);
        assertEquals(1L, counts.get(0));
        assertEquals(100L, counts.get(99));
    }

    @Test
    void cartesianProductOfNoCollectionsWrapsEachElement() {
        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2)), Stream.of(1, 2).cartesianProduct((Collection<Integer>[]) null).toList());
        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2)), Stream.of(1, 2).cartesianProduct().toList());
        assertEquals(Collections.emptyList(), Stream.of(1, 2).cartesianProduct(Arrays.asList(3), null).toList());
    }

    @Test
    void prependAndAppendOfNothingReturnThisStream() {
        final Stream<Integer> s = Stream.of(1, 2);
        assertSame(s, s.prepend((Integer[]) null));
        assertSame(s, s.append());

        final Stream<Integer> it = Stream.of(Arrays.asList(1, 2).iterator());
        assertSame(it, it.append(new Integer[0]));
        assertEquals(Arrays.asList(1, 2), it.toList());
    }

    @Test
    void defaultIfEmptyAcceptsANullDefaultValue() {
        assertEquals(Collections.singletonList(null), Stream.of(Collections.<String> emptyIterator()).defaultIfEmpty((String) null).toList());
        assertEquals(Collections.singletonList(null), Stream.<String> empty().defaultIfEmpty((String) null).toList());
        assertEquals(Arrays.asList("v"), Stream.of(Arrays.asList("v").iterator()).defaultIfEmpty("d").toList());
    }

    @Test
    void findFirstAndFindAnyRejectANullFirstElementAndCloseTheStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(NullPointerException.class, () -> Stream.of((String) null, "a").onClose(closed::incrementAndGet).findFirst());
        assertThrows(NullPointerException.class, () -> Stream.of(Arrays.asList((String) null, "a").iterator()).onClose(closed::incrementAndGet).findAny());
        assertEquals(2, closed.get());
        assertFalse(Stream.empty().findAny().isPresent());
    }

    @Test
    void reduceWithIdentityAndToImmutableMap() {
        assertEquals(7, Stream.<Integer> empty().reduce(7, Integer::sum));
        assertEquals(10, Stream.of(1, 2, 3, 4).reduce(0, Integer::sum));

        // As toMap: a null merge result removes the key.
        assertEquals(Collections.singletonMap("b", 1), Stream.of("a", "a", "b").toImmutableMap(x -> x, x -> 1, (v1, v2) -> null));

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> Stream.of("a", "a").onClose(closed::incrementAndGet).toImmutableMap(x -> x, x -> 1));
        assertEquals(1, closed.get());
    }

    @Test
    void transformViaJdkStreamClosesThisStreamOnANullResult() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(1, 2).onClose(closed::incrementAndGet);

        assertThrows(NullPointerException.class, () -> s.transformViaJdkStream(j -> null));
        assertEquals(1, closed.get());

        final AtomicInteger closed2 = new AtomicInteger();
        assertEquals(Arrays.asList(20),
                Stream.of(1, 2).onClose(closed2::incrementAndGet).transformViaJdkStream(j -> j.filter(x -> x % 2 == 0).map(x -> x * 10)).toList());
        assertEquals(1, closed2.get());
    }
}
