package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class VelocityConsoleAuditTest {
    @Test
    void coloredPunishmentAuditContainsEssentialsStyleFields() {
        VelocityConsoleAudit audit = new VelocityConsoleAudit(240, true);
        PunishmentRecord punishment = new PunishmentRecord(
                1,
                UUID.randomUUID(),
                "Steve",
                null,
                "Admin",
                "BAN",
                "spam",
                null,
                null);

        String result = audit.punishment("拒绝登录", "Steve", punishment, "IP: 192.0.2.1");
        String plain = result.replaceAll("\u001B\\[[;\\d]*m", "");

        assertTrue(plain.contains("[SimpMC-Punish]"));
        assertTrue(plain.contains("玩家: Steve"));
        assertTrue(plain.contains("类型: 永久封禁"));
        assertTrue(plain.contains("执行者: Admin"));
        assertTrue(plain.contains("原因: spam"));
        assertTrue(plain.contains("剩余: 永久"));
        assertTrue(plain.contains("IP: 192.0.2.1"));
        assertTrue(result.contains("\u001B["));
    }

    @Test
    void plainAuditRemovesControlCharactersAndColorCodes() {
        VelocityConsoleAudit audit = new VelocityConsoleAudit(240, false);
        PunishmentRecord punishment = new PunishmentRecord(
                1,
                UUID.randomUUID(),
                "Steve\u001B[31m",
                null,
                "Admin\n",
                "TEMPBAN",
                "spam\tmessage",
                null,
                null);

        String result = audit.punishment("拒绝登录", punishment.targetName(), punishment, null);

        assertFalse(result.contains("\u001B"));
        assertFalse(result.contains("\n"));
        assertTrue(result.contains("Steve"));
        assertTrue(result.contains("spam message"));
    }
}
