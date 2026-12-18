package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.landawn.abacus.TestBase;

public class MillisTimestampTypeTest extends TestBase {

    private MillisTimestampType millisTimestampType;
    private ResultSet mockResultSet;
    private PreparedStatement mockPreparedStatement;
    private CallableStatement mockCallableStatement;

    @BeforeEach
    public void setUp() {
        millisTimestampType = (MillisTimestampType) createType("MillisTimestamp");
        mockResultSet = Mockito.mock(ResultSet.class);
        mockPreparedStatement = Mockito.mock(PreparedStatement.class);
        mockCallableStatement = Mockito.mock(CallableStatement.class);
    }

    @Test
    public void testGetByIndexWithZeroValue() throws SQLException {
        Mockito.when(mockResultSet.getLong(1)).thenReturn(0L);
        Mockito.when(mockResultSet.wasNull()).thenReturn(false);
        Timestamp result = millisTimestampType.get(mockResultSet, 1);
        Assertions.assertNotNull(result);
        assertEquals(0L, result.getTime());
    }

    @Test
    public void testGetByIndexWithNonZeroValue() throws SQLException {
        long testMillis = System.currentTimeMillis();
        Mockito.when(mockResultSet.getLong(1)).thenReturn(testMillis);
        Timestamp result = millisTimestampType.get(mockResultSet, 1);
        Assertions.assertNotNull(result);
        assertEquals(testMillis, result.getTime());
    }

    @Test
    public void testGetByLabelWithZeroValue() throws SQLException {
        Mockito.when(mockResultSet.getLong("timestampColumn")).thenReturn(0L);
        Mockito.when(mockResultSet.wasNull()).thenReturn(false);
        Timestamp result = millisTimestampType.get(mockResultSet, "timestampColumn");
        Assertions.assertNotNull(result);
        assertEquals(0L, result.getTime());
    }

    @Test
    public void testGetByIndexWithSqlNull() throws SQLException {
        Mockito.when(mockResultSet.getLong(1)).thenReturn(0L);
        Mockito.when(mockResultSet.wasNull()).thenReturn(true);
        Timestamp result = millisTimestampType.get(mockResultSet, 1);
        Assertions.assertNull(result);
    }

    @Test
    public void testGetByLabelWithSqlNull() throws SQLException {
        Mockito.when(mockResultSet.getLong("timestampColumn")).thenReturn(0L);
        Mockito.when(mockResultSet.wasNull()).thenReturn(true);
        Timestamp result = millisTimestampType.get(mockResultSet, "timestampColumn");
        Assertions.assertNull(result);
    }

    @Test
    public void testGetByLabelWithNonZeroValue() throws SQLException {
        long testMillis = System.currentTimeMillis();
        Mockito.when(mockResultSet.getLong("timestampColumn")).thenReturn(testMillis);
        Timestamp result = millisTimestampType.get(mockResultSet, "timestampColumn");
        Assertions.assertNotNull(result);
        assertEquals(testMillis, result.getTime());
    }

    @Test
    public void rejectsMillisThatCannotBeReadBackBeforeBinding() throws SQLException {
        final long firstWhole = Long.MIN_VALUE / 1000 * 1000;
        final Timestamp wrapped = new Timestamp(Long.MAX_VALUE);
        // Adding the fractional millisecond part to this second overflows Timestamp.getTime().
        wrapped.setNanos(808_000_000);

        for (final Timestamp invalid : new Timestamp[] { new Timestamp(Long.MIN_VALUE), new Timestamp(firstWhole - 1), wrapped }) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> millisTimestampType.set(mockPreparedStatement, 1, invalid));
            Assertions.assertThrows(IllegalArgumentException.class, () -> millisTimestampType.set(mockCallableStatement, "timestampParam", invalid));
        }

        Mockito.verifyNoInteractions(mockPreparedStatement, mockCallableStatement);
        millisTimestampType.set(mockPreparedStatement, 1, new Timestamp(firstWhole));
        millisTimestampType.set(mockCallableStatement, "timestampParam", new Timestamp(Long.MAX_VALUE));
        Mockito.verify(mockPreparedStatement).setLong(1, firstWhole);
        Mockito.verify(mockCallableStatement).setLong("timestampParam", Long.MAX_VALUE);
    }

    @Test
    public void testSetPreparedStatementWithNull() throws SQLException {
        millisTimestampType.set(mockPreparedStatement, 1, null);
        Mockito.verify(mockPreparedStatement).setNull(1, Types.BIGINT);
    }

    @Test
    public void testSetPreparedStatementWithNonNull() throws SQLException {
        Timestamp timestamp = new Timestamp(System.currentTimeMillis());
        long expectedMillis = timestamp.getTime();
        millisTimestampType.set(mockPreparedStatement, 1, timestamp);
        Mockito.verify(mockPreparedStatement).setLong(1, expectedMillis);
    }

    @Test
    public void testSetCallableStatementWithNull() throws SQLException {
        millisTimestampType.set(mockCallableStatement, "timestampParam", null);
        Mockito.verify(mockCallableStatement).setNull("timestampParam", Types.BIGINT);
    }

    @Test
    public void testSetCallableStatementWithNonNull() throws SQLException {
        Timestamp timestamp = new Timestamp(System.currentTimeMillis());
        long expectedMillis = timestamp.getTime();
        millisTimestampType.set(mockCallableStatement, "timestampParam", timestamp);
        Mockito.verify(mockCallableStatement).setLong("timestampParam", expectedMillis);
    }
}
