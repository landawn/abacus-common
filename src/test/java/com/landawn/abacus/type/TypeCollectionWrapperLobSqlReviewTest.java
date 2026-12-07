package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.RowId;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Struct;
import java.sql.Types;
import java.util.AbstractMap;
import java.util.AbstractQueue;
import java.util.Currency;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ForwardingListMultimap;
import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMultiset;
import com.google.common.collect.ListMultimap;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableBiMap;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.ImmutableSortedMap;
import com.landawn.abacus.util.ImmutableSortedSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.MutableChar;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Range;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalChar;

@Tag("unit")
class TypeCollectionWrapperLobSqlReviewTest extends TestBase {

    public enum SampleColor {
        RED, BLUE
    }

    public enum NullValuedEnum {
        PRESENT("ok"), NULL_VAL(null);

        private final String wire;

        NullValuedEnum(final String wire) {
            this.wire = wire;
        }

        @com.fasterxml.jackson.annotation.JsonValue
        public String wire() {
            return wire;
        }
    }

    public static class CountingInitBean implements Comparable<CountingInitBean> {
        static final AtomicInteger INIT_COUNT = new AtomicInteger();
        private int id;

        public CountingInitBean() {
            INIT_COUNT.incrementAndGet();
        }

        public CountingInitBean(final int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        @Override
        public int compareTo(final CountingInitBean o) {
            return Integer.compare(this.id, o.id);
        }
    }

    public static final class CustomFactoryMultimap<K, V> extends ForwardingListMultimap<K, V> {
        private final ListMultimap<K, V> delegate = ArrayListMultimap.create();

        private CustomFactoryMultimap() {
        }

        public static <K, V> CustomFactoryMultimap<K, V> create() {
            return new CustomFactoryMultimap<>();
        }

        @Override
        protected ListMultimap<K, V> delegate() {
            return delegate;
        }
    }

    public static final class NonComparableSeq implements CharSequence {
        private final String s;

        public NonComparableSeq(final String s) {
            this.s = s;
        }

        @Override
        public int length() {
            return s.length();
        }

        @Override
        public char charAt(final int index) {
            return s.charAt(index);
        }

        @Override
        public CharSequence subSequence(final int start, final int end) {
            return s.subSequence(start, end);
        }

        @Override
        public String toString() {
            return s;
        }
    }

    @Test
    void collectionMapEntryBeanGuavaAndEnumFixes() {
        assertInstanceOf(ImmutableBiMap.class, Type.of(ImmutableBiMap.class).valueOf("{}"));
        final Type<EnumMap<SampleColor, Integer>> enumMapType = Type
                .of("java.util.EnumMap<com.landawn.abacus.type.TypeCollectionWrapperLobSqlReviewTest$SampleColor, Integer>");
        assertEquals(0, enumMapType.valueOf("{}").size());

        assertInstanceOf(ImmutableCollection.class, Type.of(ImmutableCollection.class).valueOf("[]"));
        assertInstanceOf(java.util.Queue.class, Type.of(java.util.Queue.class).valueOf("[]"));

        final Type<ImmutableSortedMap<BigDecimal, Integer>> sortedMapType = Type.of("ImmutableSortedMap<BigDecimal, Integer>");
        final ImmutableSortedMap<BigDecimal, Integer> sortedMap = sortedMapType.valueOf("{\"1.00\": 1, \"1.0\": 2}");
        assertEquals(1, sortedMap.size());
        assertEquals(2, sortedMap.get(new BigDecimal("1.0")));

        final Type<ImmutableSortedSet<BigDecimal>> sortedSetType = Type.of("ImmutableSortedSet<BigDecimal>");
        assertEquals(1, sortedSetType.valueOf("[1.00, 1.0]").size());

        assertThrows(IllegalArgumentException.class, () -> Type.of("Clazz<? extends com.nosuch.Missing>"));
        assertThrows(IllegalArgumentException.class, () -> Type.of("Clazz<? super com.nosuch.Missing>"));
        assertThrows(IllegalArgumentException.class, () -> Type.of("Clazz<com.nosuch.Missing[]>"));
        assertEquals(Object.class, ((ClazzType) (Type<?>) Type.of("Clazz< ? >")).parameterClass());

        final Type<Map.Entry<List<String>, Integer>> entryType = Type.of("Map.Entry<List<String>, Integer>");
        final Map.Entry<List<String>, Integer> entry = new AbstractMap.SimpleEntry<>(List.of("a", "b"), 9);
        final Map.Entry<List<String>, Integer> restoredEntry = entryType.valueOf(entryType.stringOf(entry));
        assertEquals(List.of("a", "b"), restoredEntry.getKey());
        assertEquals(9, restoredEntry.getValue());

        final Type<AbstractMap.SimpleImmutableEntry<List<String>, Integer>> immEntryType = Type.of("Map.ImmutableEntry<List<String>, Integer>");
        final AbstractMap.SimpleImmutableEntry<List<String>, Integer> restoredImmEntry = immEntryType
                .valueOf(immEntryType.stringOf(new AbstractMap.SimpleImmutableEntry<>(List.of("x", "y"), 5)));
        assertEquals(List.of("x", "y"), restoredImmEntry.getKey());
        assertEquals(5, restoredImmEntry.getValue());

        CountingInitBean.INIT_COUNT.set(0);
        assertNull(Type.of(CountingInitBean.class).valueOf("   "));
        assertEquals(0, CountingInitBean.INIT_COUNT.get());

        assertTrue(Type.of(ImmutableListMultimap.class).isImmutable());
        assertFalse(Type.of(ArrayListMultimap.class).isImmutable());
        assertTrue(Type.of(ImmutableMultiset.class).isImmutable());
        assertFalse(Type.of(HashMultiset.class).isImmutable());

        final Type<CustomFactoryMultimap<String, Integer>> customMultimapType = Type
                .of("com.landawn.abacus.type.TypeCollectionWrapperLobSqlReviewTest$CustomFactoryMultimap<String, Integer>");
        final CustomFactoryMultimap<String, Integer> parsedMultimap = customMultimapType.valueOf("{\"k\": [1, 2]}");
        assertEquals(List.of(1, 2), parsedMultimap.get("k"));

        assertSame(NullValuedEnum.NULL_VAL, Type.of(NullValuedEnum.class).valueOf((Object) NullValuedEnum.NULL_VAL));
    }

    @Test
    void tupleRangeOptionalNullableHolderAndMutableCharFixes() throws Exception {
        final Type<Pair<Boolean, String>> pairType = Type.of("Pair<BooleanInt, String>");
        assertEquals("[\"1\", \"ok\"]", pairType.stringOf(Pair.of(Boolean.TRUE, "ok")));

        final Type<Triple<Boolean, Boolean, String>> tripleType = Type.of("Triple<BooleanInt, BooleanInt, String>");
        assertEquals("[\"1\", \"0\", \"ok\"]", tripleType.stringOf(Triple.of(Boolean.TRUE, Boolean.FALSE, "ok")));

        final Type<Tuple2<Boolean, String>> tuple2Type = Type.of("Tuple2<BooleanInt, String>");
        assertEquals("[\"1\", \"ok\"]", tuple2Type.stringOf(Tuple.of(Boolean.TRUE, "ok")));

        final Type<Indexed<Boolean>> indexedType = Type.of("Indexed<BooleanInt>");
        assertEquals("[7, \"1\"]", indexedType.stringOf(Indexed.of(Boolean.TRUE, 7)));

        final Type<Range<CountingInitBean>> rangeBeanType = Type.of("Range<com.landawn.abacus.type.TypeCollectionWrapperLobSqlReviewTest$CountingInitBean>");
        final Range<CountingInitBean> beanRange = Range.closed(new CountingInitBean(1), new CountingInitBean(5));
        final String rangeStr = rangeBeanType.stringOf(beanRange);
        final Range<CountingInitBean> restoredRange = rangeBeanType.valueOf(rangeStr);
        assertEquals(1, restoredRange.lowerEndpoint().getId());
        assertEquals(5, restoredRange.upperEndpoint().getId());

        final java.io.Writer failingFlushWriter = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
                throw new java.io.IOException("sink-flush-failed");
            }

            @Override
            public void flush() throws java.io.IOException {
                throw new java.io.IOException("sink-flush-failed");
            }

            @Override
            public void close() {
            }
        };
        final Clob failingClob = mock(Clob.class);
        when(failingClob.length()).thenThrow(new SQLException("boom"));
        final Type<Pair<String, Clob>> failingPairType = Type.of("Pair<String, Clob>");
        final UncheckedSQLException primaryFailure = assertThrows(UncheckedSQLException.class,
                () -> failingPairType.appendTo(failingFlushWriter, Pair.of("prefix", failingClob)));
        assertEquals(1, primaryFailure.getSuppressed().length);

        final Type<Nullable<String>> nullableStrType = Type.of("Nullable<String>");
        final Nullable<String> presentNull = nullableStrType.valueOf((Object) Nullable.of(null));
        assertTrue(presentNull.isPresent());
        assertNull(presentNull.get());

        assertEquals(Optional.of(42), Type.<Optional<Object>> of("Optional<Object>").valueOf((Object) 42));
        assertEquals(java.util.Optional.of(42), Type.<java.util.Optional<Object>> of("JdkOptional<Object>").valueOf((Object) 42));
        assertEquals(Nullable.of(42), Type.<Nullable<Object>> of("Nullable<Object>").valueOf((Object) 42));
        assertEquals(Holder.of(42), Type.<Holder<Object>> of("Holder<Object>").valueOf((Object) 42));

        assertFalse(Type.of("Optional<Integer>").isCsvQuoteRequired());
        assertTrue(Type.of("Optional<String>").isCsvQuoteRequired());
        assertFalse(Type.of("JdkOptional<Integer>").isCsvQuoteRequired());
        assertFalse(Type.of("Nullable<Integer>").isCsvQuoteRequired());
        assertFalse(Type.of("Holder<Integer>").isCsvQuoteRequired());

        final ResultSet rs = mock(ResultSet.class);
        when(rs.getInt(1)).thenReturn(0);
        when(rs.wasNull()).thenReturn(true);
        assertTrue(Type.<Optional<Integer>> of("Optional<int>").get(rs, 1).isEmpty());
        assertTrue(Type.<java.util.Optional<Integer>> of("JdkOptional<int>").get(rs, 1).isEmpty());

        final PreparedStatement ps = mock(PreparedStatement.class);
        Type.<Optional<Integer>> of("Optional<Integer>").set(ps, 1, Optional.empty(), Types.INTEGER);
        verify(ps).setNull(1, Types.INTEGER);

        final StringWriter xmlSw = new StringWriter();
        final BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter(xmlSw);
        try {
            Type.of(MutableChar.class).serializeTo(xmlWriter, MutableChar.of('\''), new XmlSerConfig().setCharQuotation('\''));
            Type.of(OptionalChar.class).serializeTo(xmlWriter, OptionalChar.of('\''), new XmlSerConfig().setCharQuotation('\''));
            xmlWriter.flush();
        } finally {
            Objectory.recycle(xmlWriter);
        }
        assertFalse(xmlSw.toString().contains("\\'"), xmlSw.toString());
    }

    @Test
    void sqlLobStreamMiscIdentityPasswordAndByteBufferFixes() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new SQLXMLType((Class<? extends SQLXML>) null));
        assertThrows(IllegalArgumentException.class, () -> new SQLArrayType((Class<? extends Array>) null));
        assertThrows(IllegalArgumentException.class, () -> new RefType((Class<? extends Ref>) null));
        assertThrows(IllegalArgumentException.class, () -> new RowIdType((Class<? extends RowId>) null));
        assertThrows(IllegalArgumentException.class, () -> new StructType((Class<? extends Struct>) null));

        assertThrows(UnsupportedOperationException.class, () -> Type.of(SQLXML.class).valueOf((Object) "foreign"));
        assertThrows(UnsupportedOperationException.class, () -> Type.of(Array.class).valueOf((Object) "foreign"));
        assertThrows(UnsupportedOperationException.class, () -> Type.of(Ref.class).valueOf((Object) "foreign"));
        assertThrows(UnsupportedOperationException.class, () -> Type.of(RowId.class).valueOf((Object) "foreign"));
        assertThrows(UnsupportedOperationException.class, () -> Type.of(Struct.class).valueOf((Object) "foreign"));

        final StringWriter sw = new StringWriter();
        Type.of(SQLXML.class).appendTo(sw, null);
        assertEquals("null", sw.toString());
        assertThrows(NullPointerException.class, () -> Type.of(SQLXML.class).serializeTo(null, null, null));

        final Clob negativeClob = mock(Clob.class);
        when(negativeClob.length()).thenReturn(-1L);
        assertThrows(UncheckedSQLException.class, () -> Type.of(Clob.class).stringOf(negativeClob));
        verify(negativeClob).free();

        final NClob negativeNClob = mock(NClob.class);
        when(negativeNClob.length()).thenReturn(-1L);
        assertThrows(UncheckedSQLException.class, () -> Type.of(NClob.class).stringOf(negativeNClob));
        verify(negativeNClob).free();

        final Clob unfreedClob = mock(Clob.class);
        assertThrows(NullPointerException.class, () -> Type.of(Clob.class).appendTo(null, unfreedClob));
        assertThrows(NullPointerException.class, () -> Type.of(Clob.class).serializeTo(null, unfreedClob, null));
        verify(unfreedClob, never()).free();

        final NClob unfreedNClob = mock(NClob.class);
        assertThrows(NullPointerException.class, () -> Type.of(NClob.class).appendTo(null, unfreedNClob));
        verify(unfreedNClob, never()).free();

        final StringWriter blobJsonSw = new StringWriter();
        final BufferedJsonWriter jsonWriter = Objectory.createBufferedJsonWriter(blobJsonSw);
        try {
            assertThrows(UnsupportedOperationException.class, () -> Type.of(Blob.class).serializeTo(jsonWriter, mock(Blob.class), new JsonSerConfig()));
            jsonWriter.flush();
        } finally {
            Objectory.recycle(jsonWriter);
        }
        assertEquals("", blobJsonSw.toString());

        assertThrows(NullPointerException.class, () -> Type.of(Reader.class).serializeTo(null, new StringReader(""), null));
        assertThrows(NullPointerException.class, () -> Type.of(InputStream.class).serializeTo(null, new ByteArrayInputStream(new byte[0]), null));
        assertThrows(NullPointerException.class, () -> Type.of("AsciiStream").serializeTo(null, new ByteArrayInputStream(new byte[0]), null));
        assertThrows(NullPointerException.class, () -> Type.of("ClobAsciiStream").serializeTo(null, new ByteArrayInputStream(new byte[0]), null));

        final StringWriter streamJsonSw = new StringWriter();
        final BufferedJsonWriter streamJsonWriter = Objectory.createBufferedJsonWriter(streamJsonSw);
        try {
            Type.<InputStream> of("BinaryStream").serializeTo(streamJsonWriter, new ByteArrayInputStream("abc".getBytes()), new JsonSerConfig());
            streamJsonWriter.flush();
        } finally {
            Objectory.recycle(streamJsonWriter);
        }
        assertEquals("\"abc\"", streamJsonSw.toString());

        final StringWriter appendStreamSw = new StringWriter();
        Type.of(InputStream.class).appendTo(appendStreamSw, new ByteArrayInputStream("streamed".getBytes()));
        assertEquals("streamed", appendStreamSw.toString());

        final URL spaceUrl = new URL("https://example.com/a path");
        assertSame(spaceUrl, Type.of(URL.class).valueOf((Object) spaceUrl));
        final UUID uuid = UUID.randomUUID();
        assertSame(uuid, Type.of(UUID.class).valueOf((Object) uuid));
        final URI uri = URI.create("https://example.com/x");
        assertSame(uri, Type.of(URI.class).valueOf((Object) uri));
        final Currency usd = Currency.getInstance("USD");
        assertSame(usd, Type.of(Currency.class).valueOf((Object) usd));
        final ObjectId oid = new ObjectId();
        assertSame(oid, Type.of(ObjectId.class).valueOf((Object) oid));

        assertNotEquals(Type.of("Password"), Type.of("Password(MD5)"));
        assertThrows(IndexOutOfBoundsException.class, () -> Type.of(String.class).valueOf(new char[0], 0, 5));
        assertFalse(new AbstractCharSequenceType<NonComparableSeq>("NonComparableSeq") {
            @Override
            public Class<NonComparableSeq> javaType() {
                return NonComparableSeq.class;
            }

            @Override
            public String stringOf(final NonComparableSeq x) {
                return x == null ? null : x.toString();
            }

            @Override
            public NonComparableSeq valueOf(final String str) {
                return str == null ? null : new NonComparableSeq(str);
            }
        }.isComparable());

        final ByteBuffer buf = ByteBuffer.allocate(5);
        buf.put(new byte[] { 10, 20, 30 });
        final Type<ByteBuffer> bbType = Type.of(ByteBuffer.class);
        final ByteBuffer copied = bbType.valueOf((Object) buf);
        assertEquals(3, buf.position());
        assertEquals(3, copied.position());
        assertArrayEquals(new byte[] { 10, 20, 30 }, ByteBufferType.byteArrayOf(copied));
    }

    private static final class ResultSetClobStub {
        final ResultSet rs = mock(ResultSet.class);

        ResultSetClobStub(final Clob clob) throws SQLException {
            when(rs.getObject(1)).thenReturn(clob);
        }
    }
}
