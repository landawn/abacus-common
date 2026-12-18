package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;

@Tag("unit")
class JsonReaderProgressTest {
    @Test
    void lateIntegerTargetTruncatesOriginalDecimalBeforeRounding() {
        final String input = "1.99999999f,-1.99999999F,+127.9999999f,16777217.25";
        for (int size = 0; size <= 10; size++) {
            try (JsonReader reader = size == 0 ? JsonStringReader.parse(input, new char[0])
                    : JsonStreamReader.parse(new StringReader(input), new char[size], new char[0])) {
                for (final int expected : new int[] { 1, -1, 127, 16777217 }) {
                    reader.nextToken(Type.of(Float.class));
                    assertEquals(Integer.valueOf(expected), reader.readValue(Type.of(Integer.class)));
                    assertEquals(java.math.BigInteger.valueOf(expected), reader.readValue(Type.of(java.math.BigInteger.class)));
                    if (expected == 127) {
                        assertEquals(Byte.valueOf((byte) 127), reader.readValue(Type.of(Byte.class)));
                    }
                }
            }
        }
    }

    @Test
    void everyBufferBoundaryPreservesMixedTokenState() {
        final String input = "  falseName, t\\u0072ue, null, \"A\\u20ac\\nB\", \\u0041, +123.450d";
        for (int size = 0; size <= input.length(); size++) {
            try (JsonReader reader = size == 0 ? JsonStringReader.parse(input, new char[0])
                    : JsonStreamReader.parse(new StringReader(input), new char[size], new char[0])) {
                assertEquals(JsonReader.COMMA, reader.nextToken());
                assertEquals("falseName", reader.getText());
                assertEquals(JsonReader.COMMA, reader.nextToken());
                assertEquals(Boolean.TRUE, reader.readValue(Type.of(Object.class)));
                assertEquals(JsonReader.COMMA, reader.nextToken());
                assertEquals("null", reader.getText());
                assertEquals(JsonReader.START_DOUBLE_QUOTE, reader.nextToken());
                assertEquals(JsonReader.END_DOUBLE_QUOTE, reader.nextToken());
                assertEquals("A\u20ac\nB", reader.getText());
                assertEquals(JsonReader.COMMA, reader.nextToken());
                assertEquals(JsonReader.COMMA, reader.nextToken());
                assertEquals("A", reader.getText());
                assertEquals(JsonReader.EOF, reader.nextToken());
                assertEquals("+123.450d", reader.getText());
                assertEquals(new java.math.BigDecimal("123.450"), reader.readValue(Type.of(java.math.BigDecimal.class)));
                assertEquals(JsonReader.EOF, reader.nextToken());
                assertFalse(reader.hasText());
            }
        }
    }

    @Test
    void scalarRootsKeepSplitCharactersAndRetryTransientStalls() {
        final JsonParser parser = ParserFactory.createJsonParser();
        for (final int size : new int[] { 5, 16383, 16384, 16385, 40000 }) {
            final String text = "x".repeat(size - 2) + "\uD83D\uDE00";
            final Reader source = new StringReader(text) {
                private int calls;

                @Override
                public int read(final char[] buffer, final int offset, final int length) throws IOException {
                    // Split the scalar across short reads and stall once after the first prefix.
                    return ++calls == 2 ? 0 : super.read(buffer, offset, Math.min(length, calls == 1 ? 4 : 31));
                }
            };
            assertEquals(text, parser.deserialize(source, String.class));
        }
    }

    @Test
    void jsonRejectsImpossibleCountsBeforeUsingItsBuffers() {
        final JsonParser parser = ParserFactory.createJsonParser();
        for (final boolean stall : new boolean[] { false, true }) {
            assertThrows(UncheckedIOException.class, () -> parser.deserialize(overreportingReader(stall, false), String.class));
            assertThrows(UncheckedIOException.class, () -> parser.deserialize(overreportingReader(stall, true), String.class));
            assertThrows(UncheckedIOException.class, () -> parser.deserialize(overreportingReader(stall, false), List.class));
            try (JsonReader reader = JsonStreamReader.parse(overreportingReader(stall, false), new char[8], new char[0])) {
                assertThrows(UncheckedIOException.class, () -> reader.nextToken());
            }
        }
    }

    private static Reader overreportingReader(final boolean stall, final boolean prefix) {
        return new StringReader("") {
            private int calls = prefix ? -1 : 0;

            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                final int step = calls++;
                if (step < 0) {
                    buffer[offset] = 'x';
                    return 1;
                }
                if (step == 0 && stall) {
                    return 0;
                }
                return step == (stall ? 1 : 0) ? length + 1 : -1;
            }
        };
    }

    @Test
    void stalledReaderCannotSilentlyTruncateADocumentOrScalar() {
        final JsonParser parser = ParserFactory.createJsonParser();
        assertThrows(ParsingException.class, () -> parser.deserialize(stalledAfter("[1]"), List.class));
        assertThrows(ParsingException.class, () -> parser.deserialize(stalledAfter("123"), Integer.class));
        assertThrows(ParsingException.class, () -> parser.deserialize(stalledAfter("abc"), String.class));
    }

    private static Reader stalledAfter(final String prefix) {
        return new Reader() {
            private int calls;

            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                if (++calls == 1) {
                    prefix.getChars(0, prefix.length(), buffer, offset);
                    return prefix.length();
                } else if (calls <= 3) {
                    return 0;
                }
                throw new AssertionError("Reader was polled after two consecutive stalls");
            }

            @Override
            public void close() {
            }
        };
    }

    @Test
    void sharedTokenAndInputArrayDoesNotCorruptSplitTokens() {
        for (int size = 1; size <= 8; size++) {
            final char[] shared = new char[size];
            final JsonReader reader = JsonStreamReader.parse(new StringReader("\"abc\\ndefgh\",1234567]"), shared, shared);
            assertEquals(JsonReader.START_DOUBLE_QUOTE, reader.nextToken());
            assertEquals(JsonReader.END_DOUBLE_QUOTE, reader.nextToken());
            assertEquals("abc\ndefgh", reader.getText());
            assertEquals(JsonReader.COMMA, reader.nextToken());
            assertEquals(JsonReader.END_BRACKET, reader.nextToken());
            assertEquals("1234567", reader.getText());
        }
    }

    @Test
    void splitNumbersKeepTheirTypeAndPrecision() {
        final String input = "1,123L,0.125f,3d,0.12345678912345678,1.5e-12,-0.0,9223372036854775807]";
        final List<Number> expected = List.of(1, 123L, 0.125f, 3d, 0.12345678912345678, 1.5e-12, -0.0, Long.MAX_VALUE);
        for (int size = 0; size <= 8; size++) {
            final JsonReader reader = size == 0 ? JsonStringReader.parse(input, new char[0])
                    : JsonStreamReader.parse(new StringReader(input), new char[size], new char[0]);
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(i == expected.size() - 1 ? JsonReader.END_BRACKET : JsonReader.COMMA, reader.nextToken());
                assertEquals(expected.get(i), reader.readValue(Type.of(Object.class)));
            }
        }
    }

    @Test
    void readerIsNeverPolledAgainAfterEof() {
        final Reader source = new Reader() {
            private int reads;

            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                if (++reads == 1) {
                    buffer[offset] = '1';
                    return 1;
                } else if (reads == 2) {
                    return -1;
                }
                throw new AssertionError("Read after EOF");
            }

            @Override
            public void close() {
            }
        };
        final JsonReader reader = JsonStreamReader.parse(source, new char[1], new char[0]);
        assertEquals(JsonReader.EOF, reader.nextToken());
        assertEquals("1", reader.getText());
        assertEquals(JsonReader.EOF, reader.nextToken());
        assertFalse(reader.hasText());
    }
}
