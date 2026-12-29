package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.diary.DiaryFacts.When;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import io.netty.buffer.Unpooled;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireDiaryGameTests {
    private static final UUID WORLD = new UUID(1, 2);
    private static final UUID BATCH = new UUID(3, 4);
    private static final UUID READER = new UUID(5, 6);
    private static final Set<When> SHARED = Set.of(When.SHARED_TP1, When.VOYAGE_READY);
    private static final String CAMP = "diary.jobless_reincarnation.camp_ruijerd.";

    @GameTest(template = "empty", batch = "firstFireDiary")
    public static void verifiedPersonalStepsUnlockOnlyEarnedMemories(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        for (Step step : Step.values()) {
            var facts = facts(step, false, SHARED);
            var remembered = table.remember(DiaryHistory.EMPTY, facts);
            var pages = table.view(remembered, facts).pages();
            var expected = switch (step) {
                case NEW, ASK_FIRST, WAKE_FIRST, NAME_AFTER_WAKE, CALM_AFTER_ASK -> List.of("tp1");
                case FRIENDS, READY, TRAVELLING, WARNED, CLEARED -> List.of("tp1", "camp_ruijerd");
                case VILLAGE -> List.of("tp1", "camp_ruijerd", "migurd_village");
            };
            test.assertValueEqual(pages.stream().map(DiarySnapshotPayload.Page::id).toList(), expected,
                    "Unexpected diary pages at " + step);
        }
        var noEvidence = EnumSet.noneOf(Fact.class);
        DiaryFacts.addFirstFireFacts(noEvidence, receipt(Step.VILLAGE), null, READER);
        DiaryFacts.addFirstFireFacts(noEvidence, receipt(Step.VILLAGE), new UUID(7, 8), READER);
        DiaryFacts.addFirstFireFacts(noEvidence, receipt(Step.VILLAGE), WORLD, new UUID(9, 10));
        DiaryFacts.addFirstFireFacts(noEvidence, null, WORLD, READER);
        test.assertTrue(noEvidence.isEmpty(), "Closed, different-world, different-player and missing receipts unlock nothing");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "firstFireDiary")
    public static void campUsesFirstPersonOnlyAfterPersonalFirstArrival(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var late = facts(Step.FRIENDS, false, SHARED);
        var history = table.remember(DiaryHistory.EMPTY, late);
        var neutral = table.view(history, late).pages().getLast();
        test.assertValueEqual(neutral.bodyKeys(), List.of(CAMP + "review_neutral"),
                "A later traveller's actual friendship gets the neutral recap");

        var first = facts(Step.FRIENDS, true, SHARED);
        var personal = table.view(table.remember(history, first), first).pages().getLast();
        test.assertValueEqual(personal.id(), neutral.id(), "Changing the voice does not add another camp page");
        test.assertValueEqual(personal.titleKey(), neutral.titleKey(), "Both readers use the approved camp title");
        test.assertValueEqual(personal.bodyKeys(), List.of(CAMP + "body"),
                "The independently verified first arrival admits the first-person text");
        test.assertValueEqual(table.remember(history, late), history, "Refreshing a verified memory is idempotent");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "firstFireDiary")
    public static void aCopiedOrStaleHistoryCannotShowEitherMilestone(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var previous = new DiaryHistory(List.of("birth", "migurd_village", "future_memory", "camp_ruijerd",
                "tp1_arrival", "camp_ruijerd"), true);
        var unverified = facts(null, false, SHARED);
        test.assertValueEqual(table.view(previous, unverified).pages().stream()
                .map(DiarySnapshotPayload.Page::id).toList(), List.of("birth", "tp1"),
                "Only the shared chapter remains when personal evidence is stale");
        var oldSave = facts(null, false, Set.of());
        test.assertValueEqual(table.view(previous, oldSave).pages().stream()
                .map(DiarySnapshotPayload.Page::id).toList(), List.of("birth"), "An older world retains existing pages");
        test.assertValueEqual(table.remember(previous, oldSave), previous, "Memory IDs and book issuance stay intact");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "firstFireDiary")
    public static void personalVillageArrivalStaysNewestAndRetainsTheSharedReview(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var history = new DiaryHistory(List.of("birth", "migurd_village", "mire_slow", "camp_ruijerd"), true);
        var now = facts(Step.VILLAGE, false, SHARED);
        var view = table.view(table.remember(history, now), now);
        var pages = view.pages();
        test.assertValueEqual(pages.stream().map(DiarySnapshotPayload.Page::id).toList(),
                List.of("birth", "mire_slow", "tp1", "camp_ruijerd", "migurd_village"),
                "Other memories and the shared chapter precede the verified milestones");
        test.assertTrue(DiaryChapter.offersReview(pages.get(2)), "The shared read-only recap remains available");
        test.assertValueEqual(pages.getLast(), new DiarySnapshotPayload.Page("migurd_village",
                CAMP + "village_arrived_title", List.of(CAMP + "village_arrived_body")),
                "The late traveller really reached the village and uses the approved arrival page");
        test.assertValueEqual(view.advice().orElseThrow().pageId(), "migurd_village", "Advice targets the actual latest page");
        test.assertFalse(view.advice().orElseThrow().textKey().equals(CAMP + "road_hint"),
                "A parameterized road message cannot be sent as key-only advice");

        var payload = new DiarySnapshotPayload(1, pages, view.advice(), false, false);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DiarySnapshotPayload.STREAM_CODEC.encode(buffer, payload);
            test.assertValueEqual(DiarySnapshotPayload.STREAM_CODEC.decode(buffer), payload,
                    "Both milestone pages fit the existing diary snapshot");
        } finally {
            buffer.release();
        }
        test.succeed();
    }

    private static DiaryFacts facts(@Nullable Step step, boolean firstArrival, Set<When> conditions) {
        var earned = EnumSet.noneOf(Fact.class);
        if (firstArrival) earned.add(Fact.TP1_ARRIVAL);
        DiaryFacts.addFirstFireFacts(earned, step == null ? null : receipt(step), WORLD, READER);
        return new DiaryFacts(earned, conditions);
    }

    private static FirstFireProgress receipt(Step step) {
        return new FirstFireProgress(WORLD, BATCH, READER, step);
    }
}
