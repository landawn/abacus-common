package com.landawn.abacus.parser.jaxbfallback;

import javax.xml.namespace.QName;

import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSeeAlso;

@XmlRegistry
public class ObjectFactory {
    @XmlRootElement
    public static class Base {
        public Child child;
    }

    @XmlRootElement(name = "child")
    public static class Child extends Base {
        public String label;
    }

    @XmlSeeAlso(ExplicitRegistry.class)
    public static class ExplicitBase {
        public ExplicitChild child;
    }

    @XmlRootElement(name = "child")
    public static class ExplicitChild extends ExplicitBase {
        public String label;
    }

    @XmlRegistry
    public static class ExplicitRegistry {
        @XmlElementDecl(name = "explicit")
        public JAXBElement<ExplicitBase> explicit(final ExplicitBase value) {
            return new JAXBElement<>(new QName("explicit"), ExplicitBase.class, value);
        }
    }

    // This declaration shadows the ordinary model's child root only in the rejected factory.
    @XmlElementDecl(name = "child")
    public JAXBElement<Integer> child(final Integer value) {
        return new JAXBElement<>(new QName("child"), Integer.class, value);
    }

    @XmlElementDecl(name = "duplicate")
    public JAXBElement<Integer> first(final Integer value) {
        return new JAXBElement<>(new QName("duplicate"), Integer.class, value);
    }

    @XmlElementDecl(name = "duplicate")
    public JAXBElement<Integer> second(final Integer value) {
        return first(value);
    }
}
