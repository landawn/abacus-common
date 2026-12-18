package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Throwables;

public class PersistOutputOwnershipContractTest extends TestBase {
    @Test
    void headerAndTailAreFlushedButCallerOutputStaysOpen() throws IOException {
        AtomicInteger sourceCloses = new AtomicInteger();
        AtomicInteger outputCloses = new AtomicInteger();
        ByteArrayOutputStream output = new ByteArrayOutputStream() {
            @Override
            public void close() {
                outputCloses.incrementAndGet();
            }
        };
        Stream<Integer> stream = Stream.of(1, 2).onClose(sourceCloses::incrementAndGet);
        assertEquals(2, stream.persist("header", "tail", value -> "row " + value, output));
        assertEquals("header\nrow 1\nrow 2\ntail\n", output.toString(StandardCharsets.UTF_8));
        assertEquals(1, sourceCloses.get());
        assertEquals(0, outputCloses.get());
        assertThrows(IllegalStateException.class, stream::count);
    }

    @Test
    void mapperFailureSurvivesOutputFlushAndSourceCloseFailures() {
        IllegalStateException mapperFailure = new IllegalStateException("mapper");
        IOException writeFailure = new IOException("output");
        IllegalArgumentException closeFailure = new IllegalArgumentException("source close");
        AtomicInteger sourceCloses = new AtomicInteger();
        AtomicInteger outputCloses = new AtomicInteger();
        OutputStream output = failingOutput(writeFailure, outputCloses);
        Stream<Integer> stream = Stream.of(1, 2).onClose(() -> {
            sourceCloses.incrementAndGet();
            throw closeFailure;
        });
        assertSame(mapperFailure, assertThrows(IllegalStateException.class, () -> stream.persist("header", "tail", value -> {
            throw mapperFailure;
        }, output)));
        assertTrue(List.of(mapperFailure.getSuppressed()).contains(writeFailure));
        assertTrue(List.of(mapperFailure.getSuppressed()).contains(closeFailure));
        assertEquals(1, sourceCloses.get());
        assertEquals(0, outputCloses.get());
        assertThrows(IllegalStateException.class, stream::count);
    }

    @Test
    void csvOutputFailureClosesTheSourceAndKeepsCallerOutputOpen() {
        IOException writeFailure = new IOException("CSV output");
        AtomicInteger sourceCloses = new AtomicInteger();
        AtomicInteger outputCloses = new AtomicInteger();
        Stream<List<Integer>> stream = Stream.of(List.of(1, 2), List.of(3, 4)).onClose(sourceCloses::incrementAndGet);
        assertSame(writeFailure, assertThrows(IOException.class, () -> stream.persistToCsv(List.of("a", "b"), failingOutput(writeFailure, outputCloses))));
        assertEquals(1, sourceCloses.get());
        assertEquals(0, outputCloses.get());
        assertThrows(IllegalStateException.class, stream::count);
    }

    @Test
    void persistDetectsPrintDestinationsThatSwallowIoFailures() {
        assertPrintFailure((rows, bytes, chars) -> rows.persist(Object::toString, bytes));
        assertPrintFailure((rows, bytes, chars) -> rows.persist(Object::toString, chars));
        assertPrintFailure((rows, bytes, chars) -> rows.persist((row, writer) -> writer.write("value"), chars));
        assertPrintFailure((rows, bytes, chars) -> rows.persistToCsv(List.of("a", "b"), bytes));
        assertPrintFailure((rows, bytes, chars) -> rows.persistToCsv(List.of("a", "b"), chars));
        assertPrintFailure((rows, bytes, chars) -> rows.persistToJson(bytes));
        assertPrintFailure((rows, bytes, chars) -> rows.persistToJson(chars));
    }

    @Test
    void onEachSaveDetectsPrintFailuresWhenClosing() {
        assertPrintFailure((rows, bytes, chars) -> rows.onEachSave(Object::toString, bytes).count());
        assertPrintFailure((rows, bytes, chars) -> rows.onEachSave(Object::toString, chars).count());
        assertPrintFailure((rows, bytes, chars) -> rows.onEachSave((row, writer) -> writer.write("value"), chars).count());
    }

    private static void assertPrintFailure(Throwables.TriConsumer<Stream<List<Integer>>, PrintStream, PrintWriter, IOException> save) {
        AtomicInteger sourceCloses = new AtomicInteger();
        AtomicInteger destinationCloses = new AtomicInteger();
        Stream<List<Integer>> rows = Stream.just(List.of(1, 2)).onClose(sourceCloses::incrementAndGet);

        try (PrintStream bytes = new PrintStream(failingOutput(new IOException("write"), destinationCloses));
             PrintWriter chars = new PrintWriter(bytes)) {
            assertThrows(UncheckedIOException.class, () -> save.accept(rows, bytes, chars));
            assertEquals(1, sourceCloses.get());
            assertEquals(0, destinationCloses.get());
        }

        assertEquals(1, destinationCloses.get());
    }

    private static OutputStream failingOutput(IOException failure, AtomicInteger closes) {
        return new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw failure;
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
    }
}
