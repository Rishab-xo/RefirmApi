package com.app.refirm.core.db;

import com.app.refirm.inspector.domain.PrecedentSearchCriteria;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.Savepoint;
import java.sql.Types;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PostgresSafeQueryExecutorTest {

    @Test
    @DisplayName("TypedParams explicitly sets JDBC SQL types even when values are null")
    void typedParamsShouldBindExplicitTypesForNullValues() {
        PostgresSafeQueryExecutor.TypedParams params = PostgresSafeQueryExecutor.params()
                .addVarchar("rawQuery", null)
                .addInteger("limit", null)
                .addBoolean("active", null)
                .addDouble("score", null);

        assertEquals(Types.VARCHAR, params.getSqlType("rawQuery"));
        assertNull(params.getValue("rawQuery"));
        assertEquals(Types.INTEGER, params.getSqlType("limit"));
        assertEquals(Types.BOOLEAN, params.getSqlType("active"));
        assertEquals(Types.DOUBLE, params.getSqlType("score"));
    }

    @Test
    @DisplayName("queryWithSavepoint rolls back JDBC savepoint before invoking fallback inside active transaction")
    void queryWithSavepointShouldRollbackToSavepointOnFailureInsideTransaction() throws Exception {
        Connection conn = mock(Connection.class);
        Savepoint savepoint = mock(Savepoint.class);
        when(conn.getAutoCommit()).thenReturn(false);
        when(conn.setSavepoint()).thenReturn(savepoint);

        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.execute(any(ConnectionCallback.class))).thenAnswer(invocation -> {
            ConnectionCallback<?> callback = invocation.getArgument(0);
            return callback.doInConnection(conn);
        });

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            String result = PostgresSafeQueryExecutor.queryWithSavepoint(
                    jdbcTemplate,
                    () -> {
                        throw new DataAccessResourceFailureException("Simulated SQL syntax/extension error");
                    },
                    ex -> {
                        // Verify savepoint rollback happened BEFORE fallback runs
                        try {
                            verify(conn).rollback(savepoint);
                        } catch (Exception verifyErr) {
                            throw new AssertionError(verifyErr);
                        }
                        return "fallback-ok";
                    }
            );

            assertEquals("fallback-ok", result);
            verify(conn).setSavepoint();
            verify(conn).rollback(savepoint);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    @DisplayName("searchPrecedents casts rawQuery explicitly and binds Types.VARCHAR when rawQuery is null")
    void searchPrecedentsShouldExplicitlyTypeNullRawQuery() {
        NamedParameterJdbcTemplate namedJdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(namedJdbc.getJdbcOperations()).thenReturn(jdbc);
        when(namedJdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        PrecedentIndexRepository repo = new PrecedentIndexRepository(namedJdbc, jdbc, new ObjectMapper());
        repo.searchPrecedents(new PrecedentSearchCriteria(List.of(), null, "CONSUMER", null, null, null, 20));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(namedJdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));

        assertTrue(sqlCaptor.getValue().contains("CAST(:rawQuery AS TEXT)"),
                "SQL must cast :rawQuery as TEXT so PostgreSQL never fails on null");
        assertEquals(Types.VARCHAR, paramsCaptor.getValue().getSqlType("rawQuery"));
        assertEquals(Types.VARCHAR, paramsCaptor.getValue().getSqlType("preferredDomain"));
    }
}
