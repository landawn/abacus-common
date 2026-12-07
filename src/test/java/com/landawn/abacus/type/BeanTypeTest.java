package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.util.TypeReference;

public class BeanTypeTest extends TestBase {

    private Type<TestBean> beanType;

    @BeforeEach
    public void setUp() {
        beanType = createType(TestBean.class);
    }

    public static class TestBean {
        private int id;
        private String name;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class GenericBean<T> {
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }

    @Test
    public void testClazz() {
        assertEquals(TestBean.class, beanType.javaType());
    }

    @Test
    public void testXmlNameUsesCanonicalBeanName() {
        assertEquals(TestBean.class.getCanonicalName(), beanType.xmlName());

        final Type<?> registeredType = Type.of(TestBean.class);
        assertSame(registeredType, TypeFactory.getTypeIfPresent(TestBean.class.getCanonicalName()));
    }

    @Test
    public void testIsBean() {
        assertTrue(beanType.isBean());
    }

    @Test
    public void testIsSerializable() {
        assertFalse(beanType.isSerializable());
    }

    @Test
    public void testGetSerializationType() {
        assertEquals(SerializationType.ENTITY, beanType.serializationType());
    }

    @Test
    public void testParameterizedBeanMetadata() {
        final Type<GenericBean<String>> type = createType(new TypeReference<GenericBean<String>>() {
        });

        assertTrue(type.isParameterizedType());
        assertEquals(1, type.parameterTypes().size());
        assertEquals(String.class, type.parameterTypes().get(0).javaType());
    }

    @Test
    public void testStringOf() {
        assertNull(beanType.stringOf(null));

        TestBean bean = new TestBean();
        bean.setId(123);
        bean.setName("Test");

        String json = beanType.stringOf(bean);
        assertNotNull(json);
        assertTrue(json.contains("123"));
        assertTrue(json.contains("Test"));
        assertTrue(json.contains("id"));
        assertTrue(json.contains("name"));
    }

    @Test
    public void testRoundTrip() {
        TestBean original = new TestBean();
        original.setId(789);
        original.setName("RoundTrip Test");

        String json = beanType.stringOf(original);
        TestBean decoded = beanType.valueOf(json);

        assertNotNull(decoded);
        assertEquals(original.getId(), decoded.getId());
        assertEquals(original.getName(), decoded.getName());
    }

    @Test
    public void testValueOf() {
        assertNull(beanType.valueOf(""));
        assertNull(beanType.valueOf((String) null));

        String json = "{\"id\":456,\"name\":\"Example\"}";
        TestBean bean = beanType.valueOf(json);
        assertNotNull(bean);
        assertEquals(456, bean.getId());
        assertEquals("Example", bean.getName());

        assertThrows(Exception.class, () -> beanType.valueOf("{invalid json}"));
    }

    public static class UncachedStaticOuter {
        public static class NestedGenericBean<T> {
            private T value;

            public T getValue() {
                return value;
            }

            public void setValue(final T value) {
                this.value = value;
            }
        }
    }

    public static class InvalidMetadataOuter {
        // @JsonXmlValue without @JsonXmlCreator causes TypeFactory.getType(InvalidMetadataOuter.class) to fail
        @JsonXmlValue
        public String rawValue() {
            return "invalid";
        }

        public static class NestedGenericBean<T> {
            private T value;

            public T getValue() {
                return value;
            }

            public void setValue(final T value) {
                this.value = value;
            }
        }
    }

    public static class ParameterizedOuter<T> {
        public class InnerBean {
            private T value;

            public T getValue() {
                return value;
            }

            public void setValue(final T value) {
                this.value = value;
            }
        }
    }

    @SuppressWarnings("unused")
    private UncachedStaticOuter.NestedGenericBean<String> uncachedNestedField;

    @SuppressWarnings("unused")
    private InvalidMetadataOuter.NestedGenericBean<Integer> invalidOuterNestedField;

    @SuppressWarnings("unused")
    private ParameterizedOuter<InvalidMetadataOuter>.InnerBean badOwnerInnerField;

    @Test
    public void testNullTargetClassRejectedEvenWithNonNullJavaType() {
        assertThrows(IllegalArgumentException.class, () -> new BeanType<>(null, TestBean.class));
        assertThrows(IllegalArgumentException.class, () -> new BeanType<>(null, new TypeReference<GenericBean<String>>() {
        }.javaType()));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testStaticNestedGenericBeanDoesNotResolveOrCachePlainClassOwner() throws NoSuchFieldException {
        assertNull(TypeFactory.getTypeIfPresent(UncachedStaticOuter.class.getCanonicalName()));

        final java.lang.reflect.Type nestedReflectType = BeanTypeTest.class.getDeclaredField("uncachedNestedField").getGenericType();
        final BeanType<UncachedStaticOuter.NestedGenericBean<String>> nestedBeanType = new BeanType<>(
                (Class<UncachedStaticOuter.NestedGenericBean<String>>) (Class<?>) UncachedStaticOuter.NestedGenericBean.class, nestedReflectType);

        assertTrue(nestedBeanType.isParameterizedType());
        assertEquals(1, nestedBeanType.parameterTypes().size());
        assertEquals(String.class, nestedBeanType.parameterTypes().get(0).javaType());
        // Plain Class<?> owner must not be resolved or cached in TypeFactory
        assertNull(TypeFactory.getTypeIfPresent(UncachedStaticOuter.class.getCanonicalName()));

        // Enclosing outer class with invalid @JsonXmlValue metadata must fail if looked up directly,
        // yet its static nested generic bean must construct cleanly
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(InvalidMetadataOuter.class));
        final java.lang.reflect.Type validNestedType = BeanTypeTest.class.getDeclaredField("invalidOuterNestedField").getGenericType();
        final Type<InvalidMetadataOuter.NestedGenericBean<Integer>> resolved = TypeFactory.getType(validNestedType);
        assertTrue(resolved.isParameterizedType());
        assertEquals(Integer.class, resolved.parameterTypes().get(0).javaType());

        // S11-02: String lookup of static nested generic bean also avoids resolving/caching plain Class<?> owner
        final Type<?> byStringUncached = TypeFactory.getType(UncachedStaticOuter.NestedGenericBean.class.getCanonicalName() + "<String>");
        assertTrue(byStringUncached.isParameterizedType());
        assertNull(TypeFactory.getTypeIfPresent(UncachedStaticOuter.class.getCanonicalName()));

        final Type<?> byStringInvalidOuter = TypeFactory.getType(InvalidMetadataOuter.NestedGenericBean.class.getCanonicalName() + "<Integer>");
        assertEquals(resolved, byStringInvalidOuter);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testOwnerParameterizedInnerBean_isParameterizedTypeAndValidatesOwner() throws NoSuchFieldException {
        final Type<ParameterizedOuter<String>.InnerBean> innerType = createType(new TypeReference<ParameterizedOuter<String>.InnerBean>() {
        });

        assertTrue(innerType.isParameterizedType());
        assertTrue(innerType.parameterTypes().isEmpty());

        // A ParameterizedType owner with an invalid type argument must still be validated and rejected
        final java.lang.reflect.Type badOwnerInnerType = BeanTypeTest.class.getDeclaredField("badOwnerInnerField").getGenericType();
        assertThrows(IllegalArgumentException.class,
                () -> new BeanType<>((Class<ParameterizedOuter<InvalidMetadataOuter>.InnerBean>) (Class<?>) ParameterizedOuter.InnerBean.class,
                        badOwnerInnerType));
    }
}
