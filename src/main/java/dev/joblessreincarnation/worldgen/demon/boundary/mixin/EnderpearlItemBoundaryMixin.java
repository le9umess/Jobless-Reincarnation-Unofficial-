package dev.joblessreincarnation.worldgen.demon.boundary.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.boundary.BoundaryPearls;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EnderpearlItem.class)
abstract class EnderpearlItemBoundaryMixin {
    @WrapOperation(method = "use", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean jr$trackSpawnedPearl(Level world, Entity entity, Operation<Boolean> original,
            @Share("jr$launched") LocalRef<ThrownEnderpearl> launched) {
        boolean spawned = original.call(world, entity);
        if (spawned && entity instanceof ThrownEnderpearl pearl) launched.set(pearl);
        return spawned;
    }

    @WrapOperation(method = "use", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;consume(ILnet/minecraft/world/entity/LivingEntity;)V"))
    private void jr$recordActualCost(ItemStack stack, int amount, LivingEntity eater, Operation<Void> original,
            @Share("jr$launched") LocalRef<ThrownEnderpearl> launched) {
        int before = stack.getCount();
        original.call(stack, amount, eater);
        if (launched.get() != null && before - stack.getCount() == 1 && eater instanceof ServerPlayer player
                && DemonWorlds.locked(player.serverLevel())) BoundaryPearls.markConsumed(launched.get());
    }
}
