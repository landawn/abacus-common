package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.Type;
import com.landawn.abacus.annotation.Type.Scope;
import com.landawn.abacus.type.AbstractType;

@Tag("unit")
class PropertyTypeRegistrationTest {

    public static class NamedType extends AbstractType<String> {
        static final AtomicInteger CONSTRUCTIONS = new AtomicInteger();

        NamedType(final String name) {
            super(name);
            CONSTRUCTIONS.incrementAndGet();
        }

        @Override
        public Class<String> javaType() {
            return String.class;
        }

        @Override
        public String valueOf(final String str) {
            return str;
        }

        @Override
        public String stringOf(final String value) {
            return value;
        }
    }

    public static class Bean {
        @Type(clazz = NamedType.class, name = "PropertyTypeRegistrationTestHandler")
        public String shared;

        @Type(clazz = NamedType.class, name = "PropertyTypeRegistrationTestHandler", scope = Scope.SERIALIZATION)
        public String serialized;

        @Type(clazz = NamedType.class, name = "PropertyTypeRegistrationTestHandler", scope = Scope.PERSISTENCE)
        public String persisted;

        @Type(clazz = NamedType.class, name = "PropertyTypeRegistrationTestHandler")
        @JsonXmlField(type = "String")
        public String jsonOverride;
    }

    public static class ConflictingType extends AbstractType<String> {
        ConflictingType() {
            super("String");
        }

        @Override
        public Class<String> javaType() {
            return String.class;
        }

        @Override
        public String valueOf(final String str) {
            return str;
        }

        @Override
        public String stringOf(final String value) {
            return value;
        }
    }

    public static class ConflictingBean {
        @Type(clazz = ConflictingType.class)
        public String text;
    }

    @Test
    void resolvesEachCustomHandlerOnceAndKeepsScopeAndWirePrecedence() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(Bean.class);
        final ParserUtil.PropInfo shared = info.getPropInfo("shared");
        final ParserUtil.PropInfo serialized = info.getPropInfo("serialized");
        final ParserUtil.PropInfo persisted = info.getPropInfo("persisted");
        final ParserUtil.PropInfo jsonOverride = info.getPropInfo("jsonOverride");
        final com.landawn.abacus.type.Type<String> defaultType = com.landawn.abacus.type.Type.of(String.class);

        assertEquals(4, NamedType.CONSTRUCTIONS.get());
        assertInstanceOf(NamedType.class, shared.type);
        assertSame(shared.type, shared.jsonXmlType);
        assertSame(shared.type, shared.dbType);
        assertSame(shared.type, serialized.type);
        assertSame(shared.type, serialized.jsonXmlType);
        assertSame(defaultType, serialized.dbType);
        assertSame(defaultType, persisted.type);
        assertSame(defaultType, persisted.jsonXmlType);
        assertSame(shared.type, persisted.dbType);
        assertSame(shared.type, jsonOverride.type);
        assertSame(defaultType, jsonOverride.jsonXmlType);
        assertSame(shared.type, jsonOverride.dbType);
        assertThrows(IllegalArgumentException.class, () -> com.landawn.abacus.type.Type.of("String(123456)"));
        assertThrows(IllegalArgumentException.class, () -> com.landawn.abacus.type.Type.of("java.lang.String<Integer>"));
        assertEquals(4, NamedType.CONSTRUCTIONS.get());
    }

    @Test
    void rejectsHandlerNameCollisionsWithoutReplacingTheExistingConversion() {
        final com.landawn.abacus.type.Type<String> defaultType = com.landawn.abacus.type.Type.of("String");
        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(ConflictingBean.class));
        assertSame(defaultType, com.landawn.abacus.type.Type.of("String"));
    }
}
