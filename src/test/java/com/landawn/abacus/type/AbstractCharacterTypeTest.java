package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.MutableChar;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalChar;

public class AbstractCharacterTypeTest extends TestBase {
    private Type<Character> type;
    private CharacterWriter characterWriter;

    @Mock
    private ResultSet resultSet;

    @Mock
    private PreparedStatement preparedStatement;

    @Mock
    private CallableStatement callableStatement;

    @Mock
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        MockitoAnnotations.openMocks(this);
        type = createType(Character.class);
        characterWriter = createCharacterWriter();
    }

    @Test
    public void testStringOf_Character() {
        assertEquals("a", type.stringOf('a'));
        assertEquals("A", type.stringOf('A'));
        assertEquals("1", type.stringOf('1'));
        assertEquals(" ", type.stringOf(' '));
        assertEquals("\n", type.stringOf('\n'));
    }

    @Test
    public void testValueOf_String_NumericCode() {
        assertEquals('A', type.valueOf("65"));
        assertEquals('a', type.valueOf("97"));
        assertEquals('0', type.valueOf("48"));
    }

    @Test
    public void testValueOf_CharArray_NumericCode() {
        char[] cbuf = "65".toCharArray();
        assertEquals('A', type.valueOf(cbuf, 0, 2));

        cbuf = "97".toCharArray();
        assertEquals('a', type.valueOf(cbuf, 0, 2));
    }

    @Test
    public void testValueOf_CharArray_WithOffset() {
        char[] cbuf = "abcde".toCharArray();
        assertEquals('c', type.valueOf(cbuf, 2, 1));

        cbuf = "xx65yy".toCharArray();
        assertEquals('A', type.valueOf(cbuf, 2, 2));
    }

    @Test
    public void testValueOf_String_Null() {
        Character result = type.valueOf((String) null);
        assertNull(result);
    }

    @Test
    public void testValueOf_String_Empty() {
        Character result = type.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOf_String_SingleChar() {
        assertEquals('a', type.valueOf("a"));
        assertEquals('Z', type.valueOf("Z"));
        assertEquals('9', type.valueOf("9"));
        assertEquals(' ', type.valueOf(" "));
        assertEquals('\n', type.valueOf("10"));
    }

    @Test
    public void testValueOf_String_InvalidNumericCode() {
        assertThrows(NumberFormatException.class, () -> type.valueOf("abc"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("-1"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("65536"));
    }

    @Test
    public void testValueOf_CharArray_Null() {
        Character result = type.valueOf(null, 0, 0);
        assertNull(result);
    }

    @Test
    public void testValueOf_CharArray_Empty() {
        char[] cbuf = new char[0];
        Character result = type.valueOf(cbuf, 0, 0);
        assertNull(result);
    }

    @Test
    public void testValueOf_CharArray_SingleChar() {
        char[] cbuf = { 'x' };
        assertEquals('x', type.valueOf(cbuf, 0, 1));
    }

    @Test
    public void testGet_ResultSet_ByIndex_NonNull() throws SQLException {
        when(resultSet.getString(1)).thenReturn("X");
        assertEquals('X', type.get(resultSet, 1));
        verify(resultSet).getString(1);
    }

    @Test
    public void testGet_ResultSet_ByIndex_Null() throws SQLException {
        when(resultSet.getString(1)).thenReturn(null);
        assertEquals(null, type.get(resultSet, 1));
        verify(resultSet).getString(1);
    }

    @Test
    public void testGet_ResultSet_ByLabel_NonNull() throws SQLException {
        when(resultSet.getString("char_col")).thenReturn("Y");
        assertEquals('Y', type.get(resultSet, "char_col"));
        verify(resultSet).getString("char_col");
    }

    @Test
    public void testGet_ResultSet_ByLabel_Null() throws SQLException {
        when(resultSet.getString("char_col")).thenReturn(null);
        assertEquals(null, type.get(resultSet, "char_col"));
        verify(resultSet).getString("char_col");
    }

    @Test
    public void testSet_PreparedStatement_Null() throws SQLException {
        type.set(preparedStatement, 1, null);
        verify(preparedStatement).setNull(1, Types.VARCHAR);
    }

    @Test
    public void testSet_PreparedStatement_Character() throws SQLException {
        type.set(preparedStatement, 1, 'A');
        verify(preparedStatement).setString(1, "A");
    }

    @Test
    public void testSet_CallableStatement_Null() throws SQLException {
        type.set(callableStatement, "param", null);
        verify(callableStatement).setNull("param", Types.VARCHAR);
    }

    @Test
    public void testSet_CallableStatement_Character() throws SQLException {
        type.set(callableStatement, "param", 'B');
        verify(callableStatement).setString("param", "B");
    }

    @Test
    public void testAppendTo_Character() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, 'Z');
        assertEquals("Z", sb.toString());
    }

    @Test
    public void testSerializeTo_Character_NoQuotation() throws IOException {
        assertDoesNotThrow(() -> {
            type.serializeTo(characterWriter, 'A', null);
        });
    }

    @Test
    public void testSerializeTo_Character_NoQuotation_WithConfig() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.getCharQuotation()).thenReturn((char) 0);
            type.serializeTo(characterWriter, 'A', config);
        });
    }

    @Test
    public void testSerializeTo_Character_WithDoubleQuotes() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.getCharQuotation()).thenReturn('"');
            type.serializeTo(characterWriter, 'A', config);
        });
    }

    @Test
    public void testSerializeTo_Character_WithSingleQuotes() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.getCharQuotation()).thenReturn('\'');
            type.serializeTo(characterWriter, 'A', config);
        });
    }

    @Test
    public void testSerializeTo_SingleQuote_WithSingleQuoteQuotation() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.getCharQuotation()).thenReturn('\'');
            type.serializeTo(characterWriter, '\'', config);
        });
    }

    // T4-05: valueOf(char[]) parsed a multi-char region with parseInt(char[]) (type suffix tolerated, ASCII digits
    // only) while valueOf(String) used parseChar (Integer.parseInt): "1L" gave U+0001 from JSON and NFE from XML,
    // and Arabic-Indic digits the reverse. Both overloads now share the parseChar grammar.
    @Test
    public void reviewFixes20260906_charArray_sharesStringGrammar_malformedRejectedOnBothPaths() {
        for (String s : new String[] { "1L", "1d", "65L", "0x41", " 1", "1 ", "12x", "abc", "😀" }) {
            char[] cbuf = s.toCharArray();
            assertThrows(NumberFormatException.class, () -> type.valueOf(s), s);
            assertThrows(NumberFormatException.class, () -> type.valueOf(cbuf, 0, cbuf.length), s);
        }
    }

    @Test
    public void reviewFixes20260906_charArray_sharesStringGrammar_values() {
        // Arabic-Indic digits U+0666 U+0665 spell 65; Integer.parseInt accepts them, so both paths now yield 'A'
        String arabicIndic65 = "٦٥";
        assertEquals(Character.valueOf('A'), type.valueOf(arabicIndic65));
        assertEquals(Character.valueOf('A'), type.valueOf(arabicIndic65.toCharArray(), 0, 2));
        assertEquals(Character.valueOf('A'), type.valueOf("+65"));
        assertEquals(Character.valueOf('A'), type.valueOf("+65".toCharArray(), 0, 3));
        assertEquals(Character.valueOf('￿'), type.valueOf("65535".toCharArray(), 0, 5));
        assertEquals(Character.valueOf('\n'), type.valueOf("10".toCharArray(), 0, 2));
        assertEquals(Character.valueOf('A'), type.valueOf("xx65yy".toCharArray(), 2, 2));
        assertEquals(Character.valueOf('c'), type.valueOf("abcde".toCharArray(), 2, 1));
        assertEquals(Character.valueOf(' '), type.valueOf(" ".toCharArray(), 0, 1));
        assertNull(type.valueOf((char[]) null, 0, 0));
        assertNull(type.valueOf(new char[0], 0, 0));
    }

    @Test
    public void reviewFixes20260906_charArray_outOfRange_isIllegalArgumentOnBothPaths() {
        for (String s : new String[] { "-1", "65536", "1234567890" }) {
            char[] cbuf = s.toCharArray();
            assertThrows(IllegalArgumentException.class, () -> type.valueOf(s), s);
            assertThrows(IllegalArgumentException.class, () -> type.valueOf(cbuf, 0, cbuf.length), s);
        }
    }

    public static class CharBean {
        private char c;

        public char getC() {
            return c;
        }

        public void setC(final char c) {
            this.c = c;
        }
    }

    @Test
    public void reviewFixes20260906_jsonAndXmlAgree() {
        assertThrows(NumberFormatException.class, () -> ParserFactory.createJsonParser().deserialize("{\"c\": \"1L\"}", CharBean.class));
        assertThrows(NumberFormatException.class, () -> ParserFactory.createXmlParser().deserialize("<charBean><c>1L</c></charBean>", CharBean.class));

        assertEquals('A', ParserFactory.createJsonParser().deserialize("{\"c\": \"٦٥\"}", CharBean.class).getC());
        assertEquals('A', ParserFactory.createXmlParser().deserialize("<charBean><c>٦٥</c></charBean>", CharBean.class).getC());
        assertEquals('A', ParserFactory.createJsonParser().deserialize("{\"c\": \"65\"}", CharBean.class).getC());
        assertEquals('A', ParserFactory.createJsonParser().deserialize("{\"c\": \"A\"}", CharBean.class).getC());
    }

    @Test
    public void testValueOf_Object_NullCharacterStringAndOther() {
        final Type<Character> primitiveCharType = createType(char.class);

        assertNull(type.valueOf((Object) null));
        assertEquals(Character.valueOf((char) 0), primitiveCharType.valueOf((Object) null));

        assertEquals(Character.valueOf('Z'), type.valueOf((Object) Character.valueOf('Z')));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) "A"));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) "65"));
        assertNull(type.valueOf((Object) ""));
        assertEquals(Character.valueOf((char) 0), primitiveCharType.valueOf((Object) ""));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) "abc"));

        // Non-Number objects fall through to super.valueOf(obj) via their string form
        assertEquals(Character.valueOf('X'), type.valueOf((Object) new StringBuilder("X")));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new StringBuilder("65")));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) new StringBuilder("not-a-char")));
    }

    @Test
    public void characterCodeIsTakenFromTheSampleThatPassedValidation() {
        for (final Class<Character> target : java.util.List.of(char.class, Character.class)) {
            for (final double next : new double[] { 99.75, Double.NaN }) {
                final AtomicInteger reads = new AtomicInteger();
                final Number changing = new DoubleAdder() {
                    @Override
                    public double doubleValue() {
                        return reads.getAndIncrement() == 0 ? 65 : next;
                    }
                };

                assertEquals('A', Type.of(target).valueOf(changing));
                assertEquals(1, reads.get());
                reads.set(0);
                assertEquals('A', N.convert(changing, target));
                assertEquals(1, reads.get());
            }
        }
    }

    @Test
    public void invalidFloatingSampleCannotBeReplacedByASecondTextRead() {
        for (final double invalid : new double[] { 65.5, Double.NaN, Double.POSITIVE_INFINITY }) {
            final AtomicInteger renderings = new AtomicInteger();
            final Number changing = new DoubleAdder() {
                @Override
                public double doubleValue() {
                    return invalid;
                }

                @Override
                public String toString() {
                    renderings.incrementAndGet();
                    return "65";
                }
            };

            assertThrows(NumberFormatException.class, () -> type.valueOf(changing));
            assertThrows(NumberFormatException.class, () -> Type.of(MutableChar.class).valueOf(changing));
            assertThrows(NumberFormatException.class, () -> Type.of(OptionalChar.class).valueOf(changing));
            assertEquals(0, renderings.get());
        }
    }

    @Test
    public void fractionalDecimalDiagnosticsDoNotRenderTheWholeNumber() {
        final BigDecimal decimal = new BigDecimal(BigInteger.ONE.shiftLeft(40_000).add(BigInteger.ONE), 1);
        final NumberFormatException failure = assertThrows(NumberFormatException.class, () -> type.valueOf(decimal));
        org.junit.jupiter.api.Assertions.assertTrue(failure.getMessage().length() < 256);
        assertEquals('A', type.valueOf(new BigDecimal(BigInteger.valueOf(65).multiply(BigInteger.TEN.pow(200)), 200)));
    }

    @Test
    public void wrappedCharacterSlicesUseTheIntegerGrammarAndPreserveTheOneDigitRule() {
        final MutableCharType mutable = new MutableCharType();
        assertNull(mutable.valueOf(null, 0, 1));
        assertNull(mutable.valueOf(new char[1], 1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> mutable.valueOf(new char[1], 2, 0));

        for (final String token : new String[] { "5", "05", "٦٥", "+６８", "-000", "0".repeat(100) + "65", "65535" }) {
            final char[] slice = ("x" + token + "x").toCharArray();
            final char expected = type.valueOf(token);
            assertEquals(expected, type.valueOf(slice, 1, token.length()));
            assertEquals(expected, Type.of(MutableChar.class).valueOf(slice, 1, token.length()).value());
            assertEquals(expected, Type.of(OptionalChar.class).valueOf(slice, 1, token.length()).get());
        }
        for (final String token : new String[] { "0x42", "12L", "77 ", "2147483648", "999999999999999999999" }) {
            final char[] slice = token.toCharArray();
            assertThrows(NumberFormatException.class, () -> type.valueOf(slice, 0, slice.length));
            assertThrows(NumberFormatException.class, () -> Type.of(MutableChar.class).valueOf(slice, 0, slice.length));
            assertThrows(NumberFormatException.class, () -> Type.of(OptionalChar.class).valueOf(slice, 0, slice.length));
        }
    }

    @Test
    public void missingCharacterWriterIsRejectedBeforeReadingQuotation() {
        assertThrows(NullPointerException.class, () -> type.serializeTo(null, 'q', config));
        assertThrows(NullPointerException.class, () -> Type.of(MutableChar.class).serializeTo(null, MutableChar.of('q'), config));
        assertThrows(NullPointerException.class, () -> Type.of(OptionalChar.class).serializeTo(null, OptionalChar.of('q'), config));
        verifyNoInteractions(config);
    }

    @Test
    public void testValueOf_Object_IntegralNumbers() {
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) Byte.valueOf((byte) 0)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Byte.valueOf((byte) 65)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Short.valueOf((short) 65)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Integer.valueOf(65)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) Integer.valueOf(65535)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Long.valueOf(65L)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) Long.valueOf(65535L)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new AtomicInteger(65)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) new AtomicInteger(65535)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new AtomicLong(65L)));
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) new AtomicLong(0L)));

        // Out-of-range integral numbers (< 0 or > 65535)
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Byte.valueOf((byte) -1)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Short.valueOf((short) -1)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Integer.valueOf(-1)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Integer.valueOf(65536)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Long.valueOf(-1L)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Long.valueOf(65536L)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new AtomicInteger(-1)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new AtomicInteger(65536)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new AtomicLong(-1L)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new AtomicLong(65536L)));
    }

    @Test
    public void testValueOf_Object_BigInteger() {
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) BigInteger.ZERO));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) BigInteger.valueOf(65)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) BigInteger.valueOf(65535)));

        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.valueOf(-1)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.valueOf(65536)));
        // bitLength() >= 64 guard
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.ONE.shiftLeft(64)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.ONE.shiftLeft(100)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.ONE.shiftLeft(64).negate()));
    }

    @Test
    public void testValueOf_Object_BigDecimal() {
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) BigDecimal.ZERO));
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) new BigDecimal("0.000")));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new BigDecimal("65")));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new BigDecimal("65.000")));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new BigDecimal("6.5E+1")));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) new BigDecimal("65535.0")));

        // Out of char range and longValueExact overflow
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new BigDecimal("-1")));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new BigDecimal("65536")));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new BigDecimal("1E100")));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) new BigDecimal("-1E100")));

        // Non-integral fractional BigDecimal falls through to string parsing -> NumberFormatException
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) new BigDecimal("65.5")));
    }

    @Test
    public void testValueOf_Object_FloatDoubleAndCustomNumber() {
        // Integral Float/Double in range
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) Float.valueOf(0.0f)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Float.valueOf(65.0f)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) Float.valueOf(65535.0f)));
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) Double.valueOf(0.0d)));
        assertEquals(Character.valueOf((char) 0), type.valueOf((Object) Double.valueOf(-0.0d)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Double.valueOf(65.0d)));
        assertEquals(Character.valueOf(Character.MAX_VALUE), type.valueOf((Object) Double.valueOf(65535.0d)));

        // Integral Float/Double out of char range
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Float.valueOf(-1.0f)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Float.valueOf(65536.0f)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Double.valueOf(-1.0d)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Double.valueOf(65536.0d)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Double.valueOf(1e30d)));

        // Non-integral, NaN, Infinity -> falls through to super.valueOf(obj) -> NumberFormatException
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.valueOf(65.5f)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.valueOf(65.5d)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.NaN));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.POSITIVE_INFINITY));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.NEGATIVE_INFINITY));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.NaN));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.POSITIVE_INFINITY));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.NEGATIVE_INFINITY));

        // Custom Number subclass (integral in-range, integral out-of-range, non-integral)
        final Number customIntegral = new Number() {
            @Override
            public int intValue() {
                return 66;
            }

            @Override
            public long longValue() {
                return 66L;
            }

            @Override
            public float floatValue() {
                return 66.0f;
            }

            @Override
            public double doubleValue() {
                return 66.0d;
            }
        };
        assertEquals(Character.valueOf('B'), type.valueOf((Object) customIntegral));

        final Number customOutOfRange = new Number() {
            @Override
            public int intValue() {
                return 70000;
            }

            @Override
            public long longValue() {
                return 70000L;
            }

            @Override
            public float floatValue() {
                return 70000.0f;
            }

            @Override
            public double doubleValue() {
                return 70000.0d;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) customOutOfRange));

        final Number customFractional = new Number() {
            @Override
            public int intValue() {
                return 66;
            }

            @Override
            public long longValue() {
                return 66L;
            }

            @Override
            public float floatValue() {
                return 66.5f;
            }

            @Override
            public double doubleValue() {
                return 66.5d;
            }

            @Override
            public String toString() {
                return "66.5";
            }
        };
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) customFractional));
    }

    @Test
    public void testValueOf_Object_LongRangeBoundaries() {
        // In-range integral values convert to char.
        assertEquals(Character.valueOf('A'), type.valueOf((Object) BigInteger.valueOf(65)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) new BigDecimal("65.00")));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Double.valueOf(65.0d)));
        assertEquals(Character.valueOf('A'), type.valueOf((Object) Float.valueOf(65.0f)));

        // Integral values within long range but outside [0, 65535] throw IllegalArgumentException.
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.valueOf(Long.MIN_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigInteger.valueOf(Long.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigDecimal.valueOf(Long.MIN_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) BigDecimal.valueOf(Long.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Double.valueOf(-0x1p63)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) Float.valueOf(-0x1p63f)));

        // Integral values outside long range fall through to textual parsing -> NumberFormatException.
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) new BigDecimal("9223372036854775808")));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) new BigDecimal("-9223372036854775809")));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.valueOf(0x1p63)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.valueOf(-0x1p64)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.valueOf(0x1p63f)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.valueOf(-0x1p64f)));

        // Non-finite and fractional floating/decimal values also fall through -> NumberFormatException.
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.NaN));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Double.POSITIVE_INFINITY));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) Float.NEGATIVE_INFINITY));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) new BigDecimal("65.5")));

        // Mutable integral wrappers and concurrent accumulators
        assertEquals(Character.valueOf('A'), type.valueOf((Object) com.landawn.abacus.util.MutableByte.of((byte) 65)));
        assertEquals(Character.valueOf('B'), type.valueOf((Object) com.landawn.abacus.util.MutableShort.of((short) 66)));
        assertEquals(Character.valueOf('C'), type.valueOf((Object) com.landawn.abacus.util.MutableInt.of(67)));
        assertEquals(Character.valueOf('D'), type.valueOf((Object) com.landawn.abacus.util.MutableLong.of(68L)));
        final java.util.concurrent.atomic.LongAdder adder = new java.util.concurrent.atomic.LongAdder();
        adder.add(69L);
        assertEquals(Character.valueOf('E'), type.valueOf((Object) adder));
        final java.util.concurrent.atomic.LongAccumulator acc = new java.util.concurrent.atomic.LongAccumulator(Long::sum, 70L);
        assertEquals(Character.valueOf('F'), type.valueOf((Object) acc));

        // Out-of-long-range MutableDouble / MutableFloat and wide BigInteger (> 192 bits) bounded message
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(0x1p63)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) com.landawn.abacus.util.MutableFloat.of(0x1p63f)));
        final BigInteger wideBigInt = BigInteger.ONE.shiftLeft(500);
        final NumberFormatException wideEx = assertThrows(NumberFormatException.class, () -> type.valueOf((Object) wideBigInt));
        org.junit.jupiter.api.Assertions.assertTrue(wideEx.getMessage() != null && wideEx.getMessage().length() < 200);
    }
}
