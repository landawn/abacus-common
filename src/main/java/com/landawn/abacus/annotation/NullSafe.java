/*
 * Copyright (C) 2018 HaiYang Li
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
 * Indicates that a method, constructor or parameter accepts {@code null} input.
 *
 * <p>On a parameter, the marker applies to that argument. On a method or constructor, it
 * describes how the operation handles null inputs. The operation's documentation specifies
 * the result, such as an empty collection, a default value or an early return.</p>
 *
 * <p>For example, {@link com.landawn.abacus.util.Array#asList(Object...) Array.asList} treats
 * a null array as empty. A null element within a non-null array still occupies its own position.
 * Other methods can impose their own restrictions on elements.</p>
 *
 * <p>This marker concerns inputs. The result may itself be {@code null}, as in the
 * {@code trim} example below. Use {@link NotNull} or {@link MayReturnNull} on a method
 * to document its return value.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * public class StringUtils {
 *     @NullSafe
 *     @MayReturnNull
 *     public static String trim(@NullSafe String input) {
 *         return input == null ? null : input.trim();
 *     }
 *
 *     @NullSafe
 *     public static boolean isEmpty(@NullSafe String str) {
 *         return str == null || str.length() == 0;
 *     }
 *
 *     @NullSafe
 *     public static List<String> parseTokens(@NullSafe String input) {
 *         if (input == null) {
 *             return Collections.emptyList();
 *         }
 *         return Arrays.asList(input.split(","));
 *     }
 *
 *     @NullSafe
 *     public static Optional<String> toOptional(@NullSafe String value) {
 *         return Optional.ofNullable(value);
 *     }
 * }
 * }</pre>
 *
 * @see MayReturnNull
 * @see NotNull
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.PARAMETER })
public @interface NullSafe {
}
