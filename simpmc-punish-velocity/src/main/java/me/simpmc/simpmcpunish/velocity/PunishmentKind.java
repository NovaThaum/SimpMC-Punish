package me.simpmc.simpmcpunish.velocity;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * 处罚类型到中文名称的唯一映射，同时提供 SQL 中使用的类型列表。
 *
 * <p>Paper 端 {@code PunishmentType} 与本模块必须保持一致；这里集中维护，
 * 避免记录、审计日志和统计 SQL 各写一份 switch。</p>
 */
enum PunishmentKind {
    BAN("永久封禁"),
    TEMPBAN("临时封禁"),
    BANIP("IP 封禁"),
    TEMPBANIP("临时 IP 封禁"),
    MUTE("永久禁言"),
    TEMPMUTE("临时禁言"),
    MUTEIP("IP 禁言"),
    TEMPMUTEIP("临时 IP 禁言"),
    WARN("警告"),
    TEMPWARN("临时警告"),
    KICK("踢出");

    /** 封禁类（会使玩家无法进入代理/后端）。 */
    static final String BAN_TYPES_SQL = sqlIn(BAN, TEMPBAN, BANIP, TEMPBANIP);
    /** 禁言类。 */
    static final String MUTE_TYPES_SQL = sqlIn(MUTE, TEMPMUTE, MUTEIP, TEMPMUTEIP);
    /** 警告类。 */
    static final String WARNING_TYPES_SQL = sqlIn(WARN, TEMPWARN);
    /** 踢出类。 */
    static final String KICK_TYPE_SQL = sqlIn(KICK);
    /** 玩家封禁类。 */
    static final String PLAYER_BAN_TYPES_SQL = sqlIn(BAN, TEMPBAN);
    /** IP 封禁类。 */
    static final String IP_BAN_TYPES_SQL = sqlIn(BANIP, TEMPBANIP);

    private final String displayName;

    PunishmentKind(String displayName) {
        this.displayName = displayName;
    }

    String displayName() {
        return this.displayName;
    }

    /** 按数据库中的类型字符串解析，未知或空值返回 {@code null}。 */
    static PunishmentKind from(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        String normalized = type.trim().toUpperCase(Locale.ROOT);
        for (PunishmentKind kind : values()) {
            if (kind.name().equals(normalized)) {
                return kind;
            }
        }
        return null;
    }

    /** 返回中文名称；空类型返回“未知”，未知类型原样返回，便于排查脏数据。 */
    static String displayNameOrRaw(String type) {
        PunishmentKind kind = from(type);
        return kind == null ? defaultValue(type) : kind.displayName();
    }

    private static String defaultValue(String type) {
        return type == null || type.isBlank() ? "未知" : type;
    }

    private static String sqlIn(PunishmentKind... kinds) {
        return Arrays.stream(kinds)
                .map(kind -> "'" + kind.name() + "'")
                .collect(Collectors.joining(", ", "(", ")"));
    }
}