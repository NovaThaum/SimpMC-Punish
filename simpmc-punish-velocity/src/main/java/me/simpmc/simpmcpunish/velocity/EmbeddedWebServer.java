package me.simpmc.simpmcpunish.velocity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * 基于 JDK {@link HttpServer} 的只读管理面板。
 *
 * <p>不再依赖 Javalin/Jetty/Kotlin，避免污染代理 classpath。面板使用独立的小连接池
 * （见 {@link VelocityPunishmentRepository}），因此不会拖慢登录/切服处的处罚检查。</p>
 *
 * <p>安全策略：</p>
 * <ul>
 *   <li>配置了 {@code web.auth-token} 时，所有 {@code /api/*} 请求必须携带 Bearer 令牌，
 *       使用常量时间比较；</li>
 *   <li>未配置令牌且监听非回环地址时拒绝启动；</li>
 *   <li>每 IP 令牌桶限流，超限返回 429；</li>
 *   <li>静态文件白名单固定为 index.html / app.js / styles.css，路径穿越不可能命中；</li>
 *   <li>所有响应都带 nosniff / DENY / no-referrer / CSP 安全头；静态资源带强 ETag，
 *       支持 304 协商缓存，API 响应不缓存。</li>
 * </ul>
 */
final class EmbeddedWebServer implements AutoCloseable {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String JSON_CONTENT_TYPE = "application/json; charset=utf-8";
    private static final String NO_STORE = "no-store";
    private static final String STATIC_CACHE_CONTROL = "public, max-age=300, must-revalidate";
    private static final long ERROR_LOG_INTERVAL_MS = 10_000L;
    /** Minimum token length accepted when the panel binds a non-loopback address. */
    private static final int MIN_PUBLIC_TOKEN_LENGTH = 16;
    private static final Map<String, String> SECURITY_HEADERS = Map.of(
            "X-Content-Type-Options", "nosniff",
            "X-Frame-Options", "DENY",
            "Referrer-Policy", "no-referrer",
            "Content-Security-Policy",
            "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none'");
    private static final Map<String, String> STATIC_CONTENT_TYPES = Map.of(
            "/index.html", "text/html; charset=utf-8",
            "/app.js", "application/javascript; charset=utf-8",
            "/styles.css", "text/css; charset=utf-8");
    private static final Map<String, String> STATIC_RESOURCES = Map.of(
            "/index.html", "/public/index.html",
            "/app.js", "/public/app.js",
            "/styles.css", "/public/styles.css");

    private final VelocityConfiguration configuration;
    private final PunishmentQueryService queries;
    private final Logger logger;
    private final IpRateLimiter rateLimiter;
    private final VelocityMetrics metrics;
    private final byte[] authTokenBytes;
    private final AtomicLong lastErrorLogAt = new AtomicLong();
    private final AtomicLong suppressedErrors = new AtomicLong();
    private final AtomicLong lastRejectLogAt = new AtomicLong();
    private final AtomicLong suppressedRejects = new AtomicLong();
    private final Map<String, byte[]> staticCache = new ConcurrentHashMap<>();
    private final Map<String, String> staticEtags = new ConcurrentHashMap<>();
    private volatile long startedAt;
    private volatile HttpServer server;
    private volatile ExecutorService executor;
    private volatile int boundPort;
    /** 仅在 start()/close() 的 synchronized 临界区内读写。 */
    private boolean closed;

    EmbeddedWebServer(VelocityConfiguration configuration, PunishmentQueryService queries, Logger logger) {
        this(configuration, queries, logger, new VelocityMetrics());
    }

    EmbeddedWebServer(VelocityConfiguration configuration, PunishmentQueryService queries, Logger logger,
                      VelocityMetrics metrics) {
        this(configuration, queries, logger, new IpRateLimiter(
                configuration.web().rateLimitPerSecond(), configuration.web().rateLimitBurst()), metrics);
    }

    /** 允许测试注入自定义时钟的限流器，避免 429 测试依赖真实时间。 */
    EmbeddedWebServer(VelocityConfiguration configuration, PunishmentQueryService queries, Logger logger,
                      IpRateLimiter rateLimiter) {
        this(configuration, queries, logger, rateLimiter, new VelocityMetrics());
    }

    EmbeddedWebServer(VelocityConfiguration configuration, PunishmentQueryService queries, Logger logger,
                      IpRateLimiter rateLimiter, VelocityMetrics metrics) {
        this.configuration = configuration;
        this.queries = queries;
        this.logger = logger;
        this.rateLimiter = rateLimiter;
        this.metrics = metrics == null ? new VelocityMetrics() : metrics;
        VelocityConfiguration.WebOptions web = configuration.web();
        this.authTokenBytes = web.authToken().isEmpty() ? null : web.authToken().getBytes(StandardCharsets.UTF_8);
    }

    synchronized void start() throws IOException {
        if (this.closed) {
            throw new IllegalStateException("管理面板已关闭");
        }
        if (this.server != null) {
            throw new IllegalStateException("管理面板已启动");
        }
        VelocityConfiguration.WebOptions web = this.configuration.web();
        if (!web.authRequired() && !web.loopbackOnly()) {
            throw new IllegalStateException("web.host=" + web.host()
                    + " 不是回环地址，但未配置 web.auth-token，已拒绝启动管理面板；请配置令牌或改为 127.0.0.1");
        }
        if (!web.loopbackOnly() && web.authToken().length() < MIN_PUBLIC_TOKEN_LENGTH) {
            throw new IllegalStateException("web.auth-token 至少需要 " + MIN_PUBLIC_TOKEN_LENGTH
                    + " 个字符才能绑定非回环地址，请使用随机长令牌");
        }
        if (!web.loopbackOnly()) {
            this.logger.warn("管理面板监听在非回环地址 {}:{}，且使用明文 HTTP；请务必通过 TLS 反向代理访问，"
                    + "并仅在内网暴露该端口。", web.host(), web.port());
        }
        HttpServer httpServer = HttpServer.create(new InetSocketAddress(web.host(), web.port()), 0);
        // 有界队列 + CallerRunsPolicy：请求堆积时由 HttpServer 的分发线程直接执行，
        // 避免无界队列在被打满时无限占用内存；核心线程允许超时回收，空闲面板不占线程。
        ThreadPoolExecutor workers = new ThreadPoolExecutor(
                web.workerThreads(), web.workerThreads(), 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(256),
                runnable -> {
                    Thread thread = new Thread(runnable, "SimpMC-Punish-Velocity-Web");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());
        workers.allowCoreThreadTimeOut(true);
        this.startedAt = System.currentTimeMillis();
        try {
            httpServer.setExecutor(workers);
            httpServer.createContext("/", this::handle);
            httpServer.start();
        } catch (RuntimeException error) {
            workers.shutdownNow();
            try {
                httpServer.stop(0);
            } catch (RuntimeException ignored) {
                // 服务器尚未真正启动时 stop 可能抛出，忽略即可。
            }
            throw error;
        }
        this.executor = workers;
        this.server = httpServer;
        this.boundPort = httpServer.getAddress().getPort();
    }

    /** 启动后实际绑定的端口（配置为 0 时由系统分配）。 */
    int port() {
        return this.boundPort;
    }

    @Override
    public synchronized void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;
        HttpServer current = this.server;
        this.server = null;
        if (current != null) {
            current.stop(0);
        }
        ExecutorService currentExecutor = this.executor;
        this.executor = null;
        if (currentExecutor != null) {
            currentExecutor.shutdownNow();
            try {
                if (!currentExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    this.logger.warn("管理面板线程池未在 5 秒内结束");
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void handle(HttpExchange exchange) {
        try {
            dispatch(exchange);
        } catch (SQLException error) {
            logFailure(exchange, error);
            sendSafely(exchange, 500, errorBody("读取数据库失败。"));
        } catch (Exception error) {
            logFailure(exchange, error);
            sendSafely(exchange, 500, errorBody("服务暂时不可用。"));
        } finally {
            exchange.close();
        }
    }

    private void dispatch(HttpExchange exchange) throws IOException, SQLException {
        String path = requestPath(exchange);
        if (path.startsWith("/api/")) {
            dispatchApi(exchange, path);
            return;
        }
        dispatchStatic(exchange, path);
    }

    private void dispatchApi(HttpExchange exchange, String path) throws IOException, SQLException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, errorBody("仅支持 GET 请求。"));
            return;
        }
        if (!this.rateLimiter.tryAcquire(clientKey(exchange))) {
            logRejected("限流", exchange);
            sendJson(exchange, 429, errorBody("请求过于频繁，请稍后再试。"));
            return;
        }
        if (!authorized(exchange)) {
            logRejected("鉴权失败", exchange);
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
            sendJson(exchange, 401, errorBody("需要访问令牌，请提供 web.auth-token 配置的令牌。"));
            return;
        }
        switch (path) {
            case "/api/config" -> sendJson(exchange, 200, configPayload());
            case "/api/health" -> sendHealth(exchange);
            case "/api/stats" -> sendJson(exchange, 200, this.queries.stats());
            case "/api/metrics" -> sendMetrics(exchange);
            case "/api/punishments/recent" -> sendRecent(exchange);
            case "/api/punishments/search" -> sendSearch(exchange);
            case "/api/export" -> sendExport(exchange);
            default -> sendJson(exchange, 404, errorBody("请求的接口不存在。"));
        }
    }

    /** GET /api/metrics：Prometheus 文本格式，需要与其它 API 相同的令牌。 */
    private void sendMetrics(HttpExchange exchange) throws IOException {
        sendText(exchange, 200, VelocityMetrics.PROMETHEUS_CONTENT_TYPE, this.metrics.render().getBytes(StandardCharsets.UTF_8));
    }

    /** GET /api/punishments/recent?limit=&beforeId= */
    private void sendRecent(HttpExchange exchange) throws IOException, SQLException {
        Map<String, String> parameters = queryParameters(exchange);
        PunishmentQueryFilter filter;
        try {
            filter = PunishmentQueryFilter.parse(parameters, PunishmentQueryFilter.DEFAULT_RECENT_LIMIT);
        } catch (IllegalArgumentException error) {
            sendJson(exchange, 400, errorBody(error.getMessage()));
            return;
        }
        sendJson(exchange, 200, Map.of("punishments",
                this.queries.recent(filter.limit(), filter.beforeId())));
    }

    /**
     * GET /api/punishments/search?query=&ip=&limit=&beforeId=&status=&type=
     *
     * <p>旧的 {@code query} / {@code ip} / {@code limit} 参数保持兼容；新增状态与类型过滤。</p>
     */
    private void sendSearch(HttpExchange exchange) throws IOException, SQLException {
        Map<String, String> parameters = queryParameters(exchange);
        PunishmentQueryFilter filter;
        try {
            filter = PunishmentQueryFilter.parse(parameters, PunishmentQueryFilter.DEFAULT_SEARCH_LIMIT);
        } catch (IllegalArgumentException error) {
            sendJson(exchange, 400, errorBody(error.getMessage()));
            return;
        }
        if (!filter.hasCriteria()) {
            sendJson(exchange, 400, errorBody("请输入玩家名、UUID 或 IP，或选择状态/类型筛选。"));
            return;
        }
        sendJson(exchange, 200, Map.of("punishments", this.queries.query(filter)));
    }

    /**
     * GET /api/export?format=csv&status=&type=&query=&ip=
     *
     * <p>流式输出 CSV，最多 {@value PunishmentQueryFilter#MAX_EXPORT_ROWS} 行；
     * 需要与其它 API 相同的令牌与限流。</p>
     */
    private void sendExport(HttpExchange exchange) throws IOException, SQLException {
        Map<String, String> parameters = queryParameters(exchange);
        String format = parameters.getOrDefault("format", "csv");
        if (format != null && !format.isBlank() && !"csv".equalsIgnoreCase(format.trim())) {
            sendJson(exchange, 400, errorBody("format 仅支持 csv。"));
            return;
        }
        PunishmentQueryFilter filter;
        try {
            filter = PunishmentQueryFilter.parse(parameters, PunishmentQueryFilter.MAX_EXPORT_ROWS);
        } catch (IllegalArgumentException error) {
            sendJson(exchange, 400, errorBody(error.getMessage()));
            return;
        }
        List<VelocityPunishmentRecord> records = this.queries.export(filter, PunishmentQueryFilter.MAX_EXPORT_ROWS);
        applySecurityHeaders(exchange);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", CsvExport.CONTENT_TYPE);
        headers.set("Cache-Control", NO_STORE);
        headers.set("Content-Disposition", "attachment; filename=\"" + CsvExport.fileName(Instant.now().getEpochSecond()) + "\"");
        exchange.sendResponseHeaders(200, 0);
        // 在写出响应体之前计数：否则客户端可能在增量落地前就发起下一个请求（/api/metrics 会读到旧值）。
        this.metrics.webRequest(200);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write((CsvExport.header() + "\r\n").getBytes(StandardCharsets.UTF_8));
            for (VelocityPunishmentRecord record : records) {
                output.write((CsvExport.row(record) + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            output.flush();
        }
    }

    private void dispatchStatic(HttpExchange exchange, String path) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())
                && !"HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, errorBody("仅支持 GET 请求。"));
            return;
        }
        String resourcePath = "/".equals(path) ? "/index.html" : path;
        String contentType = STATIC_CONTENT_TYPES.get(resourcePath);
        if (contentType == null) {
            sendJson(exchange, 404, errorBody("请求的资源不存在。"));
            return;
        }
        byte[] content = staticContent(resourcePath);
        if (content == null) {
            sendJson(exchange, 404, errorBody("请求的资源不存在。"));
            return;
        }
        boolean noStore = "/index.html".equals(resourcePath);
        String etag = noStore ? null : staticEtag(resourcePath, content);
        applySecurityHeaders(exchange);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        if (noStore) {
            headers.set("Cache-Control", NO_STORE);
        } else {
            headers.set("Cache-Control", STATIC_CACHE_CONTROL);
            headers.set("ETag", etag);
        }
        if (etag != null && ifNoneMatch(exchange, etag)) {
            this.metrics.webRequest(304);
            exchange.sendResponseHeaders(304, -1);
            return;
        }
        if ("HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
            this.metrics.webRequest(200);
            exchange.sendResponseHeaders(200, -1);
            return;
        }
        this.metrics.webRequest(200);
        exchange.sendResponseHeaders(200, content.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(content);
        }
    }

    private byte[] staticContent(String resourcePath) throws IOException {
        byte[] content = this.staticCache.get(resourcePath);
        if (content != null) {
            return content;
        }
        try (InputStream input = EmbeddedWebServer.class.getResourceAsStream(STATIC_RESOURCES.get(resourcePath))) {
            if (input == null) {
                return null;
            }
            content = input.readAllBytes();
        }
        this.staticCache.putIfAbsent(resourcePath, content);
        return content;
    }

    /** 强 ETag：资源字节的 SHA-256（十六进制）并加引号。 */
    private String staticEtag(String resourcePath, byte[] content) {
        String cached = this.staticEtags.get(resourcePath);
        if (cached != null) {
            return cached;
        }
        String etag;
        try {
            etag = '"' + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)) + '"';
        } catch (NoSuchAlgorithmException error) {
            // 所有 JRE 都提供 SHA-256；退化为长度+哈希码，仍然可用。
            etag = '"' + Integer.toHexString(java.util.Arrays.hashCode(content)) + '-' + content.length + '"';
        }
        this.staticEtags.putIfAbsent(resourcePath, etag);
        return etag;
    }

    private static boolean ifNoneMatch(HttpExchange exchange, String etag) {
        List<String> values = exchange.getRequestHeaders().get("If-None-Match");
        if (values == null) {
            return false;
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String candidate : value.split(",")) {
                String trimmed = candidate.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if ("*".equals(trimmed)) {
                    return true;
                }
                if (trimmed.startsWith("W/")) {
                    trimmed = trimmed.substring(2).trim();
                }
                if (trimmed.equals(etag)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void sendHealth(HttpExchange exchange) throws IOException {
        String degradation = this.queries.degradationReason();
        boolean healthy = degradation == null;
        String message = degradation;
        if (healthy) {
            try {
                healthy = this.queries.ping();
                if (!healthy) {
                    message = "数据库连接不可用";
                }
            } catch (SQLException error) {
                logFailure(exchange, error);
                healthy = false;
                message = "数据库连接失败";
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", healthy);
        payload.put("database", this.queries.databaseLabel());
        payload.put("degraded", !healthy);
        if (!healthy) {
            payload.put("message", message == null ? "服务暂时不可用" : message);
        }
        sendJson(exchange, healthy ? 200 : 503, payload);
    }

    private Map<String, Object> configPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", this.configuration.webServerName());
        payload.put("database", this.queries.databaseLabel());
        payload.put("startedAt", this.startedAt);
        payload.put("authRequired", this.authTokenBytes != null);
        return payload;
    }

    private boolean authorized(HttpExchange exchange) {
        if (this.authTokenBytes == null) {
            return true;
        }
        String provided = bearerToken(exchange);
        if (provided == null) {
            provided = exchange.getRequestHeaders().getFirst("X-SimpMC-Token");
        }
        if (provided == null) {
            return false;
        }
        return MessageDigest.isEqual(this.authTokenBytes, provided.getBytes(StandardCharsets.UTF_8));
    }

    private static String bearerToken(HttpExchange exchange) {
        java.util.List<String> headers = exchange.getRequestHeaders().get("Authorization");
        if (headers == null || headers.size() != 1) {
            return null;
        }
        String header = headers.getFirst();
        if (header == null) {
            return null;
        }
        String trimmed = header.trim();
        int space = trimmed.indexOf(' ');
        if (space != 6 || !trimmed.regionMatches(true, 0, "Bearer", 0, 6)) {
            return null;
        }
        String token = trimmed.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private static String clientKey(HttpExchange exchange) {
        InetSocketAddress remote = exchange.getRemoteAddress();
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        return PunishmentRecord.normalizeIp(remote.getAddress().getHostAddress());
    }

    private static String requestPath(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        return path == null || path.isEmpty() ? "/" : path;
    }

    private static Map<String, String> queryParameters(HttpExchange exchange) {
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int separator = pair.indexOf('=');
            String key = separator < 0 ? pair : pair.substring(0, separator);
            String value = separator < 0 ? "" : pair.substring(separator + 1);
            try {
                parameters.putIfAbsent(URLDecoder.decode(key, StandardCharsets.UTF_8),
                        URLDecoder.decode(value, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
                // 非法百分号编码的参数直接忽略，不影响其他参数。
            }
        }
        return parameters;
    }

    private void logFailure(HttpExchange exchange, Exception error) {
        long now = System.currentTimeMillis();
        long last = this.lastErrorLogAt.get();
        if (now - last < ERROR_LOG_INTERVAL_MS || !this.lastErrorLogAt.compareAndSet(last, now)) {
            this.suppressedErrors.incrementAndGet();
            return;
        }
        long suppressed = this.suppressedErrors.getAndSet(0);
        this.logger.error("管理面板处理 {} {} 失败（近 10 秒内已抑制 {} 条同类日志）: {}",
                exchange.getRequestMethod(), requestPath(exchange), suppressed, error.toString(), error);
    }

    /** Rate-limited telemetry for rejected requests (401/429), so brute force is visible. */
    private void logRejected(String reason, HttpExchange exchange) {
        long now = System.currentTimeMillis();
        long last = this.lastRejectLogAt.get();
        if (now - last < ERROR_LOG_INTERVAL_MS || !this.lastRejectLogAt.compareAndSet(last, now)) {
            this.suppressedRejects.incrementAndGet();
            return;
        }
        long suppressed = this.suppressedRejects.getAndSet(0L);
        this.logger.warn("管理面板拒绝请求（{}）：客户端 {} 访问 {}，近 10 秒内另有 {} 次被抑制。",
                reason, clientKey(exchange), requestPath(exchange), suppressed);
    }

    private void sendSafely(HttpExchange exchange, int status, Object payload) {
        try {
            if (exchange.getResponseCode() == -1) {
                sendJson(exchange, status, payload);
            }
        } catch (IOException ignored) {
            // 客户端已断开或响应已写出，无需继续处理。
        }
    }

    private void sendJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] body = GSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        applySecurityHeaders(exchange);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", JSON_CONTENT_TYPE);
        headers.set("Cache-Control", NO_STORE);
        this.metrics.webRequest(status);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private void sendText(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        applySecurityHeaders(exchange);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        headers.set("Cache-Control", NO_STORE);
        this.metrics.webRequest(status);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private static void applySecurityHeaders(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        SECURITY_HEADERS.forEach(headers::set);
    }

    private static Map<String, Object> errorBody(String message) {
        return Map.of("error", true, "message", message);
    }
}