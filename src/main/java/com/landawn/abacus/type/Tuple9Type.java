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
import com.landawn.abacus.util.Tuple.Tuple9;

/**
 * Type handler for {@link Tuple9} objects.
 * This class provides serialization and deserialization support for 9-element tuple instances
 * containing elements of potentially different types. The serialization format is a JSON array:
 * {@code [t1, t2, t3, t4, t5, t6, t7, t8, t9]}.
 *
 * @param <T1> the type of the first element in the tuple
 * @param <T2> the type of the second element in the tuple
 * @param <T3> the type of the third element in the tuple
 * @param <T4> the type of the fourth element in the tuple
 * @param <T5> the type of the fifth element in the tuple
 * @param <T6> the type of the sixth element in the tuple
 * @param <T7> the type of the seventh element in the tuple
 * @param <T8> the type of the eighth element in the tuple
 * @param <T9> the type of the ninth element in the tuple
 */
@SuppressWarnings("java:S2160")
public class Tuple9Type<T1, T2, T3, T4, T5, T6, T7, T8, T9> extends AbstractTupleType<Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9>> {

    /**
     * Constructs a Tuple9Type instance with the specified element types.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param t1TypeName the name of the first element type
     * @param t2TypeName the name of the second element type
     * @param t3TypeName the name of the third element type
     * @param t4TypeName the name of the fourth element type
     * @param t5TypeName the name of the fifth element type
     * @param t6TypeName the name of the sixth element type
     * @param t7TypeName the name of the seventh element type
     * @param t8TypeName the name of the eighth element type
     * @param t9TypeName the name of the ninth element type
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    Tuple9Type(final String t1TypeName, final String t2TypeName, final String t3TypeName, final String t4TypeName, final String t5TypeName,
            final String t6TypeName, final String t7TypeName, final String t8TypeName, final String t9TypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(t1TypeName), TypeFactory.getType(t2TypeName), TypeFactory.getType(t3TypeName), TypeFactory.getType(t4TypeName),
                TypeFactory.getType(t5TypeName), TypeFactory.getType(t6TypeName), TypeFactory.getType(t7TypeName), TypeFactory.getType(t8TypeName),
                TypeFactory.getType(t9TypeName));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Tuple9Type(final Type<T1> t1Type, final Type<T2> t2Type, final Type<T3> t3Type, final Type<T4> t4Type, final Type<T5> t5Type, final Type<T6> t6Type,
            final Type<T7> t7Type, final Type<T8> t8Type, final Type<T9> t9Type) {
        super(ClassUtil.getCanonicalClassName(Tuple9.class) + SK.LESS_THAN + t1Type.name() + SK.COMMA_SPACE + t2Type.name() + SK.COMMA_SPACE + t3Type.name()
                + SK.COMMA_SPACE + t4Type.name() + SK.COMMA_SPACE + t5Type.name() + SK.COMMA_SPACE + t6Type.name() + SK.COMMA_SPACE + t7Type.name()
                + SK.COMMA_SPACE + t8Type.name() + SK.COMMA_SPACE + t9Type.name() + SK.GREATER_THAN,
                ClassUtil.getSimpleClassName(Tuple9.class) + SK.LESS_THAN + t1Type.declaringName() + SK.COMMA_SPACE + t2Type.declaringName() + SK.COMMA_SPACE
                        + t3Type.declaringName() + SK.COMMA_SPACE + t4Type.declaringName() + SK.COMMA_SPACE + t5Type.declaringName() + SK.COMMA_SPACE
                        + t6Type.declaringName() + SK.COMMA_SPACE + t7Type.declaringName() + SK.COMMA_SPACE + t8Type.declaringName() + SK.COMMA_SPACE
                        + t9Type.declaringName() + SK.GREATER_THAN,
                (Class) Tuple9.class, List.of(t1Type, t2Type, t3Type, t4Type, t5Type, t6Type, t7Type, t8Type, t9Type));
    }

    /**
     * Reconstructs a {@link Tuple9} from an already type-converted element array.
     * The array is expected to contain exactly nine elements matching the tuple's parameter types.
     *
     * @param converted the array of converted element values (must be of length 9)
     * @return a new {@code Tuple9} containing the nine elements in order
     * @throws NullPointerException if {@code converted} is {@code null}.
     * @throws ArrayIndexOutOfBoundsException if {@code converted} contains fewer than 9 elements.
     */
    @SuppressWarnings({ "unchecked", "deprecation" })
    @Override
    protected Tuple9<T1, T2, T3, T4, T5, T6, T7, T8, T9> fromArray(final Object[] converted) throws NullPointerException, ArrayIndexOutOfBoundsException {
        return Tuple.of((T1) converted[0], (T2) converted[1], (T3) converted[2], (T4) converted[3], (T5) converted[4], (T6) converted[5], (T7) converted[6],
                (T8) converted[7], (T9) converted[8]);
    }

    /**
     * Generates the type name for a Tuple9 with the specified element type names.
     *
     * @param t1TypeName the type name of the first element
     * @param t2TypeName the type name of the second element
     * @param t3TypeName the type name of the third element
     * @param t4TypeName the type name of the fourth element
     * @param t5TypeName the type name of the fifth element
     * @param t6TypeName the type name of the sixth element
     * @param t7TypeName the type name of the seventh element
     * @param t8TypeName the type name of the eighth element
     * @param t9TypeName the type name of the ninth element
     * @param isDeclaringName if {@code true}, formats {@code Tuple9<t1Type.declaringName(), ...>};
     *                        if {@code false}, formats {@code com.landawn.abacus.util.Tuple.Tuple9<t1Type.name(), ...>}
     * @return the formatted type name string
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String t1TypeName, final String t2TypeName, final String t3TypeName, final String t4TypeName,
            final String t5TypeName, final String t6TypeName, final String t7TypeName, final String t8TypeName, final String t9TypeName,
            final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Tuple9.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(t2TypeName).declaringName() + SK.COMMA_SPACE + TypeFactory.getType(t3TypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(t4TypeName).declaringName() + SK.COMMA_SPACE + TypeFactory.getType(t5TypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(t6TypeName).declaringName() + SK.COMMA_SPACE + TypeFactory.getType(t7TypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(t8TypeName).declaringName() + SK.COMMA_SPACE + TypeFactory.getType(t9TypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Tuple9.class) + SK.LESS_THAN + TypeFactory.getType(t1TypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(t2TypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(t3TypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(t4TypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(t5TypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(t6TypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(t7TypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(t8TypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(t9TypeName).name() + SK.GREATER_THAN;
        }
    }
}
