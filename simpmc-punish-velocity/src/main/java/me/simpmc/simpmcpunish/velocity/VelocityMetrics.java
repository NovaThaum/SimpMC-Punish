package me.simpmc.simpmcpunish.velocity;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 轻量运行指标，供 {@code GET /api/metrics} 以 Prometheus 文本格式暴露。
 *
 * <p>所有计数使用 {@link LongAdder}/{@link AtomicLong}，请求热路径上只有一次原子自增，
 * 不产生额外对象；渲染时才分配一次响应字符串。</p>
 */
public final class VelocityMetrics {
    /** Prometheus 文本格式（第 4 版）对应的 Content-Type。 */
    public static final String PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private final LongAdder loginsChecked = new LongAdder();
    private final LongAdder loginsDenied = new LongAdder();
    private final LongAdder databaseErrors = new LongAdder();
    private final AtomicLong snapshotSize = new AtomicLong();
    private final AtomicLong snapshotRefreshNanos = new AtomicLong();
    private final ConcurrentHashMap<Integer, LongAdder> webRequests = new ConcurrentHashMap<>();

    public void loginChecked() {
        this.loginsChecked.increment();
    }

    public void loginDenied() {
        this.loginsDenied.increment();
    }

    public void databaseError() {
        this.databaseErrors.increment();
    }

    /** 记录一次成功加载的封禁快照（条数与耗时）。 */
    public void snapshot(int size, long refreshNanos) {
        this.snapshotSize.set(Math.max(0, size));
        this.snapshotRefreshNanos.set(Math.max(0L, refreshNanos));
    }

    public long snapshotSize() {
        return this.snapshotSize.get();
    }

    public double snapshotRefreshSeconds() {
        return this.snapshotRefreshNanos.get() / 1_000_000_000.0d;
    }

    /** 记录一次 HTTP 响应状态码。 */
    public void webRequest(int status) {
        this.webRequests.computeIfAbsent(status, ignored -> new LongAdder()).increment();
    }

    /** 渲染完整的 Prometheus 文本（每次调用只分配一个字符串）。 */
    public String render() {
        Map<Integer, Long> statuses = new TreeMap<>();
        this.webRequests.forEach((status, counter) -> statuses.put(status, counter.sum()));
        return render(this.loginsChecked.sum(), this.loginsDenied.sum(), this.databaseErrors.sum(),
                this.snapshotSize.get(), this.snapshotRefreshNanos.get(), statuses);
    }

    /**
     * 纯函数版本的指标渲染，便于单元测试。
     *
     * @param snapshotRefreshNanos 最近一次快照刷新耗时（纳秒），未刷新时为 0
     * @param webStatuses          各 HTTP 状态码的累计次数
     */
    static String render(long loginsChecked, long loginsDenied, long databaseErrors,
                         long snapshotSize, long snapshotRefreshNanos, Map<Integer, Long> webStatuses) {
        StringBuilder out = new StringBuilder(768);
        out.append("# HELP simpmc_logins_checked_total 登录时执行的处罚检查次数\n");
        out.append("# TYPE simpmc_logins_checked_total counter\n");
        out.append("simpmc_logins_checked_total ").append(loginsChecked).append('\n');
        out.append("# HELP simpmc_logins_denied_total 因处罚被拒绝的登录次数\n");
        out.append("# TYPE simpmc_logins_denied_total counter\n");
        out.append("simpmc_logins_denied_total ").append(loginsDenied).append('\n');
        out.append("# HELP simpmc_db_errors_total 数据库访问错误次数\n");
        out.append("# TYPE simpmc_db_errors_total counter\n");
        out.append("simpmc_db_errors_total ").append(databaseErrors).append('\n');
        out.append("# HELP simpmc_snapshot_size 当前活动封禁快照条数\n");
        out.append("# TYPE simpmc_snapshot_size gauge\n");
        out.append("simpmc_snapshot_size ").append(snapshotSize).append('\n');
        out.append("# HELP simpmc_snapshot_refresh_seconds 最近一次封禁快照加载耗时（秒）\n");
        out.append("# TYPE simpmc_snapshot_refresh_seconds gauge\n");
        out.append("simpmc_snapshot_refresh_seconds{quantile=\"last\"} ")
                .append(String.format(Locale.ROOT, "%.6f", snapshotRefreshNanos / 1_000_000_000.0d))
                .append('\n');
        out.append("# HELP simpmc_web_requests_total 管理面板 HTTP 响应次数（按状态码）\n");
        out.append("# TYPE simpmc_web_requests_total counter\n");
        Map<Integer, Long> statuses = new TreeMap<>();
        statuses.put(200, 0L);
        statuses.put(401, 0L);
        statuses.put(429, 0L);
        statuses.put(500, 0L);
        if (webStatuses != null) {
            webStatuses.forEach((status, count) -> statuses.merge(status, count == null ? 0L : count, Long::sum));
        }
        statuses.forEach((status, count) -> out.append("simpmc_web_requests_total{status=\"")
                .append(status)
                .append("\"} ")
                .append(count)
                .append('\n'));
        return out.toString();
    }
}