package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.parser.XmlSerConfig;

@Tag("unit")
class NXmlFormattingOptimizationTest {
    @Test
    void longTextAndAttributesOnlyUseTheUnescapedCopyWhenEveryCharacterIsSafe() {
        final String prefix = "A long XML value with Unicode \u4e2d\u6587 ".repeat(4);
        for (final String suffix : List.of("", "&lt;", "&gt;", "&amp;", "&#13;", "&#9;", "&#10;", "&quot;")) {
            final String attribute = "<x a=\"" + prefix + suffix + "\"/>";
            assertEquals(attribute, N.formatXml(attribute));

            final String text = suffix.replace("&#9;", "\t").replace("&#10;", "\n").replace("&quot;", "\"");
            assertEquals("<x>" + prefix + text + "</x>", N.formatXml("<x>" + prefix + suffix + "</x>"));
        }
    }

    @Test
    void deepIndentationPreservesTheConfiguredWhitespace() {
        final String unit = " \t";
        final StringBuilder expected = new StringBuilder();
        for (int depth = 0; depth < 25; depth++) {
            expected.append(unit.repeat(depth)).append("<x>\n");
        }
        expected.append(unit.repeat(25)).append("<y/>");
        for (int depth = 24; depth >= 0; depth--) {
            expected.append('\n').append(unit.repeat(depth)).append("</x>");
        }
        final String source = "<x>".repeat(25) + "<y/>" + "</x>".repeat(25);
        assertEquals(expected.toString(), N.formatXml(source, new XmlSerConfig().setIndentation(unit)));
    }
}
