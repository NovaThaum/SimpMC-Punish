package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class VelocityDatabaseReadTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(VelocityDatabaseReadTest.class);
    private static final long CREATED_AT = 1_700_000_000_000L;
    private static final long EXPIRES_AT = 1_800_000_000_000L;

    @TempDir
    Path dataDirectory;

    @Test
    void permanentBanWithReasonHasNoExpiry() throws Exception {
        PunishmentRecord record = VelocityDatabase.readRecord(TestResultSets.of(row(null, "spam")), LOGGER);

        assertNull(record.expiresAt());
        assertEquals("spam", record.reason());
    }

    @Test
    void permanentBanWithoutReasonHasNoExpiry() throws Exception {
        PunishmentRecord record = VelocityDatabase.readRecord(TestResultSets.of(row(null, null)), LOGGER);

        assertNull(record.expiresAt());
        assertNull(record.reason());
    }

    @Test
    void temporaryBanWithReasonKeepsExpiry() throws Exception {
        PunishmentRecord record = VelocityDatabase.readRecord(TestResultSets.of(row(EXPIRES_AT, "spam")), LOGGER);

        assertEquals(Instant.ofEpochMilli(EXPIRES_AT), record.expiresAt());
        assertEquals("spam", record.reason());
    }

    @Test
    void temporaryBanWithoutReasonKeepsExpiry() throws Exception {
        PunishmentRecord record = VelocityDatabase.readRecord(TestResultSets.of(row(EXPIRES_AT, null)), LOGGER);

        assertEquals(Instant.ofEpochMilli(EXPIRES_AT), record.expiresAt());
        assertNull(record.reason());
    }

    @Test
    void expiryNullnessIsReadImmediatelyAfterExpiresAt() throws Exception {
        // expires_at 为 NULL 但 reason 有值：旧实现会在读取 reason 之后才调用 wasNull()，
        // 从而把永久封禁误判为 1970 年到期。此处直接覆盖该回归场景。
        PunishmentRecord temporary = VelocityDatabase.readRecord(
                TestResultSets.of(row(null, "still a reason")), LOGGER);

        assertNull(temporary.expiresAt());
    }

    @Test
    void schemaValidationCoversEveryColumnReadByRepository() {
        String sql = VelocityDatabase.schemaValidationSql();
        List<String> columns = List.of(
                "id", "target_uuid", "target_name", "target_ip", "staff_uuid", "staff_name",
                "type", "reason", "created_at", "expires_at", "active", "removed_by_name",
                "removed_at", "remove_reason");
        for (String column : columns) {
            assertTrue(sql.contains(column), () -> "schema 校验缺少列: " + column);
        }
    }

    @Test
    void changeTokenQueryUsesAContentHashSoInPlaceUpdatesAreDetected() {
        String sql = VelocityDatabase.changeTokenSql();

        assertTrue(sql.contains("CRC32"), "变化令牌必须包含内容哈希: " + sql);
        assertTrue(sql.contains("CONCAT_WS('|', type, IFNULL(target_uuid, ''), "
                + "IFNULL(target_ip, ''), IFNULL(expires_at, 0))"), "内容哈希列组合变化: " + sql);
        assertTrue(sql.contains("AS h"), "内容哈希必须有稳定别名 h: " + sql);
        assertTrue(sql.contains("COALESCE(SUM(CRC32("), "空表时内容哈希应折叠为 0: " + sql);
        assertTrue(sql.contains("COUNT(*) AS c"));
        assertTrue(sql.contains("COALESCE(SUM(id), 0) AS s"));
        assertTrue(sql.contains("COALESCE(MAX(id), 0) AS m"));
        assertTrue(sql.contains("active = 1"));
        assertTrue(sql.contains("expires_at > ?"));
    }

    @Test
    void changeTokenEqualityIncludesContentHash() {
        VelocityDatabase.ChangeToken original = new VelocityDatabase.ChangeToken(3L, 6L, 3L, 111L);
        VelocityDatabase.ChangeToken same = new VelocityDatabase.ChangeToken(3L, 6L, 3L, 111L);
        VelocityDatabase.ChangeToken updatedInPlace = new VelocityDatabase.ChangeToken(3L, 6L, 3L, 222L);

        assertEquals(original, same);
        assertFalse(original.equals(updatedInPlace),
                "count/idSum/maxId 不变但内容变化时，令牌必须不同");
    }

    @Test
    void blankCredentialsFailFastWithActionableMessage() throws Exception {
        VelocityConfiguration configuration = VelocityConfiguration.load(this.dataDirectory, LOGGER);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new VelocityDatabase(configuration, LOGGER));

        assertTrue(error.getMessage().contains("database.username"));
        assertFalse(error.getMessage().contains("password="));
    }

    private static Map<String, Object> row(Long expiresAt, String reason) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", 7);
        values.put("target_uuid", UUID.randomUUID().toString());
        values.put("target_name", "Steve");
        values.put("target_ip", null);
        values.put("staff_name", "Admin");
        values.put("type", "TEMPBAN");
        values.put("reason", reason);
        values.put("created_at", CREATED_AT);
        values.put("expires_at", expiresAt);
        return values;
    }
}