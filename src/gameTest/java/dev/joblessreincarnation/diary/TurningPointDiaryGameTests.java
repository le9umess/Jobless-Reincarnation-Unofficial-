package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointDiaryGameTests {
    private static final String MEMORY = DiaryFacts.Fact.TP1_ARRIVAL.getSerializedName();

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void aProvenFirstArrivalAppendsOneOrdinaryPage(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var previous = new DiaryHistory(List.of("birth", "roa_turning_point"), true);
        var openAdvice = Set.of(DiaryFacts.When.VOYAGE_READY);
        var before = new DiaryFacts(Set.of(DiaryFacts.Fact.ROA_TURNING_POINT), openAdvice);
        test.assertValueEqual(table.remember(previous, before), previous, "Opening the route creates no new memory");
        test.assertValueEqual(table.view(previous, before).pages().size(), 2, "The omen remains its own page");

        var after = new DiaryFacts(Set.of(DiaryFacts.Fact.TP1_ARRIVAL), openAdvice);
        var remembered = table.remember(previous, after);
        test.assertValueEqual(remembered, new DiaryHistory(List.of("birth", "roa_turning_point", MEMORY), true),
                "The arrival appends after the earlier memories and preserves book issuance");
        test.assertValueEqual(table.remember(remembered, after), remembered, "Refreshing gives no duplicate memory");
        var view = table.view(remembered, after);
        test.assertValueEqual(view.pages().getLast(), new DiarySnapshotPayload.Page("tp1",
                "diary.jobless_reincarnation.tp1.title", List.of("diary.jobless_reincarnation.tp1.body")),
                "Both book entrances receive the existing page shape and the two final keys");
        test.assertValueEqual(view.advice().orElseThrow().pageId(), "tp1", "Current advice follows the newest page");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void aCopiedMemoryIdDoesNotRevealTheFirstArrival(GameTestHelper test) {
        var table = DiaryNodes.current(test.getLevel().getServer().getResourceManager());
        var old = new DiaryHistory(List.of("birth", MEMORY, "future_memory", "roa_turning_point", MEMORY), true);
        var unverified = new DiaryFacts(Set.of(DiaryFacts.Fact.ROA_TURNING_POINT),
                Set.of(DiaryFacts.When.VOYAGE_READY));
        var view = table.view(old, unverified);
        test.assertValueEqual(view.pages().stream().map(DiarySnapshotPayload.Page::id).toList(),
                List.of("birth", "roa_turning_point"), "Preserve old pages while hiding the unproven first arrival");
        test.assertValueEqual(view.advice().orElseThrow().pageId(), "roa_turning_point",
                "An open-world hint still belongs to the last visible page");
        test.assertValueEqual(table.remember(old, unverified), old, "The old memory IDs and book receipt round-trip untouched");
        test.succeed();
    }
}
