package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.network.StudentField;
import dev.joblessreincarnation.network.StudentField.CloudForm;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

/** The examinee's cloud as this client has it: which one to draw, its ground samples and the rain under it. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class GraduationStudentWeather {
    static final GraduationStudentStorm STORM = new GraduationStudentStorm();
    /** A resource reload drops looping sounds; look for that only once the new sound has had time to start. */
    private static final int RESTART_CHECK_TICKS = 40;
    private static @Nullable RainSound rain;
    private static int rainTicks;
    private static boolean prepared;

    /** The cloud in the nearby scene, including the short fade of a chant let go before it formed. */
    static @Nullable GraduationStudentStorm.Source inScene(GraduationScenePayload scene, long gameTime) {
        var field = scene.studentField();
        if (field == null) return null;
        var cloud = field.cloud();
        var outcome = field.outcome();
        return cloud.form() == CloudForm.NONE ? STORM.cancelledChant(scene.session(), gameTime)
                : new GraduationStudentStorm.Source(scene.session(), cloud.form(), cloud.chantStart(),
                        cloud.phaseStart(), cloud.formedAt(), scene.sentAt(),
                        outcome != null && outcome.method() == StudentField.Result.CLEVER);
    }

    /** The cloud seen from beyond the nearby scene, or null while the distant sky shows the demonstration. */
    static @Nullable GraduationStudentStorm.Source distant(GraduationSkyPayload sky) {
        var cloud = sky.cloud();
        return cloud == null || cloud.form() == CloudForm.NONE ? null
                : new GraduationStudentStorm.Source(sky.session(), cloud.form(), cloud.chantStart(),
                        sky.phaseStart(), cloud.formedAt(), sky.sentAt(), false);
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.isPaused()) return;
        var scene = client.level == null ? null : GraduationSceneClient.current();
        var source = scene == null || !GraduationSceneClient.nearby(scene, client)
                ? null : inScene(scene, client.level.getGameTime());
        if (!prepared && source != null) {
            prepared = true;
            Util.backgroundExecutor().execute(GraduationSunbeams::prepare);
        }
        if (source == null) {
            silence();
            return;
        }
        // The demonstration's own ticker samples the ground only during its phases.
        GraduationStormRenderer.tickRain(scene);
        var look = STORM.look(source, client.level.getGameTime(), 0);
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        // Anyone standing in this rain hears it, the examinee and bystanders alike.
        if (look.rain() > 0.01f && GraduationSceneClient.underCloud(scene, eye)) rain(client, look);
        else silence();
    }

    private static void rain(Minecraft client, GraduationStudentStorm.Look look) {
        if (rain != null && ++rainTicks > RESTART_CHECK_TICKS && !client.getSoundManager().isActive(rain)) rain = null;
        boolean start = rain == null;
        if (start) {
            rain = new RainSound();
            rainTicks = 0;
        }
        // The demonstration's loudness curve, which also fades out with a dying cloud.
        rain.volume(.05f * look.ending() + .48f * look.rain());
        if (start) client.getSoundManager().play(rain);
    }

    private static void silence() {
        if (rain != null) {
            rain.finish();
            Minecraft.getInstance().getSoundManager().stop(rain);
            rain = null;
        }
    }

    private static final class RainSound extends AbstractTickableSoundInstance {
        RainSound() {
            super(SoundEvents.WEATHER_RAIN, SoundSource.WEATHER, SoundInstance.createUnseededRandom());
            looping = true;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            pitch = .89f;
        }

        void volume(float value) {
            volume = value;
        }

        void finish() {
            stop();
        }

        @Override
        public void tick() {}
    }

    private GraduationStudentWeather() {}
}
