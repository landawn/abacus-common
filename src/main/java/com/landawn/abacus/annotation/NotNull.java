/*
 * Copyright (C) 2024 HaiYang Li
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
 * Documents a required parameter or a non-null return value.
 *
 * <p>On a parameter, this marker requires a value from the caller. Passing {@code null} may
 * cause a {@link NullPointerException} or {@link IllegalArgumentException}, as specified by
 * the method or constructor. A constructor-level marker expresses the overall contract.
 * Mark individual parameters to identify exactly which ones require a value.</p>
 *
 * <p>On a method, the marker guarantees a non-null result whenever the method returns normally.
 * Use {@link MayReturnNull} to document a result that can be {@code null}.</p>
 *
 * <p>IDEs, static analyzers and frameworks can inspect this annotation. The annotation itself
 * performs no validation. For example, {@link com.landawn.abacus.util.N#isSubCollection N.isSubCollection}
 * checks both collection arguments, while {@link com.landawn.abacus.util.Beans#deepCopyAs(Object, Class) Beans.deepCopyAs}
 * checks the target class even when the source object is {@code null}.</p>
 *
 * <p>Check imports when using similarly named annotations. This declaration is distinct from
 * {@code javax.annotation.Nonnull}, {@code jakarta.annotation.Nonnull},
 * {@code org.jetbrains.annotations.NotNull} and {@code jakarta.validation.constraints.NotNull}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * public class Directory {
 *     private final Map<String, String> displayNames;
 *
 *     public Directory(@NotNull Map<String, String> displayNames) {
 *         this.displayNames = Objects.requireNonNull(displayNames);
 *     }
 *
 *     @NotNull
 *     public String displayName(@NotNull String username) {
 *         String name = displayNames.get(Objects.requireNonNull(username));
 *         return name != null ? name : username;
 *     }
 * }
 * }</pre>
 *
 * @see MayReturnNull
 * @see NullSafe
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.PARAMETER })
public @interface NotNull {
}
