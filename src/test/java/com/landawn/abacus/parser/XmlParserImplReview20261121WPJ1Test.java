package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type;

/**
 * Review 2026-11-21 (work package WPJ1): value types configured by element name
 * ({@code XmlDeserConfig.setValueType(name, type)}) in {@link XmlParserImpl}, read through both the StAX and
 * the DOM backend.
 */
public class XmlParserImplReview20261121WPJ1Test extends TestBase {

    public static class Animal {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class Dog extends Animal {
        private String bark;

        public String getBark() {
            return bark;
        }

        public void setBark(final String bark) {
            this.bark = bark;
        }
    }

    public static class Cat extends Animal {
        private int lives;

        public int getLives() {
            return lives;
        }

        public void setLives(final int lives) {
            this.lives = lives;
        }
    }

    public static class Zoo {
        private List<Animal> pets;
        private Animal[] petArray;
        private Animal star;
        private Object any;
        private List<Object> things;
        private Object[] thingArray;
        private Optional<Object> maybe;

        public List<Animal> getPets() {
            return pets;
        }

        public void setPets(final List<Animal> pets) {
            this.pets = pets;
        }

        public Animal[] getPetArray() {
            return petArray;
        }

        public void setPetArray(final Animal[] petArray) {
            this.petArray = petArray;
        }

        public Animal getStar() {
            return star;
        }

        public void setStar(final Animal star) {
            this.star = star;
        }

        public Object getAny() {
            return any;
        }

        public void setAny(final Object any) {
            this.any = any;
        }

        public List<Object> getThings() {
            return things;
        }

        public void setThings(final List<Object> things) {
            this.things = things;
        }

        public Object[] getThingArray() {
            return thingArray;
        }

        public void setThingArray(final Object[] thingArray) {
            this.thingArray = thingArray;
        }

        public Optional<Object> getMaybe() {
            return maybe;
        }

        public void setMaybe(final Optional<Object> maybe) {
            this.maybe = maybe;
        }
    }

    private static final String ITEMS = "<dog><name>d</name><bark>woof</bark></dog><cat><name>c</name><lives>9</lives></cat>";
    private static final String DOG_AND_CAT = "[Dog{d,woof}, Cat{c,9}]";
    // The same items read without a configured value type: plain maps (keys sorted by describe()).
    private static final String TWO_MAPS = "[Map{bark=woof, name=d}, Map{lives=9, name=c}]";

    private static final XmlParserType[] BACKENDS = { XmlParserType.StAX, XmlParserType.DOM };

    private static XmlDeserConfig dogAndCatConfig() {
        return new XmlDeserConfig().setValueType("dog", Dog.class).setValueType("cat", Cat.class);
    }

    private static XmlDeserConfig itemsConfig() {
        return new XmlDeserConfig().setValueType("items", Type.of("List<Long>"));
    }

    // Describes a value with its runtime class, so that a Dog read as a plain Animal or as a Map is told apart.
    private static String describe(final Object value) {
        if (value == null) {
            return "null";
        } else if (value instanceof Object[] array) {
            return describe(Arrays.asList(array));
        } else if (value instanceof List<?> list) {
            final StringBuilder sb = new StringBuilder("[");

            for (final Object element : list) {
                if (sb.length() > 1) {
                    sb.append(", ");
                }

                sb.append(describe(element));
            }

            return sb.append(']').toString();
        } else if (value instanceof Optional<?> optional) {
            return "Optional(" + describe(optional.orElse(null)) + ")";
        } else if (value instanceof Map<?, ?> map) {
            return "Map" + new java.util.TreeMap<>(map);
        } else if (value instanceof Dog dog) {
            return "Dog{" + dog.getName() + "," + dog.getBark() + "}";
        } else if (value instanceof Cat cat) {
            return "Cat{" + cat.getName() + "," + cat.getLives() + "}";
        } else if (value instanceof Animal animal) {
            return "Animal{" + animal.getName() + "}";
        }

        return value.getClass().getSimpleName() + ":" + value;
    }

    // ---- finding #1: a configured value type replaces a declared (non Object/String) element type ----

    @Test
    public void configuredValueTypeAppliesToItemsOfRootListWithDeclaredElementType() {
        final Type<List<Animal>> listType = Type.of("List<" + Animal.class.getName() + ">");

        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            // r129: Dog/Cat on both backends. The narrowed StAX condition read plain Animal items.
            assertEquals(DOG_AND_CAT, describe(parser.deserialize("<list>" + ITEMS + "</list>", dogAndCatConfig(), listType)), backend.name());
            // Without configuration the declared element type is used.
            assertEquals("[Animal{d}, Animal{c}]", describe(parser.deserialize("<list>" + ITEMS + "</list>", listType)), backend.name());
        }
    }

    @Test
    public void configuredValueTypeAppliesToItemsOfRootArrayWithDeclaredElementType() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);
            final Animal[] animals = parser.deserialize("<array>" + ITEMS + "</array>", dogAndCatConfig(), Animal[].class);

            assertEquals(Animal[].class, animals.getClass(), backend.name());
            assertEquals(DOG_AND_CAT, describe(animals), backend.name());
        }
    }

    @Test
    public void configuredValueTypeForItemsOfListPropertyWithDeclaredElementTypeAppliesOnStAXOnly() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            // r129 results on both sides: StAX applies the configured type (the narrowed StAX condition read plain
            // Animal items), DOM keeps the declared element type for property items. Unifying them is an owner decision.
            assertEquals(backend == XmlParserType.StAX ? DOG_AND_CAT : "[Animal{d}, Animal{c}]",
                    describe(parser.deserialize("<zoo><pets>" + ITEMS + "</pets></zoo>", dogAndCatConfig(), Zoo.class).getPets()), backend.name());
            assertEquals("[Animal{d}, Animal{c}]", describe(parser.deserialize("<zoo><pets>" + ITEMS + "</pets></zoo>", Zoo.class).getPets()), backend.name());
        }
    }

    @Test
    public void configuredValueTypeForItemsOfArrayPropertyWithDeclaredElementTypeAppliesOnStAXOnly() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);
            final Animal[] animals = parser.deserialize("<zoo><petArray>" + ITEMS + "</petArray></zoo>", dogAndCatConfig(), Zoo.class).getPetArray();

            assertEquals(Animal[].class, animals.getClass(), backend.name());
            // Same split as the list property above (r129 on both backends).
            assertEquals(backend == XmlParserType.StAX ? DOG_AND_CAT : "[Animal{d}, Animal{c}]", describe(animals), backend.name());
        }
    }

    @Test
    public void configuredValueTypeAppliesToChildOfBeanPropertyOnStAX() {
        // r129 StAX behaviour restored: the child element of a bean-typed property is looked up by its name too.
        final XmlParser stax = new XmlParserImpl(XmlParserType.StAX);
        final String xml = "<zoo><star><dog><name>d</name><bark>woof</bark></dog></star></zoo>";

        assertEquals("Dog{d,woof}", describe(stax.deserialize(xml, dogAndCatConfig(), Zoo.class).getStar()));
        assertEquals("Animal{d}", describe(stax.deserialize(xml, Zoo.class).getStar()));
    }

    @Test
    public void configuredValueTypeDoesNotReplaceExplicitRootTargetType() {
        // The root-clobber fix must survive the restored nested lookup: the caller's root type wins over a
        // value type configured under the root element's name.
        final XmlDeserConfig config = new XmlDeserConfig().setValueType("dog", Map.class);

        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            assertEquals("Dog{d,woof}", describe(parser.deserialize("<dog><name>d</name><bark>woof</bark></dog>", config, Dog.class)), backend.name());
        }
    }

    // ---- finding #3 (a): an open List<Object>/Object[] item named by a configured key ----

    @Test
    public void configuredValueTypeAppliesToItemsOfOpenRootListAndArray() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            assertEquals(DOG_AND_CAT, describe(parser.deserialize("<list>" + ITEMS + "</list>", dogAndCatConfig(), Type.of("List<Object>"))), backend.name());

            final Object[] array = parser.deserialize("<array>" + ITEMS + "</array>", dogAndCatConfig(), Object[].class);
            assertEquals(Object[].class, array.getClass(), backend.name());
            assertEquals(DOG_AND_CAT, describe(array), backend.name());
        }
    }

    @Test
    public void configuredValueTypeAppliesToItemsOfOpenListAndArrayProperty() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            assertEquals(DOG_AND_CAT, describe(parser.deserialize("<zoo><things>" + ITEMS + "</things></zoo>", dogAndCatConfig(), Zoo.class).getThings()),
                    backend.name());

            final Object[] array = parser.deserialize("<zoo><thingArray>" + ITEMS + "</thingArray></zoo>", dogAndCatConfig(), Zoo.class).getThingArray();
            assertEquals(Object[].class, array.getClass(), backend.name());
            assertEquals(DOG_AND_CAT, describe(array), backend.name());

            // Without configuration an unknown item name is a map.
            assertEquals(TWO_MAPS, describe(parser.deserialize("<zoo><things>" + ITEMS + "</things></zoo>", Zoo.class).getThings()), backend.name());
        }
    }

    // ---- finding #3 (b): a single configured child of an Object / Optional<Object> slot is the value itself ----

    @Test
    public void singleConfiguredContainerChildOfObjectPropertyIsTheValueItself() {
        final String xml = "<zoo><any><items><e>1</e><e>2</e></items></any></zoo>";

        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);
            final Object any = parser.deserialize(xml, itemsConfig(), Zoo.class).getAny();

            // The configured List<Long> itself, not a one-element list holding it.
            assertEquals(List.of(1L, 2L), any, backend.name());
            assertEquals("[Long:1, Long:2]", describe(any), backend.name());

            // Without configuration <items> is an unknown name: a map of its children.
            assertEquals("Map{e=2}", describe(parser.deserialize(xml, Zoo.class).getAny()), backend.name());
            // An untyped <list> child keeps the item rule: a one-element list holding the list.
            assertEquals("[[String:1, String:2]]",
                    describe(parser.deserialize("<zoo><any><list><e>1</e><e>2</e></list></any></zoo>", itemsConfig(), Zoo.class).getAny()), backend.name());
        }
    }

    @Test
    public void configuredChildrenOfObjectPropertyAreReadWithTheirConfiguredTypes() {
        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            // A single configured bean child is the value.
            assertEquals("Dog{d,woof}",
                    describe(parser.deserialize("<zoo><any><dog><name>d</name><bark>woof</bark></dog></any></zoo>", dogAndCatConfig(), Zoo.class).getAny()),
                    backend.name());
            // Several children are the items of a list, each with its configured type.
            assertEquals(DOG_AND_CAT, describe(parser.deserialize("<zoo><any>" + ITEMS + "</any></zoo>", dogAndCatConfig(), Zoo.class).getAny()),
                    backend.name());
        }
    }

    @Test
    public void singleConfiguredChildOfOptionalObjectPropertyIsTheWrappedValue() {
        final String xml = "<zoo><maybe><items><e>1</e><e>2</e></items></maybe></zoo>";

        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend);

            assertEquals(Optional.of(List.of(1L, 2L)), parser.deserialize(xml, itemsConfig(), Zoo.class).getMaybe(), backend.name());
            assertEquals("Optional(Map{e=2})", describe(parser.deserialize(xml, Zoo.class).getMaybe()), backend.name());
            assertEquals("Optional(Dog{d,woof})", describe(
                    parser.deserialize("<zoo><maybe><dog><name>d</name><bark>woof</bark></dog></maybe></zoo>", dogAndCatConfig(), Zoo.class).getMaybe()),
                    backend.name());
        }
    }

    // ---- finding #3 (c): the DOM path that ignores type attributes (untyped root bean) ----

    @Test
    public void configuredValueTypeAppliesWhenTypeInfoIsIgnored() {
        // The root bean carries no type attribute, so the DOM reader ignores the type attributes below it
        // (ignoreTypeInfo=true): the item's own type="...Cat" is not used and the configured Dog is.
        // The StAX reader applies the configured type over the attribute and reads the same value.
        final String typedItem = "<dog type=\"" + Cat.class.getName() + "\"><name>d</name><bark>woof</bark><lives>3</lives></dog>";

        for (final XmlParserType backend : BACKENDS) {
            final XmlParser parser = new XmlParserImpl(backend, null, null, Set.of(Cat.class, Dog.class));

            assertEquals("[Dog{d,woof}]",
                    describe(parser.deserialize("<zoo><things>" + typedItem + "</things></zoo>", dogAndCatConfig(), Zoo.class).getThings()), backend.name());
            assertEquals("Dog{d,woof}", describe(parser.deserialize("<zoo><any>" + typedItem + "</any></zoo>", dogAndCatConfig(), Zoo.class).getAny()),
                    backend.name());
        }

        // Without a configured type the ignored attribute leaves the DOM item an untyped map.
        final XmlParser dom = new XmlParserImpl(XmlParserType.DOM, null, null, Set.of(Cat.class, Dog.class));
        assertEquals("[Map{bark=woof, lives=3, name=d}]", describe(dom.deserialize("<zoo><things>" + typedItem + "</things></zoo>", Zoo.class).getThings()));
    }
}
