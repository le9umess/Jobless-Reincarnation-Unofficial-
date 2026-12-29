package dev.joblessreincarnation.mixin.music;

import java.util.Map;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Optional client-only lookup. The caller reads one mapping and never mutates the engine's map. */
@Mixin(value = SoundEngine.class, remap = false)
public interface SoundEngineAccessor {
    @Accessor(value = "instanceToChannel", remap = false)
    Map<SoundInstance, ChannelAccess.ChannelHandle> jobless$getInstanceToChannel();
}
