package me.simpmc.simpmcpunish.velocity;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

public final class VelocityConsoleAudit {
    private static final String SEPARATOR = " | ";
    private static final String RESET = "\u001B[0m";
    private static final String CYAN = "\u001B[36m";
    private static final String RED = "\u001B[31m";
    private static final String YELLOW = "\u001B[33m";
    private static final String GREEN = "\u001B[32m";
    private static final String WHITE = "\u001B[37m";
    private static final String GRAY = "\u001B[90m";
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d]*m");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\r\\n\\t]]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final int maxLength;
    private final boolean colored;

    public VelocityConsoleAudit(int maxLength, boolean colored) {
        this.maxLength = maxLength;
        this.colored = colored;
    }

    public String punishment(String action, String username, PunishmentRecord punishment, String detail) {
        String target = text(username, punishment.targetName(), "未知玩家");
        if (punishment.isIpBan() && punishment.targetIp() != null) {
            target += " / " + text(punishment.targetIp(), null, "未知 IP");
        }
        StringBuilder result = new StringBuilder(prefix(action, RED));
        result.append(field("玩家", target, YELLOW));
        result.append(field("类型", PunishmentKind.displayNameOrRaw(punishment.type()), RED));
        result.append(field("执行者", text(punishment.staffName(), null, "控制台"), GREEN));
        result.append(field("原因", text(punishment.reason(), null, "未填写原因"), WHITE));
        result.append(field("剩余", formatRemaining(punishment.expiresAt()), YELLOW));
        appendDetail(result, detail);
        return result.toString();
    }

    public String backendKick(String username, String backend, String reason) {
        StringBuilder result = new StringBuilder(prefix("后端踢出", RED));
        result.append(field("玩家", text(username, null, "未知玩家"), YELLOW));
        result.append(field("后端", text(backend, null, "未知后端"), GREEN));
        result.append(field("原因", text(reason, null, "未填写原因"), WHITE));
        appendDetail(result, null);
        return result.toString();
    }

    private String prefix(String action, String actionColor) {
        return colored(CYAN, "[SimpMC-Punish]") + " " + colored(actionColor, "[" + clean(action) + "]") + " ";
    }

    private String field(String label, String value, String valueColor) {
        return colored(GRAY, label + ": ") + colored(valueColor, value) + SEPARATOR;
    }

    private void appendDetail(StringBuilder result, String detail) {
        if (detail != null && !detail.isBlank()) {
            result.append(colored(GRAY, clean(detail)));
        } else if (result.length() >= SEPARATOR.length()) {
            result.setLength(result.length() - SEPARATOR.length());
        }
    }

    private String colored(String color, String value) {
        return this.colored ? color + value + RESET : value;
    }

    private String text(String value, String fallbackValue, String fallback) {
        String candidate = value == null || value.isBlank() ? fallbackValue : value;
        if (candidate == null || candidate.isBlank()) {
            candidate = fallback;
        }
        return truncate(clean(candidate));
    }

    private String clean(String value) {
        String result = ANSI.matcher(value).replaceAll("");
        result = CONTROL.matcher(result).replaceAll("");
        return WHITESPACE.matcher(result).replaceAll(" ").trim();
    }

    private String truncate(String value) {
        if (value.length() <= this.maxLength) {
            return value;
        }
        return value.substring(0, this.maxLength - 1) + "…";
    }

    private static String formatRemaining(Instant expiresAt) {
        if (expiresAt == null) {
            return "永久";
        }
        long seconds = Math.max(0L, Duration.between(Instant.now(), expiresAt).toSeconds());
        if (seconds < 60L) {
            return seconds + "秒";
        }
        long minutes = seconds / 60L;
        if (minutes < 60L) {
            return minutes + "分钟";
        }
        long hours = minutes / 60L;
        if (hours < 24L) {
            return hours + "小时";
        }
        return (hours / 24L) + "天";
    }
}