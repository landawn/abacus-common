package com.landawn.abacus.parser.jaxbbinding;

import java.io.Serializable;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.namespace.QName;

import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSeeAlso;

@XmlRegistry
@XmlSeeAlso(ObjectFactory.RegistryRelatedModel.class)
public class ObjectFactory {
    public interface Marker {
    }

    @XmlRootElement(name = "document", namespace = "urn:model")
    public static class Document {
        public Object detail;
    }

    @XmlRootElement
    public static class XMLDocument {
        public Object detail;
    }

    @XmlRootElement
    public static class DocumentXML {
        public Object detail;
    }

    @XmlRootElement
    public static class Item2B {
        public Object detail;
    }

    @XmlRootElement
    public static class ßetaDTO {
        public Object detail;
    }

    @XmlRootElement
    public static class AliasBase {
        public AliasChild child;
    }

    @XmlRootElement(name = "XMLThing")
    public static class AliasChild extends AliasBase {
        public String label;
        public Object detail;
    }

    @XmlRootElement
    public static class XMLThing {
    }

    @XmlRootElement
    public static class PropertyBase {
        public PropertySub sub;
    }

    // Reached only through PropertyBase.sub: an annotation scan of the registry cannot see this root.
    @XmlRootElement(name = "propertySub")
    public static class PropertySub extends PropertyBase {
        public Object detail;
    }

    // JAXB cannot bind an interface-typed property, so every context for this model fails.
    @XmlRootElement
    public static class UnbindableModel {
        public Marker marker;
    }

    public XMLThing createUnrelatedRoot() {
        return new XMLThing();
    }

    public static class Detail implements Marker, Serializable {
        private static final long serialVersionUID = 1L;
        public static final AtomicInteger constructions = new AtomicInteger();
        public String text;

        public Detail() {
            constructions.incrementAndGet();
        }
    }

    public static class PackagePrivateModel {
        public String label;
    }

    public static class SeeAlsoBaseModel {
        public String base;
    }

    @XmlRootElement
    public static class RegistryRelatedModel extends SeeAlsoBaseModel {
        public String label;
    }

    @XmlRootElement(name = "seeAlsoSub")
    public static class SeeAlsoSubModel extends SeeAlsoBaseModel {
        public static final AtomicInteger constructions = new AtomicInteger();
        public String extra;

        public SeeAlsoSubModel() {
            constructions.incrementAndGet();
        }
    }

    @XmlSeeAlso({ ExplicitRegistry.class, ExplicitRegistry.class })
    public static class ExplicitModel {
        public String name;
    }

    @XmlElementDecl(name = "detail", namespace = "urn:model")
    public JAXBElement<Detail> detail(final Detail value) {
        return new JAXBElement<>(new QName("urn:model", "detail"), Detail.class, value);
    }

    @XmlElementDecl(name = "packagePrivate", namespace = "urn:model")
    JAXBElement<PackagePrivateModel> packagePrivate(final PackagePrivateModel value) {
        return new JAXBElement<>(new QName("urn:model", "packagePrivate"), PackagePrivateModel.class, value);
    }

    SeeAlsoSubModel createSeeAlsoSubModel() {
        return new SeeAlsoSubModel();
    }

    public JAXBElement<PackagePrivateModel> newPackagePrivateElement(final PackagePrivateModel value) {
        return packagePrivate(value);
    }

    @XmlRegistry
    public static class ExplicitRegistry {
        // Deliberate conflict with the optional package registry in the combined binding.
        @XmlElementDecl(name = "detail", namespace = "urn:model")
        public JAXBElement<ExplicitModel> detail(final ExplicitModel value) {
            return new JAXBElement<>(new QName("urn:model", "detail"), ExplicitModel.class, value);
        }
    }
}
