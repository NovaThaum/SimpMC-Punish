package me.simpmc.simpmcpunish.gui;

import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;

/**
 * Resolves a configured menu icon to a Spigot 1.8 {@link Material} plus the
 * legacy data value.
 *
 * <p>{@code messages.yml} keeps shipping modern (1.13+) names such as
 * {@code GRAY_STAINED_GLASS_PANE}, {@code PLAYER_HEAD}, {@code LIME_DYE} and
 * {@code RED_WOOL} because the resource file is shared with the Paper line. This
 * class maps those names onto their 1.8 equivalents and also accepts real 1.8
 * names (optionally with an explicit {@code NAME:data} suffix).</p>
 */
final class LegacyMaterial {

    /** A 1.8 material together with its legacy data value. */
    record Resolved(Material material, short data) {
        static Resolved of(Material material) {
            return new Resolved(material, (short) 0);
        }
    }

    /** Dye/wool/glass/clay colour metadata: {@code WHITE} = 0 ... {@code BLACK} = 15. */
    private static final Map<String, Integer> COLOR_DATA = Map.ofEntries(
            Map.entry("WHITE", 0),
            Map.entry("ORANGE", 1),
            Map.entry("MAGENTA", 2),
            Map.entry("LIGHT_BLUE", 3),
            Map.entry("YELLOW", 4),
            Map.entry("LIME", 5),
            Map.entry("PINK", 6),
            Map.entry("GRAY", 7),
            Map.entry("LIGHT_GRAY", 8),
            Map.entry("CYAN", 9),
            Map.entry("PURPLE", 10),
            Map.entry("BLUE", 11),
            Map.entry("BROWN", 12),
            Map.entry("GREEN", 13),
            Map.entry("RED", 14),
            Map.entry("BLACK", 15)
    );

    /** Dye metadata for {@code INK_SACK}: {@code WHITE} = 15 ... {@code BLACK} = 0. */
    private static final Map<String, Integer> DYE_DATA = Map.ofEntries(
            Map.entry("WHITE", 15),
            Map.entry("ORANGE", 14),
            Map.entry("MAGENTA", 13),
            Map.entry("LIGHT_BLUE", 12),
            Map.entry("YELLOW", 11),
            Map.entry("LIME", 10),
            Map.entry("PINK", 9),
            Map.entry("GRAY", 8),
            Map.entry("LIGHT_GRAY", 7),
            Map.entry("CYAN", 6),
            Map.entry("PURPLE", 5),
            Map.entry("BLUE", 4),
            Map.entry("BROWN", 3),
            Map.entry("GREEN", 2),
            Map.entry("RED", 1),
            Map.entry("BLACK", 0)
    );

    private static final String STAINED_GLASS_PANE_SUFFIX = "_STAINED_GLASS_PANE";
    private static final String WOOL_SUFFIX = "_WOOL";
    private static final String CONCRETE_SUFFIX = "_CONCRETE";
    private static final String DYE_SUFFIX = "_DYE";

    private LegacyMaterial() {
    }

    /**
     * Resolves {@code configured} to a 1.8 material.
     *
     * @return the resolved material, or {@code null} when the configured value is
     *         neither a known modern name nor a valid 1.8 material
     */
    static Resolved resolve(String configured) {
        if (configured == null) {
            return null;
        }
        String name = configured.trim();
        if (name.isEmpty()) {
            return null;
        }
        short explicitData = -1;
        int colon = name.indexOf(':');
        if (colon > 0) {
            String suffix = name.substring(colon + 1).trim();
            // A colon can be a data separator ("WOOL:14") or the namespace prefix
            // ("minecraft:barrier"); only an all-digit suffix is data.
            if (!suffix.isEmpty() && suffix.chars().allMatch(Character::isDigit)) {
                try {
                    explicitData = Short.parseShort(suffix);
                    name = name.substring(0, colon).trim();
                } catch (NumberFormatException invalidData) {
                    return null;
                }
            }
        }
        String upper = name.toUpperCase(Locale.ROOT);
        if (upper.startsWith("MINECRAFT:")) {
            upper = upper.substring("MINECRAFT:".length());
        }
        Resolved modern = modernName(upper);
        if (modern != null) {
            return explicitData < 0 ? modern : new Resolved(modern.material(), explicitData);
        }
        Material legacy = Material.matchMaterial(upper);
        if (legacy == null || legacy == Material.AIR) {
            return null;
        }
        return new Resolved(legacy, explicitData < 0 ? 0 : explicitData);
    }

    /** Maps the modern (1.13+) names that appear in {@code messages.yml} onto 1.8. */
    private static Resolved modernName(String upper) {
        return switch (upper) {
            case "CLOCK" -> Resolved.of(Material.WATCH);
            case "PLAYER_HEAD", "SKULL_ITEM" -> new Resolved(Material.SKULL_ITEM, (short) 3);
            case "WRITABLE_BOOK" -> Resolved.of(Material.BOOK_AND_QUILL);
            case "WRITTEN_BOOK" -> Resolved.of(Material.WRITTEN_BOOK);
            case "LIGHT_GRAY_STAINED_GLASS_PANE" -> new Resolved(Material.STAINED_GLASS_PANE, (short) 8);
            default -> coloredName(upper);
        };
    }

    private static Resolved coloredName(String upper) {
        if (upper.endsWith(STAINED_GLASS_PANE_SUFFIX)) {
            Integer data = COLOR_DATA.get(prefix(upper, STAINED_GLASS_PANE_SUFFIX));
            return data == null ? null : new Resolved(Material.STAINED_GLASS_PANE, data.shortValue());
        }
        if (upper.endsWith(WOOL_SUFFIX)) {
            Integer data = COLOR_DATA.get(prefix(upper, WOOL_SUFFIX));
            return data == null ? null : new Resolved(Material.WOOL, data.shortValue());
        }
        if (upper.endsWith(CONCRETE_SUFFIX)) {
            Integer data = COLOR_DATA.get(prefix(upper, CONCRETE_SUFFIX));
            return data == null ? null : new Resolved(Material.STAINED_CLAY, data.shortValue());
        }
        if (upper.endsWith(DYE_SUFFIX)) {
            Integer data = DYE_DATA.get(prefix(upper, DYE_SUFFIX));
            return data == null ? null : new Resolved(Material.INK_SACK, data.shortValue());
        }
        return null;
    }

    private static String prefix(String value, String suffix) {
        return value.substring(0, value.length() - suffix.length());
    }
}
