package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import java.util.EnumSet;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampAdviceGameTests {
    @GameTest(template = "empty", batch = "campAdvice")
    public static void directionsReplaceSurveyWithoutAddingOrMovingPersonalMemories(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var facts = new DiaryFacts(EnumSet.of(DiaryFacts.Fact.CAMP_RUIJERD, DiaryFacts.Fact.MIGURD_VILLAGE,
                DiaryFacts.Fact.SURVEY_BONES), EnumSet.of(DiaryFacts.When.VOYAGE_READY));
        var original = table.view(table.remember(DiaryHistory.EMPTY, facts), facts);
        var survey = table.surveyAdvice(original, facts);
        h.assertTrue(survey.advice().orElseThrow().textKey().endsWith(".survey_first"), "Control: survey advice");
        h.assertTrue(DiaryNodes.campAdvice(survey, null) == survey, "No local destination leaves the old view alone");
        var gate = DiaryNodes.campAdvice(survey, "hint.jobless_reincarnation.migurd.enter_gate");
        h.assertValueEqual(gate.pages(), survey.pages(), "No invented arrival, farewell or new history");
        var snapshot = new DiarySnapshotPayload(1L, gate.pages(), gate.advice(), false, true);
        var hint = snapshot.advice().orElseThrow();
        h.assertTrue(hint.pageId().equals(snapshot.pages().getLast().id())
                && hint.textKey().equals("diary.jobless_reincarnation.hint.migurd.enter_gate"),
                "Alias accepted by the original packet and bound to the final page");
        var empty = new DiaryNodes.View(java.util.List.of(), Optional.empty());
        h.assertTrue(DiaryNodes.campAdvice(empty, "hint.jobless_reincarnation.migurd.enter_gate") == empty,
                "No detached advice on an empty custom diary");
        h.succeed();
    }
}
