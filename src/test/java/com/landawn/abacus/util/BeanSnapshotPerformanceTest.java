package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class BeanSnapshotPerformanceTest extends TestBase {
    public static class Containers {
        private final LinkedHashMap<String, Integer> attributes = new LinkedHashMap<>();
        private final Multiset<String> counts = new Multiset<>(IdentityHashMap.class);
        private final ArrayList<Integer> ids = new ArrayList<>();

        public LinkedHashMap<String, Integer> getAttributes() {
            return attributes;
        }

        public Multiset<String> getCounts() {
            return counts;
        }

        public List<Integer> getIds() {
            return ids;
        }
    }

    @Test
    void independentListsAndBackedSublistsBothCopyInOrder() throws Exception {
        final Containers bean = new Containers();
        final var getter = Containers.class.getMethod("getIds");
        final List<Integer> input = new ArrayList<>(List.of(4, 8, 2));
        Beans.setPropValueByGetter(bean, getter, input);
        input.clear();
        assertEquals(List.of(4, 8, 2), bean.getIds());
        Beans.setPropValueByGetter(bean, getter, bean.getIds().subList(1, 3));
        assertEquals(List.of(8, 2), bean.getIds());
    }

    @Test
    void gettersSnapshotLiveMapViewsAndIdentityDistinctCountsBeforeClear() throws Exception {
        final Containers bean = new Containers();
        bean.getAttributes().put("a", null);
        bean.getAttributes().put("b", 2);
        Beans.setPropValueByGetter(bean, Containers.class.getMethod("getAttributes"), Collections.unmodifiableMap(bean.getAttributes().reversed()));
        assertEquals(List.of("b", "a"), List.copyOf(bean.getAttributes().keySet()));
        assertNull(bean.getAttributes().get("a"));
        assertEquals(2, bean.getAttributes().get("b"));

        final String first = new String("equal");
        final String second = new String("equal");
        bean.getCounts().add(first, Integer.MAX_VALUE);
        bean.getCounts().add(second, 3);
        Beans.setPropValueByGetter(bean, Containers.class.getMethod("getCounts"), ImmutableCollection.wrap(bean.getCounts()));
        assertEquals(2, bean.getCounts().countOfDistinctElements());
        assertEquals(Integer.MAX_VALUE, bean.getCounts().getCount(first));
        assertEquals(3, bean.getCounts().getCount(second));
    }

    public record Person(String firstName, String lastName, String email, int age, boolean active) {
    }

    @Test
    void selectedAliasesKeepOrderAndRejectInvalidNamesBeforeOutput() {
        final Person person = new Person("Ada", null, "a@example.org", 42, true);
        final List<String> aliases = List.of("age", "firstName", "first_name", "FirstName");
        assertEquals(List.of("age", "firstName"), List.copyOf(Beans.beanToMap(person, aliases).keySet()));
        assertEquals(List.of("age", "firstName"), List.copyOf(Beans.mapBuilder(person).select(aliases).toMap().keySet()));
        assertEquals(List.of("firstName", "email", "age", "lastName", "active"),
                List.copyOf(Beans.mapBuilder(person).select("first_name", "email", "age", "firstName", "lastName", "active").toMap().keySet()));

        final Map<String, Object> out = new LinkedHashMap<>();
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(person).select("age", "unknown").into(out));
        assertTrue(out.isEmpty());
    }

    @Test
    void randomStringsRetainUuidPrefixesAndEmailSuffix() {
        final Pattern name = Pattern.compile("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]");
        final Pattern email = Pattern.compile("[a-f0-9]{8}-[a-f0-9]{3}@email\\.com");
        for (final Person person : Beans.newRandomBeanList(Person.class, 64)) {
            assertTrue(name.matcher(person.firstName()).matches());
            assertTrue(name.matcher(person.lastName()).matches());
            assertTrue(email.matcher(person.email()).matches());
        }
    }
}
