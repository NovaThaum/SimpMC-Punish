package me.simpmc.simpmcpunish.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * Verifies the modern-name to 1.8 material/data mapping used by the menus.
 *
 * <p>Runs without a server because {@link Material} is a plain enum; this is the
 * runtime-level check for the material mapping that the Paper line got for free.</p>
 */
class LegacyMaterialTest {

    private static void assertMapped(String configured, Material material, int data) {
        LegacyMaterial.Resolved resolved = LegacyMaterial.resolve(configured);
        assertEquals(material, resolved.material(), "material for " + configured);
        assertEquals((short) data, resolved.data(), "data for " + configured);
    }

    @Test
    void mapsModernColoredNamesToLegacyMaterialAndData() {
        assertMapped("GRAY_STAINED_GLASS_PANE", Material.STAINED_GLASS_PANE, 7);
        assertMapped("RED_STAINED_GLASS_PANE", Material.STAINED_GLASS_PANE, 14);
        assertMapped("LIGHT_BLUE_STAINED_GLASS_PANE", Material.STAINED_GLASS_PANE, 3);
        assertMapped("RED_WOOL", Material.WOOL, 14);
        assertMapped("LIME_WOOL", Material.WOOL, 5);
        assertMapped("RED_CONCRETE", Material.STAINED_CLAY, 14);
        assertMapped("LIGHT_GRAY_CONCRETE", Material.STAINED_CLAY, 8);
    }

    @Test
    void mapsDyeNamesToInkSackWithReversedData() {
        assertMapped("LIME_DYE", Material.INK_SACK, 10);
        assertMapped("YELLOW_DYE", Material.INK_SACK, 11);
        assertMapped("WHITE_DYE", Material.INK_SACK, 15);
        assertMapped("BLACK_DYE", Material.INK_SACK, 0);
        assertMapped("RED_DYE", Material.INK_SACK, 1);
    }

    @Test
    void mapsModernAliases() {
        assertMapped("CLOCK", Material.WATCH, 0);
        assertMapped("clock", Material.WATCH, 0);
        assertMapped("PLAYER_HEAD", Material.SKULL_ITEM, 3);
        assertMapped("WRITABLE_BOOK", Material.BOOK_AND_QUILL, 0);
        assertMapped("WRITTEN_BOOK", Material.WRITTEN_BOOK, 0);
    }

    @Test
    void acceptsReal18NamesNamespacesAndExplicitData() {
        assertMapped("BARRIER", Material.BARRIER, 0);
        assertMapped("minecraft:barrier", Material.BARRIER, 0);
        assertMapped("STAINED_GLASS_PANE:14", Material.STAINED_GLASS_PANE, 14);
        assertMapped("WOOL:5", Material.WOOL, 5);
    }

    @Test
    void rejectsUnknownAndAir() {
        assertNull(LegacyMaterial.resolve("NOT_A_REAL_MATERIAL"));
        assertNull(LegacyMaterial.resolve("AIR"));
        assertNull(LegacyMaterial.resolve(""));
        assertNull(LegacyMaterial.resolve(null));
    }
}