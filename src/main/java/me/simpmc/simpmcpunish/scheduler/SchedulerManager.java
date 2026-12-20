package me.simpmc.simpmcpunish.scheduler;

import com.tcoded.folialib.FoliaLib;
import com.tcoded.folialib.wrapper.task.WrappedTask;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Thin wrapper around FoliaLib that keeps track of every scheduled task so the
 * plugin can cancel them cleanly on disable or reload.
 */
public class SchedulerManager {
    private final FoliaLib foliaLib;
    private final boolean isFolia;
    private final Set<WrappedTask> tasks = ConcurrentHashMap.newKeySet();
    private volatile boolean shuttingDown;

    public SchedulerManager(JavaPlugin plugin) {
        this.foliaLib = new FoliaLib((Plugin) plugin);
        this.isFolia = this.foliaLib.isFolia();
    }

    public boolean isFolia() {
        return this.isFolia;
    }

    /** Runs the task on the next server/global tick. */
    public void runSync(Runnable task) {
        if (this.shuttingDown) {
            return;
        }
        Runnable wrapped = this.guard(task);
        this.foliaLib.getScheduler().runNextTick(wrappedConsumer(wrapped));
    }

    /** Runs the task asynchronously. */
    public void runAsync(Runnable task) {
        if (this.shuttingDown) {
            return;
        }
        this.foliaLib.getScheduler().runAsync(wrappedConsumer(this.guard(task)));
    }

    public void runAsyncLater(Runnable task, long delay, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.foliaLib.getScheduler().runLaterAsync(this.guard(task), delay, unit));
    }

    public void runSyncLater(Runnable task, long delay, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        this.track(this.foliaLib.getScheduler().runLater(this.guard(task), delay, unit));
    }

    /** Runs the task repeatedly on the async scheduler. */
    public void runAsyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        Runnable guarded = this.guard(task);
        this.track(this.foliaLib.getScheduler().runTimerAsync(guarded, initialDelay, period, unit));
    }

    /** Runs the task repeatedly on the main/global scheduler. */
    public void runSyncRepeating(Runnable task, long initialDelay, long period, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        Runnable guarded = this.guard(task);
        this.track(this.foliaLib.getScheduler().runTimer(guarded, initialDelay, period, unit));
    }

    /** Runs the task on the entity's owning region (or the global thread as fallback). */
    public void runForEntity(Entity entity, Runnable task) {
        if (this.shuttingDown) {
            return;
        }
        Runnable guarded = this.guard(task);
        if (entity == null) {
            this.runSync(guarded);
            return;
        }
        this.foliaLib.getScheduler().runAtEntityWithFallback(entity, wrapped -> guarded.run(), guarded);
    }

    public void runForEntityLater(Entity entity, Runnable task, long delay, TimeUnit unit) {
        if (this.shuttingDown) {
            return;
        }
        Runnable guarded = this.guard(task);
        if (entity == null) {
            this.runSyncLater(guarded, delay, unit);
            return;
        }
        this.track(this.foliaLib.getScheduler().runAtEntityLater(entity, guarded, delay, unit));
    }

    /** Cancels every task owned by this plugin. */
    public void shutdown() {
        this.shuttingDown = true;
        for (WrappedTask task : this.tasks) {
            cancelQuietly(task);
        }
        this.tasks.clear();
        try {
            this.foliaLib.getScheduler().cancelAllTasks();
        } catch (RuntimeException exception) {
            // The platform may already be shutting down; nothing else to do.
        }
    }

    private void track(WrappedTask task) {
        if (task != null) {
            this.tasks.add(task);
        }
    }

    

    private Runnable guard(Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (RuntimeException exception) {
                Plugin plugin = this.foliaLib.getPlugin();
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "调度任务执行失败", exception);
            }
        };
    }

    private static Consumer<WrappedTask> wrappedConsumer(Runnable runnable) {
        return wrappedTask -> runnable.run();
    }

    private static void cancelQuietly(WrappedTask task) {
        try {
            if (!task.isCancelled()) {
                task.cancel();
            }
        } catch (RuntimeException ignored) {
            // Task may already be finished.
        }
    }
}
