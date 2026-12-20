package me.simpmc.simpmcpunish.gui;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.util.MessagesManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Small helpers shared by the menus.
 *
 * <p>Items are built from Adventure {@link Component}s so player supplied values
 * (names, reasons) are inserted as literal text and can never inject markup. The
 * configured {@code material} keys are honoured with a hardcoded fallback, and an
 * invalid material is logged exactly once instead of on every reload.</p>
 */
final class GuiItems {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final Set<String> WARNED_MATERIALS = ConcurrentHashMap.newKeySet();

    private GuiItems() {
    }

    /** Builds an item with a component name and component lore. */
    static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(material == null ? Material.STONE : material);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        if (name != null) {
            meta.displayName(name);
        }
        if (lore != null && !lore.isEmpty()) {
            meta.lore(lore);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /**
     * Builds a player head for {@code owner}. When the profile is not available
     * (never joined / offline mode) the plain head is used instead.
     */
    static ItemStack head(OfflinePlayer owner, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = stack.getItemMeta();
        if (!(meta instanceof SkullMeta skull)) {
            return item(Material.PLAYER_HEAD, name, lore);
        }
        if (owner != null) {
            try {
                skull.setOwningPlayer(owner);
            } catch (RuntimeException unavailableProfile) {
                // Fall back to the default head texture: the profile stays unset.
            }
        }
        if (name != null) {
            skull.displayName(name);
        }
        if (lore != null && !lore.isEmpty()) {
            skull.lore(lore);
        }
        stack.setItemMeta(skull);
        return stack;
    }

    /**
     * Resolves a configured material, falling back to {@code fallback} and logging
     * an invalid value once.
     */
    static Material material(String path, Material fallback) {
        SimpMCPunish plugin = SimpMCPunish.getInstance();
        if (plugin == null) {
            return fallback;
        }
        MessagesManager messages = plugin.getMessagesManager();
        String configured = messages.raw(path, "");
        if (configured == null || configured.isBlank()) {
            return fallback;
        }
        Material matched = Material.matchMaterial(configured.trim());
        if (matched == null || !matched.isItem()) {
            String warningKey = path + '=' + configured;
            if (WARNED_MATERIALS.add(warningKey)) {
                plugin.getLogger().warning("菜单材质配置无效: " + path + " = " + configured
                        + "，已回退为 " + fallback.name());
            }
            return fallback;
        }
        return matched;
    }

    /** Renders a message and returns its plain text (for placeholders that need plain values). */
    static String plain(Component component) {
        return component == null ? "" : PLAIN.serialize(component);
    }

    /** Returns a stable display name for a target that may not have a profile. */
    static String displayName(OfflinePlayer player) {
        if (player == null) {
            return "";
        }
        String name = player.getName();
        return name == null || name.isBlank() ? player.getUniqueId().toString() : name;
    }
}
