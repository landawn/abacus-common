/*
 * Copyright (C) 2017 HaiYang Li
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

import java.util.List;

import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple1;

/**
 * Type handler for {@link Tuple1} objects.
 * This class provides serialization and deserialization support for 1-element tuple instances.
 * The serialization format is a JSON array: {@code [t1]}.
 *
 * @param <T1> the type of the single element in the tuple
 */
@SuppressWarnings("java:S2160")
public class Tuple1Type<T1> extends AbstractTupleType<Tuple1<T1>> {

    /**
     * Constructs a Tuple1Type instance with the specified element type.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param t1TypeName the name of the element type
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    Tuple1Type(final String t1TypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(t1TypeName));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Tuple1Type(final Type<T1> t1Type) {
        super(ClassUtil.getCanonicalClassName(Tuple1.class) + SK.LESS_THAN + t1Type.name() + SK.GREATER_THAN,
                ClassUtil.getSimpleClassName(Tuple1.class) + SK.LESS_THAN + t1Type.declaringName() + SK.GREATER_THAN, (Class) Tuple1.class, List.of(t1Type));
    }

    /**
     * Reconstructs a {@link Tuple1} from an already type-converted element array.
     * The array is expected to contain exactly one element matching the tuple's parameter type.
     *
     * @param converted the array of converted element values (must be of length 1)
     * @return a new {@code Tuple1} containing the single element
     * @throws NullPointerException if {@code converted} is {@code null}.
     * @throws ArrayIndexOutOfBoundsException if {@code converted} contains fewer than 1 elements.
     */
    @SuppressWarnings("unchecked")
    @Override
    protected Tuple1<T1> fromArray(final Object[] converted) throws NullPointerException, ArrayIndexOutOfBoundsException {
        return Tuple.of((T1) converted[0]);
    }

    /**
     * Generates the type name for a Tuple1 with the specified element type name.
     *
     * @param t1TypeName the type name of the single element
     * @param isDeclaringName if {@code true}, formats {@code Tuple1<t1Type.declaringName()>};
     *                        if {@code false}, formats {@code com.landawn.abacus.util.Tuple.Tuple1<t1Type.name()>}
     * @return the formatted type name string
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String t1TypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Tuple1.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Tuple1.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).name() + SK.GREATER_THAN;
        }
    }
}
