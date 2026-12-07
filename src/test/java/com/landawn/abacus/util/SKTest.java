package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class SKTest extends TestBase {

    @Test
    public void testControlAndSpecialCharConstants() {
        assertEquals((char) 0, SK.CHAR_ZERO);
        assertEquals('\n', SK.CHAR_LF);
        assertEquals('\r', SK.CHAR_CR);
    }

    @Test
    public void testAllUnderscoreCharConstantsMatchCorrespondingStringConstants() throws Exception {
        final Map<String, Character> charConstants = new HashMap<>();
        final Map<String, String> stringConstants = new HashMap<>();

        for (final Field field : SK.class.getDeclaredFields()) {
            final int mods = field.getModifiers();
            if (!Modifier.isPublic(mods) || !Modifier.isStatic(mods) || !Modifier.isFinal(mods)) {
                continue;
            }
            if (field.getType() == char.class && field.getName().startsWith("_")) {
                charConstants.put(field.getName().substring(1), field.getChar(null));
            } else if (field.getType() == String.class) {
                final String value = (String) field.get(null);
                assertNotNull(value, field.getName());
                stringConstants.put(field.getName(), value);
            }
        }

        assertTrue(charConstants.size() >= 30);
        for (final Map.Entry<String, Character> entry : charConstants.entrySet()) {
            final String name = entry.getKey();
            assertTrue(stringConstants.containsKey(name), "Missing String pair for _" + name);
            assertEquals(String.valueOf(entry.getValue()), stringConstants.get(name), "Mismatch for " + name);
        }
    }

    @Test
    public void testCompoundDelimiterAndSqlConstants() {
        assertEquals(", ", SK.COMMA_SPACE);
        assertEquals(": ", SK.COLON_SPACE);
        assertEquals("; ", SK.SEMICOLON_SPACE);
        assertEquals(" '", SK.SPACE_SINGLE_QUOTE);
        assertEquals("' ", SK.SINGLE_QUOTE_SPACE);
        assertEquals(" \"", SK.SPACE_DOUBLE_QUOTE);
        assertEquals("\" ", SK.DOUBLE_QUOTE_SPACE);
        assertEquals(" (", SK.SPACE_PARENTHESIS_L);
        assertEquals(") ", SK.PARENTHESIS_R_SPACE);
        assertEquals("||", SK.DOUBLE_PIPE);
        assertEquals("!=", SK.NOT_EQUAL);
        assertEquals("<>", SK.NOT_EQUAL_ANSI);
        assertEquals(">=", SK.GREATER_THAN_OR_EQUAL);
        assertEquals("<=", SK.LESS_THAN_OR_EQUAL);
        assertEquals("&&", SK.AND_OP);
        assertEquals("||", SK.OR_OP);
        assertEquals("SELECT * FROM users", SK.SELECT + SK.SPACE + SK.ASTERISK + SK.SPACE + SK.FROM + SK.SPACE + "users");
        assertEquals("count(*)", SK.COUNT_ALL);
    }
}
