package me.simpmc.simpmcpunish.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import me.simpmc.simpmcpunish.model.PunishmentType;
import org.junit.jupiter.api.Test;

/**
 * Pure unit tests for the escalation step parser: no server, no config, no I/O.
 */
class EscalationActionParserTest {
    private static final long ONE_HOUR = 3_600_000L;

    @Test
    void parsesPlainActions() {
        EscalationActionParser.Parsed kick = EscalationActionParser.parse("kick");
        assertTrue(kick.valid());
        assertEquals(PunishmentType.KICK, kick.type());

        EscalationActionParser.Parsed ban = EscalationActionParser.parse("ban");
        assertTrue(ban.valid());
        assertEquals(PunishmentType.BAN, ban.type());

        EscalationActionParser.Parsed mute = EscalationActionParser.parse("MUTE");
        assertTrue(mute.valid());
        assertEquals(PunishmentType.MUTE, mute.type());
    }

    @Test
    void parsesTemporaryActionsWithDuration() {
        EscalationActionParser.Parsed tempban = EscalationActionParser.parse("tempban 1h");
        assertTrue(tempban.valid());
        assertEquals(PunishmentType.TEMPBAN, tempban.type());
        assertEquals(ONE_HOUR, tempban.durationMillis());

        EscalationActionParser.Parsed tempmute = EscalationActionParser.parse("  tempmute  30m  ");
        assertTrue(tempmute.valid());
        assertEquals(PunishmentType.TEMPMUTE, tempmute.type());
        assertEquals(1_800_000L, tempmute.durationMillis());
    }

    @Test
    void supportsLegacyPlaceholdersWithoutLosingTheReason() {
        EscalationActionParser.Parsed withPlayer = EscalationActionParser.parse("tempban 1h {player}");
        assertTrue(withPlayer.valid());
        assertEquals(PunishmentType.TEMPBAN, withPlayer.type());
        assertEquals(ONE_HOUR, withPlayer.durationMillis());

        EscalationActionParser.Parsed legacy = EscalationActionParser.parse("tempban {player} 1h {reason}");
        assertTrue(legacy.valid());
        assertEquals(ONE_HOUR, legacy.durationMillis());

        EscalationActionParser.Parsed banWithPlaceholders = EscalationActionParser.parse("<player> ban");
        assertFalse(banWithPlaceholders.valid(), "动作必须写在第一个词，占位符不能代替动作");
    }

    @Test
    void rejectsBlankTemplates() {
        assertFalse(EscalationActionParser.parse(null).valid());
        assertFalse(EscalationActionParser.parse("   ").valid());
        assertNotNull(EscalationActionParser.parse("").error());
    }

    @Test
    void rejectsReasonOnlyTemplate() {
        EscalationActionParser.Parsed onlyReason = EscalationActionParser.parse("{reason}");
        assertFalse(onlyReason.valid());
        assertNotNull(onlyReason.error());

        EscalationActionParser.Parsed onlyAngleReason = EscalationActionParser.parse("<reason>");
        assertFalse(onlyAngleReason.valid());
    }

    @Test
    void rejectsUnknownActionsAndBadDurations() {
        EscalationActionParser.Parsed unknown = EscalationActionParser.parse("teleport 1h");
        assertFalse(unknown.valid());
        assertNotNull(unknown.error());

        EscalationActionParser.Parsed missingDuration = EscalationActionParser.parse("tempban");
        assertFalse(missingDuration.valid());

        EscalationActionParser.Parsed garbageDuration = EscalationActionParser.parse("tempban 1hgarbage");
        assertFalse(garbageDuration.valid(), "1hgarbage 不能被解析为 1h");

        EscalationActionParser.Parsed tooLong = EscalationActionParser.parse("tempban 101y");
        assertFalse(tooLong.valid(), "超过最大时长应被拒绝");

        EscalationActionParser.Parsed permanentToken = EscalationActionParser.parse("tempban 永久");
        assertFalse(permanentToken.valid());
    }

    @Test
    void keepsTemplateForErrorMessages() {
        EscalationActionParser.Parsed parsed = EscalationActionParser.parse("unknown-step");
        assertEquals("unknown-step", parsed.template());
        assertNull(parsed.type());
    }

    @Test
    void rejectsUnrecognisedTrailingTextInsteadOfDroppingIt() {
        assertFalse(EscalationActionParser.parse("ban 1h").valid(), "永久处罚不应带时长参数");
        assertFalse(EscalationActionParser.parse("ban 恶意破坏").valid(), "硬编码原因应改为由命令传入");
        assertFalse(EscalationActionParser.parse("tempban 1h 恶意破坏").valid());
        assertTrue(EscalationActionParser.parse("tempban 1h {player} {reason}").valid());
    }
}
