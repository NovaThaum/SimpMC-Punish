package me.simpmc.simpmcpunish.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logger wrapper that collapses repeated failures into one line per window.
 *
 * <p>During a database outage the punishment listeners used to print one stack
 * trace per login or chat line, which could produce thousands of lines per
 * minute and bury the first (useful) error. Every distinct {@code key} is logged
 * at most once per {@link #intervalMillis}, with a suppressed counter appended
 * when messages were dropped.</p>
 */
public final class RateLimitedLogger {
    private final Logger logger;
    private final long intervalMillis;
    private final Map<String, State> states = new ConcurrentHashMap<>();

    public RateLimitedLogger(Logger logger, long intervalMillis) {
        this.logger = logger;
        this.intervalMillis = Math.max(1000L, intervalMillis);
    }

    public void warning(String key, String message, Throwable error) {
        this.log(Level.WARNING, key, message, error);
    }

    public void error(String key, String message, Throwable error) {
        this.log(Level.SEVERE, key, message, error);
    }

    private void log(Level level, String key, String message, Throwable error) {
        State state = this.states.computeIfAbsent(key, ignored -> new State());
        long now = System.currentTimeMillis();
        long last = state.lastLoggedAt.get();
        if (now - last < this.intervalMillis && !state.lastLoggedAt.compareAndSet(last, now)) {
            state.suppressed.incrementAndGet();
            return;
        }
        long suppressed = state.suppressed.getAndSet(0L);
        String suffix = suppressed > 0L ? "（已省略 " + suppressed + " 条同类日志）" : "";
        if (error == null) {
            this.logger.log(level, message + suffix);
        } else {
            this.logger.log(level, message + suffix, error);
        }
    }

    /** Returns how many messages were suppressed for {@code key} so tests can assert the behaviour. */
    long suppressedFor(String key) {
        State state = this.states.get(key);
        return state == null ? 0L : state.suppressed.get();
    }

    private static final class State {
        private final AtomicLong lastLoggedAt = new AtomicLong();
        private final AtomicLong suppressed = new AtomicLong();
    }
}
