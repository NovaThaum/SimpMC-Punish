package me.simpmc.simpmcpunish.util;

import java.util.Objects;

/**
 * A single {@code {token}} substitution used when rendering a message template.
 *
 * <p>Values are always inserted as literal text, never re-parsed as MiniMessage
 * or legacy colour codes, so player supplied reasons cannot inject components.</p>
 *
 * @param token the literal placeholder including braces, e.g. {@code {player}}
 * @param value the literal replacement, may be {@code null} (rendered as empty)
 */
public record Placeholder(String token, String value) {

    public Placeholder {
        Objects.requireNonNull(token, "token");
        if (token.indexOf('{') < 0 || token.indexOf('}') < 0) {
            throw new IllegalArgumentException("Placeholder token must include braces: " + token);
        }
    }

    public static Placeholder of(String token, Object value) {
        return new Placeholder(token, value == null ? "" : String.valueOf(value));
    }

    /** Returns the value as a literal component. */
    public net.kyori.adventure.text.Component component() {
        return net.kyori.adventure.text.Component.text(this.value == null ? "" : this.value);
    }
}