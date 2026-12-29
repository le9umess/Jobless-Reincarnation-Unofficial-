package dev.joblessreincarnation.client.turn;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.SceneMusic;
import dev.joblessreincarnation.client.music.SceneMusic.Mode;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Drives the clock shared by the real selector and post-tick scene audio. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointMusicClockGameTests {
    @GameTest(template = "empty")
    public static void outsideMusicAndPostTickEffectsShareTheAmbushAndClashTicks(GameTestHelper h) {
        var clock = new TurningPointClock();
        clock.sync(Stage.OUTSIDE, 0);
        for (int next = 1; next <= 47; next++) {
            var score = clock.music();
            h.assertValueEqual(score.mode(), Mode.OUTSIDE, "Outside music while the scene is visible");
            if (next == 16 || next == 46) {
                h.assertValueEqual(clock.age(), next - 1, "The effect time still belongs to the previous tick");
                for (int paused = 0; paused < 20; paused++) {
                    h.assertFalse(clock.expiredAfterTick(true), "A paused outside tick cannot run the scene");
                    h.assertValueEqual(clock.age(), next - 1, "Pause holds the post-tick effect age");
                    h.assertValueEqual(clock.music(), score, "Selector reads during pause cannot advance music");
                }
            }
            h.assertFalse(clock.expiredAfterTick(false), "The outside scene is live at " + next);
            h.assertValueEqual(clock.age(), next, "The post-tick ordinal");
            h.assertValueEqual(score.age(), clock.age(), "Selector age matches the following post-tick effect age");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void localSkipOwnsMusicUntilTheServerTakesOverTheCurtain(GameTestHelper h) {
        var clock = new TurningPointClock();
        clock.sync(Stage.OUTSIDE, 90);
        clock.skip();
        clock.sync(Stage.OUTSIDE, 93);
        h.assertTrue(clock.hidden() && clock.busy(), "Outside skip hides the frame while retaining the scene");
        h.assertValueEqual(clock.age(), 90, "A same-stage refresh cannot undo the outside skip");
        h.assertValueEqual(clock.music().mode(), Mode.SKIP, "The hidden outside skip still owns silence");

        clock.sync(Stage.DREAM, 62);
        h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "The dream takes over the outside skip");
        clock.skip();
        h.assertTrue(clock.crossing() && clock.skipped() && clock.age() == 0,
                "Dream skip begins the local curtain immediately");
        for (int tick = 0; tick < 12; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "The local crossing remains held");
        }
        clock.sync(Stage.DREAM, 121);
        h.assertTrue(clock.crossing() && clock.age() == 12, "A dream page refresh cannot reopen the skipped dream");
        h.assertValueEqual(clock.music().mode(), Mode.SKIP, "The local curtain uses the skip fade");

        clock.sync(Stage.CROSSING, 3);
        h.assertTrue(clock.crossing() && !clock.skipped(), "The server crossing accepts ownership");
        h.assertValueEqual(clock.age(), 12, "The next stage retains the local curtain progress");
        h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "Crossing takes over without returning an area cue");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void crossingLeaseExpiresOnTheSixHundredthTickEvenWithTheCurtainPaused(GameTestHelper h) {
        var clock = new TurningPointClock();
        clock.sync(Stage.CROSSING, 0);
        for (int tick = 1; tick <= 40; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "Crossing awaits the server at " + tick);
        }
        h.assertTrue(clock.waiting(), "The curtain is already waiting before the pause");
        for (int tick = 41; tick < 600; tick++) {
            h.assertFalse(clock.expiredAfterTick(true), "The crossing lease survives through " + tick);
        }
        h.assertTrue(clock.waiting() && clock.age() == 40, "The paused curtain cannot gain presentation time");
        h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "Keep silence until the view reaches expiry");
        h.assertTrue(clock.expiredAfterTick(true), "A paused transfer still expires at tick 600");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void waitingForTerrainGetsItsOwnDeadlineAndWakeRefreshCannotExtendIt(GameTestHelper h) {
        var clock = new TurningPointClock();
        clock.sync(Stage.CROSSING, 0);
        for (int tick = 1; tick <= 120; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "Crossing still owns the curtain before WAKE");
        }
        clock.sync(Stage.WAKE, 0);
        h.assertTrue(clock.awaitingTerrain() && clock.waiting() && clock.age() == 40,
                "Unrevealed WAKE keeps the visible wait state");
        for (int tick = 1; tick <= 80; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "The new terrain lease survives through " + tick);
        }
        clock.sync(Stage.WAKE, 0);
        for (int tick = 81; tick < 140; tick++) {
            h.assertFalse(clock.expiredAfterTick(true), "The same terrain lease survives through " + tick);
        }
        h.assertTrue(clock.awaitingTerrain() && clock.age() == 40, "Waiting never advances the wake fade");
        h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "Unrevealed terrain retains silence");
        h.assertTrue(clock.expiredAfterTick(true), "The duplicate WAKE cannot postpone tick 140");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void revealingTerrainReleasesMusicOnlyAfterFifteenUnpausedWakeTicks(GameTestHelper h) {
        var clock = new TurningPointClock();
        clock.sync(Stage.WAKE, 0);
        h.assertTrue(clock.reveal() && !clock.reveal(), "The real clock accepts just one reveal");
        h.assertTrue(clock.revealed() && !clock.busy() && clock.age() == 0, "Reveal starts a fresh fade");
        for (int tick = 1; tick <= 14; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "Revealed WAKE is live at " + tick);
            h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "Still fading at " + tick);
        }
        for (int tick = 0; tick < 160; tick++) {
            h.assertFalse(clock.expiredAfterTick(true), "Pausing cannot finish the revealed view");
        }
        h.assertValueEqual(clock.age(), 14, "Pause leaves the revealed fade at fourteen");
        h.assertValueEqual(clock.music().mode(), Mode.SILENCE, "Pause cannot let area music through");
        h.assertFalse(clock.expiredAfterTick(false), "Age fifteen releases music while the view still exists");
        h.assertValueEqual(clock.music(), SceneMusic.NORMAL, "Wake fade is clear at fifteen");
        int duration = TurningPointScript.duration(Stage.WAKE);
        for (int tick = 16; tick < duration; tick++) {
            h.assertFalse(clock.expiredAfterTick(false), "The revealed view remains live at " + tick);
        }
        h.assertTrue(clock.expiredAfterTick(false), "The revealed view finishes by its normal clock");
        h.assertValueEqual(clock.music(), SceneMusic.NORMAL, "Cleanup cannot reacquire music ownership");
        h.succeed();
    }

    private TurningPointMusicClockGameTests() {}
}
