package com.landawn.abacus.parser.entity;

import org.apache.avro.Schema;
import org.apache.avro.generic.GenericEnumSymbol;

public enum AvroTrustStatus implements GenericEnumSymbol<AvroTrustStatus> {
    ACTIVE, INACTIVE;

    public static final Schema SCHEMA$ = new Schema.Parser()
            .parse("{\"type\":\"enum\",\"name\":\"AvroTrustStatus\",\"namespace\":\"com.landawn.abacus.parser.entity\",\"symbols\":[\"ACTIVE\",\"INACTIVE\"]}");

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }
}
