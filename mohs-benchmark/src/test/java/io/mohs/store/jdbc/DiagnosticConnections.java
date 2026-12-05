/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.function.Function;
import javax.sql.DataSource;

final class DiagnosticConnections {
    private DiagnosticConnections() {
    }

    @FunctionalInterface
    interface Preparation {
        void inspect(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    interface Measurement extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Ends the measured borrow before proxy construction. Ownership transfers to the caller only
     * when the proxy is ready, including when inspection or recording the measurement fails.
     */
    static Connection borrow(DataSource source, Preparation preparation, Measurement measurement,
            Function<Connection, Connection> wrap) throws SQLException {
        Connection borrowed = null;
        try {
            try (measurement) {
                borrowed = source.getConnection();
                preparation.inspect(borrowed);
            }
            return wrap.apply(borrowed);
        } catch (SQLException | RuntimeException | Error failure) {
            try (Connection toRelease = borrowed) {
                throw failure;
            }
        }
    }
}
