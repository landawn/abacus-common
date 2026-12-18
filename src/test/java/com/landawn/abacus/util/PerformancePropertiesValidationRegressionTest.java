package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.IdentityHashMap;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;

@Tag("unit")
class PerformancePropertiesValidationRegressionTest extends TestBase {
    @Test
    void nestedValidationTraversesEachSubtreeOnce() throws Exception {
        long shallow = count(30, 1), deep = count(60, 1);
        assertTrue(deep < shallow * 2.3, shallow + " -> " + deep);
        long flatWide = count(0, 300), deepWide = count(60, 300);
        assertTrue(deepWide < flatWide * 2, flatWide + " -> " + deepWide);
    }

    @Test
    void trailingTextAndCommentsDoNotTriggerDuplicateChecksForAnOnlyChild() throws Exception {
        final String xml = "<root>\n  <child>\n    <my_key>ok</my_key>\n  </child><!--end-->\n</root>";
        final Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
        final CountedDom dom = new CountedDom();
        final Properties<?, ?> loaded = PropertiesUtil.readXmlProperties(dom.wrap(root), Properties<String, Object>::new);
        assertEquals("ok", ((Properties<?, ?>) loaded.get("child")).get("myKey"));
        assertEquals(2, dom.nameReads);

        root.appendChild(root.getOwnerDocument().createElement("child"));
        assertThrows(ParsingException.class, () -> PropertiesUtil.readXmlProperties(root, Properties<String, Object>::new));
    }

    @Test
    void deepDuplicatesAreRejectedBeforeMutatingAnExistingTarget() throws Exception {
        Properties<String, Object> output = new Properties<>();
        output.put("keep", "original");
        String xml = "<root><keep>changed</keep><nested><x><item>1</item><item>2</item></x></nested></root>";
        Node root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
        assertThrows(ParsingException.class, () -> PropertiesUtil.readXmlProperties(root, () -> output));
        assertEquals(1, output.size());
        assertEquals("original", output.get("keep"));
        assertThrows(RuntimeException.class, () -> PropertiesUtil.loadFromXml(new StringReader(xml)));
    }

    @Test
    void textPropertiesAndNormalizedDuplicatesKeepTheirRules() {
        assertTrue(PropertiesUtil.loadFromXml(new StringReader("<root><empty type=\"Properties\"></empty></root>")).get("empty") instanceof Properties);
        assertThrows(RuntimeException.class,
                () -> PropertiesUtil.loadFromXml(new StringReader("<root><nested><retry-count>1</retry-count><retryCount>2</retryCount></nested></root>")));
    }

    @Test
    void deepDomLoadingAndValidationDoNotDependOnTheCallStack() throws Exception {
        // Build from the leaf up so construction and the parser's own depth limits
        // are independent of the property traversal under test.
        final int depth = 10_000;
        final var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        final Element leaf = document.createElement("p");
        final Element value = document.createElement("value");
        value.setTextContent("done");
        leaf.appendChild(value);
        Element parent = leaf;
        for (int i = 0; i < depth; i++) {
            final Element next = document.createElement("p");
            next.appendChild(parent);
            parent = next;
        }

        final Element root = parent;
        Properties<?, ?> result = PropertiesUtil.readXmlProperties(root, Properties<String, Object>::new);
        for (int i = 0; i < depth; i++) {
            result = (Properties<?, ?>) result.get("p");
        }
        assertEquals("done", result.get("value"));

        leaf.appendChild(document.createElement("value"));
        assertThrows(ParsingException.class, () -> PropertiesUtil.readXmlProperties(root, () -> {
            throw new AssertionError("Target constructed before checking deeply nested siblings");
        }));
    }

    public static class WithChild extends Properties<String, Object> {
        public Child getChild() {
            return (Child) get("child");
        }

        public void setChild(final Child child) {
            put("child", child);
        }
    }

    public static class Child extends Properties<String, Object> {
        @Override
        public String toString() {
            throw new AssertionError("Converting a typed child to text");
        }
    }

    @Test
    void nestedPropertySettersReceiveTheObjectWithoutFormattingIt() {
        final String xml = "<root><child><value>ok</value></child></root>";
        final WithChild loaded = PropertiesUtil.loadFromXml(new StringReader(xml), WithChild.class);
        assertEquals("ok", loaded.getChild().get("value"));
        final String empty = "<root><child type=\"Properties\"/></root>";
        assertTrue(PropertiesUtil.loadFromXml(new StringReader(empty), WithChild.class).getChild().isEmpty());
    }

    private static long count(int depth, int width) throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        Element root = document.createElement("root"), cursor = root;
        document.appendChild(root);
        for (int i = 0; i < depth; i++) {
            Element child = document.createElement("p");
            cursor.appendChild(child);
            cursor = child;
        }
        for (int i = 0; i < width; i++) {
            Element child = document.createElement("v" + i);
            child.appendChild(document.createTextNode("ok"));
            cursor.appendChild(child);
        }
        CountedDom dom = new CountedDom();
        Properties<?, ?> result = PropertiesUtil.readXmlProperties(dom.wrap(root), Properties<String, Object>::new);
        for (int i = 0; i < depth; i++) {
            result = (Properties<?, ?>) result.get("p");
        }
        assertEquals(width, result.size());
        assertEquals("ok", result.get("v0"));
        return dom.calls;
    }

    private static class CountedDom {
        final IdentityHashMap<Node, Node> proxies = new IdentityHashMap<>();
        long calls;
        long nameReads;

        Node wrap(Node node) {
            if (node == null) {
                return null;
            }
            return proxies.computeIfAbsent(node, original -> (Node) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] { original instanceof Element ? Element.class : Node.class }, (proxy, method, args) -> {
                        // Every child-access step counts: a traversal may walk children through getChildNodes() or
                        // through getFirstChild()/getNextSibling() (XmlUtil walks sibling links).
                        final String name = method.getName();
                        if (name.equals("getChildNodes") || name.equals("getFirstChild") || name.equals("getNextSibling")) {
                            calls++;
                        } else if (name.equals("getNodeName")) {
                            nameReads++;
                        }
                        Object value;
                        try {
                            value = method.invoke(original, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                        if (value instanceof NodeList nodes && method.getReturnType() == NodeList.class) {
                            return new NodeList() {
                                @Override
                                public int getLength() {
                                    return nodes.getLength();
                                }

                                @Override
                                public Node item(int index) {
                                    return wrap(nodes.item(index));
                                }
                            };
                        }
                        return value instanceof Node n ? wrap(n) : value;
                    }));
        }
    }
}
