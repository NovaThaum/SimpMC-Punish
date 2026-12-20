package me.simpmc.simpmcpunish.service;

/**
 * Retention and scheduling configuration for {@link MaintenanceService}.
 *
 * @param retentionDays             delete inactive rows older than this many days; {@code 0} disables pruning
 * @param expiryCheckIntervalSeconds interval between maintenance sweeps; at least 10 seconds
 * @param pruneBatch                maximum rows deleted per sweep; must be positive
 */
public record MaintenanceSettings(int retentionDays, int expiryCheckIntervalSeconds, int pruneBatch) {
    /** Batch size used by the original hard-coded maintenance task. */
    public static final int DEFAULT_PRUNE_BATCH = 500;

    public MaintenanceSettings {
        if (retentionDays < 0) {
            throw new IllegalArgumentException("保留天数不能为负数: " + retentionDays);
        }
        if (expiryCheckIntervalSeconds < 10) {
            throw new IllegalArgumentException("过期检查间隔不能小于 10 秒: " + expiryCheckIntervalSeconds);
        }
        if (pruneBatch <= 0) {
            throw new IllegalArgumentException("每轮清理数量必须大于 0: " + pruneBatch);
        }
    }
}