package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, round 12, group s12, item D3 (stream side): a function handed this stream by
 * {@code transform} - or by one of its siblings that hand a function's returned stream back - and returning
 * {@code null} fails with {@code NullPointerException("<parameter> returned null")}, and this stream is closed before
 * the exception propagates (as on any failure of that function). As {@code Seq.transform} now does.
 * <ul>
 * <li>{@code transform(transfer)} (every stream type): used to close this stream and return {@code null};</li>
 * <li>{@code Stream / IntStream / LongStream / DoubleStream.transformViaJdkStream(transfer[, deferred])},
 * {@code Stream.sjps(operator)} and {@code EntryStream.transformViaStream(transfer[, deferred])}: used to treat a
 * {@code null} result as an empty stream. With {@code deferred == true} the exception comes from the first
 * traversal;</li>
 * <li>{@code sps}/{@code psp} already threw {@code NullPointerException("ops returned null")}: unchanged (round 13, F8:
 * the message is "operation returned null" now).</li>
 * </ul>
 */
public class DeepReview20261130TransformNullTest extends TestBase {

    private static final String TRANSFER = "transfer returned null";

    /** Applies {@code call}, expects a NullPointerException with {@code message}, and that the source was closed once by then. */
    private static void assertNullResultRejected(final String label, final String message, final AtomicInteger closeCount, final Supplier<?> call) {
        final NullPointerException e = assertThrows(NullPointerException.class, call::get, label);
        assertEquals(message, e.getMessage(), label);
        assertEquals(1, closeCount.get(), label);
    }

    @Test
    public void testTransform_nullResultIsANullPointerExceptionOnEveryStreamType() {
        final AtomicInteger c = new AtomicInteger();

        assertNullResultRejected("Stream", TRANSFER, c, () -> Stream.of(1, 2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("Stream.parallel", TRANSFER, c, () -> Stream.of(1, 2).parallel(2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("Stream.iterator-backed", TRANSFER, c,
                () -> Stream.of(Arrays.asList(1, 2).iterator()).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("EntryStream", TRANSFER, c, () -> EntryStream.of("a", 1).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("IntStream", TRANSFER, c, () -> IntStream.of(1, 2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("LongStream", TRANSFER, c, () -> LongStream.of(1, 2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("DoubleStream", TRANSFER, c, () -> DoubleStream.of(1, 2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("FloatStream", TRANSFER, c, () -> FloatStream.of(1, 2).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("CharStream", TRANSFER, c, () -> CharStream.of('a', 'b').onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("ByteStream", TRANSFER, c, () -> ByteStream.of((byte) 1).onClose(c::incrementAndGet).transform(s -> null));
        c.set(0);
        assertNullResultRejected("ShortStream", TRANSFER, c, () -> ShortStream.of((short) 1).onClose(c::incrementAndGet).transform(s -> null));
    }

    @Test
    public void testTransform_otherResultsAreUnchanged() {
        final AtomicInteger c = new AtomicInteger();

        // the input itself
        final Stream<Integer> in = Stream.of(1, 2).onClose(c::incrementAndGet);
        final Stream<Integer> same = in.transform(s -> s);
        assertSame(in, same);
        assertEquals(Arrays.asList(1, 2), same.toList());
        assertEquals(1, c.get());

        // a derived stream
        c.set(0);
        assertEquals(Arrays.asList(10, 20), Stream.of(1, 2).onClose(c::incrementAndGet).transform(s -> s.map(x -> x * 10)).toList());
        assertEquals(1, c.get());

        // another type
        c.set(0);
        assertEquals(3, Stream.of("a", "bb").onClose(c::incrementAndGet).<IntStream> transform(s -> s.mapToInt(String::length)).sum());
        assertEquals(1, c.get());

        // a stream built from something else still closes this one when it is closed
        c.set(0);
        assertEquals(Arrays.asList(7), Stream.of(1, 2).onClose(c::incrementAndGet).transform(s -> Stream.of(7)).toList());
        assertEquals(1, c.get());

        // a closed result is still an IllegalStateException, this stream closed
        c.set(0);
        final Stream<Integer> closed = Stream.of(5);
        closed.close();
        assertThrows(IllegalStateException.class, () -> Stream.of(1).onClose(c::incrementAndGet).transform(s -> closed));
        assertEquals(1, c.get());

        // a throwing transfer: closed, exception unchanged
        c.set(0);
        final IllegalStateException ise = new IllegalStateException("boom");
        assertSame(ise, assertThrows(IllegalStateException.class, () -> Stream.of(1).onClose(c::incrementAndGet).transform(s -> {
            throw ise;
        })));
        assertEquals(1, c.get());
    }

    @Test
    public void testTransformViaJdkStream_nullResultIsANullPointerException() {
        final AtomicInteger c = new AtomicInteger();

        for (final boolean parallel : new boolean[] { false, true }) {
            final String p = parallel ? " parallel" : "";

            c.set(0);
            assertNullResultRejected("Stream" + p, TRANSFER, c,
                    () -> mode(Stream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null));
            c.set(0);
            assertNullResultRejected("Stream false" + p, TRANSFER, c,
                    () -> mode(Stream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null, false));
            c.set(0);
            assertNullResultRejected("IntStream" + p, TRANSFER, c,
                    () -> mode(IntStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null));
            c.set(0);
            assertNullResultRejected("IntStream false" + p, TRANSFER, c,
                    () -> mode(IntStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null, false));
            c.set(0);
            assertNullResultRejected("LongStream" + p, TRANSFER, c,
                    () -> mode(LongStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null));
            c.set(0);
            assertNullResultRejected("LongStream false" + p, TRANSFER, c,
                    () -> mode(LongStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null, false));
            c.set(0);
            assertNullResultRejected("DoubleStream" + p, TRANSFER, c,
                    () -> mode(DoubleStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null));
            c.set(0);
            assertNullResultRejected("DoubleStream false" + p, TRANSFER, c,
                    () -> mode(DoubleStream.of(1, 2), parallel).onClose(c::incrementAndGet).transformViaJdkStream(s -> null, false));
            c.set(0);
            assertNullResultRejected("sjps" + p, "operator returned null", c,
                    () -> mode(Stream.of(1, 2), parallel).onClose(c::incrementAndGet).<Integer> sjps(s -> null));
        }
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> S mode(final S s, final boolean parallel) {
        return parallel ? s.parallel(2) : s;
    }

    @Test
    public void testDeferredForms_failOnFirstTraversalAndCloseThisStream() {
        final List<Function<AtomicInteger[], Iterator<?>>> deferred = Arrays.asList( //
                a -> Stream.of(1, 2).onClose(a[0]::incrementAndGet).<Integer> transformViaJdkStream(s -> {
                    a[1].incrementAndGet();
                    return null;
                }, true).iterator(), //
                a -> IntStream.of(1, 2).onClose(a[0]::incrementAndGet).transformViaJdkStream(s -> {
                    a[1].incrementAndGet();
                    return null;
                }, true).iterator(), //
                a -> LongStream.of(1, 2).onClose(a[0]::incrementAndGet).transformViaJdkStream(s -> {
                    a[1].incrementAndGet();
                    return null;
                }, true).iterator(), //
                a -> DoubleStream.of(1, 2).onClose(a[0]::incrementAndGet).transformViaJdkStream(s -> {
                    a[1].incrementAndGet();
                    return null;
                }, true).iterator(), //
                a -> EntryStream.of("a", 1).onClose(a[0]::incrementAndGet).<String, Integer> transformViaStream(s -> {
                    a[1].incrementAndGet();
                    return null;
                }, true).iterator());

        for (int i = 0; i < deferred.size(); i++) {
            final AtomicInteger closeCount = new AtomicInteger();
            final AtomicInteger calls = new AtomicInteger();
            final Iterator<?> iter = deferred.get(i).apply(new AtomicInteger[] { closeCount, calls });

            // Building the stream and asking for its iterator neither invokes the function nor closes anything.
            assertEquals(0, calls.get(), "#" + i);
            assertEquals(0, closeCount.get(), "#" + i);

            final NullPointerException e = assertThrows(NullPointerException.class, iter::hasNext, "#" + i);
            assertEquals(TRANSFER, e.getMessage(), "#" + i);
            assertEquals(1, calls.get(), "#" + i);
            assertEquals(1, closeCount.get(), "#" + i);
        }

        // ... and from a terminal operation.
        final AtomicInteger c = new AtomicInteger();
        assertNullResultRejected("Stream toList", TRANSFER, c,
                () -> Stream.of(1, 2).onClose(c::incrementAndGet).<Integer> transformViaJdkStream(s -> null, true).toList());
        c.set(0);
        assertNullResultRejected("EntryStream toList", TRANSFER, c,
                () -> EntryStream.of("a", 1).onClose(c::incrementAndGet).<String, Integer> transformViaStream(s -> null, true).toList());
    }

    @Test
    public void testEntryStreamTransformViaStream_nullResultIsANullPointerException() {
        final AtomicInteger c = new AtomicInteger();

        assertNullResultRejected("1-arg", TRANSFER, c,
                () -> EntryStream.of("a", 1).onClose(c::incrementAndGet).<String, Integer> transformViaStream(s -> null));
        c.set(0);
        assertNullResultRejected("false", TRANSFER, c,
                () -> EntryStream.of("a", 1).onClose(c::incrementAndGet).<String, Integer> transformViaStream(s -> null, false));

        // other results unchanged
        c.set(0);
        final List<Map.Entry<String, Integer>> entries = EntryStream.of("a", 1, "b", 2)
                .onClose(c::incrementAndGet)
                .<String, Integer> transformViaStream(s -> s.filter(e -> e.getValue() > 1))
                .toList();
        assertEquals(1, entries.size());
        assertEquals("b", entries.get(0).getKey());
        assertEquals(1, c.get());
    }

    @Test
    public void testTransformViaJdkStream_otherResultsAreUnchanged() {
        final AtomicInteger c = new AtomicInteger();

        assertEquals(Arrays.asList(2, 4), Stream.of(1, 2).onClose(c::incrementAndGet).<Integer> transformViaJdkStream(s -> s.map(x -> x * 2)).toList());
        assertEquals(1, c.get());
        c.set(0);
        assertEquals(Arrays.asList(2, 4), Stream.of(1, 2).onClose(c::incrementAndGet).<Integer> transformViaJdkStream(s -> s.map(x -> x * 2), true).toList());
        assertEquals(1, c.get());
        c.set(0);
        assertEquals(6, IntStream.of(1, 2).onClose(c::incrementAndGet).transformViaJdkStream(s -> s.map(x -> x * 2)).sum());
        assertEquals(1, c.get());
        c.set(0);
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).onClose(c::incrementAndGet).<Integer> sjps(s -> s).sorted().toList());
        assertEquals(1, c.get());
    }

    @Test
    public void testSpsAndPsp_unchanged() {
        final AtomicInteger c = new AtomicInteger();

        // (round 13, F8): the message names the parameter now; it was "ops returned null".
        assertNullResultRejected("sps", "operation returned null", c, () -> Stream.of(1).onClose(c::incrementAndGet).sps(s -> null));
        c.set(0);
        assertNullResultRejected("sps(2)", "operation returned null", c, () -> Stream.of(1).onClose(c::incrementAndGet).sps(2, s -> null));
        c.set(0);
        assertNullResultRejected("psp", "operation returned null", c, () -> Stream.of(1).parallel(2).onClose(c::incrementAndGet).psp(s -> null));
    }
}
