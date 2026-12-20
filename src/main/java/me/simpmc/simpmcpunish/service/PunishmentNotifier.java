package me.simpmc.simpmcpunish.service;

import java.util.UUID;
import me.simpmc.simpmcpunish.model.Punishment;

/**
 * Side-effect boundary between the punishment service and the Minecraft server.
 *
 * <p>The production implementation {@code notify.BukkitPunishmentNotifier} owns
 * every Bukkit/Adventure interaction (disconnect screens, kicks, chat notices,
 * leave-message suppression). The service depends only on this interface so it
 * can be unit tested with a recording fake and stays free of
 * {@code org.bukkit} imports.</p>
 */
public interface PunishmentNotifier {

    /** Whether the target is currently online (used to reject kick punishments). */
    boolean isOnline(UUID playerUuid);

    /** Called after a ban was created: kicks the target if online. */
    void created(Punishment punishment);

    /** Called after a mute was created: sends the mute notice if online. */
    void muted(Punishment punishment);

    /** Called after a warning was created: sends the warning notice if online. */
    void warned(Punishment punishment);

    /** Called after a kick row was created: builds the screen and kicks the target. */
    void kicked(Punishment punishment);

    /**
     * Consumes the "suppress the leave message of this kick" flag.
     *
     * @return {@code true} when the next quit/kick message must be hidden
     */
    boolean consumeKickLeaveMessageSuppression(UUID playerUuid);

    /**
     * Number of players whose leave message is currently suppressed.
     *
     * <p>Used only by {@code /simpunish status}; implementations that do not
     * track suppression can keep the default of {@code 0}.</p>
     */
    default int leaveMessageSuppressionSize() {
        return 0;
    }
}
