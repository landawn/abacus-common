package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class CurlWhitespaceReviewTest {
    @Test
    void escapedFinalSpaceBelongsToThePayload() {
        for (final String suffix : new String[] { "\\ ", "\\   ", "\\ \t\n" }) {
            final String command = "  curl https://example.test/ --data-raw value" + suffix;
            assertTrue(WebUtil.curlToHttpRequestCode(command).contains("String requestBody = \"value \";"));
            assertTrue(WebUtil.curlToOkHttpRequestCode(command).contains("RequestBody.create(\"value \","));
        }
    }

    @Test
    void finalLineContinuationIsDistinctFromADanglingEscape() {
        final String command = "curl https://example.test/ -d value\\";
        for (final String end : new String[] { "\n", "\r\n" }) {
            assertTrue(WebUtil.curlToHttpRequestCode(command + end).contains("String requestBody = \"value\";"));
            assertTrue(WebUtil.curlToOkHttpRequestCode(command + end).contains("RequestBody.create(\"value\","));
        }
        assertThrows(IllegalArgumentException.class, () -> WebUtil.curlToHttpRequestCode(command));
        assertThrows(IllegalArgumentException.class, () -> WebUtil.curlToOkHttpRequestCode(command));
    }
}
