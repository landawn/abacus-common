package com.landawn.abacus.parser.entity;

import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;
import org.apache.avro.specific.SpecificRecordBase;

public class AvroNpeOnPutRecord extends SpecificRecordBase implements SpecificRecord {
    public static final Schema SCHEMA$ = new Schema.Parser().parse(
            "{\"type\":\"record\",\"name\":\"AvroNpeOnPutRecord\",\"namespace\":\"com.landawn.abacus.parser.entity\",\"fields\":[{\"name\":\"payload\",\"type\":\"string\"}]}");

    public static volatile boolean failOnPut;
    public CharSequence payload;

    public AvroNpeOnPutRecord() {
    }

    public AvroNpeOnPutRecord(final CharSequence payload) {
        this.payload = payload;
    }

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }

    @Override
    public Object get(final int field) {
        if (field == 0) {
            return payload;
        }
        throw new IndexOutOfBoundsException();
    }

    @Override
    public void put(final int field, final Object value) {
        if (failOnPut) {
            throw new NullPointerException("boom from SpecificRecord.put");
        }
        if (field == 0) {
            payload = (CharSequence) value;
        } else {
            throw new IndexOutOfBoundsException();
        }
    }
}
