package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.JourneyTreant.Wood;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Same-tick, real named turns and choice packets, no chapter or encounter writes. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyLinesGameTests {
    private static final String PREFIX = "dialogue.jobless_reincarnation.journey.";
    private static final String GUIDE = "ruijerd_superdia", ERIS = "eris_boreas";
    private static final Runnable NEVER = () -> { throw new AssertionError("Unconfirmed journey callback"); };

    @GameTest(template = "empty", batch = "journeyLines")
    public static void twoScoutsCannotSpendEachOthersTurnsOrBothChoices(GameTestHelper h) {
        run(h, f -> {
            var results = new ArrayList<String>();
            try (var other = new CampLessonProbe(h.getLevel(), f.p.position().add(1, 0, 0))) {
                h.assertTrue(JourneyLines.scout(f.p, f.anchor, () -> true, () -> results.add("player"), NEVER), "A opens");
                h.assertTrue(JourneyLines.scout(other, f.anchor, () -> true, NEVER, () -> results.add("eris")), "B opens");
                f.expect(GUIDE, "treant.ruijerd_spot", "treant.ruijerd_wood_tip");
                f.next();
                var first = f.expect(ERIS, "treant.eris_eager");
                h.assertValueEqual(first.choices(), List.of(text("treant.choice.player_first"),
                        text("treant.choice.eris_first")), "Exactly two choices, in order");
                other.answer(other.lastTurn(), 0);
                var second = other.lastTurn();
                other.answer(first, 0);
                f.p.answer(second, 1);
                f.p.answer(first, 2);
                h.assertTrue(results.isEmpty() && NpcDialogues.reading(f.p) && NpcDialogues.reading(other),
                        "Foreign and out-of-bounds replies cannot spend either choice");
                f.p.answer(first, 0);
                f.p.answer(first, 1);
                other.answer(second, 1);
                other.answer(second, 0);
                h.assertTrue(results.equals(List.of("player", "eris")), "One choice per visitor");
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void meatAndSpearHaveIndependentAcknowledgements(GameTestHelper h) {
        run(h, f -> {
            var actions = new ArrayList<String>();
            h.assertTrue(JourneyLines.meal(f.p, f.anchor, () -> true, () -> actions.add("meal")), "Meal");
            f.expect(ERIS, "camp.eris_meat");
            h.assertFalse(JourneyLines.spear(f.p, f.anchor, () -> true, NEVER), "Do not replace meal");
            f.select("camp.choice.eat_up");
            h.assertTrue(JourneyLines.spear(f.p, f.anchor, () -> true, () -> actions.add("climb")), "Spear");
            f.expect(GUIDE, "camp.ruijerd_spear_1", "camp.ruijerd_spear_2");
            f.select("camp.choice.rest_for_pass");
            f.expect(GUIDE, "camp.ruijerd_dawn");
            h.assertTrue(actions.equals(List.of("meal")), "Read the last reply before climbing");
            f.next();
            h.assertTrue(actions.equals(List.of("meal", "climb")), "No extra meat or progress callbacks");
        });
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void passKeepsTheNearbyActorAndCompletesBeforeAnyGuard(GameTestHelper h) {
        run(h, f -> {
            var completed = new ArrayList<Boolean>();
            h.assertTrue(JourneyLines.pass(f.p, f.anchor, () -> true, () -> completed.add(true)), "Pass");
            f.expect(ERIS, "pass.eris_awestruck");
            f.next();
            var plan = f.expect(GUIDE, "pass.ruijerd_rikarisu");
            f.select("pass.choice.plan_entry");
            f.expect(GUIDE, "pass.ruijerd_wait");
            f.next();
            var last = f.expect(ERIS, "pass.eris_hook");
            f.p.answer(plan, 0);
            h.assertTrue(completed.isEmpty(), "Stale planning answer must not finish the chapter");
            f.next();
            f.p.answer(last, 0);
            h.assertTrue(completed.size() == 1 && !NpcDialogues.reading(f.p), "Only final confirmation, no guard");
        });
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void guardHasOnlyTheChosenVoiceAndNoProgressChoice(GameTestHelper h) {
        run(h, f -> {
            for (boolean snake : List.of(true, false)) for (boolean repeat : List.of(false, true)) {
                boolean opened = repeat ? JourneyLines.guard(f.p, f.anchor, () -> true, snake, true)
                        : JourneyLines.guard(f.p, f.anchor, () -> true, snake);
                h.assertTrue(opened, "Optional exchange available");
                var turn = f.p.lastTurn();
                var id = snake ? "snake" : "boar";
                String line = repeat ? id + "_repeat" : (snake ? "snake_halt" : "boar_warn");
                h.assertTrue(turn.speaker().equals(name("rikarisu_guard_" + id)) && turn.choices().isEmpty()
                        && turn.pages().equals(List.of(Component.translatable("dialogue.jobless_reincarnation.rikarisu.gate." + line))),
                        "Only this guard speaks");
                f.p.answer(turn, 0);
                h.assertTrue(NpcDialogues.reading(f.p), "No fake selection on a read-only line");
                f.p.answer(turn, NpcDialogueChoicePayload.CLOSE);
                h.assertFalse(NpcDialogues.reading(f.p), "Close locally");
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void lostFocusOrExpiredMembershipCannotAdvance(GameTestHelper h) {
        run(h, f -> {
            boolean[] valid = {false};
            h.assertFalse(JourneyLines.meal(f.p, f.anchor, () -> valid[0], NEVER), "No early offer");
            valid[0] = true;
            h.assertTrue(JourneyLines.scout(f.p, f.anchor, () -> valid[0], NEVER, NEVER), "Member");
            f.next();
            valid[0] = false;
            f.p.answer(f.p.lastTurn(), 0);
            h.assertFalse(NpcDialogues.reading(f.p), "No membership at answer time");
            h.assertTrue(JourneyLines.pass(f.p, f.anchor, () -> true, NEVER), "Pass");
            f.next();
            f.p.answer(f.p.lastTurn(), NpcDialogueChoicePayload.CLOSE);
            h.assertFalse(NpcDialogues.reading(f.p), "Manual dismissal never plans entry");
            h.assertTrue(JourneyLines.meal(f.p, f.anchor, () -> true, NEVER), "Meal");
            var position = f.p.position();
            f.p.stand(position.add(9, 0, 0), 180);
            f.select("camp.choice.eat_up");
            h.assertFalse(NpcDialogues.reading(f.p), "Cannot eat out of reach");
            f.p.stand(position, 180);
            h.assertTrue(JourneyLines.spear(f.p, f.anchor, () -> true, NEVER), "Spear");
            f.select("camp.choice.rest_for_pass");
            f.anchor.discard();
            f.next();
            h.assertFalse(NpcDialogues.reading(f.p), "A removed anchor cannot send a traveller onward");
        });
    }

    @GameTest(template = "empty", batch = "journeyLines")
    public static void oneHitAndSharedFightUseTheActualWood(GameTestHelper h) {
        h.assertValueEqual(JourneyLines.afterTreant(true, Wood.DRY), "treant.ruijerd_soothe", "One dry");
        h.assertValueEqual(JourneyLines.afterTreant(true, Wood.WET), "treant.ruijerd_soothe_wet", "One wet");
        h.assertValueEqual(JourneyLines.afterTreant(true, Wood.NONE), "treant.ruijerd_soothe_no_wood", "One empty");
        h.assertValueEqual(JourneyLines.afterTreant(false, Wood.DRY), "treant.clear_ruijerd", "Party dry");
        h.assertValueEqual(JourneyLines.afterTreant(false, Wood.WET), "treant.clear_ruijerd_wet", "Party wet");
        h.assertValueEqual(JourneyLines.afterTreant(false, Wood.NONE), "treant.clear_ruijerd_no_wood", "Party empty");
        h.succeed();
    }

    private record Fixture(GameTestHelper h, CampLessonProbe p, RoaActor anchor) {
        NpcDialoguePayload expect(String speaker, String... pages) {
            var turn = p.lastTurn();
            h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && turn.npcId() == anchor.getId()
                    && turn.npcUuid().equals(anchor.getUUID()) && turn.speaker().equals(name(speaker))
                    && turn.pages().equals(Arrays.stream(pages).map(JourneyLinesGameTests::text).toList()),
                    "Named turn did not retain its physical anchor: " + speaker);
            return turn;
        }

        void next() { click(Component.translatable("dialogue.jobless_reincarnation.roa_event.next")); }
        void select(String key) { click(text(key)); }

        private void click(Component label) {
            var turn = p.lastTurn();
            h.assertValueEqual(turn.choices(), List.of(label), "Exactly one matching confirmation");
            p.answer(turn, 0);
        }
    }

    private static Component text(String key) { return Component.translatable(PREFIX + key); }
    private static Component name(String id) { return Component.translatable("entity.jobless_reincarnation." + id); }

    private static void run(GameTestHelper h, Consumer<Fixture> check) {
        var at = h.absolutePos(new BlockPos(5, 4, 5)).getBottomCenter();
        try (var p = new CampLessonProbe(h.getLevel(), at)) {
            var actor = CampLessonProbe.companion(h.getLevel(), at.add(0, 0, -2));
            try {
                check.accept(new Fixture(h, p, actor));
            } finally {
                if (!actor.isRemoved()) actor.discard();
            }
        }
        h.succeed();
    }

    private JourneyLinesGameTests() {}
}
