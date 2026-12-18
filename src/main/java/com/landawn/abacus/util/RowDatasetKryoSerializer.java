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

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.KryoException;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.esotericsoftware.kryo.serializers.FieldSerializer;
import com.landawn.abacus.annotation.Internal;

/**
 * Stores the logical contents of a dataset in its original Kryo field layout.
 * Copy operations also preserve shared and cyclic cell references.
 */
@Internal
public final class RowDatasetKryoSerializer extends Serializer<RowDataset> {
    /**
     * Creates a serializer that builds field descriptors lazily for each calling Kryo instance.
     */
    public RowDatasetKryoSerializer() {
    }

    // Build a FieldSerializer directly instead of querying kryo.getSerializer(RowDataset.KryoFields.class),
    // which fails when registrationRequired is true because RowDataset.KryoFields is package-private.
    private static WireFields fields(final Kryo kryo) {
        // Pooled Kryo instances share this serializer. Keep descriptors in each instance's
        // persistent context so alternating callers reuse them without retaining the pool.
        final var context = kryo.getContext();
        final WireFields cached = (WireFields) context.get(WireFields.class);
        if (cached != null) {
            return cached;
        }

        final WireFields created = new WireFields(kryo);
        context.put(WireFields.class, created);
        return created;
    }

    /**
     * Writes the columns, row position, properties, missing-property policy and frozen state.
     * For a slice, only the visible cells are written, so reading it does not require its parent.
     *
     * @param kryo the instance serializing the object graph
     * @param output the destination for the dataset fields
     * @param value the dataset or slice to write
     * @throws KryoException if Kryo cannot write the fields
     */
    @Override
    public void write(final Kryo kryo, final Output output, final RowDataset value) {
        fields(kryo).write(kryo, output, new RowDataset.KryoFields(value));
    }

    /**
     * Reads a standalone dataset and validates its column names and lengths. With reference
     * tracking enabled, cells and properties may refer back to the dataset being read.
     *
     * @param kryo the instance deserializing the object graph
     * @param input the source of the dataset fields
     * @param type the dataset type requested by Kryo
     * @return the restored dataset, using {@link Dataset.MissingPropertyPolicy#IGNORE} if the policy was absent
     * @throws KryoException if Kryo cannot read the fields
     * @throws IllegalArgumentException if the column names or dimensions are invalid
     */
    @Override
    public RowDataset read(final Kryo kryo, final Input input, final Class<? extends RowDataset> type) {
        final RowDataset target = new RowDataset();
        return fields(kryo).readFields(kryo, input, target).restoreInto(target);
    }

    /**
     * Copies the visible rows into independent column storage. Kryo's copy mode determines
     * whether the cell values and property values are themselves copied.
     *
     * @param kryo the instance tracking copies in this object graph
     * @param original the dataset or slice to copy
     * @return a standalone copy with the original row position, policy and frozen state
     * @throws KryoException if Kryo cannot copy a nested value
     */
    @Override
    public RowDataset copy(final Kryo kryo, final RowDataset original) {
        return RowDataset.KryoFields.copy(kryo, original);
    }

    private static final class WireFields extends FieldSerializer<RowDataset.KryoFields> {
        WireFields(final Kryo kryo) {
            super(kryo, RowDataset.KryoFields.class);
            if (kryo.isRegistrationRequired()) {
                // Final fields never write class IDs; supply default serializers if callers did not register them.
                bindIfUnregistered(kryo, "_columnIndexes", int[].class);
                bindIfUnregistered(kryo, "missingPropertyPolicy", Dataset.MissingPropertyPolicy.class);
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

        RowDataset.KryoFields readFields(final Kryo kryo, final Input input, final RowDataset target) {
            final int pop = pushTypeVariables();
            try {
                // Bind Kryo's read reference ID to the real RowDataset before reading any field so
                // shared and self-referential datasets resolve to RowDataset rather than KryoFields.
                kryo.reference(target);
                final RowDataset.KryoFields data = new RowDataset.KryoFields();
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
    }
}
