package com.landawn.abacus.parser.discovery.sub2;

import com.landawn.abacus.parser.discovery.PetMarker;

public class PetThing implements PetMarker {
    private String name;

    @Override
    public String getName() {
        return name;
    }

    public void setName(final String name) {
        this.name = name;
    }
}
