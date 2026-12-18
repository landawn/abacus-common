package com.landawn.abacus.util;

/**
 * Defines strategies for representing enum values during type conversion or persistence.
 * The choice between {@link #NAME}, {@link #ORDINAL}, and {@link #CODE} affects data
 * portability, storage size, and resilience to code changes.
 *
 * <p>Set the general or database representation with
 * {@link com.landawn.abacus.annotation.Type#enumerated() @Type(enumerated = ...)}.
 * For JSON and XML, see the precedence rules on
 * {@link com.landawn.abacus.annotation.JsonXmlField#enumerated()} and
 * {@link com.landawn.abacus.annotation.JsonXmlConfig#enumerated()}.</p>
 *
 * <p>For example, the same priority can be stored by name, declaration position, or explicit code.</p>
 * <pre>{@code
 * import com.landawn.abacus.annotation.Type;
 * import com.landawn.abacus.util.EnumType;
 *
 * class Task {
 *     public enum Priority {
 *         LOW(10), HIGH(20);
 *         private final int code;
 *         Priority(int code) { this.code = code; }
 *         public int code() { return code; }
 *     }
 *
 *     @Type(enumerated = EnumType.NAME)
 *     public Priority byName = Priority.HIGH;      // "HIGH"
 *
 *     @Type(enumerated = EnumType.ORDINAL)
 *     public Priority byOrdinal = Priority.HIGH;   // 1
 *
 *     @Type(enumerated = EnumType.CODE)
 *     public Priority byCode = Priority.HIGH;      // 20
 * }
 * }</pre>
 */
public enum EnumType {

    /**
     * Persists an enumerated type property or field as a string using its constant name.
     *
     * <p>This is the recommended approach as it's readable, maintainable, and resilient
     * to enum reordering. Renaming or removing a constant referenced by persisted data
     * requires a migration or an explicit compatibility mapping.</p>
     *
     * <p><b>Usage Examples:</b> For enum {@code Status { PENDING, ACTIVE, CLOSED }},
     * values are stored as "PENDING", "ACTIVE", "CLOSED". You can safely reorder
     * or add new values without breaking existing data.</p>
     *
     * <p><b>Benefits:</b></p>
     * <ul>
     *   <li>Human-readable data in storage</li>
     *   <li>Resilient to enum reordering</li>
     *   <li>Easier debugging and data inspection</li>
     *   <li>Safe to add new enum values</li>
     * </ul>
     */
    NAME,

    /**
     * Persists an enumerated type property or field as an integer using its ordinal position.
     *
     * <p><b>Warning:</b> This representation is fragile as it depends on the declaration order
     * of enum constants. Inserting or removing constants before existing constants,
     * or reordering them, changes their ordinals and can break compatibility with
     * persisted data. Appending constants preserves existing ordinals.</p>
     *
     * <p><b>Usage Examples:</b> For enum {@code Status { PENDING, ACTIVE, CLOSED }},
     * values are stored as 0, 1, 2 respectively. If you later change it to
     * {@code Status { ACTIVE, PENDING, CLOSED }}, persisted 0 and 1 values change meaning;
     * persisted 2 values still refer to {@code CLOSED}.</p>
     *
     * <p><b>Use when:</b></p>
     * <ul>
     *   <li>Storage space is critical</li>
     *   <li>The enum is guaranteed to never change order</li>
     *   <li>Performance is a priority and enum order is stable</li>
     * </ul>
     */
    ORDINAL,

    /**
     * Persists an enumerated type property or field as an integer using a predefined code value,
     * supplied by a public instance method {@code int code()} or {@code int intValue()}.
     *
     * <p>Reordering constants preserves their explicitly assigned codes. A qualifying method
     * takes no arguments and returns a primitive {@code int}. The handler prefers {@code code()}
     * when both methods qualify. Type resolution fails if no suitable accessor exists or if two
     * constants return the same code.</p>
     */
    CODE
}
