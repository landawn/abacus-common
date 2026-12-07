package com.landawn.abacus.parser.discovery.sub1;

import com.landawn.abacus.parser.discovery.PetMarker;

public class Pet_Thing implements PetMarker {
    private String name;

    @Override
    public String getName() {
        return name;
    }

    public void setName(final String name) {
        this.name = name;
    }
}
