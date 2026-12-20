package me.simpmc.simpmcpunish.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import me.simpmc.simpmcpunish.model.PunishmentType;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Loads {@code messages.yml} and renders message templates.
 *
 * <p>Templates are trusted text from the config file. Values supplied by players
 * or staff must be passed as {@link Placeholder}s and are always inserted as
 * sanitized literal text in a single substitution pass, which makes format/markup
 * injection impossible.</p>
 */
public final class MessagesManager implements MessageSource {
    private static final String DEFAULT_PREFIX = "&8[&c&lSimpMC-Punish&8]&r ";

    private final JavaPlugin plugin;
    private volatile FileConfiguration messagesConfig;
    private File messagesFile;

    public MessagesManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.loadMessages();
    }

    public void loadMessages() {
        try {
            File file = new File(this.plugin.getDataFolder(), "messages.yml");
            if (!file.exists()) {
                this.plugin.saveResource("messages.yml", false);
            }
            FileConfiguration loaded = YamlConfiguration.loadConfiguration(file);
            InputStream defaultStream = this.plugin.getResource("messages.yml");
            if (defaultStream != null) {
                try (Reader reader = new InputStreamReader(defaultStream, StandardCharsets.UTF_8)) {
                    loaded.setDefaults((Configuration) YamlConfiguration.loadConfiguration(reader));
                } catch (IOException exception) {
                    this.plugin.getLogger().warning("读取内置 messages.yml 失败: " + exception.getMessage());
                }
            }
            // Publish only after a complete, successful load so other threads never
            // see a partially initialised configuration.
            this.messagesFile = file;
            this.messagesConfig = loaded;
        } catch (RuntimeException exception) {
            if (this.messagesConfig == null) {
                throw exception;
            }
            this.plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "加载 messages.yml 失败，继续使用上一份配置", exception);
        }
    }

    public void reload() {
        this.loadMessages();
    }

    /** Returns the raw template without any colour conversion. */
    public String raw(String path) {
        return this.raw(path, "");
    }

    /** Returns the raw template or {@code fallback} when the key is missing. */
    @Override
    public String raw(String path, String fallback) {
        String value = this.messagesConfig.getString(path);
        return value == null ? fallback : value;
    }

    /**
     * Renders a message template into a legacy string, substituting placeholders
     * as sanitized literal text. Unknown placeholders are left untouched.
     */
    public String message(String path, Placeholder... placeholders) {
        return this.render(this.raw(path), placeholders);
    }

    /** Renders every line of a string list message. */
    public List<String> messageList(String path, Placeholder... placeholders) {
        List<String> lines = this.messagesConfig.getStringList(path);
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(this.render(line, placeholders));
        }
        return result;
    }

    /** Renders the plugin prefix. */
    public String prefix() {
        return this.render(this.raw("prefix", DEFAULT_PREFIX));
    }

    /** Returns the localised display name of a punishment type. */
    public String typeName(PunishmentType type) {
        if (type == null) {
            return "";
        }
        String value = this.messagesConfig.getString("types." + type.name());
        return value == null || value.isBlank() ? type.getDisplayName() : value;
    }

    public FileConfiguration getConfig() {
        return this.messagesConfig;
    }

    private String render(String template, Placeholder... placeholders) {
        String rendered = MessageUtil.parseTemplate(template);
        if (placeholders.length == 0) {
            return rendered;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (Placeholder placeholder : placeholders) {
            if (placeholder != null && placeholder.token() != null) {
                values.put(placeholder.token(), placeholder.value() == null ? "" : placeholder.value());
            }
        }
        if (values.isEmpty()) {
            return rendered;
        }
        // One regex pass over the rendered template: every placeholder is replaced
        // by its sanitized value and values are never re-scanned, so a reason such
        // as "{player}" or "&c" cannot trigger a second substitution.
        StringBuilder pattern = new StringBuilder();
        for (String token : values.keySet()) {
            if (pattern.length() > 0) {
                pattern.append('|');
            }
            pattern.append(Pattern.quote(token));
        }
        Matcher matcher = Pattern.compile(pattern.toString()).matcher(rendered);
        StringBuilder buffer = new StringBuilder(rendered.length());
        while (matcher.find()) {
            String value = values.get(matcher.group());
            matcher.appendReplacement(buffer,
                    Matcher.quoteReplacement(MessageUtil.sanitizeValue(value)));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }
}
