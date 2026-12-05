/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.store.jdbc;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class HttpBoundaryTraceTest {
    @TempDir
    Path directory;

    @Test
    void correlatesNewAndReusedConnectionsAndClosesOriginalExecutor() throws Exception {
        var trace = new HttpBoundaryTrace();
        try (var server = new Server(trace, directory); var client = client()) {
            assertThat(send(client, server, "one", "/plain").statusCode()).isEqualTo(200);
            assertThat(send(client, server, "two", "/plain").statusCode()).isEqualTo(200);
            try (var separate = client()) {
                assertThat(send(separate, server, "three", "/plain").statusCode()).isEqualTo(200);
            }
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(requests(trace)).hasSize(3));
            var rows = requests(trace);
            assertThat(rows.get(0).remotePort()).isEqualTo(rows.get(1).remotePort());
            assertThat(rows.get(0).connectionId()).isEqualTo(rows.get(1).connectionId());
            assertThat(rows.get(2).connectionId()).isNotEqualTo(rows.get(0).connectionId());
            for (var row : rows) {
                assertOrdered(row);
                assertThat(trace.events().stream().filter(HttpBoundaryTrace.Accepted.class::isInstance)
                        .map(HttpBoundaryTrace.Accepted.class::cast).anyMatch(accept -> accept.localPort() == row.localPort()
                                && accept.remotePort() == row.remotePort() && Long.parseLong(accept.atNanos()) <= Long.parseLong(
                                row.enqueuedNanos()))).isTrue();
                var dispatches = trace.events().stream().filter(HttpBoundaryTrace.Executed.class::isInstance)
                        .map(HttpBoundaryTrace.Executed.class::cast).filter(dispatch -> dispatch.id() == row.dispatchId())
                        .toList();
                assertThat(dispatches).hasSize(1);
                assertThat(dispatches.getFirst().requestIds()).contains(row.requestId());
            }
        }
        assertThat(trace.endpoint().getExecutor()).isNull();
        assertThat(trace.missingDispatch()).isZero();
        assertThat(trace.dropped()).isZero();
    }

    @Test
    void separatesHeldExecutorQueueFromHeldServlet() throws Exception {
        var trace = new HttpBoundaryTrace();
        var workerHeld = new CountDownLatch(1);
        var releaseWorker = new CountDownLatch(1);
        try (var server = new Server(trace, directory); var client = client()) {
            long before = trace.submitted();
            trace.endpoint().getExecutor().execute(() -> {
                workerHeld.countDown();
                try {
                    if (!releaseWorker.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("control not released");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(workerHeld.await(5, TimeUnit.SECONDS)).isTrue();
            var queued = client.sendAsync(request(server, "queued", "/plain"), HttpResponse.BodyHandlers.ofString());
            await().atMost(Duration.ofSeconds(5)).until(() -> trace.submitted() >= before + 2);
            assertThat(queued.isDone()).isFalse();
            Thread.sleep(60);
            long releasedWorker = System.nanoTime();
            releaseWorker.countDown();
            assertThat(queued.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            var held = client.sendAsync(request(server, "held", "/hold"), HttpResponse.BodyHandlers.ofString());
            assertThat(server.handlerEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(held.isDone()).isFalse();
            Thread.sleep(60);
            long releasedHandler = System.nanoTime();
            server.releaseHandler.countDown();
            assertThat(held.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(requests(trace)).hasSize(2));
            var queueRow = requests(trace).stream().filter(row -> row.requestId().equals("queued")).findFirst().orElseThrow();
            var heldRow = requests(trace).stream().filter(row -> row.requestId().equals("held")).findFirst().orElseThrow();
            assertOrdered(queueRow);
            assertOrdered(heldRow);
            assertThat(Long.parseLong(queueRow.startedNanos()) - Long.parseLong(queueRow.enqueuedNanos())).isGreaterThanOrEqualTo(
                    50_000_000);
            assertThat(Long.parseLong(queueRow.filterEnteredNanos())).isGreaterThanOrEqualTo(releasedWorker);
            assertThat(Long.parseLong(heldRow.filterExitedNanos()) - Long.parseLong(heldRow.filterEnteredNanos())).isGreaterThanOrEqualTo(
                    50_000_000);
            assertThat(Long.parseLong(heldRow.filterEnteredNanos())).isLessThan(releasedHandler);
            assertThat(Long.parseLong(heldRow.filterExitedNanos())).isGreaterThanOrEqualTo(releasedHandler);
        } finally {
            releaseWorker.countDown();
        }
        assertThat(trace.endpoint().getExecutor()).isNull();
    }

    @Test
    void reportsBoundedBufferLossInsteadOfClaimingCompleteCollection() throws Exception {
        var trace = new HttpBoundaryTrace(1);
        try (var server = new Server(trace, directory); var client = client()) {
            assertThat(send(client, server, "bounded", "/plain").statusCode()).isEqualTo(200);
        }
        assertThat(trace.events()).hasSize(1);
        assertThat(trace.dropped()).isPositive();
        assertThat(trace.endpoint().getExecutor()).isNull();
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private static HttpRequest request(Server server, String id, String route) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port + route))
                .header("X-Mohs-Lab-Request", id).timeout(Duration.ofSeconds(10)).build();
    }

    private static HttpResponse<String> send(HttpClient client,
            Server server,
            String id,
            String route) throws Exception {
        return client.send(request(server, id, route), HttpResponse.BodyHandlers.ofString());
    }

    private static List<HttpBoundaryTrace.RequestEvent> requests(HttpBoundaryTrace trace) {
        return trace.events().stream().filter(HttpBoundaryTrace.RequestEvent.class::isInstance).map(HttpBoundaryTrace.RequestEvent.class::cast).toList();
    }

    private static void assertOrdered(HttpBoundaryTrace.RequestEvent row) {
        long[] times = {Long.parseLong(row.enqueuedNanos()), Long.parseLong(row.startedNanos()), Long.parseLong(row.valveEnteredNanos()),
                Long.parseLong(row.filterEnteredNanos()), Long.parseLong(row.filterExitedNanos()), Long.parseLong(row.valveExitedNanos())};
        assertThat(times[0]).isNotZero();
        assertThat(times).isSorted();
        assertThat(row.dispatchId()).isPositive();
    }

    private static final class Server implements AutoCloseable {
        private final Tomcat tomcat = new Tomcat();
        final CountDownLatch handlerEntered = new CountDownLatch(1), releaseHandler = new CountDownLatch(1);
        final int port;

        Server(HttpBoundaryTrace trace, Path base) throws Exception {
            tomcat.setBaseDir(base.toString());
            var connector = new Connector(new Http11NioProtocol(trace.endpoint()));
            connector.setPort(0);
            connector.setProperty("address", "127.0.0.1");
            connector.setProperty("maxThreads", "1");
            connector.setProperty("minSpareThreads", "1");
            tomcat.setConnector(connector);
            var context = tomcat.addContext("", base.toString());
            tomcat.getEngine().getPipeline().addValve(trace.valve());
            Tomcat.addServlet(
                    context, "probe", new HttpServlet() {
                        @Override
                        protected void doGet(HttpServletRequest request,
                                HttpServletResponse response) throws IOException {
                            if (request.getRequestURI().equals("/hold")) {
                                handlerEntered.countDown();
                                try {
                                    if (!releaseHandler.await(10, TimeUnit.SECONDS)) {
                                        throw new IllegalStateException("handler control not released");
                                    }
                                } catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IOException(interrupted);
                                }
                            }
                            response.setContentType("application/json");
                            response.getWriter().write("{\"ok\":true}");
                        }
                    }
            );
            context.addServletMappingDecoded("/*", "probe");
            var filter = new FilterDef();
            filter.setFilterName("boundary");
            filter.setFilter(trace.filter((request, response, chain) -> chain.doFilter(request, response)));
            context.addFilterDef(filter);
            var mapping = new FilterMap();
            mapping.setFilterName("boundary");
            mapping.addURLPattern("/*");
            context.addFilterMap(mapping);
            tomcat.start();
            port = connector.getLocalPort();
        }

        @Override
        public void close() throws Exception {
            releaseHandler.countDown();
            try {
                tomcat.stop();
            } finally {
                tomcat.destroy();
            }
        }
    }
}
