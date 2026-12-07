package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.GenericArrayType;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;

import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Timed;

@Tag("unit")
class TypeCorePrimitiveArrayTemporalReviewTest extends TestBase {

    public static class SelfReferentialValue {
        private SelfReferentialValue self;

        public SelfReferentialValue() {
            this.self = this;
        }

        public SelfReferentialValue(final SelfReferentialValue self) {
            this.self = self;
        }

        public SelfReferentialValue getSelf() {
            return self;
        }
    }

    public static final class CustomRegisteredToken {
        final String code;

        CustomRegisteredToken(final String code) {
            this.code = code;
        }
    }

    public static class GenericArrayFieldHolder<T> {
        public GenericArrayFieldHolder<String>[] array;
    }

    @Test
    void abstractTypeHexParsingTypeTypeAndSingleValueTypeEdgeCases() {
        final char[] posHex = "0x00000001F".toCharArray();
        final char[] negHex = "-0x00000001F".toCharArray();
        assertEquals(31, Type.of(Integer.class).valueOf(posHex, 0, posHex.length));
        assertEquals(-31, Type.of(Integer.class).valueOf(negHex, 0, negHex.length));
        assertEquals(31L, Type.of(Long.class).valueOf(posHex, 0, posHex.length));
        assertEquals(-31L, Type.of(Long.class).valueOf(negHex, 0, negHex.length));

        final Type<SelfReferentialValue> selfType = Type.of(SelfReferentialValue.class);
        assertNotNull(selfType);

        assertSame(Locale.US, Type.of(Locale.class).valueOf((Object) Locale.US));
        assertEquals(42, Type.of(Object.class).valueOf((Object) 42));
        assertEquals(Type.of(Reader.class), Type.of("java.io.Reader"));
        assertEquals("Reader", Type.of("java.io.Reader").name());

        final Type<?> md5Password = Type.of("Password(MD5)");
        final TypeType typeType = (TypeType) Type.of(Type.class);
        assertSame(md5Password, typeType.valueOf((Object) md5Password));
        assertEquals("List<String>", Type.of(Object.class).stringOf(Type.ofList(String.class)));
        assertEquals("Type<String>", Type.of("Type<java.lang.String>").name());

        TypeFactory.registerType(CustomRegisteredToken.class, x -> x == null ? null : x.code, s -> s == null ? null : new CustomRegisteredToken(s));
        final Type<CustomRegisteredToken> tokenType = Type.of(CustomRegisteredToken.class);
        assertNull(tokenType.stringOf(null));
        assertNull(tokenType.valueOf((String) null));
        assertEquals("tok-1", tokenType.stringOf(new CustomRegisteredToken("tok-1")));
        assertEquals("tok-1", tokenType.valueOf("tok-1").code);
    }

    @Test
    void characterAndFloatTypesHandleSingleDigitNumbersXmlQuotesSubarrayBoundsAndNullWriter() throws IOException {
        final Type<Character> charType = Type.of(Character.class);
        assertEquals(Character.valueOf((char) 5), charType.valueOf((Object) Integer.valueOf(5)));
        assertThrows(IndexOutOfBoundsException.class, () -> charType.valueOf(new char[0], 0, 5));

        final StringWriter sw = new StringWriter();
        final BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter(sw);
        try {
            charType.serializeTo(xmlWriter, '\'', new XmlSerConfig().setCharQuotation('\''));
            xmlWriter.flush();
        } finally {
            Objectory.recycle(xmlWriter);
        }
        assertFalse(sw.toString().contains("\\'"), sw.toString());

        assertThrows(NullPointerException.class, () -> Type.of(Float.class).serializeTo(null, 1.5f, null));
    }

    @Test
    void arrayAndPrimitiveListTypesHandleNonJsonWritersMalformedQuotesGenericArraysAndStreams() throws Exception {
        final StringWriter xmlSw = new StringWriter();
        final BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter(xmlSw);
        try {
            Type.of(Character[].class).serializeTo(xmlWriter, new Character[] { '\'', 'a' }, new XmlSerConfig().setCharQuotation('\''));
            Type.of(char[].class).serializeTo(xmlWriter, new char[] { '\'', 'b' }, new XmlSerConfig().setCharQuotation('\''));
            Type.of(CharList.class).serializeTo(xmlWriter, CharList.of('\'', 'c'), new XmlSerConfig().setCharQuotation('\''));
            Type.of(String[].class).serializeTo(xmlWriter, new String[] { "a<b" }, new XmlSerConfig());
            Type.of(Long[].class).serializeTo(xmlWriter, new Long[] { 123L }, new XmlSerConfig().setWriteLongAsString(true));
            Type.of(long[].class).serializeTo(xmlWriter, new long[] { 456L }, new XmlSerConfig().setWriteLongAsString(true));
            xmlWriter.flush();
        } finally {
            Objectory.recycle(xmlWriter);
        }
        assertTrue(xmlSw.toString().contains("&apos;\\&apos;&apos;"), xmlSw.toString());
        assertTrue(xmlSw.toString().contains("&lt;"), xmlSw.toString());
        assertTrue(xmlSw.toString().contains("[123]"), xmlSw.toString());
        assertTrue(xmlSw.toString().contains("[456]"), xmlSw.toString());

        final StringWriter csvSw = new StringWriter();
        final BufferedCsvWriter csvWriter = Objectory.createBufferedCsvWriter(csvSw);
        try {
            Type.of(String[].class).serializeTo(csvWriter, new String[] { "x\"y" }, new JsonSerConfig());
            csvWriter.flush();
        } finally {
            Objectory.recycle(csvWriter);
        }
        assertTrue(csvSw.toString().contains("\"\""), csvSw.toString());

        assertThrows(RuntimeException.class, () -> Type.of(Character[].class).valueOf("['\\']"));
        assertThrows(RuntimeException.class, () -> Type.of(Character[].class).valueOf("[''']"));
        assertThrows(RuntimeException.class, () -> Type.of(char[].class).valueOf("['\\']"));
        assertThrows(RuntimeException.class, () -> Type.of(char[].class).valueOf("[''']"));

        assertFalse(Type.of(String[].class).isParameterizedType());
        assertFalse(Type.of(int[].class).isParameterizedType());
        assertFalse(Type.of(CharList.class).isParameterizedType());

        final java.lang.reflect.Type genericArr = GenericArrayFieldHolder.class.getField("array").getGenericType();
        assertInstanceOf(GenericArrayType.class, Type.of(genericArr).reflectType());

        final ByteList bytesFromStream = Type.of(ByteList.class).valueOf((Object) new ByteArrayInputStream(new byte[] { 7, 8, 9 }));
        assertArrayEquals(new byte[] { 7, 8, 9 }, bytesFromStream.toArray());

        final CharList charsFromReader = Type.of(CharList.class).valueOf((Object) new StringReader("xyz"));
        assertArrayEquals(new char[] { 'x', 'y', 'z' }, charsFromReader.toArray());
    }

    @Test
    void temporalTypesHandleZonedDateTimeXmlGregorianCalendarTimedAndDurations() throws Exception {
        final ZonedDateTime zdt = ZonedDateTime.parse("2023-10-15T10:30:45+02:00[Europe/Paris]");
        final OffsetDateTime odt = Type.of(OffsetDateTime.class).valueOf((Object) zdt);
        assertEquals(zdt.toOffsetDateTime(), odt);
        assertEquals(ZoneOffset.ofHours(2), odt.getOffset());

        final Type<XMLGregorianCalendar> xgcType = Type.of(XMLGregorianCalendar.class);
        assertFalse(xgcType.isCsvQuoteRequired());
        final XMLGregorianCalendar epochXgc = xgcType.valueOf((Object) Long.valueOf(0L));
        assertNotNull(epochXgc);
        assertEquals(0L, epochXgc.toGregorianCalendar().getTimeInMillis());

        final Timestamp ts = new Timestamp(1_700_000_000_000L);
        ts.setNanos(123_456_789);
        final XMLGregorianCalendar tsXgc = xgcType.valueOf((Object) ts);
        assertEquals(new java.math.BigDecimal("0.123456789"), tsXgc.getFractionalSecond());

        final XMLGregorianCalendar localOnly = DatatypeFactory.newInstance().newXMLGregorianCalendarDate(2024, 5, 19, DatatypeConstants.FIELD_UNDEFINED);
        final XMLGregorianCalendar roundTrippedLocal = xgcType.valueOf((Object) localOnly);
        assertEquals(DatatypeConstants.FIELD_UNDEFINED, roundTrippedLocal.getTimezone());

        final Type<Timed<byte[]>> timedBytesType = Type.of("Timed<Base64Encoded>");
        final Timed<byte[]> timed = Timed.of(new byte[] { 1, 2, 3 }, 999L);
        final String timedStr = timedBytesType.stringOf(timed);
        assertTrue(timedStr.contains("AQID"), timedStr);
        final Timed<byte[]> restoredTimed = timedBytesType.valueOf(timedStr);
        assertEquals(999L, restoredTimed.timestamp());
        assertArrayEquals(new byte[] { 1, 2, 3 }, restoredTimed.value());

        assertEquals(Duration.ofSeconds(5), Type.of(Duration.class).valueOf((Object) java.time.Duration.ofSeconds(5)));
        assertThrows(NumberFormatException.class, () -> Type.of(java.time.Duration.class).valueOf("1p"));
    }
}
