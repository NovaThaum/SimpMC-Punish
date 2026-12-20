package me.simpmc.simpmcpunish.util;

import java.util.regex.Matcher;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Text helpers shared by the whole plugin.
 *
 * <p>The plugin targets Spigot 1.8.8, which has no Adventure/MiniMessage API, so
 * every message is a legacy {@code '§'} string. Message templates from
 * {@code messages.yml} use {@code &} colour codes and are rendered by
 * {@link #parseTemplate(String)}; player supplied values must never be parsed,
 * they are sanitized and substituted as literal text (see
 * {@link MessagesManager}).</p>
 */
public final class MessageUtil {
    private static final char SECTION = '\u00a7';

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final Pattern ANGLE_TAG = Pattern.compile("<[^<>]*>");

    /** The sixteen legacy colour codes, ordered like the {@code 0}-{@code f} palette. */
    private static final char[] LEGACY_CODES = {
            '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
    };
    /** RGB values of the sixteen legacy colours, in the same order as {@link #LEGACY_CODES}. */
    private static final int[][] LEGACY_RGB = {
            {0, 0, 0},
            {0, 0, 170},
            {0, 170, 0},
            {0, 170, 170},
            {170, 0, 0},
            {170, 0, 170},
            {255, 170, 0},
            {170, 170, 170},
            {85, 85, 85},
            {85, 85, 255},
            {85, 255, 85},
            {85, 255, 255},
            {255, 85, 85},
            {255, 85, 255},
            {255, 255, 85},
            {255, 255, 255}
    };

    private MessageUtil() {
    }

    /**
     * Converts {@code &}/{@code &#rrggbb} colour codes into legacy {@code '§'}
     * codes.
     *
     * <p>1.8 has no RGB colours, so a hex colour is approximated with the closest
     * named legacy colour instead of being dropped.</p>
     */
    public static String colorize(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }
        return translateAmpersandCodes(convertHexColors(message));
    }

    /**
     * Renders a trusted template (from {@code messages.yml}) into a legacy string.
     * Never pass player supplied text here; substitute it afterwards instead.
     */
    public static String parseTemplate(String template) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        return colorize(template);
    }

    /**
     * Sanitizes a player supplied value before it is inserted into a rendered
     * template.
     *
     * <p>Legacy colour codes ({@code '§'} and {@code &} sequences) and
     * angle-bracket markup are stripped so neither chat input nor a command
     * argument can change the colour/layout of a message or inject markup.</p>
     */
    public static String sanitizeValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String withoutTags = ANGLE_TAG.matcher(value).replaceAll("");
        StringBuilder result = new StringBuilder(withoutTags.length());
        for (int i = 0; i < withoutTags.length(); i++) {
            char current = withoutTags.charAt(i);
            if (current == SECTION) {
                // Skip the following format/colour character as well.
                if (i + 1 < withoutTags.length()) {
                    i++;
                }
                continue;
            }
            if (current == '&' && i + 1 < withoutTags.length() && isColorCode(withoutTags.charAt(i + 1))) {
                i++;
                continue;
            }
            result.append(current);
        }
        return result.toString();
    }

    /**
     * Replaces every placeholder in {@code values} in a single pass.
     *
     * <p>All tokens are combined into one regular expression, so a rendered
     * template that contains several placeholders (for example
     * {@code 第 {page}/{pages} 页}) has every placeholder replaced. Values are
     * sanitized and inserted literally; a value that happens to contain another
     * token is never substituted again.</p>
     */
    public static String substitute(String template, Map<String, String> values) {
        if (template == null || template.isEmpty() || values == null || values.isEmpty()) {
            return template;
        }
        StringBuilder pattern = new StringBuilder();
        for (String token : values.keySet()) {
            if (pattern.length() > 0) {
                pattern.append('|');
            }
            pattern.append(Pattern.quote(token));
        }
        Matcher matcher = Pattern.compile(pattern.toString()).matcher(template);
        StringBuilder buffer = new StringBuilder(template.length());
        while (matcher.find()) {
            String value = values.get(matcher.group());
            matcher.appendReplacement(buffer,
                    Matcher.quoteReplacement(sanitizeValue(value == null ? "" : value)));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private static String convertHexColors(String message) {
        Matcher matcher = HEX_PATTERN.matcher(message);
        if (!matcher.find()) {
            return message;
        }
        StringBuilder buffer = new StringBuilder();
        do {
            String hex = matcher.group(1);
            matcher.appendReplacement(buffer,
                    Matcher.quoteReplacement(String.valueOf(SECTION) + nearestLegacyColor(hex)));
        } while (matcher.find());
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private static char nearestLegacyColor(String hex) {
        int red = Integer.parseInt(hex.substring(0, 2), 16);
        int green = Integer.parseInt(hex.substring(2, 4), 16);
        int blue = Integer.parseInt(hex.substring(4, 6), 16);
        int bestIndex = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < LEGACY_RGB.length; i++) {
            long dr = red - LEGACY_RGB[i][0];
            long dg = green - LEGACY_RGB[i][1];
            long db = blue - LEGACY_RGB[i][2];
            long distance = dr * dr + dg * dg + db * db;
            if (distance < bestDistance) {
                bestDistance = distance;
                bestIndex = i;
            }
        }
        return LEGACY_CODES[bestIndex];
    }

    private static String translateAmpersandCodes(String message) {
        char[] chars = message.toCharArray();
        for (int i = 0; i < chars.length - 1; ++i) {
            if (chars[i] != '&' || !isColorCode(chars[i + 1])) {
                continue;
            }
            chars[i] = SECTION;
            chars[i + 1] = Character.toLowerCase(chars[i + 1]);
        }
        return new String(chars);
    }

    private static boolean isColorCode(char c) {
        return "0123456789AaBbCcDdEeFfKkLlMmNnOoRr".indexOf(c) > -1;
    }
}
