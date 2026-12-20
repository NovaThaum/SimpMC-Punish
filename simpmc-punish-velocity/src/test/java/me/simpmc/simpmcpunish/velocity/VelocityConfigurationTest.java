package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;

class VelocityConfigurationTest {
    @TempDir
    Path dataDirectory;

    @Test
    void newConfigurationUsesSafeDefaults() throws Exception {
        VelocityConfiguration configuration = VelocityConfiguration.load(
                this.dataDirectory, LoggerFactory.getLogger(VelocityConfigurationTest.class));

        assertTrue(configuration.webEnabled());
        assertTrue(configuration.logPunishmentActions());
        // 默认 colored-audit: auto，测试 JVM 没有控制台，因此解析为不上色。
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, configuration.auditColorMode());
        assertEquals("127.0.0.1", configuration.webHost());
        assertEquals("", configuration.webAuthToken());
        assertFalse(configuration.web().authRequired());
        assertEquals(2000L, configuration.syncIntervalMs());
        assertEquals("", configuration.databaseUsername());
        assertEquals("", configuration.databasePassword());
        assertEquals("true", configuration.databaseProperties().get("useSSL"));
        assertEquals("MySQL", configuration.databaseEngineLabel());
        assertEquals("jdbc:mysql://localhost:3306/simpmc_punish", configuration.jdbcUrl());
        assertFalse(configuration.denyLoginOnDatabaseError());
        assertTrue(configuration.web().loopbackOnly());
    }

    @Test
    void configurationOverridesAreParsed() throws Exception {
        writeConfig("""
                database:
                  host: "db.internal"
                  port: 3307
                  database: "punish"
                  engine: "mysql"
                  username: "reader"
                  password: "s3cret"
                  pool-size: 2
                  connection-timeout-ms: 1500
                  query-timeout-seconds: 7
                  properties:
                    useSSL: false
                web:
                  enabled: false
                  host: "0.0.0.0"
                  port: 9090
                  name: "Test Panel"
                  auth-token: "  abc  "
                  threads: 3
                  rate-limit:
                    requests-per-second: 5
                    burst: 9
                sync:
                  interval-ms: 1234
                behavior:
                  disconnect-backend-kicks: no
                  deny-login-on-database-error: yes
                logging:
                  backend-kicks: off
                  denied-login-attempts: on
                  punishment-actions: 0
                  colored-audit: 1
                  denied-login-rate-limit-seconds: 12
                  database-error-rate-limit-seconds: 13
                  max-reason-length: 100
                """);

        VelocityConfiguration configuration = loadWritten();

        assertEquals("db.internal", configuration.databaseHost());
        assertEquals(3307, configuration.databasePort());
        assertEquals("punish", configuration.databaseName());
        assertEquals("reader", configuration.databaseUsername());
        assertEquals("s3cret", configuration.databasePassword());
        assertEquals(2, configuration.databasePoolSize());
        assertEquals(1500L, configuration.databaseConnectionTimeoutMs());
        assertEquals(7, configuration.databaseQueryTimeoutSeconds());
        assertEquals("false", configuration.databaseProperties().get("useSSL"));
        // 自定义属性应覆盖默认值，同时保留其他安全默认值。
        assertEquals("true", configuration.databaseProperties().get("allowPublicKeyRetrieval"));
        assertFalse(configuration.webEnabled());
        assertEquals("0.0.0.0", configuration.webHost());
        assertEquals(9090, configuration.webPort());
        assertEquals("Test Panel", configuration.webServerName());
        assertEquals("abc", configuration.webAuthToken());
        assertTrue(configuration.web().authRequired());
        assertEquals(3, configuration.web().workerThreads());
        assertEquals(5, configuration.web().rateLimitPerSecond());
        assertEquals(9, configuration.web().rateLimitBurst());
        assertEquals(1234L, configuration.syncIntervalMs());
        assertFalse(configuration.disconnectBackendKicks());
        assertTrue(configuration.denyLoginOnDatabaseError());
        assertFalse(configuration.logBackendKicks());
        assertTrue(configuration.logDeniedLoginAttempts());
        assertFalse(configuration.logPunishmentActions());
        // 旧布尔配置 "1" 仍被接受，等价于 true。
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, configuration.auditColorMode());
        assertTrue(configuration.coloredAuditLogs());
        assertEquals(12L, configuration.deniedLoginRateLimitSeconds());
        assertEquals(13L, configuration.databaseErrorRateLimitSeconds());
        assertEquals(100, configuration.maxReasonLength());
        assertFalse(configuration.web().loopbackOnly());
    }

    @Test
    void booleansAcceptYesNoOnOffAndNumbers() throws Exception {
        writeConfig("""
                behavior:
                  disconnect-backend-kicks: "YES"
                  deny-login-on-database-error: "off"
                logging:
                  backend-kicks: "ON"
                  denied-login-attempts: "no"
                  punishment-actions: "1"
                  colored-audit: "0"
                """);

        VelocityConfiguration configuration = loadWritten();

        assertTrue(configuration.disconnectBackendKicks());
        assertFalse(configuration.denyLoginOnDatabaseError());
        assertTrue(configuration.logBackendKicks());
        assertFalse(configuration.logDeniedLoginAttempts());
        assertTrue(configuration.logPunishmentActions());
        assertEquals(VelocityConfiguration.AuditColorMode.NEVER, configuration.auditColorMode());
        assertFalse(configuration.coloredAuditLogs());
    }

    @Test
    void coloredAuditModeParsesTriStateAndLegacyBooleans() {
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, VelocityConfiguration.parseAuditColorMode(null));
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, VelocityConfiguration.parseAuditColorMode("auto"));
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, VelocityConfiguration.parseAuditColorMode("AUTO"));
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, VelocityConfiguration.parseAuditColorMode("  "));
        assertEquals(VelocityConfiguration.AuditColorMode.AUTO, VelocityConfiguration.parseAuditColorMode("bogus"));
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, VelocityConfiguration.parseAuditColorMode(true));
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, VelocityConfiguration.parseAuditColorMode("true"));
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, VelocityConfiguration.parseAuditColorMode("YES"));
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, VelocityConfiguration.parseAuditColorMode("on"));
        assertEquals(VelocityConfiguration.AuditColorMode.ALWAYS, VelocityConfiguration.parseAuditColorMode(1));
        assertEquals(VelocityConfiguration.AuditColorMode.NEVER, VelocityConfiguration.parseAuditColorMode(false));
        assertEquals(VelocityConfiguration.AuditColorMode.NEVER, VelocityConfiguration.parseAuditColorMode("false"));
        assertEquals(VelocityConfiguration.AuditColorMode.NEVER, VelocityConfiguration.parseAuditColorMode("off"));
        assertEquals(VelocityConfiguration.AuditColorMode.NEVER, VelocityConfiguration.parseAuditColorMode(0));
    }

    @Test
    void autoColorFollowsConsoleNoColorAndTerm() {
        assertEquals(true, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.ALWAYS, false, "1", "dumb"));
        assertEquals(false, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.NEVER, true, null, "xterm-256color"));
        assertEquals(true, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, true, null, "xterm-256color"));
        assertEquals(false, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, false, null, "xterm"));
        assertEquals(false, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, true, "1", "xterm"));
        assertEquals(false, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, true, null, "dumb"));
        // TERM 未设置时不算 dumb，可上色。
        assertEquals(true, VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, true, null, null));
    }

    @Test
    void autoColorIsEnabledWhenConsoleIsAttachedWithoutNoColor() {
        // 上一条断言的反向确认：console 已连接、无 NO_COLOR、TERM 非 dumb 时 auto 必须上色。
        assertTrue(VelocityConfiguration.resolveAuditColor(
                VelocityConfiguration.AuditColorMode.AUTO, true, null, "xterm"));
    }

    @Test
    void syncIntervalIsClampedToMinimum() throws Exception {
        writeConfig("""
                sync:
                  interval-ms: 10
                """);

        assertEquals(500L, loadWritten().syncIntervalMs());
    }

    @Test
    void webPortZeroIsAllowedForEphemeralBinding() throws Exception {
        writeConfig("""
                web:
                  port: 0
                """);

        assertEquals(0, loadWritten().webPort());
    }

    @Test
    void shippedConfigDefinesEveryKnownKey() throws Exception {
        Map<String, Object> root = loadShippedConfig();
        for (String dotted : VelocityConfiguration.KNOWN_KEYS) {
            String[] path = dotted.split("\\.");
            assertTrue(hasPath(root, path), () -> "config.yml 缺少配置键: " + dotted);
        }

        VelocityConfiguration configuration = VelocityConfiguration.load(
                this.dataDirectory, LoggerFactory.getLogger(VelocityConfigurationTest.class));
        assertEquals("", configuration.webAuthToken());
        assertEquals(2000L, configuration.syncIntervalMs());
    }

    @Test
    void unknownKeysAreDetectedWithSuggestions() {
        Map<String, Object> root = parseYaml("""
                web:
                  auth_token: "secret"
                  port: 8080
                  extra: 1
                logging:
                  colored-audit: auto
                database:
                  properties:
                    someDriverProperty: true
                """);

        List<VelocityConfiguration.UnknownKey> unknown = VelocityConfiguration.findUnknownKeys(root);

        assertTrue(unknown.stream().anyMatch(key -> key.key().equals("web.auth_token")
                && "web.auth-token".equals(key.suggestion())), "应建议 web.auth-token");
        assertTrue(unknown.stream().anyMatch(key -> key.key().equals("web.extra")));
        assertTrue(unknown.stream().noneMatch(key -> key.key().equals("web.port")));
        assertTrue(unknown.stream().noneMatch(key -> key.key().equals("logging.colored-audit")));
        assertTrue(unknown.stream().noneMatch(key -> key.key().startsWith("database.properties")),
                "database.properties 下的驱动属性不应被当作未知键");
    }

    @Test
    void shippedConfigHasNoUnknownKeys() throws Exception {
        assertTrue(VelocityConfiguration.findUnknownKeys(loadShippedConfig()).isEmpty());
    }

    @Test
    void webOptionsRestartIsDecidedByTheWebSettingsOnly() throws Exception {
        writeConfig("""
                web:
                  port: 8081
                logging:
                  max-reason-length: 100
                """);
        VelocityConfiguration first = loadWritten();
        writeConfig("""
                web:
                  port: 8081
                logging:
                  max-reason-length: 200
                """);
        VelocityConfiguration loggingChanged = loadWritten();
        writeConfig("""
                web:
                  port: 8082
                logging:
                  max-reason-length: 100
                """);
        VelocityConfiguration webChanged = loadWritten();

        assertFalse(VelocityConfiguration.WebOptions.needsRestart(first.web(), loggingChanged.web()),
                "只有 logging.* 变化时不应重启面板");
        assertTrue(VelocityConfiguration.WebOptions.needsRestart(first.web(), webChanged.web()));
        assertFalse(first.web().differsFrom(first.web()));
        assertTrue(VelocityConfiguration.WebOptions.needsRestart(null, first.web()));
    }

    @Test
    void databaseChangesRequireRestartWhileLoggingChangesDoNot() throws Exception {
        writeConfig("""
                database:
                  host: "db-a.internal"
                logging:
                  max-reason-length: 100
                """);
        VelocityConfiguration first = loadWritten();
        writeConfig("""
                database:
                  host: "db-b.internal"
                logging:
                  max-reason-length: 100
                """);
        VelocityConfiguration databaseChanged = loadWritten();
        writeConfig("""
                database:
                  host: "db-a.internal"
                logging:
                  max-reason-length: 300
                """);
        VelocityConfiguration loggingChanged = loadWritten();

        assertTrue(first.databaseSettingsDifferFrom(databaseChanged));
        assertFalse(first.databaseSettingsDifferFrom(loggingChanged));
        assertTrue(first.databaseSettingsDifferFrom(null));
    }

    @Test
    void loopbackDetectionAcceptsLocalhostOnly() {
        assertTrue(VelocityConfiguration.WebOptions.isLoopbackHost("127.0.0.1"));
        assertTrue(VelocityConfiguration.WebOptions.isLoopbackHost("localhost"));
        assertTrue(VelocityConfiguration.WebOptions.isLoopbackHost("::1"));
        assertFalse(VelocityConfiguration.WebOptions.isLoopbackHost("0.0.0.0"));
        assertFalse(VelocityConfiguration.WebOptions.isLoopbackHost("192.0.2.10"));
    }

    private void writeConfig(String yaml) throws Exception {
        Files.writeString(this.dataDirectory.resolve("config.yml"), yaml, StandardCharsets.UTF_8);
    }

    private VelocityConfiguration loadWritten() throws Exception {
        return VelocityConfiguration.load(this.dataDirectory,
                LoggerFactory.getLogger(VelocityConfigurationTest.class));
    }

    private static Map<String, Object> loadShippedConfig() throws Exception {
        try (InputStream input = VelocityConfigurationTest.class.getResourceAsStream("/config.yml")) {
            assertTrue(input != null, "内置 config.yml 不存在");
            return castMap(new Yaml().load(input));
        }
    }

    private static Map<String, Object> parseYaml(String yaml) {
        return castMap(new Yaml().load(yaml));
    }

    private static boolean hasPath(Map<String, Object> root, String[] path) {
        Map<String, Object> current = root;
        for (int index = 0; index < path.length; index++) {
            Object value = current.get(path[index]);
            if (value == null) {
                return false;
            }
            if (index == path.length - 1) {
                return true;
            }
            if (!(value instanceof Map<?, ?>)) {
                return false;
            }
            current = castMap(value);
        }
        return false;
    }

    private static Map<String, Object> castMap(Object value) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, nested) -> result.put(String.valueOf(key), nested));
        }
        return result;
    }
}