package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

@Tag("unit")
class ParallelIteratorFlatMapFailureTest extends TestBase {

    @Test
    void flatMapClosesMappedIntStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMap, ParallelIteratorFlatMapFailureTest::intChild);
    }

    @Test
    void flatMapToCharClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToChar, (read, close) -> CharStream.defer(() -> {
            read.run();
            return CharStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToByteClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToByte, (read, close) -> ByteStream.defer(() -> {
            read.run();
            return ByteStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToShortClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToShort, (read, close) -> ShortStream.defer(() -> {
            read.run();
            return ShortStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToLongClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToLong, (read, close) -> LongStream.defer(() -> {
            read.run();
            return LongStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToFloatClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToFloat, (read, close) -> FloatStream.defer(() -> {
            read.run();
            return FloatStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToDoubleClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToDouble, (read, close) -> DoubleStream.defer(() -> {
            read.run();
            return DoubleStream.empty();
        }).onClose(close));
    }

    @Test
    void flatMapToObjClosesMappedStreamAndSourceWhenChildFails() {
        assertIntSourceFailures(IntStream::flatMapToObj, (read, close) -> Stream.defer(() -> {
            read.run();
            return Stream.<Integer> empty();
        }).onClose(close));
    }

    @Test
    void flatMapToIntClosesChildAndSourceForByteCharAndShortIterators() {
        assertChildFailures((close, child) -> ByteStream.of(ByteIterator.of((byte) 1)).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
        assertChildFailures((close, child) -> CharStream.of(CharIterator.of('a')).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
        assertChildFailures((close, child) -> ShortStream.of(ShortIterator.of((short) 1)).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
    }

    @Test
    void flatMapToIntClosesChildAndSourceForLongFloatDoubleAndObjectIterators() {
        assertChildFailures((close, child) -> LongStream.of(LongIterator.of(1L)).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
        assertChildFailures((close, child) -> FloatStream.of(FloatIterator.of(1f)).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
        assertChildFailures((close, child) -> DoubleStream.of(DoubleIterator.of(1d)).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
        assertChildFailures((close, child) -> Stream.of(List.of("value").iterator()).parallel(2).onClose(close).flatMapToInt(value -> child.get()),
                ParallelIteratorFlatMapFailureTest::intChild);
    }

    private static IntStream intChild(final Runnable read, final Runnable close) {
        return IntStream.defer(() -> {
            read.run();
            return IntStream.empty();
        }).onClose(close);
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertIntSourceFailures(final BiFunction<IntStream, IntFunction<S>, S> flatMap,
            final BiFunction<Runnable, Runnable, S> childFactory) {
        assertChildFailures((close, child) -> flatMap.apply(IntStream.of(IntIterator.of(1)).parallel(2).onClose(close), value -> child.get()), childFactory);
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertChildFailures(final BiFunction<Runnable, Supplier<S>, S> flatten,
            final BiFunction<Runnable, Runnable, S> childFactory) {
        for (final boolean failOnRead : new boolean[] { true, false }) {
            final IllegalStateException primary = new IllegalStateException(failOnRead ? "child read" : "child close");
            final IllegalStateException closeFailure = failOnRead ? new IllegalStateException("child close") : primary;
            final AtomicInteger childCloses = new AtomicInteger();
            final AtomicInteger sourceCloses = new AtomicInteger();

            try (S flattened = flatten.apply(sourceCloses::incrementAndGet, () -> childFactory.apply(() -> {
                if (failOnRead) {
                    throw primary;
                }
            }, () -> {
                childCloses.incrementAndGet();
                throw closeFailure;
            }))) {
                assertSame(primary, assertThrows(IllegalStateException.class, flattened::count));
                assertArrayEquals(failOnRead ? new Throwable[] { closeFailure } : new Throwable[0], primary.getSuppressed());
                assertEquals(1, childCloses.get());
                assertEquals(1, sourceCloses.get());
            }
        }
    }
}
