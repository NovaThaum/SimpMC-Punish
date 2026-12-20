package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class EmbeddedWebServerTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(EmbeddedWebServerTest.class);
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private static final String TOKEN = "s3cret";

    @TempDir
    Path dataDirectory;

    private EmbeddedWebServer server;
    private StubQueryService queries;

    @AfterEach
    void tearDown() {
        if (this.server != null) {
            this.server.close();
        }
    }

    @Test
    void apiRequiresTokenWhenConfiguredWhileStaticFilesStayPublic() throws Exception {
        start(TOKEN);

        assertEquals(401, get("/api/stats", Map.of()).statusCode());
        assertEquals(200, get("/index.html", Map.of()).statusCode());
        assertEquals(404, get("/app.js/../config.yml", Map.of()).statusCode());

        HttpResponse<String> authorized = get("/api/config", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(200, authorized.statusCode());
        JsonObject payload = json(authorized);
        assertEquals("SimpMC-Punish 管理面板", payload.get("name").getAsString());
        assertEquals("MySQL", payload.get("database").getAsString());
        assertTrue(payload.get("authRequired").getAsBoolean());
        assertTrue(payload.get("startedAt").getAsLong() > 0L);
    }

    @Test
    void tokenIsOnlyAcceptedThroughHeaders() throws Exception {
        start(TOKEN);

        assertEquals(200, get("/api/health", Map.of("X-SimpMC-Token", TOKEN)).statusCode());
        // 令牌不允许走 URL，避免进入反向代理访问日志与浏览器历史。
        assertEquals(401, get("/api/health?token=" + TOKEN, Map.of()).statusCode());
        assertEquals(401, get("/api/health", Map.of("Authorization", "Bearer wrong")).statusCode());
        // 令牌比较必须区分长度/内容
        assertEquals(401, get("/api/health", Map.of("X-SimpMC-Token", TOKEN + "x")).statusCode());
    }

    @Test
    void securityHeadersAreAppliedToApiAndStaticResponses() throws Exception {
        start(TOKEN);

        HttpResponse<String> api = get("/api/config", Map.of("Authorization", "Bearer " + TOKEN));
        HttpResponse<String> notFound = get("/does-not-exist", Map.of());
        HttpResponse<String> staticFile = get("/styles.css", Map.of());

        for (HttpResponse<String> response : List.of(api, notFound, staticFile)) {
            assertEquals("nosniff", header(response, "X-Content-Type-Options"));
            assertEquals("DENY", header(response, "X-Frame-Options"));
            assertEquals("no-referrer", header(response, "Referrer-Policy"));
            assertTrue(header(response, "Content-Security-Policy").contains("default-src 'self'"));
        }
        assertEquals("no-store", header(api, "Cache-Control"));
        assertEquals(404, notFound.statusCode());
        assertEquals("text/css; charset=utf-8", header(staticFile, "Content-Type"));
    }

    @Test
    void pathTraversalNeverServesApplicationFiles() throws Exception {
        start(TOKEN);

        List<String> attempts = List.of(
                "/%2e%2e/%2e%2e/config.yml",
                "/%2e%2e/%2e%2e/../pom.xml",
                "/public/../config.yml",
                "/app.js/../../config.yml",
                "/..%5c..%5cconfig.yml");
        for (String attempt : attempts) {
            HttpResponse<String> response = get(attempt, Map.of("Authorization", "Bearer " + TOKEN));
            assertEquals(404, response.statusCode(), () -> "路径穿越未被拒绝: " + attempt);
            assertFalse(response.body().contains("<project"), "路径穿越泄露了文件内容: " + attempt);
        }
    }

    @Test
    void unknownApiAndWrongMethodsReturnJsonErrors() throws Exception {
        start(TOKEN);

        HttpResponse<String> unknown = get("/api/nope", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(404, unknown.statusCode());
        assertTrue(json(unknown).get("error").getAsBoolean());

        HttpResponse<String> post = post("/api/stats", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(405, post.statusCode());
        assertTrue(json(post).get("error").getAsBoolean());
    }

    @Test
    void healthChecksTheDatabaseAndReportsDegradedState() throws Exception {
        start(TOKEN);

        HttpResponse<String> healthy = get("/api/health", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(200, healthy.statusCode());
        assertTrue(json(healthy).get("ok").getAsBoolean());
        assertFalse(json(healthy).get("degraded").getAsBoolean());

        this.queries.pingOk = false;
        HttpResponse<String> failing = get("/api/health", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(503, failing.statusCode());
        assertFalse(json(failing).get("ok").getAsBoolean());
        assertTrue(json(failing).get("degraded").getAsBoolean());
        assertFalse(failing.body().contains("SQLException"));

        this.queries.pingOk = true;
        this.queries.degradation = "处罚表结构校验失败";
        HttpResponse<String> degraded = get("/api/health", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(503, degraded.statusCode());
        assertEquals("处罚表结构校验失败", json(degraded).get("message").getAsString());
    }

    @Test
    void searchValidatesQueryAndSupportsExplicitIpMode() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        assertEquals(400, get("/api/punishments/search", Map.of("Authorization", authorization)).statusCode());
        assertEquals(400, get("/api/punishments/search?query=" + "a".repeat(65),
                Map.of("Authorization", authorization)).statusCode());
        assertEquals(200, get("/api/punishments/search?query=Steve", Map.of("Authorization", authorization)).statusCode());
        assertEquals("Steve", this.queries.lastSearch.get());

        assertEquals(200, get("/api/punishments/search?ip=192.0.2.10",
                Map.of("Authorization", authorization)).statusCode());
        assertEquals("192.0.2.10", this.queries.lastIp.get());
    }

    @Test
    void startedAtIsCapturedOncePerStart() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        long first = json(get("/api/config", Map.of("Authorization", authorization))).get("startedAt").getAsLong();
        long second = json(get("/api/config", Map.of("Authorization", authorization))).get("startedAt").getAsLong();

        assertEquals(first, second);
    }

    @Test
    void rateLimitReturns429WithInjectedClock() throws Exception {
        AtomicLong clock = new AtomicLong();
        IpRateLimiter limiter = new IpRateLimiter(20, 1, clock::get);
        start(TOKEN, "127.0.0.1", limiter);
        String authorization = "Bearer " + TOKEN;

        assertEquals(200, get("/api/config", Map.of("Authorization", authorization)).statusCode());
        assertEquals(429, get("/api/config", Map.of("Authorization", authorization)).statusCode());

        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(200, get("/api/config", Map.of("Authorization", authorization)).statusCode());
    }

    @Test
    void tokenIsOptionalOnLoopback() throws Exception {
        start("");

        assertEquals(200, get("/api/health", Map.of()).statusCode());
    }

    @Test
    void refusesToStartOnPublicHostWithoutToken() throws Exception {
        VelocityConfiguration configuration = configuration("", "0.0.0.0");
        EmbeddedWebServer refusing = new EmbeddedWebServer(configuration, this.queries, LOGGER);

        IllegalStateException error = assertThrows(IllegalStateException.class, refusing::start);

        assertTrue(error.getMessage().contains("web.auth-token"));
        refusing.close();
    }

    @Test
    void refusesWeakTokenOnPublicHost() throws Exception {
        VelocityConfiguration configuration = configuration("short", "0.0.0.0");
        EmbeddedWebServer refusing = new EmbeddedWebServer(configuration, this.queries, LOGGER);

        IllegalStateException error = assertThrows(IllegalStateException.class, refusing::start);

        assertTrue(error.getMessage().contains("16"));
        refusing.close();
    }

    @Test
    void metricsRequiresTokenAndRendersPrometheusText() throws Exception {
        start(TOKEN);

        assertEquals(401, get("/api/metrics", Map.of()).statusCode());

        HttpResponse<String> response = get("/api/metrics", Map.of("Authorization", "Bearer " + TOKEN));
        assertEquals(200, response.statusCode());
        assertEquals(VelocityMetrics.PROMETHEUS_CONTENT_TYPE, header(response, "Content-Type"));
        String body = response.body();
        assertTrue(body.contains("# TYPE simpmc_logins_checked_total counter"));
        assertTrue(body.contains("simpmc_logins_checked_total 0\n"));
        assertTrue(body.contains("simpmc_logins_denied_total 0\n"));
        assertTrue(body.contains("simpmc_db_errors_total 0\n"));
        assertTrue(body.contains("simpmc_snapshot_size 0\n"));
        assertTrue(body.contains("simpmc_snapshot_refresh_seconds{quantile=\"last\"} 0.000000\n"));
        assertTrue(body.contains("simpmc_web_requests_total{status=\"401\"} 1\n"));
        assertTrue(body.contains("simpmc_web_requests_total{status=\"200\"} 0\n"));
    }

    @Test
    void metricsCountsRejectedRequests() throws Exception {
        start(TOKEN);
        String wrongToken = "Bearer nope";

        assertEquals(401, get("/api/stats", Map.of("Authorization", wrongToken)).statusCode());
        assertEquals(401, get("/api/metrics", Map.of("Authorization", wrongToken)).statusCode());

        String body = get("/api/metrics", Map.of("Authorization", "Bearer " + TOKEN)).body();

        assertTrue(body.contains("simpmc_web_requests_total{status=\"401\"} 2\n"), body);
    }

    @Test
    void recentSupportsKeysetPagination() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        assertEquals(200, get("/api/punishments/recent?limit=2&beforeId=50",
                Map.of("Authorization", authorization)).statusCode());
        assertEquals(2, this.queries.lastRecentLimit.get());
        assertEquals(50L, this.queries.lastRecentBeforeId.get());

        assertEquals(200, get("/api/punishments/recent", Map.of("Authorization", authorization)).statusCode());
        assertEquals(PunishmentQueryFilter.DEFAULT_RECENT_LIMIT, this.queries.lastRecentLimit.get());
        assertEquals(0L, this.queries.lastRecentBeforeId.get());
    }

    @Test
    void recentRejectsInvalidPaginationParameters() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        for (String query : List.of("limit=0", "limit=101", "limit=abc", "beforeId=0", "beforeId=-1", "beforeId=abc")) {
            HttpResponse<String> response = get("/api/punishments/recent?" + query,
                    Map.of("Authorization", authorization));
            assertEquals(400, response.statusCode(), () -> "应拒绝参数: " + query);
            assertTrue(json(response).get("error").getAsBoolean());
        }
    }

    @Test
    void searchForwardsStatusAndTypeFilters() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        HttpResponse<String> response = get(
                "/api/punishments/search?query=Steve&status=active&type=BAN,TEMPBAN&beforeId=100&limit=5",
                Map.of("Authorization", authorization));

        assertEquals(200, response.statusCode());
        PunishmentQueryFilter filter = this.queries.lastQuery.get();
        assertNotNull(filter);
        assertEquals("Steve", filter.query());
        assertEquals(PunishmentQueryFilter.Status.ACTIVE, filter.status());
        assertEquals(Set.of(PunishmentKind.BAN, PunishmentKind.TEMPBAN), filter.types());
        assertEquals(100L, filter.beforeId());
        assertEquals(5, filter.limit());

        // 只按状态筛选（没有关键字）也应可用。
        assertEquals(200, get("/api/punishments/search?status=removed",
                Map.of("Authorization", authorization)).statusCode());
        assertEquals(PunishmentQueryFilter.Status.REMOVED, this.queries.lastQuery.get().status());
    }

    @Test
    void searchRejectsInvalidFiltersWithChineseMessage() throws Exception {
        start(TOKEN);
        String authorization = "Bearer " + TOKEN;

        List<String> invalidQueries = List.of(
                "query=Steve&status=deleted",
                "query=Steve&type=NOT_A_TYPE",
                "query=Steve&limit=0",
                "query=Steve&beforeId=0");
        for (String query : invalidQueries) {
            HttpResponse<String> response = get("/api/punishments/search?" + query,
                    Map.of("Authorization", authorization));
            assertEquals(400, response.statusCode(), () -> "应拒绝参数: " + query);
            String message = json(response).get("message").getAsString();
            assertTrue(message.chars().anyMatch(character -> Character.UnicodeScript.of(character)
                            == Character.UnicodeScript.HAN), () -> "错误信息应为中文: " + message);
        }
    }

    @Test
    void exportRequiresTokenAndStreamsCsv() throws Exception {
        start(TOKEN);
        this.queries.exportRecords = List.of(
                record(2, "Alex", "spam, and \"eggs\""),
                record(1, "Steve", "cheating"));

        assertEquals(401, get("/api/export?format=csv", Map.of()).statusCode());

        HttpResponse<String> response = get("/api/export?format=csv&status=active&type=BAN",
                Map.of("Authorization", "Bearer " + TOKEN));

        assertEquals(200, response.statusCode());
        assertEquals("text/csv; charset=utf-8", header(response, "Content-Type"));
        assertTrue(header(response, "Content-Disposition").startsWith("attachment; filename=\"punishments-"));
        assertTrue(header(response, "Content-Disposition").endsWith(".csv\""));
        assertTrue(response.body().startsWith(CsvExport.BOM + "id,target_uuid,target_name"));
        assertTrue(response.body().contains("\"spam, and \"\"eggs\"\"\""));
        assertTrue(response.body().contains("cheating"));
        assertTrue(response.body().contains("\r\n"));

        PunishmentQueryFilter filter = this.queries.lastExport.get();
        assertNotNull(filter);
        assertEquals(PunishmentQueryFilter.Status.ACTIVE, filter.status());
        assertEquals(Set.of(PunishmentKind.BAN), filter.types());
        assertEquals(PunishmentQueryFilter.MAX_EXPORT_ROWS, this.queries.lastExportMaxRows.get());
    }

    @Test
    void exportRejectsUnknownFormat() throws Exception {
        start(TOKEN);

        assertEquals(400, get("/api/export?format=xml",
                Map.of("Authorization", "Bearer " + TOKEN)).statusCode());
        assertEquals(200, get("/api/export",
                Map.of("Authorization", "Bearer " + TOKEN)).statusCode());
    }

    @Test
    void staticAssetsUseEtagAndSupportNotModified() throws Exception {
        start(TOKEN);

        HttpResponse<String> first = get("/app.js", Map.of());
        assertEquals(200, first.statusCode());
        assertEquals("public, max-age=300, must-revalidate", header(first, "Cache-Control"));
        String etag = header(first, "ETag");
        assertTrue(etag.startsWith("\"") && etag.endsWith("\""), "ETag 必须是强校验值: " + etag);

        HttpResponse<String> notModified = get("/app.js", Map.of("If-None-Match", etag));
        assertEquals(304, notModified.statusCode());
        assertEquals(etag, header(notModified, "ETag"));
        assertTrue(notModified.body().isEmpty());

        HttpResponse<String> mismatch = get("/app.js", Map.of("If-None-Match", "\"stale\""));
        assertEquals(200, mismatch.statusCode());

        HttpResponse<String> styles = get("/styles.css", Map.of());
        assertTrue(styles.statusCode() == 200);
        assertTrue(header(styles, "ETag").length() > 2);
    }

    @Test
    void indexHtmlStaysNoStoreAndHasNoEtag() throws Exception {
        start(TOKEN);

        HttpResponse<String> index = get("/index.html", Map.of());

        assertEquals(200, index.statusCode());
        assertEquals("no-store", header(index, "Cache-Control"));
        assertTrue(header(index, "ETag").isEmpty());
    }

    @Test
    void headRequestsAreSupportedForStaticAssets() throws Exception {
        start(TOKEN);

        HttpResponse<String> head = head("/app.js", Map.of());

        assertEquals(200, head.statusCode());
        assertTrue(head.body().isEmpty());
        assertTrue(header(head, "ETag").length() > 2);
    }

    private void start(String token) throws Exception {
        start(token, "127.0.0.1");
    }

    private void start(String token, String host) throws Exception {
        VelocityConfiguration configuration = configuration(token, host);
        EmbeddedWebServer started = new EmbeddedWebServer(configuration, this.queries, LOGGER);
        started.start();
        this.server = started;
    }

    private void start(String token, String host, IpRateLimiter limiter) throws Exception {
        VelocityConfiguration configuration = configuration(token, host);
        EmbeddedWebServer started = new EmbeddedWebServer(configuration, this.queries, LOGGER, limiter);
        started.start();
        this.server = started;
    }

    private VelocityConfiguration configuration(String token, String host) throws Exception {
        String yaml = """
                web:
                  enabled: true
                  host: "%s"
                  port: 0
                  auth-token: "%s"
                  threads: 2
                  rate-limit:
                    requests-per-second: 100
                    burst: 200
                """.formatted(host, token);
        Files.writeString(this.dataDirectory.resolve("config.yml"), yaml, StandardCharsets.UTF_8);
        this.queries = new StubQueryService();
        return VelocityConfiguration.load(this.dataDirectory, LOGGER);
    }

    private HttpResponse<String> get(String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                .timeout(Duration.ofSeconds(10))
                .GET();
        headers.forEach(builder::header);
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> head(String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                .timeout(Duration.ofSeconds(10))
                .method("HEAD", HttpRequest.BodyPublishers.noBody());
        headers.forEach(builder::header);
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString("ignored"));
        headers.forEach(builder::header);
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String base() {
        return "http://127.0.0.1:" + this.server.port();
    }

    private static JsonObject json(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static String header(HttpResponse<String> response, String name) {
        return response.headers().firstValue(name).orElse("");
    }

    private static final class StubQueryService implements PunishmentQueryService {
        private volatile boolean pingOk = true;
        private volatile String degradation;
        private volatile List<VelocityPunishmentRecord> records = List.of(sampleRecord());
        private volatile List<VelocityPunishmentRecord> exportRecords = List.of(sampleRecord());
        private final AtomicReference<String> lastSearch = new AtomicReference<>();
        private final AtomicReference<String> lastIp = new AtomicReference<>();
        private final AtomicReference<PunishmentQueryFilter> lastQuery = new AtomicReference<>();
        private final AtomicReference<PunishmentQueryFilter> lastExport = new AtomicReference<>();
        private final AtomicInteger lastExportMaxRows = new AtomicInteger(-1);
        private final AtomicInteger lastRecentLimit = new AtomicInteger(-1);
        private final AtomicLong lastRecentBeforeId = new AtomicLong(-1L);

        @Override
        public List<VelocityPunishmentRecord> recent(int limit) {
            return this.records;
        }

        @Override
        public List<VelocityPunishmentRecord> recent(int limit, long beforeId) {
            this.lastRecentLimit.set(limit);
            this.lastRecentBeforeId.set(beforeId);
            return this.records;
        }

        @Override
        public List<VelocityPunishmentRecord> search(String query, int limit) {
            this.lastSearch.set(query);
            return this.records;
        }

        @Override
        public List<VelocityPunishmentRecord> searchByIp(String ip, int limit) {
            this.lastIp.set(ip);
            return this.records;
        }

        @Override
        public List<VelocityPunishmentRecord> query(PunishmentQueryFilter filter) {
            this.lastQuery.set(filter);
            if (filter.ip() != null) {
                this.lastIp.set(filter.ip());
            }
            if (filter.query() != null) {
                this.lastSearch.set(filter.query());
            }
            return this.records;
        }

        @Override
        public List<VelocityPunishmentRecord> export(PunishmentQueryFilter filter, int maxRows) {
            this.lastExport.set(filter);
            this.lastExportMaxRows.set(maxRows);
            return this.exportRecords;
        }

        @Override
        public Map<String, Object> stats() {
            return Map.of("total", 1L, "active", 1L, "bans", 1L, "mutes", 0L,
                    "warnings", 0L, "kicks", 0L, "latestAt", 1_700_000_000_000L);
        }

        @Override
        public boolean ping() throws SQLException {
            if (!this.pingOk) {
                throw new SQLException("connection refused");
            }
            return true;
        }

        @Override
        public String databaseLabel() {
            return "MySQL";
        }

        @Override
        public String degradationReason() {
            return this.degradation;
        }
    }

    private static VelocityPunishmentRecord sampleRecord() {
        return record(1, "Steve", "spam");
    }

    private static VelocityPunishmentRecord record(int id, String name, String reason) {
        return new VelocityPunishmentRecord(id, "00000000-0000-0000-0000-000000000001", name,
                null, null, "Admin", "BAN", "永久封禁", reason, 1_700_000_000_000L, null,
                true, false, null, null, null);
    }
}