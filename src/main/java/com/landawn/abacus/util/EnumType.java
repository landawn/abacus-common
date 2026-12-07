package com.landawn.abacus.util;

/**
 * Defines strategies for representing enum values during type conversion or persistence.
 * The choice between {@link #NAME}, {@link #ORDINAL}, and {@link #CODE} affects data
 * portability, storage size, and resilience to code changes.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * public enum Status { PENDING, ACTIVE, SUSPENDED, CLOSED }
 *
 * // Using NAME - stored as "ACTIVE", "SUSPENDED", etc.
 * @Type(enumerated = EnumType.NAME)
 * private Status accountStatus;
 *
 * // Using ORDINAL - stored as 0, 1, 2, 3
 * @Type(enumerated = EnumType.ORDINAL)
 * private Status orderStatus;
 *
 * // Using CODE - stored via public int code() (or int intValue())
 * public enum Priority {
 *     LOW(10), HIGH(20);
 *     private final int code;
 *     Priority(int code) { this.code = code; }
 *     public int code() { return code; }
 * }
 * @Type(enumerated = EnumType.CODE)
 * private Priority taskPriority;
 * }</pre>
 *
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
     * supplied by a public {@code int code()} method on the enum constant, or by a public
     * {@code int intValue()} method when {@code code()} is not present.
     *
     * <p>Unlike {@link #ORDINAL}, the code value is explicitly assigned by the enum author
     * and is stable across reordering, making it safer for long-lived persisted data.
     * The enum must expose one of those public accessors with an exact primitive {@code int}
     * return type (if both are present, {@code code()} takes precedence), and every constant must
     * return a distinct code value; otherwise type resolution fails with a runtime exception.</p>
     */
    CODE
}
