package dev.joblessreincarnation.worldgen.demon.identity;

import dev.joblessreincarnation.worldgen.demon.ChapterReturnService;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the vanilla handshake after it has accepted the current id.
 * There is no custom client-to-server "arrival" message. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class TravelAckMixin implements ChapterReturnService.TeleportState {
    @Shadow public ServerPlayer player;
    @Shadow private int awaitingTeleport;
    @Shadow private Vec3 awaitingPositionFromClient;

    @Override public int jr$chapterTeleportId() { return awaitingTeleport; }
    @Override public boolean jr$chapterPending() { return awaitingPositionFromClient != null; }

    // A matching id with no pending position disconnects and returns without this write.
    @Inject(method = "handleAcceptTeleportPacket", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;awaitingPositionFromClient:Lnet/minecraft/world/phys/Vec3;",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER), require = 1, allow = 1)
    private void jobless$accepted(ServerboundAcceptTeleportationPacket packet, CallbackInfo ci) {
        if (awaitingPositionFromClient == null && packet.getId() == awaitingTeleport
                && player.connection == (Object) this && !player.hasDisconnected() && player.connection.isAcceptingMessages())
            VoyageService.acknowledged(player);
    }
}
