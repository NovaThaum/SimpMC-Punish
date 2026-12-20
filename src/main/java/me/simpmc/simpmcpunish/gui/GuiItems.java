package me.simpmc.simpmcpunish.gui;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.util.MessagesManager;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Small helpers shared by the menus.
 *
 * <p>Items are built from legacy {@code '§'} strings so player supplied values
 * (names, reasons) are inserted as sanitized literal text and can never inject
 * formatting. The configured {@code material} keys are resolved through
 * {@link LegacyMaterial}; an invalid material is logged exactly once instead of
 * on every reload.</p>
 */
final class GuiItems {
    private static final Set<String> WARNED_MATERIALS = ConcurrentHashMap.newKeySet();

    private GuiItems() {
    }

    /** Builds an item with a legacy name and legacy lore. */
    static ItemStack item(Material material, short data, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material == null ? Material.STONE : material, 1, data);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        if (name != null) {
            meta.setDisplayName(name);
        }
        if (lore != null && !lore.isEmpty()) {
            meta.setLore(lore);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    static ItemStack item(Material material, String name, List<String> lore) {
        return item(material, (short) 0, name, lore);
    }

    static ItemStack item(LegacyMaterial.Resolved resolved, String name, List<String> lore) {
        return item(resolved.material(), resolved.data(), name, lore);
    }

    /**
     * Builds a player head for {@code owner}.
     *
     * <p>1.8 only exposes {@link SkullMeta#setOwner(String)}, so the head uses the
     * target's name when it is known; otherwise the default skull texture is kept.</p>
     */
    static ItemStack head(OfflinePlayer owner, String name, List<String> lore) {
        ItemStack stack = new ItemStack(Material.SKULL_ITEM, 1, (short) 3);
        ItemMeta meta = stack.getItemMeta();
        if (!(meta instanceof SkullMeta skull)) {
            return item(Material.SKULL_ITEM, (short) 3, name, lore);
        }
        if (owner != null) {
            String ownerName = owner.getName();
            if (ownerName != null && !ownerName.isBlank()) {
                try {
                    skull.setOwner(ownerName);
                } catch (RuntimeException unavailableProfile) {
                    // Keep the default head texture: setting the owner failed.
                }
            }
        }
        if (name != null) {
            skull.setDisplayName(name);
        }
        if (lore != null && !lore.isEmpty()) {
            skull.setLore(lore);
        }
        stack.setItemMeta(skull);
        return stack;
    }

    /**
     * Resolves a configured material, falling back to {@code fallback} and logging
     * an invalid value once.
     */
    static LegacyMaterial.Resolved resolve(String path, Material fallback, short fallbackData) {
        LegacyMaterial.Resolved fallbackResolved = new LegacyMaterial.Resolved(fallback, fallbackData);
        SimpMCPunish plugin = SimpMCPunish.getInstance();
        if (plugin == null) {
            return fallbackResolved;
        }
        MessagesManager messages = plugin.getMessagesManager();
        String configured = messages.raw(path, "");
        if (configured == null || configured.isBlank()) {
            return fallbackResolved;
        }
        LegacyMaterial.Resolved resolved = LegacyMaterial.resolve(configured);
        if (resolved == null) {
            String warningKey = path + '=' + configured;
            if (WARNED_MATERIALS.add(warningKey)) {
                plugin.getLogger().warning("菜单材质配置无效: " + path + " = " + configured
                        + "，已回退为 " + fallback.name());
            }
            return fallbackResolved;
        }
        return resolved;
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