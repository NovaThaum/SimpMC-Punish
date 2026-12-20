package me.simpmc.simpmcpunish.velocity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

/**
 * 管理面板展示用的处罚记录（扁平结构，直接序列化为 JSON）。
 *
 * @param typeName 由 {@link PunishmentKind} 统一映射的中文名称；空类型为“未知”
 */
public record VelocityPunishmentRecord(
        int id,
        String targetUuid,
        String targetName,
        String targetIp,
        String staffUuid,
        String staffName,
        String type,
        String typeName,
        String reason,
        long createdAt,
        Long expiresAt,
        boolean active,
        boolean expired,
        String removedByName,
        Long removedAt,
        String removeReason) {

    public static VelocityPunishmentRecord from(ResultSet result) throws SQLException {
        Long expiresAt = nullableLong(result, "expires_at");
        String type = result.getString("type");
        return new VelocityPunishmentRecord(
                result.getInt("id"),
                result.getString("target_uuid"),
                result.getString("target_name"),
                result.getString("target_ip"),
                result.getString("staff_uuid"),
                result.getString("staff_name"),
                type,
                PunishmentKind.displayNameOrRaw(type),
                result.getString("reason"),
                result.getLong("created_at"),
                expiresAt,
                result.getInt("active") == 1,
                expiresAt != null && expiresAt <= Instant.now().toEpochMilli(),
                result.getString("removed_by_name"),
                nullableLong(result, "removed_at"),
                result.getString("remove_reason"));
    }

    private static Long nullableLong(ResultSet result, String column) throws SQLException {
        long value = result.getLong(column);
        return result.wasNull() ? null : value;
    }
}