package me.simpmc.simpmcpunish.gui;

import fr.mrmicky.fastinv.FastInv;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import me.simpmc.simpmcpunish.util.TimeUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Duration selection menu for temporary punishments.
 *
 * <p>The preset buttons are generated from {@code config.yml}
 * {@code durations.presets}: adding or removing an entry immediately changes the
 * menu, and the generic {@code gui.duration.items.preset} name/lore template is
 * reused for every button.</p>
 */
public class DurationGUI extends FastInv {
    private static final int[] PRESET_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 23, 24, 25};
    private static final Set<String> WARNED_PRESETS = ConcurrentHashMap.newKeySet();

    private static volatile ItemStack glassPane;
    private static volatile ItemStack backItem;
    private static volatile ItemStack permanentItem;
    private static volatile ItemStack customItem;
    private static volatile List<Preset> presets = List.of();

    /** One generated duration preset button. */
    private record Preset(long durationMillis, ItemStack item) {
    }

    private final SimpMCPunish plugin;
    private final Player staff;
    private final OfflinePlayer target;
    private final PunishmentType type;

    public static void initializeIcons() {
        SimpMCPunish plugin = SimpMCPunish.getInstance();
        if (plugin == null) {
            return;
        }
        MessagesManager messages = plugin.getMessagesManager();
        glassPane = GuiItems.item(GuiItems.material("gui.duration.items.glass-pane.material",
                        Material.GRAY_STAINED_GLASS_PANE),
                Component.text(" "), List.of());
        backItem = buildItem(messages, "gui.duration.items.back", Material.ARROW);
        permanentItem = buildItem(messages, "gui.duration.items.permanent", Material.BEDROCK);
        customItem = buildItem(messages, "gui.duration.items.custom", Material.NAME_TAG);
        Material presetMaterial = GuiItems.material("gui.duration.items.preset.material", Material.CLOCK);
        List<Preset> built = new ArrayList<>();
        for (String rawPreset : plugin.getConfig().getStringList("durations.presets")) {
            if (rawPreset == null || rawPreset.isBlank()) {
                continue;
            }
            long durationMillis = TimeUtil.parseDurationMillis(rawPreset);
            if (durationMillis <= 0L) {
                if (WARNED_PRESETS.add(rawPreset)) {
                    plugin.getLogger().warning("忽略无效的菜单时长预设: " + rawPreset);
                }
                continue;
            }
            String formatted = plugin.getPunishmentManager().durationText().format(durationMillis);
            Component name = messages.message("gui.duration.items.preset.name",
                    Placeholder.of("{duration}", formatted),
                    Placeholder.of("{raw}", rawPreset));
            List<Component> lore = messages.messageList("gui.duration.items.preset.lore",
                    Placeholder.of("{duration}", formatted),
                    Placeholder.of("{raw}", rawPreset));
            built.add(new Preset(durationMillis, GuiItems.item(presetMaterial, name, lore)));
        }
        presets = List.copyOf(built);
    }

    private static ItemStack buildItem(MessagesManager messages, String basePath, Material fallback) {
        Material material = GuiItems.material(basePath + ".material", fallback);
        return GuiItems.item(material,
                messages.message(basePath + ".name"),
                messages.messageList(basePath + ".lore"));
    }

    public DurationGUI(SimpMCPunish plugin, Player staff, OfflinePlayer target, PunishmentType type) {
        super(holder -> Bukkit.createInventory(holder, 36, plugin.getMessagesManager().message(
                "gui.duration.title", Placeholder.of("{player}", GuiItems.displayName(target)))));
        this.plugin = plugin;
        this.staff = staff;
        this.target = target;
        this.type = type;
    }

    public void build() {
        if (glassPane == null) {
            initializeIcons();
        }
        for (int i = 0; i < 9; i++) {
            this.setItem(i, glassPane);
            this.setItem(27 + i, glassPane);
        }
        List<Preset> currentPresets = presets;
        for (int i = 0; i < currentPresets.size() && i < PRESET_SLOTS.length; i++) {
            Preset preset = currentPresets.get(i);
            this.setItem(PRESET_SLOTS[i], preset.item(), event -> this.selectDuration(preset.durationMillis()));
        }
        this.setItem(22, permanentItem, event -> this.selectPermanent());
        this.setItem(31, customItem, event -> this.startCustomDuration());
        this.setItem(27, backItem, event -> PunishmentGUI.openAsync(this.plugin, this.staff, this.target));
    }

    private void selectDuration(long durationMillis) {
        this.staff.closeInventory();
        new ReasonInputHandler(this.plugin, this.staff, this.target, this.type, durationMillis).start();
    }

    private void selectPermanent() {
        this.staff.closeInventory();
        PunishmentType permanentType = switch (this.type) {
            case TEMPBAN -> PunishmentType.BAN;
            case TEMPMUTE -> PunishmentType.MUTE;
            default -> this.type;
        };
        if (!this.staff.hasPermission(permanentType.getPermission())) {
            this.staff.sendMessage(this.plugin.getMessagesManager().message("input.custom-duration.no-permission-permanent"));
            return;
        }
        new ReasonInputHandler(this.plugin, this.staff, this.target, permanentType, -1L).start();
    }

    private void startCustomDuration() {
        this.staff.closeInventory();
        new CustomDurationHandler(this.plugin, this.staff, this.target, this.type).start();
    }

    /** Opens this menu for the staff member it was created for. */
    public void open() {
        this.open(this.staff);
    }

    /** Builds and opens the menu on the staff member's own thread. */
    public static void openAsync(SimpMCPunish plugin, Player staff, OfflinePlayer target, PunishmentType type) {
        plugin.getSchedulerManager().runForEntity(staff, () -> {
            DurationGUI gui = new DurationGUI(plugin, staff, target, type);
            gui.build();
            gui.open();
        });
    }
}
