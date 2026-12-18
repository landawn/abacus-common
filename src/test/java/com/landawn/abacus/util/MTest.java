package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Consumer;

/** Large-array sort checks. Use a 4 GiB heap to allow for the input and parallel sort workspace. */
@Tag("slow-test")
public class MTest extends TestBase {
    static final Random rand = new Random();

    @Test
    public void test_sort_int() {
        final int len = 100_000_000;
        final int[] a = new int[len];

        for (int i = 0; i < len; i++) {
            a[i] = rand.nextInt();
        }

        N.println("Sorting");
        long startTime = System.currentTimeMillis();
        CommonUtil.parallelSort(a);
        N.println("Took: " + (System.currentTimeMillis() - startTime));

        assertTrue(CommonUtil.isSorted(a));
    }

    @Test
    public void test_sort_long() {
        final int len = 100_000_000;
        final long[] a = new long[len];

        for (int i = 0; i < len; i++) {
            a[i] = rand.nextLong();
        }

        N.println("Sorting");
        long startTime = System.currentTimeMillis();
        CommonUtil.parallelSort(a);
        N.println("Took: " + (System.currentTimeMillis() - startTime));

        assertTrue(CommonUtil.isSorted(a));
    }

    @Test
    public void test_sort_float() {
        final int len = 100_000_000;
        final float[] a = new float[len];

        for (int i = 0; i < len; i++) {
            a[i] = rand.nextFloat();
        }

        N.println("Sorting");
        long startTime = System.currentTimeMillis();
        CommonUtil.parallelSort(a);
        N.println("Took: " + (System.currentTimeMillis() - startTime));

        assertTrue(CommonUtil.isSorted(a));
    }

    @Test
    public void test_sort_double() {
        final int len = 100_000_000;
        final double[] a = new double[len];

        for (int i = 0; i < len; i++) {
            a[i] = rand.nextDouble();
        }

        N.println("Sorting");
        long startTime = System.currentTimeMillis();
        CommonUtil.parallelSort(a);
        N.println("Took: " + (System.currentTimeMillis() - startTime));

        assertTrue(CommonUtil.isSorted(a));
    }

    @Test
    public void test_sort_string() {
        final int len = 10_000_000;
        final String[] a = new String[len];

        for (int i = 0; i < len; i++) {
            a[i] = Strings.uuidWithoutHyphens();
        }

        N.println("Sorting");
        long startTime = System.currentTimeMillis();
        CommonUtil.parallelSort(a);
        N.println("Took: " + (System.currentTimeMillis() - startTime));

        assertTrue(CommonUtil.isSorted(a));
    }

    @Test
    public void test_pennySort(@TempDir final Path directory) throws IOException {
        final int len = 10_000_000;
        final Path file = directory.resolve("pennyinput");

        // A stride coprime to len visits every key once. Starting at len gives
        // all records the same width, so numeric and lexicographic order agree.
        try (var writer = Files.newBufferedWriter(file)) {
            for (int i = 0; i < len; i++) {
                writer.write(Integer.toString(len + (int) (65_537L * i % len)));
                writer.newLine();
            }
        }

        final String[] records = new String[len];
        final MutableInt index = new MutableInt();
        IOUtil.forEachLine(file.toFile(), (Consumer<String>) line -> records[index.getAndIncrement()] = line);
        assertEquals(len, index.value());

        CommonUtil.parallelSort(records);

        for (int i = 0; i < len; i++) {
            assertEquals(len + i, Integer.parseInt(records[i]));
        }
    }

}
