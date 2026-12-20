package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class ConfigValidatorTest {

    @Test
    void leafKeysIgnoreSectionNodesButKeepListsAndScalars() {
        Map<?, ?> configuration = load("""
                database:
                  type: sqlite
                  mysql:
                    host: localhost
                    port: 3306
                durations:
                  presets:
                    - "1h"
                    - "1d"
                """);

        Set<String> keys = ConfigValidator.leafKeys(configuration);

        assertEquals(Set.of("database.type", "database.mysql.host", "database.mysql.port",
                "durations.presets"), keys);
        assertFalse(keys.contains("database"), "section nodes must not be reported as values");
        assertFalse(keys.contains("database.mysql"), "nested section nodes must not be reported either");
    }

    @Test
    void diffSeparatesUnknownAndMissingKeys() {
        ConfigValidator.Diff diff = ConfigValidator.diff(
                Set.of("database.type", "database.mysql.host", "database.typo", "extra.key"),
                Set.of("database.type", "database.mysql.host", "database.pool-size"));

        assertEquals(List.of("database.typo", "extra.key"), diff.unknownKeys());
        assertEquals(List.of("database.pool-size"), diff.missingKeys());
        assertFalse(diff.isClean());
    }

    @Test
    void cleanDiffIsEmpty() {
        ConfigValidator.Diff diff = ConfigValidator.diff(Set.of("a", "b.c"), Set.of("a", "b.c"));

        assertTrue(diff.isClean());
    }

    @Test
    void suggestionFindsKeysWithinTwoEdits() {
        Set<String> bundled = Set.of("database.pool-size", "database.type", "cache.max-size");

        assertEquals(Optional.of("database.pool-size"),
                ConfigValidator.suggest("database.pool-siz", bundled));
        assertEquals(Optional.of("cache.max-size"),
                ConfigValidator.suggest("cache.mx-size", bundled));
        assertEquals(Optional.empty(), ConfigValidator.suggest("totally.different", bundled));
    }

    @Test
    void levenshteinDistanceMatchesKnownValues() {
        assertEquals(0, ConfigValidator.levenshtein("same", "same"));
        assertEquals(1, ConfigValidator.levenshtein("abc", "abd"));
        assertEquals(2, ConfigValidator.levenshtein("book", "back"));
        assertEquals(3, ConfigValidator.levenshtein("kitten", "sitting"));
        assertEquals(3, ConfigValidator.levenshtein("", "abc"));
    }

    private static Map<?, ?> load(String yaml) {
        return (Map<?, ?>) new Yaml().load(yaml);
    }
}