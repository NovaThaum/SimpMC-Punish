package me.simpmc.simpmcpunish.gui;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.commands.PunishmentFeedback;
import me.simpmc.simpmcpunish.commands.PunishmentGuards;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Prompts staff for a punishment reason in chat and then executes the punishment.
 *
 * <p>The reason is capped and trimmed, sent through the same bypass/target guard
 * as the commands, and every feedback message is rendered from
 * {@code messages.yml} with the reason as a literal placeholder.</p>
 */
public class ReasonInputHandler extends AbstractChatInputSession {
    private final long durationMs;

    public ReasonInputHandler(SimpMCPunish plugin, Player staff, OfflinePlayer target, PunishmentType type,
                              long durationMs) {
        super(plugin, staff, target, type);
        this.durationMs = durationMs;
    }

    @Override
    protected void sendPrompt() {
        String playerName = GuiItems.displayName(this.target);
        this.staff.sendMessage(this.msg().message("input.reason.header"));
        this.staff.sendMessage(this.msg().message("input.reason.title"));
        this.staff.sendMessage(this.msg().message("input.reason.target", Placeholder.of("{player}", playerName)));
        this.staff.sendMessage(this.msg().message("input.reason.type",
                Placeholder.of("{type}", this.msg().typeName(this.type))));
        String durationDisplay = this.type == PunishmentType.KICK
                ? this.msg().raw("input.reason.no-duration", "不适用")
                : this.plugin.getPunishmentManager().durationText().format(this.durationMs);
        this.staff.sendMessage(this.msg().message("input.reason.duration",
                Placeholder.of("{duration}", durationDisplay)));
        this.staff.sendMessage(this.msg().message("input.reason.empty-hint"));
        this.staff.sendMessage(this.msg().message("input.reason.instruction"));
        this.staff.sendMessage(this.msg().message("input.reason.header"));
    }

    @Override
    protected void handleInput(String message) {
        String trimmed = message == null ? "" : message.trim();
        this.runForStaff(() -> {
            if (this.isClosed() || !this.staff.isOnline()) {
                return;
            }
            if (trimmed.length() > PunishmentGuards.MAX_REASON_LENGTH) {
                this.staff.sendMessage(this.msg().message("input.reason.too-long",
                        Placeholder.of("{max}", PunishmentGuards.MAX_REASON_LENGTH)));
                return;
            }
            if (!this.staff.hasPermission(this.type.getPermission())) {
                this.finish(null);
                this.staff.sendMessage(this.msg().message("input.reason.no-permission"));
                return;
            }
            this.finish(null);
            this.executePunishment(trimmed);
        });
    }

    private void executePunishment(String reason) {
        // Same guard as the ACF commands: existence + bypass protection.
        PunishmentGuards.TargetCheck check = PunishmentGuards.checkTarget(this.plugin, this.target);
        if (!check.ok()) {
            this.staff.sendMessage(this.msg().message(check.errorKey()));
            return;
        }
        UUID targetUuid = this.target.getUniqueId();
        String playerName = GuiItems.displayName(this.target);
        UUID staffUuid = this.staff.getUniqueId();
        String staffName = this.staff.getName();
        String cleanReason = PunishmentGuards.trimReason(reason);
        CompletableFuture<PunishResult> future = switch (this.type) {
            case BAN -> this.plugin.getPunishmentManager().ban(targetUuid, playerName, staffUuid, staffName, cleanReason);
            case TEMPBAN -> this.plugin.getPunishmentManager().tempban(targetUuid, playerName, staffUuid, staffName,
                    this.durationMs, cleanReason);
            case MUTE -> this.plugin.getPunishmentManager().mute(targetUuid, playerName, staffUuid, staffName, cleanReason);
            case TEMPMUTE -> this.plugin.getPunishmentManager().tempmute(targetUuid, playerName, staffUuid, staffName,
                    this.durationMs, cleanReason);
            case WARN -> this.plugin.getPunishmentManager().warn(targetUuid, playerName, staffUuid, staffName, cleanReason);
            case TEMPWARN -> this.plugin.getPunishmentManager().tempwarn(targetUuid, playerName, staffUuid, staffName,
                    this.durationMs, cleanReason);
            case KICK -> this.plugin.getPunishmentManager().kick(targetUuid, playerName, staffUuid, staffName, cleanReason);
            case BANIP, TEMPBANIP, MUTEIP, TEMPMUTEIP ->
                    throw new IllegalStateException("IP 类处罚必须通过命令执行，不能通过菜单界面执行");
        };
        future.whenComplete((result, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE,
                        "通过菜单执行处罚失败: " + this.type + " -> " + playerName, error);
                this.runForStaff(() -> {
                    if (this.staff.isOnline()) {
                        this.staff.sendMessage(this.msg().message("input.reason.error"));
                    }
                });
                return;
            }
            this.runForStaff(() -> {
                if (!this.staff.isOnline()) {
                    return;
                }
                if (result != null && result.isDuplicate()) {
                    this.staff.sendMessage(this.msg().message("punishments.already-active",
                            Placeholder.of("{player}", playerName),
                            Placeholder.of("{type}", this.msg().typeName(this.type)),
                            Placeholder.of("{expires}", this.plugin.getPunishmentManager().durationText()
                                    .remaining(result.punishment().expiresAt()))));
                    return;
                }
                PunishmentFeedback.broadcast(this.plugin, this.staff, this.type, playerName, cleanReason, null,
                        this.durationMs);
            });
        });
    }

    @Override
    protected String cancelledMessagePath() {
        return "input.reason.cancelled";
    }

    @Override
    protected String timeoutMessagePath() {
        return "input.reason.timeout";
    }
}
