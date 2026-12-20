package me.simpmc.simpmcpunish.gui;

import fr.mrmicky.fastinv.FastInv;
import java.util.List;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Main punishment menu. Every entry is permission gated and the history entry is
 * only shown to staff that may actually open the history menu.
 */
public class PunishmentGUI extends FastInv {
    private static final String HISTORY_PERMISSION = "simpmc-punish.history";

    private static volatile ItemStack glassPane;
    private static volatile ItemStack banItem;
    private static volatile ItemStack tempBanItem;
    private static volatile ItemStack kickItem;
    private static volatile ItemStack muteItem;
    private static volatile ItemStack tempMuteItem;
    private static volatile ItemStack historyItem;
    private static volatile ItemStack closeItem;

    private final SimpMCPunish plugin;
    private final Player staff;
    private final OfflinePlayer target;

    public static void initializeIcons() {
        SimpMCPunish plugin = SimpMCPunish.getInstance();
        if (plugin == null) {
            return;
        }
        MessagesManager messages = plugin.getMessagesManager();
        glassPane = GuiItems.item(GuiItems.resolve("gui.punish.items.glass-pane.material",
                        Material.STAINED_GLASS_PANE, (short) 7),
                " ", List.of());
        banItem = buildItem(messages, "gui.punish.items.ban", Material.BARRIER);
        tempBanItem = buildItem(messages, "gui.punish.items.tempban", Material.WATCH);
        kickItem = buildItem(messages, "gui.punish.items.kick", Material.LEATHER_BOOTS);
        muteItem = buildItem(messages, "gui.punish.items.mute", Material.PAPER);
        tempMuteItem = buildItem(messages, "gui.punish.items.tempmute", Material.BOOK_AND_QUILL);
        historyItem = buildItem(messages, "gui.punish.items.history", Material.BOOK);
        closeItem = buildItem(messages, "gui.punish.items.close", Material.STAINED_GLASS_PANE, (short) 14);
    }

    private static ItemStack buildItem(MessagesManager messages, String basePath, Material fallback) {
        return buildItem(messages, basePath, fallback, (short) 0);
    }

    private static ItemStack buildItem(MessagesManager messages, String basePath, Material fallback, short fallbackData) {
        return GuiItems.item(GuiItems.resolve(basePath + ".material", fallback, fallbackData),
                messages.message(basePath + ".name"),
                messages.messageList(basePath + ".lore"));
    }

    public PunishmentGUI(SimpMCPunish plugin, Player staff, OfflinePlayer target) {
        super(holder -> Bukkit.createInventory(holder, 45, plugin.getMessagesManager().message(
                "gui.punish.title", Placeholder.of("{player}", GuiItems.displayName(target)))));
        this.plugin = plugin;
        this.staff = staff;
        this.target = target;
    }

    public void build() {
        if (glassPane == null) {
            initializeIcons();
        }
        MessagesManager messages = this.plugin.getMessagesManager();
        for (int i = 0; i < 9; i++) {
            this.setItem(i, glassPane);
            this.setItem(36 + i, glassPane);
        }
        this.setItem(9, glassPane);
        this.setItem(17, glassPane);
        this.setItem(18, glassPane);
        this.setItem(26, glassPane);
        this.setItem(27, glassPane);
        this.setItem(35, glassPane);
        if (this.staff.hasPermission(PunishmentType.BAN.getPermission())) {
            this.setItem(11, banItem, event -> this.openReasonInput(PunishmentType.BAN, -1L));
        }
        if (this.staff.hasPermission(PunishmentType.TEMPBAN.getPermission())) {
            this.setItem(12, tempBanItem, event -> this.openDurationGUI(PunishmentType.TEMPBAN));
        }
        if (this.staff.hasPermission(PunishmentType.KICK.getPermission())) {
            this.setItem(13, kickItem, event -> this.openReasonInput(PunishmentType.KICK, -1L));
        }
        if (this.staff.hasPermission(PunishmentType.MUTE.getPermission())) {
            this.setItem(14, muteItem, event -> this.openReasonInput(PunishmentType.MUTE, -1L));
        }
        if (this.staff.hasPermission(PunishmentType.TEMPMUTE.getPermission())) {
            this.setItem(15, tempMuteItem, event -> this.openDurationGUI(PunishmentType.TEMPMUTE));
        }
        if (this.staff.hasPermission(HISTORY_PERMISSION)) {
            this.setItem(31, historyItem, event -> {
                this.staff.closeInventory();
                HistoryGUI.openAsync(this.plugin, this.staff, this.target);
            });
        }
        this.setItem(40, closeItem, event -> this.staff.closeInventory());
        this.setItem(4, this.buildHeadItem(messages));
    }

    private ItemStack buildHeadItem(MessagesManager messages) {
        String online = messages.message(this.target.isOnline() ? "online-yes" : "online-no");
        String uuid = this.target.getUniqueId().toString().substring(0, 8) + "...";
        String name = messages.message("gui.punish.items.player-head.name",
                Placeholder.of("{player}", GuiItems.displayName(this.target)));
        List<String> lore = messages.messageList("gui.punish.items.player-head.lore",
                Placeholder.of("{uuid}", uuid),
                Placeholder.of("{online}", online));
        LegacyMaterial.Resolved material = GuiItems.resolve("gui.punish.items.player-head.material",
                Material.SKULL_ITEM, (short) 3);
        if (material.material() == Material.SKULL_ITEM) {
            return GuiItems.head(this.target, name, lore);
        }
        return GuiItems.item(material, name, lore);
    }

    private void openDurationGUI(PunishmentType type) {
        if (!this.staff.hasPermission(type.getPermission())) {
            this.staff.closeInventory();
            this.staff.sendMessage(this.plugin.getMessagesManager().message("input.reason.no-permission"));
            return;
        }
        this.staff.closeInventory();
        DurationGUI.openAsync(this.plugin, this.staff, this.target, type);
    }

    private void openReasonInput(PunishmentType type, long durationMs) {
        if (!this.staff.hasPermission(type.getPermission())) {
            this.staff.closeInventory();
            this.staff.sendMessage(this.plugin.getMessagesManager().message("input.reason.no-permission"));
            return;
        }
        this.staff.closeInventory();
        new ReasonInputHandler(this.plugin, this.staff, this.target, type, durationMs).start();
    }

    /** Opens this menu for the staff member it was created for. */
    public void open() {
        this.open(this.staff);
    }

    /** Builds and opens the menu on the staff member's own thread. */
    public static void openAsync(SimpMCPunish plugin, Player staff, OfflinePlayer target) {
        plugin.getSchedulerManager().runForEntity(staff, () -> {
            PunishmentGUI gui = new PunishmentGUI(plugin, staff, target);
            gui.build();
            gui.open();
        });
    }
}
