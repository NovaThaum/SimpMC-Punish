package me.simpmc.simpmcpunish.commands;

import co.aikar.commands.annotation.CommandAlias;
import co.aikar.commands.annotation.CommandCompletion;
import co.aikar.commands.annotation.CommandPermission;
import co.aikar.commands.annotation.Description;
import co.aikar.commands.annotation.Optional;
import co.aikar.commands.annotation.Syntax;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Player-scoped punishments: {@code ban/tempban/unban/mute/tempmute/unmute/warn/tempwarn/warnings/clearwarnings/kick}.
 */
public class PlayerPunishmentCommands extends CommandSupport {

    public PlayerPunishmentCommands(SimpMCPunish plugin) {
        super(plugin);
    }

    @CommandAlias("ban")
    @CommandPermission("simpmc-punish.ban")
    @CommandCompletion("@players")
    @Description("永久封禁玩家")
    @Syntax("<玩家> [原因]")
    public void onBan(CommandSender sender, String targetName, @Optional String reason) {
        this.executePlayerPunishment(sender, targetName, PunishmentType.BAN, -1L, reason);
    }

    @CommandAlias("tempban")
    @CommandPermission("simpmc-punish.tempban")
    @CommandCompletion("@players")
    @Description("临时封禁玩家")
    @Syntax("<玩家> <时长> [原因]")
    public void onTempBan(CommandSender sender, String targetName, String duration, @Optional String reason) {
        long durationMs = this.parseDuration(sender, duration);
        if (durationMs <= 0L) {
            return;
        }
        this.executePlayerPunishment(sender, targetName, PunishmentType.TEMPBAN, durationMs, reason);
    }

    @CommandAlias("unban")
    @CommandPermission("simpmc-punish.unban")
    @CommandCompletion("@players")
    @Description("解除玩家封禁")
    @Syntax("<玩家|UUID>")
    public void onUnban(CommandSender sender, String targetName) {
        UUID targetUuid = parseUuid(targetName);
        String playerName = targetName;
        if (targetUuid == null) {
            PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
            if (target == null) {
                return;
            }
            targetUuid = target.uuid();
            playerName = target.name();
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        String finalName = playerName;
        // Lifts the UUID ban and the paired IP-ban rows created by /banip.
        this.punishments().unban(targetUuid, finalName, staffUuid, staffName, null).whenComplete((success, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "解除封禁失败: " + targetName, error);
                this.send(sender, "errors.unban-failed", Placeholder.of("{player}", finalName));
                return;
            }
            this.runForSender(sender, () -> {
                if (Boolean.TRUE.equals(success)) {
                    this.sendFeedback(sender, "punishments.unban",
                            this.punishmentPlaceholders(sender, finalName, null, null, -1L));
                } else {
                    sender.sendMessage(this.msg().message("errors.not-banned",
                            Placeholder.of("{player}", finalName)));
                }
            });
        });
    }

    @CommandAlias("mute")
    @CommandPermission("simpmc-punish.mute")
    @CommandCompletion("@players")
    @Description("永久禁言玩家")
    @Syntax("<玩家> [原因]")
    public void onMute(CommandSender sender, String targetName, @Optional String reason) {
        this.executePlayerPunishment(sender, targetName, PunishmentType.MUTE, -1L, reason);
    }

    @CommandAlias("tempmute")
    @CommandPermission("simpmc-punish.tempmute")
    @CommandCompletion("@players")
    @Description("临时禁言玩家")
    @Syntax("<玩家> <时长> [原因]")
    public void onTempMute(CommandSender sender, String targetName, String duration, @Optional String reason) {
        long durationMs = this.parseDuration(sender, duration);
        if (durationMs <= 0L) {
            return;
        }
        this.executePlayerPunishment(sender, targetName, PunishmentType.TEMPMUTE, durationMs, reason);
    }

    @CommandAlias("unmute")
    @CommandPermission("simpmc-punish.unmute")
    @CommandCompletion("@players")
    @Description("解除玩家禁言")
    @Syntax("<玩家>")
    public void onUnmute(CommandSender sender, String targetName) {
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        this.punishments().unmute(target.uuid(), staffUuid, staffName, null).whenComplete((success, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "解除禁言失败: " + targetName, error);
                this.send(sender, "errors.punish-failed");
                return;
            }
            this.runForSender(sender, () -> {
                if (!Boolean.TRUE.equals(success)) {
                    sender.sendMessage(this.msg().message("errors.not-muted",
                            Placeholder.of("{player}", target.name())));
                    return;
                }
                this.sendFeedback(sender, "punishments.unmute",
                        this.punishmentPlaceholders(sender, target.name(), null, null, -1L));
                Player onlineTarget = Bukkit.getPlayer(target.uuid());
                if (onlineTarget != null) {
                    this.scheduler().runForEntity(onlineTarget,
                            () -> onlineTarget.sendMessage(this.msg().message("punishments.unmute.notify")));
                }
            });
        });
    }

    @CommandAlias("warn")
    @CommandPermission("simpmc-punish.warn")
    @CommandCompletion("@players")
    @Description("警告玩家")
    @Syntax("<玩家> [原因]")
    public void onWarn(CommandSender sender, String targetName, @Optional String reason) {
        this.executePlayerPunishment(sender, targetName, PunishmentType.WARN, -1L, reason);
    }

    @CommandAlias("tempwarn")
    @CommandPermission("simpmc-punish.tempwarn")
    @CommandCompletion("@players")
    @Description("临时警告玩家")
    @Syntax("<玩家> <时长> [原因]")
    public void onTempWarn(CommandSender sender, String targetName, String duration, @Optional String reason) {
        long durationMs = this.parseDuration(sender, duration);
        if (durationMs <= 0L) {
            return;
        }
        this.executePlayerPunishment(sender, targetName, PunishmentType.TEMPWARN, durationMs, reason);
    }

    @CommandAlias("warnings")
    @CommandPermission("simpmc-punish.warnings")
    @CommandCompletion("@players")
    @Description("查看玩家当前生效的警告")
    @Syntax("<玩家>")
    public void onWarnings(CommandSender sender, String targetName) {
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        this.punishments().getActiveWarnings(target.uuid()).whenComplete((warnings, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取警告列表失败: " + targetName, error);
                this.send(sender, "warnings.error");
                return;
            }
            this.runForSender(sender, () -> {
                sender.sendMessage(this.msg().message("warnings.header",
                        Placeholder.of("{player}", target.name()),
                        Placeholder.of("{total}", warnings.size())));
                if (warnings.isEmpty()) {
                    sender.sendMessage(this.msg().message("warnings.empty"));
                    return;
                }
                for (Punishment warning : warnings) {
                    for (var line : this.msg().messageList("warnings.entry",
                            Placeholder.of("{id}", warning.id()),
                            Placeholder.of("{type}", this.msg().typeName(warning.type())),
                            Placeholder.of("{staff}", this.staffName(warning)),
                            Placeholder.of("{reason}", this.reasonText(warning.reason())),
                            Placeholder.of("{expires}", this.durationText().remaining(warning.expiresAt())))) {
                        sender.sendMessage(line);
                    }
                }
            });
        });
    }

    @CommandAlias("clearwarnings")
    @CommandPermission("simpmc-punish.clearwarnings")
    @CommandCompletion("@players")
    @Description("清除玩家当前生效的警告")
    @Syntax("<玩家>")
    public void onClearWarnings(CommandSender sender, String targetName) {
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        this.punishments().clearWarnings(target.uuid(), staffUuid, staffName, null).whenComplete((count, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "清除警告失败: " + targetName, error);
                this.send(sender, "warnings.error");
                return;
            }
            this.runForSender(sender, () -> {
                int cleared = count == null ? 0 : count;
                if (cleared <= 0) {
                    sender.sendMessage(this.msg().message("warnings.empty"));
                    return;
                }
                Placeholder[] placeholders = {
                        Placeholder.of("{staff}", this.staffDisplayName(sender)),
                        Placeholder.of("{player}", target.name()),
                        Placeholder.of("{count}", cleared)
                };
                boolean notified = PunishmentBroadcaster.toStaff(this.plugin, sender, "warnings.cleared", placeholders);
                if (!notified) {
                    sender.sendMessage(this.msg().message("warnings.cleared", placeholders));
                }
            });
        });
    }

    @CommandAlias("kick")
    @CommandPermission("simpmc-punish.kick")
    @CommandCompletion("@players")
    @Description("将玩家踢出服务器")
    @Syntax("<玩家> [原因]")
    public void onKick(CommandSender sender, String targetName, @Optional String reason) {
        Player target = Bukkit.getPlayer(targetName);
        if (target == null) {
            this.send(sender, "errors.player-not-online");
            return;
        }
        PunishmentGuards.TargetCheck check = PunishmentGuards.checkTarget(this.plugin, target);
        if (!check.ok()) {
            this.send(sender, check.errorKey(), Placeholder.of("{player}", check.name()));
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        String cleanReason = PunishmentGuards.trimReason(reason);
        String playerName = target.getName();
        this.punishments().kick(target.getUniqueId(), playerName, staffUuid, staffName, cleanReason)
                .whenComplete((result, error) -> {
                    if (error != null) {
                        this.plugin.getLogger().log(Level.WARNING, "踢出玩家失败: " + playerName, error);
                        this.send(sender, "errors.kick-failed", Placeholder.of("{player}", playerName));
                        return;
                    }
                    this.runForSender(sender, () -> this.sendPunishmentFeedback(sender, PunishmentType.KICK,
                            playerName, cleanReason, null, -1L));
                });
    }

    // ------------------------------------------------------------------
    // Shared execution
    // ------------------------------------------------------------------

    private void executePlayerPunishment(CommandSender sender, String targetName, PunishmentType type,
                                         long durationMs, String reason) {
        PunishmentGuards.TargetCheck target = this.resolvePunishTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        String cleanReason = PunishmentGuards.trimReason(reason);
        String playerName = target.name();
        CompletableFuture<PunishResult> future = switch (type) {
            case BAN -> this.punishments().ban(target.uuid(), playerName, staffUuid, staffName, cleanReason);
            case TEMPBAN -> this.punishments().tempban(target.uuid(), playerName, staffUuid, staffName, durationMs, cleanReason);
            case MUTE -> this.punishments().mute(target.uuid(), playerName, staffUuid, staffName, cleanReason);
            case TEMPMUTE -> this.punishments().tempmute(target.uuid(), playerName, staffUuid, staffName, durationMs, cleanReason);
            case WARN -> this.punishments().warn(target.uuid(), playerName, staffUuid, staffName, cleanReason);
            case TEMPWARN -> this.punishments().tempwarn(target.uuid(), playerName, staffUuid, staffName, durationMs, cleanReason);
            case BANIP, TEMPBANIP, MUTEIP, TEMPMUTEIP, KICK ->
                    throw new IllegalStateException("处罚类型 " + type + " 不能通过玩家处罚命令执行");
        };
        future.whenComplete((result, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "执行处罚失败: " + type + " -> " + playerName, error);
                this.send(sender, "errors.punish-failed", Placeholder.of("{player}", playerName));
                return;
            }
            this.runForSender(sender, () -> {
                if (this.reportAlreadyActive(sender, type, playerName, result)) {
                    return;
                }
                this.sendPunishmentFeedback(sender, type, playerName, cleanReason, null, durationMs);
            });
        });
    }

    private static UUID parseUuid(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(input.trim());
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }
}
