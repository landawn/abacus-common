package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReflectiveTypesTest {
    Map.Entry<String, List<? super Long[]>>[] entries;
    List<? extends Number> numbers;

    static class Owner<T extends Comparable<T>> {
        class Member {
        }

        Owner<T>.Member member;
        List<? extends T[]> upper;
        Map<String, ? super T> lower;
    }

    @Test
    void variablesInOwnersComponentsAndBoundsAreLocalToTheDeclaration() throws Exception {
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.hasTypeVariables(null));
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.rawClassOf(null));
        assertFalse(ReflectiveTypes.hasTypeVariables(Owner.class));
        assertFalse(ReflectiveTypes.hasTypeVariables(getClass().getDeclaredField("entries").getGenericType()));
        for (final String field : List.of("member", "upper", "lower")) {
            assertTrue(ReflectiveTypes.hasTypeVariables(Owner.class.getDeclaredField(field).getGenericType()), field);
        }
        final ParameterizedType upper = (ParameterizedType) Owner.class.getDeclaredField("upper").getGenericType();
        assertSame(List.class, ReflectiveTypes.rawClassOf(upper));
        assertSame(Comparable[].class, ReflectiveTypes.rawClassOf(upper.getActualTypeArguments()[0]));
    }

    @Test
    void rejectsMissingTypesBeforePublishingReflectionMetadata() throws ClassNotFoundException {
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.array(null));
        assertThrows(IllegalArgumentException.class, () -> ReflectiveTypes.array(void.class));
        final Class<?> maxDimensions = Class.forName("[".repeat(255) + "I");
        assertThrows(IllegalArgumentException.class, () -> ReflectiveTypes.array(maxDimensions));
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.parameterized(null, null, new Type[0]));
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.parameterized(List.class, new Type[] { null }));
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.wildcard(new Type[] { Object.class }, new Type[] { null }));
    }

    @Test
    void comparesWithJdkReflectionAndIsIndependentOfInputAndOutputArrays() throws Exception {
        final Type[] lower = { Long[].class };
        final WildcardType bound = ReflectiveTypes.wildcard(new Type[] { Object.class }, lower);
        final ParameterizedType values = ReflectiveTypes.parameterized(List.class, new Type[] { bound });
        final Type[] arguments = { String.class, values };
        final ParameterizedType entry = ReflectiveTypes.parameterized(Map.class, Map.Entry.class, arguments);
        final GenericArrayType actual = (GenericArrayType) ReflectiveTypes.array(entry);
        final Type expected = getClass().getDeclaredField("entries").getGenericType();

        arguments[0] = lower[0] = Double.class;
        entry.getActualTypeArguments()[1] = Integer.class;
        bound.getLowerBounds()[0] = Object.class;
        bound.getUpperBounds()[0] = String.class;
        assertEquals(expected, actual);
        assertEquals(actual, expected);
        assertEquals(expected.hashCode(), actual.hashCode());
        assertEquals(expected.getTypeName(), actual.getTypeName());
        assertSame(Long[][].class, ReflectiveTypes.array(Long[].class));
    }

    @Test
    void returnedArraysAllowSubstitutingTypesOfADifferentKind() throws Exception {
        final ParameterizedType list = ReflectiveTypes.parameterized(List.class, List.class.getTypeParameters());
        final Type[] arguments = list.getActualTypeArguments();
        arguments[0] = ReflectiveTypes.wildcard(Number.class, null);

        assertEquals(getClass().getDeclaredField("numbers").getGenericType(), ReflectiveTypes.parameterized(List.class, arguments));
        assertEquals(List.class.getTypeParameters()[0], list.getActualTypeArguments()[0]);
    }

    @Test
    void multiBoundWildcardToStringPreservesAllBoundsInOrder() {
        final WildcardType singleObjectUpper = ReflectiveTypes.wildcard(new Type[] { Object.class }, new Type[0]);
        assertEquals("?", singleObjectUpper.toString());
        assertEquals("?", singleObjectUpper.getTypeName());

        final WildcardType emptyBounds = ReflectiveTypes.wildcard(new Type[0], new Type[0]);
        assertEquals("?", emptyBounds.toString());

        final WildcardType objectPlusInterface = ReflectiveTypes.wildcard(new Type[] { Object.class, Comparable.class }, new Type[0]);
        assertEquals("? extends java.lang.Object & java.lang.Comparable", objectPlusInterface.toString());
        assertEquals("? extends java.lang.Object & java.lang.Comparable", objectPlusInterface.getTypeName());

        final WildcardType multiUpper = ReflectiveTypes.wildcard(new Type[] { Number.class, Comparable.class }, new Type[0]);
        assertEquals("? extends java.lang.Number & java.lang.Comparable", multiUpper.toString());

        final WildcardType multiLower = ReflectiveTypes.wildcard(new Type[] { Object.class }, new Type[] { Integer.class, Long.class });
        assertEquals("? super java.lang.Integer & java.lang.Long", multiLower.toString());
        assertEquals("? super java.lang.Integer & java.lang.Long", multiLower.getTypeName());
    }

    @Test
    void cacheOwnerAndIsIsolatedCoverNullOwnerLowerBoundsTypeVariablesAndCustomTypes() throws Exception {
        assertThrows(NullPointerException.class, () -> ReflectiveTypes.cacheOwner(null));

        assertFalse(ReflectiveTypes.isIsolated(String.class));
        assertFalse(ReflectiveTypes.isIsolated(int.class));
        assertFalse(ReflectiveTypes.isIsolated(ReflectiveTypes.class));
        assertNull(ReflectiveTypes.cacheOwner(String.class));
        assertNull(ReflectiveTypes.cacheOwner(ReflectiveTypes.parameterized(List.class, new Type[] { String.class })));

        try (var first = fixtureLoader();
             var second = fixtureLoader()) {
            final Class<?> firstFixture = first.loadClass(IsolatedFixture.class.getName());
            final Class<?> firstOuter = first.loadClass(IsolatedFixture.Outer.class.getName());
            final Class<?> secondFixture = second.loadClass(IsolatedFixture.class.getName());

            assertTrue(ReflectiveTypes.isIsolated(firstFixture));
            assertSame(firstFixture, ReflectiveTypes.cacheOwner(firstFixture));

            // ParameterizedType with isolated enclosing ownerType and shared raw/argument types
            final ParameterizedType isolatedOwner = ReflectiveTypes.parameterized(firstOuter, SharedOwner.Inner.class, new Type[] { String.class });
            assertSame(firstOuter, ReflectiveTypes.cacheOwner(isolatedOwner));

            // Mixed-loader ownerType vs actualTypeArguments returns void.class
            final ParameterizedType mixedOwnerAndArg = ReflectiveTypes.parameterized(firstOuter, SharedOwner.Inner.class, new Type[] { secondFixture });
            assertSame(void.class, ReflectiveTypes.cacheOwner(mixedOwnerAndArg));

            // WildcardType with isolated lowerBounds and mixed upper/lower loaders
            final WildcardType isolatedLower = ReflectiveTypes.wildcard(new Type[] { Object.class }, new Type[] { firstFixture });
            assertSame(firstFixture, ReflectiveTypes.cacheOwner(isolatedLower));
            final WildcardType mixedWildcard = ReflectiveTypes.wildcard(new Type[] { firstFixture }, new Type[] { secondFixture });
            assertSame(void.class, ReflectiveTypes.cacheOwner(mixedWildcard));

            // TypeVariable declared on an isolated Class and on an isolated Method (Member)
            final TypeVariable<?> classVar = firstOuter.getTypeParameters()[0];
            assertSame(firstOuter, ReflectiveTypes.cacheOwner(classVar));
            final Method genericMethod = firstFixture.getDeclaredMethod("genericMethod");
            final TypeVariable<?> methodVar = genericMethod.getTypeParameters()[0];
            assertSame(firstFixture, ReflectiveTypes.cacheOwner(methodVar));

            // Custom java.lang.reflect.Type implementation loaded by an isolated ClassLoader
            final Class<?> customTypeClass = first.loadClass(IsolatedFixture.CustomType.class.getName());
            final Type customType = (Type) customTypeClass.getDeclaredConstructor().newInstance();
            assertSame(customTypeClass, ReflectiveTypes.cacheOwner(customType));
        }
    }

    private static URLClassLoader fixtureLoader() {
        final URL location = IsolatedFixture.class.getProtectionDomain().getCodeSource().getLocation();
        final String prefix = IsolatedFixture.class.getName();
        return new URLClassLoader(new URL[] { location }, IsolatedFixture.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (!prefix.equals(name) && !name.startsWith(prefix + "$")) {
                    return super.loadClass(name, resolve);
                }
                synchronized (getClassLoadingLock(name)) {
                    Class<?> found = findLoadedClass(name);
                    if (found == null) {
                        found = findClass(name);
                    }
                    if (resolve) {
                        resolveClass(found);
                    }
                    return found;
                }
            }
        };
    }

    public static final class SharedOwner {
        public class Inner<T> {
        }
    }

    public static final class IsolatedFixture {
        public static class Outer<T> {
        }

        public static <M> M genericMethod() {
            return null;
        }

        public static final class CustomType implements Type {
            public CustomType() {
            }
        }
    }
}
