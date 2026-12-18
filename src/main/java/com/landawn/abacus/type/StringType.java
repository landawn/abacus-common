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

package com.landawn.abacus.type;

/**
 * Standard handler for strings. String inputs pass through unchanged.
 * Other values follow {@link AbstractStringType#valueOf(Object)}, including
 * its ownership rules for readers and JDBC character locators.
 *
 * <pre>{@code
 * Type<String> strings = Type.of(String.class);
 * strings.valueOf("hello");        // "hello"
 * strings.valueOf((Object) 123);   // "123"
 * strings.valueOf((String) null);  // null
 * }</pre>
 *
 */
public class StringType extends AbstractStringType {

    /**
     * The type name identifier for String type, equal to the simple class name {@code "String"}.
     */
    public static final String STRING = String.class.getSimpleName();

    /**
     * Package-private constructor for StringType.
     * This constructor is called by the TypeFactory to create String type instances.
     */
    StringType() {
        super(STRING);
    }
}
