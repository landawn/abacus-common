package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 14 of the deep review 2026-11-30 (zips with default values):
 * <ul>
 * <li>H1: {@code Seq.zip} with default values (Iterator, Iterable and Seq forms, two and three inputs) keeps the
 * elements already read for the current tuple when a later input's {@code next()} throws: the next call completes the
 * tuple (the input whose element is kept is not asked again), so the result after a retry is that of
 * {@code Stream.zip}. They used to be lost, shifting the later tuples. Seq still asks every
 * input before it reads any (a failing {@code hasNext()} was already harmless), and its calls on the normal path are
 * unchanged.</li>
 * <li>H2: {@code BiIterator.zip} and {@code TriIterator.zip} with default values (Iterator and Iterable forms)
 * retain earlier input values when a later input fails, across all reading methods and derived views.</li>
 * </ul>
 */
public class DeepReview20261130ZipPushBackTest extends TestBase {

    /**
     * The values {@code prefix + 0 .. prefix + (n - 1)}; the {@code hasNext()} (or {@code next()}) calls made at position
     * {@code failAt} throw {@code failTimes} times. A failing {@code next()} consumes the element when
     * {@code consumeOnFailure} is set. Records its calls ('h' / 'n', '!' after a failing one).
     */
    private static final class FailingSource implements Iterator<String> {
        private final String prefix;
        private final int n;
        private final int failAt;
        private final boolean inHasNext;
        private final boolean consumeOnFailure;
        private int failuresLeft;
        private int cursor = 0;
        final StringBuilder calls = new StringBuilder();

        FailingSource(final String prefix, final int n, final int failAt, final boolean inHasNext) {
            this(prefix, n, failAt, inHasNext, 1, false);
        }

        FailingSource(final String prefix, final int n, final int failAt, final boolean inHasNext, final int failTimes, final boolean consumeOnFailure) {
            this.prefix = prefix;
            this.n = n;
            this.failAt = failAt;
            this.inHasNext = inHasNext;
            this.failuresLeft = failAt < 0 ? 0 : failTimes;
            this.consumeOnFailure = consumeOnFailure;
        }

        static FailingSource plain(final String prefix, final int n) {
            return new FailingSource(prefix, n, -1, false);
        }

        @Override
        public boolean hasNext() {
            calls.append('h');

            if (inHasNext && failuresLeft > 0 && cursor == failAt) {
                failuresLeft--;
                calls.append('!');
                throw new IllegalStateException("input failure");
            }

            return cursor < n;
        }

        @Override
        public String next() {
            calls.append('n');

            if (!inHasNext && failuresLeft > 0 && cursor == failAt) {
                failuresLeft--;
                calls.append('!');

                if (consumeOnFailure) {
                    cursor++;
                }

                throw new IllegalStateException("input failure");
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return prefix + cursor++;
        }
    }

    private interface Zip2 {
        List<String> drain(Iterator<String> a, Iterator<String> b);
    }

    private interface Zip3 {
        List<String> drain(Iterator<String> a, Iterator<String> b, Iterator<String> c);
    }

    /** Drains the iterator, recording "X" for each IllegalStateException and retrying. */
    private static List<String> drain(final Iterator<?> it) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    return out;
                }

                out.add(String.valueOf(it.next()));
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    private static List<String> drain(final Throwables.Iterator<String, RuntimeException> it) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    return out;
                }

                out.add(it.next());
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    /** Runs a bulk read until it returns normally, recording "X" for each IllegalStateException. */
    private static List<String> drainBulk(final Consumer<List<String>> bulkRead) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                bulkRead.accept(out);
                return out;
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    private static List<String> drainNextAction(final BiIterator<String, String> it) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    return out;
                }

                it.next((x, y) -> out.add(x + y));
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    private static List<String> drainNextAction(final TriIterator<String, String, String> it) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    return out;
                }

                it.next((x, y, z) -> out.add(x + y + z));
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    private static <T> Iterable<T> once(final Iterator<T> it) {
        return () -> it;
    }

    private static List<String> pairs(final List<String> pairStrings) {
        // "(a0, b0)" -> "a0b0"
        final List<String> result = new ArrayList<>(pairStrings);
        result.replaceAll(s -> s.replace("(", "").replace(")", "").replace(", ", "").replace("=", ""));
        return result;
    }

    private static Map<String, Zip2> seqForms2() {
        final Map<String, Zip2> forms = new LinkedHashMap<>();
        forms.put("Seq.zip(Iterator)", (a, b) -> drain(Seq.<String, String, String, RuntimeException> zip(a, b, "A", "B", (x, y) -> x + y).iteratorEx()));
        forms.put("Seq.zip(Iterable)",
                (a, b) -> drain(Seq.<String, String, String, RuntimeException> zip(once(a), once(b), "A", "B", (x, y) -> x + y).iteratorEx()));
        forms.put(
                "Seq.zip(Seq)", (a,
                        b) -> drain(Seq
                                .<String, String, String, RuntimeException> zip(Seq.<String, RuntimeException> of(a), Seq.<String, RuntimeException> of(b), "A",
                                        "B", (x, y) -> x + y)
                                .iteratorEx()));
        return forms;
    }

    private static Map<String, Zip3> seqForms3() {
        final Map<String, Zip3> forms = new LinkedHashMap<>();
        forms.put("Seq.zip(Iterator)",
                (a, b, c) -> drain(Seq.<String, String, String, String, RuntimeException> zip(a, b, c, "A", "B", "C", (x, y, z) -> x + y + z).iteratorEx()));
        forms.put("Seq.zip(Iterable)", (a, b, c) -> drain(
                Seq.<String, String, String, String, RuntimeException> zip(once(a), once(b), once(c), "A", "B", "C", (x, y, z) -> x + y + z).iteratorEx()));
        forms.put(
                "Seq.zip(Seq)", (a, b,
                        c) -> drain(Seq
                                .<String, String, String, String, RuntimeException> zip(Seq.<String, RuntimeException> of(a),
                                        Seq.<String, RuntimeException> of(b), Seq.<String, RuntimeException> of(c), "A", "B", "C", (x, y, z) -> x + y + z)
                                .iteratorEx()));
        return forms;
    }

    private static Map<String, Zip2> biIteratorForms() {
        final Map<String, Zip2> forms = new LinkedHashMap<>();
        forms.put("next()", (a, b) -> pairs(drain(BiIterator.zip(a, b, "A", "B"))));
        forms.put("next(action)", (a, b) -> drainNextAction(BiIterator.zip(a, b, "A", "B")));
        forms.put("forEachRemaining(BiConsumer)", (a, b) -> {
            final BiIterator<String, String> it = BiIterator.zip(a, b, "A", "B");
            return drainBulk(out -> it.forEachRemaining((java.util.function.BiConsumer<String, String>) (x, y) -> out.add(x + y)));
        });
        forms.put("foreachRemaining", (a, b) -> {
            final BiIterator<String, String> it = BiIterator.zip(a, b, "A", "B");
            return drainBulk(out -> it.foreachRemaining((x, y) -> out.add(x + y)));
        });
        forms.put("forEachRemaining(Consumer)", (a, b) -> {
            final BiIterator<String, String> it = BiIterator.zip(a, b, "A", "B");
            return drainBulk(out -> it.forEachRemaining((Consumer<Pair<String, String>>) p -> out.add(p.left() + p.right())));
        });
        forms.put("map", (a, b) -> drain(BiIterator.zip(a, b, "A", "B").map((x, y) -> x + y)));
        forms.put("limit", (a, b) -> drainNextAction(BiIterator.zip(a, b, "A", "B").limit(100)));
        forms.put("filter.map", (a, b) -> drain(BiIterator.zip(a, b, "A", "B").filter((x, y) -> true).map((x, y) -> x + y)));
        forms.put("zip(Iterable).map", (a, b) -> drain(BiIterator.zip(once(a), once(b), "A", "B").map((x, y) -> x + y)));
        return forms;
    }

    private static Map<String, Zip3> triIteratorForms() {
        final Map<String, Zip3> forms = new LinkedHashMap<>();
        forms.put("next()", (a, b, c) -> pairs(drain(TriIterator.zip(a, b, c, "A", "B", "C"))));
        forms.put("next(action)", (a, b, c) -> drainNextAction(TriIterator.zip(a, b, c, "A", "B", "C")));
        forms.put("forEachRemaining(TriConsumer)", (a, b, c) -> {
            final TriIterator<String, String, String> it = TriIterator.zip(a, b, c, "A", "B", "C");
            return drainBulk(out -> it.forEachRemaining((TriConsumer<String, String, String>) (x, y, z) -> out.add(x + y + z)));
        });
        forms.put("foreachRemaining", (a, b, c) -> {
            final TriIterator<String, String, String> it = TriIterator.zip(a, b, c, "A", "B", "C");
            return drainBulk(out -> it.foreachRemaining((x, y, z) -> out.add(x + y + z)));
        });
        forms.put("forEachRemaining(Consumer)", (a, b, c) -> {
            final TriIterator<String, String, String> it = TriIterator.zip(a, b, c, "A", "B", "C");
            return drainBulk(out -> it.forEachRemaining((Consumer<Triple<String, String, String>>) t -> out.add(t.left() + t.middle() + t.right())));
        });
        forms.put("map", (a, b, c) -> drain(TriIterator.zip(a, b, c, "A", "B", "C").map((x, y, z) -> x + y + z)));
        forms.put("limit", (a, b, c) -> drainNextAction(TriIterator.zip(a, b, c, "A", "B", "C").limit(100)));
        forms.put("filter.map", (a, b, c) -> drain(TriIterator.zip(a, b, c, "A", "B", "C").filter((x, y, z) -> true).map((x, y, z) -> x + y + z)));
        forms.put("zip(Iterable).map", (a, b, c) -> drain(TriIterator.zip(once(a), once(b), once(c), "A", "B", "C").map((x, y, z) -> x + y + z)));
        return forms;
    }

    /** Compares every read form with its reference zip across input sizes and failure positions. */
    private static void assertTwoInputCases(final Map<String, Zip2> forms, final Zip2 reference) {
        int cases = 0;

        for (int na = 0; na <= 3; na++) {
            for (int nb = 0; nb <= 3; nb++) {
                for (int which = 0; which < 2; which++) {
                    for (int failAt = 0; failAt <= 3; failAt++) {
                        for (final boolean inHasNext : new boolean[] { true, false }) {
                            final String c = "na=" + na + " nb=" + nb + " fail=" + "ab".charAt(which) + "@" + failAt + (inHasNext ? " hasNext" : " next");
                            final int fa = which == 0 ? failAt : -1;
                            final int fb = which == 1 ? failAt : -1;
                            final List<String> expected = reference.drain(new FailingSource("a", na, fa, inHasNext), new FailingSource("b", nb, fb, inHasNext));

                            for (final Map.Entry<String, Zip2> form : forms.entrySet()) {
                                assertEquals(expected,
                                        form.getValue().drain(new FailingSource("a", na, fa, inHasNext), new FailingSource("b", nb, fb, inHasNext)),
                                        form.getKey() + " " + c);
                            }

                            cases++;
                        }
                    }
                }
            }
        }

        assertEquals(256, cases);
    }

    private static void assertThreeInputCases(final Map<String, Zip3> forms, final Zip3 reference) {
        int cases = 0;

        for (int na = 0; na <= 2; na++) {
            for (int nb = 0; nb <= 2; nb++) {
                for (int nc = 0; nc <= 2; nc++) {
                    for (int which = 0; which < 3; which++) {
                        for (int failAt = 0; failAt <= 2; failAt++) {
                            for (final boolean inHasNext : new boolean[] { true, false }) {
                                final String c = "na=" + na + " nb=" + nb + " nc=" + nc + " fail=" + "abc".charAt(which) + "@" + failAt
                                        + (inHasNext ? " hasNext" : " next");
                                final int fa = which == 0 ? failAt : -1;
                                final int fb = which == 1 ? failAt : -1;
                                final int fc = which == 2 ? failAt : -1;
                                final List<String> expected = reference.drain(new FailingSource("a", na, fa, inHasNext),
                                        new FailingSource("b", nb, fb, inHasNext), new FailingSource("c", nc, fc, inHasNext));

                                for (final Map.Entry<String, Zip3> form : forms.entrySet()) {
                                    assertEquals(expected,
                                            form.getValue()
                                                    .drain(new FailingSource("a", na, fa, inHasNext), new FailingSource("b", nb, fb, inHasNext),
                                                            new FailingSource("c", nc, fc, inHasNext)),
                                            form.getKey() + " " + c);
                                }

                                cases++;
                            }
                        }
                    }
                }
            }
        }

        assertEquals(486, cases);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // H1: Seq.zip with default values
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testH1_twoInputs_aFailureOfTheSecondInputsNextLosesNothing() {
        for (final Map.Entry<String, Zip2> form : seqForms2().entrySet()) {
            // a = [a0, a1], b = [b0, b1]; b.next() fails once at b0, after a0 was read for the first pair
            assertEquals(Arrays.asList("X", "a0b0", "a1b1"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false)),
                    form.getKey()); // was [X, a1b0, Ab1]

            // b.next() fails at b1: a1 is kept
            assertEquals(Arrays.asList("a0b0", "X", "a1b1", "a2B"), form.getValue().drain(FailingSource.plain("a", 3), new FailingSource("b", 2, 1, false)),
                    form.getKey()); // was [a0b0, X, a2b1]

            // twice in a row: a0 stays kept through both failures
            assertEquals(Arrays.asList("X", "X", "a0b0", "a1b1"),
                    form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false, 2, false)), form.getKey());

            // a failing hasNext() was already harmless: Seq asks every input before it reads any
            assertEquals(Arrays.asList("X", "a0b0", "a1b1"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, true)),
                    form.getKey());
        }
    }

    @Test
    public void testH1_twoInputs_aFailedNextThatConsumedTheLastElement_theKeptElementGetsTheDefault() {
        for (final Map.Entry<String, Zip2> form : seqForms2().entrySet()) {
            // b's only element is lost inside b by its failing next(); a0 is still paired, with valueForNoneB
            assertEquals(Arrays.asList("X", "a0B", "a1B"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 1, 0, false, 1, true)),
                    form.getKey()); // was [X, a1B]
        }

        // hasNext() reports the kept element although both inputs report their end
        final Throwables.Iterator<String, RuntimeException> it = Seq
                .<String, String, String, RuntimeException> zip(FailingSource.plain("a", 1), new FailingSource("b", 1, 0, false, 1, true), "A", "B",
                        (x, y) -> x + y)
                .iteratorEx();
        assertThrows(IllegalStateException.class, it::next);
        assertTrue(it.hasNext());
        assertEquals("a0B", it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testH1_threeInputs_aFailureOfALaterInputsNextLosesNothing() {
        for (final Map.Entry<String, Zip3> form : seqForms3().entrySet()) {
            // c.next() fails after a0 and b0 were read
            assertEquals(Arrays.asList("X", "a0b0c0", "a1b1c1"),
                    form.getValue().drain(FailingSource.plain("a", 2), FailingSource.plain("b", 2), new FailingSource("c", 2, 0, false)), form.getKey()); // was [X, a1b1c0, ABc1]

            // b.next() fails after a0 was read
            assertEquals(Arrays.asList("X", "a0b0c0", "a1b1c1"),
                    form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false), FailingSource.plain("c", 2)), form.getKey()); // was [X, a1b0c0, Ab1c1]

            // a is exhausted: only b's element is kept when c fails
            assertEquals(Arrays.asList("a0b0c0", "X", "Ab1c1"),
                    form.getValue().drain(FailingSource.plain("a", 1), FailingSource.plain("b", 2), new FailingSource("c", 2, 1, false)), form.getKey()); // was [a0b0c0, X, ABc1]

            // c fails twice in a row
            assertEquals(Arrays.asList("X", "X", "a0b0c0", "a1b1C"),
                    form.getValue().drain(FailingSource.plain("a", 2), FailingSource.plain("b", 2), new FailingSource("c", 1, 0, false, 2, false)),
                    form.getKey());
        }
    }

    @Test
    public void testH1_allFailurePositions_sameAsStreamZip() {
        assertTwoInputCases(seqForms2(), (a, b) -> drain(Stream.zip(a, b, "A", "B", (x, y) -> x + y).iterator()));
        assertThreeInputCases(seqForms3(), (a, b, c) -> drain(Stream.zip(a, b, c, "A", "B", "C", (x, y, z) -> x + y + z).iterator()));
    }

    /** The normal path asks every input before it reads any, as before; a kept element's input is not asked again. */
    @Test
    public void testH1_callsOnTheInputs() {
        // no failure: per pair a sees hasNext() from hasNext() and next(), b only from next() (hasNext() short-circuits)
        FailingSource a = FailingSource.plain("a", 2);
        FailingSource b = FailingSource.plain("b", 2);
        assertEquals(Arrays.asList("a0b0", "a1b1"), drain(Seq.<String, String, String, RuntimeException> zip(a, b, "A", "B", (x, y) -> x + y).iteratorEx()));
        assertEquals("hhnhhnh", a.calls.toString());
        assertEquals("hnhnh", b.calls.toString());

        // b.next() fails once at b0: a sees exactly the calls of the run without the failure
        a = FailingSource.plain("a", 2);
        b = new FailingSource("b", 2, 0, false);
        assertEquals(Arrays.asList("X", "a0b0", "a1b1"),
                drain(Seq.<String, String, String, RuntimeException> zip(a, b, "A", "B", (x, y) -> x + y).iteratorEx()));
        assertEquals("hhnhhnh", a.calls.toString()); // was hhnhhnhhh (a1 read for the retried pair)
        assertEquals("hn!hnhnh", b.calls.toString());

        // three inputs, c.next() fails once at c0
        a = FailingSource.plain("a", 1);
        b = FailingSource.plain("b", 1);
        FailingSource c = new FailingSource("c", 1, 0, false);
        assertEquals(Arrays.asList("X", "a0b0c0"),
                drain(Seq.<String, String, String, String, RuntimeException> zip(a, b, c, "A", "B", "C", (x, y, z) -> x + y + z).iteratorEx()));
        assertEquals("hhnh", a.calls.toString());
        assertEquals("hnh", b.calls.toString());
        assertEquals("hn!hnh", c.calls.toString());

        // three inputs, no failure
        a = FailingSource.plain("a", 1);
        b = FailingSource.plain("b", 1);
        c = FailingSource.plain("c", 1);
        assertEquals(Arrays.asList("a0b0c0"),
                drain(Seq.<String, String, String, String, RuntimeException> zip(a, b, c, "A", "B", "C", (x, y, z) -> x + y + z).iteratorEx()));
        assertEquals("hhnh", a.calls.toString());
        assertEquals("hnh", b.calls.toString());
        assertEquals("hnh", c.calls.toString());
    }

    /** The zip function's failure is not an input failure: the elements read for that tuple are consumed, as before. */
    @Test
    public void testH1_aFailingZipFunctionConsumesItsTuple() {
        final int[] calls = { 0 };
        final Throwables.Iterator<String, RuntimeException> it = Seq
                .<String, String, String, RuntimeException> zip(FailingSource.plain("a", 2), FailingSource.plain("b", 2), "A", "B", (x, y) -> {
                    if (calls[0]++ == 0) {
                        throw new IllegalStateException("zip function");
                    }

                    return x + y;
                })
                .iteratorEx();

        assertThrows(IllegalStateException.class, it::next);
        assertEquals("a1b1", it.next());
        assertFalse(it.hasNext());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // H2: BiIterator.zip / TriIterator.zip with default values
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testH2_biIterator_everyReadingMethodRetainsEarlierValues() {
        for (final Map.Entry<String, Zip2> form : biIteratorForms().entrySet()) {
            // b.next() fails once at b0, after a0 was read
            assertEquals(Arrays.asList("X", "a0b0", "a1b1"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false)),
                    form.getKey());

            // b.hasNext() fails once at b1, after a1 was read
            assertEquals(Arrays.asList("a0b0", "X", "a1b1"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 1, true)),
                    form.getKey());

            // twice in a row
            assertEquals(Arrays.asList("X", "X", "a0b0", "a1b1"),
                    form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false, 2, false)), form.getKey());

            // b consumes its only element before throwing. Both retained a0 and unread a1 get the default.
            assertEquals(Arrays.asList("X", "a0B", "a1B"), form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 1, 0, false, 1, true)),
                    form.getKey());
        }
    }

    @Test
    public void testH2_triIterator_everyReadingMethodRetainsEarlierValues() {
        for (final Map.Entry<String, Zip3> form : triIteratorForms().entrySet()) {
            // c.next() fails once at c0, after a0 and b0 were read
            assertEquals(Arrays.asList("X", "a0b0c0", "a1b1c1"),
                    form.getValue().drain(FailingSource.plain("a", 2), FailingSource.plain("b", 2), new FailingSource("c", 2, 0, false)), form.getKey());

            // b.next() fails once at b0, after a0 was read
            assertEquals(Arrays.asList("X", "a0b0c0", "a1b1c1"),
                    form.getValue().drain(FailingSource.plain("a", 2), new FailingSource("b", 2, 0, false), FailingSource.plain("c", 2)), form.getKey());

            // a is exhausted: b keeps its element when c fails
            assertEquals(Arrays.asList("a0b0c0", "X", "Ab1c1"),
                    form.getValue().drain(FailingSource.plain("a", 1), FailingSource.plain("b", 2), new FailingSource("c", 2, 1, false)), form.getKey());

            // c fails twice in a row
            assertEquals(Arrays.asList("X", "X", "a0b0c0", "a1b1C"),
                    form.getValue().drain(FailingSource.plain("a", 2), FailingSource.plain("b", 2), new FailingSource("c", 1, 0, false, 2, false)),
                    form.getKey());
        }
    }

    @Test
    public void testH2_allFailurePositions_sameAsStreamZip() {
        assertTwoInputCases(biIteratorForms(), (a, b) -> drain(Stream.zip(a, b, "A", "B", (x, y) -> x + y).iterator()));
        assertThreeInputCases(triIteratorForms(), (a, b, c) -> drain(Stream.zip(a, b, c, "A", "B", "C", (x, y, z) -> x + y + z).iterator()));
    }

    @Test
    public void testH2_callsOnTheInputs() {
        FailingSource a = FailingSource.plain("a", 2);
        FailingSource b = FailingSource.plain("b", 2);
        assertEquals(Arrays.asList("a0b0", "a1b1"), drain(BiIterator.zip(a, b, "A", "B").map((x, y) -> x + y)));
        assertEquals("hnhnh", a.calls.toString());
        assertEquals("hnhnh", b.calls.toString());

        a = FailingSource.plain("a", 2);
        b = new FailingSource("b", 2, 0, false);
        assertEquals(Arrays.asList("X", "a0b0", "a1b1"), drain(BiIterator.zip(a, b, "A", "B").map((x, y) -> x + y)));
        assertEquals("hnhnh", a.calls.toString());
        assertEquals("hn!hnhnh", b.calls.toString());

        a = FailingSource.plain("a", 1);
        b = FailingSource.plain("b", 1);
        final FailingSource c = new FailingSource("c", 1, 0, false);
        assertEquals(Arrays.asList("X", "a0b0c0"), drain(TriIterator.zip(a, b, c, "A", "B", "C").map((x, y, z) -> x + y + z)));
        assertEquals("hnh", a.calls.toString());
        assertEquals("hnh", b.calls.toString());
        assertEquals("hn!hnh", c.calls.toString());
    }

    @Test
    public void testH2_hasNextAndSkipAfterInputFailure() {
        final BiIterator<String, String> bi = BiIterator.zip(FailingSource.plain("a", 1), new FailingSource("b", 1, 0, false, 1, true), "A", "B");
        assertThrows(IllegalStateException.class, bi::next);
        assertTrue(bi.hasNext());
        assertEquals(Pair.of("a0", "B"), bi.next());
        assertFalse(bi.hasNext());
        assertThrows(NoSuchElementException.class, bi::next);

        final TriIterator<String, String, String> tri = TriIterator.zip(FailingSource.plain("a", 1), FailingSource.plain("b", 1),
                new FailingSource("c", 1, 0, false, 1, true), "A", "B", "C");
        assertThrows(IllegalStateException.class, tri::next);
        assertTrue(tri.hasNext());
        assertEquals(Triple.of("a0", "b0", "C"), tri.next());
        assertFalse(tri.hasNext());
        assertThrows(NoSuchElementException.class, tri::next);

        // The failed skip retains a0. Retrying skips (a0, b0).
        final BiIterator<String, String> skipped = BiIterator.zip(FailingSource.plain("a", 3), new FailingSource("b", 3, 0, false), "A", "B").skip(1);
        assertThrows(IllegalStateException.class, skipped::hasNext);
        assertEquals(Arrays.asList("a1b1", "a2b2"), pairs(drain(skipped)));
    }
}
