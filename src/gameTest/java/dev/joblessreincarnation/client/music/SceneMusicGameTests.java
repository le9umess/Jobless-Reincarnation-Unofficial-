package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.MusicSchedule.Cue;
import dev.joblessreincarnation.client.music.SceneMusic.Mode;
import dev.joblessreincarnation.music.MusicRegion;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Uses only the production schedule and the stage ages supplied by the scene. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SceneMusicGameTests {
    @GameTest(template = "empty")
    public static void countdownPreparesOnlyDuringTheLastThreeSecondsOrTheHandoff(GameTestHelper h) {
        var countdown = TurningPointCountdownPayload.Stage.COUNTDOWN;
        for (int ticks : new int[]{-1, 0, 61, 300}) {
            h.assertFalse(SceneMusic.prepare(countdown, ticks), "No countdown preparation at " + ticks);
        }
        for (int ticks : new int[]{1, 20, 59, 60}) {
            h.assertTrue(SceneMusic.prepare(countdown, ticks), "Prepare at countdown " + ticks);
        }
        h.assertTrue(SceneMusic.prepare(TurningPointCountdownPayload.Stage.WAITING, 600),
                "The safety wait keeps preparation");
        h.assertTrue(SceneMusic.prepare(TurningPointCountdownPayload.Stage.GATHERING, 0),
                "Gathering keeps preparation with no countdown remaining");
        h.assertFalse(SceneMusic.prepare(TurningPointCountdownPayload.Stage.CLEAR, 60),
                "The remaining value cannot revive a cleared countdown");

        var music = settledRoa(h);
        var before = SceneMusic.of(Stage.CLEAR, 0, false, false, false, SceneMusic.prepare(countdown, 61));
        h.assertFalse(expect(h, music, MusicRegion.ROA, before, Cue.ROA).prepareBattle(),
                "Regular Roa music requests no preparation");
        var prepare = SceneMusic.of(Stage.CLEAR, 0, false, false, true, SceneMusic.prepare(countdown, 60));
        h.assertValueEqual(prepare.mode(), Mode.PREPARE, "Countdown preparation takes priority over the omen");
        h.assertTrue(expect(h, music, MusicRegion.ROA, prepare, Cue.SILENCE).prepareBattle(),
                "Prepare the battle while the countdown owns silence");
        for (var step : new TurningPointCountdownPayload.Stage[]{
                TurningPointCountdownPayload.Stage.WAITING, TurningPointCountdownPayload.Stage.GATHERING}) {
            var handoff = SceneMusic.of(Stage.CLEAR, 0, false, false, false, SceneMusic.prepare(step, 0));
            h.assertTrue(expect(h, music, MusicRegion.ROA, handoff, Cue.SILENCE).prepareBattle(),
                    "Keep preparing during " + step);
        }
        var outside = SceneMusic.of(Stage.OUTSIDE, 0, false, false, false, false);
        h.assertTrue(expect(h, music, MusicRegion.ROA, outside, Cue.SILENCE).prepareBattle(),
                "OUTSIDE takes over the silent preparation without an area cue");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void omenHoldsSilenceAndClearingItReleasesTheAreaCue(GameTestHelper h) {
        var music = settledRoa(h);
        var omen = SceneMusic.of(Stage.CLEAR, 0, false, false, true, false);
        h.assertValueEqual(omen.mode(), Mode.OMEN, "The personal omen owns the empty scene");
        h.assertFalse(expect(h, music, MusicRegion.ROA, omen, Cue.SILENCE).prepareBattle(),
                "The omen does not prepare a battle");
        var cleared = SceneMusic.of(Stage.CLEAR, 0, false, false, false, false);
        h.assertValueEqual(cleared, SceneMusic.NORMAL, "Clearing the omen releases the scene");
        h.assertFalse(expect(h, music, MusicRegion.ROA, cleared, Cue.ROA).prepareBattle(),
                "The settled area resumes without leaving a pending battle");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void outsideStartsOnAmbushAndIsQuietBeforeTheRupture(GameTestHelper h) {
        // A solo scene may start with no countdown and no prepared audio.
        var music = settledRoa(h);
        float previousGain = 0.0F;
        for (int age = 0; age < TurningPointScript.duration(Stage.OUTSIDE); age++) {
            var scene = SceneMusic.of(Stage.OUTSIDE, age, false, false, true, true);
            h.assertValueEqual(scene.mode(), Mode.OUTSIDE, "OUTSIDE owns the scene at " + age);
            h.assertValueEqual(scene.age(), age, "Retain the stage age for the envelope");
            if (age < 16) {
                h.assertTrue(expect(h, music, MusicRegion.ROA, scene, Cue.SILENCE).prepareBattle(),
                        "Silence and preparation before the ambush at " + age);
                continue;
            }
            if (age >= 445) {
                h.assertFalse(expect(h, music, MusicRegion.ROA, scene, Cue.SILENCE).prepareBattle(),
                        "Fade has finished and the battle cannot prepare again at " + age);
                continue;
            }

            float gain = expect(h, music, MusicRegion.ROA, scene, Cue.BATTLE).gain();
            h.assertTrue(gain > 0.0F && gain <= 1.0F, "Audible normalized battle gain at " + age);
            if (age < 46) {
                h.assertTrue(gain >= previousGain, "Fade in is monotone at " + age);
            } else if (age <= 395) {
                h.assertValueEqual(gain, 1.0F, "Full from the clash through the yield at " + age);
            } else {
                h.assertTrue(gain < 1.0F && gain <= previousGain, "Fade out has begun at " + age);
            }
            previousGain = gain;
        }

        var late = new MusicSchedule();
        var clash = SceneMusic.of(Stage.OUTSIDE, 46, false, false, false, false);
        float gain = expect(h, late, MusicRegion.ROA, clash, Cue.BATTLE).gain();
        h.assertValueEqual(gain, 1.0F, "First selector call at the clash uses the scene age");
        h.assertValueEqual(expect(h, late, MusicRegion.ROA, clash, Cue.BATTLE).gain(), gain,
                "Repeated sampling cannot advance the envelope");
        var rupture = SceneMusic.of(Stage.OUTSIDE, 457, false, false, false, false);
        expect(h, late, MusicRegion.ROA, rupture, Cue.SILENCE);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void skipAndTheCurtainHoldSilenceThroughTheWakeFade(GameTestHelper h) {
        var music = settledRoa(h);
        var active = SceneMusic.of(Stage.OUTSIDE, 90, false, false, false, false);
        expect(h, music, MusicRegion.ROA, active, Cue.BATTLE);
        for (var stage : new Stage[]{Stage.OUTSIDE, Stage.DREAM}) {
            var skip = SceneMusic.of(stage, 90, true, false, false, false);
            h.assertValueEqual(skip.mode(), Mode.SKIP, "The skip is visible to music during " + stage);
            var plan = expect(h, music, MusicRegion.ROA, skip, Cue.SILENCE);
            h.assertTrue(plan.fadeTicks() == 4 && !plan.prepareBattle(),
                    "Skip requests a four-tick fade and releases preparation");
        }
        for (var stage : new Stage[]{Stage.DREAM, Stage.CROSSING}) {
            var curtain = SceneMusic.of(stage, 0, false, false, true, true);
            h.assertValueEqual(curtain.mode(), Mode.SILENCE, "Curtain phase silences music during " + stage);
            h.assertFalse(expect(h, music, MusicRegion.ROA, curtain, Cue.SILENCE).prepareBattle(),
                    "A curtain phase does not prepare a battle");
        }
        for (int age : new int[]{0, 14, 15, 139}) {
            var blocked = SceneMusic.of(Stage.WAKE, age, false, false, false, false);
            h.assertValueEqual(blocked.mode(), Mode.SILENCE, "Wake waits for terrain reveal at " + age);
            expect(h, music, MusicRegion.DEMON, blocked, Cue.SILENCE);
        }
        for (int age : new int[]{0, 14}) {
            var revealed = SceneMusic.of(Stage.WAKE, age, false, true, false, false);
            expect(h, music, MusicRegion.DEMON, revealed, Cue.SILENCE);
        }
        var awake = SceneMusic.of(Stage.WAKE, 15, false, true, false, false);
        h.assertValueEqual(awake, SceneMusic.NORMAL, "The visible wake fade releases music at 15");
        for (int tick = 0; tick < 40; tick++) {
            var plan = music.step(MusicRegion.DEMON, false, false, awake);
            h.assertTrue(plan.cue() != Cue.SILENCE && plan.cue() != Cue.BATTLE && !plan.prepareBattle(),
                    "Awake falls through to the area scheduler at " + tick);
            if (tick == 39) h.assertValueEqual(plan.cue(), Cue.DEMON, "Demon region settles normally");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void clearAndResetDoNotCarrySceneSilenceOrBattlePreparation(GameTestHelper h) {
        var music = settledRoa(h);
        var preparing = SceneMusic.of(Stage.CLEAR, 0, false, false, false, true);
        h.assertTrue(expect(h, music, MusicRegion.ROA, preparing, Cue.SILENCE).prepareBattle(),
                "Exercise an active preparation before clearing it");
        var clear = SceneMusic.of(Stage.CLEAR, 0, false, false, false, false);
        h.assertFalse(expect(h, music, MusicRegion.ROA, clear, Cue.ROA).prepareBattle(),
                "An empty scene drops preparation immediately");

        expect(h, music, MusicRegion.ROA, new SceneMusic(Mode.SILENCE, 0), Cue.SILENCE);
        music.suspend();
        h.assertFalse(expect(h, music, MusicRegion.NONE, clear, Cue.VANILLA).prepareBattle(),
                "A suspended selector yields to vanilla on its first empty frame");
        h.assertFalse(expect(h, new MusicSchedule(), MusicRegion.NONE, clear, Cue.VANILLA).prepareBattle(),
                "A new world selector inherits no scene claim");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void localBattleOverridesPracticeAndReleasesBackToTheArea(GameTestHelper h) {
        var music = settledRoa(h);
        var normal = SceneMusic.NORMAL;
        h.assertValueEqual(music.step(MusicRegion.ROA, false, true, normal).cue(), Cue.BATTLE,
                "The confirmed battle owns the cue");
        for (int i = 0; i < 132; i++) expect(h, music, MusicRegion.ROA, normal, Cue.REST);
        expect(h, music, MusicRegion.ROA, normal, Cue.ROA);

        h.assertValueEqual(music.step(MusicRegion.ROA, true, true, normal).cue(), Cue.BATTLE,
                "Battle takes priority over practice");
        h.assertValueEqual(music.step(MusicRegion.ROA, true, false, normal).cue(), Cue.DUEL,
                "Practice keeps its original cue without a battle");
        var curtain = SceneMusic.of(Stage.DREAM, 0, false, false, false, false);
        h.assertValueEqual(music.step(MusicRegion.ROA, true, true, curtain).cue(), Cue.SILENCE,
                "An active scene curtain silences both battle cues");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void battleRestRefreshesOnRematchAndUsesTheLatestArea(GameTestHelper h) {
        var music = settledRoa(h);
        var normal = SceneMusic.NORMAL;
        for (int i = 0; i < 2; ++i) {
            h.assertValueEqual(music.step(MusicRegion.ROA, false, true, normal).cue(), Cue.BATTLE, "Instant rematch");
            for (int tick = 0; tick < 100; ++tick) expect(h, music, MusicRegion.DEMON, normal, Cue.REST);
        }
        for (int tick = 100; tick < 132; ++tick) expect(h, music, MusicRegion.DEMON, normal, Cue.REST);
        expect(h, music, MusicRegion.DEMON, normal, Cue.DEMON);
        music.step(MusicRegion.DEMON, false, true, normal);
        music.suspend();
        expect(h, music, MusicRegion.NONE, normal, Cue.VANILLA);
        h.succeed();
    }

    private static MusicSchedule settledRoa(GameTestHelper h) {
        var music = new MusicSchedule();
        for (int tick = 1; tick < 40; tick++) {
            music.step(MusicRegion.ROA, false, false, SceneMusic.NORMAL);
        }
        expect(h, music, MusicRegion.ROA, SceneMusic.NORMAL, Cue.ROA);
        return music;
    }

    private static MusicSchedule.Plan expect(GameTestHelper h, MusicSchedule music, MusicRegion region,
                                              SceneMusic scene, Cue expected) {
        var plan = music.step(region, false, false, scene);
        h.assertValueEqual(plan.cue(), expected, "Music for " + scene.mode() + " at " + scene.age());
        return plan;
    }

    private SceneMusicGameTests() {}
}
