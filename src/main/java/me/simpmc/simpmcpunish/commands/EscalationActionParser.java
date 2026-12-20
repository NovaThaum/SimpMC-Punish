package me.simpmc.simpmcpunish.commands;

import java.util.Locale;
import java.util.Set;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.TimeUtil;

/**
 * Parses a configured escalation step into a punishment action.
 *
 * <p>Supported forms are {@code "kick"}, {@code "ban"}, {@code "tempban 1h"} and
 * the legacy forms with {@code {player}}/{@code <player>} and
 * {@code {reason}}/{@code <reason>} placeholders, for example
 * {@code "tempban 1h {player} {reason}"}. The placeholders are optional: the
 * target and the staff supplied reason are always passed to the punishment, so a
 * bare action such as {@code "ban"} works on its own.</p>
 *
 * <p>The parser is deterministic and side-effect free so it can be unit tested,
 * and it never executes anything at configuration load time.</p>
 */
final class EscalationActionParser {
    private static final Set<String> PLAYER_PLACEHOLDERS = Set.of("{player}", "<player>");
    private static final Set<String> REASON_PLACEHOLDERS = Set.of("{reason}", "<reason>");

    /** Result of parsing a step; {@link #type()} is {@code null} when invalid. */
    record Parsed(String template, PunishmentType type, long durationMillis, String error) {

        boolean valid() {
            return this.type != null;
        }

        static Parsed valid(String template, PunishmentType type, long durationMillis) {
            return new Parsed(template, type, durationMillis, null);
        }

        static Parsed invalid(String template, String error) {
            return new Parsed(template, null, TimeUtil.INVALID, error);
        }
    }

    private EscalationActionParser() {
    }

    static Parsed parse(String template) {
        if (template == null || template.isBlank()) {
            return Parsed.invalid(template, "步骤不能为空");
        }
        String trimmed = template.trim();
        String[] tokens = trimmed.split("\\s+");
        String actionToken = tokens[0];
        if (isPlaceholder(actionToken)) {
            return Parsed.invalid(trimmed, "处罚步骤必须先写动作，不能只写占位符: " + trimmed);
        }
        PunishmentType type = switch (actionToken.toLowerCase(Locale.ROOT)) {
            case "kick" -> PunishmentType.KICK;
            case "ban" -> PunishmentType.BAN;
            case "tempban" -> PunishmentType.TEMPBAN;
            case "mute" -> PunishmentType.MUTE;
            case "tempmute" -> PunishmentType.TEMPMUTE;
            case "warn" -> PunishmentType.WARN;
            case "tempwarn" -> PunishmentType.TEMPWARN;
            default -> null;
        };
        if (type == null) {
            return Parsed.invalid(trimmed, "未知的处罚动作: " + actionToken);
        }
        long durationMillis = TimeUtil.INVALID;
        if (type.isTemporary()) {
            int durationIndex = 1;
            while (durationIndex < tokens.length && isPlaceholder(tokens[durationIndex])) {
                durationIndex++;
            }
            if (durationIndex >= tokens.length) {
                return Parsed.invalid(trimmed, "临时处罚步骤缺少时长: " + trimmed);
            }
            durationMillis = TimeUtil.parseDurationMillis(tokens[durationIndex]);
            if (durationMillis == TimeUtil.INVALID) {
                return Parsed.invalid(trimmed, "时长格式无效: " + tokens[durationIndex]);
            }
            // Everything after the duration must be a known placeholder.
            for (int i = durationIndex + 1; i < tokens.length; i++) {
                if (!isPlaceholder(tokens[i])) {
                    return Parsed.invalid(trimmed, "步骤包含无法识别的附加内容: " + tokens[i]);
                }
            }
            return Parsed.valid(trimmed, type, durationMillis);
        }
        for (int i = 1; i < tokens.length; i++) {
            if (!isPlaceholder(tokens[i])) {
                return Parsed.invalid(trimmed, "步骤包含无法识别的附加内容: " + tokens[i]);
            }
        }
        return Parsed.valid(trimmed, type, durationMillis);
    }

    private static boolean isPlaceholder(String token) {
        return token != null
                && (PLAYER_PLACEHOLDERS.contains(token) || REASON_PLACEHOLDERS.contains(token));
    }
}
