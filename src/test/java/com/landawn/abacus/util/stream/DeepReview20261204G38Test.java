package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.MergeResult;

public class DeepReview20261204G38Test extends TestBase {

    // Javadoc of zip(Collection, zipFunction) and zip(Collection, valuesForNone, zipFunction): a closed input fails the
    // call, the streams that precede it in the collection are closed as well, the ones after it are left untouched.
    @Test
    public void testNaryZipWithClosedInputClosesOnlyThePrecedingStreams() {
        for (final boolean padded : new boolean[] { false, true }) {
            final List<String> closed = new ArrayList<>();
            final ShortStream a = ShortStream.of((short) 1).onClose(() -> closed.add("a"));
            final ShortStream b = ShortStream.of((short) 2).onClose(() -> closed.add("b"));
            final ShortStream c = ShortStream.of((short) 3).onClose(() -> closed.add("c"));
            b.close();
            closed.clear();

            if (padded) {
                assertThrows(IllegalStateException.class, () -> ShortStream.zip(Arrays.asList(a, b, c), new short[] { 0, 0, 0 }, x -> x[0]));
            } else {
                assertThrows(IllegalStateException.class, () -> ShortStream.zip(Arrays.asList(a, b, c), x -> x[0]));
            }

            assertEquals(Arrays.asList("a"), closed);
            assertEquals(3, c.sum()); // c is still open
        }
    }

    // Javadoc of merge(Collection, nextSelector): the pairwise-merge tree opens every stream at the call; a closed input
    // fails it, the streams that precede it are closed, the ones after it are left untouched.
    @Test
    public void testMergeCollectionWithClosedInputClosesOnlyThePrecedingStreams() {
        for (int closedIndex = 0; closedIndex < 5; closedIndex++) {
            final List<String> closed = new ArrayList<>();
            final List<ShortStream> streams = new ArrayList<>();

            for (int i = 0; i < 5; i++) {
                final String name = "s" + i;
                streams.add(ShortStream.of((short) i).onClose(() -> closed.add(name)));
            }

            streams.get(closedIndex).close();
            closed.clear();

            assertThrows(IllegalStateException.class, () -> ShortStream.merge(streams, (x, y) -> MergeResult.TAKE_FIRST));

            final List<String> expected = new ArrayList<>();

            for (int i = 0; i < closedIndex; i++) {
                expected.add("s" + i);
            }

            closed.sort(null);
            assertEquals(expected, closed, "closed index " + closedIndex);

            for (int i = closedIndex + 1; i < 5; i++) {
                assertArrayEquals(new short[] { (short) i }, streams.get(i).toArray()); // still open
            }
        }
    }
}
