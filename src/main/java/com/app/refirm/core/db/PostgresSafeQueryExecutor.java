package com.app.refirm.core.db;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Types;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared PostgreSQL JDBC utility providing:
 * 1. Explicit SQL type binding ({@link TypedParams}) so nullable parameters never resolve to
 *    PostgreSQL {@code TYPE_UNKNOWN} ({@code could not determine data type of parameter $N}).
 * 2. Savepoint-isolated best-effort execution ({@link #queryWithSavepoint}) so catching an
 *    expected SQL fallback inside an enclosing {@code @Transactional} boundary rolls back cleanly
 *    to a JDBC savepoint instead of leaving the PostgreSQL connection in an aborted transaction state.
 */
public final class PostgresSafeQueryExecutor {

    private PostgresSafeQueryExecutor() {}

    /**
     * Creates a {@link MapSqlParameterSource} whose helpers bind explicit JDBC SQL types,
     * preserving type safety when parameter values are {@code null}.
     */
    public static TypedParams params() {
        return new TypedParams();
    }

    /**
     * Executes {@code queryAction} isolated by a JDBC {@link Savepoint} whenever a Spring-managed
     * transaction is active on a non-autocommit connection. If {@code queryAction} throws a
     * {@link RuntimeException}, the savepoint is rolled back before invoking {@code onFailure},
     * ensuring the enclosing transaction remains healthy for subsequent Hibernate/JDBC calls.
     */
    public static <T> T queryWithSavepoint(
            NamedParameterJdbcTemplate namedJdbcTemplate,
            Supplier<T> queryAction,
            Function<RuntimeException, T> onFailure
    ) {
        JdbcTemplate jdbcTemplate = (namedJdbcTemplate != null
                && namedJdbcTemplate.getJdbcOperations() instanceof JdbcTemplate jt) ? jt : null;
        return queryWithSavepoint(jdbcTemplate, queryAction, onFailure);
    }

    /**
     * Variant accepting {@link JdbcTemplate} directly.
     */
    public static <T> T queryWithSavepoint(
            JdbcTemplate jdbcTemplate,
            Supplier<T> queryAction,
            Function<RuntimeException, T> onFailure
    ) {
        Objects.requireNonNull(queryAction, "queryAction must not be null");
        Objects.requireNonNull(onFailure, "onFailure must not be null");

        if (jdbcTemplate == null || !TransactionSynchronizationManager.isActualTransactionActive()) {
            try {
                return queryAction.get();
            } catch (RuntimeException ex) {
                return onFailure.apply(ex);
            }
        }

        // Wrapper differentiates null return values from failed actions so onFailure runs
        // cleanly outside the savepoint try-block after rollback completes.
        final class Outcome {
            final boolean ok;
            final T value;
            final RuntimeException failure;

            Outcome(boolean ok, T value, RuntimeException failure) {
                this.ok = ok;
                this.value = value;
                this.failure = failure;
            }
        }

        Outcome outcome = jdbcTemplate.execute((ConnectionCallback<Outcome>) conn -> {
            if (conn.getAutoCommit()) {
                try {
                    return new Outcome(true, queryAction.get(), null);
                } catch (RuntimeException ex) {
                    return new Outcome(false, null, ex);
                }
            }

            Savepoint savepoint = conn.setSavepoint();
            try {
                T result = queryAction.get();
                releaseSavepointQuietly(conn, savepoint);
                return new Outcome(true, result, null);
            } catch (RuntimeException ex) {
                rollbackToSavepoint(conn, savepoint, ex);
                releaseSavepointQuietly(conn, savepoint);
                return new Outcome(false, null, ex);
            }
        });

        if (outcome == null) {
            return queryAction.get();
        }
        return outcome.ok ? outcome.value : onFailure.apply(outcome.failure);
    }

    private static void rollbackToSavepoint(Connection conn, Savepoint savepoint, RuntimeException cause) {
        try {
            conn.rollback(savepoint);
        } catch (SQLException rollbackEx) {
            cause.addSuppressed(rollbackEx);
            throw cause;
        }
    }

    private static void releaseSavepointQuietly(Connection conn, Savepoint savepoint) {
        try {
            conn.releaseSavepoint(savepoint);
        } catch (SQLException ignored) {
            // Some drivers/pools automatically release savepoints on commit/rollback.
        }
    }

    /**
     * {@link MapSqlParameterSource} extension with PostgreSQL-safe typed binding methods.
     */
    public static final class TypedParams extends MapSqlParameterSource {

        public TypedParams addVarchar(String name, String value) {
            addValue(name, value, Types.VARCHAR);
            return this;
        }

        public TypedParams addInteger(String name, Integer value) {
            addValue(name, value, Types.INTEGER);
            return this;
        }

        public TypedParams addBoolean(String name, Boolean value) {
            addValue(name, value, Types.BOOLEAN);
            return this;
        }

        public TypedParams addDouble(String name, Double value) {
            addValue(name, value, Types.DOUBLE);
            return this;
        }

        public TypedParams addTextArray(String name, String[] values) {
            addValue(name, values != null ? values : new String[0]);
            return this;
        }
    }
}
