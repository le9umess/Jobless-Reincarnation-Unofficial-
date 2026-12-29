package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MultiplayerDiaryGameTests {
    private static final Set<DiaryFacts.When> SHARED = Set.of(DiaryFacts.When.SHARED_TP1, DiaryFacts.When.VOYAGE_READY);

    @GameTest(template = "empty", batch = "demonMultiplayerDiary")
    public static void readersShareLatestChapterWhileOnlyArrivalAddsThePersonalAccount(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var completed = new DiaryHistory(List.of("birth", "roa_turning_point", "tp1_arrival", "mire_slow"), true);
        var arrival = new DiaryFacts(Set.of(DiaryFacts.Fact.TP1_ARRIVAL), SHARED);
        var observer = new DiaryFacts(Set.of(), SHARED);
        var personal = table.view(completed, arrival);
        var shared = table.view(DiaryHistory.EMPTY, observer);

        test.assertValueEqual(personal.pages().stream().map(DiarySnapshotPayload.Page::id).toList(),
                List.of("birth", "roa_turning_point", "mire_slow", "tp1"),
                "The chapter is last even when a reader has a newer side memory");
        test.assertValueEqual(shared.pages().size(), 1, "A reader without prerequisites still sees the current chapter");
        var fromLanding = personal.pages().getLast();
        var fromWorld = shared.pages().getLast();
        test.assertValueEqual(fromLanding.id(), fromWorld.id(), "Readers have the same current chapter");
        test.assertValueEqual(fromLanding.titleKey(), fromWorld.titleKey(), "Readers have the same chapter heading");
        test.assertValueEqual(fromLanding.bodyKeys(), List.of(DiaryChapter.SYNCED_NOTE, DiaryChapter.PERSONAL_BODY),
                "Only the reader with verified arrival sees their personal account");
        test.assertValueEqual(fromWorld.bodyKeys(), List.of(DiaryChapter.SYNCED_NOTE),
                "The world card carries only the neutral note");
        test.assertTrue(DiaryChapter.offersReview(fromWorld) && DiaryChapter.offersReview(fromLanding),
                "The current chapter offers the read-only recap for both readers");
        test.assertValueEqual(shared.advice().orElseThrow().pageId(), fromWorld.id(),
                "The ordinary voyage hint follows the current chapter");
        test.assertValueEqual(table.remember(DiaryHistory.EMPTY, observer), DiaryHistory.EMPTY,
                "World synchronization records no memory and issues no book");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonMultiplayerDiary")
    public static void lateLoginOrCopiedMemoryDoesNotInheritAnArrival(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var copied = new DiaryHistory(List.of("tp1_arrival", "birth", "future_memory", "tp1_arrival"), true);
        var unverified = new DiaryFacts(Set.of(), SHARED);
        var view = table.view(copied, unverified);
        test.assertValueEqual(view.pages().stream().map(DiarySnapshotPayload.Page::id).toList(),
                List.of("birth", "tp1"), "An existing memory order does not add a second chapter");
        test.assertValueEqual(view.pages().getLast().bodyKeys(), List.of(DiaryChapter.SYNCED_NOTE),
                "A copy of another player's diary cannot expose their landing account");
        test.assertValueEqual(table.remember(copied, unverified), copied, "Unknown saved IDs and issuance are preserved");

        var snapshot = new DiarySnapshotPayload(1, view.pages(), view.advice(), false, false);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DiarySnapshotPayload.STREAM_CODEC.encode(buffer, snapshot);
            test.assertValueEqual(DiarySnapshotPayload.STREAM_CODEC.decode(buffer), snapshot,
                    "The neutral chapter and recap marker fit the existing snapshot codec");
        } finally {
            buffer.release();
        }
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonMultiplayerDiary")
    public static void onlyACommittedMultiplayerWorldSharesTheChapter(GameTestHelper test) {
        test.assertTrue(DiaryFacts.showsSharedChapter(Phase.OPEN, true, true, true),
                "An online named reader gets the committed shared chapter");
        for (var phase : List.of(Phase.LEGACY, Phase.INVALID, Phase.SEALED)) {
            test.assertFalse(DiaryFacts.showsSharedChapter(phase, true, true, true),
                    "Old, invalid and pre-departure worlds do not share this chapter");
        }
        test.assertFalse(DiaryFacts.showsSharedChapter(Phase.OPEN, true, false, true),
                "The reader must finish naming");
        test.assertFalse(DiaryFacts.showsSharedChapter(Phase.OPEN, true, true, false),
                "Offline, fake and replaced readers do not receive the chapter");
        test.assertFalse(DiaryFacts.showsSharedChapter(Phase.OPEN, false, true, true),
                "Private single-player keeps its existing diary");
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var base = new DiaryHistory(List.of("birth", "tp1_arrival"), true);
        var old = table.view(base, new DiaryFacts(Set.of(), Set.of()));
        test.assertValueEqual(old.pages().stream().map(DiarySnapshotPayload.Page::id).toList(), List.of("birth"),
                "An old world only displays existing authorized memories");
        var single = table.view(base, new DiaryFacts(Set.of(DiaryFacts.Fact.TP1_ARRIVAL), Set.of()));
        test.assertValueEqual(single.pages().getLast().bodyKeys(), List.of(DiaryChapter.PERSONAL_BODY),
                "The original single-player page still uses its personal body");
        test.assertFalse(DiaryChapter.offersReview(single.pages().getLast()), "The single-player page keeps its existing controls");
        test.succeed();
    }
}
