package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.diary.DiaryFacts.When;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStudy;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OmenDiaryGameTests {
    @GameTest(template = "empty", batch = "personal_diary")
    public static void theSameCompletedDiaryFollowsThisWorldWithoutAddingPages(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var id = UUID.randomUUID();
        var tutor = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                .readLetter(id).arrive(id).admit().challenge().showMagic().appoint();
        var claimed = RoaStudy.EMPTY.align().birthday().claim();
        var earned = EnumSet.noneOf(Fact.class);
        DiaryFacts.addRoaFacts(earned, tutor);
        DiaryFacts.addStudyFacts(earned, tutor, claimed);
        h.assertFalse(earned.contains(Fact.ROA_TURNING_POINT), "Getting the staff does not finish the scene");
        var done = claimed.omen();
        DiaryFacts.addStudyFacts(earned, tutor, done);
        var base = Set.of(When.ALWAYS);
        var old = new DiaryHistory(List.of("roa_arrival", "roa_departure", "roa_tutor",
                "roa_aligned", "roa_birthday10", "roa_turning_point", "first_spell"), true);
        for (Phase phase : Phase.values()) {
            var options = DiaryFacts.journeyAdvice(base, tutor, true, true, false, done, phase);
            var now = new DiaryFacts(earned, options);
            h.assertTrue(table.remember(old, now) == old, "No migration, replacement book or repeated ending");
            var view = table.view(old, now);
            String suffix = switch (phase) {
                case LEGACY -> "roa_complete_legacy";
                case SEALED, OPEN -> "roa_complete_070";
                case INVALID -> "voyage_record_invalid";
            };
            var advice = new DiarySnapshotPayload.Advice("first_spell", "diary.jobless_reincarnation.hint." + suffix);
            h.assertValueEqual(view.advice().orElseThrow(), advice, "Advice follows the newest page, including a later side story");
            h.assertValueEqual(view.pages().size(), old.memoryIds().size(), "No new chapter just for a hint");
            var exam = Set.of(When.BOOKED);
            h.assertValueEqual(DiaryFacts.journeyAdvice(exam, tutor, true, true, false, done, phase),
                    exam, "Exam arrangements retain priority");
            h.assertValueEqual(DiaryFacts.journeyAdvice(base, tutor, true, true, false, claimed, phase),
                    Set.of(When.ROA_OMEN), "No early announcement before the actual final choice");
        }
        var firstBook = new DiaryHistory(List.of("birth"),true);
        var after = table.view(firstBook, new DiaryFacts(java.util.Set.of(DiaryFacts.Fact.BIRTH),
                java.util.Set.of(When.VOYAGE_READY)));
        h.assertValueEqual(after.pages().size(),1,"A late arrival has no fabricated Roa page");
        h.assertValueEqual(after.advice().orElseThrow().textKey(),"diary.jobless_reincarnation.hint.voyage_ready",
                "A late arrival reads the world invitation on the actual last page");
        h.succeed();
    }

    private OmenDiaryGameTests() {}
}
