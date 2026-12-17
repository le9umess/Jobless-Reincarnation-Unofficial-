package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.network.TurningPointOmenPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Private visual cues. The chapter owns the decision to start or cancel a scene. */
public final class TurningPointOmen {
    /** Called at the interrupted invocation, never by normal spell casting. */
    public static boolean start(ServerPlayer viewer) {
        if (!connected(viewer) || !RoaStory.eligible(viewer)) return false;
        var city = RoaStory.world(viewer.serverLevel());
        if (city == null) return false;
        // The V1 core has four by four 44-by-36 tiles, with its street at local Y=4.
        BlockPos focus = city.landmarks().at("city_origin").offset(88, 4, 72);
        PacketDistributor.sendToPlayer(viewer, TurningPointOmenPayload.start(focus));
        return true;
    }

    /** For early cancellation only. Natural completion expires on the viewing client. */
    public static void stop(ServerPlayer viewer) {
        if (connected(viewer)) PacketDistributor.sendToPlayer(viewer, TurningPointOmenPayload.stop());
    }

    private static boolean connected(ServerPlayer viewer) {
        return viewer.connection != null && viewer.connection.getConnection().isConnected()
                && viewer.serverLevel().getServer().getPlayerList().getPlayer(viewer.getUUID()) == viewer;
    }

    private TurningPointOmen() {}
}
