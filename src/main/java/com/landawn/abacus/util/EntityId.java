/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.util;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * Represents a unique identifier for an entity, consisting of property names and their values.
 * This interface provides a flexible way to create and work with composite identifiers for entities.
 *
 * <p>EntityId supports various creation patterns including single properties, multiple properties,
 * and extraction from existing entities. It's particularly useful for database operations where
 * entities may have composite keys.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Single property ID
 * EntityId id1 = EntityId.of("User.id", 12345);
 *
 * // Multiple property ID
 * EntityId id2 = EntityId.of("Order.customerId", 100, "Order.orderId", 500);
 *
 * // From a map
 * Map<String, Object> props = new HashMap<>();
 * props.put("productId", "ABC123");
 * props.put("warehouseId", 5);
 * EntityId id3 = EntityId.create("Product", props);
 *
 * // Using builder
 * EntityId id4 = EntityId.builder("Customer")
 *     .put("customerId", 1000)
 *     .put("regionCode", "US")
 *     .build();
 * }</pre>
 *
 */
public interface EntityId {

    /**
     * Creates an EntityId with a single property.
     * The property name should include the entity name for clarity (e.g., "User.id").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId userId = EntityId.of("User.id", 12345);
     * }</pre>
     *
     * @param propName property name with entity name, for example {@code Account.id}
     * @param propValue the property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    static EntityId of(final String propName, final Object propValue) throws IllegalArgumentException {
        return Seid.of(propName, propValue);
    }

    /**
     * Creates an EntityId with a single property for a specific entity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId accountId = EntityId.of("Account", "accountNumber", "AC-12345");
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty entity name is used
     * @param propName the property name
     * @param propValue the property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    @SuppressWarnings("deprecation")
    static EntityId of(final String entityName, final String propName, final Object propValue) throws IllegalArgumentException {
        return Seid.of(entityName).set(propName, propValue);
    }

    /**
     * Creates an EntityId with two properties.
     * Property names should include entity names for clarity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId compositeId = EntityId.of("Order.customerId", 100, "Order.orderId", 5000);
     * }</pre>
     *
     * @param propName1 property name with entity name, for example {@code Account.id}
     * @param propValue1 the first property value
     * @param propName2 the second property name, optionally including the entity name prefix
     * @param propValue2 the second property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code propName1} or {@code propName2} is {@code null}.
     */
    static EntityId of(final String propName1, final Object propValue1, final String propName2, final Object propValue2) throws IllegalArgumentException {
        return Seid.of(propName1, propValue1, propName2, propValue2);
    }

    /**
     * Creates an EntityId with two properties for a specific entity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId orderLineId = EntityId.of("OrderLine", "orderId", 1000, "lineNumber", 1);
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty entity name is used
     * @param propName1 the first property name
     * @param propValue1 the first property value
     * @param propName2 the second property name
     * @param propValue2 the second property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code propName1} or {@code propName2} is {@code null}.
     */
    @SuppressWarnings("deprecation")
    static EntityId of(final String entityName, final String propName1, final Object propValue1, final String propName2, final Object propValue2)
            throws IllegalArgumentException {
        return Seid.of(entityName).set(propName1, propValue1).set(propName2, propValue2);
    }

    /**
     * Creates an EntityId with three properties.
     * Property names should include entity names for clarity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId tripleId = EntityId.of(
     *     "Stock.warehouseId", 10,
     *     "Stock.productId", "PROD-123",
     *     "Stock.batchId", "BATCH-2023"
     * );
     * }</pre>
     *
     * @param propName1 property name with entity name, for example {@code Account.id}
     * @param propValue1 the first property value
     * @param propName2 the second property name, optionally including the entity name prefix
     * @param propValue2 the second property value
     * @param propName3 the third property name, optionally including the entity name prefix
     * @param propValue3 the third property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if any of {@code propName1}, {@code propName2}, or {@code propName3} is
     *         {@code null}.
     */
    static EntityId of(final String propName1, final Object propValue1, final String propName2, final Object propValue2, final String propName3,
            final Object propValue3) throws IllegalArgumentException {
        return Seid.of(propName1, propValue1, propName2, propValue2, propName3, propValue3);
    }

    /**
     * Creates an EntityId with three properties for a specific entity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId inventoryId = EntityId.of("Inventory",
     *     "warehouseId", 5,
     *     "productId", "SKU-789",
     *     "locationId", "A-10-3"
     * );
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty entity name is used
     * @param propName1 the first property name
     * @param propValue1 the first property value
     * @param propName2 the second property name
     * @param propValue2 the second property value
     * @param propName3 the third property name
     * @param propValue3 the third property value
     * @return a new EntityId instance
     * @throws IllegalArgumentException if any of {@code propName1}, {@code propName2}, or {@code propName3} is
     *         {@code null}.
     */
    @SuppressWarnings("deprecation")
    static EntityId of(final String entityName, final String propName1, final Object propValue1, final String propName2, final Object propValue2,
            final String propName3, final Object propValue3) throws IllegalArgumentException {
        return Seid.of(entityName).set(propName1, propValue1).set(propName2, propValue2).set(propName3, propValue3);
    }

    /**
     * Creates an EntityId from a map of property names to values.
     * The entity name is taken from the parent portion of the <i>first</i> property name in the map's iteration
     * order - an empty entity name when that name has no dot, or has only a leading dot (no dot after index 0). Only names canonical against
     * that entity name are shortened to their simple form; a dotted name belonging to a different parent is kept
     * verbatim. Pass an ordered map, or use {@link #create(String, Map)}, when the entity name matters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = new HashMap<>();
     * props.put("customerId", 1000);
     * props.put("orderDate", LocalDate.now());
     * EntityId id = EntityId.create(props);   // no dotted name -> entityName is "" and both keys stay as-is
     * }</pre>
     *
     * @param nameValues a map of property names to their values
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code nameValues} is {@code null} or empty, or contains a {@code null}
     *         property name.
     */
    static EntityId create(final Map<String, Object> nameValues) throws IllegalArgumentException {
        return Seid.create(nameValues);
    }

    /**
     * Creates an EntityId from a map of property names to values for a specific entity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = new HashMap<>();
     * props.put("firstName", "John");
     * props.put("lastName", "Doe");
     * props.put("email", "john.doe@example.com");
     * EntityId id = EntityId.create("Person", props);
     * }</pre>
     *
     * <p>Unlike {@link #create(Map)}, a {@code null} or empty {@code nameValues} map is accepted here
     * and yields an empty {@code EntityId} carrying only the entity name.</p>
     *
     * @param entityName the name of the entity; if {@code null}, an empty entity name is used
     * @param nameValues a map of property names to their values; may be {@code null} or empty - a literal
     *         {@code null} must be cast, as in {@code create("Person", (Map<String, Object>) null)}, because an
     *         uncast {@code null} is ambiguous with {@link #create(Object, Collection)}
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code nameValues} contains a {@code null} property name.
     */
    @SuppressWarnings("deprecation")
    static EntityId create(final String entityName, final Map<String, Object> nameValues) throws IllegalArgumentException {
        final Seid seid = Seid.of(entityName);
        seid.set(nameValues);
        return seid;
    }

    /**
     * Creates an EntityId by extracting ID properties from an entity object.
     * The implementation will use reflection to find properties marked as IDs.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * user.setUserId(12345);
     * user.setName("John");
     * EntityId id = EntityId.create(user);   // creates ID from userId if marked as @Id
     * }</pre>
     *
     * @param entity the entity object to extract ID from; must not be {@code null}
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code entity} is {@code null}, if the entity's class is not a bean class
     *         (see {@link Beans#isBeanClass(Class)}), or if no ID property is defined in the entity class.
     * @throws RuntimeException if entity metadata or an ID property cannot be read; reflection and getter failures are propagated as unchecked exceptions
     */
    static EntityId create(final Object entity) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(entity, cs.entity);

        return Seid.create(entity);
    }

    /**
     * Creates an EntityId by extracting specific properties from an entity object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Product product = new Product();
     * product.setProductCode("ABC");
     * product.setWarehouseId(5);
     * product.setDescription("Example product");
     *
     * EntityId id = EntityId.create(product, Arrays.asList("productCode", "warehouseId"));
     * // Creates ID with only productCode and warehouseId
     * }</pre>
     *
     * @param entity the entity object to extract properties from; must not be {@code null}
     * @param idPropNames the collection of property names to use as ID
     * @return a new EntityId instance
     * @throws IllegalArgumentException if {@code entity} is {@code null}, if {@code idPropNames} is {@code null} or
     *         empty, if the entity's class is not a bean class (see {@link Beans#isBeanClass(Class)}),
     *         if {@code idPropNames} contains {@code null}, or if a named property does not exist on the entity type
     * @throws RuntimeException if entity metadata or an ID property cannot be read; reflection and getter failures are propagated as unchecked exceptions
     */
    static EntityId create(final Object entity, final Collection<String> idPropNames) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(entity, cs.entity);

        return Seid.create(entity, idPropNames);
    }

    /**
     * Returns the entity name associated with this EntityId.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User", "userId", 100);
     * String name = id.entityName();   // returns "User"
     * }</pre>
     *
     * @return the entity name as a String
     */
    String entityName();

    /**
     * Gets the value of a property by name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.id", 12345);
     * Integer userId = id.get("id");   // returns 12345
     * }</pre>
     *
     * @param <T> the expected type of the property value
     * @param propName the property name
     * @return the property value, or {@code null} if not found
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    @MayReturnNull
    <T> T get(String propName) throws IllegalArgumentException;

    /**
     * Gets the value of a property as an {@code int}.
     * If the stored value is a {@link Number}, its {@code intValue()} is returned;
     * otherwise the value is converted via type-conversion. Returns {@code 0} if
     * the property is absent or its value is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("Product.quantity", 50);
     * int qty = id.getInt("quantity");   // returns 50
     * }</pre>
     *
     * @param propName the property name
     * @return the property value as an {@code int}, or {@code 0} if the property is absent or {@code null}
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to the requested type; the concrete exception depends on the selected converter
     */
    int getInt(String propName) throws IllegalArgumentException, RuntimeException;

    /**
     * Gets the value of a property as a {@code long}.
     * If the stored value is a {@link Number}, its {@code longValue()} is returned;
     * otherwise the value is converted via type-conversion. Returns {@code 0L} if
     * the property is absent or its value is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("Transaction.amount", 1000000L);
     * long amount = id.getLong("amount");   // returns 1000000
     * }</pre>
     *
     * @param propName the property name
     * @return the property value as a {@code long}, or {@code 0L} if the property is absent or {@code null}
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to the requested type; the concrete exception depends on the selected converter
     */
    long getLong(String propName) throws IllegalArgumentException, RuntimeException;

    /**
     * Gets the value of a property and converts it to the specified type.
     * If the property is absent or its value is {@code null}, the target type's default value
     * is returned: {@code 0} for primitive types such as {@code int.class}, {@code false} for
     * {@code boolean.class}, an empty container for optional/holder types such as {@code Optional.class},
     * {@code Nullable.class}, or {@code Holder.class}, and {@code null} for other reference types
     * including wrapper types such as {@code Integer.class}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.birthDate", "1990-01-01");
     * LocalDate date = id.get("birthDate", LocalDate.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param propName the property name
     * @param targetType the class to convert the value to
     * @return the property value converted to the target type, or the target type's default value
     *         (typically {@code null} for non-container reference types) if the property
     *         is absent or its value is {@code null}
     * @throws IllegalArgumentException if {@code propName} or {@code targetType} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to the requested type; the concrete exception depends on the selected converter
     */
    @MayReturnNull
    <T> T get(String propName, Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException;

    /**
     * Checks if this EntityId contains a property with the given name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.id", 100, "User.name", "John");
     * boolean hasId = id.containsKey("id");        // returns true
     * boolean hasEmail = id.containsKey("email");  // returns false
     * }</pre>
     *
     * @param propName the property name to check
     * @return {@code true} if the property exists, {@code false} otherwise
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    boolean containsKey(String propName) throws IllegalArgumentException;

    /**
     * Returns an unmodifiable set of all property names in this EntityId.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.id", 100, "User.name", "John");
     * Set<String> keys = id.keySet();   // returns {"id", "name"}
     * }</pre>
     *
     * @return an unmodifiable {@code Set} containing all property names
     */
    Set<String> keySet();

    /**
     * Returns an unmodifiable set of all property name-value entries in this EntityId.
     * The returned entries do not support {@link Map.Entry#setValue(Object)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.id", 100, "User.name", "John");
     * for (Map.Entry<String, Object> entry : id.entrySet()) {
     *     System.out.println(entry.getKey() + " = " + entry.getValue());
     * }
     * }</pre>
     *
     * @return an unmodifiable {@code Set} of read-only {@code Map.Entry} objects containing
     *         property names and values
     */
    Set<Map.Entry<String, Object>> entrySet();

    /**
     * Returns the number of properties in this EntityId.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.of("User.id", 100, "User.name", "John");
     * int count = id.size();   // returns 2
     * }</pre>
     *
     * @return the number of properties
     */
    int size();

    /**
     * Checks if this EntityId is empty (contains no properties).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id1 = EntityId.builder().build();
     * boolean empty1 = id1.isEmpty();   // returns true
     *
     * EntityId id2 = EntityId.of("User.id", 100);
     * boolean empty2 = id2.isEmpty();   // returns false
     * }</pre>
     *
     * @return {@code true} if this EntityId contains no properties, {@code false} otherwise
     */
    default boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Creates a new EntityIdBuilder for building EntityId instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.builder()
     *     .put("userId", 100)
     *     .put("accountId", 200)
     *     .build();
     * }</pre>
     *
     * @return a new EntityIdBuilder instance
     */
    static EntityIdBuilder builder() {
        return new EntityIdBuilder();
    }

    /**
     * Creates a new EntityIdBuilder for building EntityId instances with a specific entity name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId id = EntityId.builder("Customer")
     *     .put("customerId", 1000)
     *     .put("regionCode", "US")
     *     .build();
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty entity name is used
     * @return a new EntityIdBuilder instance
     */
    static EntityIdBuilder builder(final String entityName) {
        return new EntityIdBuilder(entityName);
    }

    /**
     * Builder class for constructing EntityId instances fluently.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * EntityId complexId = EntityId.builder("Order")
     *     .put("orderId", 5000)
     *     .put("customerId", 100)
     *     .put("orderDate", LocalDate.now())
     *     .build();
     * }</pre>
     *
     */
    class EntityIdBuilder {
        private Seid entityId = null;

        EntityIdBuilder() {
        }

        @SuppressWarnings("deprecation")
        EntityIdBuilder(final String entityName) {
            entityId = new Seid(entityName);
        }

        /**
         * Adds a property to the EntityId being built.
         * If this is the first call on a builder created without an entity name,
         * the entity name is derived from {@code idPropName} (the parent portion of
         * a canonical name such as {@code "User.id"}, or an empty string for simple names).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * EntityIdBuilder builder = EntityId.builder("Product")
         *     .put("productId", "ABC123")
         *     .put("warehouseId", 5);
         * }</pre>
         *
         * @param idPropName the property name (may be a simple name or a canonical
         *        name such as {@code "Entity.property"})
         * @param idPropVal the value to associate with the property
         * @return this builder for method chaining
         * @throws IllegalArgumentException if {@code idPropName} is {@code null}
         */
        @SuppressWarnings("deprecation")
        public EntityIdBuilder put(final String idPropName, final Object idPropVal) throws IllegalArgumentException {
            if (entityId == null) {
                entityId = new Seid(idPropName, idPropVal);
            } else {
                entityId.set(idPropName, idPropVal);
            }

            return this;
        }

        /**
         * Builds and returns the EntityId instance.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * EntityId id = EntityId.builder()
         *     .put("id", 100)
         *     .build();
         * }</pre>
         *
         * <p>Each invocation returns a snapshot. Subsequent calls to {@link #put(String, Object)}
         * do not modify identifiers returned by earlier invocations. Building an empty snapshot before
         * the first property is added leaves an unnamed builder free to infer its entity name from that property.</p>
         *
         * @return a snapshot of the constructed EntityId
         */
        @SuppressWarnings("deprecation")
        public EntityId build() {
            if (entityId == null) {
                // A snapshot must not select the builder's name before its first successful put.
                return new Seid(Strings.EMPTY);
            }

            return entityId.copy();
        }
    }
}
