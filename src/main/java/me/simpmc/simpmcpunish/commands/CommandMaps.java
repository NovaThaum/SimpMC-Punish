package me.simpmc.simpmcpunish.commands;

import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandMap;

/**
 * Access to the server {@link CommandMap}.
 *
 * <p>Spigot 1.8 has no {@code Bukkit.getCommandMap()} helper, so the map is read
 * through server reflection and cached. When reflection fails the plugin degrades
 * gracefully: the escalation commands are skipped and a warning is logged.</p>
 */
public final class CommandMaps {
    private static volatile CommandMap cached;
    private static volatile boolean resolved;
    private static volatile String failureReason;

    private CommandMaps() {
    }

    /** Returns the server command map, or {@code null} when it cannot be resolved. */
    public static CommandMap commandMap() {
        CommandMap current = cached;
        if (current != null) {
            return current;
        }
        if (resolved) {
            return null;
        }
        synchronized (CommandMaps.class) {
            if (cached != null) {
                return cached;
            }
            if (resolved) {
                return null;
            }
            try {
                Object server = Bukkit.getServer();
                Method method = server.getClass().getMethod("getCommandMap");
                Object value = method.invoke(server);
                if (value instanceof CommandMap map) {
                    cached = map;
                } else {
                    failureReason = "服务器 getCommandMap() 返回了非 CommandMap 值";
                }
            } catch (ReflectiveOperationException | RuntimeException exception) {
                failureReason = exception.getClass().getSimpleName() + ": " + exception.getMessage();
            }
            resolved = true;
            return cached;
        }
    }

    /** Human readable reason why {@link #commandMap()} returned {@code null}. */
    public static String failureReason() {
        return failureReason;
    }

    /** Forgets the cached lookup and the recorded failure. */
    public static void reset() {
        cached = null;
        resolved = false;
        failureReason = null;
    }
}
