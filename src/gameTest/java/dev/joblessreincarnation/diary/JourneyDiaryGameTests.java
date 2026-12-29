package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.diary.DiaryFacts.When;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Advice;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Opening;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyDiaryGameTests {
    private static final UUID WORLD = new UUID(10, 1), BATCH = new UUID(10, 2), OWNER = new UUID(10, 3);
    private static final String PREFIX = "diary.jobless_reincarnation.";
    private static final FirstFireProgress VISIT = new FirstFireProgress(WORLD, BATCH, OWNER, FirstFireProgress.Step.VILLAGE);
    private static final MigurdProgress VILLAGE = departure(WORLD, BATCH, OWNER, Introduction.GUARANTOR);

    private static MigurdProgress departure(UUID world, UUID batch, UUID reader, Introduction intro) {
        return new MigurdProgress(world, batch, reader, MigurdProgress.Step.TRAVEL, intro, false, 5, false);
    }

    private static JourneyProgress journey(MigurdProgress visitor, Step step) {
        return new JourneyProgress(visitor.world(), visitor.batch(), visitor.player(), step,
                step == Step.SCOUT ? Opening.NONE : Opening.PEACEFUL, false);
    }

    private static DiaryNodes.View original(GameTestHelper h, boolean all) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var facts = new DiaryFacts(all ? EnumSet.allOf(Fact.class)
                : EnumSet.of(Fact.TP1_ARRIVAL, Fact.CAMP_RUIJERD, Fact.MIGURD_VILLAGE),
                Set.of(When.SHARED_TP1, When.VOYAGE_READY));
        return table.view(table.remember(DiaryHistory.EMPTY, facts), facts);
    }

    private static List<String> ids(DiaryNodes.View view) {
        return view.pages().stream().map(Page::id).toList();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void onlyAnActualNewPersonalPageAnnounces(GameTestHelper h) throws IOException {
        var arrival = original(h, false);
        var village = new MigurdDiary.Cache();
        var base = village.project(arrival, VISIT, VILLAGE, null);
        var diary = new JourneyDiary.Cache();
        var camp = diary.project(base, VILLAGE, journey(VILLAGE, Step.CLIMB), null);
        var pass = diary.project(base, VILLAGE, journey(VILLAGE, Step.COMPLETE), null);
        h.assertTrue(PlayerDiary.revealed(arrival,base,VILLAGE,null)
                && PlayerDiary.revealed(base,camp,null,journey(VILLAGE,Step.CLIMB))
                && PlayerDiary.revealed(camp,pass,null,journey(VILLAGE,Step.COMPLETE)), "Missing personal diary notices");
        h.assertFalse(PlayerDiary.revealed(arrival,pass,null,null)
                || PlayerDiary.revealed(base,base,VILLAGE,null)
                || PlayerDiary.revealed(camp,pass,null,journey(VILLAGE,Step.VIEWED))
                || PlayerDiary.revealed(pass,pass,null,journey(VILLAGE,Step.COMPLETE)),
                "Reload, repeat, handover or walking up the pass announced an unearned page");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void journeyOnlyPublishesAfterBothCampStoriesAndThePassDiscussion(GameTestHelper h) throws IOException {
        var arrival = original(h, false);
        var village = new MigurdDiary.Cache();
        var base = village.project(arrival, VISIT, VILLAGE, null);
        var expected = new ArrayList<>(List.of("tp1", "camp_ruijerd", "migurd_village"));
        for (var step : Step.values()) {
            if (step == Step.CLIMB) expected.add("journey_camp");
            if (step == Step.COMPLETE) expected.add("rikarisu_pass");
            var projection = new JourneyDiary.Cache().project(base, village.departure(), journey(VILLAGE, step), null);
            h.assertValueEqual(ids(projection), expected, "Premature/missing pages at " + step);
            if (expected.size() == 3) h.assertTrue(projection == base, "Changed the early village view");
            h.assertValueEqual(projection.advice().orElseThrow(),
                    new Advice(expected.getLast(), base.advice().orElseThrow().textKey()), "Changed the current advice");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void journeyFullDiaryFitsExistingCodecAndKeepsFieldOrder(GameTestHelper h) throws IOException {
        var original = original(h, true);
        var village = new MigurdDiary.Cache();
        var base = village.project(original, VISIT, VILLAGE, null);
        var cache = new JourneyDiary.Cache();
        var view = cache.project(base, village.departure(), null, () -> journey(VILLAGE, Step.COMPLETE));
        var expected = new ArrayList<>(base.pages());
        int at = ids(base).indexOf("migurd_village") + 1;
        expected.add(at, new Page("journey_camp", PREFIX + "journey_camp.title", List.of(PREFIX + "journey_camp.body")));
        expected.add(at + 1, new Page("rikarisu_pass", PREFIX + "rikarisu_pass.title", List.of(PREFIX + "rikarisu_pass.body")));
        h.assertTrue(base.pages().size() == 38 && view.pages().size() == DiarySnapshotPayload.MAX_PAGES,
                "Recheck the normal table's two available slots");
        h.assertValueEqual(view.pages(), expected, "Moved the survey, wildlife or earlier pages");
        h.assertValueEqual(view.advice(), base.advice(), "Stole the field note's advice");
        var packet = new DiarySnapshotPayload(45L, view.pages(), view.advice(), false, true, new SeaChart(true, List.of(), -1, -1));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DiarySnapshotPayload.STREAM_CODEC.encode(buf, packet);
            h.assertValueEqual(DiarySnapshotPayload.STREAM_CODEC.decode(buf), packet, "40-page snapshot");
            h.assertTrue(!buf.isReadable(), "Trailing bytes after sea chart");
        } finally {
            buf.release();
        }
        h.assertTrue(cache.project(view, VILLAGE, null, null) == view, "Projected the same IDs twice");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void journeyCachesOneVisitAndAcceptsSameIdentityUpdates(GameTestHelper h) throws IOException {
        var base = original(h, false);
        var cache = new JourneyDiary.Cache();
        int[] reads = {0};
        JourneyDiary.Loader loader = () -> { reads[0]++; return journey(VILLAGE, Step.SCOUT); };
        var early = new MigurdProgress(WORLD, BATCH, OWNER, MigurdProgress.Step.FAREWELL, Introduction.TEACHER, false, 4, false);
        cache.project(base, null, null, loader);
        cache.project(base, early, null, loader);
        cache.project(base, VILLAGE, null, null);
        h.assertTrue(reads[0] == 0, "Read before departure or during a transient transition");
        for (int i = 0; i < 50; i++)
            h.assertTrue(cache.project(base, VILLAGE, null, loader) == base, "Scout revealed the ending");
        var camp = cache.project(base, VILLAGE, journey(VILLAGE, Step.CLIMB), null);
        h.assertValueEqual(camp.pages().getLast().id(), "journey_camp", "Camp did not publish on commit");
        var full = cache.project(base, VILLAGE, journey(VILLAGE, Step.COMPLETE), null);
        var update = departure(WORLD, BATCH, OWNER, Introduction.AMULET);
        var recognized = new MigurdDiary.Cache().project(base, VISIT, update, null);
        var after = cache.project(recognized, update, null, loader);
        h.assertTrue(reads[0] == 1 && ids(full).equals(ids(after))
                && after.pages().get(2).titleKey().equals(PREFIX + "migurd_village.title_kin"),
                "Rebound the same batch or lost later recognition");
        h.assertValueEqual(cache.project(base, VILLAGE, journey(VILLAGE, Step.VIEWED), null), full,
                "Out-of-order callback erased the discussion");
        cache.reset();
        h.assertTrue(cache.project(base, VILLAGE, null, loader) == base && reads[0] == 2,
                "A new connection reused the previous result");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void journeyCannotBorrowAnotherPlayersViewOrRetryBadDataEveryTick(GameTestHelper h) throws IOException {
        var base = original(h, false);
        var cache = new JourneyDiary.Cache();
        var own = journey(VILLAGE, Step.COMPLETE);
        for (var stranger : List.of(departure(new UUID(11, 1), BATCH, OWNER, Introduction.TEACHER),
                departure(WORLD, new UUID(11, 2), OWNER, Introduction.TEACHER),
                departure(WORLD, BATCH, new UUID(11, 3), Introduction.TEACHER))) {
            cache.project(base, VILLAGE, own, null);
            h.assertTrue(cache.project(base, stranger, own, null) == base, "Cross-world or cross-reader callback");
            h.assertTrue(cache.project(base, VILLAGE, null, () -> journey(stranger, Step.COMPLETE)) == base,
                    "Foreign load revealed an ending");
        }
        cache.reset();
        int[] reads = {0};
        JourneyDiary.Loader broken = () -> { reads[0]++; throw new IOException("fixture"); };
        try {
            cache.project(base, VILLAGE, null, broken);
            h.fail("Failed read never reported");
        } catch (IOException expected) {
            h.assertTrue(cache.project(base, VILLAGE, null, broken) == base && reads[0] == 1, "Repeated failed IO");
        }
        h.assertValueEqual(cache.project(base, VILLAGE, own, broken).pages().getLast().id(), "rikarisu_pass",
                "A later valid commit could not refresh the diary");
        h.assertTrue(cache.project(base, null, null, broken) == base, "Reader outlived the authenticated visit");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyDiary")
    public static void journeyLeavesCustomTablesAndTheirAdviceValid(GameTestHelper h) throws IOException {
        var base = original(h, true);
        var cache = new JourneyDiary.Cache();
        var all = new ArrayList<>(base.pages());
        var first = all.getFirst();
        all.add(0, new Page("test_extra", first.titleKey(), first.bodyKeys()));
        var custom = new DiaryNodes.View(List.copyOf(all), base.advice());
        var projected = cache.project(custom, VILLAGE, journey(VILLAGE, Step.COMPLETE), null);
        h.assertTrue(projected.pages().size() == DiarySnapshotPayload.MAX_PAGES && ids(projected).contains("journey_camp")
                && !ids(projected).contains("rikarisu_pass") && ids(projected).contains("test_extra"), "Custom capacity overflow");
        all.add(0, new Page("another_extra", first.titleKey(), first.bodyKeys()));
        var full = new DiaryNodes.View(List.copyOf(all), base.advice());
        h.assertTrue(cache.project(full, VILLAGE, null, null) == full, "Discarded an existing page");
        var noVillage = new DiaryNodes.View(List.of(first), Optional.empty());
        h.assertTrue(cache.project(noVillage, VILLAGE, null, null) == noVillage, "Invented the village slot");
        h.succeed();
    }
}
