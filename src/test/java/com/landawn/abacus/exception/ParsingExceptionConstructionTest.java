package com.landawn.abacus.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ParsingExceptionConstructionTest {
    @Test
    void constructorsPreserveDefaultTokenAndCauseInitialization() {
        final Exception cause = new Exception("reason");
        for (final ParsingException error : List.of(new ParsingException(), new ParsingException("message"))) {
            assertEquals(-2, error.getErrorToken());
            assertSame(error, error.initCause(cause));
        }

        final ParsingException wrapped = new ParsingException(cause);
        assertEquals(cause.toString(), wrapped.getMessage());
        assertEquals(-2, wrapped.getErrorToken());
        assertSame(cause, wrapped.getCause());
        final ParsingException explicitNull = new ParsingException("message", null);
        assertEquals(-2, explicitNull.getErrorToken());
        assertThrows(IllegalStateException.class, () -> explicitNull.initCause(cause));
    }

    @Test
    void explicitTokensSurviveSerialization() throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new ParsingException("eof", -1));
            out.writeObject(new ParsingException("position", 0, new IllegalArgumentException("bad input")));
        }

        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(-1, ((ParsingException) in.readObject()).getErrorToken());
            final ParsingException error = (ParsingException) in.readObject();
            assertEquals(0, error.getErrorToken());
            assertEquals("bad input", error.getCause().getMessage());
        }
    }
}
