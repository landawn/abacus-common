package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.SAXNotSupportedException;
import org.xml.sax.XMLReader;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Review 2026-11-26 owner decisions: Strings.concat with a null toString() rolled back to r148 ("" contribution), the
 * unused AbstractXmlParser.narrowedArgument removed, Stream.repeat toArray/toList limited to MAX_ARRAY_SIZE, and a pooled
 * SAX parser whose handler property cannot be cleared is retired (B17e).
 */
public class ReviewFixes20261126hOwnerTest extends TestBase {

    private static final Object NULL_TO_STRING = new Object() {
        @Override
        public String toString() {
            return null;
        }
    };

    // ---------------------------------------------------------------- Strings.concat rollback

    @Test
    public void testConcatNullToStringContributesEmpty() {
        final Object bad = NULL_TO_STRING;
        assertEquals("x", Strings.concat(bad, "x")); // r149..r153: "nullx"
        assertEquals("", Strings.concat(bad, bad));
        assertEquals("ab", Strings.concat("a", bad, "b"));
        assertEquals("abc", Strings.concat(bad, "a", "b", "c"));
        assertEquals("abcd", Strings.concat("a", bad, "b", "c", "d"));
        assertEquals("abcde", Strings.concat("a", "b", bad, "c", "d", "e"));
        assertEquals("abcdef", Strings.concat("a", "b", "c", bad, "d", "e", "f"));
        assertEquals("abcdefg", Strings.concat("a", "b", "c", "d", bad, "e", "f", "g"));
        assertEquals("abcdefgh", Strings.concat("a", "b", "c", "d", "e", bad, "f", "g", "h"));

        // unchanged: a null argument is rendered "null", values via N.toString
        assertEquals("nullx", Strings.concat((Object) null, "x"));
        assertEquals("nullnull", Strings.concat((Object) null, (Object) null));
        assertEquals("Hello123", Strings.concat("Hello", 123));
        assertEquals("[1, 2]x", Strings.concat(List.of(1, 2), "x"));

        // join keeps rendering a null toString() as "null"
        assertEquals("null", Strings.join(new Object[] { bad }));
    }

    // ---------------------------------------------------------------- AbstractXmlParser.narrowedArgument

    @Test
    public void testNarrowedArgumentRemoved() throws Exception {
        final Class<?> cls = Class.forName("com.landawn.abacus.parser.AbstractXmlParser");
        assertFalse(Arrays.stream(cls.getDeclaredMethods()).anyMatch(m -> m.getName().equals("narrowedArgument")));
    }

    // ---------------------------------------------------------------- Stream.repeat limit

    @Test
    public void testRepeatToArrayAndToListRejectMoreThanMaxArraySize() {
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE - 7L).toList()); // r153: OutOfMemoryError
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE).toArray(String[]::new));
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE - 7L).toArray());
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE + 1L).toList());

        assertEquals(Arrays.asList("x", "x", "x"), Stream.repeat("x", 3).toList());
        assertEquals(3, Stream.repeat("x", 3).toArray(String[]::new).length);
        assertEquals(0, Stream.repeat("x", 0).toList().size());
    }

    // ---------------------------------------------------------------- XmlUtil (B17e)

    private static XMLReader reader(final Exception onSet, final Object current, final Exception onGet) {
        return (XMLReader) Proxy.newProxyInstance(XMLReader.class.getClassLoader(), new Class<?>[] { XMLReader.class }, (proxy, method, args) -> {
            switch (method.getName()) {
                case "setProperty":
                    if (onSet != null) {
                        throw onSet;
                    }
                    return null;
                case "getProperty":
                    if (onGet != null) {
                        throw onGet;
                    }
                    return current;
                default:
                    return null;
            }
        });
    }

    private static void clear(final XMLReader reader) throws Throwable {
        final Class<?> cls = Class.forName("com.landawn.abacus.util.XmlUtil$CachedSAXParser");
        final Method m = cls.getDeclaredMethod("clearOptionalReaderProperty", XMLReader.class, String.class);
        m.setAccessible(true);

        try {
            m.invoke(null, reader, "http://xml.org/sax/properties/lexical-handler");
        } catch (final InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    public void testUnclearableHandlerPropertyRetiresTheParser() throws Throwable {
        final SAXNotSupportedException notSupported = new SAXNotSupportedException("null not supported");

        // still set -> IllegalStateException (r153: ignored, the parser was pooled with the old handler)
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> clear(reader(notSupported, new Object(), null)));
        assertSame(notSupported, e.getCause());

        // value cannot be read -> treated as still set
        assertThrows(IllegalStateException.class, () -> clear(reader(notSupported, null, new SAXNotSupportedException("no get"))));

        // nothing set -> no failure
        clear(reader(notSupported, null, null));

        // property not recognized at all -> nothing can have been set
        clear(reader(new SAXNotRecognizedException("unknown"), new Object(), null));

        // the normal path
        clear(reader(null, null, null));
    }
}
