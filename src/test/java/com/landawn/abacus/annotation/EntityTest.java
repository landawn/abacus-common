package com.landawn.abacus.annotation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.ParserUtil;

public class EntityTest extends TestBase {

    @Entity
    public static class TestEntity1 {
    }

    @Entity(name = "users")
    public static class TestEntity2 {
    }

    @Entity(value = "old_value")
    @Deprecated
    public static class TestEntity3 {
    }

    @Entity(name = "new_name", value = "old_value")
    @Deprecated
    public static class TestEntity4 {
    }

    @Entity(name = "Account")
    public static class NamedEntity {
        @Column
        public long id;
    }

    @Entity(name = "Account")
    @Table(name = "app_users")
    public static class MappedEntity {
        @Column(name = "user_id")
        public long id;
    }

    @Test
    public void entityNameIsIndependentOfExplicitTableAndColumnNames() {
        final var named = ParserUtil.getBeanInfo(NamedEntity.class);
        assertTrue(named.isMarkedAsBean);
        assertTrue(named.tableName.isEmpty());
        assertTrue(named.getPropInfo("id").isMarkedAsColumn);
        assertTrue(named.getPropInfo("id").columnName.isEmpty());

        final var mapped = ParserUtil.getBeanInfo(MappedEntity.class);
        assertEquals("app_users", mapped.tableName.orElseThrow());
        assertEquals("user_id", mapped.getPropInfo("id").columnName.orElseThrow());
    }
}
