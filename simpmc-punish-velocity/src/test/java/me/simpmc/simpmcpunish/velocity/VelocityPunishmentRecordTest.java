package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VelocityPunishmentRecordTest {
    @Test
    void nullTypeRendersAsUnknownInsteadOfThrowing() throws Exception {
        Map<String, Object> values = row("BAN");
        values.put("type", null);

        VelocityPunishmentRecord record = VelocityPunishmentRecord.from(TestResultSets.of(values));

        assertNull(record.type());
        assertEquals("未知", record.typeName());
    }

    @Test
    void unknownTypeFallsBackToRawValue() throws Exception {
        VelocityPunishmentRecord record = VelocityPunishmentRecord.from(TestResultSets.of(row("CUSTOM_PUNISH")));

        assertEquals("CUSTOM_PUNISH", record.typeName());
    }

    @Test
    void knownTypesUseCentralChineseMapping() throws Exception {
        assertEquals("永久封禁", VelocityPunishmentRecord.from(TestResultSets.of(row("BAN"))).typeName());
        assertEquals("临时 IP 封禁", VelocityPunishmentRecord.from(TestResultSets.of(row("TEMPBANIP"))).typeName());
        assertEquals("踢出", VelocityPunishmentRecord.from(TestResultSets.of(row("KICK"))).typeName());
    }

    @Test
    void nullColumnsDoNotThrow() throws Exception {
        Map<String, Object> values = row(null);
        for (String column : new String[]{"target_uuid", "target_name", "target_ip", "staff_uuid", "staff_name",
                "reason", "removed_by_name", "remove_reason", "expires_at", "removed_at"}) {
            values.put(column, null);
        }
        values.put("active", 0);

        VelocityPunishmentRecord record = VelocityPunishmentRecord.from(TestResultSets.of(values));

        assertNull(record.targetUuid());
        assertNull(record.targetName());
        assertNull(record.targetIp());
        assertNull(record.reason());
        assertNull(record.expiresAt());
        assertNull(record.removedAt());
        assertFalse(record.active());
        assertFalse(record.expired());
        assertEquals("未知", record.typeName());
    }

    @Test
    void expiredFlagUsesPastExpiry() throws Exception {
        Map<String, Object> values = row("TEMPBAN");
        values.put("expires_at", Instant.now().minusSeconds(60).toEpochMilli());

        VelocityPunishmentRecord record = VelocityPunishmentRecord.from(TestResultSets.of(values));

        assertTrue(record.expired());
        assertTrue(record.active());
    }

    private static Map<String, Object> row(String type) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", 1);
        values.put("target_uuid", "00000000-0000-0000-0000-000000000001");
        values.put("target_name", "Steve");
        values.put("target_ip", "192.0.2.1");
        values.put("staff_uuid", "00000000-0000-0000-0000-000000000002");
        values.put("staff_name", "Admin");
        values.put("type", type);
        values.put("reason", "reason");
        values.put("created_at", 1_700_000_000_000L);
        values.put("expires_at", null);
        values.put("active", 1);
        values.put("removed_by_name", null);
        values.put("removed_at", null);
        values.put("remove_reason", null);
        return values;
    }
}