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
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * IP scoped punishments: {@code banip/tempbanip/unbanip/muteip/tempmuteip/unmuteip}.
 *
 * <p>{@code /banip} and friends create a UUID punishment and the matching IP row;
 * {@code /unbanip} only lifts the IP rows. When the account punishment is still
 * active the sender is told that {@code /unban} is needed as well.</p>
 */
public class IpPunishmentCommands extends CommandSupport {

    public IpPunishmentCommands(SimpMCPunish plugin) {
        super(plugin);
    }

    @CommandAlias("banip")
    @CommandPermission("simpmc-punish.banip")
    @CommandCompletion("@players")
    @Description("永久封禁玩家 IP（自动解析 IP）")
    @Syntax("<玩家> [原因]")
    public void onBanIp(CommandSender sender, String targetName, @Optional String reason) {
        this.executeIpPunishment(sender, targetName, PunishmentType.BANIP, -1L, reason);
    }

    @CommandAlias("tempbanip")
    @CommandPermission("simpmc-punish.tempbanip")
    @CommandCompletion("@players")
    @Description("临时封禁玩家 IP（自动解析 IP）")
    @Syntax("<玩家> <时长> [原因]")
    public void onTempBanIp(CommandSender sender, String targetName, String duration, @Optional String reason) {
        long durationMs = this.parseDuration(sender, duration);
        if (durationMs <= 0L) {
            return;
        }
        this.executeIpPunishment(sender, targetName, PunishmentType.TEMPBANIP, durationMs, reason);
    }

    @CommandAlias("unbanip")
    @CommandPermission("simpmc-punish.unbanip")
    @CommandCompletion("@players")
    @Description("解除玩家 IP 封禁（自动解析 IP）")
    @Syntax("<玩家>")
    public void onUnbanIp(CommandSender sender, String targetName) {
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        this.punishments().getActiveIpBanByUUID(target.uuid()).whenComplete((storedIp, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取 IP 封禁记录失败: " + targetName, error);
                this.send(sender, "errors.ip-lookup-failed");
                return;
            }
            this.runForSender(sender, () -> {
                String ipAddress = storedIp == null ? null : storedIp.orElse(null);
                if (ipAddress == null) {
                    Player online = Bukkit.getPlayer(target.uuid());
                    if (online != null) {
                        ipAddress = ipOf(online);
                    }
                }
                if (ipAddress == null) {
                    sender.sendMessage(this.msg().message("errors.not-ip-banned",
                            Placeholder.of("{player}", target.name())));
                    return;
                }
                this.unbanIpNow(sender, staffUuid, staffName, target.uuid(), target.name(), ipAddress);
            });
        });
    }

    @CommandAlias("muteip")
    @CommandPermission("simpmc-punish.muteip")
    @CommandCompletion("@players")
    @Description("永久禁言玩家 IP（自动解析 IP）")
    @Syntax("<玩家> [原因]")
    public void onMuteIp(CommandSender sender, String targetName, @Optional String reason) {
        this.executeIpPunishment(sender, targetName, PunishmentType.MUTEIP, -1L, reason);
    }

    @CommandAlias("tempmuteip")
    @CommandPermission("simpmc-punish.tempmuteip")
    @CommandCompletion("@players")
    @Description("临时禁言玩家 IP（自动解析 IP）")
    @Syntax("<玩家> <时长> [原因]")
    public void onTempMuteIp(CommandSender sender, String targetName, String duration, @Optional String reason) {
        long durationMs = this.parseDuration(sender, duration);
        if (durationMs <= 0L) {
            return;
        }
        this.executeIpPunishment(sender, targetName, PunishmentType.TEMPMUTEIP, durationMs, reason);
    }

    @CommandAlias("unmuteip")
    @CommandPermission("simpmc-punish.unmuteip")
    @CommandCompletion("@players")
    @Description("解除玩家 IP 禁言（自动解析 IP）")
    @Syntax("<玩家>")
    public void onUnmuteIp(CommandSender sender, String targetName) {
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        this.punishments().getActiveIpMuteByUUID(target.uuid()).whenComplete((storedIp, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取 IP 禁言记录失败: " + targetName, error);
                this.send(sender, "errors.ip-lookup-failed");
                return;
            }
            this.runForSender(sender, () -> {
                String ipAddress = storedIp == null ? null : storedIp.orElse(null);
                if (ipAddress == null) {
                    Player online = Bukkit.getPlayer(target.uuid());
                    if (online != null) {
                        ipAddress = ipOf(online);
                    }
                }
                if (ipAddress == null) {
                    sender.sendMessage(this.msg().message("errors.not-ip-muted",
                            Placeholder.of("{player}", target.name())));
                    return;
                }
                this.unmuteIpNow(sender, staffUuid, staffName, target.uuid(), target.name(), ipAddress);
            });
        });
    }

    // ------------------------------------------------------------------
    // Shared execution
    // ------------------------------------------------------------------

    private void executeIpPunishment(CommandSender sender, String targetName, PunishmentType type,
                                     long durationMs, String reason) {
        PunishmentGuards.TargetCheck target = this.resolvePunishTarget(sender, targetName);
        if (target == null) {
            return;
        }
        UUID staffUuid = this.staffUuid(sender);
        String staffName = this.staffDisplayName(sender);
        Player online = Bukkit.getPlayer(target.uuid());
        if (online != null) {
            String ipAddress = ipOf(online);
            if (ipAddress == null) {
                this.send(sender, "errors.ip-unresolved");
                return;
            }
            this.applyIpPunishment(sender, staffUuid, staffName, target.uuid(), target.name(), ipAddress,
                    type, durationMs, reason);
            return;
        }
        this.punishments().getPlayerIp(target.uuid()).whenComplete((storedIp, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取玩家历史 IP 失败: " + targetName, error);
                this.send(sender, "errors.ip-lookup-failed");
                return;
            }
            if (storedIp == null || storedIp.isEmpty()) {
                this.send(sender, "errors.no-ip-record", Placeholder.of("{player}", target.name()));
                return;
            }
            this.applyIpPunishment(sender, staffUuid, staffName, target.uuid(), target.name(), storedIp.get(),
                    type, durationMs, reason);
        });
    }

    private void applyIpPunishment(CommandSender sender, UUID staffUuid, String staffName, UUID targetUuid,
                                   String playerName, String ipAddress, PunishmentType type, long durationMs,
                                   String reason) {
        String cleanReason = PunishmentGuards.trimReason(reason);
        CompletableFuture<PunishResult> future = switch (type) {
            case BANIP -> this.punishments().banIp(targetUuid, playerName, ipAddress, staffUuid, staffName, cleanReason);
            case TEMPBANIP ->
                    this.punishments().tempbanIp(targetUuid, playerName, ipAddress, staffUuid, staffName, durationMs, cleanReason);
            case MUTEIP -> this.punishments().muteIp(targetUuid, playerName, ipAddress, staffUuid, staffName, cleanReason);
            case TEMPMUTEIP ->
                    this.punishments().tempmuteIp(targetUuid, playerName, ipAddress, staffUuid, staffName, durationMs, cleanReason);
            case BAN, TEMPBAN, MUTE, TEMPMUTE, WARN, TEMPWARN, KICK ->
                    throw new IllegalStateException("处罚类型 " + type + " 不能通过 IP 处罚命令执行");
        };
        future.whenComplete((result, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "执行 IP 处罚失败: " + type + " -> " + playerName, error);
                this.send(sender, "errors.punish-failed", Placeholder.of("{player}", playerName));
                return;
            }
            this.runForSender(sender, () -> {
                if (this.reportAlreadyActive(sender, type, playerName, result)) {
                    return;
                }
                this.sendPunishmentFeedback(sender, type, playerName, cleanReason, ipAddress, durationMs);
            });
        });
    }

    private void unbanIpNow(CommandSender sender, UUID staffUuid, String staffName, UUID targetUuid,
                            String playerName, String ipAddress) {
        this.punishments().unbanIp(targetUuid, ipAddress, staffUuid, staffName, null).whenComplete((success, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "解除 IP 封禁失败: " + playerName, error);
                this.send(sender, "errors.punish-failed", Placeholder.of("{player}", playerName));
                return;
            }
            this.runForSender(sender, () -> {
                if (!Boolean.TRUE.equals(success)) {
                    sender.sendMessage(this.msg().message("errors.not-ip-banned",
                            Placeholder.of("{player}", playerName)));
                    return;
                }
                this.sendFeedback(sender, "punishments.unbanip",
                        this.punishmentPlaceholders(sender, playerName, null, ipAddress, -1L));
                this.sendUuidBanHint(sender, targetUuid, playerName);
            });
        });
    }

    private void unmuteIpNow(CommandSender sender, UUID staffUuid, String staffName, UUID targetUuid,
                             String playerName, String ipAddress) {
        this.punishments().unmuteIp(targetUuid, ipAddress, staffUuid, staffName, null).whenComplete((success, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.SEVERE, "解除 IP 禁言失败: " + playerName, error);
                this.send(sender, "errors.punish-failed", Placeholder.of("{player}", playerName));
                return;
            }
            this.runForSender(sender, () -> {
                if (!Boolean.TRUE.equals(success)) {
                    sender.sendMessage(this.msg().message("errors.not-ip-muted",
                            Placeholder.of("{player}", playerName)));
                    return;
                }
                this.sendFeedback(sender, "punishments.unmuteip",
                        this.punishmentPlaceholders(sender, playerName, null, ipAddress, -1L));
                this.punishments().getActiveMute(targetUuid).whenComplete((activeMute, muteError) -> {
                    if (muteError == null && activeMute != null && activeMute.isPresent()) {
                        this.send(sender, "errors.unmute-ip-hint", Placeholder.of("{player}", playerName));
                    }
                });
            });
        });
    }

    private void sendUuidBanHint(CommandSender sender, UUID targetUuid, String playerName) {
        this.punishments().getActiveBan(targetUuid).whenComplete((activeBan, error) -> {
            if (error == null && activeBan != null && activeBan.isPresent()) {
                this.send(sender, "errors.unban-ip-hint", Placeholder.of("{player}", playerName));
            }
        });
    }
}
