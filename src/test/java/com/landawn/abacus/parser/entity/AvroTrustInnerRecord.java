package com.landawn.abacus.parser.entity;

import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;
import org.apache.avro.specific.SpecificRecordBase;

public class AvroTrustInnerRecord extends SpecificRecordBase implements SpecificRecord {
    public static final Schema SCHEMA$ = new Schema.Parser().parse(
            "{\"type\":\"record\",\"name\":\"AvroTrustInnerRecord\",\"namespace\":\"com.landawn.abacus.parser.entity\",\"fields\":[{\"name\":\"label\",\"type\":\"string\"}]}");

    public CharSequence label;

    public AvroTrustInnerRecord() {
    }

    public AvroTrustInnerRecord(final CharSequence label) {
        this.label = label;
    }

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }

    @Override
    public Object get(final int field) {
        if (field == 0) {
            return label;
        }
        throw new IndexOutOfBoundsException();
    }

    @Override
    public void put(final int field, final Object value) {
        if (field == 0) {
            label = (CharSequence) value;
        } else {
            throw new IndexOutOfBoundsException();
        }
    }
}
