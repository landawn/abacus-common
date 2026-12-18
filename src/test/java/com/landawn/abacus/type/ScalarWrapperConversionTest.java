package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableByte;
import com.landawn.abacus.util.MutableChar;
import com.landawn.abacus.util.MutableDouble;
import com.landawn.abacus.util.MutableFloat;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.MutableShort;
import com.landawn.abacus.util.u;

public class ScalarWrapperConversionTest extends TestBase {
    @Test
    void nestedWrappersPreserveCharacterAndBooleanNumberRules() {
        final Object five = Holder.of(Optional.of(5));
        assertEquals((char) 5, Type.of(MutableChar.class).valueOf(five).value());
        assertEquals((char) 5, Type.of(u.OptionalChar.class).valueOf(five).get());
        assertEquals('5', Type.of(MutableChar.class).valueOf(Holder.of(Optional.of("5"))).value());

        final Object invalid = Holder.of(u.Nullable.of(java.util.OptionalLong.of(1)));
        for (final Class<?> target : List.of(MutableBoolean.class, AtomicBoolean.class, u.OptionalBoolean.class)) {
            assertThrows(IllegalArgumentException.class, () -> Type.of(target).valueOf(invalid), target.getName());
        }
        assertEquals(u.OptionalBoolean.of(true), Type.of(u.OptionalBoolean.class).valueOf(Optional.of(u.OptionalInt.of(1))));
    }

    @Test
    void nestedTimeValuesStillUseEpochMilliseconds() {
        final Object time = Holder.of(Optional.of(Instant.ofEpochMilli(-17)));
        assertEquals(-17, Type.of(MutableLong.class).valueOf(time).value());
        assertEquals(-17, Type.of(AtomicLong.class).valueOf(time).get());
        assertEquals(-17, Type.of(u.OptionalLong.class).valueOf(time).get());
        assertEquals(-17, Type.of(java.util.OptionalLong.class).valueOf(time).getAsLong());
        assertThrows(ArithmeticException.class, () -> Type.of(MutableLong.class).valueOf(Holder.of(Optional.of(Instant.MAX))));
    }

    @Test
    void scalarNumbersKeepCopiesIdentityAndMissingValueSemantics() {
        for (final Class<?> target : List.of(MutableByte.class, MutableShort.class, MutableInt.class, MutableLong.class, MutableFloat.class,
                MutableDouble.class, AtomicInteger.class, AtomicLong.class, u.OptionalByte.class, u.OptionalShort.class, u.OptionalInt.class,
                u.OptionalLong.class, u.OptionalFloat.class, u.OptionalDouble.class, java.util.OptionalInt.class, java.util.OptionalLong.class,
                java.util.OptionalDouble.class)) {
            checkNumber(target);
        }

        assertThrows(ArithmeticException.class, () -> Type.of(MutableByte.class).valueOf(Holder.of(Optional.of(128))));
        assertEquals(0.1d, Type.of(MutableDouble.class).valueOf(Holder.of(Optional.of(0.1f))).value());
        final float nan = Float.intBitsToFloat(0x7fc00009);
        assertEquals(Float.floatToRawIntBits(nan), Float.floatToRawIntBits(Type.of(MutableFloat.class).valueOf(Holder.of(Optional.of(nan))).value()));
        assertEquals(-0.0d, Type.of(MutableDouble.class).valueOf(Holder.of(Optional.of(-0.0d))).value());
    }

    private static <T> void checkNumber(final Class<T> target) {
        final Type<T> type = Type.of(target);
        final T value = type.valueOf((Object) (byte) 6);
        final String expected = type.stringOf(value);
        final T copy = type.valueOf(value);
        final T wrapped = type.valueOf(Holder.of(Optional.of(value)));
        final T missing = type.valueOf((Object) null);

        if (value instanceof Number) {
            assertNotSame(value, copy);
            assertNotSame(value, wrapped);
            assertNull(missing);
        } else {
            assertSame(value, copy);
        }
        assertEquals(expected, type.stringOf(copy));
        assertEquals(expected, type.stringOf(wrapped));
        assertEquals(expected, type.stringOf(type.valueOf(Holder.of("6"))));
        assertEquals(expected, type.stringOf(type.valueOf(Holder.of(u.Optional.of((short) 6)))));
        assertEquals(expected, type.stringOf(type.valueOf(Holder.of(Optional.of(6)))));
        assertEquals(expected, type.stringOf(type.valueOf(Holder.of(java.util.OptionalLong.of(6)))));
        assertEquals(missing, type.valueOf(Optional.of(Holder.of(null))));
        assertEquals(missing, type.valueOf(Holder.of(u.Nullable.empty())));
        assertEquals(missing, type.valueOf(Holder.of(Optional.empty())));
        assertEquals(missing, type.valueOf(Holder.of(u.Nullable.of(null))));
    }

    @Test
    void deepScalarChainsTerminateAndCyclesAreRejected() {
        Object chain = 7;
        for (int i = 0; i < 4096; i++) {
            chain = Holder.of(chain);
        }
        assertEquals(7, Type.of(MutableInt.class).valueOf(chain).value());

        final Holder<Object> cycle = new Holder<>();
        cycle.setValue(cycle);
        assertThrows(ParsingException.class, () -> Type.of(MutableChar.class).valueOf(cycle));
        cycle.setValue(u.Optional.of(Holder.of(cycle)));
        assertThrows(ParsingException.class, () -> Type.of(MutableBoolean.class).valueOf(Optional.of(cycle)));
        cycle.setValue(1);
        assertEquals(1, Type.of(AtomicInteger.class).valueOf(cycle).get());
    }
}
