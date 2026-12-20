package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VelocityMetricsTest {
    @Test
    void renderContainsEveryPrometheusSeries() {
        Map<Integer, Long> statuses = new LinkedHashMap<>();
        statuses.put(200, 12L);
        statuses.put(401, 3L);
        statuses.put(429, 1L);

        String text = VelocityMetrics.render(7L, 2L, 5L, 42L, 1_500_000L, statuses);

        assertTrue(text.contains("# TYPE simpmc_logins_checked_total counter"));
        assertTrue(text.contains("simpmc_logins_checked_total 7\n"));
        assertTrue(text.contains("simpmc_logins_denied_total 2\n"));
        assertTrue(text.contains("simpmc_db_errors_total 5\n"));
        assertTrue(text.contains("simpmc_snapshot_size 42\n"));
        assertTrue(text.contains("simpmc_snapshot_refresh_seconds{quantile=\"last\"} 0.001500\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"200\"} 12\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"401\"} 3\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"429\"} 1\n"));
        // 未出现的状态仍以 0 暴露，面板刚启动时图表不会缺序列。
        assertTrue(text.contains("simpmc_web_requests_total{status=\"500\"} 0\n"));
    }

    @Test
    void countersAccumulateAndSnapshotReflectsLastRefresh() {
        VelocityMetrics metrics = new VelocityMetrics();
        metrics.loginChecked();
        metrics.loginChecked();
        metrics.loginDenied();
        metrics.databaseError();
        metrics.webRequest(200);
        metrics.webRequest(401);
        metrics.snapshot(9, 2_000_000L);

        String first = metrics.render();

        assertTrue(first.contains("simpmc_logins_checked_total 2\n"));
        assertTrue(first.contains("simpmc_logins_denied_total 1\n"));
        assertTrue(first.contains("simpmc_db_errors_total 1\n"));
        assertTrue(first.contains("simpmc_snapshot_size 9\n"));
        assertTrue(first.contains("simpmc_snapshot_refresh_seconds{quantile=\"last\"} 0.002000\n"));
        assertTrue(first.contains("simpmc_web_requests_total{status=\"200\"} 1\n"));
        assertTrue(first.contains("simpmc_web_requests_total{status=\"401\"} 1\n"));

        metrics.snapshot(0, 0L);
        assertEquals(0L, metrics.snapshotSize());
        assertEquals(0.0d, metrics.snapshotRefreshSeconds());
    }

    @Test
    void renderingWithoutStatusesStillExposesUsefulDefaults() {
        String text = VelocityMetrics.render(0L, 0L, 0L, 0L, 0L, Map.of());

        assertTrue(text.contains("simpmc_web_requests_total{status=\"200\"} 0\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"401\"} 0\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"429\"} 0\n"));
        assertTrue(text.contains("simpmc_web_requests_total{status=\"500\"} 0\n"));
        assertTrue(text.contains("simpmc_snapshot_refresh_seconds{quantile=\"last\"} 0.000000\n"));
    }
}