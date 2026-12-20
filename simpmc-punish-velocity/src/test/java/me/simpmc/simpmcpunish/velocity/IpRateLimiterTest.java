package me.simpmc.simpmcpunish.velocity;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpRateLimiterTest {
    @Test
    void burstIsBoundedAndRefillsOverTime() {
        AtomicLong clock = new AtomicLong();
        IpRateLimiter limiter = new IpRateLimiter(20, 40, clock::get);

        for (int request = 0; request < 40; request++) {
            assertTrue(limiter.tryAcquire("192.0.2.1"), "突发额度内应放行第 " + request + " 个请求");
        }
        assertFalse(limiter.tryAcquire("192.0.2.1"));

        // 20 令牌/秒 => 50ms 补充 1 个令牌。
        clock.addAndGet(50_000_000L);
        assertTrue(limiter.tryAcquire("192.0.2.1"));
        assertFalse(limiter.tryAcquire("192.0.2.1"));
    }

    @Test
    void bucketsAreIsolatedPerIp() {
        AtomicLong clock = new AtomicLong();
        IpRateLimiter limiter = new IpRateLimiter(20, 1, clock::get);

        assertTrue(limiter.tryAcquire("192.0.2.1"));
        assertFalse(limiter.tryAcquire("192.0.2.1"));
        assertTrue(limiter.tryAcquire("192.0.2.2"));
    }

    @Test
    void nonPositiveRateDisablesLimiting() {
        AtomicLong clock = new AtomicLong();
        IpRateLimiter limiter = new IpRateLimiter(0, 1, clock::get);

        for (int request = 0; request < 100; request++) {
            assertTrue(limiter.tryAcquire("192.0.2.1"));
        }
    }
}