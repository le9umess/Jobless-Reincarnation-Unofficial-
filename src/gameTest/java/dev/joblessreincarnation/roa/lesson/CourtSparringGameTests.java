package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.BossBarPayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.RemoveBossBarPayload;
import dev.joblessreincarnation.roa.lesson.AdvancedLessonGameTests.Fixture;
import dev.joblessreincarnation.roa.lesson.AdvancedLessonGameTests.Tutor;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CourtSparringGameTests {
    private static List<BossBarPayload> bars(Tutor p) {
        return p.payloads.stream().filter(BossBarPayload.class::isInstance).map(BossBarPayload.class::cast).toList();
    }

    private static void released(GameTestHelper h, Fixture f) {
        var shown = bars(f.owner).stream().map(BossBarPayload::id).collect(Collectors.toSet());
        var removed = f.owner.payloads.stream().filter(RemoveBossBarPayload.class::isInstance)
                .map(RemoveBossBarPayload.class::cast).map(RemoveBossBarPayload::id).toList();
        h.assertTrue(shown.size() == 2 && removed.size() == 2 && shown.containsAll(removed)
                && !removed.get(0).equals(removed.get(1)), "Both personal meters removed exactly once");
        h.assertTrue(bars(f.guest).isEmpty() && f.guest.payloads.stream().noneMatch(RemoveBossBarPayload.class::isInstance),
                "No practice values sent to a bystander");
    }

    @GameTest(template = "empty", batch = "roaSparPartner", timeoutTicks = 950)
    public static void erisReachesTheLearnersHalfWithoutRealInjury(GameTestHelper h) {
        bout(h, false);
    }

    @GameTest(template = "empty", batch = "roaSparLearner", timeoutTicks = 950)
    public static void learnerCanReachErisHalfWithoutRealInjury(GameTestHelper h) {
        bout(h, true);
    }

    private static void bout(GameTestHelper h, boolean active) {
        var f = new Fixture(h, RoaLessons.SPARRING);
        var p = f.owner;
        p.equip();
        // Tutor.tap advances real player ticks for cooldown. Do not let vanilla feeding repair our low-HP probe.
        p.getFoodData().setFoodLevel(14);
        p.setHealth(3);
        var prop = p.getMainHandItem().copy();
        float hp = f.eris.getHealth();
        long[] begin = {-1};
        f.begin(p, false, false);
        h.onEachTick(() -> {
            h.assertValueEqual(f.eris.getHealth(), hp, "Eris keeps her actual health");
            h.assertValueEqual(p.getHealth(), 3F, "Exercise leaves the learner's low health unchanged");
            h.assertTrue(ItemStack.matches(prop, p.getMainHandItem()), "Exercise preserves every item component");
            if (begin[0] < 0) {
                if (!p.offered("adv_sparring.accept")) return;
                var first = p.last();
                f.guest.sendChoice(first, 0);
                h.assertTrue(bars(p).isEmpty(), "A guest cannot start it");
                p.choose("adv_sparring.accept");
                p.sendChoice(first, 1);
                begin[0] = h.getTick();
                return;
            }
            long age = h.getTick() - begin[0];
            if (active && age >= 18 && age % 9 == 0 && !p.saw("adv_sparring.close")) {
                p.tap(f.eris);
                int after = bars(p).size();
                p.tap(f.eris);
                h.assertValueEqual(bars(p).size(), after, "Duplicate input on the same server tick cannot score twice");
            }
            if (p.credits.isEmpty()) return;
            var views = bars(p);
            h.assertTrue(views.size() >= 12 && views.get(0).progress() == 1 && views.get(1).progress() == 1
                    && views.stream().allMatch(v -> v.participant() && v.progress() >= .5F)
                    && views.get(views.size() - (active ? 2 : 1)).progress() == .5F, "Whichever side hits half ends play");
            h.assertTrue(p.count(active ? "adv_sparring.ghislaine_win" : "adv_sparring.ghislaine_loss") == 1
                    && p.count("adv_sparring.close") == 1, "The verdict, not the receipt, depends on the winner");
            released(h, f);
            f.checkCredit(p);
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaSparCancel", timeoutTicks = 430)
    public static void dismissingTheOfferDoesNotStartOrCreditAnything(GameTestHelper h) {
        var f = new Fixture(h, RoaLessons.SPARRING);
        var p = f.owner;
        p.equip();
        f.begin(p, false, false);
        boolean[] closed = {false};
        h.onEachTick(() -> {
            if (!closed[0]) {
                if (!p.offered("adv_sparring.accept")) return;
                var offer = p.last();
                p.sendChoice(offer, NpcDialogueChoicePayload.CLOSE);
                p.sendChoice(offer, 0);
                closed[0] = true;
                return;
            }
            if (RoaLessons.busy(f.eris)) return;
            h.assertTrue(bars(p).isEmpty() && p.credits.isEmpty() && !f.eris.demonstrating()
                    && !f.guide.demonstrating(), "Dismissal and stale accept have no effect");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaSparCleanup", timeoutTicks = 430)
    public static void worldInterruptionRemovesAllMetersAndDoesNotCredit(GameTestHelper h) {
        var f = new Fixture(h, RoaLessons.SPARRING);
        var p = f.owner;
        p.equip();
        f.begin(p, false, false);
        h.onEachTick(() -> {
            if (p.offered("adv_sparring.accept")) p.choose("adv_sparring.accept");
            if (bars(p).isEmpty()) return;
            RoaLessons.interruptWorld(p.serverLevel());
            RoaLessons.interruptWorld(p.serverLevel());
            h.assertTrue(p.credits.isEmpty() && !RoaLessons.busy(f.eris) && !f.eris.demonstrating(),
                    "A forced change of era cannot leave an active spar or permanent credit");
            released(h, f);
            f.done();
        });
    }

    private CourtSparringGameTests() {}
}
