package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G06: {@code Stream.java} from the long {@code zip} factories for streams to the end of the
 * file (float/double/object zips, parallel zips, merges, parallel merges, {@code StreamEx}, {@code WindowHandler}).
 */
public class DeepReview20261204G06Test extends TestBase {

    /** An iterable over the given elements whose iterator's next() fails once, when it is about to return the element at {@code failAt}. */
    private static final class FailingOnceIterable<T> implements Iterable<T> {
        private final List<T> elements;
        private final int failAt;
        private boolean failed;

        FailingOnceIterable(final int failAt, final List<T> elements) {
            this.elements = elements;
            this.failAt = failAt;
        }

        @Override
        public Iterator<T> iterator() {
            return new Iterator<>() {
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    return cursor < elements.size();
                }

                @Override
                public T next() {
                    if (cursor >= elements.size()) {
                        throw new NoSuchElementException();
                    }

                    if (cursor == failAt && !failed) {
                        failed = true;
                        throw new IllegalStateException("input fails once at " + failAt);
                    }

                    return elements.get(cursor++);
                }
            };
        }
    }

    /** Reads every element, retrying after each failure, and records "ERR" for every failed call. */
    private static <T> List<String> drainRetrying(final Stream<T> stream) {
        final List<String> result = new ArrayList<>();
        final Iterator<T> iter = stream.iteratorEx();

        while (true) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                result.add(String.valueOf(iter.next()));
            } catch (final IllegalStateException e) {
                result.add("ERR");
            }
        }

        return result;
    }

    // The Javadoc of the padded Iterable zips (two and three inputs) and of the padded zipIterables now states the
    // failure rule of the Iterator overloads they delegate to: a failure of a later input keeps the elements already
    // read for the current tuple, so a retry completes that tuple.
    @Test
    public void testPaddedIterableZips_failingInputCompletesTheTupleOnRetry() {
        final List<String> pairs = drainRetrying(
                Stream.zip(Arrays.asList(1, 2, 3), new FailingOnceIterable<>(1, Arrays.asList("a", "b")), 0, "-", (x, y) -> x + y));
        assertEquals(Arrays.asList("1a", "ERR", "2b", "3-"), pairs);

        final List<String> triples = drainRetrying(Stream.zip(Arrays.asList(1, 2), Arrays.asList("a", "b", "c"),
                new FailingOnceIterable<>(1, Arrays.asList(true, false)), 0, "-", null, (x, y, z) -> x + y + z));
        assertEquals(Arrays.asList("1atrue", "ERR", "2bfalse", "0cnull"), triples);

        final List<String> tuples = drainRetrying(
                Stream.zipIterables(Arrays.asList(Arrays.asList(1, 2), new FailingOnceIterable<>(1, Arrays.asList(10, 20, 30)), Arrays.asList(100)),
                        Arrays.asList(0, 0, 0), list -> list.toString()));
        assertEquals(Arrays.asList("[1, 10, 100]", "ERR", "[2, 20, 0]", "[0, 30, 0]"), tuples);
    }

    // The Javadoc of the padded collection zips (sequential and parallel, streams and iterables) now says that the contents
    // of valuesForNone are snapshotted when the method is called.
    @Test
    public void testPaddedCollectionZips_valuesForNoneIsSnapshotted() {
        {
            final List<Integer> defaults = new ArrayList<>(Arrays.asList(0, -1));
            final Stream<String> zipped = Stream.zip(Arrays.asList(Stream.of(1, 2), Stream.of(10)), defaults, List::toString);
            defaults.set(1, 99);
            assertEquals(Arrays.asList("[1, 10]", "[2, -1]"), zipped.toList());
        }

        {
            final List<Integer> defaults = new ArrayList<>(Arrays.asList(0, -1));
            final Stream<String> zipped = Stream.zipIterables(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(10)), defaults, List::toString);
            defaults.set(1, 99);
            assertEquals(Arrays.asList("[1, 10]", "[2, -1]"), zipped.toList());
        }

        {
            final List<Integer> defaults = new ArrayList<>(Arrays.asList(0, -1));
            final Stream<String> zipped = Stream.parallelZip(Arrays.asList(Stream.of(1, 2), Stream.of(10)), defaults, List::toString, 2);
            defaults.set(1, 99);
            final List<String> result = zipped.toList();
            Collections.sort(result);
            assertEquals(Arrays.asList("[1, 10]", "[2, -1]"), result);
        }

        {
            final List<Integer> defaults = new ArrayList<>(Arrays.asList(0, -1));
            final Stream<String> zipped = Stream.parallelZipIterables(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(10)), defaults, List::toString, 2);
            defaults.set(1, 99);
            final List<String> result = zipped.toList();
            Collections.sort(result);
            assertEquals(Arrays.asList("[1, 10]", "[2, -1]"), result);
        }

        {
            // a size mismatch is still reported eagerly, before anything is read
            final Stream<Integer> s = Stream.of(1);
            assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(s), Arrays.asList(0, 0), List::toString));
            assertFalse(s.isClosed());
            assertEquals(Arrays.asList(1), s.toList());
        }
    }
}
