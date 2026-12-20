package me.simpmc.simpmcpunish.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.bukkit.configuration.Configuration;

/**
 * Compares the keys a user actually configured with the bundled defaults and
 * suggests the closest known key for typos.
 *
 * <p>Only leaf keys are compared: a section node such as {@code database.mysql}
 * is not a value and must never be reported as unknown when its children are
 * known. Lists (for example {@code durations.presets}) are leaves.</p>
 */
public final class ConfigValidator {
    /** Maximum Levenshtein distance for a "did you mean" suggestion. */
    static final int MAX_SUGGESTION_DISTANCE = 2;

    private ConfigValidator() {
    }

    /** Result of a comparison between a user file and the bundled defaults. */
    public record Diff(List<String> unknownKeys, List<String> missingKeys) {
        public Diff {
            unknownKeys = List.copyOf(unknownKeys);
            missingKeys = List.copyOf(missingKeys);
        }

        public boolean isClean() {
            return this.unknownKeys.isEmpty() && this.missingKeys.isEmpty();
        }
    }

    /** Deep leaf keys of an already loaded Bukkit configuration. */
    public static Set<String> leafKeys(Configuration configuration) {
        Set<String> keys = new TreeSet<>();
        for (String key : configuration.getKeys(true)) {
            if (!configuration.isConfigurationSection(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /** Deep leaf keys of a generic YAML tree (pure, testable without Bukkit). */
    public static Set<String> leafKeys(Map<?, ?> root) {
        Set<String> keys = new TreeSet<>();
        collect(root, "", keys);
        return keys;
    }

    private static void collect(Map<?, ?> map, String prefix, Set<String> keys) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = prefix.isEmpty() ? String.valueOf(entry.getKey()) : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                collect(nested, key, keys);
            } else {
                keys.add(key);
            }
        }
    }

    /**
     * Splits the user keys into unknown keys (present in the user file only) and
     * missing keys (present in the bundled defaults only). Both lists are sorted.
     */
    public static Diff diff(Set<String> userKeys, Set<String> bundledKeys) {
        List<String> unknown = new ArrayList<>();
        for (String key : new TreeSet<>(userKeys)) {
            if (!bundledKeys.contains(key)) {
                unknown.add(key);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String key : new TreeSet<>(bundledKeys)) {
            if (!userKeys.contains(key)) {
                missing.add(key);
            }
        }
        return new Diff(unknown, missing);
    }

    /**
     * Returns the known key closest to {@code unknownKey} when the Levenshtein
     * distance is within {@value #MAX_SUGGESTION_DISTANCE}.
     */
    public static Optional<String> suggest(String unknownKey, Collection<String> candidates) {
        if (unknownKey == null || candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String candidate : candidates) {
            int distance = levenshtein(unknownKey, candidate);
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            } else if (distance == bestDistance && best != null && candidate.compareTo(best) < 0) {
                best = candidate;
            }
        }
        if (best == null || bestDistance > MAX_SUGGESTION_DISTANCE) {
            return Optional.empty();
        }
        return Optional.of(best);
    }

    /** Standard Levenshtein edit distance. */
    public static int levenshtein(String left, String right) {
        if (left == null) {
            return right == null ? 0 : right.length();
        }
        if (right == null) {
            return left.length();
        }
        int leftLength = left.length();
        int rightLength = right.length();
        if (leftLength == 0) {
            return rightLength;
        }
        if (rightLength == 0) {
            return leftLength;
        }
        int[] previous = new int[rightLength + 1];
        int[] current = new int[rightLength + 1];
        for (int column = 0; column <= rightLength; ++column) {
            previous[column] = column;
        }
        for (int row = 1; row <= leftLength; ++row) {
            current[0] = row;
            char leftChar = left.charAt(row - 1);
            for (int column = 1; column <= rightLength; ++column) {
                int cost = leftChar == right.charAt(column - 1) ? 0 : 1;
                current[column] = Math.min(Math.min(current[column - 1] + 1, previous[column] + 1),
                        previous[column - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[rightLength];
    }
}