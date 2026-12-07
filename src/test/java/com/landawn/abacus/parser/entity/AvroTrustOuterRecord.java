package com.landawn.abacus.parser.entity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;
import org.apache.avro.specific.SpecificRecordBase;

public class AvroTrustOuterRecord extends SpecificRecordBase implements SpecificRecord {
    public static final Schema SCHEMA$ = new Schema.Parser()
            .parse("{\"type\":\"record\",\"name\":\"AvroTrustOuterRecord\",\"namespace\":\"com.landawn.abacus.parser.entity\"," + "\"fields\":["
                    + "{\"name\":\"inner\",\"type\":{\"type\":\"record\",\"name\":\"AvroTrustInnerRecord\",\"fields\":[{\"name\":\"label\",\"type\":\"string\"}]}},"
                    + "{\"name\":\"status\",\"type\":{\"type\":\"enum\",\"name\":\"AvroTrustStatus\",\"symbols\":[\"ACTIVE\",\"INACTIVE\"]}},"
                    + "{\"name\":\"token\",\"type\":{\"type\":\"fixed\",\"name\":\"AvroTrustFixed\",\"size\":4}},"
                    + "{\"name\":\"optInner\",\"type\":[\"null\",\"AvroTrustInnerRecord\"],\"default\":null},"
                    + "{\"name\":\"innerList\",\"type\":{\"type\":\"array\",\"items\":\"AvroTrustInnerRecord\"}},"
                    + "{\"name\":\"innerMap\",\"type\":{\"type\":\"map\",\"values\":\"AvroTrustInnerRecord\"}}" + "]}");

    public AvroTrustInnerRecord inner;
    public AvroTrustStatus status;
    public AvroTrustFixed token;
    public AvroTrustInnerRecord optInner;
    public List<AvroTrustInnerRecord> innerList;
    public Map<String, AvroTrustInnerRecord> innerMap;

    public AvroTrustOuterRecord() {
    }

    public AvroTrustOuterRecord(final AvroTrustInnerRecord inner, final AvroTrustStatus status, final AvroTrustFixed token, final AvroTrustInnerRecord optInner,
            final List<AvroTrustInnerRecord> innerList, final Map<String, AvroTrustInnerRecord> innerMap) {
        this.inner = inner;
        this.status = status;
        this.token = token;
        this.optInner = optInner;
        this.innerList = innerList;
        this.innerMap = innerMap;
    }

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }

    @Override
    public Object get(final int field) {
        return switch (field) {
            case 0 -> inner;
            case 1 -> status;
            case 2 -> token;
            case 3 -> optInner;
            case 4 -> innerList;
            case 5 -> innerMap;
            default -> throw new IndexOutOfBoundsException();
        };
    }

    @SuppressWarnings("unchecked")
    @Override
    public void put(final int field, final Object value) {
        switch (field) {
            case 0 -> inner = (AvroTrustInnerRecord) value;
            case 1 -> status = (AvroTrustStatus) value;
            case 2 -> token = (AvroTrustFixed) value;
            case 3 -> optInner = (AvroTrustInnerRecord) value;
            case 4 -> innerList = (List<AvroTrustInnerRecord>) value;
            case 5 -> {
                final Map<?, ?> raw = (Map<?, ?>) value;
                final Map<String, AvroTrustInnerRecord> converted = new HashMap<>();
                for (final Map.Entry<?, ?> entry : raw.entrySet()) {
                    converted.put(entry.getKey().toString(), (AvroTrustInnerRecord) entry.getValue());
                }
                innerMap = converted;
            }
            default -> throw new IndexOutOfBoundsException();
        }
    }
}
