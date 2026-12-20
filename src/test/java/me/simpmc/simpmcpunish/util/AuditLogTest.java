package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditLogTest {
    private static final Logger LOGGER = Logger.getLogger("SimpMC-Punish-Audit-Test");
    private static final Instant TIMESTAMP = Instant.parse("2026-01-02T03:04:05Z");
    private static final long TEN_MEGABYTES = 10L * 1024L * 1024L;

    // ------------------------------------------------------------------
    // Pure formatting
    // ------------------------------------------------------------------

    @Test
    void formatLineUsesIsoTimestampAndFieldSeparators() {
        assertEquals("2026-01-02T03:04:05Z | Staff | punishment.create | Alice(uuid) | type=BAN",
                AuditLog.formatLine(TIMESTAMP, "Staff", "punishment.create", "Alice(uuid)", "type=BAN"));
    }

    @Test
    void formatLineEscapesPipesNewlinesAndBackslashes() {
        String line = AuditLog.formatLine(TIMESTAMP, "a|b", "x\ny", "t\\z", "d\r\ne");

        assertEquals("2026-01-02T03:04:05Z | a\\|b | x\\ny | t\\\\z | d\\n\\ne", line);
        assertEquals(5, line.split(" \\| ").length, "escaped pipes must not create extra fields");
    }

    @Test
    void escapeReplacesBlankValuesWithADash() {
        assertEquals("-", AuditLog.escape(null));
        assertEquals("-", AuditLog.escape(""));
        assertEquals("plain", AuditLog.escape("plain"));
    }

    // ------------------------------------------------------------------
    // Rotation decision
    // ------------------------------------------------------------------

    @Test
    void needsRotationOnlyAtOrAboveTheLimit() {
        assertFalse(AuditLog.needsRotation(TEN_MEGABYTES - 1L, TEN_MEGABYTES));
        assertTrue(AuditLog.needsRotation(TEN_MEGABYTES, TEN_MEGABYTES));
        assertTrue(AuditLog.needsRotation(TEN_MEGABYTES + 1L, TEN_MEGABYTES));
        assertFalse(AuditLog.needsRotation(1L, 0L), "a zero limit disables rotation");
    }

    @Test
    void rotatesWhenTheFileGrowsPastTheLimit(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("audit.log");
        Path rotated = directory.resolve("audit.log.1");
        AuditLog audit = new AuditLog(file, LOGGER, 1024L, 16);
        String payload = "X".repeat(600);
        audit.record("Staff", "first", "target", payload);
        audit.record("Staff", "second", "target", payload);
        audit.record("Staff", "third", "target", payload);
        audit.shutdown();

        assertTrue(Files.exists(file), "the live file must exist after rotation");
        assertTrue(Files.exists(rotated), "the previous file must be kept as audit.log.1");
        List<String> live = Files.readAllLines(file, StandardCharsets.UTF_8);
        List<String> previous = Files.readAllLines(rotated, StandardCharsets.UTF_8);
        assertTrue(live.get(live.size() - 1).contains(" | third | "));
        assertTrue(previous.get(previous.size() - 1).contains(" | second | "));
    }

    // ------------------------------------------------------------------
    // Tail reader
    // ------------------------------------------------------------------

    @Test
    void readTailReturnsOnlyTheLastLines(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("audit.log");
        Files.writeString(file, "one\ntwo\nthree\nfour\nfive\n", StandardCharsets.UTF_8);

        assertEquals(List.of("four", "five"), AuditLog.readTail(file, 2));
        assertEquals(List.of("five"), AuditLog.readTail(file, 1));
        assertEquals(List.of("one", "two", "three", "four", "five"), AuditLog.readTail(file, 100));
        assertEquals(List.of(), AuditLog.readTail(file, 0));
    }

    @Test
    void readTailHandlesMissingFilesEmptyFilesAndNoTrailingNewline(@TempDir Path directory)
            throws IOException {
        assertEquals(List.of(), AuditLog.readTail(directory.resolve("missing.log"), 5));

        Path empty = directory.resolve("empty.log");
        Files.writeString(empty, "", StandardCharsets.UTF_8);
        assertEquals(List.of(), AuditLog.readTail(empty, 5));

        Path unterminated = directory.resolve("unterminated.log");
        Files.writeString(unterminated, "a\nb\nc", StandardCharsets.UTF_8);
        assertEquals(List.of("b", "c"), AuditLog.readTail(unterminated, 2));
        assertEquals(List.of("c"), AuditLog.readTail(unterminated, 1));
    }

    @Test
    void readTailKeepsMultiByteCharactersIntact(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("audit.log");
        StringBuilder content = new StringBuilder();
        for (int index = 0; index < 200; ++index) {
            content.append("记录").append(index).append(" | 原因: 测试\n");
        }
        Files.writeString(file, content.toString(), StandardCharsets.UTF_8);

        List<String> lines = AuditLog.readTail(file, 3);

        assertEquals(3, lines.size());
        assertEquals("记录199 | 原因: 测试", lines.get(2));
    }

    // ------------------------------------------------------------------
    // Asynchronous recording
    // ------------------------------------------------------------------

    @Test
    void recordsAreDrainedOnShutdown(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("audit.log");
        AuditLog audit = new AuditLog(file, LOGGER);
        audit.record("Staff", "punishment.create", "Alice", "reason=x | y");
        audit.record("Staff", "config.reload", "-", "ok");
        audit.shutdown();

        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains(" | Staff | punishment.create | Alice | reason=x \\| y"));
        assertEquals(0L, audit.droppedCount());
    }

    @Test
    void tailFallsBackToTheRotatedFile(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("audit.log");
        Files.writeString(directory.resolve("audit.log.1"), "first\nsecond\n", StandardCharsets.UTF_8);
        AuditLog audit = new AuditLog(file, LOGGER);
        try {
            assertEquals(List.of("first", "second"), audit.tail(5));
        } finally {
            audit.shutdown();
        }
    }
}
