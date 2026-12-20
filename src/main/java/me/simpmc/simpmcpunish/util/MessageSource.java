package me.simpmc.simpmcpunish.util;

/**
 * Minimal read-only view of {@code messages.yml}.
 *
 * <p>{@link MessagesManager} implements this interface; the service layer only
 * needs to look up fallback texts, so depending on this small abstraction keeps
 * {@code service/*} free of Bukkit types and unit testable with a fake.</p>
 */
public interface MessageSource {

    /** Returns the raw template or {@code fallback} when the key is missing. */
    String raw(String path, String fallback);
}