package org.lokrusta.sqlprometheus;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import org.lokrusta.sqlprometheus.rel.WindowBound;
import org.lokrusta.sqlprometheus.schema.PrometheusTable;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrometheusPlanCacheTest {
    @Test
    void repeatedExecuteQueryReusesThePlanAndStillReadsPrometheus() throws Exception {
        Class.forName("org.lokrusta.sqlprometheus.driver.PrometheusDriver");
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = server(queries);
        server.start();
        try {
            String url = url(server) + "?planCacheMaxBytes=1048576";
            String sql = "SELECT operation FROM http_requests_total";
            try (Connection connection = DriverManager.getConnection(url);
                 Statement statement = connection.createStatement()) {
                read(statement, sql);
                read(statement, sql);
                try (Statement other = connection.createStatement();
                     ResultSet first = statement.executeQuery(sql);
                     ResultSet second = other.executeQuery(sql)) {
                    assertTrue(first.next());
                    assertTrue(second.next());
                    assertEquals("Get", first.getString("operation"));
                    assertEquals("Get", second.getString("operation"));
                }
            }
            assertEquals(4, queries.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void prepareStatementUsesTheSameCache() throws Exception {
        Class.forName("org.lokrusta.sqlprometheus.driver.PrometheusDriver");
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = server(queries);
        server.start();
        try {
            String url = url(server) + "?planCacheMaxBytes=1048576";
            String sql = "SELECT operation FROM http_requests_total";
            try (Connection connection = DriverManager.getConnection(url)) {
                try (PreparedStatement prepared = connection.prepareStatement(sql);
                     ResultSet rows = prepared.executeQuery()) {
                    assertTrue(rows.next());
                }
                try (PreparedStatement prepared = connection.prepareStatement(sql);
                     ResultSet rows = prepared.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals("Get", rows.getString("operation"));
                }
            }
            assertEquals(2, queries.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void clockOffsetFollowsTheSuppliedNowAndAbsoluteBoundsDoNot() {
        long now = 1_700_000_000_000L;
        long[] first = PrometheusTable.resolveWindow(null, "now", -299_999L, null, null, null, now);
        long[] second = PrometheusTable.resolveWindow(null, "now", -299_999L, null, null, null, now + 60_000);
        assertEquals(now - 299_999L, first[0]);
        assertEquals(now, first[1]);
        assertEquals(now + 60_000L - 299_999L, second[0]);
        assertEquals(now + 60_000L, second[1]);

        long[] absolute = PrometheusTable.resolveWindow(1_000L, null, null, 5_000L, null, null, now);
        long[] later = PrometheusTable.resolveWindow(1_000L, null, null, 5_000L, null, null, now + 99_999);
        assertEquals(1_000L, absolute[0]);
        assertEquals(5_000L, absolute[1]);
        assertEquals(absolute[0], later[0]);
        assertEquals(absolute[1], later[1]);

        long[] today = PrometheusTable.resolveWindow(null, "today", 0L, null, "now", 0L, now);
        ZoneId zone = ZoneId.systemDefault();
        long startOfDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli();
        assertEquals(startOfDay, today[0]);
        assertEquals(now, today[1]);

        assertEquals(900_000L, PrometheusTable.constantSpanMillis(null, null));
        assertEquals(299_999L, PrometheusTable.constantSpanMillis(WindowBound.clock(WindowBound.NOW, -299_999L), null));
        assertEquals(null, PrometheusTable.constantSpanMillis(WindowBound.absolute(1_000L), null));
        assertEquals(null, PrometheusTable.constantSpanMillis(
                WindowBound.absolute(1_000L), WindowBound.clock(WindowBound.NOW, 0)));
        assertEquals(4_000L, PrometheusTable.constantSpanMillis(
                WindowBound.absolute(1_000L), WindowBound.absolute(5_000L)));
    }

    @Test
    void cachedNowQueryUsesTheClockOfEachExecution() throws Exception {
        Class.forName("org.lokrusta.sqlprometheus.driver.PrometheusDriver");
        List<long[]> windows = new CopyOnWriteArrayList<>();
        HttpServer server = server(new AtomicInteger(), windows);
        server.start();
        try {
            String url = url(server) + "?planCacheMaxBytes=1048576";
            String sql = """
                    SELECT "value" FROM http_requests_total
                    WHERE "timestamp" > NOW() - INTERVAL '5' MINUTE
                    """;
            try (Connection connection = DriverManager.getConnection(url);
                 Statement statement = connection.createStatement()) {
                readValue(statement, sql);
                Thread.sleep(50);
                readValue(statement, sql);
            }
            assertEquals(2, windows.size());
            long first = windows.get(0)[0];
            long second = windows.get(1)[0];
            assertTrue(Math.abs(first - (windows.get(0)[1] - 299_999L)) < 2_000, String.valueOf(first));
            assertTrue(Math.abs(second - (windows.get(1)[1] - 299_999L)) < 2_000, String.valueOf(second));
            assertTrue(first != second, windows.toString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void zeroBytesLeavesPlanningUncachedAndNegativeBytesIsRejected() throws Exception {
        Class.forName("org.lokrusta.sqlprometheus.driver.PrometheusDriver");
        SQLException negative = assertThrows(SQLException.class, () ->
                DriverManager.getConnection("jdbc:prometheus://localhost:9?planCacheMaxBytes=-1"));
        assertTrue(negative.getMessage().contains("planCacheMaxBytes"), negative.getMessage());
        AtomicInteger queries = new AtomicInteger();
        HttpServer server = server(queries);
        server.start();
        try {
            try (Connection connection = DriverManager.getConnection(url(server) + "?planCacheMaxBytes=0");
                 Statement statement = connection.createStatement()) {
                read(statement, "SELECT operation FROM http_requests_total");
                read(statement, "SELECT operation FROM http_requests_total");
            }
            assertEquals(2, queries.get());
        } finally {
            server.stop(0);
        }
    }

    private static void readValue(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
        }
    }

    private static long startMillis(String rawQuery) {
        String decoded = URLDecoder.decode(rawQuery, StandardCharsets.UTF_8);
        int at = decoded.indexOf("start=");
        int end = decoded.indexOf('&', at);
        String seconds = decoded.substring(at + "start=".length(), end < 0 ? decoded.length() : end);
        return Math.round(Double.parseDouble(seconds) * 1000.0);
    }

    private static void read(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            assertEquals("Get", rows.getString("operation"));
        }
    }

    private static String url(HttpServer server) {
        return "jdbc:prometheus://localhost:" + server.getAddress().getPort();
    }

    private static HttpServer server(AtomicInteger queries) throws Exception {
        return server(queries, null);
    }

    private static HttpServer server(AtomicInteger queries, List<long[]> recorded) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/v1/series", exchange -> {
            byte[] body = "{\"status\":\"success\",\"data\":[{\"__name__\":\"http_requests_total\",\"operation\":\"Get\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/v1/query_range", exchange -> {
            queries.incrementAndGet();
            if (recorded != null) {
                long seen = System.currentTimeMillis();
                recorded.add(new long[] {startMillis(exchange.getRequestURI().getRawQuery()), seen});
            }
            long now = System.currentTimeMillis() / 1000 - 60;
            byte[] body = ("{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                    + "{\"metric\":{\"operation\":\"Get\"},\"values\":[[" + now + ",\"1\"]]}]}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        return server;
    }
}
