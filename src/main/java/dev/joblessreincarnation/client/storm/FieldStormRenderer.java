package dev.joblessreincarnation.client.storm;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.graduation.FieldStormSky;
import dev.joblessreincarnation.client.graduation.GraduationLocalSounds;
import dev.joblessreincarnation.network.FieldStormPayload;
import dev.joblessreincarnation.network.FieldStormStrikePayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Field storms as this client sees them: one sky per storm the server reports nearby, its lightning and thunder, and
 * the rain heard under it. The nearest two are drawn in full. A storm the server stops reporting early fades out; leaving
 * the world, changing dimension or respawning clears everything at once.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class FieldStormRenderer {
    private static final int FADE_TICKS = 20, STRIKE_TICKS = 16, FULL_STORMS = 2;
    /** A resource reload drops looping sounds; look for that only once a new one has had time to start. */
    private static final int RESTART_CHECK_TICKS = 40;
    private static final Map<UUID, Storm> storms = new LinkedHashMap<>();
    private static @Nullable ClientLevel level;
    private static @Nullable RainLoop rain;
    private static int rainTicks;

    private static final class Storm {
        FieldStormPayload payload;
        final FieldStormSky sky;
        final long seed;
        /** The local game tick at which the server stopped reporting this storm, or -1 while it does. */
        long goneAt = -1;
        final List<FieldStormStrikePayload> strikes = new ArrayList<>();

        Storm(FieldStormPayload first) {
            payload = first;
            sky = new FieldStormSky(first.id(), first.centre(), first.radius());
            seed = first.id().getMostSignificantBits() ^ first.id().getLeastSignificantBits();
        }

        float fade(long local, float partial) {
            if (goneAt < 0) return 1;
            float t = Math.clamp((local - goneAt + partial) / FADE_TICKS, 0, 1);
            return 1 - t * t * (3 - 2 * t);
        }

        float age(long serverNow, float partial) {
            return serverNow - payload.startTick() + partial;
        }
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.level != level) {
            clear();
            level = client.level;
        }
        if (level == null || client.isPaused()) return;
        long local = level.getGameTime(), now = FieldStormClientData.serverTick();
        var reported = new HashSet<UUID>();
        for (var payload : FieldStormClientData.active()) {
            reported.add(payload.id());
            var storm = storms.computeIfAbsent(payload.id(), id -> new Storm(payload));
            storm.payload = payload;
            storm.goneAt = -1;
        }
        storms.entrySet().removeIf(entry -> {
            var storm = entry.getValue();
            if (!reported.contains(entry.getKey()) && storm.goneAt < 0) storm.goneAt = local;
            return storm.goneAt >= 0 && local - storm.goneAt >= FADE_TICKS;
        });
        for (var strike : FieldStormClientData.drainStrikes()) {
            var storm = storms.get(strike.id());
            if (storm == null) continue;
            storm.strikes.add(strike);
            thunder(client, strike);
        }
        for (var storm : storms.values()) {
            storm.strikes.removeIf(strike -> now - strike.tick() >= STRIKE_TICKS);
            if (loaded(level, BlockPos.containing(storm.payload.centre()))) storm.sky.tick(level);
        }
        rainSound(client, local, now);
    }

    @SubscribeEvent
    private static void render(RenderLevelStageEvent event) {
        boolean fabulous = Minecraft.useShaderTransparency();
        if (event.getStage() != (fabulous ? RenderLevelStageEvent.Stage.AFTER_PARTICLES
                                          : RenderLevelStageEvent.Stage.AFTER_WEATHER)) return;
        var client = Minecraft.getInstance();
        if (client.level == null || client.level != level || storms.isEmpty()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        long local = level.getGameTime(), now = FieldStormClientData.serverTick();
        Vec3 eye = event.getCamera().getPosition();
        boolean calm = client.options.hideLightningFlash().get();
        // Far to near, so nearer clouds blend over farther ones.
        var ordered = new ArrayList<>(storms.values());
        ordered.sort(Comparator.comparingDouble((Storm storm) -> storm.payload.centre().distanceToSqr(eye)).reversed());
        for (int i = 0; i < ordered.size(); i++) {
            var storm = ordered.get(i);
            float age = storm.age(now, partial);
            if (age < 0) continue;
            var look = FieldStormTimeline.at(age, storm.fade(local, partial), storm.seed);
            var strikes = storm.strikes.stream()
                    .map(strike -> new FieldStormSky.Strike(strike.point(), now + partial - strike.tick(), strike.tick()))
                    .toList();
            storm.sky.render(event, look, strikes, ordered.size() - i <= FULL_STORMS, calm);
        }
    }

    /** One clap at the point of impact, with the crack of the hit nearby; quieter with distance, never silent. */
    private static void thunder(Minecraft client, FieldStormStrikePayload strike) {
        float pitch = .9f + Math.floorMod(strike.tick(), 5) * .03f;
        GraduationLocalSounds.play(client, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, strike.point(),
                .9f, pitch, 16, 96, .25f);
        GraduationLocalSounds.play(client, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.WEATHER, strike.point(),
                .6f, .8f, 8, 48, .1f);
    }

    /** One looping rain for whoever stands in the open under a storm; the strongest of several. */
    private static void rainSound(Minecraft client, long local, long now) {
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        float strength = 0;
        var at = BlockPos.containing(eye);
        if (loaded(level, at) && eye.y >= level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ())) {
            for (var storm : storms.values()) {
                if (!storm.sky.covers(eye)) continue;
                float age = storm.age(now, 0);
                if (age >= 0) strength = Math.max(strength, FieldStormTimeline.at(age, storm.fade(local, 0), storm.seed).rain());
            }
        }
        if (strength <= .01f) {
            silence();
            return;
        }
        if (rain != null && ++rainTicks > RESTART_CHECK_TICKS && !client.getSoundManager().isActive(rain)) rain = null;
        boolean start = rain == null;
        if (start) {
            rain = new RainLoop();
            rainTicks = 0;
        }
        // The exam rain's loudness curve.
        rain.volume(.05f + .48f * strength);
        if (start) client.getSoundManager().play(rain);
    }

    private static boolean loaded(ClientLevel level, BlockPos at) {
        return level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) != null;
    }

    private static void silence() {
        if (rain != null) {
            rain.finish();
            Minecraft.getInstance().getSoundManager().stop(rain);
            rain = null;
        }
    }

    private static void clear() {
        storms.clear();
        silence();
    }

    @SubscribeEvent
    private static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    private static void respawn(ClientPlayerNetworkEvent.Clone event) { clear(); }

    private static final class RainLoop extends AbstractTickableSoundInstance {
        RainLoop() {
            super(SoundEvents.WEATHER_RAIN, SoundSource.WEATHER, SoundInstance.createUnseededRandom());
            looping = true;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            pitch = .89f;
        }

        void volume(float value) { volume = value; }

        void finish() { stop(); }

        @Override
        public void tick() {}
    }

    private FieldStormRenderer() {}
}
