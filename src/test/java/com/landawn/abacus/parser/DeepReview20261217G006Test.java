package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalInt;

public class DeepReview20261217G006Test extends TestBase {

    private final JsonParser parser = ParserFactory.createJsonParser();

    // G006-01: a root JSON null into a boxed or primitive scalar target threw NumberFormatException / IllegalArgumentException.
    @Test
    public void testDeserialize_rootNullLiteralIntoBoxedScalar() {
        assertNull(parser.deserialize("null", Integer.class));
        assertNull(parser.deserialize("null", Long.class));
        assertNull(parser.deserialize("null", Boolean.class));
        assertNull(parser.deserialize("null", BigDecimal.class));
        assertNull(parser.deserialize("null", UUID.class));
        assertNull(parser.parse("null", Integer.class));
        assertNull(parser.deserialize(new StringReader("null"), null, Integer.class));
        assertNull(parser.deserialize("[null]", 1, 5, Integer.class));
        assertNull(N.fromJson("null", Integer.class));
    }

    // G006-01: a primitive or optional root target receives its default, as a null array element does.
    @Test
    public void testDeserialize_rootNullLiteralIntoPrimitiveAndOptional() {
        assertEquals(0, (Integer) parser.deserialize("null", int.class));
        assertEquals(0L, (Long) parser.deserialize("null", long.class));
        assertEquals(Boolean.FALSE, parser.deserialize("null", boolean.class));
        assertEquals(0, (Integer) N.fromJson("null", int.class));
        assertEquals(OptionalInt.empty(), parser.deserialize("null", OptionalInt.class));
        assertEquals(Optional.empty(), parser.deserialize("null", Type.of("Optional<Integer>")));
    }

    // G006-01: only the exact literal is special; other rejected text and handlers that read "null" themselves are unchanged.
    @Test
    public void testDeserialize_rootNullLiteralLeavesOtherTextUnchanged() {
        assertEquals("null", parser.deserialize("null", String.class));
        assertThrows(NumberFormatException.class, () -> parser.deserialize(" null ", Integer.class));
        assertThrows(NumberFormatException.class, () -> parser.deserialize("nul", int.class));
        assertThrows(IllegalArgumentException.class, () -> parser.deserialize("NULL", Boolean.class));
    }

    // An Optional/Nullable root whose element handler reads the text "null" (String) keeps that text; a null element is empty.
    @Test
    public void testDeserialize_rootNullLiteralIntoStringWrapperKeepsText() {
        final Optional<String> optional = parser.deserialize("null", Type.of("Optional<String>"));
        assertEquals(Optional.of("null"), optional);
        assertEquals(Optional.of("null"), parser.deserialize(new StringReader("null"), null, Type.of("Optional<String>")));

        final Nullable<String> nullable = parser.deserialize("null", Type.of("Nullable<String>"));
        assertTrue(nullable.isPresent());
        assertEquals("null", nullable.orElseNull());

        final java.util.Optional<String> jdkOptional = parser.deserialize("null", Type.of("JdkOptional<String>"));
        assertEquals(java.util.Optional.of("null"), jdkOptional);

        final List<Optional<String>> optionalElements = parser.deserialize("[null]", Type.of("List<Optional<String>>"));
        assertEquals(List.of(Optional.empty()), optionalElements);

        final List<Nullable<String>> nullableElements = parser.deserialize("[null]", Type.of("List<Nullable<String>>"));
        assertEquals(1, nullableElements.size());
        assertFalse(nullableElements.get(0).isPresent());

        final List<java.util.Optional<String>> jdkElements = parser.deserialize("[null]", Type.of("List<JdkOptional<String>>"));
        assertEquals(List.of(java.util.Optional.empty()), jdkElements);
    }

    // A Nullable<Date> root holds the null that the Date handler reads from the text; a null element is empty.
    @Test
    public void testDeserialize_rootNullLiteralIntoNullableDateHoldsNull() {
        final Nullable<Date> root = parser.deserialize("null", Type.of("Nullable<Date>"));
        assertTrue(root.isPresent());
        assertNull(root.orElseNull());

        final List<Nullable<Date>> elements = parser.deserialize("[null]", Type.of("List<Nullable<Date>>"));
        assertFalse(elements.get(0).isPresent());

        assertEquals(Optional.empty(), parser.deserialize("null", Type.of("Optional<Date>")));
    }

    // A Nullable root whose element handler rejects the text is empty, like a null element.
    @Test
    public void testDeserialize_rootNullLiteralIntoNullableInteger() {
        final Nullable<Integer> root = parser.deserialize("null", Type.of("Nullable<Integer>"));
        assertFalse(root.isPresent());

        final Nullable<Integer> fromReader = parser.deserialize(new StringReader("null"), null, Type.of("Nullable<Integer>"));
        assertFalse(fromReader.isPresent());

        final List<Nullable<Integer>> elements = parser.deserialize("[null]", Type.of("List<Nullable<Integer>>"));
        assertFalse(elements.get(0).isPresent());

        assertThrows(NumberFormatException.class, () -> parser.deserialize("\"null\"", Type.of("Nullable<Integer>")));
    }

    // char gets its default value, Character reads as null, matching null elements.
    @Test
    public void testDeserialize_rootNullLiteralIntoCharAndCharacter() {
        assertEquals(Character.valueOf((char) 0), parser.deserialize("null", char.class));
        assertEquals(Character.valueOf((char) 0), parser.deserialize(new StringReader("null"), null, char.class));
        assertNull(parser.deserialize("null", Character.class));
        assertNull(parser.deserialize(new StringReader("null"), null, Character.class));

        final List<Character> charElements = parser.deserialize("[null]", Type.of("List<char>"));
        assertEquals(List.of((char) 0), charElements);
        final List<Character> characterElements = parser.deserialize("[null]", Type.of("List<Character>"));
        assertEquals(1, characterElements.size());
        assertNull(characterElements.get(0));

        assertThrows(NumberFormatException.class, () -> parser.deserialize("\"null\"", char.class));
        assertThrows(NumberFormatException.class, () -> parser.deserialize(" null", Character.class));
    }

    // readNullToEmpty does not change a root null: String keeps the text, wrappers and scalars read as without the setting.
    @Test
    public void testDeserialize_rootNullLiteralWithReadNullToEmpty() {
        final JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(true);

        assertEquals("null", parser.deserialize("null", config, String.class));
        assertEquals(Optional.of("null"), parser.deserialize("null", config, Type.of("Optional<String>")));
        final Nullable<String> nullable = parser.deserialize("null", config, Type.of("Nullable<String>"));
        assertEquals("null", nullable.orElseNull());
        assertEquals(Optional.empty(), parser.deserialize("null", config, Type.of("Optional<Integer>")));
        final Nullable<Integer> nullableInteger = parser.deserialize("null", config, Type.of("Nullable<Integer>"));
        assertFalse(nullableInteger.isPresent());
        assertNull(parser.deserialize("null", config, Integer.class));
        assertEquals(0, (Integer) parser.deserialize("null", config, int.class));
        assertEquals(Character.valueOf((char) 0), parser.deserialize("null", config, char.class));
        assertNull(parser.deserialize("null", config, Character.class));
        assertNull(parser.deserialize("null", config, Date.class));
    }
}
