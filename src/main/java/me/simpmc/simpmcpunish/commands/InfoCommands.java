package me.simpmc.simpmcpunish.commands;

import co.aikar.commands.annotation.CommandAlias;
import co.aikar.commands.annotation.CommandCompletion;
import co.aikar.commands.annotation.CommandPermission;
import co.aikar.commands.annotation.Description;
import co.aikar.commands.annotation.Optional;
import co.aikar.commands.annotation.Syntax;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.database.PunishmentDAO.PunishmentPage;
import me.simpmc.simpmcpunish.database.SortOrder;
import me.simpmc.simpmcpunish.gui.HistoryGUI;
import me.simpmc.simpmcpunish.gui.PunishmentGUI;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Read-only commands and GUI entry points: {@code punishinfo}, {@code banlist},
 * {@code history} and {@code punish}.
 */
public class InfoCommands extends CommandSupport {

    public InfoCommands(SimpMCPunish plugin) {
        super(plugin);
    }

    @CommandAlias("punish")
    @CommandPermission("simpmc-punish.punish")
    @CommandCompletion("@players")
    @Description("打开玩家处罚菜单界面")
    @Syntax("<玩家>")
    public void onPunish(CommandSender sender, String targetName) {
        Player staff = this.requirePlayer(sender);
        if (staff == null) {
            return;
        }
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        OfflinePlayer offlineTarget = Bukkit.getOfflinePlayer(target.uuid());
        PunishmentGUI.openAsync(this.plugin, staff, offlineTarget);
    }

    @CommandAlias("history")
    @CommandPermission("simpmc-punish.history")
    @CommandCompletion("@players")
    @Description("查看玩家处罚历史")
    @Syntax("<玩家>")
    public void onHistory(CommandSender sender, String targetName) {
        Player staff = this.requirePlayer(sender);
        if (staff == null) {
            return;
        }
        PunishmentGuards.TargetCheck target = this.resolveExistingTarget(sender, targetName);
        if (target == null) {
            return;
        }
        HistoryGUI.openAsync(this.plugin, staff, Bukkit.getOfflinePlayer(target.uuid()));
    }

    @CommandAlias("punishinfo")
    @CommandPermission("simpmc-punish.punishinfo")
    @Description("查看处罚记录详情")
    @Syntax("<编号>")
    public void onPunishmentInfo(CommandSender sender, String idInput) {
        int id;
        try {
            id = Integer.parseInt(idInput.trim());
        } catch (NumberFormatException notANumber) {
            this.send(sender, "punishinfo.invalid-id");
            return;
        }
        if (id <= 0) {
            this.send(sender, "punishinfo.invalid-id");
            return;
        }
        this.punishments().getPunishmentById(id).whenComplete((optional, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取处罚编号 " + id + " 失败", error);
                this.send(sender, "punishinfo.error");
                return;
            }
            if (optional == null || optional.isEmpty()) {
                this.send(sender, "punishinfo.not-found", Placeholder.of("{id}", id));
                return;
            }
            this.runForSender(sender, () -> this.renderPunishmentInfo(sender, optional.get()));
        });
    }

    @CommandAlias("banlist")
    @CommandPermission("simpmc-punish.banlist")
    @CommandCompletion("@banlistFilters")
    @Description("查看当前生效中的封禁列表")
    @Syntax("[页码] [type:<类型,...>] [order:newest|oldest]")
    public void onBanList(CommandSender sender, @Optional String... args) {
        java.util.Optional<BanListQuery> parsed = BanListQuery.parse(args);
        if (parsed.isEmpty()) {
            this.send(sender, "errors.invalid-argument");
            return;
        }
        BanListQuery query = parsed.get();
        long offset = (query.page() - 1L) * BAN_LIST_PAGE_SIZE;
        CompletableFuture<PunishmentPage> future = this.plugin.getPunishmentDAO()
                .getActiveBansPage(offset, BAN_LIST_PAGE_SIZE, query.types(), query.order());
        future.whenComplete((result, error) -> {
            if (error != null) {
                this.plugin.getLogger().log(Level.WARNING, "读取封禁列表失败", error);
                this.send(sender, "banlist.error");
                return;
            }
            this.runForSender(sender, () -> this.sendBanList(sender, query, result));
        });
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    private void renderPunishmentInfo(CommandSender sender, Punishment punishment) {
        sender.sendMessage(this.msg().message("punishinfo.header"));
        sender.sendMessage(this.msg().message("punishinfo.id", Placeholder.of("{id}", punishment.id())));
        sender.sendMessage(this.msg().message("punishinfo.player",
                Placeholder.of("{player}", playerText(punishment))));
        sender.sendMessage(this.msg().message("punishinfo.type",
                Placeholder.of("{type}", this.msg().typeName(punishment.type()))));
        sender.sendMessage(this.msg().message("punishinfo.reason",
                Placeholder.of("{reason}", this.reasonText(punishment.reason()))));
        sender.sendMessage(this.msg().message("punishinfo.staff",
                Placeholder.of("{staff}", this.staffName(punishment))));
        sender.sendMessage(this.msg().message("punishinfo.created",
                Placeholder.of("{created}", this.durationText().date(punishment.createdAt()))));
        sender.sendMessage(this.msg().message("punishinfo.expires",
                Placeholder.of("{expires}", this.durationText().remaining(punishment.expiresAt()))));
        if (punishment.isAutoExpired()) {
            sender.sendMessage(this.msg().message("punishinfo.status-expired"));
        } else if (punishment.active()) {
            sender.sendMessage(this.msg().message("punishinfo.status-active"));
        } else {
            sender.sendMessage(this.msg().message("punishinfo.status-removed"));
        }
        if (!punishment.active()) {
            String removedBy = punishment.removedByName();
            sender.sendMessage(this.msg().message("punishinfo.removed-by",
                    Placeholder.of("{staff}", punishment.isAutoExpired()
                            ? this.msg().raw("common.system-expired", "系统自动过期")
                            : removedBy == null || removedBy.isBlank()
                                ? this.msg().raw("common.console", "控制台") : removedBy)));
            sender.sendMessage(this.msg().message("punishinfo.remove-reason",
                    Placeholder.of("{reason}", punishment.isAutoExpired()
                            ? this.msg().raw("common.system-expired", "系统自动过期")
                            : this.reasonText(punishment.removeReason()))));
            sender.sendMessage(this.msg().message("punishinfo.removed-at",
                    Placeholder.of("{created}", this.durationText().date(punishment.removedAt()))));
        }
        sender.sendMessage(this.msg().message("punishinfo.footer"));
    }

    private void sendBanList(CommandSender sender, BanListQuery query, PunishmentPage result) {
        int page = query.page();
        int total = result == null ? 0 : result.total();
        List<Punishment> punishments = result == null ? List.of() : result.punishments();
        int totalPages = total == 0 ? 1 : (total - 1) / BAN_LIST_PAGE_SIZE + 1;
        if (page > totalPages) {
            sender.sendMessage(this.msg().message("banlist.page-out-of-range",
                    Placeholder.of("{pages}", totalPages)));
            return;
        }
        if (total == 0) {
            // An empty list needs no header, filter or pagination footer.
            boolean filtered = !query.isDefaultTypeFilter() || query.order() != SortOrder.NEWEST_FIRST;
            sender.sendMessage(this.msg().message(filtered ? "banlist.empty-filtered" : "banlist.empty"));
            return;
        }
        sender.sendMessage(this.msg().message("banlist.header",
                Placeholder.of("{page}", page),
                Placeholder.of("{pages}", totalPages),
                Placeholder.of("{total}", total)));
        sender.sendMessage(this.msg().message("banlist.filter",
                Placeholder.of("{types}", query.isDefaultTypeFilter()
                        ? this.msg().raw("banlist.all-types", "全部封禁类型")
                        : String.join(", ", query.orderedTypes().stream()
                                .map(this.msg()::typeName).toList())),
                Placeholder.of("{order}", this.msg().raw(
                        query.order() == SortOrder.OLDEST_FIRST
                                ? "banlist.order-oldest" : "banlist.order-newest",
                        ""))));
        if (punishments.isEmpty()) {
            sender.sendMessage(this.msg().message("banlist.empty"));
        } else {
            int index = (page - 1) * BAN_LIST_PAGE_SIZE + 1;
            for (Punishment punishment : punishments) {
                for (var line : this.msg().messageList("banlist.entry",
                        Placeholder.of("{index}", index++),
                        Placeholder.of("{target}", targetText(punishment)),
                        Placeholder.of("{type}", this.msg().typeName(punishment.type())),
                        Placeholder.of("{staff}", this.staffName(punishment)),
                        Placeholder.of("{reason}", this.reasonText(punishment.reason())),
                        Placeholder.of("{created}", this.durationText().date(punishment.createdAt())),
                        Placeholder.of("{expires}", this.durationText().remaining(punishment.expiresAt())))) {
                    sender.sendMessage(line);
                }
            }
        }
        sender.sendMessage(this.msg().message("banlist.footer",
                Placeholder.of("{page}", page),
                Placeholder.of("{pages}", totalPages)));
    }

    private String playerText(Punishment punishment) {
        String name = punishment.targetName();
        return name == null || name.isBlank()
                ? this.msg().raw("punishinfo.unknown-player", "未知玩家") : name;
    }

    private String targetText(Punishment punishment) {
        String name = punishment.targetName();
        String ip = punishment.targetIp();
        if (name == null || name.isBlank()) {
            return ip == null || ip.isBlank()
                    ? this.msg().raw("punishinfo.unknown-target", "未知目标") : ip;
        }
        if (ip == null || ip.isBlank()) {
            return name;
        }
        return name + " (" + ip + ")";
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        this.send(sender, "errors.console-unsupported");
        return null;
    }
}
