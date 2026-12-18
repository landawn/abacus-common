/*
 * Copyright (C) 2020 HaiYang Li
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

package com.landawn.abacus.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Identifies the static factory that reconstructs an object from a single serialized value.
 *
 * <p>Pair the factory with the field or no-argument method marked with {@link JsonXmlValue}.
 * During deserialization, the type handler decodes the wrapped value and passes it to the
 * factory. For example, a class that wraps a string can validate that string before
 * constructing an instance.</p>
 *
 * <p>Declare exactly one creator method on the class. It must be {@code static}, take exactly
 * one parameter compatible with the wrapped value, and return the enclosing type or a subtype.
 * Generic arguments count when checking compatibility. A factory accepting
 * {@code Collection<String>} can receive a wrapped {@code List<String>}. Unbound variables
 * and wildcards are decoded through their upper bounds, so a wrapped {@code List<?>} cannot
 * supply a {@code List<Integer>} parameter. A return type of {@code Box<? extends Number>}
 * likewise cannot guarantee a requested {@code Box<Integer>}.</p>
 *
 * <p>When Jackson annotations are available, the type handler also recognizes enabled Jackson
 * {@code @JsonCreator} methods and {@code @JsonValue} members. It rejects missing, duplicate
 * or incompatible members when it inspects the class.</p>
 *
 * <p><b>Usage Examples:</b></p>
 *
 * <p><b>Static factory as creator (paired with {@link JsonXmlValue}):</b></p>
 * <pre>{@code
 * public final class EmailAddress {
 *     @JsonXmlValue
 *     private final String value;
 *
 *     private EmailAddress(String value) {
 *         this.value = value;
 *     }
 *
 *     @JsonXmlCreator
 *     public static EmailAddress of(String value) {
 *         if (!value.contains("@")) {
 *             throw new IllegalArgumentException("Invalid email: " + value);
 *         }
 *         return new EmailAddress(value);
 *     }
 * }
 *
 * // Serializes to: "alice@example.com"
 * // Deserializes by invoking the @JsonXmlCreator factory method.
 * }</pre>
 *
 * <p><b>Static factory with custom parsing:</b></p>
 * <pre>{@code
 * public final class Money {
 *     @JsonXmlValue
 *     private final String value;       // "USD 19.99" (example value)
 *
 *     private Money(String value) { this.value = value; }
 *
 *     @JsonXmlCreator
 *     public static Money parse(String value) {
 *         // Custom parsing logic.
 *         return new Money(value);
 *     }
 * }
 * }</pre>
 *
 * @see JsonXmlValue
 * @see JsonXmlField
 * @see com.landawn.abacus.type.TypeFactory
 * @see com.landawn.abacus.type.ObjectType
 */
@Documented
@Target({ ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface JsonXmlCreator {

}
