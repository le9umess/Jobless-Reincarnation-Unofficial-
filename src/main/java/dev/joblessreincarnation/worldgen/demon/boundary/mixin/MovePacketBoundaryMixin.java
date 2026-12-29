package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class MovePacketBoundaryMixin {
    @Shadow public ServerPlayer player;
    @Shadow private double lastGoodX;
    @Shadow private double lastGoodY;
    @Shadow private double lastGoodZ;
    @Shadow private double vehicleLastGoodX;
    @Shadow private double vehicleLastGoodY;
    @Shadow private double vehicleLastGoodZ;

    @Shadow private static double clampHorizontal(double coordinate) { throw new AssertionError(); }
    @Shadow private static double clampVertical(double coordinate) { throw new AssertionError(); }
    @Shadow public abstract void teleport(double x, double y, double z, float yaw, float pitch);

    // Vanilla has already validated the packet, checked speed and handled pending teleport acknowledgements.
    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;getBoundingBox()Lnet/minecraft/world/phys/AABB;",
            ordinal = 0), cancellable = true)
    private void jr$checkPlayerStep(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        if (!DemonBoundary.active(player.level())) return;
        Vec3 target = new Vec3(clampHorizontal(packet.getX(player.getX())),
                clampVertical(packet.getY(player.getY())), clampHorizontal(packet.getZ(player.getZ())));
        float yaw = Mth.wrapDegrees(packet.getYRot(player.getYRot()));
        if (DemonBoundary.allowsMove(player, target.subtract(player.position()), yaw)
                && DemonBoundary.allowsMove(player, target.subtract(lastGoodX, lastGoodY, lastGoodZ), yaw)) return;
        player.setDeltaMovement(DemonBoundary.limitMove(player, player.getDeltaMovement()));
        DemonBoundary.notifyPlayer(player);
        teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        ci.cancel();
    }

    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z",
            ordinal = 0), cancellable = true)
    private void jr$checkVehicleStep(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        if (!DemonBoundary.active(player.level())) return;
        Entity root = player.getRootVehicle();
        Vec3 target = new Vec3(clampHorizontal(packet.getX()), clampVertical(packet.getY()), clampHorizontal(packet.getZ()));
        float yaw = Mth.wrapDegrees(packet.getYRot());
        if (DemonBoundary.allowsMove(root, target.subtract(root.position()), yaw)
                && DemonBoundary.allowsMove(root, target.subtract(vehicleLastGoodX, vehicleLastGoodY + 1.0E-6, vehicleLastGoodZ), yaw)) return;
        root.setDeltaMovement(DemonBoundary.limitMove(root, root.getDeltaMovement()));
        DemonBoundary.notifyTraveler(root);
        ((ServerGamePacketListenerImpl) (Object) this).send(new ClientboundMoveVehiclePacket(root));
        ci.cancel();
    }

    @Inject(method = "handleClientCommand", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/level/ServerPlayer;wonGame:Z", opcode = Opcodes.GETFIELD, ordinal = 0),
            cancellable = true)
    private void jr$checkRespawnPacket(ServerboundClientCommandPacket packet, CallbackInfo ci) {
        if (DemonBoundary.hasRespawnFallback(player)) return;
        DemonBoundary.notifyPlayer(player);
        ci.cancel();
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"), cancellable = true)
    private void jr$checkConnectionDestination(double x, double y, double z, float yaw, float pitch,
            java.util.Set<net.minecraft.world.entity.RelativeMovement> relative, CallbackInfo ci) {
        // This overload takes absolute positions; relative flags are for packet encoding.
        if (DemonBoundary.allowsArrival(player.serverLevel(), player, new Vec3(x, y, z), 0)) return;
        DemonBoundary.notifyPlayer(player);
        ci.cancel();
    }
}
