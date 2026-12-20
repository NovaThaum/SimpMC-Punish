package me.simpmc.simpmcpunish.commands;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import me.simpmc.simpmcpunish.database.SortOrder;
import me.simpmc.simpmcpunish.model.PunishmentType;

/**
 * Parsed {@code /banlist} arguments: optional page plus {@code type:} and
 * {@code order:} filters, in any order.
 *
 * <p>Examples: {@code /banlist}, {@code /banlist 2},
 * {@code /banlist type:BAN,TEMPBAN order:oldest},
 * {@code /banlist order:oldest 2 type:BANIP}.</p>
 *
 * <p>This is a pure helper: invalid input yields {@link Optional#empty()} so the
 * command can report {@code errors.invalid-argument} without ever running a
 * query.</p>
 */
public record BanListQuery(int page, Set<PunishmentType> types, SortOrder order) {
    /** Punishment types accepted by the {@code /banlist} filter. */
    public static final Set<PunishmentType> BAN_TYPES = Set.of(
            PunishmentType.BAN,
            PunishmentType.TEMPBAN,
            PunishmentType.BANIP,
            PunishmentType.TEMPBANIP);

    public static final BanListQuery DEFAULT =
            new BanListQuery(1, BAN_TYPES, SortOrder.NEWEST_FIRST);

    public BanListQuery {
        if (page < 1) {
            throw new IllegalArgumentException("page 必须大于 0");
        }
        if (types == null || types.isEmpty()) {
            throw new IllegalArgumentException("types 不能为空");
        }
        if (order == null) {
            throw new IllegalArgumentException("order 不能为空");
        }
        types = Set.copyOf(types);
    }

    /** Parses the raw trailing arguments; empty input yields {@link #DEFAULT}. */
    public static Optional<BanListQuery> parse(String... tokens) {
        if (tokens == null || tokens.length == 0) {
            return Optional.of(DEFAULT);
        }
        int page = 1;
        boolean pageSeen = false;
        boolean typesSeen = false;
        Set<PunishmentType> types = new LinkedHashSet<>();
        SortOrder order = SortOrder.NEWEST_FIRST;
        for (String rawToken : tokens) {
            if (rawToken == null) {
                continue;
            }
            String token = rawToken.trim();
            if (token.isEmpty()) {
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith("type:")) {
                Optional<Set<PunishmentType>> parsed = parseTypes(token.substring("type:".length()));
                if (parsed.isEmpty()) {
                    return Optional.empty();
                }
                types.addAll(parsed.get());
                typesSeen = true;
            } else if (lower.startsWith("order:")) {
                Optional<SortOrder> parsed = parseOrder(token.substring("order:".length()));
                if (parsed.isEmpty()) {
                    return Optional.empty();
                }
                order = parsed.get();
            } else {
                if (pageSeen) {
                    return Optional.empty();
                }
                try {
                    page = Integer.parseInt(token);
                } catch (NumberFormatException notANumber) {
                    return Optional.empty();
                }
                if (page < 1) {
                    return Optional.empty();
                }
                pageSeen = true;
            }
        }
        return Optional.of(new BanListQuery(page, typesSeen ? types : BAN_TYPES, order));
    }

    private static Optional<Set<PunishmentType>> parseTypes(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        Set<PunishmentType> result = new LinkedHashSet<>();
        for (String part : value.split(",", -1)) {
            String name = part.trim();
            if (name.isEmpty()) {
                return Optional.empty();
            }
            PunishmentType type;
            try {
                type = PunishmentType.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknownType) {
                return Optional.empty();
            }
            if (!BAN_TYPES.contains(type)) {
                return Optional.empty();
            }
            result.add(type);
        }
        return result.isEmpty() ? Optional.empty() : Optional.of(result);
    }

    private static Optional<SortOrder> parseOrder(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace("_", "");
        return switch (normalized) {
            case "newest", "newestfirst", "desc" -> Optional.of(SortOrder.NEWEST_FIRST);
            case "oldest", "oldestfirst", "asc" -> Optional.of(SortOrder.OLDEST_FIRST);
            default -> Optional.empty();
        };
    }

    /** Whether the query keeps the default (all ban types) filter. */
    public boolean isDefaultTypeFilter() {
        return BAN_TYPES.equals(this.types);
    }

    /** Renders the types in a stable, human readable order. */
    public List<PunishmentType> orderedTypes() {
        return List.of(PunishmentType.BAN, PunishmentType.TEMPBAN, PunishmentType.BANIP,
                        PunishmentType.TEMPBANIP).stream()
                .filter(this.types::contains)
                .toList();
    }
}