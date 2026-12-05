/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import javax.sql.DataSource;

import com.sun.management.ThreadMXBean;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import tools.jackson.databind.json.JsonMapper;
import io.mohs.engine.NodeStore;
import io.mohs.engine.SubmissionStore;
import io.mohs.engine.TriggerFirer;
import io.mohs.engine.WorkQueue;

/**
 * Test-only, opt-in attribution. No SQL rewrite, per-row tracing or production hooks.
 */
final class DashboardAttribution extends DelegatingDataSource implements AutoCloseable {
    @Name("io.mohs.benchmark.HttpAttribution")
    @Category("Mohs benchmark")
    @StackTrace(false)
    public static final class Span extends Event {
        public long id;
        public long parentId;
        public String requestId = "";
        public String kind;
        public String detail = "";
        public String executionId = "";
        public long scheduledEpochNanos;
        public long horizonEpochNanos;
        public long databaseEpochNanos;
        public int backendPid;
        public int count = -1;
        public boolean success;
        public long cpuNanos;
        public long allocatedBytes;
    }

    @Name("io.mohs.benchmark.HttpPostgresObservation")
    @Category("Mohs benchmark")
    @StackTrace(false)
    public static final class Observation extends Event {
        public long poll;
        public int backendPid;
        public String state;
        public String waitType;
        public String waitEvent;
    }

    private final boolean enabled = Boolean.getBoolean("mohs.http.attribution");
    private final String backend;
    private final Path output;
    private final ThreadLocal<Span> scope = new ThreadLocal<>();
    private final AtomicLong ids = new AtomicLong();
    private final LongAdder emitted = new LongAdder();
    private final LongAdder observations = new LongAdder();
    private final Set<Integer> pids = ConcurrentHashMap.newKeySet();
    private final ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private volatile boolean observing;
    private volatile Throwable observerFailure;
    private Thread observer;
    private long polls, maxPollGapNanos, maxPollDurationNanos;

    DashboardAttribution(DataSource source, String backend, Path output) throws IOException {
        super(source);
        this.backend = backend;
        this.output = output;
        if (!enabled) {
            return;
        }
        var recordings = FlightRecorder.getFlightRecorder().getRecordings();
        if (recordings.size() != 1) {
            throw new IllegalStateException("Exactly one recording required");
        }
        var recording = recordings.getFirst();
        recording.enable(Span.class).withThreshold(Duration.ZERO).withoutStackTrace();
        recording.enable(Observation.class).withThreshold(Duration.ZERO).withoutStackTrace();
        recording.enable("jdk.SocketRead").withThreshold(Duration.ofMillis(1)).withStackTrace();
        recording.enable("jdk.ThreadPark").withThreshold(Duration.ofMillis(1)).withStackTrace();
        if (!threads.isThreadCpuTimeEnabled() || !threads.isThreadAllocatedMemoryEnabled()) {
            throw new IllegalStateException("CPU and allocation counters required");
        }
        write("attribution-settings.json", recording.getSettings());
    }

    BeanPostProcessor ports() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (!enabled) {
                    return bean;
                }
                if (name.equals("mohsClock") && bean instanceof Clock clock) {
                    return clock(clock);
                }
                Class<?>[] interfaces = switch (name) {
                    case "mohsSubmissionStore" -> new Class<?>[]{SubmissionStore.class, TriggerFirer.class};
                    case "mohsWorkQueue" -> new Class<?>[]{WorkQueue.class};
                    case "mohsNodeStore" -> new Class<?>[]{NodeStore.class};
                    default -> null;
                };
                if (interfaces == null) {
                    return bean;
                }
                return Proxy.newProxyInstance(
                        bean.getClass().getClassLoader(), interfaces, (_, method, args) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                return invoke(bean, method, args);
                            }
                            Span previous = scope.get();
                            Span event = begin("port", name + "." + method.getName(), 0);
                            if (args != null) {
                                for (Object argument : args) {
                                    if (argument instanceof Instant at) {
                                        event.horizonEpochNanos = nanos(at);
                                    }
                                }
                            }
                            Object[] actual = args;
                            if (method.getName().equals("accept")) {
                                var execution = (SubmissionStore.NewExecution) ((List<?>) args[0]).getFirst();
                                event.executionId = execution.executionId().value();
                                event.scheduledEpochNanos = nanos(execution.scheduledAt());
                                Runnable callback = (Runnable) args[2];
                                actual = args.clone();
                                actual[2] = (Runnable) () -> {
                                    Span durable = begin("durable-callback", "publish-and-signal", 0);
                                    durable.executionId = event.executionId;
                                    durable.scheduledEpochNanos = event.scheduledEpochNanos;
                                    try {
                                        callback.run();
                                        durable.success = true;
                                    } finally {
                                        finish(durable);
                                    }
                                };
                            }
                            scope.set(event);
                            try {
                                Object result = invoke(bean, method, actual);
                                event.success = true;
                                if (result instanceof Collection<?> collection) {
                                    event.count = collection.size();
                                    if (!collection.isEmpty() && collection.iterator().next() instanceof WorkQueue.ClaimedWork claim) {
                                        event.executionId = claim.executionId().value();
                                    }
                                } else if (result instanceof Boolean found) {
                                    event.count = found ? 1 : 0;
                                }
                                return result;
                            } finally {
                                finish(event);
                                if (previous == null) {
                                    scope.remove();
                                } else {
                                    scope.set(previous);
                                }
                            }
                        }
                );
            }
        };
    }

    private Clock clock(Clock delegate) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return delegate.getZone();
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return clock(delegate.withZone(zone));
            }

            @Override
            public Instant instant() {
                Span event = begin("clock", "instant", 0);
                try {
                    Instant at = delegate.instant();
                    event.horizonEpochNanos = nanos(at);
                    event.success = true;
                    return at;
                } finally {
                    finish(event);
                }
            }
        };
    }

    Filter filter() {
        return (request, response, chain) -> {
            String requestId = ((HttpServletRequest) request).getHeader("X-Mohs-Lab-Request");
            if (!enabled || requestId == null) {
                chain.doFilter(request, response);
                return;
            }
            if (requestId.length() > 160 || scope.get() != null) {
                throw new IllegalStateException("Invalid lab request scope");
            }
            Span event = begin("http", ((HttpServletRequest) request).getRequestURI(), 0);
            event.requestId = requestId;
            scope.set(event);
            try {
                chain.doFilter(request, response);
                event.count = ((HttpServletResponse) response).getStatus();
                event.success = event.count < 400;
            } finally {
                finish(event);
                scope.remove();
            }
        };
    }

    @Override
    public Connection getConnection() throws SQLException {
        if (!enabled) {
            return super.getConnection();
        }
        Span borrow = begin("jdbc", "borrow", 0);
        return DiagnosticConnections.borrow(
                obtainTargetDataSource(),
                connection -> {
                    if (backend.equals("postgres")) {
                        borrow.backendPid = connection.unwrap(PGConnection.class).getBackendPID();
                        pids.add(borrow.backendPid);
                    }
                    borrow.success = true;
                },
                () -> finish(borrow),
                connection -> wrapConnection(connection, borrow.backendPid)
        );
    }

    private Connection wrapConnection(Connection connection, int pid) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (_, method, args) -> {
                    String name = method.getName();
                    Span event = Set.of("commit", "rollback", "setAutoCommit", "close").contains(name) ? begin(
                            "jdbc",
                            name,
                            pid
                    ) : null;
                    try {
                        Object result = invoke(connection, method, args);
                        if (event != null) {
                            event.success = true;
                        }
                        if (result instanceof Statement statement) {
                            return statement(
                                    statement,
                                    args != null && args.length > 0 ? String.valueOf(args[0]) : "",
                                    pid
                            );
                        }
                        return result;
                    } finally {
                        if (event != null) {
                            finish(event);
                        }
                    }
                }
        );
    }

    private Object statement(Statement statement, String sql, int pid) {
        String normalized = sql.replaceAll("\\s+", " ").strip();
        Class<?> api = statement instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
        Span[] consuming = new Span[1];
        long[] horizon = new long[1];
        boolean databaseClock = normalized.contains("mohs_clock_now()") || normalized.contains("clock_timestamp()");
        return Proxy.newProxyInstance(
                Statement.class.getClassLoader(), new Class<?>[]{api}, (_, method, args) -> {
                    String name = method.getName();
                    if (name.startsWith("set") && args != null && args.length > 1) {
                        if (args[1] instanceof Timestamp at) {
                            horizon[0] = nanos(at.toInstant());
                        }
                        if (args[1] instanceof LocalDateTime at) {
                            horizon[0] = nanos(at.toInstant(ZoneOffset.UTC));
                        }
                        if (args[1] instanceof OffsetDateTime at) {
                            horizon[0] = nanos(at.toInstant());
                        }
                    }
                    if (name.equals("close") && consuming[0] != null) {
                        consuming[0].success = true;
                        finish(consuming[0]);
                        consuming[0] = null;
                    }
                    Span event = name.startsWith("execute") ? begin("sql", normalized, pid) : null;
                    if (event != null) {
                        event.horizonEpochNanos = horizon[0];
                    }
                    try {
                        Object result = invoke(statement, method, args);
                        if (event != null) {
                            event.success = true;
                        }
                        if (result instanceof ResultSet rows && databaseClock) {
                            return Proxy.newProxyInstance(
                                    ResultSet.class.getClassLoader(),
                                    new Class<?>[]{ResultSet.class}, (_, read, values) -> {
                                        Object value = invoke(rows, read, values);
                                        if (value instanceof OffsetDateTime at && consuming[0] != null) {
                                            consuming[0].databaseEpochNanos = nanos(at.toInstant());
                                        }
                                        return value;
                                    }
                            );
                        }
                        return result;
                    } finally {
                        if (event != null) {
                            finish(event);
                            if (name.equals("executeQuery") && event.success) {
                                consuming[0] = begin("consume", normalized, pid);
                            }
                        }
                    }
                }
        );
    }

    void startObserver(DataSource raw) throws Exception {
        if (!enabled || !backend.equals("postgres")) {
            return;
        }
        var held = new ArrayList<Connection>();
        try {
            for (int i = 0; i < 8; i++) {
                held.add(getConnection());
            }
        } finally {
            for (var connection : held) {
                connection.close();
            }
        }
        Set<Integer> expected = Set.copyOf(pids);
        CountDownLatch ready = new CountDownLatch(1);
        observing = true;
        observer = Thread.ofPlatform().daemon().name("http-postgres-observer").start(() -> {
            try (Connection connection = raw.getConnection(); var query = connection.prepareStatement(
                    "SELECT pid, state, wait_event_type, wait_event FROM pg_stat_activity WHERE pid IN ("
                            + String.join(",", expected.stream().map(String::valueOf).toList()) + ")")) {
                query.setQueryTimeout(2);
                long last = 0;
                while (observing) {
                    long start = System.nanoTime();
                    if (last != 0) {
                        maxPollGapNanos = Math.max(maxPollGapNanos, start - last);
                    }
                    last = start;
                    var batch = new ArrayList<Observation>();
                    for (int i = 0; i < expected.size(); i++) {
                        var event = new Observation();
                        event.begin();
                        batch.add(event);
                    }
                    int count = 0;
                    try (var rows = query.executeQuery()) {
                        while (rows.next()) {
                            var event = batch.get(count++);
                            event.poll = polls;
                            event.backendPid = rows.getInt(1);
                            event.state = rows.getString(2);
                            event.waitType = rows.getString(3);
                            event.waitEvent = rows.getString(4);
                        }
                    }
                    if (count != expected.size()) {
                        throw new IllegalStateException("Pool backend missing");
                    }
                    for (var event : batch) {
                        event.end();
                        event.commit();
                        observations.increment();
                    }
                    polls++;
                    maxPollDurationNanos = Math.max(maxPollDurationNanos, System.nanoTime() - start);
                    ready.countDown();
                    Thread.sleep(10);
                }
            } catch (InterruptedException stop) {
                if (observing) {
                    observerFailure = stop;
                }
            } catch (Throwable failure) {
                observerFailure = failure;
            } finally {
                ready.countDown();
            }
        });
        if (!ready.await(5, TimeUnit.SECONDS) || observerFailure != null) {
            throw new IllegalStateException("Observer failed", observerFailure);
        }
        Span control = begin("positive-control", "pg_sleep(0.1)", 0);
        scope.set(control);
        try (var connection = getConnection(); var statement = connection.prepareStatement("SELECT pg_sleep(0.1)"); var rows = statement.executeQuery()) {
            if (!rows.next()) {
                throw new IllegalStateException("Missing control row");
            }
            control.success = true;
        } finally {
            finish(control);
            scope.remove();
        }
    }

    private Span begin(String kind, String detail, int pid) {
        Span event = new Span();
        event.id = ids.incrementAndGet();
        event.kind = kind;
        event.detail = detail;
        event.backendPid = pid;
        Span parent = scope.get();
        if (parent != null) {
            event.parentId = parent.id;
            event.requestId = parent.requestId;
            event.executionId = parent.executionId;
        }
        event.cpuNanos = threads.getCurrentThreadCpuTime();
        event.allocatedBytes = threads.getCurrentThreadAllocatedBytes();
        event.begin();
        return event;
    }

    private void finish(Span event) {
        event.end();
        event.cpuNanos = threads.getCurrentThreadCpuTime() - event.cpuNanos;
        event.allocatedBytes = threads.getCurrentThreadAllocatedBytes() - event.allocatedBytes;
        if (!event.shouldCommit()) {
            throw new IllegalStateException("Attribution event disabled");
        }
        event.commit();
        emitted.increment();
    }

    private static long nanos(Instant at) {
        return at.getEpochSecond() * 1_000_000_000L + at.getNano();
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    private void write(String name, Object value) throws IOException {
        Files.writeString(output.resolve(name), JsonMapper.builder().build().writeValueAsString(value));
    }

    @Override
    public void close() throws Exception {
        if (!enabled) {
            return;
        }
        observing = false;
        if (observer != null) {
            observer.interrupt();
            observer.join(5000);
        }
        var summary = new LinkedHashMap<String, Object>();
        summary.put("started", ids.get());
        summary.put("emitted", emitted.sum());
        summary.put("backendPids", pids);
        summary.put("polls", polls);
        summary.put("observations", observations.sum());
        summary.put("maxPollGapMs", maxPollGapNanos / 1e6);
        summary.put("maxPollDurationMs", maxPollDurationNanos / 1e6);
        summary.put("observerFailure", observerFailure == null ? null : observerFailure.toString());
        write("attribution-summary.json", summary);
        if (ids.get() != emitted.sum() || observerFailure != null || observer != null && observer.isAlive()) {
            throw new IllegalStateException("Incomplete attribution", observerFailure);
        }
    }
}
