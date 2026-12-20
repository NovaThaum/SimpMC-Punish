package me.simpmc.simpmcpunish.service;

/**
 * Thrown when a kick-style punishment targets a player that is not online.
 *
 * <p>Escalation commands need to tell "the player went offline" apart from a
 * genuine database failure; matching on {@link IllegalStateException} would
 * misclassify unrelated failures.</p>
 */
public class PlayerOfflineException extends RuntimeException {
    public PlayerOfflineException(String message) {
        super(message);
    }
}