package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Pair;

public class HolderTypeTest extends TestBase {

    @Test
    public void deepContainerFailureClearsBothActivePaths() throws IOException {
        final Type<Pair<Object, Object>> type = Type.of("Pair<Object, Object>");
        final Pair<Object, Object> leaf = Pair.of(1, 2);
        Object nested = leaf;
        for (int i = 0; i < 255; i++) {
            nested = Holder.of(nested);
        }
        final Pair<Object, Object> root = Pair.of(nested, 3);

        assertThrows(ParsingException.class, () -> type.stringOf(root));
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringBuilder(), root));

        // Reuse the object rejected at the depth boundary as well as its ancestor on the same thread.
        root.setLeft(leaf);
        assertEquals("[[1, 2], 3]", type.stringOf(root));
        final StringBuilder text = new StringBuilder();
        type.appendTo(text, root);
        assertEquals("[[1, 2], 3]", text.toString());
    }

    // R05 review (2026-09-08): OptionalType, JdkOptionalType and NullableType were given the Object-slot runtime
    // dispatch in appendTo; HolderType - the fourth single-slot wrapper, whose serializeTo was rewritten onto
    // AbstractTupleType.serializeSlot in the same commit - was missed, so a Holder<Object> holding a map or a
    // collection appended ObjectType's JSON stringOf form ({"k": 1}) instead of the toString()-style form ({k:1})
    // its own serializeTo, its three siblings, and the bare value's handler all produce.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void reviewFixes20260908_appendToObjectSlotUsesRuntimeType() throws IOException {
        final Type objectSlot = Type.of("Holder<Object>");
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", 1);
        map.put("s", "v");
        final List<Object> list = new ArrayList<>(Arrays.asList(1, "a"));

        assertEquals("{k:1, s:v}", appendToString(objectSlot, Holder.of(map)));
        assertEquals("[1, a]", appendToString(objectSlot, Holder.of(list)));

        // an Object slot must append exactly what the bare value's own handler appends
        for (final Object value : new Object[] { map, list, new int[] { 1, 2 }, 7, 1.5d, true, "q", Pair.of(1, "a") }) {
            final Type runtimeType = Type.of(value.getClass());

            assertEquals(appendToString(runtimeType, value), appendToString(objectSlot, Holder.of(value)), "value " + value);
        }

        // ... and it agrees with the three sibling single-slot wrappers on the same value
        for (final String wrapper : new String[] { "Optional<Object>", "Nullable<Object>", "JdkOptional<Object>" }) {
            assertEquals(appendToString(objectSlot, Holder.of(map)), appendToString(Type.of(wrapper), wrap(wrapper, map)), wrapper);
        }

        // a declared (non-Object) element type keeps its own handler
        assertEquals("{k:1, s:v}", appendToString(Type.of("Holder<Map<String, Object>>"), Holder.of(map)));
        assertEquals("3", appendToString(Type.of("Holder<Integer>"), Holder.of(3)));

        // null holder / null value still write the null literal
        assertEquals("null", appendToString(objectSlot, Holder.of(null)));
        assertEquals("null", appendToString(objectSlot, null));
    }

    private static Object wrap(final String wrapper, final Object value) {
        if (wrapper.startsWith("JdkOptional")) {
            return java.util.Optional.of(value);
        } else if (wrapper.startsWith("Nullable")) {
            return com.landawn.abacus.util.u.Nullable.of(value);
        }

        return com.landawn.abacus.util.u.Optional.of(value);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String appendToString(final Type type, final Object value) throws IOException {
        final StringBuilder sb = new StringBuilder();
        type.appendTo(sb, value);
        return sb.toString();
    }

    @Test
    public void testValueOfObject_allBranches() {
        final Type<Holder<Integer>> intHolderType = Type.of("Holder<Integer>");
        final Type<Holder<Long>> longHolderType = Type.of("Holder<Long>");
        final Type<Holder<List<Integer>>> listHolderType = Type.of("Holder<List<Integer>>");
        final HolderType<Integer> primitiveIntHolderType = new HolderType<>("int");

        // null input -> Holder holding null
        final Holder<Integer> fromNull = intHolderType.valueOf((Object) null);
        assertTrue(fromNull.isNull());
        assertNull(fromNull.value());

        // Holder input: null-holding, same type, type conversion, and parameterized element conversion
        final Holder<Integer> fromNullHolder = intHolderType.valueOf((Object) Holder.of(null));
        assertTrue(fromNullHolder.isNull());
        assertEquals(42, intHolderType.valueOf((Object) Holder.of(42)).value());
        assertEquals(42, intHolderType.valueOf((Object) Holder.of("42")).value());
        assertEquals(7L, longHolderType.valueOf((Object) Holder.of(7)).value());
        assertEquals(List.of(1, 2), listHolderType.valueOf((Object) Holder.of(List.of("1", "2"))).value());

        // String dispatch
        assertEquals(42, intHolderType.valueOf((Object) "42").value());
        assertTrue(intHolderType.valueOf((Object) "").isNull());
        assertThrows(NumberFormatException.class, () -> intHolderType.valueOf((Object) "not-a-number"));

        // Direct matching non-parameterized instance
        assertEquals(42, intHolderType.valueOf((Object) 42).value());

        // Fallback elementType.valueOf(obj) for non-matching type and parameterized element type
        assertEquals(42L, longHolderType.valueOf((Object) 42).value());
        assertEquals(List.of(3, 4), listHolderType.valueOf((Object) List.of("3", "4")).value());
        assertEquals(List.of(5, 6), listHolderType.valueOf((Object) "[5, 6]").value());

        // Primitive element type (boxedElementClass = Integer.class)
        assertTrue(primitiveIntHolderType.valueOf((Object) null).isNull());
        assertTrue(primitiveIntHolderType.valueOf((Object) Holder.of(null)).isNull());
        assertEquals(7, primitiveIntHolderType.valueOf((Object) Holder.of(7)).value());
        assertEquals(9, primitiveIntHolderType.valueOf((Object) Holder.of("9")).value());
        assertEquals(11, primitiveIntHolderType.valueOf((Object) 11).value());
        assertEquals(13, primitiveIntHolderType.valueOf((Object) "13").value());
        assertEquals(15, primitiveIntHolderType.valueOf((Object) 15L).value());
    }

    @Test
    public void testGetResultSet_primitiveElementUsesBoxedElementClass() throws SQLException {
        final HolderType<Integer> primitiveIntHolderType = new HolderType<>("int");
        final ResultSet rs = mock(ResultSet.class);

        when(rs.getInt(1)).thenReturn(0);
        when(rs.getInt("val")).thenReturn(0);
        when(rs.wasNull()).thenReturn(true);
        assertTrue(primitiveIntHolderType.get(rs, 1).isNull());
        assertTrue(primitiveIntHolderType.get(rs, "val").isNull());

        when(rs.wasNull()).thenReturn(false);
        final Holder<Integer> zeroByIdx = primitiveIntHolderType.get(rs, 1);
        final Holder<Integer> zeroByName = primitiveIntHolderType.get(rs, "val");
        assertFalse(zeroByIdx.isNull());
        assertFalse(zeroByName.isNull());
        assertEquals(0, zeroByIdx.value());
        assertEquals(0, zeroByName.value());

        when(rs.getInt(1)).thenReturn(42);
        when(rs.getInt("val")).thenReturn(42);
        assertEquals(42, primitiveIntHolderType.get(rs, 1).value());
        assertEquals(42, primitiveIntHolderType.get(rs, "val").value());
    }

    @Test
    public void testSetWithSqlTypeOrLength_forwardsToElementHandler() throws SQLException {
        final Type<Holder<InputStream>> streamHolderType = Type.of("Holder<InputStream>");
        final Type<Holder<Object>> objectHolderType = Type.of("Holder<Object>");
        final InputStream stream = new ByteArrayInputStream(new byte[] { 1, 2, 3, 4, 5 });

        final PreparedStatement ps = mock(PreparedStatement.class);
        streamHolderType.set(ps, 1, Holder.of(stream), 5);
        streamHolderType.set(ps, 2, Holder.of(null), 5);
        streamHolderType.set(ps, 3, null, 5);
        verify(ps).setBinaryStream(1, stream, 5);
        verify(ps).setBinaryStream(2, null, 5);
        verify(ps).setBinaryStream(3, null, 5);

        objectHolderType.set(ps, 4, Holder.of("abc"), Types.VARCHAR);
        objectHolderType.set(ps, 5, Holder.of(null), Types.VARCHAR);
        objectHolderType.set(ps, 6, null, Types.VARCHAR);
        verify(ps).setObject(4, "abc", Types.VARCHAR);
        verify(ps).setObject(5, null, Types.VARCHAR);
        verify(ps).setObject(6, null, Types.VARCHAR);

        final CallableStatement cs = mock(CallableStatement.class);
        streamHolderType.set(cs, "s1", Holder.of(stream), 5);
        streamHolderType.set(cs, "s2", Holder.of(null), 5);
        streamHolderType.set(cs, "s3", null, 5);
        verify(cs).setBinaryStream("s1", stream, 5);
        verify(cs).setBinaryStream("s2", null, 5);
        verify(cs).setBinaryStream("s3", null, 5);

        objectHolderType.set(cs, "o1", Holder.of("abc"), Types.VARCHAR);
        objectHolderType.set(cs, "o2", Holder.of(null), Types.VARCHAR);
        objectHolderType.set(cs, "o3", null, Types.VARCHAR);
        verify(cs).setObject("o1", "abc", Types.VARCHAR);
        verify(cs).setObject("o2", null, Types.VARCHAR);
        verify(cs).setObject("o3", null, Types.VARCHAR);
    }

    @Test
    public void testReviewS15_primitiveWrapperUnwrappingCycleGuardsAndWrapperScalarCoercions() throws Exception {
        // S15-01: Optional, JdkOptional, Nullable, and Holder unwrap all primitive optional wrappers unless elementType is itself a wrapper
        assertEquals(com.landawn.abacus.util.u.Optional.of(true), TypeFactory.<com.landawn.abacus.util.u.Optional<Boolean>> getType("Optional<Boolean>")
                .valueOf((Object) com.landawn.abacus.util.u.OptionalBoolean.of(true)));
        assertEquals(com.landawn.abacus.util.u.Optional.empty(), TypeFactory.<com.landawn.abacus.util.u.Optional<Boolean>> getType("Optional<Boolean>")
                .valueOf((Object) com.landawn.abacus.util.u.OptionalBoolean.empty()));
        assertEquals(java.util.Optional.of(true),
                TypeFactory.<java.util.Optional<Boolean>> getType("JdkOptional<Boolean>").valueOf((Object) com.landawn.abacus.util.u.OptionalBoolean.of(true)));
        assertEquals(com.landawn.abacus.util.u.Nullable.empty(), TypeFactory.<com.landawn.abacus.util.u.Nullable<Integer>> getType("Nullable<Integer>")
                .valueOf((Object) com.landawn.abacus.util.u.OptionalInt.empty()));
        assertEquals(com.landawn.abacus.util.u.Nullable.empty(),
                TypeFactory.<com.landawn.abacus.util.u.Nullable<Integer>> getType("Nullable<Integer>").valueOf((Object) java.util.OptionalInt.empty()));
        assertEquals(com.landawn.abacus.util.u.Optional.of('\u0005'), TypeFactory.<com.landawn.abacus.util.u.Optional<Character>> getType("Optional<Character>")
                .valueOf((Object) com.landawn.abacus.util.u.OptionalInt.of(5)));
        assertEquals(com.landawn.abacus.util.u.Optional.of(42), TypeFactory.<com.landawn.abacus.util.u.Optional<Object>> getType("Optional<Object>")
                .valueOf((Object) com.landawn.abacus.util.u.OptionalInt.of(42)));
        assertEquals(com.landawn.abacus.util.u.Optional.of(com.landawn.abacus.util.u.OptionalInt.empty()),
                TypeFactory.<com.landawn.abacus.util.u.Optional<com.landawn.abacus.util.u.OptionalInt>> getType("Optional<OptionalInt>")
                        .valueOf((Object) com.landawn.abacus.util.u.OptionalInt.empty()));
        assertTrue(TypeFactory.<Holder<Boolean>> getType("Holder<Boolean>").valueOf((Object) com.landawn.abacus.util.u.OptionalBoolean.empty()).isNull());

        // S15-02: Cyclic Holder, Pair, and Triple fail deterministically (or write null with circularReferenceSupported=true)
        final Holder<Object> cyclicHolder = new Holder<>();
        cyclicHolder.setValue(cyclicHolder);
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicHolder)));
        assertEquals("[null]", com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicHolder),
                com.landawn.abacus.parser.JsonSerConfig.create().setCircularReferenceSupported(true)));
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> TypeFactory.<Holder<Object>> getType("Holder<Object>").stringOf(cyclicHolder));
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.<Holder<Object>> getType("Holder<Object>").appendTo(new StringBuilder(), cyclicHolder));

        final com.landawn.abacus.util.Pair<Object, Object> cyclicPair = com.landawn.abacus.util.Pair.of(null, "ok");
        cyclicPair.setLeft(com.landawn.abacus.util.Tuple.of(cyclicPair));
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicPair)));
        assertEquals("[[[null], \"ok\"]]", com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicPair),
                com.landawn.abacus.parser.JsonSerConfig.create().setCircularReferenceSupported(true)));
        assertThrows(IllegalArgumentException.class,
                () -> TypeFactory.<com.landawn.abacus.util.Pair<Object, Object>> getType("Pair<Object, Object>").appendTo(new StringBuilder(), cyclicPair));

        final com.landawn.abacus.util.Triple<Object, Object, Object> cyclicTriple = com.landawn.abacus.util.Triple.of("a", null, "b");
        cyclicTriple.setMiddle(cyclicTriple);
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicTriple)));
        assertEquals("[[\"a\", null, \"b\"]]", com.landawn.abacus.util.N.toJson(java.util.List.of(cyclicTriple),
                com.landawn.abacus.parser.JsonSerConfig.create().setCircularReferenceSupported(true)));

        // Non-cyclic DAG sharing the same Pair twice must still serialize both branches cleanly
        final com.landawn.abacus.util.Pair<String, Integer> shared = com.landawn.abacus.util.Pair.of("k", 1);
        assertEquals("[[\"k\", 1], [\"k\", 1]]", com.landawn.abacus.util.N.toJson(java.util.List.of(shared, shared)));

        // S15-03: OptionalCharType & MutableCharType unwrap optional/holder wrappers before Character conversion
        assertEquals(com.landawn.abacus.util.u.OptionalChar.of('\u0005'),
                Type.of(com.landawn.abacus.util.u.OptionalChar.class).valueOf((Object) com.landawn.abacus.util.u.Optional.of(5)));
        assertEquals(com.landawn.abacus.util.u.OptionalChar.of('B'),
                Type.of(com.landawn.abacus.util.u.OptionalChar.class).valueOf((Object) com.landawn.abacus.util.u.OptionalDouble.of(66.0)));
        assertEquals('\u0005', Type.of(com.landawn.abacus.util.MutableChar.class).valueOf((Object) com.landawn.abacus.util.u.OptionalInt.of(5)).value());

        // S15-04: AtomicBooleanType, MutableBooleanType, OptionalBooleanType reject wrapped disallowed Numbers
        assertThrows(IllegalArgumentException.class,
                () -> Type.of(java.util.concurrent.atomic.AtomicBoolean.class).valueOf((Object) com.landawn.abacus.util.u.Optional.of(1L)));
        assertThrows(IllegalArgumentException.class,
                () -> Type.of(com.landawn.abacus.util.MutableBoolean.class).valueOf((Object) com.landawn.abacus.util.u.OptionalLong.of(1L)));
        assertThrows(IllegalArgumentException.class,
                () -> Type.of(com.landawn.abacus.util.u.OptionalBoolean.class).valueOf((Object) Holder.of(java.math.BigInteger.ONE)));
        assertEquals(com.landawn.abacus.util.u.OptionalBoolean.of(true),
                Type.of(com.landawn.abacus.util.u.OptionalBoolean.class).valueOf((Object) com.landawn.abacus.util.u.OptionalInt.of(1)));

        // S15-05: Primitive-long wrappers convert Date/Instant/ZonedDateTime/OffsetDateTime/LocalDateTime to epoch millis
        final java.time.Instant inst = java.time.Instant.ofEpochMilli(5000L);
        assertEquals(com.landawn.abacus.util.u.OptionalLong.of(5000L), Type.of(com.landawn.abacus.util.u.OptionalLong.class).valueOf((Object) inst));
        assertEquals(java.util.OptionalLong.of(5000L), Type.of(java.util.OptionalLong.class).valueOf((Object) com.landawn.abacus.util.u.Optional.of(inst)));
        assertEquals(5000L, Type.of(com.landawn.abacus.util.MutableLong.class).valueOf((Object) new java.util.Date(5000L)).value());
        assertEquals(5000L, Type.of(java.util.concurrent.atomic.AtomicLong.class).valueOf((Object) inst).get());
        assertEquals(com.landawn.abacus.util.u.OptionalInt.of(7),
                Type.of(com.landawn.abacus.util.u.OptionalInt.class).valueOf((Object) java.util.OptionalInt.of(7)));
    }
}
