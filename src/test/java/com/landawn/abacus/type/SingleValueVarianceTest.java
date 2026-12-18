package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.util.TypeReference;

@Tag("unit")
public class SingleValueVarianceTest extends TestBase {
    @Test
    public void creatorsCannotNarrowUnknownElementsBeforeReadingThem() {
        for (final Class<?> wrapper : List.of(Numbers.class, Unknown.class, Consumers.class, GroupedArrays.class, Inferred.class, AutoDetected.class,
                RawList.class)) {
            final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Type.of(wrapper), wrapper.getName());
            assertTrue(failure.getMessage().contains("Creator parameter") || failure.getMessage().contains("violates bound"), failure.getMessage());
        }
    }

    @Test
    public void resolvedUpperAndLowerBoundsRemainUsable() {
        final Type<Exact> exact = Type.of(Exact.class);
        assertEquals(List.of(7L), exact.valueOf(exact.stringOf(Exact.of(List.of(7L)))).values);

        final Type<Wide> wide = Type.of(Wide.class);
        assertEquals(List.of("text", 3), wide.valueOf(wide.stringOf(Wide.of(List.of("text", 3)))).items);

        final Type<RawCreator> raw = Type.of(RawCreator.class);
        assertEquals(List.of(7L), raw.valueOf(raw.stringOf(RawCreator.of(List.of(7L)))).values);
    }

    @Test
    public void aConcreteArgumentConstrainsAnOtherwiseUnboundMember() {
        // Only an explicit Amounts<Long> declaration guarantees Long elements.
        assertThrows(IllegalArgumentException.class, () -> Type.of(Amounts.class));
        final Type<Amounts<Long>> longs = new TypeReference<Amounts<Long>>() {
        }.type();
        assertEquals(List.of(7L), longs.valueOf("[7]").values);
        assertThrows(IllegalArgumentException.class, () -> Type.of(Amounts.class));
    }

    @Test
    public void wildcardFactoryReturnDoesNotPromiseAConcreteArgument() {
        final String name = Series.class.getCanonicalName();
        assertThrows(IllegalArgumentException.class, () -> Type.of(name + "<Integer>"));
        final Type<Series<? extends Number>> broad = new TypeReference<Series<? extends Number>>() {
        }.type();
        assertEquals(List.of(1.25), broad.valueOf("[1.25]").values);
    }

    @Test
    public void recursiveDeclarationsLeaveNoPartialHandlersAndFiniteNestingStillWorks() {
        for (final Class<?> type : List.of(Reply.class, State.class, StateCode.class)) {
            final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Type.of(type), type.getName());
            assertTrue(failure.getMessage().contains("Recursive value declaration"), failure.getMessage());
            assertNull(TypeFactory.getTypeIfPresent(type.getCanonicalName()));
        }

        // These declarations never repeat exactly. Every step adds a list or an array.
        for (final Class<?> wrapper : List.of(Branch.class, Head.class)) {
            final String name = wrapper.getCanonicalName() + "<String>";
            final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Type.of(name));
            assertTrue(failure.getMessage().contains("Recursive value declaration"), failure.getMessage());
            assertNull(TypeFactory.getTypeIfPresent(name));
        }

        final Type<Box<Box<List<Long>>>> nested = new TypeReference<Box<Box<List<Long>>>>() {
        }.type();
        assertEquals(List.of(7L), nested.valueOf("[7]").value.value);
        assertThrows(IllegalArgumentException.class, () -> Type.of(Reply.class));
    }

    public static final class Numbers {
        @JsonXmlValue
        private final ArrayList<? extends Number> values = null;

        @JsonXmlCreator
        public static Numbers of(final Collection<Integer> values) {
            throw new AssertionError("A Number element need not be an Integer");
        }
    }

    public static final class Unknown {
        @JsonXmlValue
        public List<?> values() {
            return List.of("text");
        }

        @JsonXmlCreator
        public static Unknown of(final List<Integer> values) {
            throw new AssertionError("An unbounded list can hold strings");
        }
    }

    public static final class Consumers {
        @JsonXmlValue
        private final List<? super String> values = List.of(17);

        @JsonXmlCreator
        public static Consumers of(final List<String> values) {
            throw new AssertionError("A list accepting strings may also hold numbers");
        }
    }

    public static final class GroupedArrays {
        @JsonXmlValue
        private final Map<String, List<? extends Number[]>[]> values = null;

        @JsonXmlCreator
        public static GroupedArrays of(final Map<String, List<Integer[]>[]> values) {
            throw new AssertionError("Array components still carry type arguments");
        }
    }

    public static final class Inferred {
        @JsonXmlValue
        private final List<? extends Number> values = List.of(1.25);

        @JsonXmlCreator
        public static <U extends List<Integer>> Inferred of(final U values) {
            throw new AssertionError("An inferred variable still has to satisfy its bound");
        }
    }

    public static final class AutoDetected {
        private List<? extends Number> data;

        public AutoDetected(final List<Integer> value) {
            data = value;
        }

        public List<? extends Number> value() {
            return data;
        }
    }

    public static final class RawList {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        private final List values = List.of(1.25);

        @JsonXmlCreator
        public static RawList of(final List<Integer> values) {
            throw new AssertionError("A raw list supplies no Integer element codec");
        }
    }

    public static final class Exact {
        @JsonXmlValue
        private final List<? extends Long> values;

        private Exact(final List<Long> values) {
            this.values = values;
        }

        @JsonXmlCreator
        public static Exact of(final List<Long> values) {
            return new Exact(values);
        }
    }

    public static final class Wide {
        @JsonXmlValue
        private final List<? super Number> items;

        private Wide(final List<Object> values) {
            items = values;
        }

        @JsonXmlCreator
        public static Wide of(final List<Object> values) {
            return new Wide(values);
        }
    }

    public static final class RawCreator {
        @JsonXmlValue
        private final List<Long> values;

        private RawCreator(final List<Long> values) {
            this.values = values;
        }

        @JsonXmlCreator
        @SuppressWarnings({ "rawtypes", "unchecked" })
        public static RawCreator of(final List values) {
            return new RawCreator(values);
        }
    }

    public static final class Amounts<T extends Number> {
        @JsonXmlValue
        private final List<T> values;

        private Amounts(final List<T> values) {
            this.values = values;
        }

        @JsonXmlCreator
        public static Amounts<Long> of(final List<Long> values) {
            return new Amounts<>(values);
        }
    }

    public static class Series<T extends Number> {
        @JsonXmlValue
        private final List<T> values;

        private Series(final List<T> values) {
            this.values = values;
        }

        @JsonXmlCreator
        public static DecimalSeries<? extends Number> of(final List<? extends Number> values) {
            return new DecimalSeries<>(values.stream().map(Number::doubleValue).toList());
        }
    }

    public static final class DecimalSeries<T extends Number> extends Series<T> {
        private DecimalSeries(final List<T> values) {
            super(values);
        }
    }

    public static final class Box<T> {
        @JsonXmlValue
        private final T value;

        private Box(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T> Box<T> of(final T value) {
            return new Box<>(value);
        }
    }

    public static final class Branch<T> {
        @JsonXmlValue
        private final List<Branch<List<T>>> children = null;

        @JsonXmlCreator
        public static <U> Branch<U> of(final List<Branch<List<U>>> children) {
            throw new AssertionError("Recursive declaration");
        }
    }

    public static final class Head<T> {
        @JsonXmlValue
        private final Tail<T[]> next = null;

        @JsonXmlCreator
        public static <U> Head<U> of(final Tail<U[]> next) {
            throw new AssertionError("Recursive declaration");
        }
    }

    public static final class Tail<T> {
        @JsonXmlValue
        private final Head<T> next = null;

        @JsonXmlCreator
        public static <U> Tail<U> of(final Head<U> next) {
            throw new AssertionError("Recursive declaration");
        }
    }

    public static final class Reply {
        @JsonXmlValue
        private final Optional<? extends Reply> parent = Optional.empty();

        @JsonXmlCreator
        public static Reply of(final Optional<? extends Reply> parent) {
            throw new AssertionError("Recursive declaration");
        }
    }

    public enum State {
        OPEN;

        @JsonXmlValue
        public StateCode code() {
            return StateCode.O;
        }

        @JsonXmlCreator
        public static State of(final StateCode code) {
            return OPEN;
        }
    }

    public enum StateCode {
        O;

        @JsonXmlValue
        public State state() {
            return State.OPEN;
        }

        @JsonXmlCreator
        public static StateCode of(final State state) {
            return O;
        }
    }
}
