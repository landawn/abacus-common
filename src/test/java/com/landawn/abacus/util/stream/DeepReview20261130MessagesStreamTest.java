package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.Seq;

/**
 * Deep review 2026-11-30, round 11, group m1 (audit group 5): the messages and parameter names of Stream aligned with Seq.
 * <ul>
 * <li>E1: {@code skip(n, null)} names the parameter {@code onSkip} (as BaseStream declares it and Seq says) instead of
 * {@code action}, in Stream and all seven primitive streams.</li>
 * <li>E2s: {@code collectThenApply / collectThenAccept(null, ..)} name the collector {@code collector} (as Seq) instead of
 * {@code downstream}, in Stream and EntryStream.</li>
 * <li>E3: the TooManyElementsException message of the object streams' {@code onlyOne()} abbreviates each element's
 * {@code toString()} to 128 characters, exactly as Seq.onlyOne; a short element gives the same message as before.</li>
 * <li>E4: use after close throws IllegalStateException("This stream is already closed.") (was "This stream is already
 * terminated."), the wording of the @throws lines; Seq says "This sequence is already closed.".</li>
 * </ul>
 */
public class DeepReview20261130MessagesStreamTest extends TestBase {

    private static final String CLOSED = "This stream is already closed.";

    private static List<Supplier<Stream<Integer>>> objectStreams() {
        return Arrays.asList(() -> Stream.of(1, 2, 3), // array-backed
                () -> Stream.of(Arrays.asList(1, 2, 3).iterator()), // iterator-backed
                () -> Stream.of(1, 2, 3).parallel(), // parallel, array-backed
                () -> Stream.of(Arrays.asList(1, 2, 3).iterator()).parallel(2)); // parallel, iterator-backed
    }

    private static void assertIae(final String expectedMessage, final MutableBoolean closed, final Executable call) {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, call);
        assertEquals(expectedMessage, e.getMessage());
        assertTrue(closed.isTrue(), "an argument failure closes the stream, as before");
    }

    private static void assertClosedIse(final Executable call) {
        assertEquals(CLOSED, assertThrows(IllegalStateException.class, call).getMessage());
    }

    // ---------------------------------------------------------------- E1: skip(n, null) names 'onSkip'

    @Test
    public void testE1_skipWithNullOnSkip_objectStreams() {
        for (final Supplier<Stream<Integer>> s : objectStreams()) {
            final MutableBoolean closed = MutableBoolean.of(false);
            assertIae("'onSkip' cannot be null", closed, () -> s.get().onClose(closed::setTrue).skip(1, null));

            // the null check comes before the n == 0 shortcut, as before
            final MutableBoolean closed0 = MutableBoolean.of(false);
            assertIae("'onSkip' cannot be null", closed0, () -> s.get().onClose(closed0::setTrue).skip(0, null));
        }

        final MutableBoolean closed = MutableBoolean.of(false);
        assertIae("'onSkip' cannot be null", closed, () -> EntryStream.of("a", 1, "b", 2).onClose(closed::setTrue).skip(1, null));

        // Seq says the same
        assertEquals("'onSkip' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, RuntimeException> of(1, 2, 3).skip(1, null)).getMessage());
    }

    @Test
    public void testE1_skipWithNullOnSkip_primitiveStreams() {
        // array-backed, iterator-backed (a filter stage) and parallel, for each of the seven primitive streams
        final List<Supplier<? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> streams = Arrays.asList( //
                () -> ByteStream.of((byte) 1, (byte) 2), () -> ByteStream.of((byte) 1, (byte) 2).filter(x -> true),
                () -> ByteStream.of((byte) 1, (byte) 2).parallel(2), //
                () -> CharStream.of('a', 'b'), () -> CharStream.of('a', 'b').filter(x -> true), () -> CharStream.of('a', 'b').parallel(2), //
                () -> ShortStream.of((short) 1, (short) 2), () -> ShortStream.of((short) 1, (short) 2).filter(x -> true),
                () -> ShortStream.of((short) 1, (short) 2).parallel(2), //
                () -> IntStream.of(1, 2), () -> IntStream.of(1, 2).filter(x -> true), () -> IntStream.of(1, 2).parallel(2), //
                () -> LongStream.of(1L, 2L), () -> LongStream.of(1L, 2L).filter(x -> true), () -> LongStream.of(1L, 2L).parallel(2), //
                () -> FloatStream.of(1f, 2f), () -> FloatStream.of(1f, 2f).filter(x -> true), () -> FloatStream.of(1f, 2f).parallel(2), //
                () -> DoubleStream.of(1d, 2d), () -> DoubleStream.of(1d, 2d).filter(x -> true), () -> DoubleStream.of(1d, 2d).parallel(2));

        for (final Supplier<? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> s : streams) {
            final MutableBoolean closed = MutableBoolean.of(false);
            assertIae("'onSkip' cannot be null", closed, () -> s.get().onClose(closed::setTrue).skip(1, null));
        }
    }

    @Test
    public void testE1_skipWithOnSkipStillWorks() {
        final List<Integer> skipped = new ArrayList<>();
        assertEquals(Arrays.asList(3), Stream.of(1, 2, 3).skip(2, skipped::add).toList());
        assertEquals(Arrays.asList(1, 2), skipped);

        final List<Integer> skippedInts = new ArrayList<>();
        assertEquals(Arrays.asList(3), IntStream.of(1, 2, 3).skip(2, skippedInts::add).boxed().toList());
        assertEquals(Arrays.asList(1, 2), skippedInts);
    }

    // ---------------------------------------------------------------- E2s: collectThenApply / collectThenAccept name 'collector'

    @Test
    public void testE2s_collectThenApplyAndAcceptWithNullCollector() {
        for (final Supplier<Stream<Integer>> s : objectStreams()) {
            final MutableBoolean closed = MutableBoolean.of(false);
            assertIae("'collector' cannot be null", closed,
                    () -> s.get().onClose(closed::setTrue).collectThenApply((Collector<Integer, ?, List<Integer>>) null, List::size));

            final MutableBoolean closed2 = MutableBoolean.of(false);
            assertIae("'collector' cannot be null", closed2,
                    () -> s.get().onClose(closed2::setTrue).collectThenAccept((Collector<Integer, ?, List<Integer>>) null, list -> fail("not called")));

            // the other argument keeps its name
            final MutableBoolean closed3 = MutableBoolean.of(false);
            assertIae("'function' cannot be null", closed3, () -> s.get().onClose(closed3::setTrue).collectThenApply(Collectors.toList(), null));
        }

        final MutableBoolean closed = MutableBoolean.of(false);
        assertIae("'collector' cannot be null", closed,
                () -> EntryStream.of("a", 1)
                        .onClose(closed::setTrue)
                        .collectThenApply((Collector<Map.Entry<String, Integer>, ?, List<Map.Entry<String, Integer>>>) null, List::size));

        final MutableBoolean closed2 = MutableBoolean.of(false);
        assertIae("'collector' cannot be null", closed2,
                () -> EntryStream.of("a", 1)
                        .onClose(closed2::setTrue)
                        .collectThenAccept((Collector<Map.Entry<String, Integer>, ?, List<Map.Entry<String, Integer>>>) null, list -> fail("not called")));

        // Seq says the same
        assertEquals("'collector' cannot be null", assertThrows(IllegalArgumentException.class,
                () -> Seq.<Integer, RuntimeException> of(1).collectThenApply((Collector<Integer, ?, List<Integer>>) null, List::size)).getMessage());
        assertEquals("'collector' cannot be null",
                assertThrows(IllegalArgumentException.class,
                        () -> Seq.<Integer, RuntimeException> of(1).collectThenAccept((Collector<Integer, ?, List<Integer>>) null, list -> fail("not called")))
                                .getMessage());
    }

    @Test
    public void testE2s_collectThenApplyAndAcceptStillWork() {
        assertEquals(3, Stream.of(1, 2, 3).collectThenApply(Collectors.toList(), List::size).intValue());

        final List<List<Integer>> accepted = new ArrayList<>();
        Stream.of(1, 2, 3).collectThenAccept(Collectors.toList(), accepted::add);
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3)), accepted);

        assertEquals(2, EntryStream.of("a", 1, "b", 2).collectThenApply(Collectors.toList(), List::size).intValue());
    }

    // ---------------------------------------------------------------- E3: onlyOne abbreviates long elements as Seq

    private static final String A300 = "a".repeat(300);
    private static final String B300 = "b".repeat(300);
    // Strings.abbreviate(x, 128): the first 125 characters and "...".
    private static final String TWO_LONG = "There are at least two elements: " + "a".repeat(125) + "..." + ", " + "b".repeat(125) + "...";

    private static List<Supplier<Stream<String>>> stringStreams(final String... a) {
        return Arrays.asList(() -> Stream.of(a), () -> Stream.of(Arrays.asList(a).iterator()), () -> Stream.of(a).parallel(2),
                () -> Stream.of(Arrays.asList(a).iterator()).parallel(2));
    }

    private static String onlyOneMessage(final Stream<?> s) {
        final MutableBoolean closed = MutableBoolean.of(false);
        final String message = assertThrows(TooManyElementsException.class, () -> s.onClose(closed::setTrue).onlyOne()).getMessage();
        assertTrue(closed.isTrue(), "onlyOne closes the stream on failure, as before");
        return message;
    }

    @Test
    public void testE3_onlyOneAbbreviatesLongElementsAsSeq() {
        final String seqMessage = assertThrows(TooManyElementsException.class, () -> Seq.<String, RuntimeException> of(A300, B300, "c").onlyOne()).getMessage();
        assertEquals(TWO_LONG, seqMessage);
        assertEquals(291, seqMessage.length());

        for (final Supplier<Stream<String>> s : stringStreams(A300, B300, "c")) {
            assertEquals(TWO_LONG, onlyOneMessage(s.get())); // base: 635 characters, both elements in full
        }

        // EntryStream goes through Stream.onlyOne: an entry is abbreviated by its toString() ("key=value")
        assertEquals(TWO_LONG, onlyOneMessage(EntryStream.of(A300, 1, B300, 2).entries()));

        final Map<String, Integer> map = new LinkedHashMap<>();
        map.put(A300, 1);
        map.put(B300, 2);
        final MutableBoolean closed = MutableBoolean.of(false);
        assertEquals(TWO_LONG, assertThrows(TooManyElementsException.class, () -> EntryStream.of(map).onClose(closed::setTrue).onlyOne()).getMessage());
        assertTrue(closed.isTrue());
    }

    @Test
    public void testE3_onlyOneShortElementsGiveTheSameMessageAsBefore() {
        for (final Supplier<Stream<String>> s : stringStreams("a", "b", "c")) {
            assertEquals("There are at least two elements: a, b", onlyOneMessage(s.get()));
        }

        for (final Supplier<Stream<String>> s : stringStreams(null, "x")) {
            assertEquals("There are at least two elements: null, x", onlyOneMessage(s.get()));
        }

        assertEquals("There are at least two elements: [1, 2], [3]", onlyOneMessage(Stream.of(new int[] { 1, 2 }, new int[] { 3 })));
        assertEquals("There are at least two elements: a=1, b=2", onlyOneMessage(EntryStream.of("a", 1, "b", 2).entries()));

        // exactly 128 characters stay whole
        final String a128 = "a".repeat(128);

        for (final Supplier<Stream<String>> s : stringStreams(a128, "b")) {
            assertEquals("There are at least two elements: " + a128 + ", b", onlyOneMessage(s.get()));
        }
    }

    @Test
    public void testE3_onlyOneCutsAt129Characters() {
        // exactly 128 characters stay whole; 129 are cut to 125 and "..."
        final String a128 = "a".repeat(128);
        final String b129 = "b".repeat(129);

        for (final Supplier<Stream<String>> s : stringStreams(a128, b129)) {
            assertEquals("There are at least two elements: " + a128 + ", " + "b".repeat(125) + "...", onlyOneMessage(s.get()));
        }

        // a multi-line toString() is cut by length too
        final String lines = "line\n".repeat(60); // 300 characters
        final Object multiLine = new Object() {
            @Override
            public String toString() {
                return lines;
            }
        };

        assertEquals("There are at least two elements: " + lines.substring(0, 125) + "..., x", onlyOneMessage(Stream.<Object> of(multiLine, "x")));
    }

    @Test
    public void testE3_onlyOneSingleAndEmptyUnchanged() {
        for (final Supplier<Stream<String>> s : stringStreams(A300)) {
            assertEquals(A300, s.get().onlyOne().get());
        }

        assertFalse(Stream.<String> empty().onlyOne().isPresent());
        assertThrows(NullPointerException.class, () -> Stream.of((String) null).onlyOne());
    }

    // ---------------------------------------------------------------- E4: "This stream is already closed."

    @Test
    public void testE4_useAfterCloseMessage_objectStreams() {
        for (final Supplier<Stream<Integer>> s : objectStreams()) {
            final Stream<Integer> closed = s.get();
            closed.close();
            assertClosedIse(closed::count);
            assertClosedIse(() -> closed.map(x -> x));
            assertClosedIse(() -> closed.skip(1, x -> {
            }));
            assertClosedIse(() -> closed.onClose(() -> {
            }));

            final Stream<Integer> consumed = s.get();
            assertEquals(3, consumed.count());
            assertClosedIse(consumed::toList);
        }

        final EntryStream<String, Integer> entries = EntryStream.of("a", 1);
        entries.close();
        assertClosedIse(entries::count);
        assertClosedIse(() -> entries.collectThenApply(Collectors.toList(), List::size));

        // Seq's counterpart
        final Seq<Integer, RuntimeException> seq = Seq.of(1, 2);
        seq.close();
        assertEquals("This sequence is already closed.", assertThrows(IllegalStateException.class, seq::count).getMessage());
    }

    @Test
    public void testE4_useAfterCloseMessage_primitiveStreams() {
        final List<Supplier<? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> streams = Arrays.asList(() -> ByteStream.of((byte) 1), () -> CharStream.of('a'),
                () -> ShortStream.of((short) 1), () -> IntStream.of(1), () -> LongStream.of(1L), () -> FloatStream.of(1f), () -> DoubleStream.of(1d),
                () -> IntStream.of(1, 2).parallel(2), () -> IntStream.of(1, 2).filter(x -> true));

        for (final Supplier<? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> s : streams) {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = s.get();
            stream.close();
            assertClosedIse(stream::count);
            assertClosedIse(stream::iterator);
            assertClosedIse(() -> stream.limit(1));
        }
    }

    @Test
    public void testE4_transformReturningItsOwnClosedArgument() {
        // StreamBase.linkCloseToThis: a function that closed and returned its own argument
        final Stream<Integer> s = Stream.of(1, 2);
        assertClosedIse(() -> s.transform(x -> {
            x.close();
            return x;
        }));

        final IntStream is = IntStream.of(1, 2);
        assertClosedIse(() -> is.transform(x -> {
            x.close();
            return x;
        }));
    }

    @Test
    public void testE4_closeRegistrationLockAfterClose() {
        // StreamBase.closeRegistrationLock: reached by a close handler registration that loses the race with close()
        final Stream<Integer> s = Stream.of(1, 2);
        s.close();
        assertClosedIse(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) s)::closeRegistrationLock);

        final IntStream is = IntStream.of(1, 2).parallel(2);
        is.close();
        assertClosedIse(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) is)::closeRegistrationLock);
    }
}
