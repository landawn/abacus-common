package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.StringReader;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.u;

@Tag("unit")
class JsonOptionalNumberTest {
    @Test
    void primitiveOptionalsUseOriginalDigitsAfterFloatHint() {
        final String input = "16777217f,1.99999999,0.5000000298023224,9007199254740993d";
        for (int size = 0; size <= input.length(); size++) {
            try (JsonReader reader = size == 0 ? JsonStringReader.parse(input, new char[0])
                    : JsonStreamReader.parse(new StringReader(input), new char[size], new char[0])) {
                reader.nextToken(Type.of(Float.class));
                assertEquals(u.OptionalDouble.of(16777217), reader.readValue(Type.of(u.OptionalDouble.class)));
                assertEquals(java.util.OptionalDouble.of(16777217), reader.readValue(Type.of(java.util.OptionalDouble.class)));
                assertEquals(u.OptionalInt.of(16777217), reader.readValue(Type.of(u.OptionalInt.class)));
                reader.nextToken(Type.of(Float.class));
                assertEquals(u.OptionalByte.of((byte) 1), reader.readValue(Type.of(u.OptionalByte.class)));
                assertEquals(u.OptionalShort.of((short) 1), reader.readValue(Type.of(u.OptionalShort.class)));
                assertEquals(java.util.OptionalInt.of(1), reader.readValue(Type.of(java.util.OptionalInt.class)));
                reader.nextToken(Type.of(Double.class));
                assertEquals(u.OptionalFloat.of(Float.parseFloat("0.5000000298023224")), reader.readValue(Type.of(u.OptionalFloat.class)));
                reader.nextToken(Type.of(Double.class));
                assertEquals(u.OptionalLong.of(9007199254740993L), reader.readValue(Type.of(u.OptionalLong.class)));
                assertEquals(java.util.OptionalLong.of(9007199254740993L), reader.readValue(Type.of(java.util.OptionalLong.class)));
                assertThrows(ArithmeticException.class, () -> reader.readValue(Type.of(u.OptionalInt.class)));
            }
        }
    }

    @Test
    void parserKeepsPrimitiveAndGenericOptionalValuesConsistent() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String json = "[1.99999999f,16777217f,null]";
        final Type<List<java.util.OptionalDouble>> doubles = Type.of("List<JdkOptionalDouble>");
        final Type<List<u.OptionalInt>> ints = Type.of("List<OptionalInt>");
        assertEquals(List.of(java.util.OptionalDouble.of(1.99999999), java.util.OptionalDouble.of(16777217), java.util.OptionalDouble.empty()),
                parser.deserialize(json, doubles));
        assertEquals(List.of(u.OptionalInt.of(1), u.OptionalInt.of(16777217), u.OptionalInt.empty()), parser.deserialize(new StringReader(json), ints));
        assertThrows(NumberFormatException.class, () -> parser.deserialize("[\"1.5\"]", ints));
    }

    @Test
    void genericWrapperDistinguishesNullFromQuotedText() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String large = "x".repeat(100_000);
        final String json = "[null,\"null\",\"" + large + "\"]";
        final Type<List<Optional<String>>> strings = Type.of("List<JdkOptional<String>>");
        final List<Optional<String>> expected = List.of(Optional.empty(), Optional.of("null"), Optional.of(large));
        assertEquals(expected, parser.deserialize(json, strings));
        assertEquals(expected, parser.deserialize(new StringReader(json), strings));
    }
}
