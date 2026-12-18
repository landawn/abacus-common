package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.StringReader;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.stream.XMLStreamException;
import javax.xml.stream.util.StreamReaderDelegate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.XmlParser;

import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSeeAlso;
import testfixtures.entity.ObjectFactory;
import testfixtures.entity.PersonType;
import testfixtures.entity.PersonsType;

@org.junit.jupiter.api.Tag("unit")
public class XmlRootTypeTest extends TestBase {
    @XmlRootElement(name = "parent")
    @XmlSeeAlso(Child.class)
    public static class Parent {
        public String name;
    }

    @XmlRootElement(name = "child")
    public static class Child {
        public String name;
    }

    @Test
    void relatedUnrelatedRootIsRejectedInsideTheUtilityEvenForObjectAssignment() {
        assertThrows(ClassCastException.class, () -> {
            final Object result = XmlUtil.unmarshal(Parent.class, "<child><name>x</name></child>");
        });
        assertEquals("\uD83D\uDE00", XmlUtil.unmarshal(Parent.class, "<parent><name>\uD83D\uDE00</name></parent>").name);
        assertNull(XmlUtil.unmarshal(Parent.class, "<parent/>").name);
        assertThrows(IllegalArgumentException.class, () -> XmlUtil.unmarshal(null, "<parent/>"));
        assertThrows(IllegalArgumentException.class, () -> XmlUtil.unmarshal(Parent.class, null));
        assertThrows(RuntimeException.class, () -> XmlUtil.unmarshal(Parent.class, ""));
    }

    @Test
    void registeredElementsRoundTripBetweenUtilityAndParser() {
        final ObjectFactory factory = new ObjectFactory();
        final PersonsType people = factory.createPersonsType();
        final PersonType person = factory.createPersonType();
        person.setFirstName("\u96ea & < > \ud83d\ude00");
        people.getPerson().add(person);
        final XmlParser parser = ParserFactory.createJaxbParser();

        final String xml = XmlUtil.marshal(factory.createPersons(people));
        assertEquals(person.getFirstName(), parser.deserialize(xml, PersonsType.class).getPerson().getFirst().getFirstName());
        final String wrapped = parser.serialize(factory.createPersons(people));
        assertEquals(person.getFirstName(), XmlUtil.unmarshal(PersonsType.class, wrapped).getPerson().getFirst().getFirstName());
        assertThrows(ClassCastException.class, () -> XmlUtil.unmarshal(PersonType.class, wrapped));

        final String nil = XmlUtil.marshal(factory.createPersons(null));
        assertNull(parser.deserialize(nil, PersonsType.class));
        assertNull(XmlUtil.unmarshal(PersonsType.class, nil));
        assertThrows(ClassCastException.class, () -> XmlUtil.unmarshal(PersonType.class, nil));
    }

    @Test
    void wrongTypeClosesItsReaderAndPreservesTheTypeFailure() {
        final AtomicInteger closes = new AtomicInteger();
        final var reader = new StreamReaderDelegate(XmlUtil.createXMLStreamReader(new StringReader("<child/>"))) {
            @Override
            public void close() throws XMLStreamException {
                closes.incrementAndGet();
                super.close();
                throw new XMLStreamException("cleanup");
            }
        };
        assertThrows(ClassCastException.class, () -> XmlUtil.unmarshalAndClose(Parent.class, reader));
        assertEquals(1, closes.get());
    }
}
