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
import com.landawn.abacus.util.Tuple.Tuple2;

/**
 * Type handler for {@link Tuple2} objects.
 * This class provides serialization and deserialization support for 2-element tuple instances
 * containing elements of potentially different types. The serialization format is a JSON array:
 * {@code [t1, t2]}.
 *
 * @param <T1> the type of the first element in the tuple
 * @param <T2> the type of the second element in the tuple
 */
@SuppressWarnings("java:S2160")
public class Tuple2Type<T1, T2> extends AbstractTupleType<Tuple2<T1, T2>> {

    /**
     * Constructs a Tuple2Type instance with the specified element types.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param t1TypeName the name of the first element type
     * @param t2TypeName the name of the second element type
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    Tuple2Type(final String t1TypeName, final String t2TypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(t1TypeName), TypeFactory.getType(t2TypeName));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Tuple2Type(final Type<T1> t1Type, final Type<T2> t2Type) {
        super(ClassUtil.getCanonicalClassName(Tuple2.class) + SK.LESS_THAN + t1Type.name() + SK.COMMA_SPACE + t2Type.name() + SK.GREATER_THAN,
                ClassUtil.getSimpleClassName(Tuple2.class) + SK.LESS_THAN + t1Type.declaringName() + SK.COMMA_SPACE + t2Type.declaringName() + SK.GREATER_THAN,
                (Class) Tuple2.class, List.of(t1Type, t2Type));
    }

    /**
     * Reconstructs a {@link Tuple2} from an already type-converted element array.
     * The array is expected to contain exactly two elements matching the tuple's parameter types.
     *
     * @param converted the array of converted element values (must be of length 2)
     * @return a new {@code Tuple2} containing the two elements in order
     * @throws NullPointerException if {@code converted} is {@code null}.
     * @throws ArrayIndexOutOfBoundsException if {@code converted} contains fewer than 2 elements.
     */
    @SuppressWarnings("unchecked")
    @Override
    protected Tuple2<T1, T2> fromArray(final Object[] converted) throws NullPointerException, ArrayIndexOutOfBoundsException {
        return Tuple.of((T1) converted[0], (T2) converted[1]);
    }

    /**
     * Generates the type name for a Tuple2 with the specified element type names.
     *
     * @param t1TypeName the type name of the first element
     * @param t2TypeName the type name of the second element
     * @param isDeclaringName if {@code true}, formats {@code Tuple2<t1Type.declaringName(), t2Type.declaringName()>};
     *                        if {@code false}, formats {@code com.landawn.abacus.util.Tuple.Tuple2<t1Type.name(), t2Type.name()>}
     * @return the formatted type name string
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String t1TypeName, final String t2TypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Tuple2.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(t2TypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Tuple2.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(t2TypeName).name() + SK.GREATER_THAN;
        }
    }
}
