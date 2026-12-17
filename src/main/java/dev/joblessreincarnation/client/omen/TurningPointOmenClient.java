package dev.joblessreincarnation.client.omen;

import dev.joblessreincarnation.network.TurningPointOmenPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.world.level.Level;

/** The PLAY handler runs on the logical client thread. Ignore queued traffic from an old connection. */
public final class TurningPointOmenClient {
    public static void receive(Connection source, TurningPointOmenPayload payload) {
        var game = Minecraft.getInstance();
        var listener = game.getConnection();
        if (listener == null || listener.getConnection() != source || !source.isConnected()) return;
        if (game.level == null || game.level.dimension() != Level.OVERWORLD || game.player == null
                || game.player.level() != game.level || !game.player.isAlive() || game.player.isSpectator()) {
            TurningPointOmenRenderer.clear();
            return;
        }
        TurningPointOmenRenderer.handlePayload(payload);
    }

    private TurningPointOmenClient() {}
}
