/*
 * Copyright (C) 2025 HaiYang Li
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

package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class Base64EncodedTypeTest extends TestBase {

    private final Base64EncodedType type = new Base64EncodedType();

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, 1));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, 1, null));
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    // ---- bug review 2026-10-02 G114 begin ----

    // G114-01: the inherited valueOf(Object) rendered a byte[] as its list text "[1, 2, 3]" and then Base64-decoded that
    // text (IllegalArgumentException "Illegal base64 character 5b"); a byte[] is now returned as is, as BytesType does.
    @Test
    public void testValueOfObject_byteArrayReturnedAsIs() {
        // called through Type<byte[]>, the erased signature the parsers and converters use
        final Type<byte[]> byteArrayType = type;
        final byte[] bytes = { 1, 2, 3 };
        org.junit.jupiter.api.Assertions.assertSame(bytes, byteArrayType.valueOf(bytes));

        // any other object still goes through its string form, and null still decodes to an empty array
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, byteArrayType.valueOf((Object) "AQID"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[0], byteArrayType.valueOf((Object) null));
    }

    // ---- bug review 2026-10-02 G114 end ----

    @Test
    public void testEqualsAndHashCodeContentBased() {
        final byte[] a = { 1, 2, 3 };
        final byte[] b = { 1, 2, 3 };
        final byte[] c = { 1, 2, 4 };

        org.junit.jupiter.api.Assertions.assertTrue(type.equals(a, b));
        org.junit.jupiter.api.Assertions.assertFalse(type.equals(a, c));
        org.junit.jupiter.api.Assertions.assertTrue(type.equals(null, null));
        org.junit.jupiter.api.Assertions.assertFalse(type.equals(a, null));
        org.junit.jupiter.api.Assertions.assertEquals(type.hashCode(a), type.hashCode(b));
        org.junit.jupiter.api.Assertions.assertEquals(0, type.hashCode(null));
    }
}
