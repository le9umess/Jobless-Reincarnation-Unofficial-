package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.network.OmenGesturePayload;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** Private cues for the confirmed transition and the interrupted invocation. */
public final class OmenGesture {
    public static final int DURATION_TICKS = 60;

    /** A qualified voter may be away from the overworld when the last vote arrives. */
    static boolean years(ServerPlayer owner) {
        if (!connected(owner) || !owner.isAlive() || owner.isRemoved()
                || owner.serverLevel().getEntity(owner.getUUID()) != owner) return false;
        PacketDistributor.sendToPlayer(owner, new OmenGesturePayload(OmenGesturePayload.Mode.YEARS));
        return true;
    }

    public static boolean start(ServerPlayer owner, boolean borrowed) {
        if (!connected(owner) || !owner.isAlive() || owner.isRemoved() || owner.isSpectator()
                || owner.level().dimension() != Level.OVERWORLD
                || owner.serverLevel().getEntity(owner.getUUID()) != owner
                || (!borrowed && !owner.getMainHandItem().is(ModContent.AQUA_HEARTIA.get()))) {
            return false;
        }
        var mode = borrowed ? OmenGesturePayload.Mode.BORROWED : OmenGesturePayload.Mode.HELD;
        PacketDistributor.sendToPlayer(owner, new OmenGesturePayload(mode));
        return true;
    }

    public static void stop(ServerPlayer owner) {
        if (connected(owner)) {
            PacketDistributor.sendToPlayer(owner, new OmenGesturePayload(OmenGesturePayload.Mode.STOP));
        }
    }

    /** Ease into the ordinary staff grip and lower it before the view returns to live input. */
    public static float liftAt(float age) {
        if (!(age >= 0 && age < DURATION_TICKS)) return 0.0F;
        float progress = Math.clamp(Math.min(age / 8.0F, (DURATION_TICKS - age) / 10.0F), 0.0F, 1.0F);
        return progress * progress * (3.0F - 2.0F * progress);
    }

    private static boolean connected(ServerPlayer owner) {
        return owner.connection != null && owner.connection.player == owner
                && owner.connection.getConnection().isConnected();
    }

    private OmenGesture() {}
}
