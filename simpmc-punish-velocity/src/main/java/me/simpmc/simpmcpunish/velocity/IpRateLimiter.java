package me.simpmc.simpmcpunish.velocity;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * 简单的每 IP 令牌桶限流器，用于保护管理面板。
 *
 * <p>桶状态用不可变对象 + CAS 更新，避免在请求热路径上加锁；
 * 空闲桶会按批清理，桶数量有硬上限，不会无限增长。</p>
 */
final class IpRateLimiter {
    private static final int PRUNE_EVERY = 512;
    private static final int MAX_BUCKETS = 4096;
    private static final long IDLE_NANOS = TimeUnit.MINUTES.toNanos(5);

    private final int permitsPerSecond;
    private final int burst;
    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong requestCounter = new AtomicLong();

    IpRateLimiter(int permitsPerSecond, int burst) {
        this(permitsPerSecond, burst, System::nanoTime);
    }

    IpRateLimiter(int permitsPerSecond, int burst, LongSupplier nanoClock) {
        this.permitsPerSecond = permitsPerSecond;
        this.burst = Math.max(1, burst);
        this.nanoClock = nanoClock;
    }

    /** @return true 表示放行，false 表示应返回 429。 */
    boolean tryAcquire(String key) {
        if (this.permitsPerSecond <= 0) {
            return true;
        }
        long now = this.nanoClock.getAsLong();
        if ((this.requestCounter.incrementAndGet() & (PRUNE_EVERY - 1)) == 0) {
            prune(now);
        }
        String bucketKey = key == null ? "unknown" : key;
        Bucket bucket = this.buckets.computeIfAbsent(bucketKey, ignored -> new Bucket(now, this.burst));
        return bucket.tryAcquire(now, this.burst, this.permitsPerSecond / 1_000_000_000.0);
    }

    private void prune(long now) {
        this.buckets.entrySet().removeIf(entry -> now - entry.getValue().lastActivityNanos() > IDLE_NANOS);
        if (this.buckets.size() > MAX_BUCKETS) {
            // 极端情况下（海量来源 IP）宁可短暂重置限流状态，也不能让内存无界增长。
            this.buckets.clear();
        }
    }

    private static final class Bucket {
        private record State(double tokens, long lastRefillNanos, long lastActivityNanos) {
        }

        private final AtomicReference<State> state;

        private Bucket(long now, int burst) {
            this.state = new AtomicReference<>(new State(burst, now, now));
        }

        private long lastActivityNanos() {
            return this.state.get().lastActivityNanos();
        }

        private boolean tryAcquire(long now, int burst, double tokensPerNano) {
            while (true) {
                State current = this.state.get();
                double tokens = Math.min(burst, current.tokens() + (now - current.lastRefillNanos()) * tokensPerNano);
                if (tokens < 1.0) {
                    if (this.state.compareAndSet(current, new State(tokens, now, now))) {
                        return false;
                    }
                    continue;
                }
                if (this.state.compareAndSet(current, new State(tokens - 1.0, now, now))) {
                    return true;
                }
            }
        }
    }
}