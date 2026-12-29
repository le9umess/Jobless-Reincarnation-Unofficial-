package dev.joblessreincarnation.worldgen.demon.boundary;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;

public final class BoundaryPearls {
    private static final String PAID = "jobless_reincarnation:paid_sea_pearl";
    private static final String PENDING = "jobless_reincarnation:sea_pearl_refund_pending";

    private BoundaryPearls() {}

    public static void markConsumed(ThrownEnderpearl pearl) {
        pearl.getPersistentData().putBoolean(PAID, true);
    }

    public static boolean pending(ThrownEnderpearl pearl) {
        return pearl.getPersistentData().getBoolean(PENDING);
    }

    /** A refused survival throw is returned once. Any retry retains the original projectile as its receipt. */
    public static void refuse(ThrownEnderpearl pearl) {
        if (!(pearl.level() instanceof ServerLevel level) || pearl.isRemoved()) return;
        ServerPlayer owner = pearl.getOwner() instanceof ServerPlayer player ? player : null;
        if (owner != null) DemonBoundary.notifyPlayer(owner);
        var data = pearl.getPersistentData();
        if (!data.getBoolean(PAID)) {
            pearl.discard();
            return;
        }
        data.remove(PAID);
        ItemStack refund = pearl.getItem().copyWithCount(1);
        if (owner != null && owner.isAlive() && owner.connection != null
                && owner.connection.isAcceptingMessages() && !owner.getAbilities().instabuild) {
            owner.getInventory().add(refund);
            if (refund.isEmpty()) {
                owner.inventoryMenu.broadcastChanges();
                pearl.discard();
                return;
            }
        }
        // Spawn the refund only in a legal chunk that is already loaded.
        var chunk = pearl.chunkPosition();
        if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                && DemonBoundary.allowsArrival(level, pearl, pearl.position(), 0.25)) {
            ItemEntity item = new ItemEntity(level, pearl.getX(), pearl.getY(), pearl.getZ(), refund);
            item.setDefaultPickUpDelay();
            if (owner != null) item.setTarget(owner.getUUID());
            if (level.addFreshEntity(item)) {
                pearl.discard();
                return;
            }
        }
        data.putBoolean(PAID, true);
        data.putBoolean(PENDING, true);
    }
}
