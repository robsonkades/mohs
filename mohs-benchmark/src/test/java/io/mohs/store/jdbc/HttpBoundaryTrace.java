/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import jdk.jfr.Event;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.util.ServerInfo;
import org.apache.catalina.valves.ValveBase;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.net.NioEndpoint;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Opt-in laboratory collector; never included in a production artifact.
 */
public final class HttpBoundaryTrace {
    private static final String ATTRIBUTE = HttpBoundaryTrace.class.getName();
    private static final AtomicReference<HttpBoundaryTrace> STARTUP = new AtomicReference<>();
    private final int limit;
    private final AtomicLong attempted = new AtomicLong();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong missingDispatch = new AtomicLong();
    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private final ConcurrentLinkedQueue<Object> events = new ConcurrentLinkedQueue<>();
    private final ThreadLocal<Dispatch> current = new ThreadLocal<>();
    private final Endpoint endpoint = new Endpoint();

    @Name("io.mohs.benchmark.HttpBoundary")
    @StackTrace(false)
    public static final class Marker extends Event {
        public String requestId;
        public long monotonicNanos;
    }

    record Accepted(String kind, long id, String atNanos, int localPort, int remotePort) {
    }

    record Executed(String kind, long id, String enqueuedNanos, String startedNanos,
                    String endedNanos, long threadId, List<String> requestIds) {
    }

    record RequestEvent(String kind, String requestId, String route, String connectionId,
                        int localPort, int remotePort, long dispatchId, long threadId,
                        String enqueuedNanos, String startedNanos, String valveEnteredNanos,
                        String filterEnteredNanos, String filterExitedNanos, String valveExitedNanos, int status) {
    }

    static final class Dispatch {
        final long id, enqueued;
        long started;
        final List<String> requests = new ArrayList<>();

        Dispatch(long id, long enqueued) {
            this.id = id;
            this.enqueued = enqueued;
        }
    }

    static final class RequestState {
        long filterEntered, filterExited;
    }

    HttpBoundaryTrace() {
        this(200_000);
    }

    HttpBoundaryTrace(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("positive event bound required");
        }
        this.limit = limit;
        for (var recording : FlightRecorder.getFlightRecorder().getRecordings()) {
            recording.enable(Marker.class).withThreshold(Duration.ZERO).withoutStackTrace();
        }
    }

    static AutoCloseable installForStartup(HttpBoundaryTrace trace) {
        if (trace == null) {
            return () -> {
            };
        }
        if (!STARTUP.compareAndSet(null, trace)) {
            throw new IllegalStateException("Only one laboratory server startup at a time");
        }
        return () -> STARTUP.compareAndSet(trace, null);
    }

    /**
     * Constructed by Boot only when the explicit laboratory protocol is selected.
     */
    public static final class Protocol extends Http11NioProtocol {
        public Protocol() {
            super(takeEndpoint());
        }

        private static NioEndpoint takeEndpoint() {
            HttpBoundaryTrace trace = STARTUP.getAndSet(null);
            if (trace == null) {
                throw new IllegalStateException("Missing laboratory collector");
            }
            return trace.endpoint;
        }
    }

    NioEndpoint endpoint() {
        return endpoint;
    }

    List<Object> events() {
        return List.copyOf(events);
    }

    long dropped() {
        return Math.max(0, attempted.get() - limit);
    }

    long missingDispatch() {
        return missingDispatch.get();
    }

    long submitted() {
        return submitted.get();
    }

    private void add(Object event) {
        if (attempted.incrementAndGet() <= limit) {
            events.add(event);
        }
    }

    private final class Endpoint extends NioEndpoint {
        private Executor delegate, decorated;

        @Override
        protected SocketChannel serverSocketAccept() throws Exception {
            SocketChannel socket = super.serverSocketAccept();
            long accepted = System.nanoTime();
            add(new Accepted(
                    "accept", sequence.incrementAndGet(), Long.toString(accepted),
                    ((InetSocketAddress) socket.getLocalAddress()).getPort(),
                    ((InetSocketAddress) socket.getRemoteAddress()).getPort()
            ));
            return socket;
        }

        // AbstractEndpoint retains its original private executor for metrics, resizing and shutdown.
        // Only dispatch through getExecutor() is decorated; no replacement pool or queue is created.
        @Override
        public synchronized Executor getExecutor() {
            Executor original = super.getExecutor();
            if (original == null) {
                return null;
            }
            if (original != delegate) {
                delegate = original;
                decorated = command -> {
                    Dispatch dispatch = new Dispatch(sequence.incrementAndGet(), System.nanoTime());
                    submitted.incrementAndGet();
                    try {
                        original.execute(() -> {
                            dispatch.started = System.nanoTime();
                            Dispatch previous = current.get();
                            current.set(dispatch);
                            try {
                                command.run();
                            } finally {
                                long ended = System.nanoTime();
                                if (previous == null) {
                                    current.remove();
                                } else {
                                    current.set(previous);
                                }
                                add(new Executed(
                                        "dispatch", dispatch.id, Long.toString(dispatch.enqueued),
                                        Long.toString(dispatch.started), Long.toString(ended),
                                        Thread.currentThread().threadId(), List.copyOf(dispatch.requests)
                                ));
                                completed.incrementAndGet();
                            }
                        });
                    } catch (RejectedExecutionException failure) {
                        rejected.incrementAndGet();
                        throw failure;
                    }
                };
            }
            return decorated;
        }
    }

    ValveBase valve() {
        return new ValveBase(true) {
            @Override
            public void invoke(Request request, Response response) throws IOException, ServletException {
                long entered = System.nanoTime();
                if (request.getRequestURI().equals("/_mohs-lab/clock")) {
                    response.setContentType("application/json");
                    response.getWriter().write("{\"receiveNanos\":\"" + entered + "\",\"sendNanos\":\"" + System.nanoTime() + "\"}");
                    return;
                }
                String id = request.getHeader("X-Mohs-Lab-Request");
                if (id == null) {
                    getNext().invoke(request, response);
                    return;
                }
                if (id.length() > 160) {
                    throw new ServletException("Invalid laboratory request ID");
                }
                Dispatch dispatch = current.get();
                if (dispatch == null) {
                    missingDispatch.incrementAndGet();
                } else {
                    dispatch.requests.add(id);
                }
                RequestState state = new RequestState();
                request.setAttribute(ATTRIBUTE, state);
                String route = request.getRequestURI(), connection = request.getServletConnection().getConnectionId();
                int local = request.getLocalPort(), remote = request.getRemotePort();
                try {
                    getNext().invoke(request, response);
                } finally {
                    long exited = System.nanoTime();
                    add(new RequestEvent(
                            "request",
                            id,
                            route,
                            connection,
                            local,
                            remote,
                            dispatch == null ? 0 : dispatch.id,
                            Thread.currentThread().threadId(),
                            Long.toString(dispatch == null ? 0 : dispatch.enqueued),
                            Long.toString(dispatch == null ? 0 : dispatch.started),
                            Long.toString(entered),
                            Long.toString(state.filterEntered),
                            Long.toString(state.filterExited),
                            Long.toString(exited),
                            response.getStatus()
                    ));
                    Marker marker = new Marker();
                    if (marker.isEnabled()) {
                        marker.requestId = id;
                        marker.monotonicNanos = System.nanoTime();
                        marker.commit();
                    }
                }
            }
        };
    }

    Filter filter(Filter delegate) {
        return (request, response, chain) -> {
            Object value = request.getAttribute(ATTRIBUTE);
            if (!(value instanceof RequestState state)) {
                delegate.doFilter(request, response, chain);
                return;
            }
            state.filterEntered = System.nanoTime();
            try {
                delegate.doFilter(request, response, chain);
            } finally {
                state.filterExited = System.nanoTime();
            }
        };
    }

    void write(Path directory) throws IOException {
        var json = JsonMapper.builder().build();
        Files.writeString(directory.resolve("http-boundary-events.json"), json.writeValueAsString(events()));
        Files.writeString(
                directory.resolve("http-boundary-summary.json"), json.writeValueAsString(Map.of(
                        "attempted",
                        attempted.get(),
                        "retained",
                        events.size(),
                        "dropped",
                        dropped(),
                        "missingDispatch",
                        missingDispatch.get(),
                        "limit",
                        limit,
                        "clock",
                        "System.nanoTime",
                        "tomcatVersion",
                        ServerInfo.getServerNumber(),
                        "dispatchSubmitted",
                        submitted.get(),
                        "dispatchCompleted",
                        completed.get(),
                        "dispatchRejected",
                        rejected.get()
                ))
        );
    }
}
