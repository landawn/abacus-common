/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.lang.reflect.TypeVariable;
import java.util.List;
import java.util.Set;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.KryoException;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.esotericsoftware.kryo.serializers.FieldSerializer;
import com.esotericsoftware.kryo.util.Generics;
import com.landawn.abacus.annotation.Internal;

/**
 * Preserves the original field layout for binary input and for values supported by older writers.
 * A nested Sheet whose types conflict with the enclosing Sheet carries a separate, runtime-typed
 * payload. Readers that predate this extension cannot decode that case. In strict registration
 * mode, the internal payload array needs no registration of its own.
 * Copy operations use Kryo's ordinary field copier to preserve cycles and shared references.
 */
@Internal
@SuppressWarnings({ "rawtypes", "unchecked" })
public final class SheetKryoSerializer extends FieldSerializer<Sheet> {
    private WireFields fields;

    /**
     * Creates the serializer for one Kryo instance.
     *
     * @param kryo the instance that owns the field serializers
     */
    public SheetKryoSerializer(final Kryo kryo) {
        super(kryo, Sheet.class);
    }

    private WireFields fields(final Kryo kryo) {
        // Each parser worker owns a Kryo instance. Avoid building a second set of field
        // descriptors on every pool miss when a workload never reads or writes a Sheet.
        if (fields == null) {
            fields = new WireFields(kryo);
        }
        return fields;
    }

    /**
     * Writes the ordered keys, columns and frozen state. A nested sheet with keys or cells
     * incompatible with a final type inherited from its parent uses a separate payload
     * that records their runtime types.
     *
     * @param kryo the instance serializing the object graph
     * @param output the destination for the sheet fields
     * @param sheet the sheet to write
     * @throws KryoException if Kryo cannot write the fields or nested payload
     */
    @Override
    public void write(final Kryo kryo, final Output output, final Sheet sheet) {
        final Sheet.KryoFields data = new Sheet.KryoFields<>(sheet, kryo.getReferences());
        final WireFields serializer = fields(kryo);

        if (!serializer.needsRuntimeTypes(kryo, data)) {
            serializer.write(kryo, output, data);
            return;
        }

        // A Sheet always has two non-null key sets, even when empty. Null sets mark a
        // payload that needs its own runtime types. Older writers could not encode it.
        final Object[] payload = { data._rowKeySet, data._columnKeySet, data._columnList };
        data._rowKeySet = null;
        data._columnKeySet = null;
        data._columnList = null;
        serializer.write(kryo, output, data);
        kryo.writeObject(output, payload, payloadSerializer(kryo));
    }

    /**
     * Reads either supported layout and restores all-null columns without allocating
     * permanent cell storage for them. With reference tracking enabled, nested values
     * may refer back to the sheet being read.
     *
     * @param kryo the instance deserializing the object graph
     * @param input the source of the sheet fields and any nested payload
     * @param type the sheet type requested by Kryo
     * @return the restored sheet in its original key order and frozen state
     * @throws KryoException if Kryo cannot read the fields or nested payload
     */
    @Override
    public Sheet read(final Kryo kryo, final Input input, final Class<? extends Sheet> type) {
        final Sheet target = new Sheet();
        final Sheet.KryoFields data = fields(kryo).readFields(kryo, input, target);

        if (data._rowKeySet == null && data._columnKeySet == null) {
            final Object[] payload = kryo.readObject(input, Object[].class, payloadSerializer(kryo));
            data._rowKeySet = (Set) payload[0];
            data._columnKeySet = (Set) payload[1];
            data._columnList = (List) payload[2];
        }

        return data.restoreInto(target);
    }

    private static Serializer<?> payloadSerializer(final Kryo kryo) {
        // Both ends know the array type, so there is no class ID to register. Respect any
        // caller-supplied serializer and keep normal registration rules for the elements.
        if (kryo.isRegistrationRequired() && kryo.getClassResolver().getRegistration(Object[].class) == null) {
            return kryo.getDefaultSerializer(Object[].class);
        }
        return kryo.getSerializer(Object[].class);
    }

    private static final class WireFields extends FieldSerializer<Sheet.KryoFields> {
        private static final TypeVariable<?>[] TYPES = Sheet.KryoFields.class.getTypeParameters();

        WireFields(final Kryo kryo) {
            super(kryo, Sheet.KryoFields.class);
            if (kryo.isRegistrationRequired()) {
                // Always-null final BiMap fields in KryoFields never write class IDs; supply
                // default serializers if callers did not register BiMap explicitly.
                bindIfUnregistered(kryo, "_rowKeyIndexMap", BiMap.class);
                bindIfUnregistered(kryo, "_columnKeyIndexMap", BiMap.class);
            }
        }

        private void bindIfUnregistered(final Kryo kryo, final String fieldName, final Class<?> fieldType) {
            if (kryo.getClassResolver().getRegistration(fieldType) == null) {
                final CachedField field = getField(fieldName);
                if (field != null) {
                    field.setSerializer(kryo.getDefaultSerializer(fieldType));
                }
            }
        }

        Sheet.KryoFields readFields(final Kryo kryo, final Input input, final Sheet target) {
            final int pop = pushTypeVariables();
            try {
                // Bind Kryo's read reference ID to the real Sheet before reading any field so
                // shared and self-referential sheets resolve to Sheet rather than Sheet.KryoFields.
                kryo.reference(target);
                final Sheet.KryoFields data = new Sheet.KryoFields();
                for (final CachedField field : getFields()) {
                    try {
                        field.read(input, data);
                    } catch (final KryoException ex) {
                        throw ex;
                    } catch (final Exception ex) {
                        throw new KryoException("Error reading " + field + " at position " + input.position(), ex);
                    }
                }
                return data;
            } finally {
                popTypeVariables(pop);
            }
        }

        // Kryo can resolve R, C or V against a parent Sheet when this one appears inside
        // a cell. Preserve the optimized format for matching types and for explicit nested
        // bindings. Only an inherited final type can force an incompatible serializer.
        boolean needsRuntimeTypes(final Kryo kryo, final Sheet.KryoFields<?, ?, ?> data) {
            final Generics generics = kryo.getGenerics();
            if (generics.resolveTypeVariable(TYPES[0]) == null && generics.resolveTypeVariable(TYPES[1]) == null
                    && generics.resolveTypeVariable(TYPES[2]) == null) {
                return false;
            }

            final int pushed = pushTypeVariables();
            try {
                if (incompatible(kryo, generics.resolveTypeVariable(TYPES[0]), data._rowKeySet)
                        || incompatible(kryo, generics.resolveTypeVariable(TYPES[1]), data._columnKeySet)) {
                    return true;
                }

                final Class<?> cellType = generics.resolveTypeVariable(TYPES[2]);
                if (cellType != null && kryo.isFinal(cellType) && data._columnList != null) {
                    for (final List<?> column : data._columnList) {
                        if (incompatible(kryo, cellType, column)) {
                            return true;
                        }
                    }
                }
                return false;
            } finally {
                popTypeVariables(pushed);
            }
        }

        private static boolean incompatible(final Kryo kryo, final Class<?> type, final Iterable<?> values) {
            if (type != null && kryo.isFinal(type)) {
                for (final Object value : values) {
                    if (value != null && !type.isInstance(value)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
