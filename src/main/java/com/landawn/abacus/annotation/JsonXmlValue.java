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
 * Marks the instance field or no-argument method that supplies the entire serialized value
 * of an object. This is the abacus counterpart of Jackson's {@code @JsonValue}.
 *
 * <p>For example, a customer identifier that wraps a long can serialize directly as {@code 42}.
 * During deserialization, the type handler passes the decoded value to the static factory
 * marked with {@link JsonXmlCreator}.</p>
 *
 * <p>Declare exactly one value member on the class. A field holds the wrapped value directly.
 * A method must take no arguments and return a value. In either case, the declared value type
 * must differ from the enclosing class and be compatible with the creator's parameter,
 * including its generic arguments. The value type must also resolve without cycling back to
 * this declaration through another wrapper or a container.</p>
 *
 * <p>The native XML parsers write a structured value as JSON inside the XML element.
 * For example, a wrapped list containing the single string {@code "a,b"} keeps its JSON
 * quotation marks so the creator receives one list element.</p>
 *
 * <p>When Jackson annotations are available, the type handler also recognizes enabled Jackson
 * {@code @JsonValue} members and {@code @JsonCreator} methods. An enum with a value annotation
 * can omit its creator only when the member uses Jackson's {@code @JsonValue} alone.</p>
 *
 * <p><b>Usage Examples:</b></p>
 *
 * <p><b>Wrapper type with one meaningful value:</b></p>
 * <pre>{@code
 * public final class CustomerId {
 *     @JsonXmlValue
 *     private final long value;
 *
 *     private CustomerId(long value) { this.value = value; }
 *
 *     @JsonXmlCreator
 *     public static CustomerId of(long value) { return new CustomerId(value); }
 *
 *     public long value() { return value; }
 * }
 *
 * // CustomerId.of(42)  ->  serialized as: 42
 * //                    ->  NOT as: {"value": 42}
 * }</pre>
 *
 * <p><b>Method-style value (e.g., to apply a transformation before serialization):</b></p>
 * <pre>{@code
 * public final class Amount {
 *     private final BigDecimal raw;
 *     private final String currency;
 *
 *     private Amount(BigDecimal raw, String currency) { this.raw = raw; this.currency = currency; }
 *
 *     @JsonXmlCreator
 *     public static Amount parse(String s) {
 *         String[] parts = s.split(" ");
 *         return new Amount(new BigDecimal(parts[1]), parts[0]);
 *     }
 *
 *     @JsonXmlValue
 *     public String toWireFormat() {
 *         return currency + " " + raw.toPlainString();
 *     }
 * }
 * // Amount.parse("USD 19.99")  ->  serializes as "USD 19.99"
 * }</pre>
 *
 * @see JsonXmlCreator
 * @see JsonXmlField
 * @see com.landawn.abacus.type.TypeFactory
 * @see com.landawn.abacus.type.ObjectType
 */
@Documented
@Target({ ElementType.METHOD, ElementType.FIELD })
@Retention(RetentionPolicy.RUNTIME)
public @interface JsonXmlValue {

}
