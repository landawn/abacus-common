package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StreamOuterJoinTest {
    private enum Kind {
        CROSS, INNER, LEFT, GROUP, MERGE, COLLECT, RIGHT, FULL
    }

    private static Stream<Integer> join(final Kind kind, final Stream<Integer> left, final Stream<Integer> right) {
        final Function<Integer, Integer> key = Function.identity();
        return switch (kind) {
            case CROSS -> left.crossJoin(right, (l, r) -> l);
            case INNER -> left.innerJoin(right, key, key, (l, r) -> l);
            case LEFT -> left.leftJoin(right, key, key, (l, r) -> l);
            case GROUP -> left.groupJoin(right, key, key, (l, r) -> l);
            case MERGE -> left.groupJoin(right, key, key, Integer::sum, (l, r) -> l);
            case COLLECT -> left.groupJoin(right, key, key, Collectors.counting(), (l, r) -> l);
            case RIGHT -> left.rightJoin(right, key, key, (l, r) -> l);
            case FULL -> left.fullJoin(right, key, key, (l, r) -> l);
        };
    }

    @Test
    void rightStreamIndexesAreLazyAndCloseExactlyOnce() {
        for (final Kind kind : Kind.values()) {
            for (final boolean partial : List.of(false, true)) {
                final AtomicInteger reads = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Stream<Integer> right = Stream.of(1, 2, 3).peek(v -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
                final Stream<Integer> result = join(kind, Stream.of(1, 2), right);
                assertEquals(0, reads.get(), kind.name());
                if (partial) {
                    assertEquals(1, result.first().get(), kind.name());
                } else {
                    assertEquals(0, result.limit(0).count(), kind.name());
                }
                result.close();
                assertEquals(partial ? 3 : 0, reads.get(), kind.name());
                assertEquals(1, closes.get(), kind.name());
            }
        }
    }

    @Test
    void parallelReadersShareOneCompleteRightIndex() {
        final Integer[] data = new Integer[256];
        Arrays.setAll(data, i -> i % 2 == 0 ? 2 : 4);
        for (final Kind kind : Kind.values()) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> right = Stream.of(2, 2, 3).peek(v -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
            final List<Integer> result = join(kind, Stream.of(data).parallel(3), right).toList();
            final int expected = switch (kind) {
                case CROSS -> 768;
                case INNER, GROUP, MERGE, COLLECT -> 256;
                case LEFT -> 384;
                case RIGHT -> 257;
                case FULL -> 385;
            };
            assertEquals(expected, result.size(), kind.name());
            assertEquals(3, reads.get(), kind.name());
            assertEquals(1, closes.get(), kind.name());
        }
    }

    @Test
    void closedIteratorsReleaseTheCachedRightSide() throws Exception {
        for (final Kind kind : Kind.values()) {
            final Stream<Integer> result = join(kind, Stream.of(1, 2), Stream.range(1, 4097));
            final Iterator<Integer> iterator = result.iteratorEx();
            assertEquals(1, iterator.next(), kind.name());
            result.close();
            checkForRetainedIndex(iterator, Collections.newSetFromMap(new IdentityHashMap<>()));
        }
    }

    // Walk only project-owned iterator and stage fields. Identity avoids calling equals
    // on streams and makes this independent of GC scheduling.
    private static void checkForRetainedIndex(final Object current, final Set<Object> seen) throws Exception {
        if (current == null || !seen.add(current)) {
            return;
        }
        if (current instanceof final Map<?, ?> map) {
            assertTrue(map.size() < 4096);
        } else if (current instanceof final Collection<?> rows) {
            assertTrue(rows.size() < 4096);
        } else if (current instanceof final com.landawn.abacus.util.Multimap<?, ?, ?> groups) {
            assertTrue(groups.size() < 4096);
        }
        for (Class<?> c = current.getClass(); c != null && c.getPackageName().equals(Stream.class.getPackageName()); c = c.getSuperclass()) {
            for (final Field field : c.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    checkForRetainedIndex(field.get(current), seen);
                }
            }
        }
    }

    @Test
    void closingDuringAnInputReadStopsTheRightSideWithoutPublishingAPartialIndex() {
        for (final Kind kind : Kind.values()) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final AtomicReference<Stream<Integer>> result = new AtomicReference<>();
            final Stream<Integer> right = boundedInput(reads, () -> result.get().close()).onClose(closes::incrementAndGet);
            result.set(join(kind, Stream.of(1, 2), right));

            assertNoResult(result.get().iteratorEx());
            result.get().close();
            assertTrue(reads.get() <= 1024, kind.name());
            assertEquals(1, closes.get(), kind.name());
        }
    }

    @Test
    void closingFromAnotherThreadDoesNotWaitForTheRightInputToReturn() throws Exception {
        for (final Kind kind : Kind.values()) {
            final AtomicInteger reads = new AtomicInteger();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch resume = new CountDownLatch(1);
            final Stream<Integer> right = boundedInput(reads, () -> {
                entered.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            });
            final Stream<Integer> result = join(kind, Stream.of(List.of(1, 2).iterator()), right);
            final Iterator<Integer> iterator = result.iteratorEx();
            final CompletableFuture<Void> reader = CompletableFuture.runAsync(() -> assertNoResult(iterator));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                result.close();
            } finally {
                resume.countDown();
            }
            reader.get(10, TimeUnit.SECONDS);
            assertTrue(reads.get() <= 1024, kind.name());
        }
    }

    private static Stream<Integer> boundedInput(final AtomicInteger reads, final Runnable firstRead) {
        return Stream.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return reads.get() < 8000;
            }

            @Override
            public Integer next() {
                final int read = reads.incrementAndGet();
                if (read == 1) {
                    firstRead.run();
                }
                return read;
            }
        });
    }

    private static void assertNoResult(final Iterator<Integer> iterator) {
        if (iterator.hasNext()) {
            // groupJoin's mapping step starts only when next() is called.
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void aFailedOneShotIndexIsNeverReadAgain() {
        for (final Kind kind : Kind.values()) {
            final IllegalStateException primary = new IllegalStateException(kind.name());
            final IllegalArgumentException cleanup = new IllegalArgumentException("right close");
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> right = boundedInput(reads, () -> {
                throw primary;
            }).onClose(() -> {
                throw cleanup;
            });

            try (Stream<Integer> result = join(kind, Stream.of(1, 2, 3), right)) {
                final Iterator<Integer> iterator = result.iteratorEx();
                assertSame(primary, assertThrows(IllegalStateException.class, iterator::next));
                assertSame(primary, assertThrows(IllegalStateException.class, iterator::next));
                assertEquals(List.of(cleanup), List.of(primary.getSuppressed()));
                assertEquals(1, reads.get(), kind.name());
            }
        }
    }

    @Test
    void theOuterTailCannotReopenARejectedRightInput() {
        for (final Kind kind : List.of(Kind.RIGHT, Kind.FULL)) {
            final IllegalStateException failure = new IllegalStateException("snapshot");
            final Stream<Integer> right = boundedInput(new AtomicInteger(), () -> {
                throw failure;
            });
            try (Stream<Integer> result = join(kind, Stream.of(1), right)) {
                final Iterator<Integer> iterator = result.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
                assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            }
        }
    }

    @Test
    void partiallyReadCollectionSnapshotsAreDiscardedOnClose() {
        for (final boolean keyed : List.of(false, true)) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<Stream<Integer>> result = new AtomicReference<>();
            final List<Integer> right = new AbstractList<>() {
                @Override
                public Integer get(final int index) {
                    if (reads.incrementAndGet() == 1) {
                        result.get().close();
                    }
                    return index;
                }

                @Override
                public int size() {
                    return 8000;
                }
            };

            final Stream<Integer> left = Stream.of(1, 2);
            result.set(keyed ? left.fullJoin(right, x -> x, y -> y, (l, r) -> l) : left.rightJoin(right, (l, r) -> l.equals(r), (l, r) -> l));
            assertNoResult(result.get().iteratorEx());
            assertEquals(1, reads.get());
        }
    }

    @Test
    void aKeyExtractorCannotBuildTheSameIndexRecursively() {
        final AtomicReference<Iterator<Integer>> nested = new AtomicReference<>();
        final Function<Integer, Integer> rightKey = v -> {
            assertThrows(IllegalStateException.class, () -> nested.get().next());
            return v;
        };

        try (Stream<Integer> joined = Stream.of(1, 2).innerJoin(List.of(1), x -> x, rightKey, (l, r) -> l)) {
            nested.set(joined.iteratorEx());
            assertEquals(1, nested.get().next());
            assertFalse(nested.get().hasNext());
        }
    }

    @Test
    void collectionsCanRebuildAnIndexAfterTheRightKeyExtractorFailed() {
        for (final Kind kind : Kind.values()) {
            if (kind == Kind.CROSS) {
                continue;
            }
            final AtomicInteger calls = new AtomicInteger();
            final Function<Integer, Integer> key = value -> {
                if (calls.incrementAndGet() == 1) {
                    throw new IllegalArgumentException("right key");
                }
                return value;
            };
            final Stream<Integer> left = Stream.of(1, 2, 3);
            final List<Integer> right = List.of(2, 3);
            final Stream<Integer> joined = switch (kind) {
                case INNER -> left.innerJoin(right, v -> v, key, (l, r) -> l);
                case LEFT -> left.leftJoin(right, v -> v, key, (l, r) -> l);
                case GROUP -> left.groupJoin(right, v -> v, key, (Integer l, List<Integer> r) -> l);
                case MERGE -> left.groupJoin(right, v -> v, key, Integer::sum, (l, r) -> l);
                case COLLECT -> left.groupJoin(right, v -> v, key, Collectors.counting(), (l, r) -> l);
                case RIGHT -> left.rightJoin(right, v -> v, key, (l, r) -> l);
                case FULL -> left.fullJoin(right, v -> v, key, (l, r) -> l);
                default -> throw new AssertionError(kind);
            };

            try (joined) {
                final Iterator<Integer> iterator = joined.iteratorEx();
                assertThrows(IllegalArgumentException.class, iterator::next);
                assertEquals(2, iterator.next(), kind.name());
                assertEquals(3, calls.get(), kind.name());
            }
        }
    }

    @Test
    void closingWhileSizingTheRightSideDoesNotOpenItsIterator() {
        for (final boolean keyed : List.of(false, true)) {
            final AtomicReference<Stream<Integer>> result = new AtomicReference<>();
            final Collection<Integer> right = new AbstractCollection<>() {
                @Override
                public int size() {
                    result.get().close();
                    return 1_048_577;
                }

                @Override
                public Iterator<Integer> iterator() {
                    throw new AssertionError("The join closed while reading the size");
                }
            };

            final Stream<Integer> left = Stream.of(1, 2);
            result.set(keyed ? left.rightJoin(right, x -> x, y -> y, (l, r) -> l) : left.fullJoin(right, (l, r) -> l.equals(r), (l, r) -> l));
            assertNoResult(result.get().iteratorEx());
        }
    }

    @Test
    void aFailedFirstReadCanRetryAgainstAShorterRightCollection() {
        for (final boolean keyed : List.of(false, true)) {
            final IllegalArgumentException failure = new IllegalArgumentException("first row");
            final AtomicInteger opened = new AtomicInteger();
            final Collection<Integer> right = new AbstractCollection<>() {
                @Override
                public int size() {
                    return 1_048_577;
                }

                @Override
                public Iterator<Integer> iterator() {
                    if (opened.incrementAndGet() == 1) {
                        return new Iterator<>() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public Integer next() {
                                throw failure;
                            }
                        };
                    }

                    // A changing collection can yield fewer rows than its original estimate.
                    return Collections.nCopies(8_195, 2).iterator();
                }
            };

            final Stream<Integer> left = Stream.of(1, 2);
            try (Stream<Integer> result = keyed ? left.fullJoin(right, x -> x, y -> y, (l, r) -> l)
                    : left.rightJoin(right, (l, r) -> l.equals(r), (l, r) -> l)) {
                final ObjIteratorEx<Integer> cursor = result.iteratorEx();
                assertEquals(0, opened.get());
                assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
                assertEquals(2, cursor.next());
                assertEquals(8_194, cursor.count());
                assertEquals(2, opened.get());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void aHugeRightCollectionOnlyNeedsAListWhenThereIsALeftRow() {
        final List<Integer> right = Collections.nCopies(Integer.MAX_VALUE, 7);
        final AtomicInteger closes = new AtomicInteger();

        for (final boolean full : List.of(false, true)) {
            for (final boolean empty : List.of(false, true)) {
                final Stream<Integer> left = (empty ? Stream.<Integer> empty() : Stream.of(1)).onClose(closes::incrementAndGet);
                final Stream<Integer> joined = full ? left.fullJoin(right, l -> l, r -> r, (l, r) -> r) : left.rightJoin(right, l -> l, r -> r, (l, r) -> r);

                if (empty) {
                    assertEquals(7, joined.first().get());
                } else {
                    assertThrows(IllegalStateException.class, joined::first);
                }
            }
        }

        assertEquals(4, closes.get());
    }

    @Test
    void anEmptyLeftInputOnlyReadsTheRequestedPrefixOfTheRightStream() {
        for (final boolean full : List.of(false, true)) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger keys = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> right = Stream.of(1, 2).onEach(value -> {
                if (reads.incrementAndGet() > 1) {
                    throw new AssertionError("read past the requested prefix");
                }
            }).onClose(closes::incrementAndGet);
            final Stream<Integer> left = Stream.of(List.<Integer> of().iterator());
            final Stream<String> result = full ? left.fullJoin(right, value -> value, keys::addAndGet, (l, r) -> l + ":" + r)
                    : left.rightJoin(right, value -> value, keys::addAndGet, (l, r) -> l + ":" + r);

            assertEquals(0, reads.get());
            assertEquals("null:1", result.first().get());
            assertEquals(1, reads.get());
            assertEquals(0, keys.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void aFailedUnmatchedMappingClosesTheRightSideAfterTheFailure() {
        for (final boolean full : List.of(false, true)) {
            final RuntimeException failure = new IllegalStateException("mapping");
            final RuntimeException close = new IllegalStateException("close");
            final Stream<Integer> right = Stream.of(1, 2).onClose(() -> {
                throw close;
            });
            final Stream<Integer> left = Stream.empty();
            final Stream<Integer> result = full ? left.fullJoin(right, x -> x, x -> x, (l, r) -> {
                throw failure;
            }) : left.rightJoin(right, x -> x, x -> x, (l, r) -> {
                throw failure;
            });

            assertSame(failure, assertThrows(RuntimeException.class, result::first));
            assertEquals(List.of(close), List.of(failure.getSuppressed()));
        }
    }

    @Test
    void aRepeatedReferenceCanHaveDifferentKeysForDifferentRows() {
        final List<Integer> right = List.of(7, 7);
        for (final boolean full : List.of(false, true)) {
            for (final boolean collection : List.of(false, true)) {
                final AtomicInteger index = new AtomicInteger();
                final Stream<Integer> left = Stream.of(1);
                final Stream<String> joined;
                if (collection) {
                    joined = full ? left.fullJoin(right, x -> x, x -> index.incrementAndGet(), (l, r) -> l + ":" + r)
                            : left.rightJoin(right, x -> x, x -> index.incrementAndGet(), (l, r) -> l + ":" + r);
                } else {
                    joined = full ? left.fullJoin(Stream.of(right), x -> x, x -> index.incrementAndGet(), (l, r) -> l + ":" + r)
                            : left.rightJoin(Stream.of(right), x -> x, x -> index.incrementAndGet(), (l, r) -> l + ":" + r);
                }

                assertEquals(List.of("1:7", "null:7"), joined.toList());
                assertEquals(2, index.get());
            }
        }
    }

    @Test
    void parallelOuterJoinsKeepIndependentMatchesAcrossWordBoundaries() {
        final List<Integer> right = Stream.range(0, 257).toList();
        final Integer[] input = new Integer[right.size()];
        // Interleave each worker's positions, including both sides of each 64-row boundary.
        Arrays.setAll(input, i -> i * 73 % input.length);

        final List<Integer> unmatched = right.stream().filter(i -> i % 7 == 4).map(i -> -i - 1).toList();
        for (final boolean full : List.of(false, true)) {
            final Stream<Integer> left = Stream.of(input).parallel(4).filter(i -> i % 7 != 4);
            final Stream<Integer> joined = full ? left.fullJoin(Stream.of(right), x -> x, x -> x, (l, r) -> l == null ? -r - 1 : r)
                    : left.rightJoin(right, Integer::equals, (l, r) -> l == null ? -r - 1 : r);
            final List<Integer> result = joined.toList();

            assertEquals(right.size(), result.size());
            assertEquals(unmatched, result.subList(result.size() - unmatched.size(), result.size()));
            assertEquals(right, result.stream().map(i -> i < 0 ? -i - 1 : i).sorted().toList());
        }
    }

    @Test
    void parallelOuterJoinsKeepEveryPairAndOnlyTheUnmatchedRightRows() {
        final List<Integer> right = Arrays.asList(2, null, 1, 2, null, 3, 3);
        final Integer[] left = new Integer[256];
        Arrays.fill(left, 2);

        for (final boolean full : List.of(false, true)) {
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> inputs = Stream.of(left).parallel(4);
            final Stream<String> joined = full ? inputs.fullJoin(right, x -> x, x -> {
                calls.incrementAndGet();
                return x;
            }, (l, r) -> l + ":" + r) : inputs.rightJoin(right, x -> x, x -> {
                calls.incrementAndGet();
                return x;
            }, (l, r) -> l + ":" + r);
            final List<String> values = joined.toList();
            assertEquals(right.size(), calls.get());
            assertEquals(512, values.stream().filter("2:2"::equals).count());
            assertEquals(List.of("null:null", "null:1", "null:null", "null:3", "null:3"), values.subList(512, values.size()));
        }
    }

    @Test
    void aPredicateMatchesAnOccurrenceIndependentlyOfOtherOccurrences() {
        final List<Integer> right = List.of(7, 7);
        for (final boolean full : List.of(false, true)) {
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> left = Stream.of(1);
            final Stream<String> joined = full ? left.fullJoin(right, (l, r) -> calls.incrementAndGet() == 1, (l, r) -> l + ":" + r)
                    : left.rightJoin(right, (l, r) -> calls.incrementAndGet() == 1, (l, r) -> l + ":" + r);

            assertEquals(List.of("1:7", "null:7"), joined.toList());
            assertEquals(2, calls.get());
        }
    }
}
