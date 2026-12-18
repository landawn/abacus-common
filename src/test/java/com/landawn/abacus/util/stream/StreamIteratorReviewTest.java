package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.PrimitiveIterator;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ImmutableCollection;

class StreamIteratorReviewTest extends TestBase {

    private static <T> void checkGap(final T first, final T last, final Function<Iterator<T>, BaseStream<T, ?, ?, ?, ?, ?, ?, ?>> step) {
        for (boolean extended : new boolean[] { false, true }) {
            final Iterator<T> source = new Iterator<>() {
                private final Iterator<T> values = Arrays.asList(first, null, first, null, last).iterator();
                private int calls;

                @Override
                public boolean hasNext() {
                    return values.hasNext();
                }

                @Override
                public T next() {
                    if (++calls == 3) {
                        throw new IllegalStateException("transient read failure");
                    }

                    return values.next();
                }
            };

            try (var stream = step.apply(extended ? ObjIteratorEx.of(source) : source)) {
                final Iterator<T> result = stream.iterator();
                assertEquals(first, result.next());
                assertThrows(IllegalStateException.class, result::hasNext);
                assertTrue(result.hasNext());
                assertEquals(last, result.next());
                assertFalse(result.hasNext());
            }
        }
    }

    @Test
    void retryResumesTheUnfinishedGapWithoutUnboxingSkippedNulls() {
        checkGap((byte) 0, (byte) 4, it -> ByteStream.of(ByteIteratorEx.from(it)).step(4));
        checkGap('a', 'e', it -> CharStream.of(CharIteratorEx.from(it)).step(4));
        checkGap((short) 0, (short) 4, it -> ShortStream.of(ShortIteratorEx.from(it)).step(4));
        checkGap(0, 4, it -> IntStream.of(IntIteratorEx.from(it)).step(4));
        checkGap(0L, 4L, it -> LongStream.of(LongIteratorEx.from(it)).step(4));
        checkGap(0f, 4f, it -> FloatStream.of(FloatIteratorEx.from(it)).step(4));
        checkGap(0d, 4d, it -> DoubleStream.of(DoubleIteratorEx.from(it)).step(4));
    }

    @Test
    void primitiveIteratorRetryAfterHasNextFailure() {
        final PrimitiveIterator.OfInt source = new PrimitiveIterator.OfInt() {
            private int value;
            private boolean failed;

            @Override
            public boolean hasNext() {
                if (value == 2 && !failed) {
                    failed = true;
                    throw new IllegalStateException("transient probe failure");
                }

                return value < 5;
            }

            @Override
            public int nextInt() {
                return value++;
            }
        };

        try (IntStream stream = IntStream.of(IntIteratorEx.from(source)).step(4)) {
            final Iterator<Integer> it = stream.iterator();
            assertEquals(0, it.next());
            assertThrows(IllegalStateException.class, it::next);
            assertEquals(4, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void collectionDrainBoundsUntrustedSizeHints() {
        final List<Integer> values = new ArrayList<>(List.of(1, 2, 3)) {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertEquals(List.of(1, 2, 3), ObjIteratorEx.of(values).toList());
        assertEquals(List.of(1, 2, 3), ObjIteratorEx.of(ImmutableCollection.wrap(values)).toList());
    }
}
