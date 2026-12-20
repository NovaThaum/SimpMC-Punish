package me.simpmc.simpmcpunish.commands;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Ensures every message key that the production code references as a string
 * literal actually exists in {@code messages.yml}.
 *
 * <p>All of {@code src/main/java} is scanned (not only the command/GUI
 * packages), including {@code raw(...)} lookups used by the service, listeners
 * and notifier. Dynamic paths (for example {@code punishments.ban.success}) are
 * built with concatenation and intentionally not covered here: the pattern only
 * accepts a literal key that ends the argument, so {@code raw("prefix." + x)}
 * cannot produce a false positive.</p>
 */
class MessageKeysTest {
    private static final Pattern KEY_REFERENCE = Pattern.compile(
            "\\.(?:message|messageList|messageWithFallback|raw)\\(\\s*\"([^\"]+)\"\\s*[,)]");
    private static final Path SOURCE_ROOT = Path.of("src/main/java");
    private static final Path MESSAGES_YML = Path.of("src/main/resources/messages.yml");

    /** Genuinely optional keys that may be absent in a customised file. */
    private static final Set<String> OPTIONAL_KEYS = Set.of();

    @Test
    void everyReferencedMessageKeyExists() throws IOException {
        Map<String, Object> messages = loadYaml(MESSAGES_YML);
        TreeSet<String> missing = new TreeSet<>();
        for (Path source : javaSources(SOURCE_ROOT)) {
            String content = Files.readString(source, StandardCharsets.UTF_8);
            Matcher matcher = KEY_REFERENCE.matcher(content);
            while (matcher.find()) {
                String key = matcher.group(1);
                if (key.isBlank() || OPTIONAL_KEYS.contains(key)) {
                    continue;
                }
                if (lookup(messages, key) == null) {
                    missing.add(SOURCE_ROOT.relativize(source) + " -> " + key);
                }
            }
        }
        assertTrue(missing.isEmpty(), "messages.yml 缺少以下被引用的消息键:\n" + String.join("\n", missing));
    }

    private static List<Path> javaSources(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(directory)) {
            List<Path> result = new ArrayList<>();
            stream.filter(path -> path.toString().endsWith(".java")).forEach(result::add);
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml(Path path) throws IOException {
        try (InputStream stream = Files.newInputStream(path)) {
            Object loaded = new Yaml().load(stream);
            return loaded instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        }
    }

    /** Walks the dotted path through nested maps and lists. */
    private static Object lookup(Map<String, Object> root, String dottedPath) {
        Object cursor = root;
        for (String segment : dottedPath.split("\\.")) {
            if (!(cursor instanceof Map<?, ?> map)) {
                return null;
            }
            cursor = map.get(segment);
            if (cursor == null) {
                return null;
            }
        }
        return cursor;
    }
}