package me.simpmc.simpmcpunish.velocity;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * CSV 导出渲染（RFC 4180）。
 *
 * <p>只做纯字符串处理，便于对转义规则做单元测试；HTTP 层负责流式写回。
 * 为了让 Excel 正确识别 UTF-8，导出内容以 BOM 开头。</p>
 */
public final class CsvExport {
    /** Excel 友好：UTF-8 BOM。 */
    public static final String BOM = "\uFEFF";
    public static final String CONTENT_TYPE = "text/csv; charset=utf-8";
    private static final String LINE_END = "\r\n";
    private static final String[] HEADER = {
            "id", "target_uuid", "target_name", "target_ip", "type", "type_name", "reason",
            "staff_name", "created_at", "expires_at", "active", "removed_by_name", "removed_at", "remove_reason"};

    private CsvExport() {
    }

    public static String header() {
        return BOM + join(HEADER);
    }

    /** 渲染单行（不含行尾），值按需加引号并转义双引号。 */
    public static String row(VelocityPunishmentRecord record) {
        return join(
                String.valueOf(record.id()),
                record.targetUuid(),
                record.targetName(),
                record.targetIp(),
                record.type(),
                record.typeName(),
                record.reason(),
                record.staffName(),
                timestamp(record.createdAt()),
                timestamp(record.expiresAt()),
                record.active() ? "true" : "false",
                record.removedByName(),
                timestamp(record.removedAt()),
                record.removeReason());
    }

    /** 完整 CSV 文本（表头 + 各行），测试与少量数据使用。 */
    public static String csv(List<VelocityPunishmentRecord> records) {
        StringBuilder out = new StringBuilder(256 + records.size() * 128);
        out.append(header()).append(LINE_END);
        for (VelocityPunishmentRecord record : records) {
            out.append(row(record)).append(LINE_END);
        }
        return out.toString();
    }

    /** RFC 4180：包含逗号、双引号、CR/LF 或首尾空白时加引号，内部双引号翻倍。 */
    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuotes = value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
        if (!needsQuotes) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private static String join(String... values) {
        StringBuilder out = new StringBuilder(128);
        for (int index = 0; index < values.length; index++) {
            if (index > 0) {
                out.append(',');
            }
            out.append(escape(values[index]));
        }
        return out.toString();
    }

    private static String timestamp(Long epochMillis) {
        return epochMillis == null ? "" : timestamp(epochMillis.longValue());
    }

    private static String timestamp(long epochMillis) {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMillis));
    }

    /** 导出文件名，例如 {@code punishments-1766200000.csv}。 */
    public static String fileName(long epochSeconds) {
        return String.format(Locale.ROOT, "punishments-%d.csv", epochSeconds);
    }
}