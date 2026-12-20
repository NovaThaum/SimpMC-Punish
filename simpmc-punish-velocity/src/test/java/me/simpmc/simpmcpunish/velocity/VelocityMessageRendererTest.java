package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class VelocityMessageRendererTest {
    @Test
    void auditReasonIsCollapsedToOneLineAndTruncated() {
        VelocityMessageRenderer renderer = new VelocityMessageRenderer(
                new VelocityMessages("kick", "error"), 13);

        assertEquals("line one | l…", renderer.auditReason(Component.text("line one\nline two")));
    }

    @Test
    void temporaryBanUsesVanillaTranslationKeys() {
        VelocityMessageRenderer renderer = new VelocityMessageRenderer(
                new VelocityMessages("kick", "error"), 240);
        PunishmentRecord punishment = new PunishmentRecord(
                1,
                UUID.randomUUID(),
                "player",
                null,
                "staff",
                "TEMPBAN",
                "test reason",
                Instant.parse("2026-09-05T12:00:00Z"),
                Instant.parse("2026-09-06T12:00:00Z"));

        assertEquals(
                "multiplayer.disconnect.banned.reasonmultiplayer.disconnect.banned.expiration",
                PlainTextComponentSerializer.plainText().serialize(renderer.banScreen(punishment)));
    }

    @Test
    void temporaryIpBanUsesVanillaTranslationKeys() {
        VelocityMessageRenderer renderer = new VelocityMessageRenderer(
                new VelocityMessages("kick", "error"), 240);
        PunishmentRecord punishment = new PunishmentRecord(
                1,
                UUID.randomUUID(),
                "player",
                "192.0.2.1",
                "staff",
                "TEMPBANIP",
                "test reason",
                Instant.parse("2026-09-05T12:00:00Z"),
                Instant.parse("2026-09-06T12:00:00Z"));

        assertEquals(
                "multiplayer.disconnect.banned_ip.reasonmultiplayer.disconnect.banned_ip.expiration",
                PlainTextComponentSerializer.plainText().serialize(renderer.banScreen(punishment)));
    }

}
