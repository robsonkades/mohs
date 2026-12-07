/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import com.sun.management.ThreadMXBean;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Name;
import jdk.jfr.RecordingState;
import jdk.jfr.StackTrace;
import org.postgresql.PGConnection;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntConsumer;

/**
 * Opt-in bounded laboratory tracing. No ResultSet proxy or per-row timing.
 */
final class ExecutionBrowseDiagnostics extends DelegatingDataSource implements AutoCloseable {
    @Name("io.mohs.benchmark.BrowseRequest")
    @Category("Mohs benchmark")
    @StackTrace(false)
    public static final class BrowseRequest extends Event {
        public int schemaVersion = 1;
        public long sequence;
        public String cell;
        public int block;
        public int callers;
        public int index;
        public int backendPid;
        public boolean success;
        public long cpuNanos = -1;
        public long allocatedBytes = -1;
    }

    @Name("io.mohs.benchmark.BrowseJdbcPhase")
    @Category("Mohs benchmark")
    @StackTrace(false)
    public static final class BrowseJdbcPhase extends Event {
        public int schemaVersion = 1;
        public long sequence;
        public int backendPid;
        public String phase;
        public boolean success;
        public long cpuNanos = -1;
        public long allocatedBytes = -1;
    }

    @Name("io.mohs.benchmark.PostgresObservation")
    @Category("Mohs benchmark")
    @StackTrace(false)
    public static final class PostgresObservation extends Event {
        public int schemaVersion = 1;
        public long poll;
        public int backendPid;
        public String state;
        public String waitType;
        public String waitEvent;
    }

    private final String mode = System.getProperty("mohs.perf.diagnostics", "none");
    private final boolean attribution = mode.equals("attribution");
    private final String backend;
    private final ThreadMXBean threads =
            (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static volatile long controlResult;
    private final ThreadLocal<BrowseRequest> current = new ThreadLocal<>();
    private final AtomicLong sequence = new AtomicLong();
    private final LongAdder requestEvents = new LongAdder(), phaseEvents = new LongAdder();
    private final LongAdder observationEvents = new LongAdder(), telemetryFailures = new LongAdder();
    private final Set<Integer> backendPids = new TreeSet<>();
    private volatile boolean running;
    private volatile Throwable observerFailure;
    private Thread observer;
    private long polls, pollNanos, maxPollNanos, maxPollStartGapNanos;

    ExecutionBrowseDiagnostics(DataSource pool, String backend) throws Exception {
        super(pool);
        this.backend = backend;
        if (!Set.of("none", "trace", "observe", "attribution").contains(mode)) {
            throw new IllegalArgumentException("Unknown diagnostic mode");
        }
        if (mode.equals("none")) {
            return;
        }
        if (!attribution && !backend.equals("postgres")) {
            throw new IllegalArgumentException("Trace/observe require PostgreSQL");
        }
        if (attribution && (!threads.isCurrentThreadCpuTimeSupported() || !threads.isThreadCpuTimeEnabled()
                || !threads.isThreadAllocatedMemorySupported() || !threads.isThreadAllocatedMemoryEnabled())) {
            throw new IllegalStateException("Attribution requires enabled CPU/allocation counters");
        }
        var recordings = FlightRecorder.getFlightRecorder().getRecordings();
        if (recordings.size() != 1 || recordings.getFirst().getState() != RecordingState.RUNNING) {
            throw new IllegalStateException("Diagnostics require exactly one running JFR recording");
        }
        var types = List.of(BrowseRequest.class, BrowseJdbcPhase.class, PostgresObservation.class);
        for (var type : types) {
            recordings.getFirst().enable(type).withThreshold(Duration.ZERO).withoutStackTrace();
        }
        var metadata = new LinkedHashMap<String, Object>();
        for (var type : types) {
            EventType descriptor = EventType.getEventType(type);
            metadata.put(
                    descriptor.getName(), descriptor.getFields().stream()
                            .map(field -> field.getName() + ":" + field.getTypeName()).toList()
            );
        }
        metadata.put("recordingCount", recordings.size());
        metadata.put("mode", mode);
        metadata.put("backend", backend);
        metadata.put("cpuTimeEnabled", threads.isThreadCpuTimeEnabled());
        metadata.put("allocatedMemoryEnabled", threads.isThreadAllocatedMemoryEnabled());
        metadata.put("settings", recordings.getFirst().getSettings());
        Files.writeString(
                ProgrammaticApiPerformanceScenario.OUTPUT.resolve("diagnostic-schema.json"),
                JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValueAsString(metadata)
        );
        var held = new ArrayList<Connection>();
        try {
            for (int i = 0; i < 8; i++) {
                Connection connection = pool.getConnection();
                held.add(connection);
                if (backend.equals("postgres")) {
                    backendPids.add(connection.unwrap(PGConnection.class).getBackendPID());
                }
            }
        } finally {
            for (Connection connection : held) {
                connection.close();
            }
        }
        if (backend.equals("postgres") && backendPids.size() != 8) {
            throw new IllegalStateException("Expected eight physical pool connections");
        }
    }

    IntConsumer wrap(String cell, int block, int callers, IntConsumer operation) {
        if (mode.equals("none")) {
            return operation;
        }
        return index -> {
            if (current.get() != null) {
                throw new IllegalStateException("Nested diagnostic request");
            }
            var event = new BrowseRequest();
            event.sequence = sequence.incrementAndGet();
            event.cell = cell;
            event.block = block;
            event.callers = callers;
            event.index = index;
            if (attribution) {
                if (Thread.currentThread().isVirtual()) {
                    throw new IllegalStateException("Attribution requires platform threads");
                }
                event.schemaVersion = 2;
                event.cpuNanos = threads.getCurrentThreadCpuTime();
                event.allocatedBytes = threads.getCurrentThreadAllocatedBytes();
            }
            current.set(event);
            event.begin();
            try {
                operation.accept(index);
                event.success = true;
            } finally {
                event.end();
                if (attribution) {
                    event.cpuNanos = threads.getCurrentThreadCpuTime() - event.cpuNanos;
                    event.allocatedBytes = threads.getCurrentThreadAllocatedBytes() - event.allocatedBytes;
                }
                emit(event, requestEvents);
                current.remove();
            }
        };
    }

    void startObserver(DataSource raw) throws Exception {
        if (!mode.equals("observe")) {
            return;
        }
        CountDownLatch ready = new CountDownLatch(1);
        running = true;
        observer = Thread.ofPlatform().daemon().name("browse-postgres-observer").start(() -> {
            try (Connection connection = raw.getConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT pid, state, wait_event_type, wait_event FROM pg_stat_activity WHERE pid IN ("
                                 + String.join(",", Collections.nCopies(backendPids.size(), "?")) + ")")) {
                int parameter = 1;
                for (int pid : backendPids) {
                    query.setInt(parameter++, pid);
                }
                query.setQueryTimeout(2);
                long previousStart = 0;
                while (running) {
                    long started = System.nanoTime();
                    if (previousStart != 0) {
                        maxPollStartGapNanos = Math.max(maxPollStartGapNanos, started - previousStart);
                    }
                    previousStart = started;
                    var events = new PostgresObservation[backendPids.size()];
                    for (int i = 0; i < events.length; i++) {
                        events[i] = new PostgresObservation();
                        events[i].begin();
                    }
                    int count = 0;
                    try (var result = query.executeQuery()) {
                        while (result.next()) {
                            var event = events[count++];
                            event.poll = polls + 1;
                            event.backendPid = result.getInt(1);
                            event.state = result.getString(2);
                            event.waitType = result.getString(3);
                            event.waitEvent = result.getString(4);
                        }
                    }
                    for (int i = 0; i < count; i++) {
                        events[i].end();
                        emit(events[i], observationEvents);
                    }
                    if (count != backendPids.size()) {
                        throw new IllegalStateException("Pool backend disappeared during observation");
                    }
                    polls++;
                    long elapsed = System.nanoTime() - started;
                    pollNanos += elapsed;
                    maxPollNanos = Math.max(maxPollNanos, elapsed);
                    ready.countDown();
                    Thread.sleep(10);
                }
            } catch (InterruptedException interrupted) {
                if (running) {
                    observerFailure = interrupted;
                }
                Thread.currentThread().interrupt();
            } catch (Throwable failure) {
                observerFailure = failure;
            } finally {
                ready.countDown();
            }
        });
        if (!ready.await(5, TimeUnit.SECONDS) || observerFailure != null) {
            throw new IllegalStateException("Observer did not start", observerFailure);
        }
    }

    void positiveControl(int index) {
        if (mode.equals("none")) {
            return;
        }
        if (attribution) {
            wrap(
                    "cpu-control", -1, 1, _ -> {
                        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(150);
                        long value = index + 1;
                        do {
                            for (int i = 0; i < 4096; i++) {
                                value ^= value << 13;
                                value ^= value >>> 7;
                                value ^= value << 17;
                            }
                        } while (System.nanoTime() < until);
                        controlResult = value;
                    }
            ).accept(index);
        }
        String sql = switch (backend) {
            case "postgres" -> "SELECT pg_sleep(0.1)";
            case "mysql" -> "SELECT SLEEP(0.1)";
            case "sqlserver" -> "WAITFOR DELAY '00:00:00.100'; SELECT 1";
            default -> throw new IllegalArgumentException("No database wait control for " + backend);
        };
        wrap(
                "positive-control", -1, 1, _ -> {
                    try (var connection = getConnection(); var statement = connection.prepareStatement(sql);
                         var result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new IllegalStateException("Missing positive control result");
                        }
                    } catch (SQLException failure) {
                        throw new IllegalStateException(failure);
                    }
                }
        ).accept(index);
    }

    @Override
    public Connection getConnection() throws SQLException {
        BrowseRequest request = current.get();
        if (request == null) {
            return super.getConnection();
        }
        var phase = begin(request, "borrow");
        return DiagnosticConnections.borrow(
                obtainTargetDataSource(),
                connection -> {
                    if (backend.equals("postgres")) {
                        request.backendPid = connection.unwrap(PGConnection.class).getBackendPID();
                        if (!backendPids.contains(request.backendPid)) {
                            throw new IllegalStateException("Unobserved replacement pool connection");
                        }
                    }
                    phase.success = true;
                },
                () -> finish(phase, request),
                connection -> wrapConnection(connection, request)
        );
    }

    private Connection wrapConnection(Connection connection, BrowseRequest request) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (_, method, args) -> {
                    String name = method.getName();
                    boolean timed = name.startsWith("prepare") || Set.of(
                            "commit", "rollback", "close", "setAutoCommit",
                            "setReadOnly", "setTransactionIsolation"
                    ).contains(name);
                    BrowseJdbcPhase event = timed ? begin(
                            request,
                            name.startsWith("prepare") ? "prepare" : name
                    ) : null;
                    try {
                        Object result = invoke(connection, method, args);
                        if (event != null) {
                            event.success = true;
                        }
                        if (result instanceof PreparedStatement statement) {
                            return wrapStatement(statement, request);
                        }
                        return result;
                    } finally {
                        if (event != null) {
                            finish(event, request);
                        }
                    }
                }
        );
    }

    private PreparedStatement wrapStatement(PreparedStatement statement, BrowseRequest request) {
        BrowseJdbcPhase[] consuming = new BrowseJdbcPhase[1];
        return (PreparedStatement) Proxy.newProxyInstance(
                Statement.class.getClassLoader(), new Class<?>[]{PreparedStatement.class},
                (_, method, args) -> {
                    String name = method.getName();
                    if (name.equals("close") && consuming[0] != null) {
                        consuming[0].success = true;
                        finish(consuming[0], request);
                        consuming[0] = null;
                    }
                    boolean execute = name.equals("executeQuery");
                    BrowseJdbcPhase event = execute || name.equals("close") ? begin(
                            request,
                            execute ? "execute" : "statement-close"
                    ) : null;
                    try {
                        Object result = invoke(statement, method, args);
                        if (event != null) {
                            event.success = true;
                        }
                        return result;
                    } finally {
                        if (event != null) {
                            finish(event, request);
                            if (execute && event.success) {
                                consuming[0] = begin(request, "consume");
                            }
                        }
                    }
                }
        );
    }

    private BrowseJdbcPhase begin(BrowseRequest request, String name) {
        var event = new BrowseJdbcPhase();
        event.sequence = request.sequence;
        event.backendPid = request.backendPid;
        event.phase = name;
        if (attribution) {
            event.schemaVersion = 2;
            event.cpuNanos = threads.getCurrentThreadCpuTime();
            event.allocatedBytes = threads.getCurrentThreadAllocatedBytes();
        }
        event.begin();
        return event;
    }

    private void finish(BrowseJdbcPhase event, BrowseRequest request) {
        event.end();
        event.backendPid = request.backendPid;
        if (attribution) {
            event.cpuNanos = threads.getCurrentThreadCpuTime() - event.cpuNanos;
            event.allocatedBytes = threads.getCurrentThreadAllocatedBytes() - event.allocatedBytes;
        }
        emit(event, phaseEvents);
    }

    private void emit(Event event, LongAdder count) {
        try {
            if (event.shouldCommit()) {
                event.commit();
                count.increment();
            }
        } catch (RuntimeException telemetryFailure) {
            telemetryFailures.increment();
        }
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    @Override
    public void close() throws Exception {
        running = false;
        if (observer != null) {
            observer.interrupt();
            observer.join(5_000);
        }
        if (mode.equals("none")) {
            return;
        }
        var summary = new LinkedHashMap<String, Object>();
        summary.put("mode", mode);
        summary.put("backendPids", backendPids);
        summary.put("requestsStarted", sequence.get());
        summary.put("requestEventsEmitted", requestEvents.sum());
        summary.put("phaseEventsEmitted", phaseEvents.sum());
        summary.put("observationEventsEmitted", observationEvents.sum());
        summary.put("telemetryFailures", telemetryFailures.sum());
        summary.put("polls", polls);
        summary.put("pollMeanMs", polls == 0 ? 0 : pollNanos / (polls * 1e6));
        summary.put("pollMaxMs", maxPollNanos / 1e6);
        summary.put("maxPollStartGapMs", maxPollStartGapNanos / 1e6);
        summary.put("observerFailure", observerFailure == null ? null : observerFailure.getClass().getName());
        summary.put("observerAlive", observer != null && observer.isAlive());
        Files.writeString(
                ProgrammaticApiPerformanceScenario.OUTPUT.resolve("diagnostic-summary.json"),
                JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValueAsString(summary)
        );
        if (observerFailure != null || (observer != null && observer.isAlive()) || telemetryFailures.sum() != 0
                || sequence.get() != requestEvents.sum()) {
            throw new IllegalStateException("Diagnostic collection incomplete", observerFailure);
        }
    }
}
