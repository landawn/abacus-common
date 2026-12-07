package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringWriter;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Pair;

/**
 * Deep review 2026-12-04, group G13: {@code AbstractStream} from {@code top(int)} to the end of the file.
 */
public class DeepReview20261204G13Test extends TestBase {

    private static Stream<Integer> iteratorStream(final Integer... a) {
        return Stream.of(Arrays.asList(a).iterator());
    }

    // deferTail (the tails of fullJoin/rightJoin and joinByRange(.., mapperForUnJoinedElements)): closing the join result
    // before traversal reaches the tail never builds it, as Stream.defer never calls its supplier at close.
    @Test
    public void testJoinTailsAreNotBuiltWhenTheResultIsClosedEarly() {
        final AtomicInteger pulled = new AtomicInteger();
        final AtomicBoolean bClosed = new AtomicBoolean();
        final Stream<Integer> b = Stream.of(1, 2, 3).peek(x -> pulled.incrementAndGet()).onClose(() -> bClosed.set(true));

        Stream.<Integer> empty().fullJoin(b, Fn.<Integer> identity(), Fn.<Integer> identity(), Pair::of).close();

        assertEquals(0, pulled.get());
        assertTrue(bClosed.get());

        final AtomicInteger pulledByRightJoin = new AtomicInteger();
        final Stream<Integer> b2 = Stream.of(1, 2, 3).peek(x -> pulledByRightJoin.incrementAndGet());

        assertEquals(0, Stream.<Integer> empty().rightJoin(b2, Fn.<Integer> identity(), Fn.<Integer> identity(), Pair::of).limit(0).toList().size());
        assertEquals(0, pulledByRightJoin.get());

        final AtomicInteger mapperCalls = new AtomicInteger();
        final List<Pair<Integer, List<Integer>>> joined = Stream.<Integer> empty()
                .joinByRange(Arrays.asList(1, 2).iterator(), (l, r) -> true, Collectors.<Integer> toList(), Pair::of, it -> {
                    mapperCalls.incrementAndGet();
                    return Stream.empty();
                })
                .limit(0)
                .toList();

        assertTrue(joined.isEmpty());
        assertEquals(0, mapperCalls.get());
    }

    // The traversed tail still delivers the unjoined right elements (the counterpart of the test above).
    @Test
    public void testJoinTailsAreBuiltOnTraversal() {
        assertEquals(Arrays.asList(Pair.of(null, 2), Pair.of(null, 3)),
                Stream.<Integer> empty().fullJoin(Stream.of(2, 3), Fn.<Integer> identity(), Fn.<Integer> identity(), Pair::of).toList());

        assertEquals(Arrays.asList(Pair.of(1, 1), Pair.of(null, 2)),
                Stream.of(1).rightJoin(Arrays.asList(1, 2), Fn.<Integer> identity(), Fn.<Integer> identity(), Pair::of).toList());
    }

    // The stages with buffered state of this slice stop after close(): an iterator obtained before reports no further
    // element.
    @SuppressWarnings("deprecation")
    @Test
    public void testMaterializingStagesStopAfterClose() {
        final List<Function<Stream<Integer>, Stream<?>>> ops = Arrays.asList(s -> s.rollup(), s -> s.combinations(2, true),
                s -> s.cartesianProduct(Arrays.asList(Arrays.asList(7, 8))), s -> s.onEachSave(x -> "v" + x, new StringWriter()),
                s -> s.onEachSave((x, w) -> w.write("v" + x), new StringWriter()));

        for (final Function<Stream<Integer>, Stream<?>> op : ops) {
            final Stream<?> s = op.apply(iteratorStream(1, 2, 3, 4));
            final ObjIterator<?> iter = s.iterator();

            iter.next();
            assertTrue(iter.hasNext());

            s.close();

            assertFalse(iter.hasNext());
        }
    }
}
