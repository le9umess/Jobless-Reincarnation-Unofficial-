package dev.joblessreincarnation.client.graduation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/**
 * A quiet sound played by this client alone, still placed so it comes from its side. Vanilla's own falloff would
 * cut a quiet sound off at sixteen blocks, so the loudness falls with distance here instead, never below a floor
 * share, so that everyone watching hears it. The sound category sliders apply as usual.
 */
public final class GraduationLocalSounds {
    public static void play(Minecraft client, SoundEvent sound, SoundSource source, Vec3 at, float volume, float pitch,
            double fullWithin, double fadedBy, float floor) {
        float gain = gain(volume, client.gameRenderer.getMainCamera().getPosition().distanceTo(at),
                fullWithin, fadedBy, floor);
        client.getSoundManager().play(new SimpleSoundInstance(sound.getLocation(), source, gain, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE,
                at.x, at.y, at.z, false));
    }

    /** Full within the first distance, easing to the floor share of it by the second. */
    static float gain(float volume, double distance, double fullWithin, double fadedBy, float floor) {
        float near = (float) Math.clamp((fadedBy - distance) / (fadedBy - fullWithin), 0, 1);
        return volume * (floor + (1 - floor) * near);
    }

    private GraduationLocalSounds() {}
}
