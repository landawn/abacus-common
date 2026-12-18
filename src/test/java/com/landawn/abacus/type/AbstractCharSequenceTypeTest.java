package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.Objectory;

public class AbstractCharSequenceTypeTest extends TestBase {
    private Type<String> type;

    @BeforeEach
    public void setUp() {
        type = createType(String.class);
    }

    @Test
    public void testIsCharSequence() {
        assertTrue(type.isCharSequence());
    }

    @Test
    public void testIsCharSequence_DifferentImplementations() {
        Type<StringBuilder> stringBuilderType = createType(StringBuilder.class);
        assertTrue(stringBuilderType.isCharSequence());

        Type<StringBuffer> stringBufferType = createType(StringBuffer.class);

        assertTrue(stringBufferType.isCharSequence());
    }

    @Test
    public void testConstructor() {
        Type<String> stringType = createType(String.class);

        assertNotNull(stringType);
        assertTrue(stringType.isCharSequence());
    }

    @Test
    void customCharacterSequenceUsesItsOwnRenderingAndNullPolicy() throws IOException {
        final Type<CharSequence> custom = new AbstractCharSequenceType<>("RenderedText") {
            @Override
            public Class<CharSequence> javaType() {
                return CharSequence.class;
            }

            @Override
            public String stringOf(final CharSequence text) {
                return text.isEmpty() ? null : "prefix-" + text;
            }

            @Override
            public CharSequence valueOf(final String text) {
                return text;
            }
        };
        assertTrue(custom.isCharSequence());
        assertFalse(custom.isComparable());

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            final JsonSerConfig options = JsonSerConfig.create().setWriteNullStringAsEmpty(true);
            custom.serializeTo(writer, new StringBuilder("a\"b"), options);
            custom.serializeTo(writer, "", options);
            custom.serializeTo(writer, null, options);
            assertEquals("\"prefix-a\\\"b\"null\"\"", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }
}
