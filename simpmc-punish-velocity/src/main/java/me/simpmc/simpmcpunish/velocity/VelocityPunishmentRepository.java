package me.simpmc.simpmcpunish.velocity;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@link PunishmentQueryService} 的 MySQL 只读实现，管理面板使用独立连接池。
 */
public final class VelocityPunishmentRepository implements PunishmentQueryService {
    private static final int DEFAULT_STATS_CACHE_MS = 15_000;
    private static final int MAX_LIMIT = 100;
    private static final int MIN_LIMIT = 1;
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(?:\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.%]+");

    private final VelocityDatabase database;
    private volatile StatsCache statsCache;

    public VelocityPunishmentRepository(VelocityDatabase database) {
        this.database = database;
    }

    @Override
    public List<VelocityPunishmentRecord> recent(int limit) throws SQLException {
        return recent(limit, 0L);
    }

    @Override
    public List<VelocityPunishmentRecord> recent(int limit, long beforeId) throws SQLException {
        // The primary key is the only index guaranteed on every shared database and
        // insertion order matches punishment order, so this avoids a filesort.
        boolean paged = beforeId > 0L;
        String sql = paged
                ? "SELECT * FROM punishments WHERE id < ? ORDER BY id DESC LIMIT ?"
                : "SELECT * FROM punishments ORDER BY id DESC LIMIT ?";
        try (Connection connection = this.database.getWebConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.database.queryTimeoutSeconds());
            int index = 1;
            if (paged) {
                statement.setLong(index++, beforeId);
            }
            statement.setInt(index, clampLimit(limit));
            return records(statement);
        }
    }

    @Override
    public List<VelocityPunishmentRecord> query(PunishmentQueryFilter filter) throws SQLException {
        return filtered(filter, filter.limit());
    }

    @Override
    public List<VelocityPunishmentRecord> export(PunishmentQueryFilter filter, int maxRows) throws SQLException {
        return filtered(filter, maxRows);
    }

    private List<VelocityPunishmentRecord> filtered(PunishmentQueryFilter filter, int maxRows) throws SQLException {
        PunishmentSql.Query query = PunishmentSql.filtered(filter, System.currentTimeMillis(),
                PunishmentSql.clampRows(maxRows));
        try (Connection connection = this.database.getWebConnection();
             PreparedStatement statement = connection.prepareStatement(query.sql())) {
            statement.setQueryTimeout(this.database.queryTimeoutSeconds());
            PunishmentSql.bind(statement, query.parameters());
            return records(statement);
        }
    }

    @Override
    public List<VelocityPunishmentRecord> search(String query, int limit) throws SQLException {
        String trimmed = query == null ? "" : query.trim();
        String like = "%" + escapeLike(trimmed.toLowerCase(java.util.Locale.ROOT)) + "%";
        // Only an exact IP matches; a partial address must not allow subnet enumeration.
        String ip = looksLikeIp(trimmed) ? PunishmentRecord.normalizeIp(trimmed) : null;
        String sql = """
                SELECT * FROM punishments
                WHERE target_name_lower LIKE ? ESCAPE '\\\\'
                   OR target_uuid = ?
                   OR target_ip = ?
                ORDER BY id DESC
                LIMIT ?
                """;
        try (Connection connection = this.database.getWebConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.database.queryTimeoutSeconds());
            statement.setString(1, like);
            statement.setString(2, trimmed);
            statement.setString(3, ip);
            statement.setInt(4, clampLimit(limit));
            return records(statement);
        }
    }

    @Override
    public List<VelocityPunishmentRecord> searchByIp(String ip, int limit) throws SQLException {
        String sql = "SELECT * FROM punishments WHERE target_ip = ? ORDER BY id DESC LIMIT ?";
        try (Connection connection = this.database.getWebConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.database.queryTimeoutSeconds());
            statement.setString(1, PunishmentRecord.normalizeIp(ip));
            statement.setInt(2, clampLimit(limit));
            return records(statement);
        }
    }

    @Override
    public Map<String, Object> stats() throws SQLException {
        StatsCache cached = this.statsCache;
        long now = System.currentTimeMillis();
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.stats();
        }
        Map<String, Object> loaded = loadStats();
        this.statsCache = new StatsCache(now + DEFAULT_STATS_CACHE_MS, loaded);
        return loaded;
    }

    @Override
    public boolean ping() throws SQLException {
        return this.database.ping();
    }

    @Override
    public String databaseLabel() {
        return this.database.databaseLabel();
    }

    @Override
    public String degradationReason() {
        return this.database.degradationReason();
    }

    private Map<String, Object> loadStats() throws SQLException {
        String sql = """
                SELECT
                  COUNT(*) AS total,
                  COALESCE(SUM(CASE WHEN active = 1 AND (expires_at IS NULL OR expires_at > ?) THEN 1 ELSE 0 END), 0)
                      AS active_count,
                  COALESCE(SUM(CASE WHEN type IN %s THEN 1 ELSE 0 END), 0) AS ban_count,
                  COALESCE(SUM(CASE WHEN type IN %s THEN 1 ELSE 0 END), 0) AS mute_count,
                  COALESCE(SUM(CASE WHEN type IN %s THEN 1 ELSE 0 END), 0) AS warning_count,
                  COALESCE(SUM(CASE WHEN type IN %s THEN 1 ELSE 0 END), 0) AS kick_count,
                  MAX(created_at) AS latest_at
                FROM punishments
                """.formatted(
                PunishmentKind.BAN_TYPES_SQL,
                PunishmentKind.MUTE_TYPES_SQL,
                PunishmentKind.WARNING_TYPES_SQL,
                PunishmentKind.KICK_TYPE_SQL);
        try (Connection connection = this.database.getWebConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.database.queryTimeoutSeconds());
            statement.setLong(1, System.currentTimeMillis());
            try (ResultSet result = statement.executeQuery()) {
                Map<String, Object> stats = new LinkedHashMap<>();
                if (result.next()) {
                    stats.put("total", result.getLong("total"));
                    stats.put("active", result.getLong("active_count"));
                    stats.put("bans", result.getLong("ban_count"));
                    stats.put("mutes", result.getLong("mute_count"));
                    stats.put("warnings", result.getLong("warning_count"));
                    stats.put("kicks", result.getLong("kick_count"));
                    long latestAt = result.getLong("latest_at");
                    stats.put("latestAt", result.wasNull() ? null : latestAt);
                }
                return stats;
            }
        }
    }

    private static List<VelocityPunishmentRecord> records(PreparedStatement statement) throws SQLException {
        List<VelocityPunishmentRecord> records = new ArrayList<>();
        try (ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                records.add(VelocityPunishmentRecord.from(result));
            }
        }
        return records;
    }

    /** 单一入口：所有查询的分页上限都在这里收敛到 1..100。 */
    static int clampLimit(int limit) {
        return Math.max(MIN_LIMIT, Math.min(limit, MAX_LIMIT));
    }

    /** 转义 LIKE 通配符，配合 SQL 中的 {@code ESCAPE '\'} 使用。 */
    static String escapeLike(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 8);
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\\' || character == '%' || character == '_') {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    /** IPv4/IPv6 形式的查询按 IP 精确匹配，避免 {@code LIKE '%1%'} 命中大量无关记录。 */
    static boolean looksLikeIp(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        if (value.indexOf(':') >= 0) {
            // 合法 IPv6 至少包含两个冒号（压缩形式如 ::1 / 2001:db8::1 也满足）。
            int firstColon = value.indexOf(':');
            return value.indexOf(' ', firstColon) < 0
                    && value.indexOf(':', firstColon + 1) >= 0
                    && IPV6.matcher(value).matches();
        }
        if (!IPV4.matcher(value).matches()) {
            return false;
        }
        for (String part : value.split("\\.")) {
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

    private record StatsCache(long expiresAtMillis, Map<String, Object> stats) {
    }
}
