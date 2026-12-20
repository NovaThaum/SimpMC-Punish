package me.simpmc.simpmcpunish.gui;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.session.ChatInputSession;
import me.simpmc.simpmcpunish.util.MessagesManager;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Lifecycle shared by the two chat based prompts (reason and custom duration).
 *
 * <p>The session registers itself with {@link me.simpmc.simpmcpunish.session.InputSessionManager}
 * so opening a second prompt cancels the first one, including its listener and
 * its pending timeout. Completion is guarded by an {@link AtomicBoolean} which
 * makes {@link #cancel()}, {@link #finishViaTimeout()} and the quit handler
 * idempotent: a chat line can never be consumed twice and a timeout can never
 * punish a player after the input already arrived.</p>
 */
abstract class AbstractChatInputSession implements Listener, ChatInputSession {
    protected static final long TIMEOUT_SECONDS = 60L;
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    protected final SimpMCPunish plugin;
    protected final Player staff;
    protected final OfflinePlayer target;
    protected final PunishmentType type;
    private final AtomicBoolean closed = new AtomicBoolean();

    protected AbstractChatInputSession(SimpMCPunish plugin, Player staff, OfflinePlayer target, PunishmentType type) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.staff = Objects.requireNonNull(staff, "staff");
        this.target = Objects.requireNonNull(target, "target");
        this.type = Objects.requireNonNull(type, "type");
    }

    protected final MessagesManager msg() {
        return this.plugin.getMessagesManager();
    }

    /**
     * Registers the prompt, sends its instructions and arms the timeout.
     *
     * <p>Must be called on the staff member's thread.</p>
     */
    public final void start() {
        if (!this.staff.hasPermission(this.type.getPermission())) {
            this.staff.sendMessage(this.msg().message("input.reason.no-permission"));
            return;
        }
        // Replaces (and therefore cancels) any prompt the player still had open.
        this.plugin.getInputSessionManager().register(this.staff.getUniqueId(), this);
        this.plugin.getServer().getPluginManager().registerEvents(this, this.plugin);
        this.sendPrompt();
        // The scheduler manager does not expose a task handle; the closed flag is
        // what makes the timeout a no-op after the session finished.
        this.plugin.getSchedulerManager().runAsyncLater(this::finishViaTimeout, TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Cancels the prompt: unregisters the listener, removes the session and notifies the player. */
    @Override
    public final void cancel() {
        this.finish(() -> this.staff.sendMessage(this.msg().message(this.cancelledMessagePath())));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public final void onAsyncChat(AsyncChatEvent event) {
        if (!event.getPlayer().getUniqueId().equals(this.staff.getUniqueId())) {
            return;
        }
        if (this.plugin.getInputSessionManager().current(this.staff.getUniqueId()) != this) {
            // A newer prompt replaced this one; let the new session handle the line.
            return;
        }
        event.setCancelled(true);
        String message = PLAIN.serialize(event.message());
        if (isCancelWord(message)) {
            this.finish(() -> {
                this.staff.sendMessage(this.msg().message(this.cancelledMessagePath()));
                this.onCancelled();
            });
            return;
        }
        this.handleInput(message);
    }

    @EventHandler
    public final void onQuit(PlayerQuitEvent event) {
        if (event.getPlayer().getUniqueId().equals(this.staff.getUniqueId())) {
            this.finish(null);
        }
    }

    /**
     * Completion guard used by every exit path. Runs {@code notify} on the staff's
     * thread exactly once.
     */
    protected final void finish(Runnable notify) {
        if (!this.closed.compareAndSet(false, true)) {
            return;
        }
        HandlerList.unregisterAll(this);
        this.plugin.getInputSessionManager().unregister(this.staff.getUniqueId(), this);
        if (notify != null) {
            this.runForStaff(notify);
        }
    }

    /** Returns whether this prompt already completed (or was cancelled). */
    protected final boolean isClosed() {
        return this.closed.get();
    }

    /** Runs {@code action} on the staff member's own thread. */
    protected final void runForStaff(Runnable action) {
        this.plugin.getSchedulerManager().runForEntity(this.staff, action);
    }

    private void finishViaTimeout() {
        if (this.closed.get()) {
            return;
        }
        this.finish(() -> {
            if (this.staff.isOnline()) {
                this.staff.sendMessage(this.msg().message(this.timeoutMessagePath()));
            }
        });
    }

    private static boolean isCancelWord(String message) {
        return message != null && (message.equalsIgnoreCase("cancel") || message.trim().equals("取消"));
    }

    /** Sends the prompt text (runs on the staff member's thread). */
    protected abstract void sendPrompt();

    /** Handles a non-cancel chat line; called on the async chat thread. */
    protected abstract void handleInput(String message);

    /** {@code messages.yml} key sent when the prompt is cancelled. */
    protected abstract String cancelledMessagePath();

    /** {@code messages.yml} key sent when the prompt times out. */
    protected abstract String timeoutMessagePath();

    /** Optional hook executed after a manual cancellation. */
    protected void onCancelled() {
    }
}
