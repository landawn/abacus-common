/*
 * Copyright (C) 2023 HaiYang Li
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

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;

/**
 * Utility class for managing database resources including connections, statements, and result sets.
 * This class provides methods for properly closing JDBC resources and handling Spring-managed connections
 * when Spring is available in the classpath.
 *
 * <p>The class automatically detects if Spring Framework is present and uses Spring's
 * DataSourceUtils for connection management when available. This ensures proper transaction
 * participation and connection pooling in Spring environments.</p>
 *
 * <p>All close methods in this class follow the pattern of closing resources in reverse order
 * of their creation (ResultSet -&gt; Statement -&gt; Connection) to ensure proper cleanup.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Connection conn = null;
 * Statement stmt = null;
 * ResultSet rs = null;
 * try {
 *     conn = dataSource.getConnection();
 *     stmt = conn.createStatement();
 *     rs = stmt.executeQuery("SELECT * FROM users");
 *     // Process results
 * } finally {
 *     DataSourceUtil.closeQuietly(rs, stmt, conn);
 * }
 * }</pre>
 *
 * @see java.sql.Connection
 * @see java.sql.Statement
 * @see java.sql.ResultSet
 */
@SuppressFBWarnings("RCN_REDUNDANT_NULLCHECK_OF_NONNULL_VALUE")
@Internal
public final class DataSourceUtil {

    /**
     * Logger used by the {@code closeQuietly} family and by {@link #executeBatch(Statement)} to record
     * close/clear failures that are deliberately swallowed rather than propagated.
     */
    static final Logger logger = LoggerFactory.getLogger(DataSourceUtil.class);

    // volatile because releaseConnection writes this from any thread on a LinkageError;
    // without it, other threads may keep reading the stale `true` indefinitely.
    private static volatile boolean isInSpring = true;

    static {
        boolean springAvailable = false;

        try {
            Class.forName("org.springframework.jdbc.datasource.DataSourceUtils");
            Class.forName("org.springframework.transaction.support.TransactionSynchronizationManager");
            springAvailable = true;
        } catch (final ClassNotFoundException | LinkageError | RuntimeException e) {
            // Dependency/linkage failures mean Spring integration is unavailable. VM failures and
            // other control-flow Errors must still propagate rather than being silently swallowed.
        }

        isInSpring = springAvailable;
    }

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private DataSourceUtil() {
        // utility class.
    }

    /**
     * Releases a Connection, returning it to the connection pool if applicable.
     * When Spring is present in the classpath and a non-{@code null} DataSource is supplied,
     * delegates to {@code org.springframework.jdbc.datasource.DataSourceUtils.doReleaseConnection}
     * to ensure proper transaction synchronization. Otherwise, the connection is closed quietly
     * (any {@link SQLException} thrown by {@code close()} is logged and swallowed).
     *
     * <p>This method should be used instead of directly calling {@code Connection.close()}
     * when working with Spring-managed data sources to ensure proper transaction handling.</p>
     *
     * <p>If the Spring class is on the classpath at detection time but turns out to be unusable
     * when first invoked, Spring delegation is disabled for the remaining lifetime of the JVM and
     * this and all later calls fall back to closing the connection quietly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = dataSource.getConnection();
     * try {
     *     // Use connection
     * } finally {
     *     DataSourceUtil.releaseConnection(conn, dataSource);
     * }
     * }</pre>
     *
     * <p>If {@code connection} is {@code null}, this method returns immediately and does nothing.</p>
     *
     * @param connection the Connection to release; if {@code null}, this method does nothing
     * @param dataSource the DataSource that the Connection was obtained from; may be {@code null},
     *           in which case the connection is simply closed quietly
     * @see #closeQuietly(Connection)
     */
    public static void releaseConnection(final Connection connection, final javax.sql.DataSource dataSource) {
        if (connection == null) {
            return;
        }

        if (isInSpring && dataSource != null) { //NOSONAR
            try {
                // Call doReleaseConnection rather than releaseConnection: Spring's releaseConnection catches
                // Throwable and logs at DEBUG, which silently swallowed LinkageError (leaving connections open
                // when spring-tx is missing/incompatible) as well as non-linkage Errors.
                org.springframework.jdbc.datasource.DataSourceUtils.doReleaseConnection(connection, dataSource);
            } catch (final LinkageError e) {
                isInSpring = false;
                closeQuietly(connection);
            } catch (final Exception e) {
                logger.error("Failed to release Connection", e);
            }
        } else {
            closeQuietly(connection);
        }
    }

    /**
     * Closes the given ResultSet.
     * If {@code rs} is {@code null}, this method does nothing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = stmt.executeQuery("SELECT * FROM users");
     * try {
     *     // Process results
     * } finally {
     *     DataSourceUtil.close(rs);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing the ResultSet
     * @see #closeQuietly(ResultSet)
     */
    public static void close(final ResultSet rs) throws UncheckedSQLException {
        if (rs != null) {
            try {
                rs.close();
            } catch (final SQLException e) {
                throw new UncheckedSQLException(e);
            }
        }
    }

    /**
     * Closes a ResultSet and optionally its associated Statement.
     * If {@code closeStatement} is {@code true}, attempts to retrieve and close the Statement that
     * created the ResultSet. If {@code rs} is {@code null}, this method does nothing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = stmt.executeQuery("SELECT * FROM users");
     * try {
     *     // Process results
     * } finally {
     *     DataSourceUtil.close(rs, true);   // also closes the statement
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param closeStatement if {@code true}, also closes the Statement that created the ResultSet
     * @throws UncheckedSQLException if a database access error occurs while closing the resources
     */
    public static void close(final ResultSet rs, final boolean closeStatement) throws UncheckedSQLException {
        close(rs, closeStatement, false);
    }

    /**
     * Closes a ResultSet and optionally its associated Statement and Connection.
     * Resources are closed in reverse order: ResultSet -&gt; Statement -&gt; Connection.
     * If {@code rs} is {@code null}, this method does nothing (after validating the argument combination).
     *
     * <p>All known resources are attempted even after a RuntimeException or Error. The first
     * failure remains primary, with later failures suppressed; only a primary SQLException is
     * wrapped in UncheckedSQLException. RuntimeException and Error instances are rethrown unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = stmt.executeQuery("SELECT * FROM users");
     * try {
     *     // Process results
     * } finally {
     *     // Closes ResultSet, Statement, and Connection
     *     DataSourceUtil.close(rs, true, true);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param closeStatement if {@code true}, also closes the Statement that created the ResultSet
     * @param closeConnection if {@code true}, also closes the Connection (requires {@code closeStatement} to be {@code true})
     * @throws IllegalArgumentException if {@code closeStatement} is {@code false} while {@code closeConnection} is
     *         {@code true}.
     * @throws UncheckedSQLException if a database access error occurs while retrieving or closing the resources;
     *         the first failure is preserved and later close failures are attached as suppressed exceptions
     */
    @SuppressWarnings("resource")
    public static void close(final ResultSet rs, final boolean closeStatement, final boolean closeConnection)
            throws IllegalArgumentException, UncheckedSQLException {
        if (closeConnection && !closeStatement) {
            throw new IllegalArgumentException("'closeStatement' cannot be false while 'closeConnection' is true");
        }

        if (rs == null) {
            return;
        }

        Connection conn = null;
        Statement stmt = null;

        Throwable failure = null;

        try {
            if (closeStatement) {
                stmt = rs.getStatement();
            }

            if (closeConnection && stmt != null) {
                conn = stmt.getConnection();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            failure = e;
        }

        try {
            rs.close();
        } catch (final SQLException | RuntimeException | Error e) {
            failure = addCloseException(failure, e);
        }

        try {
            if (stmt != null) {
                stmt.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            failure = addCloseException(failure, e);
        }

        try {
            if (conn != null) {
                conn.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            failure = addCloseException(failure, e);
        }

        if (failure != null) {
            throwCloseFailure(failure);
        }
    }

    /**
     * Closes the given Statement.
     * If {@code statement} is {@code null}, this method does nothing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Statement stmt = conn.createStatement();
     * try {
     *     stmt.executeUpdate("UPDATE users SET active = true");
     * } finally {
     *     DataSourceUtil.close(stmt);
     * }
     * }</pre>
     *
     * @param statement the Statement to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing the Statement
     * @see #closeQuietly(Statement)
     */
    public static void close(final Statement statement) throws UncheckedSQLException {
        if (statement != null) {
            try {
                statement.close();
            } catch (final SQLException e) {
                throw new UncheckedSQLException(e);
            }
        }
    }

    /**
     * Closes the given Connection.
     * If {@code connection} is {@code null}, this method does nothing.
     * Consider using {@link #releaseConnection(Connection, javax.sql.DataSource)} instead
     * when working with Spring-managed connections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = dataSource.getConnection();
     * try {
     *     // Use connection
     * } finally {
     *     DataSourceUtil.close(conn);
     * }
     * }</pre>
     *
     * @param connection the Connection to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing the Connection
     * @deprecated consider using {@link #releaseConnection(Connection, javax.sql.DataSource)}
     */
    @Deprecated
    public static void close(final Connection connection) throws UncheckedSQLException {
        if (connection != null) {
            try {
                connection.close();
            } catch (final SQLException e) {
                throw new UncheckedSQLException(e);
            }
        }
    }

    private static Throwable addCloseException(final Throwable firstException, final Throwable closeException) {
        if (firstException == null) {
            return closeException;
        }

        // Throwable rejects self-suppression. Some drivers and mocks reuse the same failure
        // instance for lookup and close failures; keep that original failure instead of masking it
        // with IllegalArgumentException from addSuppressed.
        if (firstException != closeException) {
            firstException.addSuppressed(closeException);
        }

        return firstException;
    }

    /**
     * @throws UncheckedSQLException if {@code failure} is a {@link SQLException}
     * @throws RuntimeException if {@code failure} is a runtime exception
     * @throws Error if {@code failure} is an error
     */
    private static void throwCloseFailure(final Throwable failure) throws UncheckedSQLException, RuntimeException, Error {
        if (failure instanceof SQLException sqlFailure) {
            throw new UncheckedSQLException(sqlFailure);
        } else if (failure instanceof RuntimeException runtimeFailure) {
            throw runtimeFailure;
        } else if (failure instanceof Error error) {
            throw error;
        }
    }

    /**
     * Closes a ResultSet and Statement in the proper order.
     * The ResultSet is closed first, followed by the Statement. The Statement is closed
     * even if closing the ResultSet throws; any {@code null} argument is skipped.
     *
     * <p>All known resources are attempted even after a RuntimeException or Error. The first
     * failure remains primary, with later failures suppressed; only a primary SQLException is
     * wrapped in UncheckedSQLException. RuntimeException and Error instances are rethrown unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Statement stmt = null;
     * ResultSet rs = null;
     * try {
     *     stmt = conn.createStatement();
     *     rs = stmt.executeQuery("SELECT * FROM users");
     *     // Process results
     * } finally {
     *     DataSourceUtil.close(rs, stmt);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param statement the Statement to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing either resource; if both
     *         closes fail, the ResultSet's exception is thrown with the Statement's failure added as a suppressed exception
     */
    public static void close(final ResultSet rs, final Statement statement) throws UncheckedSQLException {
        Throwable closeException = null;

        try {
            if (rs != null) {
                rs.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = e;
        }

        try {
            if (statement != null) {
                statement.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = addCloseException(closeException, e);
        }

        if (closeException != null) {
            throwCloseFailure(closeException);
        }
    }

    /**
     * Closes a Statement and Connection in the proper order.
     * The Statement is closed first, followed by the Connection. The Connection is closed
     * even if closing the Statement throws; any {@code null} argument is skipped.
     *
     * <p>All known resources are attempted even after a RuntimeException or Error. The first
     * failure remains primary, with later failures suppressed; only a primary SQLException is
     * wrapped in UncheckedSQLException. RuntimeException and Error instances are rethrown unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = null;
     * Statement stmt = null;
     * try {
     *     conn = dataSource.getConnection();
     *     stmt = conn.createStatement();
     *     stmt.executeUpdate("UPDATE users SET active = true");
     * } finally {
     *     DataSourceUtil.close(stmt, conn);
     * }
     * }</pre>
     *
     * @param statement the Statement to close; may be {@code null}
     * @param connection the Connection to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing either resource; if both
     *         closes fail, the Statement's exception is thrown with the Connection's failure added as a suppressed exception
     */
    public static void close(final Statement statement, final Connection connection) throws UncheckedSQLException {
        Throwable closeException = null;

        try {
            if (statement != null) {
                statement.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = e;
        }

        try {
            if (connection != null) {
                connection.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = addCloseException(closeException, e);
        }

        if (closeException != null) {
            throwCloseFailure(closeException);
        }
    }

    /**
     * Closes a ResultSet, Statement, and Connection in the proper order.
     * Resources are closed in reverse order of creation: ResultSet -&gt; Statement -&gt; Connection.
     * If any close operation fails, the first exception is thrown after attempting to close remaining resources,
     * with later close failures added as suppressed exceptions.
     *
     * <p>All known resources are attempted even after a RuntimeException or Error. The first
     * failure remains primary, with later failures suppressed; only a primary SQLException is
     * wrapped in UncheckedSQLException. RuntimeException and Error instances are rethrown unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = null;
     * Statement stmt = null;
     * ResultSet rs = null;
     * try {
     *     conn = dataSource.getConnection();
     *     stmt = conn.createStatement();
     *     rs = stmt.executeQuery("SELECT * FROM users");
     *     // Process results
     * } finally {
     *     DataSourceUtil.close(rs, stmt, conn);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param statement the Statement to close; may be {@code null}
     * @param connection the Connection to close; may be {@code null}
     * @throws UncheckedSQLException if a database access error occurs while closing any of the resources
     */
    public static void close(final ResultSet rs, final Statement statement, final Connection connection) throws UncheckedSQLException {
        Throwable closeException = null;

        try {
            if (rs != null) {
                rs.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = e;
        }

        try {
            if (statement != null) {
                statement.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = addCloseException(closeException, e);
        }

        try {
            if (connection != null) {
                connection.close();
            }
        } catch (final SQLException | RuntimeException | Error e) {
            closeException = addCloseException(closeException, e);
        }

        if (closeException != null) {
            throwCloseFailure(closeException);
        }
    }

    /**
     * Unconditionally closes a ResultSet.
     * Equivalent to {@link ResultSet#close()}, except any exceptions will be ignored and logged.
     * This is typically used in finally blocks where exception handling is not desired.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = null;
     * try {
     *     rs = stmt.executeQuery("SELECT * FROM users");
     *     // Process results
     * } finally {
     *     DataSourceUtil.closeQuietly(rs);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}, in which case this method does nothing
     * @see #close(ResultSet)
     */
    public static void closeQuietly(final ResultSet rs) {
        closeQuietly(rs, null, null);
    }

    /**
     * Unconditionally closes a ResultSet and optionally its associated Statement.
     * Any exceptions during closing are ignored and logged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = stmt.executeQuery("SELECT * FROM users");
     * try {
     *     // Process results
     * } finally {
     *     DataSourceUtil.closeQuietly(rs, true);   // also closes statement
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param closeStatement if {@code true}, also closes the Statement that created the ResultSet
     */
    public static void closeQuietly(final ResultSet rs, final boolean closeStatement) {
        closeQuietly(rs, closeStatement, false);
    }

    /**
     * Unconditionally closes a ResultSet and optionally its associated Statement and Connection.
     * Any exceptions during closing are ignored and logged. SQL and runtime exceptions while retrieving
     * the Statement or Connection are also logged and swallowed; errors still propagate after cleanup,
     * with any subsequent close errors attached as suppressed exceptions.
     * If {@code rs} is {@code null},
     * this method does nothing (after validating the argument combination).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ResultSet rs = stmt.executeQuery("SELECT * FROM users");
     * try {
     *     // Process results
     * } finally {
     *     // Quietly closes all resources
     *     DataSourceUtil.closeQuietly(rs, true, true);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param closeStatement if {@code true}, also closes the Statement that created the ResultSet
     * @param closeConnection if {@code true}, also closes the Connection (requires {@code closeStatement} to be {@code true})
     * @throws IllegalArgumentException if {@code closeStatement} is {@code false} while {@code closeConnection} is
     *         {@code true}.
     */
    @SuppressWarnings("resource")
    public static void closeQuietly(final ResultSet rs, final boolean closeStatement, final boolean closeConnection) throws IllegalArgumentException {
        if (closeConnection && !closeStatement) {
            throw new IllegalArgumentException("'closeStatement' cannot be false while 'closeConnection' is true");
        }

        if (rs == null) {
            return;
        }

        Connection conn = null;
        Statement stmt = null;
        Throwable lookupError = null;

        try {
            if (closeStatement) {
                stmt = rs.getStatement();
            }

            if (closeConnection && stmt != null) {
                conn = stmt.getConnection();
            }
        } catch (final Exception e) {
            logger.error("Failed to get Statement or Connection by ResultSet", e);
        } catch (final Error e) {
            lookupError = e;
        }

        closeQuietly(rs, stmt, conn, lookupError);
    }

    /**
     * Unconditionally closes a Statement.
     * Equivalent to {@link Statement#close()}, except any exceptions will be ignored and logged.
     * This is typically used in finally blocks where exception handling is not desired.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Statement stmt = null;
     * try {
     *     stmt = conn.createStatement();
     *     // Use statement
     * } finally {
     *     DataSourceUtil.closeQuietly(stmt);
     * }
     * }</pre>
     *
     * @param statement the Statement to close; may be {@code null}, in which case this method does nothing
     * @see #close(Statement)
     */
    public static void closeQuietly(final Statement statement) {
        closeQuietly(null, statement, null);
    }

    /**
     * Unconditionally closes a Connection.
     * Equivalent to {@link Connection#close()}, except any exceptions will be ignored and logged.
     * Consider using {@link #releaseConnection(Connection, javax.sql.DataSource)} instead
     * when working with Spring-managed connections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = null;
     * try {
     *     conn = dataSource.getConnection();
     *     // Use connection
     * } finally {
     *     DataSourceUtil.closeQuietly(conn);
     * }
     * }</pre>
     *
     * @param connection the Connection to close; may be {@code null}, in which case this method does nothing
     * @deprecated consider using {@link #releaseConnection(Connection, javax.sql.DataSource)}
     */
    @Deprecated
    public static void closeQuietly(final Connection connection) {
        closeQuietly(null, null, connection);
    }

    /**
     * Unconditionally closes a ResultSet and Statement.
     * Any exceptions during closing are ignored and logged.
     * Resources are closed in the proper order: ResultSet first, then Statement. An {@link Error} from
     * closing the ResultSet is rethrown only after the Statement has been closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Statement stmt = null;
     * ResultSet rs = null;
     * try {
     *     stmt = conn.createStatement();
     *     rs = stmt.executeQuery("SELECT * FROM users");
     *     // Process results
     * } finally {
     *     DataSourceUtil.closeQuietly(rs, stmt);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param statement the Statement to close; may be {@code null}
     */
    public static void closeQuietly(final ResultSet rs, final Statement statement) {
        closeQuietly(rs, statement, null);
    }

    /**
     * Unconditionally closes a Statement and Connection.
     * Any exceptions during closing are ignored and logged.
     * Resources are closed in the proper order: Statement first, then Connection. An {@link Error} from
     * closing the Statement is rethrown only after the Connection has been closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = null;
     * Statement stmt = null;
     * try {
     *     conn = dataSource.getConnection();
     *     stmt = conn.createStatement();
     *     // Use statement
     * } finally {
     *     DataSourceUtil.closeQuietly(stmt, conn);
     * }
     * }</pre>
     *
     * @param statement the Statement to close; may be {@code null}
     * @param connection the Connection to close; may be {@code null}
     */
    public static void closeQuietly(final Statement statement, final Connection connection) {
        closeQuietly(null, statement, connection);
    }

    /**
     * Unconditionally closes a ResultSet, Statement, and Connection.
     * Any exceptions during closing are ignored and logged.
     * Resources are closed in the proper order: ResultSet -&gt; Statement -&gt; Connection.
     * This method is typically used in finally blocks where exception handling is not desired.
     *
     * <p>Errors are not swallowed, but an {@link Error} thrown while closing one resource does not prevent
     * the remaining resources from being closed: the first Error is rethrown after every close has been
     * attempted, with later Errors added to it as suppressed exceptions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Connection conn = null;
     * Statement stmt = null;
     * ResultSet rs = null;
     * try {
     *     conn = dataSource.getConnection();
     *     stmt = conn.createStatement();
     *     rs = stmt.executeQuery("SELECT * FROM users");
     *     // Process results
     * } finally {
     *     DataSourceUtil.closeQuietly(rs, stmt, conn);
     * }
     * }</pre>
     *
     * @param rs the ResultSet to close; may be {@code null}
     * @param statement the Statement to close; may be {@code null}
     * @param connection the Connection to close; may be {@code null}
     * @see #close(ResultSet, Statement, Connection)
     */
    public static void closeQuietly(final ResultSet rs, final Statement statement, final Connection connection) {
        closeQuietly(rs, statement, connection, null);
    }

    private static void closeQuietly(final ResultSet rs, final Statement statement, final Connection connection, Throwable error) {
        if (rs != null) {
            try {
                rs.close();
            } catch (final Exception e) {
                logger.error("Failed to close ResultSet", e);
            } catch (final Error e) {
                error = addCloseException(error, e);
            }
        }

        if (statement != null) {
            try {
                statement.close();
            } catch (final Exception e) {
                logger.error("Failed to close Statement", e);
            } catch (final Error e) {
                error = addCloseException(error, e);
            }
        }

        if (connection != null) {
            try {
                connection.close();
            } catch (final Exception e) {
                logger.error("Failed to close Connection", e);
            } catch (final Error e) {
                error = addCloseException(error, e);
            }
        }

        if (error != null) {
            throw (Error) error;
        }
    }

    /**
     * Executes a batch of commands on a Statement and attempts to clear the batch.
     * The cleanup is attempted even if execution fails. A {@link SQLException} from
     * {@link Statement#clearBatch()} is logged and swallowed; any unchecked exception or error
     * thrown by {@code clearBatch()} after a failed {@code executeBatch()} is attached as a
     * suppressed exception rather than masking the primary failure.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (PreparedStatement pstmt = conn.prepareStatement("INSERT INTO users (name) VALUES (?)")) {
     *     for (String name : names) {
     *         pstmt.setString(1, name);
     *         pstmt.addBatch();
     *     }
     *     int[] results = DataSourceUtil.executeBatch(pstmt);
     * }
     * }</pre>
     *
     * @param statement the Statement containing the batch commands to execute; must not be {@code null}
     * @return an array of update counts containing one element for each command in the batch;
     *         the elements are ordered according to the order in which commands were added to the batch
     * @throws IllegalArgumentException if {@code statement} is {@code null}
     * @throws SQLException if a database access error occurs or the driver does not support batch statements
     * @see Statement#executeBatch()
     */
    @SuppressWarnings("UnusedReturnValue")
    public static int[] executeBatch(final Statement statement) throws IllegalArgumentException, SQLException {
        N.checkArgNotNull(statement, cs.statement);

        Throwable primaryFailure = null;

        try {
            return statement.executeBatch();
        } catch (final SQLException | RuntimeException | Error e) {
            primaryFailure = e;
            throw e;
        } finally {
            try {
                statement.clearBatch();
            } catch (final SQLException e) {
                logger.error("Failed to clear batch parameters after executeBatch", e);
            } catch (final RuntimeException | Error e) {
                if (primaryFailure != null) {
                    addCloseException(primaryFailure, e);
                } else {
                    throw e;
                }
            }
        }
    }
}
