package me.simpmc.simpmcpunish.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.Punishment;

/**
 * Short lived cache in front of the punishment database.
 *
 * <p>Positive entries (an active punishment) live for {@code cache.expiry-minutes}
 * and negative entries (no punishment) only for {@code cache.negative-expiry-seconds}
 * so that punishments created by another server become visible quickly.</p>
 *
 * <p>Every write or invalidation bumps {@link #epoch()}. Readers capture the epoch
 * before querying the database and only store their result when the epoch is
 * unchanged, which prevents an in-flight read from resurrecting a stale value
 * that was invalidated by a concurrent unban.</p>
 */
public class CacheManager {
    private final Cache<UUID, Optional<Punishment>> banCache;
    private final Cache<UUID, Optional<Punishment>> muteCache;
    private final Cache<String, Optional<Punishment>> ipBanCache;
    private final Cache<String, Optional<Punishment>> ipMuteCache;
    private final AtomicLong epoch = new AtomicLong();

    private int banExpiryMinutes = 10;
    private int banNegativeExpirySeconds = 5;
    private int muteCacheExpirySeconds = 5;
    private int muteNegativeExpirySeconds = 15;
    private int maxSize = 1000;

    public CacheManager(SimpMCPunish plugin) {
        this(plugin.getConfig().getInt("cache.expiry-minutes", 10),
                plugin.getConfig().getInt("cache.negative-expiry-seconds", 5),
                plugin.getConfig().getInt("cache.mute-expiry-seconds", 5),
                plugin.getConfig().getInt("cache.mute-negative-expiry-seconds", 15),
                plugin.getConfig().getInt("cache.max-size", 1000));
        plugin.getLogger().info("缓存管理器已初始化（最大数量: " + this.maxSize
                + "，处罚缓存: " + this.banExpiryMinutes + " 分钟，未处罚缓存: "
                + this.banNegativeExpirySeconds + " 秒，禁言缓存: " + this.muteCacheExpirySeconds + " 秒，"
                + "未禁言缓存: " + this.muteNegativeExpirySeconds + " 秒）");
    }

    /** Testable constructor: same cache layout without a running plugin instance. */
    public CacheManager(int banExpiryMinutes, int banNegativeExpirySeconds, int muteExpirySeconds,
                        int muteNegativeExpirySeconds, int maxSize) {
        this.banExpiryMinutes = Math.max(1, banExpiryMinutes);
        this.banNegativeExpirySeconds = Math.max(1, banNegativeExpirySeconds);
        this.muteCacheExpirySeconds = Math.max(1, muteExpirySeconds);
        this.muteNegativeExpirySeconds = Math.max(1, muteNegativeExpirySeconds);
        this.maxSize = Math.max(16, maxSize);
        this.banCache = this.build(this.banExpiryMinutes, this.banNegativeExpirySeconds);
        this.muteCache = this.build(this.muteCacheExpirySeconds, this.muteNegativeExpirySeconds);
        this.ipBanCache = this.buildIp(this.banExpiryMinutes, this.banNegativeExpirySeconds);
        this.ipMuteCache = this.buildIp(this.muteCacheExpirySeconds, this.muteNegativeExpirySeconds);
    }

    /** Re-reads {@code cache.*} from the plugin configuration. Requires a restart. */
    public void applyConfig(SimpMCPunish plugin) {
        this.banExpiryMinutes = Math.max(1, plugin.getConfig().getInt("cache.expiry-minutes", 10));
        this.banNegativeExpirySeconds = Math.max(1, plugin.getConfig().getInt("cache.negative-expiry-seconds", 5));
        this.muteCacheExpirySeconds = Math.max(1, plugin.getConfig().getInt("cache.mute-expiry-seconds", 5));
        this.muteNegativeExpirySeconds = Math.max(1,
                plugin.getConfig().getInt("cache.mute-negative-expiry-seconds", 15));
        this.maxSize = Math.max(16, plugin.getConfig().getInt("cache.max-size", 1000));
    }

    private Cache<UUID, Optional<Punishment>> build(int positiveMinutes, int negativeSeconds) {
        long positiveNanos = TimeUnit.MINUTES.toNanos(positiveMinutes);
        long negativeNanos = TimeUnit.SECONDS.toNanos(negativeSeconds);
        Expiry<UUID, Optional<Punishment>> expiry = new Expiry<>() {
            @Override
            public long expireAfterCreate(UUID key, Optional<Punishment> value, long currentTime) {
                return value.isPresent() ? positiveNanos : negativeNanos;
            }

            @Override
            public long expireAfterUpdate(UUID key, Optional<Punishment> value, long currentTime, long currentDuration) {
                return value.isPresent() ? positiveNanos : negativeNanos;
            }

            @Override
            public long expireAfterRead(UUID key, Optional<Punishment> value, long currentTime, long currentDuration) {
                return currentDuration;
            }
        };
        return Caffeine.newBuilder()
                .maximumSize(this.maxSize)
                .expireAfter(expiry)
                .recordStats()
                .build();
    }

    private Cache<String, Optional<Punishment>> buildIp(int positiveMinutes, int negativeSeconds) {
        long positiveNanos = TimeUnit.MINUTES.toNanos(positiveMinutes);
        long negativeNanos = TimeUnit.SECONDS.toNanos(negativeSeconds);
        Expiry<String, Optional<Punishment>> expiry = new Expiry<>() {
            @Override
            public long expireAfterCreate(String key, Optional<Punishment> value, long currentTime) {
                return value.isPresent() ? positiveNanos : negativeNanos;
            }

            @Override
            public long expireAfterUpdate(String key, Optional<Punishment> value, long currentTime, long currentDuration) {
                return value.isPresent() ? positiveNanos : negativeNanos;
            }

            @Override
            public long expireAfterRead(String key, Optional<Punishment> value, long currentTime, long currentDuration) {
                return currentDuration;
            }
        };
        return Caffeine.newBuilder()
                .maximumSize(this.maxSize)
                .expireAfter(expiry)
                .recordStats()
                .build();
    }

    /** Returns the current write epoch; readers must pass it back to {@code cache*}. */
    public long epoch() {
        return this.epoch.get();
    }

    // ------------------------------------------------------------------
    // Diagnostics
    // ------------------------------------------------------------------

    /** Per-cache counters for {@code /simpunish status}. */
    public record CacheStat(String name, long size, double hitRate, long evictions) {
    }

    /** Returns the size, hit rate and eviction count of every cache. */
    public List<CacheStat> stats() {
        return List.of(
                stat("ban", this.banCache),
                stat("mute", this.muteCache),
                stat("ip-ban", this.ipBanCache),
                stat("ip-mute", this.ipMuteCache));
    }

    private static CacheStat stat(String name, Cache<?, ?> cache) {
        CacheStats stats = cache.stats();
        return new CacheStat(name, cache.estimatedSize(), stats.hitRate(), stats.evictionCount());
    }

    /** Configured positive ban TTL in minutes. */
    public int banExpiryMinutes() {
        return this.banExpiryMinutes;
    }

    /** Configured negative ban TTL in seconds. */
    public int banNegativeExpirySeconds() {
        return this.banNegativeExpirySeconds;
    }

    /** Configured mute TTL in seconds. */
    public int muteExpirySeconds() {
        return this.muteCacheExpirySeconds;
    }

    /** Configured negative mute TTL in seconds. */
    public int muteNegativeExpirySeconds() {
        return this.muteNegativeExpirySeconds;
    }

    /** Configured maximum entries per cache. */
    public int maxSize() {
        return this.maxSize;
    }

    /** Invalidates every cached value and bumps the epoch. */
    public void invalidateAll() {
        this.epoch.incrementAndGet();
        this.banCache.invalidateAll();
        this.muteCache.invalidateAll();
        this.ipBanCache.invalidateAll();
        this.ipMuteCache.invalidateAll();
    }

    // ------------------------------------------------------------------
    // Ban cache
    // ------------------------------------------------------------------

    public Optional<Punishment> getActiveBan(UUID uuid) {
        Optional<Punishment> cached = this.banCache.getIfPresent(uuid);
        if (cached == null) {
            return null;
        }
        if (cached.isPresent() && cached.get().isExpired()) {
            this.banCache.invalidate(uuid);
            return Optional.empty();
        }
        return cached;
    }

    public void cacheBan(UUID uuid, Optional<Punishment> punishment, long readEpoch) {
        if (this.epoch.get() != readEpoch) {
            return;
        }
        this.banCache.put(uuid, punishment);
    }

    /** Stores a value produced by this instance (write path) and bumps the epoch. */
    public void putBan(UUID uuid, Optional<Punishment> punishment) {
        this.epoch.incrementAndGet();
        this.banCache.put(uuid, punishment);
    }

    public void invalidateBan(UUID uuid) {
        this.epoch.incrementAndGet();
        this.banCache.invalidate(uuid);
    }

    // ------------------------------------------------------------------
    // Mute cache
    // ------------------------------------------------------------------

    public Optional<Punishment> getActiveMute(UUID uuid) {
        Optional<Punishment> cached = this.muteCache.getIfPresent(uuid);
        if (cached == null) {
            return null;
        }
        if (cached.isPresent() && cached.get().isExpired()) {
            this.muteCache.invalidate(uuid);
            return Optional.empty();
        }
        return cached;
    }

    public void cacheMute(UUID uuid, Optional<Punishment> punishment, long readEpoch) {
        if (this.epoch.get() != readEpoch) {
            return;
        }
        this.muteCache.put(uuid, punishment);
    }

    /** Stores a value produced by this instance (write path) and bumps the epoch. */
    public void putMute(UUID uuid, Optional<Punishment> punishment) {
        this.epoch.incrementAndGet();
        this.muteCache.put(uuid, punishment);
    }

    public void invalidateMute(UUID uuid) {
        this.epoch.incrementAndGet();
        this.muteCache.invalidate(uuid);
    }

    // ------------------------------------------------------------------
    // IP ban cache
    // ------------------------------------------------------------------

    public Optional<Punishment> getActiveIpBan(String ipAddress) {
        Optional<Punishment> cached = this.ipBanCache.getIfPresent(ipAddress);
        if (cached == null) {
            return null;
        }
        if (cached.isPresent() && cached.get().isExpired()) {
            this.ipBanCache.invalidate(ipAddress);
            return Optional.empty();
        }
        return cached;
    }

    public void cacheIpBan(String ipAddress, Optional<Punishment> punishment, long readEpoch) {
        if (this.epoch.get() != readEpoch) {
            return;
        }
        this.ipBanCache.put(ipAddress, punishment);
    }

    /** Stores a value produced by this instance (write path) and bumps the epoch. */
    public void putIpBan(String ipAddress, Optional<Punishment> punishment) {
        this.epoch.incrementAndGet();
        this.ipBanCache.put(ipAddress, punishment);
    }

    public void invalidateIpBan(String ipAddress) {
        this.epoch.incrementAndGet();
        this.ipBanCache.invalidate(ipAddress);
    }

    /** Clears the IP ban cache (used when an unban does not know the IP). */
    public void invalidateAllIpBans() {
        this.epoch.incrementAndGet();
        this.ipBanCache.invalidateAll();
    }

    // ------------------------------------------------------------------
    // IP mute cache
    // ------------------------------------------------------------------

    public Optional<Punishment> getActiveIpMute(String ipAddress) {
        Optional<Punishment> cached = this.ipMuteCache.getIfPresent(ipAddress);
        if (cached == null) {
            return null;
        }
        if (cached.isPresent() && cached.get().isExpired()) {
            this.ipMuteCache.invalidate(ipAddress);
            return Optional.empty();
        }
        return cached;
    }

    public void cacheIpMute(String ipAddress, Optional<Punishment> punishment, long readEpoch) {
        if (this.epoch.get() != readEpoch) {
            return;
        }
        this.ipMuteCache.put(ipAddress, punishment);
    }

    /** Stores a value produced by this instance (write path) and bumps the epoch. */
    public void putIpMute(String ipAddress, Optional<Punishment> punishment) {
        this.epoch.incrementAndGet();
        this.ipMuteCache.put(ipAddress, punishment);
    }

    public void invalidateIpMute(String ipAddress) {
        this.epoch.incrementAndGet();
        this.ipMuteCache.invalidate(ipAddress);
    }

    /** Clears every IP mute (used when a UUID mute lift also lifts paired IP rows). */
    public void invalidateAllIpMutes() {
        this.epoch.incrementAndGet();
        this.ipMuteCache.invalidateAll();
    }

    public void clear() {
        this.invalidateAll();
    }
}
