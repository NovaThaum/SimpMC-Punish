package me.simpmc.simpmcpunish.util;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Text helpers shared by the whole plugin.
 *
 * <p>Message templates from {@code messages.yml} may use either MiniMessage tags
 * or legacy {@code &}/{@code 0} colour codes. Player supplied values must never
 * be parsed: use {@link #parseTemplate(String)} to render the template first and
 * substitute values as literal {@link Component}s (see {@link MessagesManager}).</p>
 */
public final class MessageUtil {
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('\u00a7')
            .hexColors()
            .build();
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final Pattern MINI_MESSAGE_PATTERN = Pattern.compile("<[a-zA-Z_#/][^<>]*>");

    private MessageUtil() {
    }

    /** Converts {@code &}/{@code &#rrggbb} colour codes into legacy {@code 0} codes. */
    public static String colorize(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }
        Matcher matcher = HEX_PATTERN.matcher(message);
        StringBuilder buffer = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("\u00a7x");
            for (char c : hex.toCharArray()) {
                replacement.append('\u00a7').append(c);
            }
            matcher.appendReplacement(buffer, replacement.toString());
        }
        matcher.appendTail(buffer);
        return translateAmpersandCodes(buffer.toString());
    }

    /**
     * Renders a trusted template (from {@code messages.yml}) into a component.
     * Never pass player supplied text here; substitute it afterwards instead.
     */
    public static Component parseTemplate(String template) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }
        boolean hasMiniMessage = MINI_MESSAGE_PATTERN.matcher(template).find();
        boolean hasLegacy = template.indexOf('&') >= 0 || template.indexOf('\u00a7') >= 0;
        if (hasMiniMessage) {
            try {
                String mini = hasLegacy ? convertLegacyToMiniMessage(template) : template;
                return MINI_MESSAGE.deserialize(mini);
            } catch (RuntimeException ignored) {
                // Fall back to the legacy/plain rendering below.
            }
        }
        if (hasLegacy) {
            return LEGACY.deserialize(colorize(template));
        }
        return Component.text(template);
    }

    /** Wraps literal text in a component without parsing any markup. */
    public static Component text(String value) {
        return Component.text(value == null ? "" : value);
    }

    /** Serialises a component back to a legacy {@code 0} string (item lore, config output). */
    public static String toLegacyString(Component component) {
        return component == null ? "" : LEGACY.serialize(component);
    }

    /**
     * Replaces every placeholder in {@code values} in a single pass.
     *
     * <p>All tokens are combined into one regular expression so a plain text node
     * containing several placeholders (for example {@code 第 {page}/{pages} 页})
     * has every placeholder replaced. Values are inserted as literal components,
     * therefore a value that happens to contain another token is not substituted
     * again.</p>
     */
    public static Component substitute(Component component, Map<String, String> values) {
        if (component == null) {
            return Component.empty();
        }
        if (values == null || values.isEmpty()) {
            return component;
        }
        StringBuilder regex = new StringBuilder();
        for (String token : values.keySet()) {
            if (regex.length() > 0) {
                regex.append('|');
            }
            regex.append(Pattern.quote(token));
        }
        Pattern pattern = Pattern.compile(regex.toString());
        return component.replaceText(builder -> builder.match(pattern)
                .replacement((MatchResult match, TextComponent.Builder ignored) -> {
                    String replacement = values.get(match.group());
                    return Component.text(replacement == null ? "" : replacement);
                }));
    }

    private static String translateAmpersandCodes(String message) {
        char[] chars = message.toCharArray();
        for (int i = 0; i < chars.length - 1; ++i) {
            if (chars[i] != '&' || !isColorCode(chars[i + 1])) {
                continue;
            }
            chars[i] = '\u00a7';
            chars[i + 1] = Character.toLowerCase(chars[i + 1]);
        }
        return new String(chars);
    }

    private static boolean isColorCode(char c) {
        return "0123456789AaBbCcDdEeFfKkLlMmNnOoRr".indexOf(c) > -1;
    }

    private static String convertLegacyToMiniMessage(String message) {
        String result = message;
        result = result.replace("&0", "<black>").replace("\u00a70", "<black>");
        result = result.replace("&1", "<dark_blue>").replace("\u00a71", "<dark_blue>");
        result = result.replace("&2", "<dark_green>").replace("\u00a72", "<dark_green>");
        result = result.replace("&3", "<dark_aqua>").replace("\u00a73", "<dark_aqua>");
        result = result.replace("&4", "<dark_red>").replace("\u00a74", "<dark_red>");
        result = result.replace("&5", "<dark_purple>").replace("\u00a75", "<dark_purple>");
        result = result.replace("&6", "<gold>").replace("\u00a76", "<gold>");
        result = result.replace("&7", "<gray>").replace("\u00a77", "<gray>");
        result = result.replace("&8", "<dark_gray>").replace("\u00a78", "<dark_gray>");
        result = result.replace("&9", "<blue>").replace("\u00a79", "<blue>");
        result = result.replace("&a", "<green>").replace("\u00a7a", "<green>");
        result = result.replace("&A", "<green>").replace("\u00a7A", "<green>");
        result = result.replace("&b", "<aqua>").replace("\u00a7b", "<aqua>");
        result = result.replace("&B", "<aqua>").replace("\u00a7B", "<aqua>");
        result = result.replace("&c", "<red>").replace("\u00a7c", "<red>");
        result = result.replace("&C", "<red>").replace("\u00a7C", "<red>");
        result = result.replace("&d", "<light_purple>").replace("\u00a7d", "<light_purple>");
        result = result.replace("&D", "<light_purple>").replace("\u00a7D", "<light_purple>");
        result = result.replace("&e", "<yellow>").replace("\u00a7e", "<yellow>");
        result = result.replace("&E", "<yellow>").replace("\u00a7E", "<yellow>");
        result = result.replace("&f", "<white>").replace("\u00a7f", "<white>");
        result = result.replace("&F", "<white>").replace("\u00a7F", "<white>");
        result = result.replace("&k", "<obfuscated>").replace("\u00a7k", "<obfuscated>");
        result = result.replace("&K", "<obfuscated>").replace("\u00a7K", "<obfuscated>");
        result = result.replace("&l", "<bold>").replace("\u00a7l", "<bold>");
        result = result.replace("&L", "<bold>").replace("\u00a7L", "<bold>");
        result = result.replace("&m", "<strikethrough>").replace("\u00a7m", "<strikethrough>");
        result = result.replace("&M", "<strikethrough>").replace("\u00a7M", "<strikethrough>");
        result = result.replace("&n", "<underlined>").replace("\u00a7n", "<underlined>");
        result = result.replace("&N", "<underlined>").replace("\u00a7N", "<underlined>");
        result = result.replace("&o", "<italic>").replace("\u00a7o", "<italic>");
        result = result.replace("&O", "<italic>").replace("\u00a7O", "<italic>");
        result = result.replace("&r", "<reset>").replace("\u00a7r", "<reset>");
        result = result.replace("&R", "<reset>").replace("\u00a7R", "<reset>");
        Matcher hexMatcher = HEX_PATTERN.matcher(result);
        StringBuilder buffer = new StringBuilder();
        while (hexMatcher.find()) {
            hexMatcher.appendReplacement(buffer, "<#" + hexMatcher.group(1) + ">");
        }
        hexMatcher.appendTail(buffer);
        return buffer.toString();
    }
}
