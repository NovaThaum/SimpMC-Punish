package me.simpmc.simpmcpunish.gui;

import java.util.List;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.Placeholder;
import me.simpmc.simpmcpunish.util.TimeUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Prompts staff for a custom duration in chat and then continues with the reason
 * prompt.
 *
 * <p>Input is validated with {@link TimeUtil#parseDurationMillis(String)} so
 * strings such as {@code 1hgarbage} are rejected instead of silently parsed, and
 * durations above {@link TimeUtil#MAX_DURATION_MILLIS} are refused.</p>
 */
public class CustomDurationHandler extends AbstractChatInputSession {

    public CustomDurationHandler(SimpMCPunish plugin, Player staff, OfflinePlayer target, PunishmentType type) {
        super(plugin, staff, target, type);
    }

    @Override
    protected void sendPrompt() {
        this.staff.sendMessage(this.msg().message("input.custom-duration.header"));
        this.staff.sendMessage(this.msg().message("input.custom-duration.title"));
        this.staff.sendMessage(this.msg().message("input.custom-duration.format-header"));
        List<Component> formats = this.msg().messageList("input.custom-duration.formats");
        for (Component format : formats) {
            this.staff.sendMessage(format);
        }
        this.staff.sendMessage(this.msg().message("input.custom-duration.instruction"));
        this.staff.sendMessage(this.msg().message("input.custom-duration.header"));
    }

    @Override
    protected void handleInput(String message) {
        long durationMillis = TimeUtil.parseDurationMillis(message == null ? null : message.trim());
        this.runForStaff(() -> {
            if (this.isClosed() || !this.staff.isOnline()) {
                return;
            }
            if (durationMillis == TimeUtil.INVALID || durationMillis > TimeUtil.MAX_DURATION_MILLIS) {
                this.staff.sendMessage(this.msg().message("input.custom-duration.invalid"));
                return;
            }
            if (!this.staff.hasPermission(this.type.getPermission())) {
                this.finish(null);
                this.staff.sendMessage(this.msg().message("input.reason.no-permission"));
                return;
            }
            // Unregister before starting the next prompt so the new session does
            // not cancel (and message) this one.
            this.finish(null);
            this.staff.sendMessage(this.msg().message("input.custom-duration.success",
                    Placeholder.of("{duration}", this.plugin.getPunishmentManager().durationText().format(durationMillis))));
            new ReasonInputHandler(this.plugin, this.staff, this.target, this.type, durationMillis).start();
        });
    }

    @Override
    protected void onCancelled() {
        // Return to the punishment menu the prompt was opened from.
        if (this.staff.isOnline()) {
            PunishmentGUI.openAsync(this.plugin, this.staff, this.target);
        }
    }

    @Override
    protected String cancelledMessagePath() {
        return "input.custom-duration.cancelled";
    }

    @Override
    protected String timeoutMessagePath() {
        return "input.custom-duration.timeout";
    }
}