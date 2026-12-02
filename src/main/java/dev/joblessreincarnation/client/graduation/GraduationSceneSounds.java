package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.StudentField;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * The examination ground's one-off sounds, played by each client for itself when GraduationSoundCues calls for
 * them: the examinee and every bystander watching at that moment hears them.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class GraduationSceneSounds {
    private static final GraduationSoundCues CUES = new GraduationSoundCues();
    private static @Nullable ClientLevel watched;

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.isPaused()) return;
        // Another world or dimension starts from nothing, even if its snapshot arrives straight away.
        if (client.level != watched) {
            CUES.forget();
            watched = client.level;
        }
        if (client.level == null) return;
        long now = client.level.getGameTime();
        var scene = GraduationSceneClient.current();
        if (scene != null && GraduationSceneClient.nearby(scene, client)) {
            var field = scene.studentField();
            for (var cue : CUES.near(scene.session(), field, now)) play(client, cue, field, scene.centre());
            return;
        }
        var sky = GraduationSceneClient.distantStorm();
        var cloud = sky == null ? null : sky.cloud();
        if (cloud == null) CUES.forget();
        else {
            for (var cue : CUES.far(sky.session(), cloud.form(), sky.phaseStart(), now))
                play(client, cue, null, sky.centre());
        }
    }

    /** field is given with every cue from the nearby scene; from afar only the thunder comes. */
    private static void play(Minecraft client, GraduationSoundCues.Cue cue, @Nullable StudentField field, Vec3 centre) {
        switch (cue) {
            case DOME_RISES -> GraduationLocalSounds.play(client, SoundEvents.ROOTED_DIRT_BREAK, SoundSource.BLOCKS,
                    dome(field.shelter().ground()), .8f, .6f, 10, 64, .3f);
            case DOME_FALLS -> GraduationLocalSounds.play(client, SoundEvents.GRAVEL_BREAK, SoundSource.BLOCKS,
                    dome(field.shelter().ground()), .9f, .55f, 10, 64, .3f);
            case HOTSPOT -> GraduationLocalSounds.play(client, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS,
                    Vec3.atBottomCenterOf(field.hotspot().ground().above()), .22f, 1.4f, 6, 48, .35f);
            case THUNDER -> GraduationLocalSounds.play(client, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER,
                    centre.add(0, GraduationCloudShape.BASE_HEIGHT, 0), .45f, .62f, 72, 192, .3f);
        }
    }

    private static Vec3 dome(BlockPos ground) {
        return Vec3.atBottomCenterOf(ground.above(2));
    }

    private GraduationSceneSounds() {}
}
