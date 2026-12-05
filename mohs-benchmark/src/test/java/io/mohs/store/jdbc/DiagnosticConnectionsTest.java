/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiagnosticConnectionsTest {
    private final DataSource pool = mock(DataSource.class);
    private final Connection borrowed = mock(Connection.class);

    @Test
    void handsOffTheConnectionAfterTheMeasurementEnds() throws SQLException {
        when(pool.getConnection()).thenReturn(borrowed);
        var ended = new AtomicBoolean();
        var proxy = mock(Connection.class);

        Connection result = DiagnosticConnections.borrow(
                pool,
                connection -> assertThat(connection).isSameAs(borrowed),
                () -> ended.set(true),
                connection -> {
                    assertThat(ended).isTrue();
                    assertThat(connection).isSameAs(borrowed);
                    return proxy;
                }
        );

        assertThat(result).isSameAs(proxy);
        verify(borrowed, never()).close();
    }

    @Test
    void preservesInspectionFailureWhenRecordingAndReleasingAlsoFail() throws SQLException {
        when(pool.getConnection()).thenReturn(borrowed);
        var inspectionFailure = new SQLException("inspect");
        var recordingFailure = new IllegalStateException("record");
        var releaseFailure = new SQLException("close");
        doThrow(releaseFailure).when(borrowed).close();

        var failure = assertThrows(
                SQLException.class, () -> DiagnosticConnections.borrow(
                        pool,
                        connection -> {
                            throw inspectionFailure;
                        },
                        () -> {
                            throw recordingFailure;
                        },
                        Function.identity()
                )
        );

        assertSame(inspectionFailure, failure);
        assertThat(failure.getSuppressed()).containsExactly(recordingFailure, releaseFailure);
        verify(borrowed).close();
    }

    @Test
    void releasesTheConnectionWhenProxyCreationFails() throws SQLException {
        when(pool.getConnection()).thenReturn(borrowed);

        assertThrows(
                IllegalStateException.class, () -> DiagnosticConnections.borrow(
                        pool,
                        connection -> assertThat(connection).isSameAs(borrowed),
                        () -> {
                        },
                        connection -> {
                            throw new IllegalStateException("wrap");
                        }
                )
        );

        verify(borrowed).close();
    }
}
