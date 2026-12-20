package me.simpmc.simpmcpunish.velocity;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 管理面板查询 SQL 的纯构造器。
 *
 * <p>所有用户输入都通过 {@code ?} 占位符绑定，SQL 文本只由常量与类型名拼接，
 * 因此可以安全地单独做单元测试（断言 SQL 形状与参数顺序）。</p>
 */
final class PunishmentSql {
    private PunishmentSql() {
    }

    /**
     * 构造过滤查询。
     *
     * @param nowMillis 当前时间（毫秒），用于 active/expired 判定
     * @param maxRows   行数上限（会被收敛到 1..{@link PunishmentQueryFilter#MAX_EXPORT_ROWS}）
     */
    static Query filtered(PunishmentQueryFilter filter, long nowMillis, int maxRows) {
        StringBuilder sql = new StringBuilder(256).append("SELECT * FROM punishments WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>(8);
        if (filter.query() != null) {
            // 与旧搜索接口保持一致：名称模糊匹配 + UUID/IP 精确匹配。
            sql.append(" AND (target_name_lower LIKE ? ESCAPE '\\\\' OR target_uuid = ? OR target_ip = ?)");
            String like = "%" + VelocityPunishmentRepository.escapeLike(
                    filter.query().toLowerCase(Locale.ROOT)) + "%";
            parameters.add(like);
            parameters.add(filter.query());
            parameters.add(VelocityPunishmentRepository.looksLikeIp(filter.query())
                    ? PunishmentRecord.normalizeIp(filter.query())
                    : null);
        }
        if (filter.ip() != null) {
            sql.append(" AND target_ip = ?");
            parameters.add(PunishmentRecord.normalizeIp(filter.ip()));
        }
        switch (filter.status()) {
            case ACTIVE -> {
                sql.append(" AND active = 1 AND (expires_at IS NULL OR expires_at > ?)");
                parameters.add(nowMillis);
            }
            case EXPIRED -> {
                // 到达封禁时长的记录会被 Paper 端标记为 active=0 但永久保留，
                // 因此这里只按到期时间判断，不能要求 active=1。
                sql.append(" AND expires_at IS NOT NULL AND expires_at <= ?");
                parameters.add(nowMillis);
            }
            case REMOVED -> {
                // 只表示“到期前被管理员手动解除”的记录；自然过期的记录归入 EXPIRED。
                sql.append(" AND active = 0 AND (expires_at IS NULL OR expires_at > ?)");
                parameters.add(nowMillis);
            }
            case ANY -> {
                // 不过滤状态。
            }
        }
        if (!filter.types().isEmpty()) {
            sql.append(" AND type IN (");
            boolean first = true;
            for (String typeName : filter.typeNames()) {
                if (!first) {
                    sql.append(", ");
                }
                sql.append('?');
                parameters.add(typeName);
                first = false;
            }
            sql.append(')');
        }
        if (filter.beforeId() > 0L) {
            sql.append(" AND id < ?");
            parameters.add(filter.beforeId());
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        parameters.add(clampRows(maxRows));
        // 参数里允许出现 null（精确匹配 IP 的占位符），因此不能用 List.copyOf。
        return new Query(sql.toString(), java.util.Collections.unmodifiableList(parameters));
    }

    /** 按参数列表顺序绑定占位符。 */
    static void bind(PreparedStatement statement, List<Object> parameters) throws SQLException {
        for (int index = 0; index < parameters.size(); index++) {
            Object parameter = parameters.get(index);
            int position = index + 1;
            if (parameter == null) {
                statement.setObject(position, null);
            } else if (parameter instanceof Long value) {
                statement.setLong(position, value);
            } else if (parameter instanceof Integer value) {
                statement.setInt(position, value);
            } else {
                statement.setString(position, String.valueOf(parameter));
            }
        }
    }

    static int clampRows(int maxRows) {
        return Math.max(1, Math.min(maxRows, PunishmentQueryFilter.MAX_EXPORT_ROWS));
    }

    /** SQL 文本与按顺序绑定的参数。 */
    record Query(String sql, List<Object> parameters) {
    }
}
