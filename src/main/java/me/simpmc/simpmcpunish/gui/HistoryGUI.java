package me.simpmc.simpmcpunish.gui;

import fr.mrmicky.fastinv.FastInv;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.database.PunishmentRepository;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Paginated punishment history menu.
 *
 * <p>The menu requires {@code simpmc-punish.history} at the command layer and when
 * it is opened from the punishment menu; the back button additionally requires
 * {@code simpmc-punish.punish} so a history-only role cannot open the punishment
 * menu through the GUI. Every piece of text comes from {@code messages.yml}.</p>
 */
public class HistoryGUI extends FastInv {
    private static final String HISTORY_PERMISSION = "simpmc-punish.history";
    private static final String PUNISH_PERMISSION = "simpmc-punish.punish";
    private static final int[] ITEM_SLOTS = {
            10, 11, 12, 13, 14, 15, 16, 17, 19, 20, 21, 22, 23, 24, 25, 26,
            28, 29, 30, 31, 32, 33, 34, 35, 37, 38, 39, 40, 41, 42, 43, 44
    };
    private static final int ITEMS_PER_PAGE = ITEM_SLOTS.length;

    private static volatile ItemStack glassPane;
    private static volatile ItemStack prevPageItem;
    private static volatile ItemStack nextPageItem;
    private static volatile ItemStack backItem;

    private final SimpMCPunish plugin;
    private final Player staff;
    private final OfflinePlayer target;
    private final List<Punishment> history;
    private final int page;

    public static void initializeIcons() {
        SimpMCPunish plugin = SimpMCPunish.getInstance();
        if (plugin == null) {
            return;
        }
        MessagesManager messages = plugin.getMessagesManager();
        glassPane = GuiItems.item(GuiItems.resolve("gui.history.items.glass-pane.material",
                        Material.STAINED_GLASS_PANE, (short) 7),
                " ", List.of());
        prevPageItem = buildItem(messages, "gui.history.items.prev-page", Material.ARROW);
        nextPageItem = buildItem(messages, "gui.history.items.next-page", Material.ARROW);
        backItem = buildItem(messages, "gui.history.items.back", Material.BARRIER);
    }

    private static ItemStack buildItem(MessagesManager messages, String basePath, Material fallback) {
        return GuiItems.item(GuiItems.resolve(basePath + ".material", fallback, (short) 0),
                messages.message(basePath + ".name"),
                messages.messageList(basePath + ".lore"));
    }

    public HistoryGUI(SimpMCPunish plugin, Player staff, OfflinePlayer target, List<Punishment> history) {
        this(plugin, staff, target, history, 0);
    }

    public HistoryGUI(SimpMCPunish plugin, Player staff, OfflinePlayer target, List<Punishment> history, int page) {
        super(holder -> Bukkit.createInventory(holder, 54, plugin.getMessagesManager().message(
                "gui.history.title",
                Placeholder.of("{player}", GuiItems.displayName(target)),
                Placeholder.of("{page}", page + 1))));
        this.plugin = plugin;
        this.staff = staff;
        this.target = target;
        this.history = history;
        this.page = Math.max(0, page);
    }

    public void build() {
        if (glassPane == null) {
            initializeIcons();
        }
        MessagesManager messages = this.plugin.getMessagesManager();
        long total = this.history.size();
        long active = this.history.stream().filter(punishment -> punishment.active() && !punishment.isExpired()).count();
        for (int i = 0; i < 9; i++) {
            this.setItem(i, glassPane);
            this.setItem(45 + i, glassPane);
        }
        this.setItem(4, this.buildHeadItem(messages, total, active));

        int startIndex = this.page * ITEMS_PER_PAGE;
        int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, this.history.size());
        for (int slot = 0; startIndex + slot < endIndex; slot++) {
            this.setItem(ITEM_SLOTS[slot], this.buildPunishmentItem(this.history.get(startIndex + slot), messages));
        }
        if (this.page > 0) {
            this.setItem(45, prevPageItem, event -> this.openPage(this.page - 1));
        }
        int totalPages = this.totalPages();
        if (this.page < totalPages - 1) {
            this.setItem(53, nextPageItem, event -> this.openPage(this.page + 1));
        }
        if (this.staff.hasPermission(PUNISH_PERMISSION)) {
            this.setItem(49, backItem, event -> PunishmentGUI.openAsync(this.plugin, this.staff, this.target));
        }
    }

    private ItemStack buildHeadItem(MessagesManager messages, long total, long active) {
        String name = messages.message("gui.history.items.player-head.name",
                Placeholder.of("{player}", GuiItems.displayName(this.target)));
        List<String> lore = messages.messageList("gui.history.items.player-head.lore",
                Placeholder.of("{total}", total),
                Placeholder.of("{limit}", PunishmentRepository.HISTORY_LIMIT),
                Placeholder.of("{active}", active),
                Placeholder.of("{page}", this.page + 1),
                Placeholder.of("{pages}", this.totalPages()));
        LegacyMaterial.Resolved material = GuiItems.resolve("gui.history.items.player-head.material",
                Material.SKULL_ITEM, (short) 3);
        if (material.material() == Material.SKULL_ITEM) {
            return GuiItems.head(this.target, name, lore);
        }
        return GuiItems.item(material, name, lore);
    }

    private ItemStack buildPunishmentItem(Punishment punishment, MessagesManager messages) {
        List<String> lore = new ArrayList<>(messages.messageList("gui.history.item.lore",
                Placeholder.of("{id}", punishment.id()),
                Placeholder.of("{type}", messages.typeName(punishment.type())),
                Placeholder.of("{reason}", this.reason(punishment.reason())),
                Placeholder.of("{staff}", this.staffName(punishment.staffName())),
                Placeholder.of("{created}", this.plugin.getPunishmentManager().durationText().date(punishment.createdAt())),
                Placeholder.of("{duration}", this.plugin.getPunishmentManager().durationText().remaining(punishment.expiresAt())),
                Placeholder.of("{status}", this.status(punishment))));
        if (!punishment.active()) {
            lore.addAll(messages.messageList("gui.history.item.removed",
                    Placeholder.of("{staff}", punishment.isAutoExpired()
                            ? messages.raw("common.system-expired", "系统自动过期")
                            : this.staffName(punishment.removedByName())),
                    Placeholder.of("{reason}", punishment.isAutoExpired()
                            ? messages.raw("common.system-expired", "系统自动过期")
                            : this.reason(punishment.removeReason())),
                    Placeholder.of("{created}", this.plugin.getPunishmentManager().durationText().date(punishment.removedAt()))));
        }
        String name = messages.message("gui.history.item.name",
                Placeholder.of("{id}", punishment.id()),
                Placeholder.of("{type}", messages.typeName(punishment.type())));
        return GuiItems.item(materialForType(punishment.type()), name, lore);
    }

    private String status(Punishment punishment) {
        MessagesManager messages = this.plugin.getMessagesManager();
        if (punishment.isAutoExpired()) {
            // The row stays in the table after expiry; show it as expired rather
            // than as a staff removal.
            return messages.raw("gui.history.status.expired", "已过期");
        }
        if (!punishment.active()) {
            return messages.raw("gui.history.status.removed", "已移除");
        }
        if (punishment.isExpired()) {
            return messages.raw("gui.history.status.expired", "已过期");
        }
        return messages.raw("gui.history.status.active", "生效中");
    }

    private String reason(String reason) {
        return reason == null || reason.isBlank()
                ? this.plugin.getMessagesManager().raw("punishments.no-reason", "未填写原因")
                : reason;
    }

    private String staffName(String staffName) {
        return staffName == null || staffName.isBlank()
                ? this.plugin.getMessagesManager().raw("common.console", "控制台")
                : staffName;
    }

    private int totalPages() {
        return Math.max(1, (this.history.size() - 1) / ITEMS_PER_PAGE + 1);
    }

    private void openPage(int newPage) {
        this.staff.closeInventory();
        HistoryGUI gui = new HistoryGUI(this.plugin, this.staff, this.target, this.history, newPage);
        gui.build();
        gui.open();
    }

    /** Opens this menu for the staff member it was created for. */
    public void open() {
        this.open(this.staff);
    }

    /**
     * Loads the history asynchronously and opens the menu on the staff member's
     * own thread. Permission is checked before the database is touched.
     */
    public static void openAsync(SimpMCPunish plugin, Player staff, OfflinePlayer target) {
        MessagesManager messages = plugin.getMessagesManager();
        if (!staff.hasPermission(HISTORY_PERMISSION)) {
            plugin.getSchedulerManager().runForEntity(staff, () -> staff.sendMessage(messages.message("errors.no-permission")));
            return;
        }
        plugin.getSchedulerManager().runForEntity(staff,
                () -> staff.sendMessage(messages.message("input.reason.loading-history")));
        plugin.getPunishmentManager().getHistory(target.getUniqueId()).whenComplete((history, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "读取处罚历史失败: " + GuiItems.displayName(target), error);
                plugin.getSchedulerManager().runForEntity(staff,
                        () -> staff.sendMessage(messages.message("errors.history-failed")));
                return;
            }
            List<Punishment> snapshot = history == null ? List.of() : List.copyOf(history);
            plugin.getSchedulerManager().runForEntity(staff, () -> {
                HistoryGUI gui = new HistoryGUI(plugin, staff, target, snapshot);
                gui.build();
                gui.open();
            });
        });
    }

    /** 1.8 icon for each punishment type: {@code WOOL} or {@code STAINED_CLAY} plus colour data. */
    private static LegacyMaterial.Resolved materialForType(PunishmentType type) {
        return switch (type) {
            case BAN -> new LegacyMaterial.Resolved(Material.WOOL, (short) 14);
            case TEMPBAN -> new LegacyMaterial.Resolved(Material.WOOL, (short) 1);
            case BANIP -> new LegacyMaterial.Resolved(Material.STAINED_CLAY, (short) 14);
            case TEMPBANIP -> new LegacyMaterial.Resolved(Material.STAINED_CLAY, (short) 1);
            case MUTE -> new LegacyMaterial.Resolved(Material.WOOL, (short) 4);
            case TEMPMUTE -> new LegacyMaterial.Resolved(Material.WOOL, (short) 5);
            case MUTEIP -> new LegacyMaterial.Resolved(Material.STAINED_CLAY, (short) 4);
            case TEMPMUTEIP -> new LegacyMaterial.Resolved(Material.STAINED_CLAY, (short) 5);
            case WARN -> new LegacyMaterial.Resolved(Material.WOOL, (short) 4);
            case TEMPWARN -> new LegacyMaterial.Resolved(Material.WOOL, (short) 1);
            case KICK -> new LegacyMaterial.Resolved(Material.WOOL, (short) 3);
        };
    }
}