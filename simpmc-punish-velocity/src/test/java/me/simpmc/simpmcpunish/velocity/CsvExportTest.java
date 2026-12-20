package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CsvExportTest {
    @Test
    void plainValuesAreNotQuoted() {
        assertEquals("Steve", CsvExport.escape("Steve"));
        assertEquals("", CsvExport.escape(null));
        assertEquals("192.0.2.1", CsvExport.escape("192.0.2.1"));
    }

    @Test
    void rfc4180EscapingQuotesCommasAndNewlines() {
        assertEquals("\"spam, and eggs\"", CsvExport.escape("spam, and eggs"));
        assertEquals("\"say \"\"hi\"\"\"", CsvExport.escape("say \"hi\""));
        assertEquals("\"line one\nline two\"", CsvExport.escape("line one\nline two"));
        assertEquals("\"line one\rline two\"", CsvExport.escape("line one\rline two"));
    }

    @Test
    void csvContainsBomHeaderAndEscapedRows() {
        VelocityPunishmentRecord record = record(7, "Steve", "spam, and \"eggs\"", 1_700_000_000_000L, null);

        String csv = CsvExport.csv(List.of(record));

        assertTrue(csv.startsWith(CsvExport.BOM), "CSV 应以 UTF-8 BOM 开头以便 Excel 识别");
        assertTrue(csv.contains("id,target_uuid,target_name"));
        assertTrue(csv.contains("\"spam, and \"\"eggs\"\"\""));
        assertTrue(csv.contains("2023-11-14T22:13:20Z"));
        assertTrue(csv.contains("\r\n"), "行尾应为 CRLF");
        // 永久处罚的到期时间留空而不是 null 字面量。
        assertTrue(csv.contains(",,"), "空列之间应直接以逗号分隔");
        assertEquals(2, csv.split("\r\n").length);
    }

    @Test
    void longNullAndBooleanColumnsRenderPredictably() {
        VelocityPunishmentRecord record = record(9, "Alex", null);

        String row = CsvExport.row(record);

        assertTrue(row.startsWith("9,"));
        assertTrue(row.endsWith(",true,,,"), "永久处罚到期为空、移除字段为空: " + row);
    }

    @Test
    void fileNameIsStableAndSafe() {
        assertEquals("punishments-1766200000.csv", CsvExport.fileName(1_766_200_000L));
    }

    private static VelocityPunishmentRecord record(int id, String name, String reason) {
        return record(id, name, reason, 1_700_000_000_000L, null);
    }

    private static VelocityPunishmentRecord record(int id, String name, String reason,
                                                   long createdAt, Long expiresAt) {
        return new VelocityPunishmentRecord(
                id,
                "00000000-0000-0000-0000-000000000001",
                name,
                "192.0.2.1",
                null,
                "Admin",
                "BAN",
                "永久封禁",
                reason,
                createdAt,
                expiresAt,
                true,
                false,
                null,
                null,
                null);
    }
}