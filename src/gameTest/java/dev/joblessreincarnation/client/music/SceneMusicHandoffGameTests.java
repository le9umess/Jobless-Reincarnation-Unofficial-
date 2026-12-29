package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.MusicSchedule.Cue;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointCountdownPayload.Stage;
import dev.joblessreincarnation.network.TurningPointPayload;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercises the actual handoff payloads and their inputs to the pure music schedule. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SceneMusicHandoffGameTests {
    private static final UUID SOLO = new UUID(0, 1);
    private static final UUID BALLOT = new UUID(0, 2);
    private static final UUID GATHER = new UUID(0, 3);

    @GameTest(template = "empty")
    public static void soloPrefetchRetainsBothVanillaAndTheSettledAreaWhileItPrepares(GameTestHelper h) {
        var start = roundTrip(h, TurningPointCountdownPayload.handoff(SOLO, true, true));
        var clear = roundTrip(h, TurningPointCountdownPayload.handoff(SOLO, false, true));
        h.assertTrue(start.prefetchOnly() && start.waiting() == 0, "Solo gathering is prefetch only");
        checkHandoff(h, start, clear, SOLO);
        var music = new MusicSchedule();
        for (int tick = 1; tick <= 40; tick++) {
            var plan = music.step(MusicRegion.ROA, false, false, SceneMusic.PRELOAD);
            h.assertValueEqual(plan.cue(), tick < 40 ? Cue.VANILLA : Cue.ROA, "Keep the area dwell at " + tick);
            h.assertTrue(plan.prepareBattle() && !plan.exclusive(), "Solo prefetch must never own audible music");
        }
        var settled = music.step(MusicRegion.ROA, false, false, SceneMusic.PRELOAD);
        h.assertTrue(settled.cue() == Cue.ROA && settled.prepareBattle() && !settled.exclusive(),
                "The prepared battle leaves already selected Roa music in control");
        var released = music.step(MusicRegion.ROA, false, false, countdownScene(clear));
        h.assertTrue(released.cue() == Cue.ROA && !released.prepareBattle(),
                "Solo CLEAR retires preparation without restarting the area dwell");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void partyGatheringHandsSilenceToTheSceneOrClearsItOnCancellation(GameTestHelper h) {
        var vote = new TurningPointCountdownPayload(BALLOT, 5, Stage.COUNTDOWN, 60, 0, Component.empty());
        var voteClear = new TurningPointCountdownPayload(BALLOT, 6, Stage.CLEAR, 0, 0, Component.empty());
        var gather = roundTrip(h, TurningPointCountdownPayload.handoff(GATHER, true, false));
        var gatherClear = roundTrip(h, TurningPointCountdownPayload.handoff(GATHER, false, false));
        checkHandoff(h, gather, gatherClear, GATHER);
        h.assertTrue(!gather.prefetchOnly() && gather.waiting() == 1, "Party gathering owns silence");
        h.assertTrue(!gather.session().equals(vote.session()) && voteClear.session().equals(vote.session()),
                "The gathering ticket is distinct from the retired vote");

        var music = settledRoa(h);
        expectPreparation(h, music, countdownScene(vote));
        // The server delivers the old vote's CLEAR before the new gather. Select from the latest handoff.
        h.assertValueEqual(countdownScene(voteClear), SceneMusic.NORMAL, "Retire the old countdown signal");
        expectPreparation(h, music, countdownScene(gather));

        // OUTSIDE arrives before the handoff closes. Test both sides of that change of owner.
        for (var banner : new TurningPointCountdownPayload[]{gather, gatherClear}) {
            var outside = SceneMusic.of(TurningPointPayload.Stage.OUTSIDE, 0, false, false, false,
                    SceneMusic.prepare(banner.stage(), banner.remainingTicks()));
            expectPreparation(h, music, outside);
        }

        var cancelled = settledRoa(h);
        expectPreparation(h, cancelled, countdownScene(gather));
        var release = cancelled.step(MusicRegion.ROA, false, false, countdownScene(gatherClear));
        h.assertTrue(release.cue() == Cue.ROA && !release.prepareBattle(),
                "A cancelled gathering with no scene gives music back to the area");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void clearingTheCurtainReselectsTheNewRegionWithoutLeakingRoaOrSilence(GameTestHelper h) {
        var music = settledRoa(h);
        var crossing = SceneMusic.of(TurningPointPayload.Stage.CROSSING, 19, false, false, false, false);
        for (int tick = 0; tick < 45; tick++) {
            var plan = music.step(MusicRegion.DEMON, false, false, crossing);
            h.assertValueEqual(plan.cue(), Cue.SILENCE, "The curtain holds through the new region updates");
        }
        for (int tick = 1; tick <= 40; tick++) {
            var plan = music.step(MusicRegion.DEMON, false, false, SceneMusic.NORMAL);
            h.assertValueEqual(plan.cue(), tick < 40 ? Cue.VANILLA : Cue.DEMON,
                    "Fresh area selection after the curtain at " + tick);
            h.assertFalse(plan.prepareBattle() || plan.exclusive(), "The new area has no stale scene claim");
        }
        h.succeed();
    }

    private static SceneMusic countdownScene(TurningPointCountdownPayload payload) {
        return SceneMusic.of(TurningPointPayload.Stage.CLEAR, 0, false, false, false,
                SceneMusic.prepare(payload.stage(), payload.remainingTicks()));
    }

    private static void checkHandoff(GameTestHelper h, TurningPointCountdownPayload start,
                                     TurningPointCountdownPayload clear, UUID session) {
        h.assertTrue(start.session().equals(session) && clear.session().equals(session)
                        && start.revision() == 1 && clear.revision() == 2,
                "Handoff and its clear share one session with increasing revisions");
        h.assertTrue(start.stage() == Stage.GATHERING && start.remainingTicks() == 0,
                "Handoff supplies no additional countdown");
        h.assertTrue(clear.stage() == Stage.CLEAR && clear.remainingTicks() == 0 && clear.waiting() == 0
                        && !clear.prefetchOnly(), "CLEAR drops both gathering and prefetch");
        h.assertTrue(start.caller().getString().isEmpty() && clear.caller().getString().isEmpty(),
                "The handoff supplies no caller label");
    }

    private static TurningPointCountdownPayload roundTrip(GameTestHelper h, TurningPointCountdownPayload payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            TurningPointCountdownPayload.STREAM_CODEC.encode(buffer, payload);
            var decoded = TurningPointCountdownPayload.STREAM_CODEC.decode(buffer);
            h.assertValueEqual(decoded, payload, "Handoff survives the existing countdown codec");
            h.assertFalse(buffer.isReadable(), "The existing countdown codec consumes the entire handoff");
            return decoded;
        } finally {
            buffer.release();
        }
    }

    private static MusicSchedule settledRoa(GameTestHelper h) {
        var music = new MusicSchedule();
        for (int i = 1; i < 40; i++) music.step(MusicRegion.ROA, false, false, SceneMusic.NORMAL);
        h.assertValueEqual(music.step(MusicRegion.ROA, false, false, SceneMusic.NORMAL).cue(), Cue.ROA,
                "Begin with an active area cue");
        return music;
    }

    private static void expectPreparation(GameTestHelper h, MusicSchedule music, SceneMusic frame) {
        var plan = music.step(MusicRegion.ROA, false, false, frame);
        h.assertTrue(plan.cue() == Cue.SILENCE && plan.prepareBattle() && plan.exclusive(),
                "The audio handoff owns silence and keeps the battle prepared during " + frame.mode());
    }

    private SceneMusicHandoffGameTests() {}
}
