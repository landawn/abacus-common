package com.landawn.abacus.util;

import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.sql.rowset.serial.SerialBlob;
import javax.sql.rowset.serial.SerialClob;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.type.HolderType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;

public class CommonUtilConvertTest extends CommonUtilTestSupport {

    @Test
    public void structuralConversionKeepsTheOriginalWrapperUntilExplicitValueConversion() {
        final java.util.Optional<String> optional = java.util.Optional.of("17");
        final List<?> list = List.of(optional);
        final List<?> result = N.convert(list, Type.of("List<java.util.Optional<Long>>"));
        assertNotSame(list, result);
        assertSame(optional, result.getFirst());
        assertEquals(java.util.Optional.of(17L), Type.of("java.util.Optional<Long>").valueOf(optional));

        final Holder<String> holder = Holder.of("42");
        final Map<?, ?> map = N.convert(Map.of("key", holder), Type.of("Map<String, Holder<Long>>"));
        assertSame(holder, map.get("key"));
        assertEquals(Holder.of(42L), Type.of("Holder<Long>").valueOf(holder));
    }

    @Test
    public void multisetConversionsNormalizeElementsAndKeepCountMaps() {
        final Type<Multiset<Integer>> target = new TypeReference<Multiset<Integer>>() {
        }.type();
        final Multiset<String> source = new Multiset<>();
        source.add("07", 2);
        source.add("7", 3);
        source.add(null, 4);

        final Multiset<Integer> result = N.convert(source, target);
        assertEquals(5, result.count(7));
        assertEquals(4, result.count(null));
        assertEquals(2, result.countOfDistinctElements());
        assertEquals(2, source.count("07"));
        assertSame(source, N.convert(source, Multiset.class));

        assertEquals(2, N.convert(Arrays.asList("7", "7", null), target).count(7));
        assertEquals(2, N.convert(new String[] { "07", "7" }, target).count(7));
        assertEquals(2, N.convert(new int[] { 7, 0, 7 }, target).count(7));
        assertEquals(3, N.convert(Map.of("7", 3), target).count(7));
        assertEquals(3, N.convert("{\"7\":3}", target).count(7));
        assertEquals(0, N.convert("{\"7\":null,\"8\":0}", target).size());
        assertThrows(IllegalArgumentException.class, () -> N.convert(Map.of("7", -1), target));

        final Type<List<Multiset<Integer>>> nested = new TypeReference<List<Multiset<Integer>>>() {
        }.type();
        assertEquals(5, N.convert(List.of(source), nested).getFirst().count(7));
    }

    @Test
    public void convertingSetsAndMultisetsKeepsLargeRunsCompact() {
        final Collection<String> source = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "7"));
        final Type<Multiset<Integer>> counts = new TypeReference<Multiset<Integer>>() {
        }.type();
        assertEquals(Set.of("7"), N.convert(source, Set.class));
        assertEquals(Set.of("7"), N.convert(source, HashSet.class));
        assertEquals(Set.of(7L), N.convert(source, new TypeReference<ImmutableSet<Long>>() {
        }.type()));
        assertEquals(Integer.MAX_VALUE, N.convert(source, counts).count(7));
        assertEquals(Integer.MAX_VALUE, N.convert(Collections.nCopies(Integer.MAX_VALUE, ""), counts).count(null));

        final Multiset<String> values = new Multiset<>();
        values.add("7", Integer.MAX_VALUE);
        values.add("07", 1);
        assertEquals(Set.of(7), N.convert(values, new TypeReference<Set<Integer>>() {
        }.type()));
        assertThrows(IllegalArgumentException.class, () -> N.convert(values, counts));

        final Type<Multiset<DayOfWeek>> days = new TypeReference<Multiset<DayOfWeek>>() {
        }.type();
        final Multiset<DayOfWeek> week = N.convert(Map.of("MONDAY", Integer.MAX_VALUE), days);
        assertEquals(Integer.MAX_VALUE, week.count(DayOfWeek.MONDAY));
        assertEquals(EnumSet.of(DayOfWeek.MONDAY), N.convert(week, new TypeReference<EnumSet<DayOfWeek>>() {
        }.type()));
    }

    @Test
    public void compactConversionsRespectCustomHandlers() {
        final Type<?> counts = new TypeReference<Multiset<Integer>>() {
        }.type();
        final Multiset<Integer> supplied = new Multiset<>();
        supplied.add(42);
        final Type<?> customCounts = (Type<?>) Proxy.newProxyInstance(Type.class.getClassLoader(), new Class<?>[] { Type.class },
                (proxy, method, args) -> "valueOf".equals(method.getName()) ? supplied : method.invoke(counts, args));
        assertSame(supplied, N.convert(List.of(7, 7), customCounts));

        final int[] calls = { 0 };
        final Type<?> integer = Type.of(Integer.class);
        final Type<?> varying = (Type<?>) Proxy.newProxyInstance(Type.class.getClassLoader(), new Class<?>[] { Type.class },
                (proxy, method, args) -> "valueOf".equals(method.getName()) ? ++calls[0] : method.invoke(integer, args));
        final Type<?> set = new TypeReference<Set<Integer>>() {
        }.type();
        final Type<?> customElements = (Type<?>) Proxy.newProxyInstance(Type.class.getClassLoader(), new Class<?>[] { Type.class },
                (proxy, method, args) -> "elementType".equals(method.getName()) ? varying : method.invoke(set, args));
        assertEquals(Set.of(1, 2, 3), N.convert(Collections.nCopies(3, "7"), customElements));
        assertEquals(3, calls[0]);
    }

    private enum Status {
        GOOD;

        private static int calls;

        @JsonXmlValue
        public String value() {
            return "7";
        }

        @JsonXmlCreator
        public static Status parse(final String value) {
            return ++calls == 1 ? null : GOOD;
        }
    }

    @Test
    public void compactConversionsCallEnumCreatorForEveryOccurrenceEvenAfterNull() {
        final List<String> source = Collections.nCopies(3, "7");

        Status.calls = 0;
        final Set<Status> statuses = N.convert(source, new TypeReference<Set<Status>>() {
        }.type());
        assertEquals(3, Status.calls);
        assertEquals(new LinkedHashSet<>(Arrays.asList(null, Status.GOOD)), statuses);

        Status.calls = 0;
        final Multiset<Status> counts = N.convert(source, new TypeReference<Multiset<Status>>() {
        }.type());
        assertEquals(3, Status.calls);
        assertEquals(1, counts.count(null));
        assertEquals(2, counts.count(Status.GOOD));
    }

    private static final class Tag {
        static final Tag GOOD = new Tag();
        static int calls;

        @JsonXmlValue
        public String value() {
            return "7";
        }

        @JsonXmlCreator
        public static Tag parse(final String value) {
            return ++calls == 1 ? null : GOOD;
        }
    }

    @Test
    public void compactConversionsCallNonEnumCreatorForEveryOccurrenceEvenAfterNull() {
        final Type<Set<Tag>> setType = new TypeReference<Set<Tag>>() {
        }.type();
        final Type<Multiset<Tag>> multisetType = new TypeReference<Multiset<Tag>>() {
        }.type();

        for (final Collection<String> source : List.of(Collections.nCopies(3, "7"), Multiset.of("7", "7", "7"))) {
            Tag.calls = 0;
            final Set<Tag> tags = N.convert(source, setType);
            assertEquals(3, Tag.calls);
            assertEquals(new LinkedHashSet<>(Arrays.asList(null, Tag.GOOD)), tags);

            Tag.calls = 0;
            final Multiset<Tag> counts = N.convert(source, multisetType);
            assertEquals(3, Tag.calls);
            assertEquals(1, counts.count(null));
            assertEquals(2, counts.count(Tag.GOOD));
        }
    }

    @Test
    public void copyOnWriteTargetsPreserveConvertedOrderAndMultiplicity() {
        final Type<CopyOnWriteArrayList<Integer>> target = new TypeReference<CopyOnWriteArrayList<Integer>>() {
        }.type();
        assertEquals(Arrays.asList(1, 2, null, 1), N.convert(Arrays.asList("1", "2", null, "1"), target));
        assertEquals(List.of(1, 2, 1), N.convert(new long[] { 1, 2, 1 }, target));
    }

    @Test
    public void streamCleanupTerminatesOnARecursiveHolderAndLeavesAContainedSourceOpen() throws IOException {
        final Holder<Object> inner = Holder.of(null);
        final Holder<Object> outer = Holder.of(inner);
        final Type<Holder<Object>> handler = new HolderType<Object>("Object") {
            @Override
            public Holder<Object> valueOf(final Object source) {
                if (inner.value() == null) {
                    IOUtil.readAllToString((Reader) source);
                    inner.setValue(java.util.Optional.of(inner));
                }
                return outer;
            }
        };

        final Reader consumed = new StringReader("consumed");
        try {
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> assertSame(outer, N.convert(consumed, handler)));
            assertThrows(IOException.class, consumed::read);
        } finally {
            inner.setValue(null);
        }

        try (Reader retained = new StringReader("retained")) {
            inner.setValue(java.util.Optional.of(Holder.of(retained)));
            assertSame(outer, N.convert(retained, handler));
            assertEquals('r', retained.read());
        }
    }

    @Test
    public void cyclicTargetDescriptorsFailBeforeConsumingAnInput() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> N.convert("value", cyclicTarget(String.class)));
        assertThrows(IllegalArgumentException.class, () -> N.convert(new Object[0], cyclicTarget(Object[].class)));
        try (Reader reader = new StringReader("abc")) {
            assertThrows(IllegalArgumentException.class, () -> N.convert(reader, cyclicTarget(Holder.class)));
            assertEquals('a', reader.read());
        }
    }

    private static Type<?> cyclicTarget(final Class<?> cls) {
        final Type<?> delegate = Type.of(cls);
        final Type<?>[] pair = new Type<?>[2];
        final int[] visits = { 0 };
        for (int i = 0; i < pair.length; i++) {
            final int other = 1 - i;
            pair[i] = (Type<?>) Proxy.newProxyInstance(Type.class.getClassLoader(), new Class<?>[] { Type.class }, (proxy, method, args) -> {
                // Bound a broken traversal so this regression cannot hang the test runner.
                if (++visits[0] > 100) {
                    throw new AssertionError("Did not stop at the cyclic descriptor");
                }
                return switch (method.getName()) {
                    case "parameterTypes" -> List.of(pair[other]);
                    case "elementType" -> cls == String.class ? null : pair[other];
                    default -> method.invoke(delegate, args);
                };
            });
        }
        return pair[0];
    }

    @Test
    public void parseErrorsPrecedeStreamAndLobCleanupFailures() {
        final IllegalStateException closeFailure = new IllegalStateException("close");
        final Reader reader = new StringReader("invalid") {
            @Override
            public void close() {
                throw closeFailure;
            }
        };
        final IllegalArgumentException parseFailure = assertThrows(IllegalArgumentException.class, () -> N.convert(reader, Boolean.class));
        assertSame(closeFailure, parseFailure.getSuppressed()[0]);
        for (final Class<?> type : List.of(Boolean.class, Integer.class)) {
            final Clob clob = (Clob) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Clob.class },
                    (proxy, method, args) -> switch (method.getName()) {
                        case "length" -> 7L;
                        case "getSubString" -> "invalid";
                        case "free" -> throw new SQLException("free");
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> N.convert(clob, type));
            assertEquals("free", error.getSuppressed()[0].getCause().getMessage());
        }
    }

    @Test
    public void invalidBlobLengthsDoNotReachTheDriverReadMethod() {
        for (final long length : new long[] { -1, Integer.MAX_VALUE }) {
            final Blob blob = (Blob) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Blob.class },
                    (proxy, method, args) -> switch (method.getName()) {
                        case "length" -> length;
                        case "free" -> throw new SQLException("free");
                        default -> throw new AssertionError(method.getName());
                    });
            final RuntimeException error = assertThrows(RuntimeException.class, () -> N.convert(blob, byte[].class));
            assertTrue(length < 0 ? error instanceof UncheckedSQLException : error instanceof IllegalArgumentException);
            assertEquals("free", error.getSuppressed()[0].getCause().getMessage());
        }
    }

    @Test
    public void convertedCollectionsUseTheActualIteratorLength() {
        for (final int reported : new int[] { 1, 3 }) {
            final Collection<String> values = new java.util.AbstractCollection<>() {
                @Override
                public int size() {
                    return reported;
                }

                @Override
                public java.util.Iterator<String> iterator() {
                    return List.of("1", "2").iterator();
                }
            };
            assertEquals(List.of("1", "2"), N.convert(values, ArrayList.class));
            assertThrows(java.util.ConcurrentModificationException.class, () -> N.convert(values, int[].class));
        }
    }

    // convert

    @Test
    public void testConvert() {
        String result = CommonUtil.convert(123, String.class);
        assertEquals("123", result);
    }

    // G124-01 neighbours (unchanged): ordinary array targets.
    @Test
    public void testConvert_arrayTargetsWithElementType_unchanged() {
        final byte[] bytes = { 1, 2 };
        assertSame(bytes, CommonUtil.convert(bytes, TypeFactory.getType(byte[].class)));
        final int[] ints = { 1, 2 };
        assertSame(ints, CommonUtil.convert(ints, TypeFactory.getType(int[].class)));
        final String[] strings = { "a", "b" };
        assertSame(strings, CommonUtil.convert(strings, TypeFactory.getType(String[].class)));

        assertArrayEquals(new int[] { 1, 2 }, CommonUtil.convert(List.of(1L, 2L), TypeFactory.getType(int[].class)));
        assertArrayEquals(new String[] { "1", "b" }, CommonUtil.convert(new Object[] { 1, "b" }, TypeFactory.getType(String[].class)));
        final List<?>[] lists = CommonUtil.convert(new Object[] { List.of("1") }, TypeFactory.<List<?>[]> getType("List<Integer>[]"));
        assertEquals(List.of(1), lists[0]);
    }

    @Test
    public void testConvert_Basic() {
        assertEquals(0, CommonUtil.convert(null, int.class));
        assertEquals(null, CommonUtil.convert(null, Integer.class));
        assertEquals(null, CommonUtil.convert(null, String.class));

        assertEquals(Integer.valueOf(123), CommonUtil.convert("123", Integer.class));
        assertEquals(Long.valueOf(123L), CommonUtil.convert("123", Long.class));
        assertEquals(Double.valueOf(3.14), CommonUtil.convert("3.14", Double.class));
        assertEquals(Boolean.TRUE, CommonUtil.convert("true", Boolean.class));

        assertEquals(Integer.valueOf(123), CommonUtil.convert(123L, Integer.class));
        assertEquals(Long.valueOf(123L), CommonUtil.convert(123, Long.class));
        assertEquals(Float.valueOf(3.14f), CommonUtil.convert(3.14d, Float.class));
        assertEquals(Double.valueOf(3.14d), CommonUtil.convert(3.14f, Double.class));

        assertEquals(true, CommonUtil.convert(1, boolean.class));
        assertEquals(false, CommonUtil.convert(0, boolean.class));
        // Only an Integer, Short or Byte 1, 0 or -1 is a boolean value; a Long is rejected whatever its value
        // (code review 2026-10-05).
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(1L, Boolean.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(5, Boolean.class));

        assertEquals(Character.valueOf('A'), CommonUtil.convert(65, Character.class));
        assertEquals(Integer.valueOf(65), CommonUtil.convert('A', Integer.class));
    }

    // G124-01: Bytes as the element/value type of a container (each element went through the null element-type check)
    @Test
    public void testConvert_bytesHandlerAsContainerElementType() {
        final List<byte[]> list = CommonUtil.convert(List.of("AQID"), TypeFactory.<List<byte[]>> getType("List<Bytes>"));
        assertEquals(1, list.size());
        assertArrayEquals(new byte[] { 1, 2, 3 }, list.get(0));

        final byte[][] arrays = CommonUtil.convert(new String[] { "AQID" }, TypeFactory.<byte[][]> getType("Bytes[]"));
        assertArrayEquals(new byte[] { 1, 2, 3 }, arrays[0]);

        final Map<String, byte[]> map = CommonUtil.convert(Map.of("k", "AQID"), TypeFactory.<Map<String, byte[]>> getType("Map<String, Bytes>"));
        assertArrayEquals(new byte[] { 1, 2, 3 }, map.get("k"));
    }

    // G124-01: a container source is converted element by element to the array's component class, the same as for byte[].
    @Test
    public void testConvert_bytesHandlerWithoutElementType_containerSource() {
        final Type<byte[]> plain = TypeFactory.getType(byte[].class);

        for (final String typeName : new String[] { "Bytes", "Base64Encoded" }) {
            final Type<byte[]> type = TypeFactory.getType(typeName);

            for (final Object source : new Object[] { new int[] { 1, 2 }, new Byte[] { 1, 2 }, List.of(1, 2), new String[] { "1", "2" } }) {
                assertArrayEquals(new byte[] { 1, 2 }, CommonUtil.convert(source, type), typeName);
                assertArrayEquals(CommonUtil.convert(source, plain), CommonUtil.convert(source, type), typeName);
            }
        }
    }

    // G124-01: handlers with a byte[] javaType but no element type (Bytes, Base64Encoded) threw NullPointerException from the
    // container-constraint check: a byte[] is returned as is and text is Base64-decoded.
    @Test
    public void testConvert_bytesHandlerWithoutElementType_instanceAndText() throws SQLException {
        for (final String typeName : new String[] { "Bytes", "Base64Encoded" }) {
            final Type<byte[]> type = TypeFactory.getType(typeName);
            final byte[] bytes = { 1, 2, 3 };

            assertSame(bytes, CommonUtil.convert(bytes, type), typeName);
            assertArrayEquals(bytes, CommonUtil.convert("AQID", type), typeName);
            assertArrayEquals(bytes, CommonUtil.convert(new ByteArrayInputStream(bytes), type), typeName);
            assertArrayEquals(bytes, CommonUtil.convert(new SerialBlob(bytes), type), typeName);
        }
    }

    @Test
    public void testConvert_ClobToCharArray_uncovered() {
        StubClob clob = new StubClob("abc");
        char[] result = CommonUtil.convert(clob, char[].class);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
        assertTrue(clob.freed, "clob should be freed after conversion");
    }

    @Test
    public void testConvert_ClobToString_uncovered() {
        StubClob clob = new StubClob("hello world");
        String result = CommonUtil.convert(clob, String.class);
        assertEquals("hello world", result);
        assertTrue(clob.freed, "clob should be freed after conversion");
    }

    @Test
    public void testConvert_ClosesInputStreamForNumberTarget() {
        for (final Class<?> target : new Class<?>[] { Integer.class, Long.class, Double.class }) {
            final ClosingProbeStream stream = new ClosingProbeStream("42".getBytes());
            assertEquals(42, ((Number) CommonUtil.convert(stream, target)).intValue());
            assertTrue(stream.closed, "source drained by a " + target.getSimpleName() + " conversion must be closed");
        }
    }

    /** Same contract for a {@code char}/{@code Character} target, which also drains the source. */
    @Test
    public void testConvert_ClosesReaderForCharacterTarget() {
        final ClosingProbeReader reader = new ClosingProbeReader("x");
        assertEquals(Character.valueOf('x'), CommonUtil.convert(reader, Character.class));
        assertTrue(reader.closed);

        final ClosingProbeStream stream = new ClosingProbeStream("x".getBytes());
        assertEquals(Character.valueOf('x'), CommonUtil.convert(stream, Character.class));
        assertTrue(stream.closed);
    }

    /**
     * A stream source drained by a numeric conversion must be closed, exactly as for a {@code String} target.
     *
     * <p>The number branch returned straight out of {@code targetType.valueOf(srcObj)}, jumping over the closing
     * block at the end of {@code convert}, so the source was read to EOF and then left open.</p>
     */
    @Test
    public void testConvert_ClosesReaderForNumberTarget() {
        final ClosingProbeReader forString = new ClosingProbeReader("42");
        assertEquals("42", CommonUtil.convert(forString, String.class));
        assertTrue(forString.closed);

        for (final Class<?> target : new Class<?>[] { Integer.class, Long.class, Short.class, Double.class, Float.class }) {
            final ClosingProbeReader reader = new ClosingProbeReader("42");
            assertEquals(42, ((Number) CommonUtil.convert(reader, target)).intValue());
            assertTrue(reader.closed, "source drained by a " + target.getSimpleName() + " conversion must be closed");
        }
    }

    /**
     * A conversion failure must still close a drained source, and must surface as the conversion error rather
     * than anything thrown while closing.
     */
    @Test
    public void testConvert_ClosesReaderForNumberTarget_ConversionFails() {
        final ClosingProbeReader reader = new ClosingProbeReader("not-a-number");

        assertThrows(RuntimeException.class, () -> CommonUtil.convert(reader, Integer.class));
        assertTrue(reader.closed);
    }

    @Test
    public void testConvert_Collections() {
        List<String> strList = Arrays.asList("1", "2", "3");
        List<String> convertedList = CommonUtil.convert(strList, List.class);
        assertEquals(strList, convertedList);

        Set<String> strSet = new HashSet<>(Arrays.asList("1", "2", "3"));
        Set<String> convertedSet = CommonUtil.convert(strSet, Set.class);
        assertEquals(strSet, convertedSet);

        String[] strArray = { "1", "2", "3" };
        Collection<String> collection = CommonUtil.convert(strArray, Collection.class);
        assertEquals(3, collection.size());
        assertTrue(collection.contains("1"));
        assertTrue(collection.contains("2"));
        assertTrue(collection.contains("3"));

        List<String> list = Arrays.asList("1", "2", "3");
        String[] array = CommonUtil.convert(list, String[].class);
        assertArrayEquals(new String[] { "1", "2", "3" }, array);
    }

    @Test
    public void testConvert_CollectionToCollection_CopyPath_uncovered() {
        List<Integer> src = Arrays.asList(1, 2, 3, 2);
        @SuppressWarnings("unchecked")
        Set<Integer> result = CommonUtil.convert(src, (Class<Set<Integer>>) (Class<?>) LinkedHashSet.class);
        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result instanceof LinkedHashSet);
    }

    @Test
    public void testConvert_Dates() {
        long timestamp = 1000000L;
        assertEquals(new java.util.Date(timestamp), CommonUtil.convert(timestamp, java.util.Date.class));
        assertEquals(new java.sql.Timestamp(timestamp), CommonUtil.convert(timestamp, java.sql.Timestamp.class));
        assertEquals(new java.sql.Date(timestamp), CommonUtil.convert(timestamp, java.sql.Date.class));
        assertEquals(new java.sql.Time(timestamp), CommonUtil.convert(timestamp, java.sql.Time.class));

        java.util.Date date = new java.util.Date(timestamp);
        assertEquals(Long.valueOf(timestamp), CommonUtil.convert(date, Long.class));
    }

    @Test
    public void testConvert_GenericCollectionMapAndArrayTargets() {
        final Type<List> listType = TypeFactory.getType(List.class);
        final List<String> list = CommonUtil.convert(new String[] { "a", "b" }, listType);
        assertEquals(Arrays.asList("a", "b"), list);

        final Map<String, Integer> sourceMap = new LinkedHashMap<>();
        sourceMap.put("one", 1);
        sourceMap.put("two", 2);
        final Type<Map> mapType = TypeFactory.getType(Map.class);
        final Map<String, Integer> convertedMap = CommonUtil.convert(sourceMap, mapType);
        assertEquals(sourceMap, convertedMap);

        final String[] array = CommonUtil.convert(Arrays.asList("x", "y"), String[].class);
        assertArrayEquals(new String[] { "x", "y" }, array);
    }

    @Test
    public void testConvert_characterUsesTheTypeHandlersRangeCheckAtExtremeDecimalScales() {
        final BigDecimal huge = new BigDecimal(BigInteger.TEN, Integer.MIN_VALUE);
        final BigDecimal tiny = new BigDecimal(BigInteger.TEN, Integer.MAX_VALUE);

        for (final BigDecimal invalid : List.of(huge, huge.negate(), tiny)) {
            assertThrows(NumberFormatException.class, () -> CommonUtil.convert(invalid, char.class));
            assertThrows(NumberFormatException.class, () -> CommonUtil.convert(invalid, Character.class));
            assertThrows(NumberFormatException.class, () -> CommonUtil.convert(invalid, N.typeOf(Character.class)));
        }

        assertEquals(Character.valueOf('\0'), CommonUtil.convert(new BigDecimal(BigInteger.ZERO, Integer.MIN_VALUE), Character.class));
    }

    // Integral values just outside the long range raise NumberFormatException.
    @Test
    public void testConvert_integralNumberAtLongRangeEdgesToChar() {
        // inside the long range: IAE with the exact long value (Character target too)
        final Object[] inside = { Math.nextDown(0x1p63), -0x1p63f, Math.nextDown(0x1p63f), new BigDecimal("-9223372036854775808.000"),
                new BigDecimal(Long.MAX_VALUE), BigInteger.valueOf(Long.MIN_VALUE) };
        for (final Object value : inside) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(value, Character.class), value.toString());
            assertTrue(e.getMessage().startsWith("Integer value out of char range: "), e.getMessage());
        }

        // outside the long range, fractional or non-finite: NumberFormatException
        final Object[] outside = { Math.nextDown(-0x1p63), 0x1p63f, 1e19, new BigDecimal("9223372036854775808"), new BigDecimal("1E+19"),
                BigInteger.ONE.shiftLeft(63), 65.5, Double.NaN, Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY };
        for (final Object value : outside) {
            assertThrows(NumberFormatException.class, () -> CommonUtil.convert(value, char.class), value.toString());
        }

        // in-range whole numbers of every representation
        assertEquals('\0', (char) CommonUtil.convert(-0.0, char.class));
        assertEquals('A', (char) CommonUtil.convert(65.0f, char.class));
        assertEquals('A', (char) CommonUtil.convert(new BigDecimal("6.5E+1"), char.class));
        assertEquals('A', (char) CommonUtil.convert(new BigDecimal("65.000"), char.class));
        assertEquals('\uffff', (char) CommonUtil.convert(65535.0, char.class));
    }

    // G027-01: an integral value that fits a long is range-checked (IAE), not parsed as text (NumberFormatException)
    @Test
    public void testConvert_integralNumberFittingLongOutOfCharRange() {
        for (final Object bad : new Object[] { new BigDecimal(Long.MIN_VALUE), 9.21e18, -9.21e18, -0x1p63, 9.21e18f }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(bad, char.class), bad.toString());
            assertTrue(e.getMessage().startsWith("Integer value out of char range: "), e.getMessage());
        }

        // Values beyond the long range still raise NumberFormatException.
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert(0x1p63, char.class));
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert(new BigDecimal(Long.MIN_VALUE).subtract(BigDecimal.ONE), char.class));
        assertEquals('A', (char) CommonUtil.convert(new BigDecimal("65"), char.class));
    }

    // JSON<T[]>/XML<T[]> with a PARAMETERIZED component convert each element with T's own parameters, exactly like the plain T[]
    // type: the erased component class (List) kept "1" as a String, which failed with ClassCastException when read as Integer.
    @Test
    public void testConvert_jsonXmlArrayHandlersKeepParameterizedComponentType() {
        for (final String wrapper : new String[] { "JSON", "XML" }) {
            final Object[] fromArray = CommonUtil.convert(new Object[] { List.of("1", "2") }, TypeFactory.<Object[]> getType(wrapper + "<List<Integer>[]>"));
            assertEquals(List.of(1, 2), fromArray[0], wrapper);
            assertEquals(Integer.class, ((List<?>) fromArray[0]).get(0).getClass(), wrapper);

            final Object[] fromList = CommonUtil.convert(List.of(List.of("3")), TypeFactory.<Object[]> getType(wrapper + "<List<Integer>[]>"));
            assertEquals(List.of(3), fromList[0], wrapper);

            final Object[] maps = CommonUtil.convert(new Object[] { Map.of("a", "1") }, TypeFactory.<Object[]> getType(wrapper + "<Map<String, Integer>[]>"));
            assertEquals(Map.of("a", 1), maps[0], wrapper);

            // an instance of the array class whose elements do not fit the element type is converted too, as for List<Integer>[]
            final List<?>[] instance = { new ArrayList<>(List.of("4")) };
            final Object[] converted = CommonUtil.convert(instance, TypeFactory.<Object[]> getType(wrapper + "<List<Integer>[]>"));
            assertEquals(List.of(4), converted[0], wrapper);
            assertArrayEquals(CommonUtil.convert(instance, TypeFactory.<Object[]> getType("List<Integer>[]")), converted, wrapper);
        }

        // scalar components are unchanged: an instance is still returned as is
        final String[] strings = { "a" };
        assertSame(strings, CommonUtil.convert(strings, TypeFactory.<String[]> getType("JSON<String[]>")));
        final List<?>[] rawLists = { new ArrayList<>(List.of("x")) };
        assertSame(rawLists, CommonUtil.convert(rawLists, TypeFactory.<Object[]> getType("JSON<List[]>")));
    }

    // G124-01: JSON<T[]>/XML<T[]> also have an array javaType and no element type: an instance is returned as is, a container
    // source is converted element by element and text goes through the handler (each threw NullPointerException).
    @Test
    public void testConvert_jsonXmlArrayHandlersWithoutElementType() {
        final int[] ints = { 1, 2 };
        assertSame(ints, CommonUtil.convert(ints, TypeFactory.<int[]> getType("XML<int[]>")));
        assertArrayEquals(new int[] { 1, 2 }, CommonUtil.convert(List.of(1, 2), TypeFactory.<int[]> getType("XML<int[]>")));
        assertArrayEquals(new int[] { 1, 2 }, CommonUtil.convert(List.of(1L, 2L), TypeFactory.<int[]> getType("JSON<int[]>")));
        assertArrayEquals(new int[] { 1, 2 }, CommonUtil.convert("[1, 2]", TypeFactory.<int[]> getType("JSON<int[]>")));

        final String[] strings = { "a", "b" };
        assertSame(strings, CommonUtil.convert(strings, TypeFactory.<String[]> getType("JSON<String[]>")));
        assertArrayEquals(new String[] { "1", "b" }, CommonUtil.convert(new Object[] { 1, "b" }, TypeFactory.<String[]> getType("JSON<String[]>")));
        assertArrayEquals(new String[] { "1", "2" }, CommonUtil.convert(List.of(1, 2), TypeFactory.<String[]> getType("XML<String[]>")));
    }

    // G116-01: the Immutable* stand-in path wraps the Long too (the reason an earlier version of this fix was rolled back)
    @Test
    public void testConvert_longToImmutableListAndSetWrapsLongElement() {
        final ImmutableList<?> list = CommonUtil.convert(5L, ImmutableList.class);
        assertEquals(1, list.size());
        assertEquals(Long.class, list.get(0).getClass());
        assertEquals(Long.valueOf(5L), list.get(0));

        final ImmutableSet<?> set = CommonUtil.convert(5L, ImmutableSet.class);
        assertEquals(1, set.size());
        assertEquals(Long.class, set.iterator().next().getClass());

        final ImmutableSortedSet<?> sortedSet = CommonUtil.convert(-1L, ImmutableSortedSet.class);
        assertEquals(Long.class, sortedSet.first().getClass());

        final ImmutableCollection<?> collection = CommonUtil.convert(1L, ImmutableCollection.class);
        assertEquals(Long.class, collection.iterator().next().getClass());

    }

    // G116-01: pins - Long targets the fall-through does not wrap keep their previous results
    @Test
    public void testConvert_longToNonWrapTargetsUnchanged() {
        assertArrayEquals(new Long[] { 5L }, CommonUtil.convert(5L, Long[].class));
        assertArrayEquals(new long[] { 5L }, CommonUtil.convert(5L, long[].class));
        assertEquals(Arrays.asList(5L), CommonUtil.convert(5L, Type.<List<Long>> of("List<Long>")));
        assertEquals(Arrays.asList("5"), CommonUtil.convert(5L, Type.<List<String>> of("List<String>")));
        assertEquals(Arrays.asList(5), CommonUtil.convert(5L, Type.<List<Integer>> of("List<Integer>")));
        assertEquals(new Date(5L), CommonUtil.convert(5L, Date.class));
        assertEquals(new java.sql.Timestamp(1600000000123L), CommonUtil.convert(1600000000123L, java.sql.Timestamp.class));
        assertEquals("5", CommonUtil.convert(5L, String.class));
        assertEquals(Integer.valueOf(5), (Integer) CommonUtil.convert(5L, Integer.class));
        assertEquals(5L, CommonUtil.convert(5L, java.util.concurrent.atomic.AtomicLong.class).get());
        assertEquals(LongList.of(5L), CommonUtil.convert(5L, LongList.class));
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> CommonUtil.convert(5L, Map.class));
    }

    // G116-01: a Long converted to an Object[]/Number[] target is wrapped as is
    @Test
    public void testConvert_longToObjectArrayWrapsLongElement() {
        final Object[] objects = CommonUtil.convert(5L, Object[].class);
        assertEquals(1, objects.length);
        assertEquals(Long.class, objects[0].getClass());

        final Number[] numbers = CommonUtil.convert(0L, Number[].class);
        assertEquals(Number[].class, numbers.getClass());
        assertEquals(Long.valueOf(0L), numbers[0]);
    }

    // G116-01: a Long converted to a raw List/Collection is wrapped as is (it was re-parsed from "5" into an Integer element)
    @Test
    public void testConvert_longToRawListWrapsLongElement() {
        for (final long value : new long[] { 0L, 1L, -1L, 5L, 1600000000123L, Long.MIN_VALUE, Long.MAX_VALUE }) {
            final List<?> list = CommonUtil.convert(value, List.class);
            assertEquals(ArrayList.class, list.getClass());
            assertEquals(1, list.size());
            assertEquals(Long.valueOf(value), list.get(0), "value " + value);

            final Collection<?> collection = CommonUtil.convert(value, Collection.class);
            assertEquals(Long.valueOf(value), collection.iterator().next(), "value " + value);
            assertEquals(Long.valueOf(value), CommonUtil.convert(value, ArrayList.class).get(0), "value " + value);
        }

        assertEquals(Arrays.asList(5L), CommonUtil.convert(5L, Type.<List<Number>> of("List<Number>")));
    }

    // G116-01: a target of exactly Set is a LinkedHashSet holding the Long itself (it was a HashSet with an Integer element)
    @Test
    public void testConvert_longToRawSetWrapsLongInLinkedHashSet() {
        final Set<?> set = CommonUtil.convert(5L, Set.class);
        assertEquals(LinkedHashSet.class, set.getClass());
        assertEquals(1, set.size());
        assertEquals(Long.class, set.iterator().next().getClass());
        assertTrue(set.contains(5L));

        final Set<?> objectSet = CommonUtil.convert(Long.MAX_VALUE, Type.<Set<Object>> of("Set<Object>"));
        assertEquals(LinkedHashSet.class, objectSet.getClass());
        assertTrue(objectSet.contains(Long.MAX_VALUE));
    }

    // G123-02: a Long reaches the same single-value wrap as an Integer - including a raw ArrayBlockingQueue, which the Long branch
    // used to reject ("No default constructor") - and only the element type differs
    @Test
    public void testConvert_longWrapsLikeIntegerForQueueTargets() {
        for (final Class<?> target : new Class<?>[] { java.util.concurrent.ArrayBlockingQueue.class, java.util.Queue.class, java.util.Deque.class,
                java.util.PriorityQueue.class, java.util.concurrent.LinkedBlockingQueue.class, java.util.SortedSet.class }) {
            final Collection<?> fromLong = (Collection<?>) CommonUtil.convert(5L, target);
            final Collection<?> fromInteger = (Collection<?>) CommonUtil.convert(5, target);

            assertEquals(fromInteger.getClass(), fromLong.getClass(), target.getName());
            assertEquals(Arrays.asList(5L), new ArrayList<>(fromLong), target.getName());
            assertEquals(Arrays.asList(5), new ArrayList<>(fromInteger), target.getName());
        }

        final Collection<?> viaType = CommonUtil.convert(Long.MAX_VALUE, Type.of(java.util.concurrent.ArrayBlockingQueue.class));
        assertEquals(Arrays.asList(Long.MAX_VALUE), new ArrayList<>(viaType));
    }

    @Test
    public void testConvert_Maps() {
        Map<String, Integer> map = new HashMap<>();
        map.put("one", 1);
        map.put("two", 2);
        Map<String, Integer> convertedMap = CommonUtil.convert(map, Map.class);
        assertEquals(map, convertedMap);
    }

    @Test
    public void testConvert_MapToMap_CopyPath_uncovered() {
        Map<String, Integer> src = new LinkedHashMap<>();
        src.put("a", 1);
        src.put("b", 2);
        @SuppressWarnings("unchecked")
        Map<String, Integer> result = CommonUtil.convert(src, (Class<Map<String, Integer>>) (Class<?>) TreeMap.class);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(1, (int) result.get("a"));
        assertTrue(result instanceof TreeMap);
    }

    /**
     * A {@code Boolean} target READS a text source and then closes it, like the {@code String} and number targets.
     *
     * <p>Until 2026-09-24 (C-174) this pinned the opposite: {@code Type<Boolean>.valueOf} ignored a stream source, so
     * {@code convert(reader("true"), Boolean.class)} answered {@code false} and left the reader unread and open. The
     * boolean branch now reads the text through the {@code String} branch (which closes or frees the source) and
     * applies the text rule to it.</p>
     */
    @Test
    public void testConvert_ReadsAndClosesReaderForBooleanTarget() throws IOException {
        final ClosingProbeReader reader = new ClosingProbeReader("true");

        assertTrue(CommonUtil.convert(reader, Boolean.class));
        assertTrue(reader.closed, "a Boolean conversion consumes the source, so it must close it");

        final ClosingProbeStream stream = new ClosingProbeStream("true".getBytes());
        assertTrue(CommonUtil.convert(stream, Boolean.class));
        assertTrue(stream.closed);

        final ClosingProbeReader blank = new ClosingProbeReader("");
        assertFalse(CommonUtil.convert(blank, boolean.class));
        assertTrue(blank.closed);
    }

    @Test
    public void testConvert_StringBuilderToString_UsesCharSequencePath() {
        // L10350: CharSequence -> String via ((CharSequence) srcObj).toString()
        StringBuilder sb = new StringBuilder("hello");
        String result = CommonUtil.convert(sb, String.class);
        assertEquals("hello", result);
    }

    // G124-01: text follows the target handler - Bytes Base64-decodes it (it threw NullPointerException), while a byte[] target
    // still parses an array literal (so Base64 text fails there, and "[1, 2]" is not valid Base64 for Bytes)
    @Test
    public void testConvert_textToBytesHandlerVersusByteArrayClass() {
        assertArrayEquals(new byte[] { 1, 2, 3 }, CommonUtil.convert("AQID", TypeFactory.<byte[]> getType("Bytes")));
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert("AQID", byte[].class));
        assertArrayEquals(new byte[] { 1, 2 }, CommonUtil.convert("[1, 2]", byte[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert("[1, 2]", TypeFactory.<byte[]> getType("Bytes")));
    }

    @Test
    public void testConvert_WithType() {
        Type<Integer> intType = CommonUtil.typeOf(int.class);
        assertEquals(Integer.valueOf(123), CommonUtil.convert("123", intType));
        assertEquals(0, CommonUtil.convert(null, intType));

        Type<List> listType = CommonUtil.typeOf(List.class);
        String[] array = { "1", "2", "3" };
        List<String> list = CommonUtil.convert(array, listType);
        assertEquals(3, list.size());
    }

    @Test
    public void testConvertArrayToCollection() {
        String[] array = { "x", "y", "z" };
        List<String> list = CommonUtil.convert(array, List.class);
        assertEquals(3, list.size());
        assertEquals("x", list.get(0));
        assertEquals("y", list.get(1));
        assertEquals("z", list.get(2));

        Integer[] intArray = { 1, 2, 3 };
        Set<Integer> set = CommonUtil.convert(intArray, Set.class);
        assertEquals(3, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(2));
        assertTrue(set.contains(3));
    }

    @Test
    public void testConvertAutoCloseableResources() {
        String data = "AutoCloseable test";

        class TestAutoCloseable implements AutoCloseable {
            boolean closed = false;
            String value = data;

            @Override
            public void close() {
                closed = true;
            }

            @Override
            public String toString() {
                return value;
            }
        }

        TestAutoCloseable resource = new TestAutoCloseable();
        String result = CommonUtil.convert(resource, String.class);

        assertEquals(data, result);
        assertFalse(resource.closed);
    }

    @Test
    public void testConvertBlobDoesNotSelfSuppressSharedConversionAndCleanupFailure() {
        final IllegalStateException sharedFailure = new IllegalStateException("shared failure");
        final Blob blob = (Blob) Proxy.newProxyInstance(CommonUtilTest.class.getClassLoader(), new Class<?>[] { Blob.class }, (proxy, method, args) -> {
            if (method.getName().equals("length")) {
                return 1L;
            } else if (method.getName().equals("getBytes") || method.getName().equals("free")) {
                throw sharedFailure;
            }

            throw new UnsupportedOperationException(method.getName());
        });

        final IllegalStateException exception = assertThrows(IllegalStateException.class, () -> CommonUtil.convert(blob, byte[].class));

        assertSame(sharedFailure, exception);
        assertEquals(0, exception.getSuppressed().length);
    }

    @Test
    public void testConvertBlobSizeFailureRetainsFailedCleanupAsSuppressed() {
        final Blob blob = (Blob) Proxy.newProxyInstance(CommonUtilTest.class.getClassLoader(), new Class<?>[] { Blob.class }, (proxy, method, args) -> {
            if (method.getName().equals("length")) {
                return (long) Integer.MAX_VALUE + 1;
            } else if (method.getName().equals("free")) {
                throw new SQLException("free failed");
            }

            throw new UnsupportedOperationException(method.getName());
        });

        final IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(blob, byte[].class));

        assertTrue(exception.getMessage().contains("exceeds maximum array size"));
        assertEquals(1, exception.getSuppressed().length);
        assertTrue(exception.getSuppressed()[0] instanceof UncheckedSQLException);
        assertEquals("free failed", exception.getSuppressed()[0].getCause().getMessage());
    }

    @Test
    public void testConvertByteArrayFromBlob() throws SQLException {
        Blob blob = new Blob() {
            private boolean freed = false;

            @Override
            public long length() throws SQLException {
                return 5;
            }

            @Override
            public byte[] getBytes(long pos, int length) throws SQLException {
                if (freed) {
                    throw new SQLException("Blob already freed");
                }
                return new byte[] { 1, 2, 3, 4, 5 };
            }

            @Override
            public InputStream getBinaryStream() throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public long position(byte[] pattern, long start) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public long position(Blob pattern, long start) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public int setBytes(long pos, byte[] bytes) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public int setBytes(long pos, byte[] bytes, int offset, int len) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public OutputStream setBinaryStream(long pos) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public void truncate(long len) throws SQLException {
                throw new UnsupportedOperationException();
            }

            @Override
            public void free() throws SQLException {
                freed = true;
            }

            @Override
            public InputStream getBinaryStream(long pos, long length) throws SQLException {
                throw new UnsupportedOperationException();
            }
        };

        byte[] result = CommonUtil.convert(blob, byte[].class);
        assertArrayEquals(new byte[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testConvertByteArrayFromInputStream() {
        byte[] data = { 10, 20, 30, 40, 50 };
        InputStream is = new ByteArrayInputStream(data);

        byte[] result = CommonUtil.convert(is, byte[].class);
        assertArrayEquals(data, result);
    }

    @Test
    public void testConvertCharacterToInteger() {
        assertEquals(65, CommonUtil.convert('A', Integer.class).intValue());
        assertEquals(65, CommonUtil.convert('A', int.class).intValue());
        assertEquals(97, CommonUtil.convert('a', Integer.class).intValue());
        assertEquals(48, CommonUtil.convert('0', Integer.class).intValue());
    }

    @Test
    public void testConvertCharArrayFromInputStream() {
        String data = "['T','e','s','t']";
        InputStream is = new ByteArrayInputStream(data.getBytes());

        char[] result = CommonUtil.convert(is, char[].class);
        assertEquals("Test", String.valueOf(result));
    }

    @Test
    public void testConvertCharArrayFromReader() {
        String data = "World";
        Reader reader = new StringReader(data);

        char[] result = CommonUtil.convert(reader, char[].class);
        assertArrayEquals(data.toCharArray(), result);
    }

    @Test
    public void testConvertClobSizeFailureRetainsFailedCleanupAsSuppressed() {
        final Clob clob = (Clob) Proxy.newProxyInstance(CommonUtilTest.class.getClassLoader(), new Class<?>[] { Clob.class }, (proxy, method, args) -> {
            if (method.getName().equals("length")) {
                return (long) Integer.MAX_VALUE + 1;
            } else if (method.getName().equals("free")) {
                throw new SQLException("free failed");
            }

            throw new UnsupportedOperationException(method.getName());
        });

        final IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(clob, char[].class));

        assertTrue(exception.getMessage().contains("exceeds maximum array size"));
        assertEquals(1, exception.getSuppressed().length);
        assertTrue(exception.getSuppressed()[0] instanceof UncheckedSQLException);
        assertEquals("free failed", exception.getSuppressed()[0].getCause().getMessage());
    }

    @Test
    public void testConvertCollectionToArray() {
        List<String> list = Arrays.asList("a", "b", "c");
        String[] array = CommonUtil.convert(list, String[].class);
        assertArrayEquals(new String[] { "a", "b", "c" }, array);

        Set<Integer> set = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
        Integer[] intArray = CommonUtil.convert(set, Integer[].class);
        assertEquals(3, intArray.length);

        List<String> emptyList = new ArrayList<>();
        String[] emptyArray = CommonUtil.convert(emptyList, String[].class);
        assertEquals(0, emptyArray.length);
    }

    @Test
    public void testConvertCollectionToCollection() {
        List<String> list = Arrays.asList("a", "b", "c", "b");
        Set<String> set = CommonUtil.convert(list, Set.class);
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("b"));
        assertTrue(set.contains("c"));

        Set<Integer> intSet = new HashSet<>(Arrays.asList(1, 2, 3));
        List<Integer> intList = CommonUtil.convert(intSet, List.class);
        assertEquals(3, intList.size());
        assertTrue(intList.containsAll(intSet));

        List<String> emptyList = new ArrayList<>();
        Set<String> emptySet = CommonUtil.convert(emptyList, Set.class);
        assertTrue(emptySet.isEmpty());
    }

    @Test
    public void testConvertCollectionWithType() {
        Type<List> listType = TypeFactory.getType(List.class);
        Type<Set> setType = TypeFactory.getType(Set.class);

        List<String> list = Arrays.asList("a", "b", "c");
        Set<String> set = CommonUtil.convert(list, setType);
        assertEquals(3, set.size());

        Set<Integer> intSet = new HashSet<>(Arrays.asList(1, 2, 3));
        List<Integer> intList = CommonUtil.convert(intSet, listType);
        assertEquals(3, intList.size());
    }

    @Test
    public void testConvertDateToLong() {
        Date date = new Date(1234567890L);
        assertEquals(1234567890L, CommonUtil.convert(date, Long.class).longValue());
        assertEquals(1234567890L, CommonUtil.convert(date, long.class).longValue());

        java.sql.Timestamp timestamp = new java.sql.Timestamp(1234567890L);
        assertEquals(1234567890L, CommonUtil.convert(timestamp, Long.class).longValue());

        java.sql.Date sqlDate = new java.sql.Date(1234567890L);
        assertEquals(1234567890L, CommonUtil.convert(sqlDate, Long.class).longValue());
    }

    @Test
    public void testConvertEdgeCases() {

        String bigNum = "9223372036854775807";
        assertEquals(Long.MAX_VALUE, CommonUtil.convert(bigNum, Long.class).longValue());

        assertThrows(ArithmeticException.class, () -> CommonUtil.convert(Long.MAX_VALUE, Integer.class).intValue());
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert(1000, Byte.class).byteValue());

        // Unified policy: an out-of-range numeric STRING overflows -> ArithmeticException (not NumberFormatException),
        // matching the Number path above. A malformed string still throws NumberFormatException (see 9209/9210).
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert("128", Byte.class));
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert("40000", Short.class));
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert("9999999999", Integer.class));
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert("9223372036854775808", Long.class));

        assertEquals((Float) Float.POSITIVE_INFINITY, CommonUtil.convert("Infinity", Float.class));
        assertEquals((Double) Double.NEGATIVE_INFINITY, CommonUtil.convert("-Infinity", Double.class));
        assertTrue(Double.isNaN(CommonUtil.convert("NaN", Double.class).doubleValue()));
    }

    @Test
    public void testConvertInputStreamFromByteArray() {
        byte[] data = { 1, 2, 3, 4, 5 };
        InputStream is = CommonUtil.convert(data, InputStream.class);

        assertNotNull(is);
        assertTrue(is instanceof ByteArrayInputStream);

        byte[] readData = new byte[5];
        try {
            is.read(readData);
            assertArrayEquals(data, readData);
        } catch (Exception e) {
            fail("Should not throw exception");
        }
    }

    @Test
    public void testConvertInputStreamReadFailureRetainsFailedCloseAsSuppressed() {
        final InputStream input = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };

        final UncheckedIOException exception = assertThrows(UncheckedIOException.class, () -> CommonUtil.convert(input, byte[].class));

        assertEquals("read failed", exception.getCause().getMessage());
        assertEquals(1, exception.getSuppressed().length);
        assertTrue(exception.getSuppressed()[0] instanceof UncheckedIOException);
        assertEquals("close failed", exception.getSuppressed()[0].getCause().getMessage());
    }

    @Test
    public void testConvertIntegerToCharacter() {
        assertEquals('A', CommonUtil.convert(65, Character.class).charValue());
        assertEquals('A', CommonUtil.convert(65, char.class).charValue());
        assertEquals('a', CommonUtil.convert(97, Character.class).charValue());
        assertEquals('0', CommonUtil.convert(48, Character.class).charValue());
    }

    @Test
    public void testConvertLongToDate() {
        Long timeMillis = 1234567890L;

        Date date = CommonUtil.convert(timeMillis, Date.class);
        assertEquals(timeMillis.longValue(), date.getTime());

        java.sql.Timestamp timestamp = CommonUtil.convert(timeMillis, java.sql.Timestamp.class);
        assertEquals(timeMillis.longValue(), timestamp.getTime());

        java.sql.Date sqlDate = CommonUtil.convert(timeMillis, java.sql.Date.class);
        assertEquals(timeMillis.longValue(), sqlDate.getTime());

        java.sql.Time sqlTime = CommonUtil.convert(timeMillis, java.sql.Time.class);
        assertEquals(timeMillis.longValue(), sqlTime.getTime());
    }

    @Test
    public void testConvertMapToMap() {
        Map<String, Integer> srcMap = new HashMap<>();
        srcMap.put("one", 1);
        srcMap.put("two", 2);
        srcMap.put("three", 3);

        Map<String, Integer> destMap = CommonUtil.convert(srcMap, Map.class);
        assertEquals(3, destMap.size());
        assertEquals(1, destMap.get("one").intValue());
        assertEquals(2, destMap.get("two").intValue());
        assertEquals(3, destMap.get("three").intValue());

        Map<String, String> emptyMap = new HashMap<>();
        Map<String, String> convertedEmpty = CommonUtil.convert(emptyMap, Map.class);
        assertTrue(convertedEmpty.isEmpty());
    }

    @Test
    public void testConvertNullToClass() {
        assertNull(CommonUtil.convert(null, String.class));
        assertNull(CommonUtil.convert(null, Integer.class));
        assertNull(CommonUtil.convert(null, Long.class));
        assertNull(CommonUtil.convert(null, Float.class));
        assertNull(CommonUtil.convert(null, Double.class));
        assertNull(CommonUtil.convert(null, Boolean.class));
        assertNull(CommonUtil.convert(null, Object.class));
        assertNull(CommonUtil.convert(null, Date.class));
        assertNull(CommonUtil.convert(null, List.class));
        assertNull(CommonUtil.convert(null, Map.class));
    }

    @Test
    public void testConvertNullToType() {
        Type<String> stringType = TypeFactory.getType(String.class);
        Type<Integer> intType = TypeFactory.getType(Integer.class);
        Type<List> listType = TypeFactory.getType(List.class);

        assertNull(CommonUtil.convert(null, stringType));
        assertNull(CommonUtil.convert(null, intType));
        assertNull(CommonUtil.convert(null, listType));
    }

    @Test
    public void testConvertNumberToBoolean() {
        // Only an Integer, Short or Byte is read: 1 is true, 0 and -1 are false.
        assertTrue(CommonUtil.convert(1, Boolean.class));
        assertFalse(CommonUtil.convert(-1, Boolean.class));
        assertFalse(CommonUtil.convert(0, Boolean.class));
        assertTrue(CommonUtil.convert((short) 1, Boolean.class));
        assertFalse(CommonUtil.convert((byte) -1, Boolean.class));

        // Any other Integer, Short or Byte value is rejected.
        for (final Number number : new Number[] { 123, -2, (short) 2, (byte) -128 }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(number, Boolean.class),
                    String.valueOf(number));
            assertEquals("Cannot convert " + number.getClass().getSimpleName() + " value " + number
                    + " to boolean: only 1 (true), 0 (false) and -1 (false) are accepted", e.getMessage());
        }

        // Any other Number class is rejected whatever its value, 1, 0 and -1 included.
        for (final Number number : new Number[] { 1L, 0L, -2L, 1.0, 0.0, -0.0, 1.5, Double.NaN, Double.POSITIVE_INFINITY, 1.0f, new BigDecimal("1.000"),
                BigDecimal.ZERO, BigInteger.valueOf(-1), BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE) }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(number, Boolean.class),
                    String.valueOf(number));
            assertEquals("Cannot convert " + number.getClass().getName() + " value " + number
                    + " to boolean: only Integer, Short and Byte values 1 (true), 0 (false) and -1 (false) are accepted", e.getMessage());
        }
    }

    @Test
    public void testConvertNumberToNumber() {
        Integer intVal = 123;
        assertEquals(123L, CommonUtil.convert(intVal, Long.class).longValue());
        assertEquals(123.0f, CommonUtil.convert(intVal, Float.class).floatValue(), 0.000001f);
        assertEquals(123.0d, CommonUtil.convert(intVal, Double.class).doubleValue(), 0.000001d);
        assertEquals((byte) 123, CommonUtil.convert(intVal, Byte.class).byteValue());
        assertEquals((short) 123, CommonUtil.convert(intVal, Short.class).shortValue());

        Long longVal = 456L;
        assertEquals(456, CommonUtil.convert(longVal, Integer.class).intValue());
        assertEquals(456.0f, CommonUtil.convert(longVal, Float.class).floatValue(), 0.000001f);
        assertEquals(456.0d, CommonUtil.convert(longVal, Double.class).doubleValue(), 0.000001d);

        Double doubleVal = 789.5;
        assertEquals(789, CommonUtil.convert(doubleVal, Integer.class).intValue());
        assertEquals(789L, CommonUtil.convert(doubleVal, Long.class).longValue());
        assertEquals(789.5f, CommonUtil.convert(doubleVal, Float.class).floatValue(), 0.001);
    }

    @Test
    public void testConvertNumberToString() {
        assertEquals("123", CommonUtil.convert(123, String.class));
        assertEquals("456", CommonUtil.convert(456L, String.class));
        assertEquals("78.9", CommonUtil.convert(78.9, String.class));
        assertEquals("true", CommonUtil.convert(true, String.class));
        assertEquals("false", CommonUtil.convert(false, String.class));
    }

    @Test
    public void testConvertPrimitiveTypes() {
        assertEquals(123, CommonUtil.convert(123, int.class).intValue());
        assertEquals(456L, CommonUtil.convert(456L, long.class).longValue());
        assertEquals(78.9f, CommonUtil.convert(78.9f, float.class).floatValue(), 0.001);
        assertEquals(12.34d, CommonUtil.convert(12.34d, double.class).doubleValue(), 0.001);
        assertTrue(CommonUtil.convert(true, boolean.class));
        assertFalse(CommonUtil.convert(false, boolean.class));
        assertEquals('A', CommonUtil.convert('A', char.class).charValue());
        assertEquals((byte) 99, CommonUtil.convert((byte) 99, byte.class).byteValue());
        assertEquals((short) 999, CommonUtil.convert((short) 999, short.class).shortValue());
    }

    @Test
    public void testConvertReaderFromCharSequence() {
        String data = "Test String";
        Reader reader = CommonUtil.convert(data, Reader.class);

        assertNotNull(reader);
        assertTrue(reader instanceof StringReader);

        char[] buffer = new char[data.length()];
        try {
            reader.read(buffer);
            assertArrayEquals(data.toCharArray(), buffer);
        } catch (Exception e) {
            fail("Should not throw exception");
        }
    }

    @Test
    public void testConvertReaderToStringFailureRetainsFailedCloseAsSuppressed() {
        final Reader reader = new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("read failed");
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };

        final UncheckedIOException exception = assertThrows(UncheckedIOException.class, () -> CommonUtil.convert(reader, String.class));

        assertEquals("read failed", exception.getCause().getMessage());
        assertEquals(1, exception.getSuppressed().length);
        assertTrue(exception.getSuppressed()[0] instanceof UncheckedIOException);
        assertEquals("close failed", exception.getSuppressed()[0].getCause().getMessage());
    }

    @Test
    public void testConvertSameType() {
        String str = "test";
        assertSame(str, CommonUtil.convert(str, String.class));

        Integer num = 42;
        assertSame(num, CommonUtil.convert(num, Integer.class));

        List<String> list = new ArrayList<>();
        assertSame(list, CommonUtil.convert(list, ArrayList.class));
    }

    @Test
    public void testConvertSingleObjectToArray() {
        String str = "world";
        String[] array = CommonUtil.convert(str, String[].class);
        assertEquals(1, array.length);
        assertEquals("world", array[0]);

        Integer num = 99;
        Integer[] intArray = CommonUtil.convert(num, Integer[].class);
        assertEquals(1, intArray.length);
        assertEquals(99, intArray[0].intValue());
    }

    @Test
    public void testConvertSingleObjectToCollection() {
        String str = "hello";
        List<String> list = CommonUtil.convert(str, List.class);
        assertEquals(1, list.size());
        assertEquals("hello", list.get(0));

        Integer num = 42;
        Set<Integer> set = CommonUtil.convert(num, Set.class);
        assertEquals(1, set.size());
        assertTrue(set.contains(42));
    }

    @Test
    public void testConvertStringFromCharSequence() {
        StringBuilder sb = new StringBuilder("Hello");
        assertEquals("Hello", CommonUtil.convert(sb, String.class));

        StringBuffer sbuf = new StringBuffer("World");
        assertEquals("World", CommonUtil.convert(sbuf, String.class));

        CharSequence cs = "Test";
        assertEquals("Test", CommonUtil.convert(cs, String.class));
    }

    @Test
    public void testConvertStringFromInputStream() {
        String data = "InputStream Content";
        InputStream is = new ByteArrayInputStream(data.getBytes());

        String result = CommonUtil.convert(is, String.class);
        assertEquals(data, result);
    }

    @Test
    public void testConvertStringFromReader() {
        String data = "Reader Content";
        Reader reader = new StringReader(data);

        String result = CommonUtil.convert(reader, String.class);
        assertEquals(data, result);
    }

    @Test
    public void testConvertStringToBoolean() {
        assertTrue(CommonUtil.convert("true", Boolean.class));
        assertTrue(CommonUtil.convert("TRUE", Boolean.class));
        assertTrue(CommonUtil.convert("True", Boolean.class));
        assertFalse(CommonUtil.convert("false", Boolean.class));
        assertFalse(CommonUtil.convert("FALSE", Boolean.class));
        assertFalse(CommonUtil.convert("False", Boolean.class));
        assertTrue(CommonUtil.convert("Y", Boolean.class));
        assertFalse(CommonUtil.convert("n", Boolean.class));
        assertFalse(CommonUtil.convert("-1", Boolean.class));
        // Text that is none of the accepted texts is rejected (code review 2026-10-05).
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert("anything else", Boolean.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert("1.0", Boolean.class));
    }

    @Test
    public void testConvertStringToCharacter() {
        assertEquals('A', CommonUtil.convert("A", Character.class).charValue());
        assertEquals('1', CommonUtil.convert("1", Character.class).charValue());
        assertThrows(RuntimeException.class, () -> CommonUtil.convert("AB", Character.class));
        assertNull(CommonUtil.convert("", Character.class));
    }

    @Test
    public void testConvertStringToNumbers() {
        assertEquals(123, CommonUtil.convert("123", Integer.class).intValue());
        assertEquals(123L, CommonUtil.convert("123", Long.class).longValue());
        assertEquals(123.45f, CommonUtil.convert("123.45", Float.class).floatValue(), 0.001);
        assertEquals(123.45d, CommonUtil.convert("123.45", Double.class).doubleValue(), 0.001);
        assertEquals((byte) 123, CommonUtil.convert("123", Byte.class).byteValue());
        assertEquals((short) 123, CommonUtil.convert("123", Short.class).shortValue());
        assertEquals(new BigInteger("123456789012345678901234567890"), CommonUtil.convert("123456789012345678901234567890", BigInteger.class));
        assertEquals(new BigDecimal("123.456789"), CommonUtil.convert("123.456789", BigDecimal.class));
        assertNull(CommonUtil.convert("", Integer.class));
    }

    @Test
    public void testConvertStringToNumbersWithInvalidFormat() {
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert("abc", Integer.class));
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert("12.34.56", Double.class));
    }

    @Test
    public void testConvertUnsupportedConversions() {

        Map<String, String> map = new HashMap<>();
        map.put("key", "value");

        assertThrows(RuntimeException.class, () -> CommonUtil.convert(map, Integer.class));
        // A map's string form is not boolean text (code review 2026-10-05; it used to be false).
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(map, Boolean.class));

        List<Map<String, Object>> complexList = new ArrayList<>();
        complexList.add(new HashMap<>());

        List<Map<String, Object>> convertedList = CommonUtil.convert(complexList, List.class);
        assertNotNull(convertedList);
        assertEquals(1, convertedList.size());
    }

    @Test
    public void testConvertUsingType() {
        Type<String> stringType = TypeFactory.getType(String.class);
        Type<Integer> intType = TypeFactory.getType(Integer.class);
        Type<Boolean> boolType = TypeFactory.getType(Boolean.class);

        assertEquals(123, CommonUtil.convert("123", intType).intValue());

        assertEquals("456", CommonUtil.convert(456, stringType));

        assertTrue(CommonUtil.convert(1, boolType));
        assertFalse(CommonUtil.convert(0, boolType));
    }

    @Test
    public void testConvertWithParameterizedType() {
        Type<List> listType = TypeFactory.getType(List.class);
        Type<Map> mapType = TypeFactory.getType(Map.class);

        String[] array = { "x", "y", "z" };
        List<String> list = CommonUtil.convert(array, listType);
        assertEquals(3, list.size());

        Map<String, Integer> srcMap = new HashMap<>();
        srcMap.put("one", 1);
        srcMap.put("two", 2);

        Map<String, Integer> destMap = CommonUtil.convert(srcMap, mapType);
        assertEquals(2, destMap.size());
    }

    @Test
    public void testConvertWithSQLException() {
        Blob blob = new Blob() {
            @Override
            public long length() throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public byte[] getBytes(long pos, int length) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public InputStream getBinaryStream() throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public long position(byte[] pattern, long start) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public long position(Blob pattern, long start) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public int setBytes(long pos, byte[] bytes) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public int setBytes(long pos, byte[] bytes, int offset, int len) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public OutputStream setBinaryStream(long pos) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public void truncate(long len) throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public void free() throws SQLException {
                throw new SQLException("Test exception");
            }

            @Override
            public InputStream getBinaryStream(long pos, long length) throws SQLException {
                throw new SQLException("Test exception");
            }
        };

        assertThrows(UncheckedSQLException.class, () -> CommonUtil.convert(blob, byte[].class));
    }

    @Test
    public void testConvertZeroLengthBlobToByteArray() throws SQLException {
        final SerialBlob blob = new SerialBlob(new byte[0]);

        assertArrayEquals(new byte[0], CommonUtil.convert(blob, byte[].class));
        assertThrows(SQLException.class, blob::length);
    }

    @Test
    public void testConvertZeroLengthClobToCharArrayAndString() throws SQLException {
        final SerialClob clobForChars = new SerialClob(new char[0]);
        assertArrayEquals(new char[0], CommonUtil.convert(clobForChars, char[].class));
        assertThrows(SQLException.class, clobForChars::length);

        final SerialClob clobForString = new SerialClob(new char[0]);
        assertEquals("", CommonUtil.convert(clobForString, String.class));
        assertThrows(SQLException.class, clobForString::length);
    }

    // Fix pass 2026-09-08 (G01)

    // G01-24: convert applied its own documented rule only when the SOURCE TYPE was classified as a number. A Number
    // whose handler is not a number type - AtomicInteger and AtomicLong are the plain-JDK cases - fell through to
    // Type<Boolean>.valueOf, so this one method answered differently for -1 and for an AtomicInteger holding -1.
    // Code review 2026-10-05: every number-to-boolean conversion now uses one rule, AbstractType.booleanOf.
    @Test
    public void fixG01_convertReadsEveryNumberWithTheBooleanNumberRule() {
        // Every Number reaches the boolean handler's one number rule, whatever its own handler: an Integer, Short or
        // Byte 1, 0 or -1 is read; any other Number class - AtomicInteger and AtomicLong included - is rejected.
        assertFalse(CommonUtil.convert(-1, Boolean.class));
        assertTrue(CommonUtil.convert(1, Boolean.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(new java.util.concurrent.atomic.AtomicInteger(-1), Boolean.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(new java.util.concurrent.atomic.AtomicInteger(1), Boolean.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(new java.util.concurrent.atomic.AtomicLong(0L), Boolean.class));

        final Type<Boolean> primitiveBoolean = TypeFactory.getType(boolean.class);
        assertFalse(CommonUtil.convert(0, primitiveBoolean));
        assertTrue(CommonUtil.convert((short) 1, primitiveBoolean));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(2, primitiveBoolean));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(new java.util.concurrent.atomic.AtomicInteger(1), primitiveBoolean));

        // the Type<Boolean> handlers apply the same rule (JSON/XML reads)
        final Type<Boolean> boxedBoolean = TypeFactory.getType(Boolean.class);
        assertFalse(boxedBoolean.valueOf(Integer.valueOf(-1)));
        assertThrows(IllegalArgumentException.class, () -> boxedBoolean.valueOf(new java.util.concurrent.atomic.AtomicInteger(-1)));
        assertThrows(IllegalArgumentException.class, () -> boxedBoolean.valueOf(Double.valueOf(0.5)));
    }

    /** A {@code Reader} that records whether it was closed, and can report whether anything is left to read. */
    private static final class ClosingProbeReader extends StringReader {
        private boolean closed = false;

        ClosingProbeReader(final String s) {
            super(s);
        }

        @Override
        public void close() {
            closed = true;
            super.close();
        }

        /** {@code true} if nothing was consumed from this reader. Must be called before {@link #close()}. */
        boolean isUnread() throws IOException {
            return read() >= 0;
        }
    }

    /** An {@code InputStream} that records whether it was closed. */
    private static final class ClosingProbeStream extends ByteArrayInputStream {
        private boolean closed = false;

        ClosingProbeStream(final byte[] b) {
            super(b);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    // ---- bug review 2026-10-02 external review #3 end ----

    // ---- deep review 2026-10-16 G129 begin ----

    /** Bean fixture whose declared property order differs from both alphabetical and HashMap order. */
    public static class G129Bean {
        private String zeta;
        private int id;
        private String name;
        private Date when;
        private String alpha;

        public String getZeta() {
            return zeta;
        }

        public void setZeta(final String zeta) {
            this.zeta = zeta;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public Date getWhen() {
            return when;
        }

        public void setWhen(final Date when) {
            this.when = when;
        }

        public String getAlpha() {
            return alpha;
        }

        public void setAlpha(final String alpha) {
            this.alpha = alpha;
        }
    }

    /** Bean fixture with no non-null property values. */
    public static class G129EmptyBean {
        private String only;

        public String getOnly() {
            return only;
        }

        public void setOnly(final String only) {
            this.only = only;
        }
    }

    /** A named user map class, created by its default factory (reflective construction). */
    public static class G129NamedMap<K, V> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    private static G129Bean g129Bean() {
        final G129Bean bean = new G129Bean();
        bean.setZeta("z");
        bean.setId(7);
        bean.setName("n");
        bean.setWhen(new Date(1000L));
        bean.setAlpha("a");
        return bean;
    }

    private static final List<String> G129_PROPERTY_ORDER = List.of("zeta", "id", "name", "when", "alpha");

    // G129-01: an Immutable* map target used to throw IAE "Container factory must create a fresh empty ImmutableMap..."
    @Test
    public void testConvert_beanToImmutableMap_usesStandIn() {
        final G129Bean bean = g129Bean();

        final ImmutableMap<String, Object> byClass = CommonUtil.convert(bean, ImmutableMap.class);
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(byClass.keySet()));
        assertSame(bean.getWhen(), byClass.get("when"));
        assertEquals(7, byClass.get("id"));

        final ImmutableMap<String, Object> byType = CommonUtil.convert(bean, new TypeReference<ImmutableMap<String, Object>>() {
        }.type());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(byType.keySet()));
        assertSame(bean.getWhen(), byType.get("when"));
        assertThrows(UnsupportedOperationException.class, () -> byType.put("x", 1));

        final ImmutableSortedMap<String, Object> sorted = CommonUtil.convert(bean, new TypeReference<ImmutableSortedMap<String, Object>>() {
        }.type());
        assertEquals(List.of("alpha", "id", "name", "when", "zeta"), new ArrayList<>(sorted.keySet()));
        assertNull(sorted.comparator());

        final ImmutableNavigableMap<String, Object> navigable = CommonUtil.convert(bean, ImmutableNavigableMap.class);
        assertEquals(List.of("alpha", "id", "name", "when", "zeta"), new ArrayList<>(navigable.keySet()));

        // nested in a container conversion, and through Maps.getAs
        final List<ImmutableMap<String, Object>> list = CommonUtil.convert(List.of(bean), new TypeReference<List<ImmutableMap<String, Object>>>() {
        }.type());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(list.get(0).keySet()));
        assertEquals(byType, Maps.getAs(Map.of("k", (Object) bean), "k", new TypeReference<ImmutableMap<String, Object>>() {
        }.type()).orElseThrow());

        assertTrue(CommonUtil.convert(new G129EmptyBean(), ImmutableMap.class).isEmpty());
    }

    // G129-01: an exact Map target is a LinkedHashMap in the bean's property order (was a HashMap / HashMap order).
    @Test
    public void testConvert_beanToExactMap_keepsPropertyOrder() {
        final G129Bean bean = g129Bean();

        final Map<String, Object> byClass = CommonUtil.convert(bean, Map.class);
        assertEquals(LinkedHashMap.class, byClass.getClass());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(byClass.keySet()));
        assertSame(bean.getWhen(), byClass.get("when"));

        final Map<String, Object> byType = CommonUtil.convert(bean, new TypeReference<Map<String, Object>>() {
        }.type());
        assertEquals(LinkedHashMap.class, byType.getClass());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(byType.keySet()));

        final Map<Object, Object> objectKeys = CommonUtil.convert(bean, new TypeReference<Map<Object, Object>>() {
        }.type());
        assertEquals(LinkedHashMap.class, objectKeys.getClass());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(objectKeys.keySet()));
    }

    // G129-01: ImmutableBiMap used to be built by the type-handler text fallback, which changed the value types
    // (Date -> Integer) and failed for a bean without non-null properties; it now wraps a BiMap like a Map source does.
    @Test
    public void testConvert_beanToImmutableBiMap_keepsValues() {
        final G129Bean bean = g129Bean();

        final ImmutableBiMap<String, Object> biMap = CommonUtil.convert(bean, ImmutableBiMap.class);
        assertSame(bean.getWhen(), biMap.get("when"));
        assertEquals(Integer.valueOf(7), biMap.get("id"));
        assertEquals("zeta", biMap.getByValue("z"));
        assertTrue(CommonUtil.convert(new G129EmptyBean(), new TypeReference<ImmutableBiMap<String, Object>>() {
        }.type()).isEmpty());

        // duplicate values are still rejected, as for a BiMap target
        final G129Bean duplicate = new G129Bean();
        duplicate.setZeta("same");
        duplicate.setAlpha("same");
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(duplicate, ImmutableBiMap.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(duplicate, BiMap.class));
    }

    // G129-01: a raw EnumMap target reports the missing enum key type (as a Map source does), not a factory problem.
    @Test
    public void testConvert_beanToRawEnumMap_reportsMissingKeyType() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(g129Bean(), java.util.EnumMap.class));
        assertTrue(e.getMessage().startsWith("EnumMap requires an enum key type"), e.getMessage());
    }

    // G129-01 neighbours (unchanged): factory-created and sorted map targets of a bean source.
    @Test
    public void testConvert_beanToOtherMapTargets_unchanged() {
        final G129Bean bean = g129Bean();

        assertEquals(HashMap.class, CommonUtil.convert(bean, HashMap.class).getClass());
        assertEquals(HashMap.class, CommonUtil.convert(bean, new TypeReference<HashMap<String, Object>>() {
        }.type()).getClass());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(CommonUtil.convert(bean, LinkedHashMap.class).keySet()));

        final Map<String, Object> tree = CommonUtil.convert(bean, TreeMap.class);
        assertEquals(TreeMap.class, tree.getClass());
        assertEquals(List.of("alpha", "id", "name", "when", "zeta"), new ArrayList<>(tree.keySet()));
        assertEquals(TreeMap.class, CommonUtil.convert(bean, java.util.SortedMap.class).getClass());
        assertEquals(java.util.concurrent.ConcurrentHashMap.class, CommonUtil.convert(bean, java.util.concurrent.ConcurrentHashMap.class).getClass());

        final BiMap<String, Object> biMap = CommonUtil.convert(bean, BiMap.class);
        assertSame(bean.getWhen(), biMap.get("when"));

        // a named user map class still uses its factory (registered factories: ScalarContainerFactoryReview20261003Test)
        final G129NamedMap<String, Object> named = CommonUtil.convert(bean, G129NamedMap.class);
        assertEquals(G129NamedMap.class, named.getClass());
        assertEquals(G129_PROPERTY_ORDER, new ArrayList<>(named.keySet()));

        // a non-Object value type still goes through the type handler
        final Map<String, String> strings = CommonUtil.convert(bean, new TypeReference<Map<String, String>>() {
        }.type());
        assertEquals("7", strings.get("id"));
        assertEquals("1000", strings.get("when"));

        // anonymous container classes stay rejected
        final Class<?> anonymous = new HashMap<String, Object>() {
            private static final long serialVersionUID = 1L;
        }.getClass();
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(bean, anonymous));
    }

    // ---- deep review 2026-10-16 G129 end ----

    // ---- deep review 2026-10-16 verify G134 begin ----

    /** Record fixture: its component order is the property order. */
    public static record G134Record(String zeta, int id, String alpha) {
    }

    /** Fixture whose properties are read through the getters. */
    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class G134ByMethodBean {
        private String name;
        private int count;

        public String getName() {
            return name == null ? null : "get:" + name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getCount() {
            return count;
        }

        public void setCount(final int count) {
            this.count = count;
        }
    }

    /** Superclass fixture: its property comes before the subclass's. */
    public static class G134ParentBean {
        private String zp;

        public String getZp() {
            return zp;
        }

        public void setZp(final String zp) {
            this.zp = zp;
        }
    }

    /** Subclass fixture. */
    public static class G134ChildBean extends G134ParentBean {
        private String ac;

        public String getAc() {
            return ac;
        }

        public void setAc(final String ac) {
            this.ac = ac;
        }
    }

    private static G134ChildBean g134Child() {
        final G134ChildBean bean = new G134ChildBean();
        bean.setZp("p");
        bean.setAc("c");
        return bean;
    }

    // G129-01: records, getter-accessed and inherited properties keep the bean's property order in a Map/ImmutableMap target.
    @Test
    public void testConvert_otherBeanKindsToMap_keepPropertyOrder() {
        final Map<String, Object> record = CommonUtil.convert(new G134Record("z", 7, "a"), Map.class);
        assertEquals(LinkedHashMap.class, record.getClass());
        assertEquals(List.of("zeta", "id", "alpha"), new ArrayList<>(record.keySet()));
        assertEquals(7, record.get("id"));
        final ImmutableMap<String, Object> immutableRecord = CommonUtil.convert(new G134Record("z", 7, "a"), ImmutableMap.class);
        assertEquals(List.of("zeta", "id", "alpha"), new ArrayList<>(immutableRecord.keySet()));

        final G134ByMethodBean byMethod = new G134ByMethodBean();
        byMethod.setName("n");
        byMethod.setCount(2);
        final ImmutableMap<String, Object> viaGetters = CommonUtil.convert(byMethod, ImmutableMap.class);
        assertEquals(List.of("name", "count"), new ArrayList<>(viaGetters.keySet()));
        assertEquals("get:n", viaGetters.get("name"));

        final Map<String, Object> inherited = CommonUtil.convert(g134Child(), new TypeReference<Map<String, Object>>() {
        }.type());
        assertEquals(LinkedHashMap.class, inherited.getClass());
        assertEquals(List.of("zp", "ac"), new ArrayList<>(inherited.keySet()));
    }

    // G129-01: beans nested in a container conversion get the same Map/ImmutableMap destinations as a root bean.
    @Test
    public void testConvert_beansInsideContainers_useMapStandIns() {
        final Map<String, ImmutableMap<String, Object>> byKey = CommonUtil.convert(Map.of("k", g134Child()),
                new TypeReference<Map<String, ImmutableMap<String, Object>>>() {
                }.type());
        assertTrue(byKey.get("k") instanceof ImmutableMap);
        assertEquals(List.of("zp", "ac"), new ArrayList<>(byKey.get("k").keySet()));

        @SuppressWarnings("rawtypes")
        final List<Map> rawMaps = CommonUtil.convert(List.of(g134Child()), new TypeReference<List<Map>>() {
        }.type());
        assertEquals(LinkedHashMap.class, rawMaps.get(0).getClass());
        assertEquals(List.of("zp", "ac"), new ArrayList<>(rawMaps.get(0).keySet()));

        final Map<?, ?>[] array = CommonUtil.convert(List.of(g134Child()), Map[].class);
        assertEquals(LinkedHashMap.class, array[0].getClass());
        assertEquals(List.of("zp", "ac"), new ArrayList<>(array[0].keySet()));
    }

    // G129-01: when reading the bean into the stand-in fails, the existing parser fallback still applies (as for a factory map).
    @Test
    public void testConvert_beanToImmutableMap_failedReadUsesParserFallback() {
        final testfixtures.ScalarContainerFactoryReview20261003Fixtures.RetryBean bean = new testfixtures.ScalarContainerFactoryReview20261003Fixtures.RetryBean();
        final ImmutableMap<String, Object> result = CommonUtil.convert(bean, ImmutableMap.class);
        assertEquals(Map.of("value", 1), result);
        assertEquals(2, bean.calls());

        final testfixtures.ScalarContainerFactoryReview20261003Fixtures.RetryBean biBean = new testfixtures.ScalarContainerFactoryReview20261003Fixtures.RetryBean();
        assertEquals(Map.of("value", 1), CommonUtil.convert(biBean, ImmutableBiMap.class));
        assertEquals(2, biBean.calls());
    }

    // ---- deep review 2026-10-16 verify G134 end ----

    // ---- deep review 2026-10-16 G154 begin ----

    /** Fixture with a java transient field, an @Transient field and a property left null. */
    public static class G154TransientBean {
        private String zeta;
        private transient String temp;
        @com.landawn.abacus.annotation.Transient
        private String marked;
        private String unset;
        private String alpha;

        public String getZeta() {
            return zeta;
        }

        public void setZeta(final String zeta) {
            this.zeta = zeta;
        }

        public String getTemp() {
            return temp;
        }

        public void setTemp(final String temp) {
            this.temp = temp;
        }

        public String getMarked() {
            return marked;
        }

        public void setMarked(final String marked) {
            this.marked = marked;
        }

        public String getUnset() {
            return unset;
        }

        public void setUnset(final String unset) {
            this.unset = unset;
        }

        public String getAlpha() {
            return alpha;
        }

        public void setAlpha(final String alpha) {
            this.alpha = alpha;
        }
    }

    private static G154TransientBean g154TransientBean() {
        final G154TransientBean bean = new G154TransientBean();
        bean.setZeta("z");
        bean.setTemp("t");
        bean.setMarked("m");
        bean.setAlpha("a");
        return bean;
    }

    // G154 (verifies G129-01): the stand-in destinations hold exactly the entries Beans.beanToMap(bean) produces (null
    // properties left out, transient ones kept), in property order for Map/ImmutableMap; r89 threw for ImmutableMap and
    // dropped the transient properties for ImmutableBiMap (type-handler text fallback).
    @Test
    public void testConvert_beanWithTransientAndNullPropertiesToStandInMaps() {
        final G154TransientBean bean = g154TransientBean();
        final List<Map.Entry<String, Object>> expected = new ArrayList<>(Beans.beanToMap(bean).entrySet());
        assertEquals(List.of("zeta", "temp", "marked", "alpha"), expected.stream().map(Map.Entry::getKey).toList());

        final Map<String, Object> exactMap = CommonUtil.convert(bean, Map.class);
        assertEquals(expected, new ArrayList<>(exactMap.entrySet()));
        final ImmutableMap<String, Object> immutableMap = CommonUtil.convert(bean, ImmutableMap.class);
        assertEquals(expected, new ArrayList<>(immutableMap.entrySet()));
        final ImmutableSortedMap<String, Object> sortedMap = CommonUtil.convert(bean, ImmutableSortedMap.class);
        assertEquals(List.of("alpha", "marked", "temp", "zeta"), new ArrayList<>(sortedMap.keySet()));

        final ImmutableBiMap<String, Object> biMap = CommonUtil.convert(bean, ImmutableBiMap.class);
        assertEquals(Beans.beanToMap(bean), biMap);
        assertEquals("temp", biMap.getByValue("t"));

        // an all-null bean gives an empty sorted map too
        final ImmutableSortedMap<String, Object> emptySorted = CommonUtil.convert(new G154TransientBean(), ImmutableSortedMap.class);
        assertTrue(emptySorted.isEmpty());
    }

    // G154 neighbours (unchanged): the other sorted/concurrent JDK map targets still use their registered factories.
    @Test
    public void testConvert_beanToSortedAndConcurrentMapTargets_unchanged() {
        final G154TransientBean bean = g154TransientBean();
        final Map<String, Object> expected = Beans.beanToMap(bean);

        final Map<String, Object> navigable = CommonUtil.convert(bean, java.util.NavigableMap.class);
        assertEquals(TreeMap.class, navigable.getClass());
        assertEquals(List.of("alpha", "marked", "temp", "zeta"), new ArrayList<>(navigable.keySet()));

        final Map<String, Object> concurrent = CommonUtil.convert(bean, java.util.concurrent.ConcurrentMap.class);
        assertEquals(java.util.concurrent.ConcurrentHashMap.class, concurrent.getClass());
        assertEquals(expected, concurrent);

        final Map<String, Object> skipList = CommonUtil.convert(bean, java.util.concurrent.ConcurrentNavigableMap.class);
        assertEquals(java.util.concurrent.ConcurrentSkipListMap.class, skipList.getClass());
        assertEquals(List.of("alpha", "marked", "temp", "zeta"), new ArrayList<>(skipList.keySet()));

        final Map<String, Object> sortedByType = CommonUtil.convert(bean, new TypeReference<java.util.SortedMap<String, Object>>() {
        }.type());
        assertEquals(TreeMap.class, sortedByType.getClass());
        assertEquals(expected, sortedByType);

        assertNull(CommonUtil.convert(null, ImmutableMap.class));
    }

    // ---- deep review 2026-10-16 G154 end ----

    // ---- deep review 2026-11-02 G030 begin ----

    // G030-01 (pin): exact-wrapper elements stored directly into a primitive array target; values, nulls and mixed elements unchanged.
    @Test
    public void testConvert_wrapperElementsToPrimitiveArray_pinned() {
        assertArrayEquals(new int[0], CommonUtil.convert(new ArrayList<Integer>(), int[].class));
        assertArrayEquals(new int[] { 7 }, CommonUtil.convert(List.of(7), int[].class));
        assertArrayEquals(new int[] { Integer.MIN_VALUE, 0, Integer.MAX_VALUE },
                CommonUtil.convert(Arrays.asList(Integer.MIN_VALUE, null, Integer.MAX_VALUE), int[].class));
        assertArrayEquals(new int[] { 1, 0, 3 }, CommonUtil.convert(new Integer[] { 1, null, 3 }, int[].class));
        assertArrayEquals(new int[] { 1, 2, 3 }, CommonUtil.convert(new java.util.LinkedList<>(Arrays.asList(1, 2L, "3")), int[].class));
        assertArrayEquals(new int[] { 4, 5 }, CommonUtil.convert(Arrays.asList(4, 5), TypeFactory.getType(int[].class)));
        assertArrayEquals(new long[] { Long.MIN_VALUE, 0L, 9L }, CommonUtil.convert(Arrays.asList(Long.MIN_VALUE, null, 9), long[].class));
        assertArrayEquals(new short[] { Short.MIN_VALUE, 2 }, CommonUtil.convert(Arrays.asList(Short.MIN_VALUE, (short) 2), short[].class));
        assertArrayEquals(new byte[] { Byte.MAX_VALUE, -1 }, CommonUtil.convert(Arrays.asList(Byte.MAX_VALUE, (byte) -1), byte[].class));
        assertArrayEquals(new boolean[] { true, false, false }, CommonUtil.convert(Arrays.asList(true, null, Boolean.FALSE), boolean[].class));
        assertArrayEquals(new char[] { 'a', '\0', '\uD800', '\uffff', '7' },
                CommonUtil.convert(Arrays.asList('a', '\0', '\uD800', '\uffff', '7'), char[].class));

        // floating-point bit patterns (NaN payloads, -0.0) are kept
        final double[] doubles = CommonUtil.convert(Arrays.asList(-0.0, Double.longBitsToDouble(0x7ff8000000000123L), Double.NEGATIVE_INFINITY),
                double[].class);
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(doubles[0]));
        assertEquals(0x7ff8000000000123L, Double.doubleToRawLongBits(doubles[1]));
        assertEquals(Double.NEGATIVE_INFINITY, doubles[2]);
        final float[] floats = CommonUtil.convert(Arrays.asList(-0.0f, Float.intBitsToFloat(0x7fc00123)), float[].class);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(floats[0]));
        assertEquals(0x7fc00123, Float.floatToRawIntBits(floats[1]));

        // elements that are not the exact wrapper still take the full conversion, with its exceptions
        assertThrows(ArithmeticException.class, () -> CommonUtil.convert(Arrays.asList(1, Long.MAX_VALUE), int[].class));
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert(Arrays.asList(1, "x"), int[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(Arrays.asList(true, 2), boolean[].class));
        assertArrayEquals(new double[] { 1.0, 2.5 }, CommonUtil.convert(Arrays.asList(1, 2.5f), double[].class));

        // nested primitive arrays and map values
        final int[][] nested = CommonUtil.convert(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3)), int[][].class);
        assertArrayEquals(new int[] { 1, 2 }, nested[0]);
        assertArrayEquals(new int[] { 3 }, nested[1]);
        final Map<String, Object> source = new LinkedHashMap<>();
        source.put("a", Arrays.asList(1, 2));
        final Map<String, int[]> converted = CommonUtil.convert(source, new TypeReference<Map<String, int[]>>() {
        }.type());
        assertArrayEquals(new int[] { 1, 2 }, converted.get("a"));
    }

    // ---- deep review 2026-11-02 G030 end ----
}
