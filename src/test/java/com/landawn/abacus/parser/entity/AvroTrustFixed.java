package com.landawn.abacus.parser.entity;

import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;

import org.apache.avro.Schema;
import org.apache.avro.specific.FixedSize;
import org.apache.avro.specific.SpecificFixed;

@FixedSize(4)
public class AvroTrustFixed extends SpecificFixed {
    private static final long serialVersionUID = 1L;
    public static final Schema SCHEMA$ = new Schema.Parser()
            .parse("{\"type\":\"fixed\",\"name\":\"AvroTrustFixed\",\"namespace\":\"com.landawn.abacus.parser.entity\",\"size\":4}");

    public AvroTrustFixed() {
        super();
    }

    public AvroTrustFixed(final byte[] bytes) {
        super(bytes);
    }

    @Override
    public Schema getSchema() {
        return SCHEMA$;
    }

    @Override
    public void writeExternal(final ObjectOutput out) throws IOException {
        out.write(bytes());
    }

    @Override
    public void readExternal(final ObjectInput in) throws IOException {
        in.readFully(bytes());
    }
}
