package dev.joblessreincarnation.worldgen.demon.identity;

import dev.joblessreincarnation.worldgen.demon.DemonBirth;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelStorageSource.LevelStorageAccess.class)
abstract class LevelStorageMixin {
    @Inject(method = "saveDataTag(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/level/storage/WorldData;Lnet/minecraft/nbt/CompoundTag;)V", at = @At("HEAD"))
    private void jobless$identify(RegistryAccess access, WorldData data, CompoundTag host, CallbackInfo ci) {
        if (data instanceof DemonBirth.Owner owner) {
            var save = (LevelStorageSource.LevelStorageAccess)(Object)this;
            owner.jobless$birth().beforeSave(access,save.getLevelPath(LevelResource.ROOT));
        }
    }
}
