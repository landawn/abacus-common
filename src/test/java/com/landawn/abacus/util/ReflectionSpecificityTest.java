package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReflectionSpecificityTest {
    interface Left {
    }

    interface Right {
    }

    interface Both extends Left, Right {
    }

    static final class Value implements Both {
    }

    static class Parent {
        protected String select(final Both value) {
            return "both";
        }

        protected String choose(final Number n) {
            return "number";
        }
    }

    static final class Target extends Parent {
        final String selected;

        Target(final Left value) {
            selected = "left";
        }

        Target(final Right value) {
            selected = "right";
        }

        Target(final Both value) {
            selected = "both";
        }

        public String select(final Left value) {
            return "left";
        }

        public String select(final Right value) {
            return "right";
        }

        public String choose(final int n) {
            return "int";
        }

        public String choose(final long n) {
            return "long";
        }

        public String ambiguous(final Left value) {
            return "left";
        }

        public String ambiguous(final Right value) {
            return "right";
        }

        public String ambiguous(final Object value) {
            return "object";
        }
    }

    @Test
    void inheritedOverloadCanDominateUnrelatedSubclassOverloads() {
        for (final Object argument : new Object[] { new Value(), null }) {
            final Reflection<Target> target = Reflection.on(Target.class).newInstance(argument);
            assertEquals("both", target.instance().selected);
            assertEquals("both", target.invoke("select", argument));
            assertEquals("both", target.invoke("select", argument));

            final RuntimeException failure = assertThrows(RuntimeException.class, () -> target.invoke("ambiguous", argument));
            assertTrue(failure.getMessage().startsWith("Ambiguous method " + Target.class.getName() + ".ambiguous with parameter types: "));
        }
    }

    @Test
    void referenceConversionBeatsPreviouslySeenPrimitiveWidening() {
        final Reflection<Target> target = Reflection.on(Target.class).newInstance(new Value());
        assertEquals("number", target.invoke("choose", Byte.valueOf((byte) 1)));
        assertEquals("int", target.invoke("choose", Character.valueOf('a')));
    }
}
