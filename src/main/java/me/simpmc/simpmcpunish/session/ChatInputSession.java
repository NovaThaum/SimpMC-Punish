package me.simpmc.simpmcpunish.session;

/** A pending chat based input prompt that can be cancelled. */
public interface ChatInputSession {
    /** Cancels the prompt, unregisters listeners and notifies the player. */
    void cancel();
}