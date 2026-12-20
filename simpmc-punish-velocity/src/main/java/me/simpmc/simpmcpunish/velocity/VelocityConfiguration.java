package me.simpmc.simpmcpunish.velocity;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Velocity 模块配置。所有键都对应 {@code config.yml} 中的同一路径。
 *
 * @param databaseProperties 合并了安全默认值后的 MySQL 驱动属性
 * @param auditColorMode     控制台审计颜色的原始模式（auto/always/never）
 * @param coloredAuditLogs   {@code auditColorMode} 结合当前终端环境解析后的结果
 * @param web                管理面板配置
 */
public record VelocityConfiguration(
        String databaseHost,
        int databasePort,
        String databaseName,
        String databaseEngine,
        String databaseUsername,
        String databasePassword,
        int databasePoolSize,
        long databaseConnectionTimeoutMs,
        int databaseQueryTimeoutSeconds,
        long syncIntervalMs,
        boolean disconnectBackendKicks,
        boolean denyLoginOnDatabaseError,
        boolean logBackendKicks,
        boolean logDeniedLoginAttempts,
        boolean logPunishmentActions,
        AuditColorMode auditColorMode,
        boolean coloredAuditLogs,
        long deniedLoginRateLimitSeconds,
        long databaseErrorRateLimitSeconds,
        int maxReasonLength,
        Map<String, String> databaseProperties,
        WebOptions web) {

    public static final String DEFAULT_WEB_NAME = "SimpMC-Punish 管理面板";
    public static final int DEFAULT_SYNC_INTERVAL_MS = 2000;
    public static final int MIN_SYNC_INTERVAL_MS = 500;

    /**
     * 代码实际读取的全部配置键（点分路径）。用于两件事：
     * <ul>
     *   <li>对用户 config.yml 里拼错的键输出一次 WARN；</li>
     *   <li>测试断言内置 config.yml 覆盖了所有键。</li>
     * </ul>
     * {@code database.properties} 的子键由 MySQL 驱动定义，不在此集合内。
     */
    public static final Set<String> KNOWN_KEYS = Set.of(
            "database.host",
            "database.port",
            "database.database",
            "database.engine",
            "database.username",
            "database.password",
            "database.pool-size",
            "database.connection-timeout-ms",
            "database.query-timeout-seconds",
            "database.properties",
            "web.enabled",
            "web.host",
            "web.port",
            "web.name",
            "web.auth-token",
            "web.threads",
            "web.rate-limit",
            "web.rate-limit.requests-per-second",
            "web.rate-limit.burst",
            "sync.interval-ms",
            "behavior.disconnect-backend-kicks",
            "behavior.deny-login-on-database-error",
            "logging.backend-kicks",
            "logging.denied-login-attempts",
            "logging.punishment-actions",
            "logging.colored-audit",
            "logging.denied-login-rate-limit-seconds",
            "logging.database-error-rate-limit-seconds",
            "logging.max-reason-length");

    /** 控制台审计配色的三态：auto 由终端环境决定。 */
    public enum AuditColorMode {
        AUTO,
        ALWAYS,
        NEVER
    }

    public VelocityConfiguration {
        if (databaseHost == null || databaseHost.isBlank()) {
            databaseHost = "localhost";
        }
        if (databaseName == null || databaseName.isBlank()) {
            databaseName = "simpmc_punish";
        }
        if (databaseEngine == null || databaseEngine.isBlank()) {
            databaseEngine = "mysql";
        }
        databaseUsername = databaseUsername == null ? "" : databaseUsername;
        databasePassword = databasePassword == null ? "" : databasePassword;
        databaseProperties = databaseProperties == null ? Map.of() : Map.copyOf(databaseProperties);
        auditColorMode = auditColorMode == null ? AuditColorMode.AUTO : auditColorMode;
        web = web == null ? WebOptions.defaults() : web;
    }

    public static VelocityConfiguration load(Path dataDirectory, Logger logger) throws IOException {
        Files.createDirectories(dataDirectory);
        Path file = dataDirectory.resolve("config.yml");
        if (!Files.exists(file)) {
            try (InputStream input = VelocityConfiguration.class.getResourceAsStream("/config.yml")) {
                if (input == null) {
                    throw new IOException("缺少内置 config.yml");
                }
                Files.copy(input, file);
            }
        }
        Map<String, Object> root = loadYaml(file);
        warnAboutUnknownKeys(root, logger);
        Map<String, Object> database = map(root, "database");
        Map<String, Object> sync = map(root, "sync");
        Map<String, Object> behavior = map(root, "behavior");
        Map<String, Object> logging = map(root, "logging");
        Map<String, Object> web = map(root, "web");

        Map<String, String> databaseProperties = defaultDatabaseProperties();
        map(database, "properties").forEach((key, value) -> databaseProperties.put(key, String.valueOf(value)));

        AuditColorMode colorMode = parseAuditColorMode(logging.get("colored-audit"));
        boolean coloredAudit = resolveAuditColor(colorMode, consoleAttached(),
                System.getenv("NO_COLOR"), System.getenv("TERM"));

        VelocityConfiguration result = new VelocityConfiguration(
                string(database, "host", "localhost"),
                integer(database, "port", 3306),
                string(database, "database", "simpmc_punish"),
                string(database, "engine", "mysql"),
                string(database, "username", ""),
                string(database, "password", ""),
                Math.max(1, integer(database, "pool-size", 4)),
                Math.max(1000L, number(database, "connection-timeout-ms", 5000L)),
                Math.max(1, integer(database, "query-timeout-seconds", 3)),
                Math.max(MIN_SYNC_INTERVAL_MS, number(sync, "interval-ms", DEFAULT_SYNC_INTERVAL_MS)),
                bool(behavior, "disconnect-backend-kicks", true),
                bool(behavior, "deny-login-on-database-error", false),
                bool(logging, "backend-kicks", true),
                bool(logging, "denied-login-attempts", false),
                bool(logging, "punishment-actions", true),
                colorMode,
                coloredAudit,
                Math.max(1L, number(logging, "denied-login-rate-limit-seconds", 30L)),
                Math.max(1L, number(logging, "database-error-rate-limit-seconds", 30L)),
                Math.max(40, integer(logging, "max-reason-length", 240)),
                databaseProperties,
                loadWeb(web));
        warnAboutUnsafeCredentials(result, logger);
        logger.info("已加载 Velocity 配置，数据库: {}:{}/{}，同步周期: {}ms，面板: {}",
                result.databaseHost, result.databasePort, result.databaseName, result.syncIntervalMs,
                result.web().enabled() ? result.web().host() + ":" + result.web().port() : "已禁用");
        return result;
    }

    public String jdbcUrl() {
        return "jdbc:mysql://" + this.databaseHost + ":" + this.databasePort + "/" + this.databaseName;
    }

    /** 面板展示的数据库类型名称，由配置推导（当前仅支持 mysql）。 */
    public String databaseEngineLabel() {
        return "mysql".equalsIgnoreCase(this.databaseEngine) ? "MySQL" : this.databaseEngine;
    }

    public boolean webEnabled() {
        return this.web.enabled();
    }

    public String webHost() {
        return this.web.host();
    }

    public int webPort() {
        return this.web.port();
    }

    public String webServerName() {
        return this.web.serverName();
    }

    public String webAuthToken() {
        return this.web.authToken();
    }

    /**
     * 数据库连接池与同步任务相关的设置是否变化。
     *
     * <p>热重载不会重建连接池或同步任务，因此这些键的变更必须提示重启代理。</p>
     */
    public boolean databaseSettingsDifferFrom(VelocityConfiguration other) {
        if (other == null) {
            return true;
        }
        return !Objects.equals(this.databaseHost, other.databaseHost)
                || this.databasePort != other.databasePort
                || !Objects.equals(this.databaseName, other.databaseName)
                || !Objects.equals(this.databaseEngine, other.databaseEngine)
                || !Objects.equals(this.databaseUsername, other.databaseUsername)
                || !Objects.equals(this.databasePassword, other.databasePassword)
                || this.databasePoolSize != other.databasePoolSize
                || this.databaseConnectionTimeoutMs != other.databaseConnectionTimeoutMs
                || this.databaseQueryTimeoutSeconds != other.databaseQueryTimeoutSeconds
                || !Objects.equals(this.databaseProperties, other.databaseProperties)
                || this.syncIntervalMs != other.syncIntervalMs;
    }

    // ---------------------------------------------------------------------
    // 控制台审计配色（auto/true/false）
    // ---------------------------------------------------------------------

    /** 解析三态配色配置；接受 auto/true/false 以及 yes/no/on/off/1/0 与布尔值。 */
    static AuditColorMode parseAuditColorMode(Object raw) {
        if (raw == null) {
            return AuditColorMode.AUTO;
        }
        if (raw instanceof Boolean booleanValue) {
            return booleanValue ? AuditColorMode.ALWAYS : AuditColorMode.NEVER;
        }
        String normalized = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "true", "yes", "on", "1" -> AuditColorMode.ALWAYS;
            case "false", "no", "off", "0" -> AuditColorMode.NEVER;
            default -> AuditColorMode.AUTO;
        };
    }

    /**
     * 纯函数：把三态模式解析为最终是否上色。
     *
     * <p>auto 仅在真正连接终端（非重定向）、未设置 NO_COLOR 且 TERM 不是 dumb 时启用颜色。</p>
     */
    static boolean resolveAuditColor(AuditColorMode mode, boolean consoleAttached, String noColor, String term) {
        return switch (mode) {
            case ALWAYS -> true;
            case NEVER -> false;
            case AUTO -> consoleAttached && noColor == null && !"dumb".equalsIgnoreCase(term);
        };
    }

    private static boolean consoleAttached() {
        return System.console() != null;
    }

    // ---------------------------------------------------------------------
    // 未知配置键检测
    // ---------------------------------------------------------------------

    /** 一个无法识别的配置键，以及可能的正确写法（可能为 {@code null}）。 */
    public record UnknownKey(String key, String suggestion) {
    }

    /** 找出用户配置中所有不被读取的键；{@code database.properties} 下的驱动属性不算。 */
    public static List<UnknownKey> findUnknownKeys(Map<String, Object> root) {
        List<UnknownKey> unknown = new ArrayList<>();
        collectUnknownKeys(root == null ? Map.of() : root, "", unknown);
        return unknown;
    }

    private static void collectUnknownKeys(Map<String, Object> source, String prefix, List<UnknownKey> unknown) {
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = String.valueOf(entry.getKey());
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            if ("database.properties".equals(path)) {
                // MySQL 驱动属性由用户自由定义，全部合法。
                continue;
            }
            boolean isContainer = entry.getValue() instanceof Map<?, ?>;
            if (KNOWN_KEYS.contains(path)) {
                if (isContainer) {
                    collectUnknownKeys(normalizeMap((Map<?, ?>) entry.getValue()), path, unknown);
                }
                continue;
            }
            boolean hasKnownChildren = KNOWN_KEYS.stream().anyMatch(known -> known.startsWith(path + "."));
            if (hasKnownChildren && isContainer) {
                collectUnknownKeys(normalizeMap((Map<?, ?>) entry.getValue()), path, unknown);
                continue;
            }
            unknown.add(new UnknownKey(path, suggestKey(path)));
        }
    }

    private static void warnAboutUnknownKeys(Map<String, Object> root, Logger logger) {
        for (UnknownKey unknown : findUnknownKeys(root)) {
            if (unknown.suggestion() != null) {
                logger.warn("未知配置键 {}，是否想写 {}？该键不会被读取。", unknown.key(), unknown.suggestion());
            } else {
                logger.warn("未知配置键 {}，该键不会被读取（拼写错误或版本已移除）。", unknown.key());
            }
        }
    }

    /** 猜测用户本来想写的键：先做“忽略分隔符”的等价匹配，再退回编辑距离最近者。 */
    static String suggestKey(String key) {
        String normalized = normalizeKey(key);
        for (String known : KNOWN_KEYS) {
            if (normalizeKey(known).equals(normalized)) {
                return known;
            }
        }
        String best = null;
        int bestDistance = 3;
        for (String known : KNOWN_KEYS) {
            if (!sameParent(key, known)) {
                continue;
            }
            int distance = editDistance(key, known);
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = known;
            }
        }
        return best;
    }

    private static boolean sameParent(String left, String right) {
        int leftDot = left.lastIndexOf('.');
        int rightDot = right.lastIndexOf('.');
        String leftParent = leftDot < 0 ? "" : left.substring(0, leftDot);
        String rightParent = rightDot < 0 ? "" : right.substring(0, rightDot);
        return leftParent.equals(rightParent);
    }

    private static String normalizeKey(String key) {
        StringBuilder normalized = new StringBuilder(key.length());
        for (int index = 0; index < key.length(); index++) {
            char character = key.charAt(index);
            if (Character.isLetterOrDigit(character)) {
                normalized.append(Character.toLowerCase(character));
            }
        }
        return normalized.toString();
    }

    private static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int index = 0; index <= right.length(); index++) {
            previous[index] = index;
        }
        for (int leftIndex = 1; leftIndex <= left.length(); leftIndex++) {
            current[0] = leftIndex;
            for (int rightIndex = 1; rightIndex <= right.length(); rightIndex++) {
                int cost = left.charAt(leftIndex - 1) == right.charAt(rightIndex - 1) ? 0 : 1;
                current[rightIndex] = Math.min(
                        Math.min(current[rightIndex - 1] + 1, previous[rightIndex] + 1),
                        previous[rightIndex - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }

    // ---------------------------------------------------------------------
    // 读取辅助
    // ---------------------------------------------------------------------

    private static WebOptions loadWeb(Map<String, Object> web) {
        Object rawRateLimit = web.get("rate-limit");
        int permitsPerSecond = 20;
        int burst = 40;
        if (rawRateLimit instanceof Map<?, ?> rateLimit) {
            Map<String, Object> normalized = normalizeMap(rateLimit);
            permitsPerSecond = integer(normalized, "requests-per-second", permitsPerSecond);
            burst = integer(normalized, "burst", Math.max(1, permitsPerSecond * 2));
        } else if (rawRateLimit instanceof Number number) {
            permitsPerSecond = number.intValue();
            burst = Math.max(1, permitsPerSecond * 2);
        }
        return new WebOptions(
                bool(web, "enabled", true),
                string(web, "host", "127.0.0.1"),
                integer(web, "port", 8080),
                string(web, "name", DEFAULT_WEB_NAME),
                string(web, "auth-token", ""),
                permitsPerSecond,
                burst,
                integer(web, "threads", 6));
    }

    private static void warnAboutUnsafeCredentials(VelocityConfiguration configuration, Logger logger) {
        String username = configuration.databaseUsername().trim();
        if (username.isEmpty()) {
            logger.warn("database.username 为空，数据库初始化将失败；请填写仅具备 SELECT 权限的专用账号");
        } else if ("root".equalsIgnoreCase(username)) {
            logger.warn("database.username 为 root，建议改用仅具备 SELECT 权限的专用账号");
        }
        String password = configuration.databasePassword();
        if (password.isBlank()) {
            logger.warn("database.password 为空，数据库初始化将失败；请填写只读账号的密码");
        } else if ("password".equals(password)) {
            logger.warn("database.password 仍为默认值 password，请立即修改");
        }
    }

    private static Map<String, String> defaultDatabaseProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("useSSL", "true");
        properties.put("allowPublicKeyRetrieval", "true");
        properties.put("serverTimezone", "UTC");
        properties.put("characterEncoding", "UTF-8");
        properties.put("connectionCollation", "utf8mb4_unicode_ci");
        // Bound TCP level stalls: Statement#setQueryTimeout cannot interrupt a peer
        // that stopped answering, and a pinned connection would block a whole worker.
        properties.put("connectTimeout", "3000");
        properties.put("socketTimeout", "5000");
        properties.put("tcpKeepAlive", "true");
        return properties;
    }

    private static Map<String, Object> loadYaml(Path file) throws IOException {
        LoaderOptions options = new LoaderOptions();
        Yaml yaml = new Yaml(new SafeConstructor(options));
        try (InputStream input = Files.newInputStream(file)) {
            Object loaded = yaml.load(input);
            if (!(loaded instanceof Map<?, ?> map)) {
                return Collections.emptyMap();
            }
            return normalizeMap(map);
        }
    }

    private static Map<String, Object> normalizeMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (key != null) {
                result.put(String.valueOf(key), value);
            }
        });
        return result;
    }

    private static Map<String, Object> map(Map<String, Object> source, String key) {
        Object value = source.get(key);
        return value instanceof Map<?, ?> nested ? normalizeMap(nested) : Collections.emptyMap();
    }

    private static String string(Map<String, Object> source, String key, String fallback) {
        Object value = source.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    private static int integer(Map<String, Object> source, String key, int fallback) {
        Object value = source.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long number(Map<String, Object> source, String key, long fallback) {
        Object value = source.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? fallback : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** 支持 true/false、yes/no、on/off、1/0，大小写不敏感。 */
    private static boolean bool(Map<String, Object> source, String key, boolean fallback) {
        Object value = source.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String normalized = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> fallback;
        };
    }

    /** 管理面板配置。 */
    public record WebOptions(
            boolean enabled,
            String host,
            int port,
            String serverName,
            String authToken,
            int rateLimitPerSecond,
            int rateLimitBurst,
            int workerThreads) {

        public WebOptions {
            if (host == null || host.isBlank()) {
                host = "127.0.0.1";
            }
            if (serverName == null || serverName.isBlank()) {
                serverName = DEFAULT_WEB_NAME;
            }
            authToken = authToken == null ? "" : authToken.trim();
            port = Math.max(0, Math.min(65535, port));
            rateLimitPerSecond = Math.max(0, rateLimitPerSecond);
            rateLimitBurst = Math.max(1, rateLimitBurst);
            workerThreads = Math.max(1, Math.min(64, workerThreads));
        }

        public static WebOptions defaults() {
            return new WebOptions(true, "127.0.0.1", 8080, DEFAULT_WEB_NAME, "", 20, 40, 6);
        }

        public boolean authRequired() {
            return !this.authToken.isEmpty();
        }

        /** 监听地址是否仅限本机回环。 */
        public boolean loopbackOnly() {
            return isLoopbackHost(this.host);
        }

        /**
         * 两组面板配置是否需要重启 HTTP 服务。
         *
         * <p>面板的监听地址/端口/线程数/限流/令牌/名称任何一项变化都需要重建服务；
         * 其余配置（database.*、logging.* 等）可以原地生效。</p>
         */
        public boolean differsFrom(WebOptions other) {
            if (other == null) {
                return true;
            }
            return this.enabled != other.enabled
                    || !Objects.equals(this.host, other.host)
                    || this.port != other.port
                    || !Objects.equals(this.serverName, other.serverName)
                    || !Objects.equals(this.authToken, other.authToken)
                    || this.rateLimitPerSecond != other.rateLimitPerSecond
                    || this.rateLimitBurst != other.rateLimitBurst
                    || this.workerThreads != other.workerThreads;
        }

        /** 纯函数形式的重启判定，便于热重载逻辑与测试共用。 */
        public static boolean needsRestart(WebOptions current, WebOptions updated) {
            return current == null || current.differsFrom(updated);
        }

        static boolean isLoopbackHost(String host) {
            if (host == null || host.isBlank()) {
                return false;
            }
            String normalized = host.trim().toLowerCase(Locale.ROOT);
            if (normalized.equals("localhost") || normalized.equals("::1") || normalized.equals("[::1]")) {
                return true;
            }
            try {
                return InetAddress.getByName(normalized).isLoopbackAddress();
            } catch (UnknownHostException ignored) {
                return false;
            }
        }
    }
}