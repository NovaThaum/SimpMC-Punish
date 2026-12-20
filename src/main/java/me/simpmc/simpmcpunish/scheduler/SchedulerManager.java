package me.simpmc.simpmcpunish.scheduler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

/**
 * Thin wrapper around the Bukkit scheduler that keeps track of every scheduled
 * task so the plugin can cancel them cleanly on disable or reload.
 *
 * <p>Spigot 1.8.8 has no Folia regions, so the {@code runForEntity*} helpers
 * simply delegate to the main-thread variants. The public API is kept identical
 * to the FoliaLib based implementation so call sites did not change.</p>
 */
public class SchedulerManager {
    /** One server tick is 50 ms on 1.8. */
    private static final long TICK_MILLIS = 50L;
    private static final int PRUNE_THRESHOLD = 256;

    private final JavaPlugin plugin;
    private final BukkitScheduler scheduler;
    private final Map<Integer, BukkitTask> tasks = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    public SchedulerManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.scheduler = Bukkit.getScheduler();
    }

    /** Always {@code false}: Spigot 1.8.8 has no Folia scheduler. */
    public boolean isFolia() {
        return false;
    }

    /** Runs the task on the next server tick. */
    public void runSync(Runnable task) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTask(this.plugin, this.guard(task)));
    }

    /** Runs the task asynchronously. */
    public void runAsync(Runnable task) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTaskAsynchronously(this.plugin, this.guard(task)));
    }

    public void runAsyncLater(Runnable task, long delay, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTaskLaterAsynchronously(this.plugin, this.guard(task),
                toTicks(delay, unit)));
    }

    public void runSyncLater(Runnable task, long delay, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTaskLater(this.plugin, this.guard(task), toTicks(delay, unit)));
    }

    /** Runs the task repeatedly on the async scheduler. */
    public void runAsyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTaskTimerAsynchronously(this.plugin, this.guard(task),
                toTicks(initialDelay, unit), Math.max(1L, toTicks(period, unit))));
    }

    /** Runs the task repeatedly on the main scheduler. */
    public void runSyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.scheduler.runTaskTimer(this.plugin, this.guard(task),
                toTicks(initialDelay, unit), Math.max(1L, toTicks(period, unit))));
    }

    /** Runs the task on the entity's owning thread; 1.8 has no regions, so main thread. */
    public void runForEntity(Entity entity, Runnable task) {
        this.runSync(task);
    }

    public void runForEntityLater(Entity entity, Runnable task, long delay, TimeUnit unit) {
        this.runSyncLater(task, delay, unit);
    }

    /** Cancels every task owned by this plugin. */
    public void shutdown() {
        this.shuttingDown = true;
        for (BukkitTask task : this.tasks.values()) {
            cancelQuietly(task);
        }
        this.tasks.clear();
        try {
            // Belt and braces: also cancel anything the scheduler still attributes
            // to this plugin (e.g. a task scheduled between the loop and cleanup).
            this.scheduler.cancelTasks(this.plugin);
        } catch (RuntimeException ignored) {
            // The platform may already be shutting down.
        }
    }

    private void track(BukkitTask task) {
        if (task == null) {
            return;
        }
        if (this.tasks.size() >= PRUNE_THRESHOLD) {
            this.pruneFinished();
        }
        this.tasks.put(task.getTaskId(), task);
    }

    /** 1.8 has no {@code BukkitTask#isCancelled}; ask the scheduler instead. */
    private void pruneFinished() {
        this.tasks.values().removeIf(task -> {
            int taskId = task.getTaskId();
            return !this.scheduler.isQueued(taskId) && !this.scheduler.isCurrentlyRunning(taskId);
        });
    }

    private Runnable guard(Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (RuntimeException exception) {
                this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "调度任务执行失败", exception);
            }
        };
    }

    private static long toTicks(long delay, TimeUnit unit) {
        if (delay <= 0L) {
            return 0L;
        }
        return Math.max(0L, unit.toMillis(delay) / TICK_MILLIS);
    }

    private static void cancelQuietly(BukkitTask task) {
        try {
            task.cancel();
        } catch (RuntimeException ignored) {
            // Task may already be finished.
        }
    }
}
