package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.music.MusicSchedule.Cue;
import dev.joblessreincarnation.music.MusicRegion;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Advance only the schedule clock. No Minecraft client, sound engine or wall-clock delays. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MusicScheduleGameTests {
    private static void expect(GameTestHelper h, MusicSchedule schedule, MusicRegion region,
                               boolean practice, int ticks, Cue expected) {
        for (int i = 1; i <= ticks; i++) {
            Cue actual = schedule.step(region, practice);
            if (actual != expected) {
                h.fail("Region " + region + ", practice=" + practice + ", tick " + i + "/" + ticks
                        + ": expected " + expected + ", got " + actual);
            }
        }
    }

    @GameTest(template = "empty")
    public static void regionEntryAndExitRequireUninterruptedDwell(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.NONE, false, 1, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.BUENA);

        expect(h, s, MusicRegion.NONE, false, 79, Cue.BUENA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.BUENA);
        expect(h, s, MusicRegion.NONE, false, 79, Cue.BUENA);
        expect(h, s, MusicRegion.NONE, false, 1, Cue.VANILLA);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void replacingThePendingRegionStartsItsOwnFortyTicks(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.BUENA);
        expect(h, s, MusicRegion.ROA, false, 39, Cue.BUENA);
        expect(h, s, MusicRegion.DEMON, false, 39, Cue.BUENA);
        expect(h, s, MusicRegion.DEMON, false, 1, Cue.DEMON);
        expect(h, s, MusicRegion.ROA, false, 39, Cue.DEMON);
        expect(h, s, MusicRegion.ROA, false, 1, Cue.ROA);
        h.assertTrue(Cue.BUENA.fadeOutTo(Cue.ROA) == 30 && Cue.ROA.fadeIn() == 40
                && Cue.DEMON.fadeOutTo(Cue.BUENA) == 30 && Cue.DEMON.fadeIn() == 40,
                "Region fades take 30 ticks out and 40 ticks in");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void duelCoversPaulsBreakAndResumesTheLatestRegionAfterFeedback(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.BUENA);
        expect(h, s, MusicRegion.BUENA, true, 1, Cue.DUEL);
        h.assertTrue(Cue.BUENA.fadeOutTo(Cue.DUEL) == 8 && Cue.DUEL.fadeIn() == 10
                && Cue.DUEL.fadeOutTo(Cue.REST) == 12, "Practice fade timings are 8, 10 and 12 ticks");

        // The upstream participation signal stays true through Paul's 80-tick intermission.
        expect(h, s, MusicRegion.BUENA, true, 80, Cue.DUEL);
        expect(h, s, MusicRegion.ROA, true, 40, Cue.DUEL);
        expect(h, s, MusicRegion.ROA, false, 12, Cue.REST);
        expect(h, s, MusicRegion.ROA, false, 80, Cue.REST);
        expect(h, s, MusicRegion.DEMON, false, 40, Cue.REST);
        expect(h, s, MusicRegion.DEMON, false, 1, Cue.DEMON);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void immediateRematchReplacesTheOldCommentaryDeadline(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.NONE, true, 1, Cue.DUEL);
        expect(h, s, MusicRegion.NONE, false, 100, Cue.REST);
        expect(h, s, MusicRegion.ROA, true, 1, Cue.DUEL);
        // The first deadline passes during the new rest. The region becomes stable meanwhile.
        expect(h, s, MusicRegion.ROA, false, 132, Cue.REST);
        expect(h, s, MusicRegion.ROA, false, 1, Cue.ROA);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void naturalEndUsesBoundedRegionSpecificRest(GameTestHelper h) {
        checkRest(h, MusicRegion.BUENA, Cue.BUENA, 900, 1800);
        checkRest(h, MusicRegion.ROA, Cue.ROA, 900, 1800);
        checkRest(h, MusicRegion.DEMON, Cue.DEMON, 1500, 2400);
        h.succeed();
    }

    private static void checkRest(GameTestHelper h, MusicRegion region, Cue cue, int earliest, int latest) {
        var s = new MusicSchedule();
        expect(h, s, region, false, 39, Cue.VANILLA);
        expect(h, s, region, false, 1, cue);
        s.completed(cue);
        expect(h, s, region, false, earliest - 1, Cue.REST);
        expectResume(h, s, region, cue, earliest, latest);
    }

    private static void expectResume(GameTestHelper h, MusicSchedule s, MusicRegion region, Cue cue,
                                     int firstUnchecked, int latest) {
        for (int age = firstUnchecked; age <= latest; age++) {
            Cue actual = s.step(region, false);
            if (actual == cue) {
                expect(h, s, region, false, 1, cue);
                return;
            }
            h.assertTrue(actual == Cue.REST, "A pending regional rest must not fall back to vanilla");
        }
        h.fail("No return to " + cue + " by tick " + latest + " after completion");
    }

    @GameTest(template = "empty")
    public static void leavingAndReturningKeepsTheOriginalDeadlineWithoutMutingOtherRegions(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.DEMON, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.DEMON, false, 1, Cue.DEMON);
        s.completed(Cue.DEMON);
        expect(h, s, MusicRegion.DEMON, true, 1, Cue.DUEL);
        expect(h, s, MusicRegion.DEMON, false, 132, Cue.REST);
        expect(h, s, MusicRegion.NONE, false, 79, Cue.REST);
        expect(h, s, MusicRegion.NONE, false, 1, Cue.VANILLA);
        expect(h, s, MusicRegion.ROA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.ROA, false, 1, Cue.ROA);
        expect(h, s, MusicRegion.ROA, false, 1499 - 1 - 132 - 80 - 40 - 40, Cue.ROA);
        expect(h, s, MusicRegion.DEMON, false, 39, Cue.ROA);
        // Age 1499 is still inside even the shortest island rest. A restarted rest cannot end by 2400.
        expect(h, s, MusicRegion.DEMON, false, 1, Cue.REST);
        expectResume(h, s, MusicRegion.DEMON, Cue.DEMON, 1500, 2400);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void turningMusicBackOnNeverStartsTheOldAreaOrDiscardsItsRemainingRest(GameTestHelper h) {
        var s = new MusicSchedule();
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.BUENA);
        s.completed(Cue.BUENA);
        // Simulate an interrupted fight as well. The old verdict must not silence the new location.
        expect(h, s, MusicRegion.BUENA, true, 1, Cue.DUEL);
        for (int n = 0; n < 120; ++n) s.suspend();
        expect(h, s, MusicRegion.ROA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.ROA, false, 1, Cue.ROA);
        s.suspend();
        expect(h, s, MusicRegion.BUENA, false, 39, Cue.VANILLA);
        expect(h, s, MusicRegion.BUENA, false, 1, Cue.REST);
        s.suspend();
        expect(h, s, MusicRegion.BUENA, true, 1, Cue.DUEL);
        h.succeed();
    }

    private MusicScheduleGameTests() {}
}
