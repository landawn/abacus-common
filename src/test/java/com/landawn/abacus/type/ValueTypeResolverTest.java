/*
 * Copyright (C) 2026 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.TypeReference;

@Tag("unit")
public class ValueTypeResolverTest extends TestBase {

    abstract static class ConsumerLists {
        List<? super Integer> integers;
        List<? super Number> numbers;

        abstract List<? super Integer> getIntegers();

        abstract List<? super Number> getNumbers();

        abstract List<?> getUnknown();
    }

    @Test
    void getterLowerBoundsAreContravariant() throws ReflectiveOperationException {
        final Class<?> cls = ConsumerLists.class;
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(cls, cls.getDeclaredField("integers"), cls.getDeclaredMethod("getNumbers")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(cls, cls.getDeclaredField("numbers"), cls.getDeclaredMethod("getIntegers")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(cls, cls.getDeclaredField("numbers"), cls.getDeclaredMethod("getUnknown")));
    }

    public interface Tagged<U> {
    }

    public static class Owner<T> {
        public class Member<U> implements Tagged<U> {
        }

        public class PlainMember {
        }

        public class ListMember extends ArrayList<T> {
            private static final long serialVersionUID = 1L;
        }

        public class SubMember<U> extends Member<U> {
        }

        public class SubPlainList extends ArrayList<PlainMember> {
            private static final long serialVersionUID = 1L;
        }

        public class SubMemberList extends ArrayList<Member<Long>> {
            private static final long serialVersionUID = 1L;
        }
    }

    static class MultimapValueBox<T extends Multimap<String, Long, List<Long>>> {
        T value;

        static <T extends Multimap<String, Long, List<Long>>> MultimapValueBox<T> createMatching(final Multimap<String, Long, List<Long>> v) {
            return null;
        }

        static <T extends Multimap<String, Long, List<Long>>> MultimapValueBox<T> createWrongElement(final Multimap<String, Integer, List<Integer>> v) {
            return null;
        }
    }

    static class NestedListMultimapBoundBox<T extends Multimap<String, List<Long>, List<List<Long>>>> {
        T value;
    }

    static class ListMultimapBoundBox<T extends ListMultimap<String, Long>> {
        T value;
    }

    static class OwnerMemberBoundBox<X extends Owner<String>.Member<Long>> {
        X value;
    }

    static class OwnerFields<T> {
        Owner<T>.PlainMember plain;
        Owner<T>.Member<Long> parameterized;
        Owner<T>.ListMember listMember;
        Owner<T>.SubMember<Long> subMember;
        Owner<String>.SubPlainList concreteSubPlainList;
        Owner<String>.SubMemberList concreteSubMemberList;

        static OwnerFields<String> acceptStringOwner(final Owner<String>.Member<Long> v) {
            return null;
        }

        static OwnerFields<String> acceptIntegerOwner(final Owner<Integer>.Member<Long> v) {
            return null;
        }

        static <F, U> OwnerFields<String> inferFromOwnerAndInner(final Owner<F>.Member<U> v) {
            return null;
        }

        static <F extends Number, U> OwnerFields<String> inferBoundedOwner(final Owner<F>.Member<U> v) {
            return null;
        }

        static OwnerFields<String> acceptStringList(final List<String> v) {
            return null;
        }

        static OwnerFields<String> acceptIntegerList(final List<Integer> v) {
            return null;
        }

        static <X extends Number> OwnerFields<String> acceptNumberElementList(final List<X> v) {
            return null;
        }
    }

    @Test
    public void testTwoArgumentMultimapShorthandInReflectionType() throws Exception {
        final Type<?> shorthand = TypeFactory.getType("Multimap<String, List<Long>>");
        assertInstanceOf(MultimapType.class, shorthand);
        assertEquals(2, shorthand.parameterTypes().size());

        final ValueTypeResolver resolver = new ValueTypeResolver(MultimapValueBox.class, List.of(shorthand));
        final java.lang.reflect.Type fieldType = MultimapValueBox.class.getDeclaredField("value").getGenericType();

        final Method matching = MultimapValueBox.class.getDeclaredMethod("createMatching", Multimap.class);
        assertDoesNotThrow(() -> resolver.checkCreator(fieldType, matching.getGenericParameterTypes()[0], matching));

        final Method wrong = MultimapValueBox.class.getDeclaredMethod("createWrongElement", Multimap.class);
        assertThrows(IllegalArgumentException.class, () -> resolver.checkCreator(fieldType, wrong.getGenericParameterTypes()[0], wrong));

        final Type<Object> resolved = resolver.valueType(fieldType);
        assertSame(Multimap.class, resolved.javaType());
        assertEquals("Multimap<String, Long, List<Long>>", resolved.declaringName());

        final Type<?> contradictingWildcard = TypeFactory.getType("? extends Multimap<String, List<Integer>>");
        assertThrows(IllegalArgumentException.class, () -> new ValueTypeResolver(MultimapValueBox.class, List.of(contradictingWildcard)));
    }

    @Test
    public void testOverlayHandlersAlignsTwoArgumentMultimapShorthand() throws Exception {
        final Type<?> wildcardShorthand = TypeFactory.getType("? extends Multimap<String, List<XML<?>>>");

        final ValueTypeResolver multimapResolver = new ValueTypeResolver(MultimapValueBox.class, List.of(wildcardShorthand));
        final Type<Object> multimapType = multimapResolver.valueType(MultimapValueBox.class.getDeclaredField("value").getGenericType());
        assertEquals("Multimap<String, XML<Long>, List<XML<Long>>>", multimapType.declaringName());
        assertEquals(3, multimapType.parameterTypes().size());
        assertInstanceOf(XMLType.class, multimapType.parameterTypes().get(1));
        assertInstanceOf(XMLType.class, multimapType.parameterTypes().get(2).elementType());

        final ValueTypeResolver nestedResolver = new ValueTypeResolver(NestedListMultimapBoundBox.class, List.of(wildcardShorthand));
        final Type<Object> nestedType = nestedResolver.valueType(NestedListMultimapBoundBox.class.getDeclaredField("value").getGenericType());
        assertEquals("Multimap<String, XML<List<Long>>, List<XML<List<Long>>>>", nestedType.declaringName());

        final ValueTypeResolver listMultimapResolver = new ValueTypeResolver(ListMultimapBoundBox.class, List.of(wildcardShorthand));
        final Type<Object> listMultimapType = listMultimapResolver.valueType(ListMultimapBoundBox.class.getDeclaredField("value").getGenericType());
        assertEquals("ListMultimap<String, XML<Long>>", listMultimapType.declaringName());
    }

    static class AnyValueBox<T> {
        T value;
    }

    @Test
    void namedHandlersSurviveGenericBindingWithoutReplacingClassDefaults() throws Exception {
        final java.lang.reflect.Type field = AnyValueBox.class.getDeclaredField("value").getGenericType();
        for (final String name : List.of("Bytes", "Base64Encoded", "MillisDate", "MillisTime", "MillisTimestamp", "MillisCalendar", "NString", "AsciiStream",
                "BinaryStream", "BlobInputStream", "ClobAsciiStream", "CharacterStream", "NCharacterStream", "ClobReader", "NClobReader")) {
            final Type<?> named = Type.of(name);
            assertEquals(name, named.name());
            assertNotSame(named, Type.of(named.javaType()), name);
            for (final String declaration : List.of(name, "List<" + name + ">", name + "[]")) {
                final Type<?> argument = Type.of(declaration);
                final Type<?> resolved = new ValueTypeResolver(AnyValueBox.class, List.of(argument)).valueType(field);
                assertSame(argument, resolved, declaration);
            }
        }
    }

    // MapType stores a Spring MultiValueMap<K, V>'s parameter types as [K, List<V>]; the binding of the wrapper's type
    // variable must still be MultiValueMap<K, V>, or the value type is rebuilt as MultiValueMap<K, List<V>>
    // (map value type List<List<V>>). Spring is an optional dependency, so it is referenced by name only.
    @Test
    public void testSpringMultiValueMapArgumentKeepsDeclaredTypeArguments() throws Exception {
        Assumptions.assumeTrue(isSpringMultiValueMapAvailable(), "spring-core is not on the classpath");

        final java.lang.reflect.Type fieldType = AnyValueBox.class.getDeclaredField("value").getGenericType();

        for (final String mapClassName : new String[] { "org.springframework.util.MultiValueMap", "org.springframework.util.LinkedMultiValueMap" }) {
            final Type<?> argument = TypeFactory.getType(mapClassName + "<String, Integer>");
            assertInstanceOf(MapType.class, argument);
            assertTrue(((MapType<?, ?, ?>) argument).isSpringMultiValueMap());
            assertEquals("List<Integer>", argument.parameterTypes().get(1).declaringName());

            final Type<Object> resolved = new ValueTypeResolver(AnyValueBox.class, List.of(argument)).valueType(fieldType);
            assertEquals(mapClassName + "<String, Integer>", resolved.name());
            assertEquals(argument.name(), resolved.name());
            assertSame(argument.javaType(), resolved.javaType());
            assertEquals(2, resolved.parameterTypes().size());
            assertEquals("String", resolved.parameterTypes().get(0).declaringName());
            assertEquals("List<Integer>", resolved.parameterTypes().get(1).declaringName());

            // nested: the argument's own type argument is the MultiValueMap
            final Type<?> nestedArgument = TypeFactory.getType("List<" + mapClassName + "<String, Integer>>");
            final Type<Object> nestedResolved = new ValueTypeResolver(AnyValueBox.class, List.of(nestedArgument)).valueType(fieldType);
            assertEquals(nestedArgument.name(), nestedResolved.name());
            assertEquals(mapClassName + "<String, Integer>", nestedResolved.elementType().name());
            assertEquals("List<Integer>", nestedResolved.elementType().parameterTypes().get(1).declaringName());
        }

        // a wildcard format handler in the V position is overlaid onto the declaration bound's V, not onto List<V>
        final Type<?> wildcard = TypeFactory.getType("? extends org.springframework.util.MultiValueMap<String, XML<?>>");
        final Type<Object> overlaid = new ValueTypeResolver(AnyValueBox.class, List.of(wildcard)).valueType(fieldType);
        assertEquals("List<XML<?>>", overlaid.parameterTypes().get(1).declaringName());
    }

    private static boolean isSpringMultiValueMapAvailable() {
        try {
            Class.forName("org.springframework.util.MultiValueMap");
            return true;
        } catch (final Throwable e) {
            return false;
        }
    }

    @Test
    public void testOverlayHandlersPreservesParameterizedOwnerType() throws Exception {
        final Type<?> wildcardHandler = TypeFactory.getType("? extends " + Tagged.class.getCanonicalName() + "<XML<?>>");
        final ValueTypeResolver resolver = new ValueTypeResolver(OwnerMemberBoundBox.class, List.of(wildcardHandler));

        final Type<Object> resolved = resolver.valueType(OwnerMemberBoundBox.class.getDeclaredField("value").getGenericType());
        assertEquals(Owner.class.getCanonicalName() + "<java.lang.String>.Member<XML<java.lang.Long>>", resolved.name());
        assertSame(Owner.Member.class, resolved.javaType());
        assertEquals(1, resolved.parameterTypes().size());
        assertEquals("XML<Long>", resolved.parameterTypes().get(0).name());
    }

    @Test
    public void testParameterizedOwnerTypeParsingAcceptsInferAndSupertypeProjection() throws Exception {
        final ValueTypeResolver resolver = new ValueTypeResolver(OwnerFields.class, List.of(TypeFactory.getType(String.class)));

        // parsingName() for 0-argument inner type and parameterized inner type with parameterized owner
        final java.lang.reflect.Type plainField = OwnerFields.class.getDeclaredField("plain").getGenericType();
        final Type<Object> plainType = resolver.valueType(plainField);
        assertEquals(Owner.class.getCanonicalName() + "<java.lang.String>.PlainMember", plainType.name());
        assertSame(Owner.PlainMember.class, plainType.javaType());

        final java.lang.reflect.Type paramField = OwnerFields.class.getDeclaredField("parameterized").getGenericType();
        final Type<Object> paramType = resolver.valueType(paramField);
        assertEquals(Owner.class.getCanonicalName() + "<java.lang.String>.Member<java.lang.Long>", paramType.name());
        assertSame(Owner.Member.class, paramType.javaType());

        // accepts() checks parameterized owner types
        final Method acceptStringOwner = OwnerFields.class.getDeclaredMethod("acceptStringOwner", Owner.Member.class);
        assertDoesNotThrow(() -> resolver.checkCreator(paramField, acceptStringOwner.getGenericParameterTypes()[0], acceptStringOwner));

        final Method acceptIntegerOwner = OwnerFields.class.getDeclaredMethod("acceptIntegerOwner", Owner.Member.class);
        assertThrows(IllegalArgumentException.class,
                () -> resolver.checkCreator(paramField, acceptIntegerOwner.getGenericParameterTypes()[0], acceptIntegerOwner));

        // infer() recurses into parameterized owner type arguments (return type does not mention F)
        final ValueTypeResolver inferResolver = new ValueTypeResolver(OwnerFields.class, List.of(TypeFactory.getType(String.class)));
        final Method inferFromOwnerAndInner = OwnerFields.class.getDeclaredMethod("inferFromOwnerAndInner", Owner.Member.class);
        assertDoesNotThrow(() -> inferResolver.checkCreator(paramField, inferFromOwnerAndInner.getGenericParameterTypes()[0], inferFromOwnerAndInner));

        final ValueTypeResolver boundedResolver = new ValueTypeResolver(OwnerFields.class, List.of(TypeFactory.getType(String.class)));
        final Method inferBoundedOwner = OwnerFields.class.getDeclaredMethod("inferBoundedOwner", Owner.Member.class);
        assertThrows(IllegalArgumentException.class,
                () -> boundedResolver.checkCreator(paramField, inferBoundedOwner.getGenericParameterTypes()[0], inferBoundedOwner));

        // asSupertype() collects enclosing owner type arguments (Owner<String>.ListMember -> List<String>)
        final java.lang.reflect.Type listMemberField = OwnerFields.class.getDeclaredField("listMember").getGenericType();
        final Method acceptStringList = OwnerFields.class.getDeclaredMethod("acceptStringList", List.class);
        assertDoesNotThrow(() -> resolver.checkCreator(listMemberField, acceptStringList.getGenericParameterTypes()[0], acceptStringList));

        final Method acceptIntegerList = OwnerFields.class.getDeclaredMethod("acceptIntegerList", List.class);
        assertThrows(IllegalArgumentException.class,
                () -> resolver.checkCreator(listMemberField, acceptIntegerList.getGenericParameterTypes()[0], acceptIntegerList));

        // substituteInherited() preserves and substitutes owner types (Owner<String>.SubMember<Long> -> Owner<String>.Member<Long>)
        final java.lang.reflect.Type subMemberField = OwnerFields.class.getDeclaredField("subMember").getGenericType();
        assertDoesNotThrow(() -> resolver.checkCreator(subMemberField, acceptStringOwner.getGenericParameterTypes()[0], acceptStringOwner));
        assertThrows(IllegalArgumentException.class,
                () -> resolver.checkCreator(subMemberField, acceptIntegerOwner.getGenericParameterTypes()[0], acceptIntegerOwner));

        // Parameterized.toString() for 0-argument inner type with parameterized owner and generic inner type with parameterized owner
        final Method acceptNumberElementList = OwnerFields.class.getDeclaredMethod("acceptNumberElementList", List.class);

        final ValueTypeResolver plainToStringResolver = new ValueTypeResolver(OwnerFields.class, List.of(TypeFactory.getType(String.class)));
        final java.lang.reflect.Type subPlainListField = OwnerFields.class.getDeclaredField("concreteSubPlainList").getGenericType();
        final IllegalArgumentException plainBoundError = assertThrows(IllegalArgumentException.class,
                () -> plainToStringResolver.checkCreator(subPlainListField, acceptNumberElementList.getGenericParameterTypes()[0], acceptNumberElementList));
        assertTrue(plainBoundError.getMessage().contains(Owner.class.getTypeName() + "<java.lang.String>$PlainMember"), plainBoundError.getMessage());
        assertFalse(plainBoundError.getMessage().contains("$PlainMember<>"), plainBoundError.getMessage());

        final ValueTypeResolver memberToStringResolver = new ValueTypeResolver(OwnerFields.class, List.of(TypeFactory.getType(String.class)));
        final java.lang.reflect.Type subMemberListField = OwnerFields.class.getDeclaredField("concreteSubMemberList").getGenericType();
        final IllegalArgumentException memberBoundError = assertThrows(IllegalArgumentException.class,
                () -> memberToStringResolver.checkCreator(subMemberListField, acceptNumberElementList.getGenericParameterTypes()[0], acceptNumberElementList));
        assertTrue(memberBoundError.getMessage().contains(Owner.class.getTypeName() + "<java.lang.String>$Member<java.lang.Long>"),
                memberBoundError.getMessage());
    }

    static class GenericWrapperBox<T> {
        T value;

        static GenericWrapperBox<Owner<String>.Member<Long>> createWithStringOwner(final Owner<String>.Member<Long> v) {
            return null;
        }

        static GenericWrapperBox<Owner<Integer>.Member<Long>> createWithIntegerOwner(final Owner<Integer>.Member<Long> v) {
            return null;
        }

        static GenericWrapperBox<Owner<String>.PlainMember> createPlainWithStringOwner(final Owner<String>.PlainMember v) {
            return null;
        }

        static GenericWrapperBox<Owner<Integer>.PlainMember> createPlainWithIntegerOwner(final Owner<Integer>.PlainMember v) {
            return null;
        }
    }

    @Test
    public void testWrapperTypeParameterPreservesParameterizedEnclosingOwnerType() throws Exception {
        final String ownerMemberName = Owner.class.getCanonicalName() + "<String>.Member<Long>";
        final Type<?> ownerMemberType = TypeFactory.getType(ownerMemberName);
        final ValueTypeResolver resolver = new ValueTypeResolver(GenericWrapperBox.class, List.of(ownerMemberType));
        final java.lang.reflect.Type valueField = GenericWrapperBox.class.getDeclaredField("value").getGenericType();

        final Method matching = GenericWrapperBox.class.getDeclaredMethod("createWithStringOwner", Owner.Member.class);
        assertDoesNotThrow(() -> resolver.checkCreator(valueField, matching.getGenericParameterTypes()[0], matching));

        final Method wrongOwner = GenericWrapperBox.class.getDeclaredMethod("createWithIntegerOwner", Owner.Member.class);
        assertThrows(IllegalArgumentException.class, () -> resolver.checkCreator(valueField, wrongOwner.getGenericParameterTypes()[0], wrongOwner));

        // Non-generic inner member of parameterized owner (Owner<String>.PlainMember) also preserves its owner argument.
        final String ownerPlainName = Owner.class.getCanonicalName() + "<String>.PlainMember";
        final ValueTypeResolver plainResolver = new ValueTypeResolver(GenericWrapperBox.class, List.of(TypeFactory.getType(ownerPlainName)));
        final Method matchingPlain = GenericWrapperBox.class.getDeclaredMethod("createPlainWithStringOwner", Owner.PlainMember.class);
        assertDoesNotThrow(() -> plainResolver.checkCreator(valueField, matchingPlain.getGenericParameterTypes()[0], matchingPlain));

        final Method wrongPlainOwner = GenericWrapperBox.class.getDeclaredMethod("createPlainWithIntegerOwner", Owner.PlainMember.class);
        assertThrows(IllegalArgumentException.class,
                () -> plainResolver.checkCreator(valueField, wrongPlainOwner.getGenericParameterTypes()[0], wrongPlainOwner));
    }

    static class RecBoundBox<T extends Comparable<T>> {
        T value;
    }

    static class SuperListBox<T> {
        T value;

        static SuperListBox<List<? super Integer>> acceptSuperNumber(final List<? super Number> v) {
            return null;
        }

        static SuperListBox<List<? super Number>> acceptSuperInteger(final List<? super Integer> v) {
            return null;
        }
    }

    static class NarrowWildcardBox<T extends List<?>> {
        T value;
    }

    static class ContradictWildcardBox<T extends List<? extends Number>> {
        T value;
    }

    static class ChainedBoundBox<S extends List<Long>, T extends S> {
        T value;
    }

    static class ReversedChainedBoundBox<T extends S, S extends List<Long>> {
        T value;
    }

    static class GenericArrayBox<T> {
        T[] value;
    }

    public static final class Days<T> extends ArrayList<T[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Weeks<T> extends ArrayList<List<T>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Schedules<T> extends LinkedHashMap<String, T[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Trip<T> {
        @JsonXmlValue
        private final Weeks<T[]> weeks;

        private Trip(final Weeks<T[]> weeks) {
            this.weeks = weeks;
        }

        @JsonXmlCreator
        public static <T> Trip<T> of(final Weeks<T[]> weeks) {
            return new Trip<>(weeks);
        }
    }

    static class CalendarSlots<T> {
        Days<T> days;
        Schedules<T> schedules;
    }

    @Test
    void inheritedArrayElementsUseTheDeclaredEnumFormat() throws ReflectiveOperationException {
        final ValueTypeResolver resolver = new ValueTypeResolver(CalendarSlots.class, List.of(Type.of("java.time.DayOfWeek(ORDINAL)")));
        final Type<Object> days = resolver.valueType(CalendarSlots.class.getDeclaredField("days").getGenericType());
        final Days<?> direct = assertInstanceOf(Days.class, days.valueOf("[[1, 2]]"));
        assertArrayEquals(new DayOfWeek[] { DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY }, direct.getFirst());
        assertEquals("[[1, 2]]", days.stringOf(direct));
    }

    @Test
    void singleValueCreatorReceivesAnEnumArrayNestedInAList() {
        final Type<Trip<DayOfWeek>> handler = Type.of(Trip.class.getCanonicalName() + "<java.time.DayOfWeek(ORDINAL)>");
        final Trip<DayOfWeek> trip = handler.valueOf("[[[3, null, 5]]]");
        assertArrayEquals(new DayOfWeek[] { DayOfWeek.THURSDAY, null, DayOfWeek.SATURDAY }, trip.weeks.getFirst().getFirst());
        assertEquals("[[[3, null, 5]]]", handler.stringOf(trip));
    }

    @Test
    void inheritedMapArrayFallsBackToTheJavaComponentType() throws ReflectiveOperationException {
        // An enum format followed by [] has no map type-name syntax. A map therefore
        // uses the Java enum array, even if the subclass only declares its component.
        final ValueTypeResolver resolver = new ValueTypeResolver(CalendarSlots.class, List.of(Type.of("java.time.DayOfWeek(ORDINAL)")));
        final Type<Object> schedules = resolver.valueType(CalendarSlots.class.getDeclaredField("schedules").getGenericType());
        final Schedules<?> values = assertInstanceOf(Schedules.class, schedules.valueOf("{\"tea\":[\"MONDAY\"]}"));
        assertEquals(DayOfWeek[].class, values.get("tea").getClass());
        assertArrayEquals(new DayOfWeek[] { DayOfWeek.MONDAY }, values.get("tea"));
        assertEquals("{\"tea\": [\"MONDAY\"]}", schedules.stringOf(values));
    }

    @Test
    public void testWave4ValueTypeResolverFixes() throws Exception {
        // 1. Recursive bound with ? super wildcard does not stack overflow
        final ValueTypeResolver recResolver = new ValueTypeResolver(RecBoundBox.class, List.of(TypeFactory.getType("? super String")));
        assertEquals(Comparable.class, recResolver.valueType(RecBoundBox.class.getDeclaredField("value").getGenericType()).javaType());

        // 2. ? super wildcard contravariance: List<? super Number> is accepted by List<? super Integer>, not vice versa
        final java.lang.reflect.Type superValField = SuperListBox.class.getDeclaredField("value").getGenericType();
        final ValueTypeResolver superNumResolver = new ValueTypeResolver(SuperListBox.class, List.of(TypeFactory.getType("List<? super Number>")));
        final Method acceptSuperInteger = SuperListBox.class.getDeclaredMethod("acceptSuperInteger", List.class);
        final Method acceptSuperNumber = SuperListBox.class.getDeclaredMethod("acceptSuperNumber", List.class);
        assertDoesNotThrow(() -> superNumResolver.checkCreator(superValField, acceptSuperInteger.getGenericParameterTypes()[0], acceptSuperInteger));

        final ValueTypeResolver superIntResolver = new ValueTypeResolver(SuperListBox.class, List.of(TypeFactory.getType("List<? super Integer>")));
        assertThrows(IllegalArgumentException.class,
                () -> superIntResolver.checkCreator(superValField, acceptSuperNumber.getGenericParameterTypes()[0], acceptSuperNumber));

        // 3. Narrower wildcard argument is not clobbered by broader declaration bound
        final ValueTypeResolver narrowResolver = new ValueTypeResolver(NarrowWildcardBox.class,
                List.of(TypeFactory.getType("? extends List<java.math.BigDecimal>")));
        final Type<Object> narrowType = narrowResolver.valueType(NarrowWildcardBox.class.getDeclaredField("value").getGenericType());
        assertEquals(java.math.BigDecimal.class, narrowType.elementType().javaType());

        // 4. Contradicting wildcard argument is rejected
        assertThrows(IllegalArgumentException.class,
                () -> new ValueTypeResolver(ContradictWildcardBox.class, List.of(TypeFactory.getType("? extends List<String>"))));

        // 5. Chained bounds converge in either declaration order
        final ValueTypeResolver chained1 = new ValueTypeResolver(ChainedBoundBox.class, List.of(TypeFactory.getType("?"), TypeFactory.getType("?")));
        assertEquals(Long.class, chained1.valueType(ChainedBoundBox.class.getDeclaredField("value").getGenericType()).elementType().javaType());
        final ValueTypeResolver chained2 = new ValueTypeResolver(ReversedChainedBoundBox.class, List.of(TypeFactory.getType("?"), TypeFactory.getType("?")));
        assertEquals(Long.class, chained2.valueType(ReversedChainedBoundBox.class.getDeclaredField("value").getGenericType()).elementType().javaType());

        // 6. Special/format handlers preserved on GenericWrapperBox<T> and GenericArrayBox<T>
        final java.lang.reflect.Type gwField = GenericWrapperBox.class.getDeclaredField("value").getGenericType();
        assertInstanceOf(ClazzType.class, new ValueTypeResolver(GenericWrapperBox.class, List.of(TypeFactory.getType("Clazz<Integer>"))).valueType(gwField));
        assertInstanceOf(BooleanIntType.class, new ValueTypeResolver(GenericWrapperBox.class, List.of(TypeFactory.getType("BooleanInt"))).valueType(gwField));
        final Type<Object> resolvedPassword = new ValueTypeResolver(GenericWrapperBox.class, List.of(TypeFactory.getType("Password(MD5)"))).valueType(gwField);
        assertInstanceOf(PasswordType.class, resolvedPassword);
        assertEquals("MD5", ((PasswordType) (Type<?>) resolvedPassword).algorithm());
        final Type<?> ordinalEnum = TypeFactory.getType("java.time.DayOfWeek(ORDINAL)");
        final Type<Object> resolvedEnum = new ValueTypeResolver(GenericWrapperBox.class, List.of(ordinalEnum)).valueType(gwField);
        assertEquals(ordinalEnum.name(), resolvedEnum.name());

        final java.lang.reflect.Type arrField = GenericArrayBox.class.getDeclaredField("value").getGenericType();
        final Type<Object> resolvedEnumArr = new ValueTypeResolver(GenericArrayBox.class, List.of(ordinalEnum)).valueType(arrField);
        assertTrue(resolvedEnumArr.isArray());
        assertEquals(ordinalEnum.name(), resolvedEnumArr.elementType().name());
    }

    static class ParameterizedCreatorBox<T> {
        List<T> value;
        List<T>[] arrayValue;

        static <E> ParameterizedCreatorBox<E> create(final List<E> items) {
            final ParameterizedCreatorBox<E> box = new ParameterizedCreatorBox<>();
            box.value = items;
            return box;
        }

        static <E> ParameterizedCreatorBox<E> createArray(final List<E>[] items) {
            return new ParameterizedCreatorBox<>();
        }
    }

    @Test
    public void testSyntheticReflectTypeEqualsAndHashCodeSymmetry() throws Exception {
        final java.lang.reflect.Type valueFieldType = ParameterizedCreatorBox.class.getDeclaredField("value").getGenericType();
        final Method createMethod = ParameterizedCreatorBox.class.getDeclaredMethod("create", List.class);
        final ValueTypeResolver resolver = new ValueTypeResolver(ParameterizedCreatorBox.class, List.of(TypeFactory.getType(String.class)));
        assertDoesNotThrow(() -> resolver.checkCreator(valueFieldType, createMethod.getGenericParameterTypes()[0], createMethod));

        final Type<?> namedParamType = TypeFactory.getType("List<String>");
        final Type<?> resolvedValueType = resolver.valueType(valueFieldType);
        assertEquals(namedParamType.reflectType(), resolvedValueType.reflectType());
        assertEquals(resolvedValueType.reflectType(), namedParamType.reflectType());
        assertEquals(namedParamType.reflectType().hashCode(), resolvedValueType.reflectType().hashCode());
    }

    static class ConcreteStringHolder {
        List<String>[] arrayValue;
    }

    @Test
    public void testSyntheticGenericArrayTypeEqualsJdkType() throws Exception {
        // The resolver's synthetic GenericArrayType follows the JDK equals/hashCode contract, so a resolved List<T>[]
        // (T = String) equals the JDK's List<String>[] in both directions. (A List<? extends T> field resolves to the raw
        // List, so no synthetic wildcard reaches reflectType() through this path.)
        final ValueTypeResolver resolver = new ValueTypeResolver(ParameterizedCreatorBox.class, List.of(TypeFactory.getType(String.class)));

        for (final String field : new String[] { "arrayValue" }) {
            final java.lang.reflect.Type resolved = resolver.valueType(ParameterizedCreatorBox.class.getDeclaredField(field).getGenericType()).reflectType();
            final java.lang.reflect.Type jdk = ConcreteStringHolder.class.getDeclaredField(field).getGenericType();

            assertEquals(jdk, resolved, field);
            assertEquals(resolved, jdk, field);
            assertEquals(jdk.hashCode(), resolved.hashCode(), field);
        }
    }

    public static class SubtypeBoundListBox<T extends List<Long>> {
        @com.landawn.abacus.annotation.JsonXmlValue
        public final T value;

        public SubtypeBoundListBox(final T value) {
            this.value = value;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static <T extends List<Long>> SubtypeBoundListBox<T> of(final T value) {
            return new SubtypeBoundListBox<>(value);
        }
    }

    public static class ProducerBox<T extends List<? extends Long>> {
        @com.landawn.abacus.annotation.JsonXmlValue
        public final T value;

        public ProducerBox(final T value) {
            this.value = value;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static <T extends List<? extends Long>> ProducerBox<T> of(final T value) {
            return new ProducerBox<>(value);
        }
    }

    public static class ConsumerBox<T extends List<? super Long>> {
        @com.landawn.abacus.annotation.JsonXmlValue
        public final T value;

        public ConsumerBox(final T value) {
            this.value = value;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static <T extends List<? super Long>> ConsumerBox<T> of(final T value) {
            return new ConsumerBox<>(value);
        }
    }

    public static class MapBox<T extends Map<? extends String, ? extends Long>> {
        @com.landawn.abacus.annotation.JsonXmlValue
        public final T value;

        public MapBox(final T value) {
            this.value = value;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static <T extends Map<? extends String, ? extends Long>> MapBox<T> of(final T value) {
            return new MapBox<>(value);
        }
    }

    public static class NestedMapBox<T extends List<? extends LinkedHashMap<?, ? extends Long>>> {
        @com.landawn.abacus.annotation.JsonXmlValue
        public final T value;

        public NestedMapBox(final T value) {
            this.value = value;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static <T extends List<? extends LinkedHashMap<?, ? extends Long>>> NestedMapBox<T> of(final T value) {
            return new NestedMapBox<>(value);
        }
    }

    @Test
    public void projectedWildcardsPreserveTheContainerAndNarrowItsElements() {
        final var producer = new TypeReference<ProducerBox<? extends ArrayList<?>>>() {
        }.type().valueOf("[5]");
        assertInstanceOf(ArrayList.class, producer.value);
        assertEquals(List.of(5L), producer.value);

        final var both = new TypeReference<ProducerBox<? extends List<? super Long>>>() {
        }.type().valueOf("[5]");
        assertEquals(List.of(5L), both.value);

        final var map = new TypeReference<MapBox<? extends LinkedHashMap<?, ?>>>() {
        }.type().valueOf("{\"k\":5}");
        assertInstanceOf(LinkedHashMap.class, map.value);
        assertEquals(Map.of("k", 5L), map.value);

        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(MapBox.class.getCanonicalName() + "<? extends LinkedHashMap<Integer, ?>>"));
    }

    @Test
    public void nestedArgumentsKeepTheConstraintsFromBothSides() {
        // The use site fixes the list implementation and the key. The declaration
        // fixes the map implementation and the value, even one level deeper.
        final var box = new TypeReference<NestedMapBox<? extends ArrayList<? extends Map<Integer, ?>>>>() {
        }.type().valueOf("[{\"7\":5}]");
        assertInstanceOf(ArrayList.class, box.value);
        assertInstanceOf(LinkedHashMap.class, box.value.get(0));
        assertEquals(List.of(Map.of(7, 5L)), box.value);

        final var sameMap = ReflectiveTypes.parameterized(LinkedHashMap.class,
                new java.lang.reflect.Type[] { Long.class, ReflectiveTypes.wildcard(Object.class, null) });
        final var sameList = ReflectiveTypes.parameterized(List.class, new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(sameMap, null) });
        final Type<NestedMapBox<?>> sameType = TypeFactory
                .getType(ReflectiveTypes.parameterized(NestedMapBox.class, new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(sameList, null) }));
        final var same = sameType.valueOf("[{\"7\":5}]");
        assertEquals(List.of(Map.of(7L, 5L)), same.value);
    }

    @Test
    public void lowerAndUpperBoundsAreCheckedTogetherBeforeChoosingTheValueType() {
        final var consumer = new TypeReference<ConsumerBox<? extends ArrayList<?>>>() {
        }.type().valueOf("[\"text\"]");
        assertEquals(List.of("text"), consumer.value);

        final var narrowed = new TypeReference<ConsumerBox<? extends ArrayList<? extends Long>>>() {
        }.type().valueOf("[5]");
        assertEquals(List.of(5L), narrowed.value);

        final var bothLower = new TypeReference<ConsumerBox<? extends ArrayList<? super Integer>>>() {
        }.type().valueOf("[\"text\"]");
        assertEquals(List.of("text"), bothLower.value);

        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(ProducerBox.class.getCanonicalName() + "<? extends ArrayList<? super Number>>"));
        assertThrows(IllegalArgumentException.class,
                () -> TypeFactory.getType(ConsumerBox.class.getCanonicalName() + "<? extends ArrayList<? extends Integer>>"));
    }

    public static class BaseCreatorBox<T> {
        private final T v;

        protected BaseCreatorBox(final T v) {
            this.v = v;
        }

        @com.landawn.abacus.annotation.JsonXmlValue
        public T value() {
            return v;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static SubCreatorBox<String> of(final Object raw) {
            return new SubCreatorBox<>(String.valueOf(raw));
        }
    }

    public static class SubCreatorBox<T> extends BaseCreatorBox<T> {
        public SubCreatorBox(final T v) {
            super(v);
        }
    }

    @Test
    public void testSubtypeWildcardBoundRefinementAndSubtypeCreatorReturnProjection() {
        // S11-06: Contradicting subtype/unrelated wildcards are rejected; subtype wildcard with ? refines element bound
        assertThrows(IllegalArgumentException.class,
                () -> new ValueTypeResolver(ContradictWildcardBox.class, List.of(TypeFactory.getType("? extends java.util.ArrayList<String>"))));
        assertThrows(IllegalArgumentException.class,
                () -> new ValueTypeResolver(ContradictWildcardBox.class, List.of(TypeFactory.getType("? extends String"))));

        final Type<SubtypeBoundListBox<java.util.ArrayList<Long>>> boxType = TypeFactory
                .getType(SubtypeBoundListBox.class.getCanonicalName() + "<? extends java.util.ArrayList<?>>");
        final SubtypeBoundListBox<java.util.ArrayList<Long>> parsed = boxType.valueOf("[5]");
        assertInstanceOf(java.util.ArrayList.class, parsed.value);
        assertEquals(Long.valueOf(5L), parsed.value.get(0));

        // S11-07: Creator returning subtype SubCreatorBox<String> validates against BaseCreatorBox<T>'s type argument
        final Type<BaseCreatorBox<String>> okCreator = TypeFactory.getType(BaseCreatorBox.class.getCanonicalName() + "<String>");
        assertEquals("hello", okCreator.valueOf("hello").value());
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(BaseCreatorBox.class.getCanonicalName() + "<Integer>"));
    }
}
