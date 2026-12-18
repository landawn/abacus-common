/*
 * Copyright (C) 2018 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util;

import java.util.LinkedHashMap;

import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.parser.XmlSerConfig;

/**
 * Parsers shared by {@link N} and {@link Beans}. Each holder initializes on first use, so JSON
 * operations neither construct XML parsers nor probe for the optional Kryo dependency.
 * Treat shared configurations as read-only and copy them before making per-call changes.
 */
final class Utils {
    static final class Json {
        static final JsonParser PARSER = ParserFactory.createJsonParser();
        static final JsonDeserConfig ORDERED_READ_CONFIG = JsonDeserConfig.create().setMapInstanceType(LinkedHashMap.class);
        static final JsonSerConfig CONFIG = JsonSerConfig.create().setQuotePropName(true).setQuoteMapKey(true);
        static final JsonSerConfig PRETTY_CONFIG = JsonSerConfig.create().setQuotePropName(true).setQuoteMapKey(true).setPrettyFormat(true);

        private Json() {
        }
    }

    static final class Xml {
        static final XmlParser PARSER = ParserFactory.createXmlParser();

        private Xml() {
        }
    }

    // Formatting an existing XML document uses the DOM. Loading these defaults must not start the object mapper.
    static final class XmlFormat {
        static final XmlSerConfig CONFIG = XmlSerConfig.create();
        static final XmlSerConfig PRETTY_CONFIG = XmlSerConfig.create().setPrettyFormat(true);

        // The default DOM handler can write errors to stderr. Report parse failures only through the caller.
        static final ErrorHandler ERRORS = new DefaultHandler() {
            @Override
            public void error(final SAXParseException e) throws SAXException {
                throw e;
            }

            @Override
            public void fatalError(final SAXParseException e) throws SAXException {
                throw e;
            }
        };

        private XmlFormat() {
        }
    }

    // The copy format includes type information. Its parser and configuration are independent
    // of ordinary XML output, and a successful Kryo copy needs neither.
    static final class AbacusXml {
        static final XmlParser PARSER = ParserFactory.createAbacusXmlParser();
        static final XmlSerConfig CLONE_CONFIG = XmlSerConfig.create().setWriteTypeInfo(true);

        private AbacusXml() {
        }
    }

    static final class Kryo {
        // Unlike an explicit XML request, a copy can fall back when this parser is unavailable.
        static final KryoParser PARSER = ParserFactory.isKryoParserAvailable() ? ParserFactory.createKryoParser() : null;

        private Kryo() {
        }
    }

    private Utils() {
    }
}
