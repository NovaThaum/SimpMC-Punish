package me.simpmc.simpmcpunish.velocity;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * 管理面板需要的只读查询接口。
 *
 * <p>把面板与 {@link VelocityDatabase} 解耦，测试时可以传入桩实现，
 * 无需启动真实 MySQL。生产实现是 {@link VelocityPunishmentRepository}。</p>
 */
public interface PunishmentQueryService {
    /** 最近处罚记录；limit 由实现钳制到 1..100。 */
    List<VelocityPunishmentRecord> recent(int limit) throws SQLException;

    /** 最近处罚记录（键集分页）；beforeId 为 0 表示第一页。 */
    default List<VelocityPunishmentRecord> recent(int limit, long beforeId) throws SQLException {
        return recent(limit);
    }

    /** 按玩家名 / UUID / IP 模糊搜索；limit 由实现钳制到 1..100。 */
    List<VelocityPunishmentRecord> search(String query, int limit) throws SQLException;

    /** 按 IP 精确搜索。 */
    List<VelocityPunishmentRecord> searchByIp(String ip, int limit) throws SQLException;

    /**
     * 通用的过滤查询：关键字/IP/状态/类型 + 键集分页。
     *
     * <p>默认实现退化为旧接口，自定义实现（如测试桩）只需覆盖自己关心的部分。</p>
     */
    default List<VelocityPunishmentRecord> query(PunishmentQueryFilter filter) throws SQLException {
        if (filter.ip() != null) {
            return searchByIp(filter.ip(), filter.limit());
        }
        if (filter.query() != null) {
            return search(filter.query(), filter.limit());
        }
        return recent(filter.limit(), filter.beforeId());
    }

    /** 导出用查询：最多返回 maxRows 行（由实现收敛到 1..5000）。 */
    default List<VelocityPunishmentRecord> export(PunishmentQueryFilter filter, int maxRows) throws SQLException {
        return query(filter.withLimit(maxRows));
    }

    /** 面板统计信息。 */
    Map<String, Object> stats() throws SQLException;

    /** 数据库健康检查（SELECT 1）。 */
    boolean ping() throws SQLException;

    /** 面板展示的数据库类型名称。 */
    String databaseLabel();

    /** 数据库降级原因；为 {@code null} 表示健康。 */
    default String degradationReason() {
        return null;
    }
}