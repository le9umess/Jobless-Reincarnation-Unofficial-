package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.mixin.music.SoundEngineAccessor;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.sound.SoundEngineLoadEvent;
import org.jetbrains.annotations.Nullable;

/** Client-thread gain control for the exact instance supplied by SelectMusicEvent.getPlayingMusic().
 * The caller owns selection, timing and the final handoff. This class never starts or stops a sound. */
public final class VanillaMusicFade {
    // Enumerate vanilla 1.21.1 rather than accepting arbitrary music.* events or custom biomes.
    private static final Set<String> ORDINARY = Set.of(
            "music.game", "music.creative",
            "music.overworld.deep_dark", "music.overworld.dripstone_caves", "music.overworld.grove",
            "music.overworld.jagged_peaks", "music.overworld.lush_caves", "music.overworld.swamp",
            "music.overworld.forest", "music.overworld.old_growth_taiga", "music.overworld.meadow",
            "music.overworld.cherry_grove", "music.overworld.frozen_peaks", "music.overworld.snowy_slopes",
            "music.overworld.stony_peaks", "music.overworld.flower_forest", "music.overworld.desert",
            "music.overworld.badlands", "music.overworld.jungle", "music.overworld.sparse_jungle",
            "music.overworld.bamboo_jungle");

    private record Track(SoundInstance instance, ChannelHandle handle, float base) {}

    // A device change can reload the same engine object. Never carry a handle across that boundary.
    private static final class Binding {
        final SoundEngine engine;
        @Nullable Track track;

        Binding(SoundEngine engine) {
            this.engine = engine;
        }
    }

    private volatile @Nullable Binding binding;

    /** MOD bus. The initial construction event can precede assignment of Minecraft.soundManager. */
    public void onEngineLoad(SoundEngineLoadEvent event) {
        var mc = Minecraft.getInstance();
        var engine = event.getEngine();
        if (mc == null || mc.getSoundManager() == null || mc.getSoundManager() == engine.soundManager) {
            binding = new Binding(engine);
        }
    }

    static boolean ordinary(net.minecraft.resources.ResourceLocation event) {
        return "minecraft".equals(event.getNamespace()) && ORDINARY.contains(event.getPath());
    }

    static boolean duringScene(net.minecraft.resources.ResourceLocation event) {
        return ordinary(event) || "minecraft".equals(event.getNamespace()) && "music.under_water".equals(event.getPath());
    }

    static boolean ordinary(@Nullable SoundInstance sound) {
        if (sound == null || sound.getClass() != SimpleSoundInstance.class || sound.getSource() != SoundSource.MUSIC
                || sound.isLooping() || !sound.isRelative() || sound.getDelay() != 0
                || sound.getAttenuation() != SoundInstance.Attenuation.NONE) return false;
        if (!duringScene(sound.getLocation())) return false;
        var resolved = sound.getSound();
        return resolved != null && "minecraft".equals(resolved.getLocation().getNamespace())
                && resolved.getLocation().getPath().startsWith("music/");
    }

    /** Never iterate channels or fall back to looking up a sound by its resource name. */
    private static @Nullable ChannelHandle find(Minecraft mc, Binding owner, SoundInstance instance) {
        if (mc.getSoundManager() != owner.engine.soundManager) return null;
        try {
            if (!(owner.engine instanceof SoundEngineAccessor access)) return null;
            var handle = access.jobless$getInstanceToChannel().get(instance);
            return handle != null && !handle.isStopped() ? handle : null;
        } catch (LinkageError | RuntimeException unavailable) {
            // The optional accessor may be absent on a different sound backend.
            return null;
        }
    }

    private static @Nullable ChannelHandle candidate(Minecraft mc, Binding owner, @Nullable SoundInstance current) {
        if (mc == null || !mc.isSameThread() || mc.level == null || mc.level.dimension() != Level.OVERWORLD
                || current == null || !ordinary(current)) return null;
        var handle = find(mc, owner, current);
        var track = owner.track;
        if (track != null && (track.instance != current || track.handle != handle)) return null;
        return handle;
    }

    // SoundEngine can retain a delete timestamp after removing a muted category. In that
    // case isActive() may remain true indefinitely, although no channel exists for this instance.
    boolean missingChannel(SoundInstance instance) {
        var owner = binding;
        if (owner == null || owner.engine.soundManager != Minecraft.getInstance().getSoundManager()) return false;
        try {
            return owner.engine instanceof SoundEngineAccessor access
                    && !access.jobless$getInstanceToChannel().containsKey(instance);
        } catch (LinkageError | RuntimeException unavailable) {
            return false;
        }
    }

    boolean staleMusic(SoundInstance current) {
        return ordinary(current) && missingChannel(current) && Minecraft.getInstance().getSoundManager().isActive(current);
    }

    public boolean allows(@Nullable SoundInstance current) {
        var owner = binding;
        return owner != null && candidate(Minecraft.getInstance(), owner, current) != null;
    }

    public boolean apply(@Nullable SoundInstance current, float multiplier) {
        if (current == null || !Float.isFinite(multiplier) || multiplier < 0 || multiplier > 1) return false;
        var owner = binding;
        if (owner == null) return false;
        var mc = Minecraft.getInstance();
        var handle = candidate(mc, owner, current);
        if (handle == null) return false;
        var track = owner.track;
        if (track == null) {
            // getVolume samples the resolved sound. Re-sampling on every tick would modulate the fade.
            float base = current.getVolume();
            if (!Float.isFinite(base) || base <= 0) return false;
            track = new Track(current, handle, base);
        }
        if (owner != binding || !gain(mc, track, multiplier)) return false;
        owner.track = track;
        return true;
    }

    /** Cancel with restore=true. After a completed handoff or unload, just forget the old binding. */
    public void release(boolean restore) {
        var owner = binding;
        if (owner == null || owner.track == null) return;
        var track = owner.track;
        owner.track = null;
        if (!restore) return;
        var mc = Minecraft.getInstance();
        if (mc != null && mc.isSameThread() && owner == binding && find(mc, owner, track.instance) == track.handle) {
            gain(mc, track, 1);
        }
    }

    private static boolean gain(Minecraft mc, Track track, float multiplier) {
        // Match SoundEngine.calculateVolume before fading. Master gain belongs to the listener.
        float setting = mc.options.getSoundSourceVolume(SoundSource.MUSIC);
        if (!Float.isFinite(setting)) return false;
        float volume = Mth.clamp(track.base * setting, 0, 1) * multiplier;
        try {
            // ChannelHandle checks for release on its own executor. Capture only the computed gain.
            track.handle.execute(channel -> channel.setVolume(volume));
            return true;
        } catch (RejectedExecutionException shutdown) {
            return false;
        }
    }
}
