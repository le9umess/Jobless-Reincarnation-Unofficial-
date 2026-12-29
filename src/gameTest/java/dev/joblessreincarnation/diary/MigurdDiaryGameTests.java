package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.diary.DiaryFacts.When;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdDiaryGameTests {
    private static final String KEY = "diary.jobless_reincarnation.migurd_village.";
    private static final FirstFireProgress VISIT = new FirstFireProgress(new UUID(1, 1), new UUID(2, 2),
            new UUID(3, 3), FirstFireProgress.Step.VILLAGE);

    private static MigurdProgress receipt(FirstFireProgress visit, Step step, Introduction answer) {
        return new MigurdProgress(visit.world(), visit.batch(), visit.player(), step, answer, false,
                step == Step.GATE || step == Step.HEARTH ? -1 : 4, false);
    }

    private static DiaryNodes.View view(GameTestHelper h, boolean survey) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var earned = EnumSet.of(Fact.TP1_ARRIVAL, Fact.CAMP_RUIJERD, Fact.MIGURD_VILLAGE);
        if (survey) earned.add(Fact.SURVEY_BONES);
        var facts = new DiaryFacts(earned, EnumSet.of(When.SHARED_TP1, When.VOYAGE_READY));
        var history = table.remember(DiaryHistory.EMPTY, facts);
        var base = table.view(history, facts);
        return survey ? table.surveyAdvice(base, facts) : base;
    }

    private static Page page(String branch) {
        return new Page("migurd_village", KEY + "title_" + branch, List.of(KEY + "body_" + branch));
    }

    @GameTest(template = "empty", batch = "migurdDiary")
    public static void migurdDiaryOnlyAfterFarewellAndNeverAddsPages(GameTestHelper h) throws IOException {
        var base = view(h, true);
        h.assertValueEqual(base.pages().stream().map(Page::id).toList(),
                List.of("tp1", "camp_ruijerd", "migurd_village", "survey_bones"), "Original order");
        for (Step step : Step.values()) {
            var progress = receipt(VISIT, step, step == Step.GATE ? Introduction.NONE : Introduction.AMULET);
            var projected = new MigurdDiary.Cache().project(base, VISIT, null, () -> progress);
            if (step != Step.TRAVEL) {
                h.assertTrue(projected == base, "Spoiled departure at " + step);
                continue;
            }
            h.assertValueEqual(projected.pages(), List.of(base.pages().get(0), base.pages().get(1),
                    page("kin"), base.pages().get(3)), "Changed an unrelated page, duplicated or moved the memory");
            h.assertValueEqual(projected.advice(), base.advice(), "Moved the latest survey advice");
        }
        var empty = new DiaryNodes.View(List.of(base.pages().getFirst()), java.util.Optional.empty());
        h.assertTrue(new MigurdDiary.Cache().project(empty, VISIT, null,
                () -> { throw new AssertionError("Read with no page"); }) == empty, "Inserted a missing page");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdDiary")
    public static void migurdDiaryReadsOnceAndPromotesTheSamePage(GameTestHelper h) throws IOException {
        var base = view(h, false);
        var cache = new MigurdDiary.Cache();
        var gate = receipt(VISIT, Step.GATE, Introduction.NONE);
        var vouched = receipt(VISIT, Step.TRAVEL, Introduction.GUARANTOR);
        var kin = receipt(VISIT, Step.TRAVEL, Introduction.TEACHER);
        int[] reads = {0};
        MigurdDiary.Loader load = () -> { reads[0]++; return gate; };
        var early = new FirstFireProgress(VISIT.world(), VISIT.batch(), VISIT.player(), FirstFireProgress.Step.CLEARED);
        cache.project(base, null, null, load);
        cache.project(base, early, null, load);
        cache.project(base, VISIT, null, null);
        h.assertTrue(reads[0] == 0, "Read before a real village visit was available");
        for (int i = 0; i < 40; i++)
            h.assertTrue(cache.project(base, VISIT, null, load) == base, "Missing save spoiled the page");
        var first = cache.project(base, VISIT, vouched, load);
        h.assertValueEqual(first.pages().getLast(), page("vouch"), "Guarantee disclosed kinship");
        var second = cache.project(base, VISIT, kin, load);
        h.assertValueEqual(second.pages().getLast(), page("kin"), "Later recognition was not projected");
        h.assertValueEqual(second.advice(), base.advice(), "Village advice lost");
        h.assertValueEqual(cache.project(base, VISIT, vouched, load), second, "Stale notice reverted recognition");
        h.assertValueEqual(cache.project(base, VISIT, null, load), second, "Refresh erased a committed update");
        h.assertTrue(reads[0] == 1, "Repeated reads for one reader");
        cache.reset();
        h.assertTrue(cache.project(base, VISIT, null, load) == base && reads[0] == 2,
                "Same UUID reconnect retained a previous projection");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdDiary")
    public static void migurdDiaryRejectsCrossReaderAndDamagedEvidence(GameTestHelper h) throws IOException {
        var base = view(h, false);
        var cache = new MigurdDiary.Cache();
        var own = receipt(VISIT, Step.TRAVEL, Introduction.AMULET);
        for (var other : List.of(new FirstFireProgress(UUID.randomUUID(), VISIT.batch(), VISIT.player(), VISIT.step()),
                new FirstFireProgress(VISIT.world(), UUID.randomUUID(), VISIT.player(), VISIT.step()),
                new FirstFireProgress(VISIT.world(), VISIT.batch(), UUID.randomUUID(), VISIT.step()))) {
            cache.project(base, VISIT, own, null);
            h.assertTrue(cache.project(base, other, own, null) == base, "Another identity inherited the upgrade");
            h.assertTrue(cache.project(base, VISIT, null,
                    () -> receipt(other, Step.TRAVEL, Introduction.TEACHER)) == base, "Foreign load upgraded this reader");
        }
        cache.reset();
        int[] reads = {0};
        MigurdDiary.Loader bad = () -> { reads[0]++; throw new IOException("Damaged fixture"); };
        try {
            cache.project(base, VISIT, null, bad);
            h.fail("Bad input did not reach the one-shot diagnostic");
        } catch (IOException expected) {
            h.assertTrue(cache.project(base, VISIT, null, bad) == base && reads[0] == 1, "Retried broken data");
        }
        h.assertValueEqual(cache.project(base, VISIT, own, bad).pages().getLast(), page("kin"), "Valid update ignored");
        h.assertTrue(cache.project(base, null, null, bad) == base, "Kept data with no current first-fire proof");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdDiary")
    public static void migurdDiaryUsesExistingWireFormatForBothVoices(GameTestHelper h) throws IOException {
        var base = view(h, false);
        var chart = new SeaChart(true, List.of(), -1, -1);
        for (var answer : List.of(Introduction.GUARANTOR, Introduction.TEACHER, Introduction.AMULET)) {
            var progress = receipt(VISIT, Step.TRAVEL, answer);
            var result = new MigurdDiary.Cache().project(base, VISIT, null, () -> progress);
            var payload = new DiarySnapshotPayload(8, result.pages(), result.advice(), false, true, chart);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                DiarySnapshotPayload.STREAM_CODEC.encode(buffer, payload);
                var decoded = DiarySnapshotPayload.STREAM_CODEC.decode(buffer);
                h.assertValueEqual(decoded, payload, "Changed snapshot data");
                h.assertValueEqual(decoded.pages().getLast(), page(answer == Introduction.GUARANTOR ? "vouch" : "kin"),
                        "Wrong translated memory");
                h.assertTrue(!buffer.isReadable(), "Trailing payload data");
            } finally {
                buffer.release();
            }
        }
        h.succeed();
    }
}
