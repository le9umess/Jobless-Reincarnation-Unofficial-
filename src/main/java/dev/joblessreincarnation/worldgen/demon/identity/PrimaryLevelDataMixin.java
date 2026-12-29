package dev.joblessreincarnation.worldgen.demon.identity;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.Lifecycle;
import dev.joblessreincarnation.worldgen.demon.DemonBirth;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.PrimaryLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PrimaryLevelData.class)
abstract class PrimaryLevelDataMixin implements DemonBirth.Owner {
    @Unique private DemonBirth jobless$certificate;

    @Override public DemonBirth jobless$birth() {
        if (jobless$certificate == null) jobless$certificate = new DemonBirth();
        return jobless$certificate;
    }

    @Inject(method = "<init>(Lnet/minecraft/world/level/LevelSettings;Lnet/minecraft/world/level/levelgen/WorldOptions;Lnet/minecraft/world/level/storage/PrimaryLevelData$SpecialWorldProperty;Lcom/mojang/serialization/Lifecycle;)V", at = @At("RETURN"))
    private void jobless$newLevel(CallbackInfo ci) {
        jobless$birth().fresh();
    }

    @Inject(method = "parse", at = @At("RETURN"))
    private static <T> void jobless$load(Dynamic<T> data, LevelSettings settings,
            PrimaryLevelData.SpecialWorldProperty property, WorldOptions options, Lifecycle lifecycle,
            CallbackInfoReturnable<PrimaryLevelData> ci) {
        ((DemonBirth.Owner) ci.getReturnValue()).jobless$birth().restore(
                data.get(DemonBirth.KEY).result().map(d -> d.convert(NbtOps.INSTANCE).getValue()).orElse(null));
    }

    @Inject(method = "createTag", at = @At("RETURN"))
    private void jobless$save(RegistryAccess access, CompoundTag host, CallbackInfoReturnable<CompoundTag> ci) {
        jobless$birth().serialize(ci.getReturnValue());
    }
}
