package com.landawn.abacus.util;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.rowset.serial.SerialClob;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Regression tests for the behaviour corrected in the 2026-08-28 review pass:
 *
 * <ul>
 *   <li>natural {@code sort} and natural {@code binarySearch} agree on where {@code null} sorts,</li>
 *   <li>{@code containsDuplicates} uses one equivalence (array elements by identity) regardless of input length or the
 *       {@code isSorted} flag,</li>
 *   <li>the {@code runAsync}/{@code callAsync} completion iterators block for completions instead of polling, and
 *       still surface a failing command.</li>
 * </ul>
 */
public class MultiClassRegressionDTest extends TestBase {

    // ------------------------------------------------------------------ sort/binarySearch null ordering

    @Test
    public void testSortThenBinarySearchRoundTripsWithNull_array() {
        final Integer[] a = { 5, null, 3, null, 1 };
        CommonUtil.sort(a);

        Assertions.assertArrayEquals(new Integer[] { null, null, 1, 3, 5 }, a);

        // every element that is present must be found where it actually is
        for (int i = 0; i < a.length; i++) {
            final int found = CommonUtil.binarySearch(a, a[i]);
            Assertions.assertTrue(found >= 0, "not found at index " + i);
            Assertions.assertEquals(a[found], a[i]);
        }

        Assertions.assertTrue(CommonUtil.binarySearch(a, (Object) null) >= 0);
    }

    @Test
    public void testSortThenBinarySearchRoundTripsWithNull_list() {
        final List<Integer> list = new ArrayList<>(Arrays.asList(5, null, 3, null, 1));
        CommonUtil.sort(list);

        Assertions.assertEquals(Arrays.asList(null, null, 1, 3, 5), list);

        for (int i = 0; i < list.size(); i++) {
            final int found = CommonUtil.binarySearch(list, list.get(i));
            Assertions.assertTrue(found >= 0, "not found at index " + i);
            Assertions.assertEquals(list.get(found), list.get(i));
        }
    }

    @Test
    public void testFullAndRangedBinarySearchAgree() {
        final Integer[] a = { null, null, 1, 3, 5 };
        final List<Integer> list = Arrays.asList(null, null, 1, 3, 5);

        for (final Integer v : new Integer[] { null, 1, 3, 5 }) {
            Assertions.assertEquals(CommonUtil.binarySearch(a, v), CommonUtil.binarySearch(a, 0, a.length, v), "array full vs ranged for " + v);
            Assertions.assertEquals(CommonUtil.binarySearch(list, v), CommonUtil.binarySearch(list, 0, list.size(), v), "list full vs ranged for " + v);
            Assertions.assertEquals(CommonUtil.binarySearch(a, v), CommonUtil.binarySearch(list, v), "array vs list for " + v);
        }
    }

    @Test
    public void testBinarySearchStillWorksWithoutNull() {
        final Integer[] a = { 1, 3, 5, 7, 9 };

        Assertions.assertEquals(2, CommonUtil.binarySearch(a, 5));
        Assertions.assertEquals(2, CommonUtil.binarySearch(a, 0, 5, 5));
        Assertions.assertTrue(CommonUtil.binarySearch(a, 4) < 0);

        final List<Integer> list = Arrays.asList(10, 20, 30, 40, 50);
        Assertions.assertEquals(2, CommonUtil.binarySearch(list, 30));
        Assertions.assertTrue(CommonUtil.binarySearch(list, 35) < 0);
        Assertions.assertEquals(-1, CommonUtil.binarySearch(CommonUtil.<Integer> emptyList(), 5));
    }

    // ------------------------------------------------------------------ containsDuplicates equivalence

    @Test
    public void testContainsDuplicatesDoesNotDependOnLength() {
        // r184 compared arrays by content in the 2/3-element scans but by identity in the hash scan, so the verdict
        // for the same two arrays changed when unrelated elements made the input longer. One rule now: identity.
        final Object x = new int[] { 1 };
        final Object y = new int[] { 1 };

        Assertions.assertFalse(N.containsDuplicates(new Object[] { x, y }));
        Assertions.assertFalse(N.containsDuplicates(new Object[] { x, y, "a" }));
        Assertions.assertFalse(N.containsDuplicates(new Object[] { x, y, "a", "b" }));
        Assertions.assertFalse(N.containsDuplicates(new Object[] { x, y, "a", "b", "c" }));
        final Object[] padded = { "first", x, y, "a", "b", x };
        Assertions.assertFalse(N.containsDuplicates(padded, 1, 3, false));
        Assertions.assertFalse(N.containsDuplicates(padded, 1, 4, false));
        Assertions.assertFalse(N.containsDuplicates(padded, 1, 5, false));
        Assertions.assertTrue(N.containsDuplicates(padded, 1, 6, false));

        // the same array instance is a duplicate at every length
        Assertions.assertTrue(N.containsDuplicates(new Object[] { x, x }));
        Assertions.assertTrue(N.containsDuplicates(new Object[] { x, y, x }));
        Assertions.assertTrue(N.containsDuplicates(new Object[] { x, y, "a", x }));

        Assertions.assertFalse(N.containsDuplicates(Arrays.asList(x, y)));
        Assertions.assertFalse(N.containsDuplicates(Arrays.asList(x, y, "a", "b", "c")));
        Assertions.assertTrue(N.containsDuplicates(Arrays.asList(x, x)));
        Assertions.assertTrue(N.containsDuplicates(Arrays.asList(x, y, "a", x)));
    }

    @Test
    public void testContainsDuplicatesDoesNotDependOnIsSortedFlag() {
        final Object x = new int[] { 1 };
        final Object y = new int[] { 1 };

        for (final int extra : new int[] { 0, 1, 2, 3 }) {
            final List<Object> distinctArrays = new ArrayList<>();
            distinctArrays.add(x);
            distinctArrays.add(y);
            final List<Object> sameArray = new ArrayList<>();
            sameArray.add(x);
            sameArray.add(x);

            for (int i = 0; i < extra; i++) {
                distinctArrays.add("filler" + i);
                sameArray.add("filler" + i);
            }

            final Object[] a = distinctArrays.toArray();
            final Object[] b = sameArray.toArray();

            Assertions.assertFalse(N.containsDuplicates(a, false), "array, extra=" + extra);
            Assertions.assertFalse(N.containsDuplicates(a, true), "sorted array, extra=" + extra);
            Assertions.assertFalse(N.containsDuplicates(distinctArrays, false), "collection, extra=" + extra);
            Assertions.assertFalse(N.containsDuplicates(distinctArrays, true), "sorted collection, extra=" + extra);

            Assertions.assertTrue(N.containsDuplicates(b, false), "array, extra=" + extra);
            Assertions.assertTrue(N.containsDuplicates(b, true), "sorted array, extra=" + extra);
            Assertions.assertTrue(N.containsDuplicates(sameArray, false), "collection, extra=" + extra);
            Assertions.assertTrue(N.containsDuplicates(sameArray, true), "sorted collection, extra=" + extra);
        }
    }

    @Test
    public void testDuplicateFamilyAgreesOnArrayElements() {
        // containsDuplicates, removeDuplicates and distinct must agree on what a duplicate is, for every
        // input length and container type (r184: two equal arrays were duplicates only in the short scans).
        final Object x = new int[] { 1 };
        final Object y = new int[] { 1 };

        for (final boolean isSorted : new boolean[] { false, true }) {
            Assertions.assertEquals(2, N.removeDuplicates(new Object[] { x, y }, isSorted).length);
            Assertions.assertEquals(3, N.removeDuplicates(new Object[] { x, y, "a" }, isSorted).length);
            Assertions.assertEquals(1, N.removeDuplicates(new Object[] { x, x }, isSorted).length);

            final List<Object> pair = new ArrayList<>(Arrays.asList(x, y));
            Assertions.assertFalse(N.removeDuplicates(pair, isSorted));
            Assertions.assertEquals(2, pair.size());

            final java.util.Deque<Object> deque = new java.util.ArrayDeque<>(Arrays.asList(x, y));
            Assertions.assertFalse(N.removeDuplicates(deque, isSorted));
            Assertions.assertEquals(2, deque.size());

            final List<Object> same = new ArrayList<>(Arrays.asList(x, x));
            Assertions.assertTrue(N.removeDuplicates(same, isSorted));
            Assertions.assertEquals(1, same.size());
            Assertions.assertSame(x, same.get(0));
        }

        Assertions.assertEquals(2, N.distinct(new Object[] { x, y }).size());
        Assertions.assertEquals(1, N.distinct(new Object[] { x, x }).size());
    }

    @Test
    public void testContainsDuplicatesUnchangedForNonArrayElements() {
        Assertions.assertFalse(N.containsDuplicates(new String[] { "a", "b" }));
        Assertions.assertTrue(N.containsDuplicates(new String[] { "a", "a" }));
        Assertions.assertFalse(N.containsDuplicates(new String[] { "a", "b", "c" }));
        Assertions.assertTrue(N.containsDuplicates(new String[] { "a", "b", "a" }));
        Assertions.assertFalse(N.containsDuplicates(new String[] { "a", "b", "c", "d" }));
        Assertions.assertTrue(N.containsDuplicates(new String[] { "a", "b", "c", "a" }));

        // nulls count as equal to each other, at every length
        Assertions.assertTrue(N.containsDuplicates(new String[] { null, null }));
        Assertions.assertTrue(N.containsDuplicates(new String[] { null, "a", null }));
        Assertions.assertTrue(N.containsDuplicates(new String[] { null, "a", "b", null }));
        Assertions.assertFalse(N.containsDuplicates(new String[] { null, "a" }));
    }

    // ------------------------------------------------------------------ async completion iterators

    @Test
    public void testRunAsyncYieldsOneElementPerCommandAndBlocks() throws Exception {
        final AtomicInteger ran = new AtomicInteger();
        final CountDownLatch release = new CountDownLatch(1);

        final Collection<Throwables.Runnable<? extends Exception>> commands = Arrays.asList( //
                () -> {
                    release.await(10, TimeUnit.SECONDS);
                    ran.incrementAndGet();
                }, //
                () -> {
                    release.await(10, TimeUnit.SECONDS);
                    ran.incrementAndGet();
                }, //
                () -> {
                    release.await(10, TimeUnit.SECONDS);
                    ran.incrementAndGet();
                });

        final ObjIterator<Void> iter = N.runAsync(commands);

        // nothing has completed yet; releasing here proves hasNext() waits for the completion rather than
        // deciding there is none.
        release.countDown();

        int count = 0;

        while (iter.hasNext()) {
            iter.next();
            count++;
        }

        Assertions.assertEquals(3, count);
        Assertions.assertEquals(3, ran.get());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testCallAsyncYieldsEveryResultIncludingNull() {
        final Collection<Callable<String>> commands = Arrays.asList(() -> "a", () -> null, () -> "c");

        final List<String> results = new ArrayList<>();
        final ObjIterator<String> iter = N.callAsync(commands);

        while (iter.hasNext()) {
            results.add(iter.next());
        }

        Assertions.assertEquals(3, results.size());
        Assertions.assertTrue(results.contains("a"));
        Assertions.assertTrue(results.contains("c"));
        Assertions.assertTrue(results.contains(null));
    }

    @Test
    public void testRunAsyncSurfacesCommandFailure() {
        final Collection<Throwables.Runnable<? extends Exception>> commands = Arrays.asList( //
                () -> {
                    throw new IllegalStateException("boom");
                });

        final ObjIterator<Void> iter = N.runAsync(commands);

        Assertions.assertThrows(IllegalStateException.class, () -> {
            while (iter.hasNext()) {
                iter.next();
            }
        });
    }

    @Test
    public void testCallAsyncSurfacesCommandFailureAmongSuccesses() {
        final Collection<Callable<String>> commands = Arrays.asList( //
                () -> "ok", //
                () -> {
                    throw new IllegalStateException("boom");
                }, //
                () -> "ok2");

        final ObjIterator<String> iter = N.callAsync(commands);

        Assertions.assertThrows(IllegalStateException.class, () -> {
            while (iter.hasNext()) {
                iter.next();
            }
        });
    }

    @Test
    public void testCallAsyncEmptyCommands() {
        Assertions.assertFalse(N.callAsync(CommonUtil.<Callable<String>> emptyList()).hasNext());
        Assertions.assertFalse(N.runAsync(CommonUtil.<Throwables.Runnable<? extends Exception>> emptyList()).hasNext());
    }

    // ------------------------------------------------------------------ convert(...) resource ownership

    /**
     * {@code java.sql.Clob} does not implement {@link AutoCloseable}, so a Clob that reaches the generic
     * fall-through must not be handed to the close path. Converting a Clob to {@code byte[]} is such a case:
     * the {@code byte[]} branch only handles Blob and InputStream, so the Clob falls through.
     */
    @Test
    public void testClobReachingFallThroughIsNotTreatedAsCloseable() throws Exception {
        final SerialClob clob = new SerialClob("abc".toCharArray());

        Assertions.assertFalse(clob instanceof AutoCloseable, "precondition: java.sql.Clob is not AutoCloseable");

        // Whatever the conversion does, it must not fail trying to cast the Clob to AutoCloseable.
        try {
            CommonUtil.convert(clob, byte[].class);
        } catch (final ClassCastException e) {
            Assertions.fail("convert() must not cast a Clob to AutoCloseable: " + e);
        } catch (final RuntimeException e) {
            // a normal conversion failure is fine
            Assertions.assertFalse(e instanceof ClassCastException);
        }
    }

    /** A consumed InputStream source is still closed by the conversion, as the contract states. */
    @Test
    public void testConvertClosesConsumedInputStream() {
        final AtomicInteger closed = new AtomicInteger();
        final InputStream is = new ByteArrayInputStream("hello".getBytes()) {
            @Override
            public void close() throws java.io.IOException {
                closed.incrementAndGet();
                super.close();
            }
        };

        Assertions.assertEquals("hello", CommonUtil.convert(is, String.class));
        Assertions.assertEquals(1, closed.get());
    }

    /** An AutoCloseable that is not one of the documented resource types stays open - it is the caller's. */
    @Test
    public void testConvertDoesNotCloseForeignAutoCloseable() {
        final AtomicInteger closed = new AtomicInteger();

        final class Foreign implements AutoCloseable {
            @Override
            public void close() {
                closed.incrementAndGet();
            }

            @Override
            public String toString() {
                return "foreign";
            }
        }

        final Foreign foreign = new Foreign();

        try {
            // java.util.Date is not a String/number/bean/map/collection target, so this reaches the
            // generic fall-through where the old code closed any AutoCloseable.
            CommonUtil.convert(foreign, java.util.Date.class);
        } catch (final RuntimeException e) {
            // conversion may well fail; what matters is that the caller's resource was left alone
        }

        Assertions.assertEquals(0, closed.get(), "convert() must not close a caller-owned AutoCloseable");
    }
}
