package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.npc.RoxyTutorEntity;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Visuals, sounds and animation for the one village ceremony the client is currently watching. */
public final class GraduationSceneClient {
    private static final GraduationPlayback PLAYBACK = new GraduationPlayback();
    private static final GraduationSkyPlayback SKY = new GraduationSkyPlayback();
    private static ClientLevel level;
    private static UUID siteSession;
    private static boolean knotSupported, showBolt;
    private static RainSound rain;
    private static long lastEffectsTick = Long.MIN_VALUE;

    public static void receive(GraduationScenePayload scene) {
        var client = Minecraft.getInstance();
        if (client.player == null
                || client.level == null
                || !client.level.dimension().location().equals(scene.dimension())) return;
        if (level != client.level) {
            clear();
            level = client.level;
        }
        long now = level.getGameTime();
        if (scene.phase() != Phase.END && !nearby(scene, client)) {
            // A spectator camera can already be in the far tier while the player is still nearby.
            SKY.accept(GraduationSkyPayload.fromScene(scene), now, false);
            return;
        }
        var cue = PLAYBACK.accept(scene, now, client.player.tickCount);
        if (cue == GraduationPlayback.Cue.IGNORED) return;
        SKY.accept(GraduationSkyPayload.fromScene(scene), now, false);
        if ((scene.phase() == Phase.RETURNING || scene.phase() == Phase.END)
                && (!nearby(scene, client) || !(actor(scene.tutorId(), scene.tutorUuid()) instanceof RoxyTutorEntity))) {
            PLAYBACK.discardTutorExit();
        }
        if (!scene.session().equals(siteSession)) {
            siteSession = scene.session();
            knotSupported = showBolt = false;
            GraduationStormRenderer.forget();
            stopRain();
        }
        if (scene.phase() != Phase.RAIN) stopRain();
        if (scene.phase() == Phase.END) GraduationStormRenderer.forget();
        if (scene.phase() != Phase.RESCUE) showBolt = false;
        refreshKnot(scene);
        playStrikeIfReady(scene, client.player.tickCount);
    }

    public static void receiveSky(GraduationSkyPayload sky) {
        var client = Minecraft.getInstance();
        if (client.level == null || client.player == null
                || !client.level.dimension().location().equals(sky.dimension())) return;
        if (level != client.level) {
            clear();
            level = client.level;
        }
        long now = level.getGameTime();
        if (!SKY.accept(sky, now, true)) return;
        var old = PLAYBACK.current(now);
        if (old != null && sky.sentAt() >= old.sentAt() && (sky.phase() != GraduationSkyPayload.SkyPhase.END
                || !nearby(old, client))) {
            // Once switched to the sky-only audience, entering near again is a fresh observation.
            // A lightning transition seen only from far away must not replay thunder at the boundary.
            leave();
        }
    }

    /** The far renderer needs no local tree, tracked actors, sound or chunk lookups. */
    public static @Nullable GraduationSkyPayload distantStorm() {
        var client = Minecraft.getInstance();
        if (client.level != level || level == null || client.player == null
                || client.getConnection() == null || client.getCameraEntity() == null) return null;
        var detailed = current();
        return SKY.distant(level.getGameTime(), client.getCameraEntity().position(),
                detailed != null && nearby(detailed, client));
    }

    private static void playStrikeIfReady(GraduationScenePayload scene, int clientTick) {
        if (!showBolt && PLAYBACK.strikeWindow(clientTick) && treeVisible(scene)) {
            showBolt = true;
            Vec3 hit = scene.tree().hitPoint();
            level.playLocalSound(
                    hit.x,
                    hit.y,
                    hit.z,
                    SoundEvents.LIGHTNING_BOLT_THUNDER,
                    SoundSource.WEATHER,
                    1.6f,
                    1.12f,
                    false);
        }
    }

    public static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.level != level || client.player == null || client.getConnection() == null) {
            clear();
            return;
        }
        var scene = current();
        if (scene == null) {
            var settling = PLAYBACK.tutorScene(level.getGameTime(), client.player.tickCount);
            if (settling != null && !nearby(settling, client)) leave();
            stopRain();
            GraduationStormRenderer.forget();
            return;
        }
        if (!nearby(scene, client)
                || !level.hasChunkAt(BlockPos.containing(scene.centre()))
                || scene.phase().tethered() && !level.hasChunkAt(scene.tree().strikeBlock())) {
            leave();
            return;
        }
        if (lastEffectsTick == level.getGameTime()) return;
        lastEffectsTick = level.getGameTime();
        playStrikeIfReady(scene, client.player.tickCount);
        refreshKnot(scene);
        float age = age(scene, 0);
        if (scene.phase() == Phase.CHANT || scene.phase() == Phase.RAIN && age < GraduationScenePayload.RAIN_TICKS)
            GraduationStormRenderer.tickRain(scene);
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        float rainStrength = scene.phase() == Phase.RAIN && age < GraduationScenePayload.RAIN_TICKS
                ? GraduationWeatherTiming.localRainStrength(age) : 0;
        if (rainStrength > 0 && underCloud(scene, eye)) {
            if (rain == null) {
                rain = new RainSound();
                client.getSoundManager().play(rain);
            }
            rain.strength(rainStrength);
        } else stopRain();
        if (scene.phase() == Phase.RESCUE
                && age < 48
                && ((int) age % 4 == 0)
                && client.options.particles().get() != ParticleStatus.MINIMAL) {
            var horse = actor(scene.horseId(), scene.horseUuid());
            if (horse != null)
                level.addParticle(
                        ParticleTypes.SMOKE,
                        horse.getX(),
                        horse.getY() + .55,
                        horse.getZ(),
                        0,
                        .025,
                        0);
        }
    }

    static boolean nearby(GraduationScenePayload scene, Minecraft client) {
        var viewer = client.getCameraEntity();
        return viewer != null
                && viewer.distanceToSqr(scene.centre())
                        <= GraduationScenePayload.VIEW_DISTANCE
                                * GraduationScenePayload.VIEW_DISTANCE;
    }

    static boolean underCloud(GraduationScenePayload scene, Vec3 eye) {
        if (level == null || !scene.coversRainColumn(eye.x, eye.z)
                || eye.y >= scene.centre().y + GraduationCloudShape.BASE_HEIGHT) return false;
        BlockPos at = BlockPos.containing(eye);
        return level.hasChunkAt(at)
                && eye.y >= level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ());
    }

    static boolean treeVisible(GraduationScenePayload s) {
        var t = s.tree();
        return t != null
                && level != null
                && level.hasChunkAt(t.strikeBlock())
                && PLAYBACK.observesTree(s, Block.getId(level.getBlockState(t.strikeBlock())));
    }

    static boolean treeCanHoldLead(GraduationScenePayload s) {
        return knotSupported && treeVisible(s);
    }

    private static void refreshKnot(GraduationScenePayload scene) {
        knotSupported = scene.phase().tethered() && treeVisible(scene) && supportsKnot(scene.tree().tiePoint());
    }

    private static boolean supportsKnot(Vec3 knot) {
        // The knot is offset just beyond a face to prevent z-fighting. Check the backing trunk even
        // when the
        // upper strike block is still intact; a removed lower trunk must not leave a lead hanging
        // in the air.
        for (var direction : net.minecraft.core.Direction.values()) {
            BlockPos behind = BlockPos.containing(knot.relative(direction, .035));
            if (level.hasChunkAt(behind) && level.getBlockState(behind).is(BlockTags.LOGS))
                return true;
        }
        return false;
    }

    static @Nullable Entity actor(int id, UUID expected) {
        Entity e = level == null ? null : level.getEntity(id);
        return e != null && !e.isRemoved() && e.getUUID().equals(expected) ? e : null;
    }

    static boolean showBolt() {
        return showBolt;
    }

    public static @Nullable GraduationScenePayload current() {
        return level == null
                        || Minecraft.getInstance().level != level
                        || Minecraft.getInstance().player == null
                ? null
                : PLAYBACK.current(level.getGameTime());
    }

    public static @Nullable dev.joblessreincarnation.network.StudentField studentField() {
        var scene = current();
        return scene == null ? null : scene.studentField();
    }

    public static float age(GraduationScenePayload s, float partial) {
        return GraduationPlayback.age(s, level.getGameTime(), partial);
    }

    static @Nullable GraduationTutorMotion.Sample tutorSample(RoxyTutorEntity tutor, float partial) {
        var client = Minecraft.getInstance();
        if (level == null || client.level != level || client.player == null || tutor.level() != level || tutor.isRemoved()) return null;
        long now = level.getGameTime();
        int tick = client.player.tickCount;
        var scene = PLAYBACK.tutorScene(now, tick);
        if (scene == null || !scene.matchesTutor(tutor.getId(), tutor.getUUID()) || !nearby(scene, client)) return null;
        return PLAYBACK.tutorPose(scene, now, tick, partial, tutor.walkAnimation.speed(partial), tutor.walkAnimation.position(partial));
    }

    static float stormAge(GraduationScenePayload s, float partial) {
        return PLAYBACK.visualAge(
                s, level.getGameTime(), Minecraft.getInstance().player.tickCount, partial);
    }

    static float horseTilt(GraduationScenePayload s, float partial) {
        return PLAYBACK.horseTilt(
                s, level.getGameTime(), Minecraft.getInstance().player.tickCount, partial);
    }

    private static void stopRain() {
        if (rain != null) {
            rain.finish();
            Minecraft.getInstance().getSoundManager().stop(rain);
            rain = null;
        }
    }

    public static void clear() {
        stopRain();
        GraduationStormRenderer.forget();
        PLAYBACK.clear();
        SKY.clear();
        siteSession = null;
        knotSupported = showBolt = false;
        level = null;
        lastEffectsTick = Long.MIN_VALUE;
    }

    private static void leave() {
        PLAYBACK.leave();
        GraduationStormRenderer.forget();
        knotSupported = showBolt = false;
        stopRain();
    }

    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    public static void clonePlayer(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == level) clear();
    }

    public static void actorLeft(EntityLeaveLevelEvent event) {
        var player = Minecraft.getInstance().player;
        if (level == null || event.getLevel() != level || player == null) return;
        var s = PLAYBACK.tutorScene(level.getGameTime(), player.tickCount);
        var actor = event.getEntity();
        if (s != null && (s.matchesHorse(actor.getId(), actor.getUUID()) || s.matchesTutor(actor.getId(), actor.getUUID()))) leave();
    }

    public static void reloaded() {
        GraduationStormRenderer.forget();
        stopRain();
    }

    private static final class RainSound extends AbstractTickableSoundInstance {
        RainSound() {
            super(
                    SoundEvents.WEATHER_RAIN,
                    SoundSource.WEATHER,
                    SoundInstance.createUnseededRandom());
            looping = true;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            volume = .05f;
            pitch = .89f;
        }

        void strength(float value) {
            volume = .05f + .48f * value;
        }

        void finish() {
            stop();
        }

        @Override
        public void tick() {}
    }

    private GraduationSceneClient() {}
}
