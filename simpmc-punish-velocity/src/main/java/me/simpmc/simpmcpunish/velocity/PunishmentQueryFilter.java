package me.simpmc.simpmcpunish.velocity;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理面板查询过滤器（来自 URL 查询参数），并负责全部参数校验。
 *
 * <p>校验集中在这里而不是 HTTP 层，因此可以用纯单元测试覆盖所有非法输入。
 * 非法参数抛出 {@link IllegalArgumentException}，消息为面向用户的中文提示。</p>
 *
 * @param query    玩家名 / UUID / IP 模糊搜索关键字；无则为 {@code null}
 * @param ip       精确 IP 过滤；无则为 {@code null}
 * @param status   状态过滤，{@link Status#ANY} 表示不过滤
 * @param types    类型过滤（空集合表示不过滤）
 * @param beforeId 键集分页游标：只返回 {@code id < beforeId} 的记录；0 表示第一页
 * @param limit    返回条数上限（1..100）
 */
public record PunishmentQueryFilter(
        String query,
        String ip,
        Status status,
        Set<PunishmentKind> types,
        long beforeId,
        int limit) {

    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 100;
    /** 导出 CSV 的硬上限，避免一次请求把整张表读进内存。 */
    public static final int MAX_EXPORT_ROWS = 5000;
    public static final int MAX_QUERY_LENGTH = 64;
    public static final int DEFAULT_RECENT_LIMIT = 30;
    public static final int DEFAULT_SEARCH_LIMIT = 50;

    /**
     * 状态过滤值：{@link #ACTIVE} = 生效中；{@link #EXPIRED} = 已到封禁时长
     * （含 Paper 端已标记为 inactive 的自动过期记录）；{@link #REMOVED} = 到期前被手动解除。
     */
    public enum Status {
        ANY,
        ACTIVE,
        EXPIRED,
        REMOVED;

        static Status parse(String raw) {
            if (raw == null) {
                return ANY;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "" -> ANY;
                case "active" -> ACTIVE;
                case "expired" -> EXPIRED;
                case "removed" -> REMOVED;
                default -> throw new IllegalArgumentException("status 仅支持 active、expired 或 removed。");
            };
        }
    }

    public PunishmentQueryFilter {
        query = query == null || query.isBlank() ? null : query.trim();
        ip = ip == null || ip.isBlank() ? null : ip.trim();
        status = status == null ? Status.ANY : status;
        types = types == null || types.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(types));
        beforeId = Math.max(0L, beforeId);
        limit = Math.max(MIN_LIMIT, Math.min(limit, MAX_LIMIT));
    }

    /** 解析所有过滤参数，任何非法值都会抛出 {@link IllegalArgumentException}。 */
    public static PunishmentQueryFilter parse(Map<String, String> parameters, int defaultLimit) {
        Map<String, String> source = parameters == null ? Map.of() : parameters;
        int limit = parseLimit(source.get("limit"), defaultLimit);
        long beforeId = parseBeforeId(source.get("beforeId"));
        Status status = Status.parse(source.get("status"));
        Set<PunishmentKind> types = parseTypes(source.get("type"));
        String query = parseText(source.get("query"), "搜索关键字过长（最多 64 个字符）。");
        String ip = parseText(source.get("ip"), "IP 地址长度不能超过 64 个字符。");
        return new PunishmentQueryFilter(query, ip, status, types, beforeId, limit);
    }

    private static int parseLimit(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return Math.max(MIN_LIMIT, Math.min(fallback, MAX_LIMIT));
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            if (parsed < MIN_LIMIT || parsed > MAX_LIMIT) {
                throw new IllegalArgumentException("limit 必须是 1 到 100 之间的整数。");
            }
            return parsed;
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("limit 必须是 1 到 100 之间的整数。");
        }
    }

    private static long parseBeforeId(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed <= 0L) {
                throw new IllegalArgumentException("beforeId 必须是大于 0 的整数。");
            }
            return parsed;
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("beforeId 必须是大于 0 的整数。");
        }
    }

    private static Set<PunishmentKind> parseTypes(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<PunishmentKind> kinds = EnumSet.noneOf(PunishmentKind.class);
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            PunishmentKind kind = PunishmentKind.from(trimmed);
            if (kind == null) {
                throw new IllegalArgumentException("未知的处罚类型: " + trimmed + "。");
            }
            kinds.add(kind);
        }
        if (kinds.isEmpty()) {
            return Set.of();
        }
        // 保持稳定顺序，SQL 占位符与测试断言才可预测。
        return Collections.unmodifiableSet(new LinkedHashSet<>(EnumSet.copyOf(kinds)));
    }

    private static String parseText(String raw, String tooLongMessage) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException(tooLongMessage);
        }
        return trimmed;
    }

    /** 是否至少提供了一个筛选条件（用于 search 接口拒绝空查询）。 */
    public boolean hasCriteria() {
        return this.query != null || this.ip != null || this.status != Status.ANY || !this.types.isEmpty();
    }

    /** 是否提供了关键字/IP（旧的 search 接口要求二者之一）。 */
    public boolean hasSearchText() {
        return this.query != null || this.ip != null;
    }

    /** 返回替换了 limit 的新过滤器（导出时用于收敛行数上限）。 */
    public PunishmentQueryFilter withLimit(int newLimit) {
        return new PunishmentQueryFilter(this.query, this.ip, this.status, this.types, this.beforeId, newLimit);
    }

    /** 类型名列表，供 SQL 或前端展示使用。 */
    public java.util.List<String> typeNames() {
        return this.types.stream().map(Enum::name).toList();
    }
}
