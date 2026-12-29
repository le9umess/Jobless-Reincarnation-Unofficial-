package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.IcicleCourse;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Introduction;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Same-tick in-memory dialogue packets only. No chapter, village ledger or reward is written. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdLinesGameTests {
    private static final String PREFIX = "dialogue.jobless_reincarnation.migurd.";
    private static final Runnable NEVER = () -> { throw new AssertionError("Unexpected Migurd callback"); };

    @GameTest(template = "empty", batch = "migurdLines")
    public static void gateInterventionAndVouchRequireSeparatePersonalAnswers(GameTestHelper h) {
        run(h, f -> {
            var calls = new ArrayList<String>();
            h.assertTrue(MigurdLines.halt(f.p, f.actor, () -> true, () -> calls.add("pause")), "Gate opens");
            var halt = f.turn("rowin_migurdia", "gate.rowin_halt");
            f.next();
            f.turn("ruijerd_superdia", "gate.ruijerd_defend");
            h.assertTrue(calls.isEmpty(), "Defence does not call the chief");
            f.choose("gate.choice.call_chief");
            f.p.answer(halt, 0);
            h.assertTrue(calls.equals(List.of("pause")) && !NpcDialogues.reading(f.p), "Only one silent pause");
            h.assertTrue(MigurdLines.ask(f.p, f.actor, () -> true, a -> calls.add(a.name())), "Chief asks");
            var q = f.turn("rokus_migurdia", "gate.rokus_ask");
            h.assertTrue(q.choices().size() == 1, "No personal evidence, no teacher choices");
            f.choose("gate.choice.ruijerd_vouch");
            f.turn("ruijerd_superdia", "gate.branch_c.ruijerd_vouch");
            f.next();
            f.turn("rokus_migurdia", "gate.branch_c.rokus_allow");
            h.assertTrue(calls.size() == 1, "The chief has not been acknowledged");
            f.next();
            h.assertTrue(calls.equals(List.of("pause", "GUARANTOR")), "Admission only after the last answer");
        });
    }

    @GameTest(template = "empty", batch = "migurdLines")
    public static void visitorsDoNotShareRepliesAndNameBranchRechecksEvidence(GameTestHelper h) {
        run(h, f -> {
            f.taught(true);
            var answers = new ArrayList<Introduction>();
            try (var b = new CampLessonProbe(h.getLevel(), f.p.position().add(1, 0, 0))) {
                h.assertTrue(MigurdLines.ask(f.p, f.actor, () -> true, answers::add), "Student's menu");
                h.assertTrue(MigurdLines.ask(b, f.actor, () -> true, a -> NEVER.run()), "Other visitor's menu");
                var q = f.turn("rokus_migurdia", "gate.rokus_ask");
                h.assertTrue(q.choices().size() == 2 && b.lastTurn().choices().size() == 1, "Personal choices");
                b.answer(q, 0);
                h.assertTrue(NpcDialogues.reading(b) && answers.isEmpty(), "Foreign answer is inert");
                f.choose("gate.choice.name_roxy");
                f.turn("rowin_migurdia", "gate.branch_b.rowin_shock");
                f.choose("gate.kin.choice.tell_buena");
                f.turn("rowin_migurdia", "gate.kin.rowin_relief");
                f.next();
                f.turn("rokus_migurdia", "gate.kin.rokus_welcome");
                f.taught(false);
                f.next();
                h.assertTrue(answers.isEmpty() && NpcDialogues.reading(b), "Eligibility expired before confirmation");
                f.taught(true);
                h.assertTrue(MigurdLines.ask(f.p, f.actor, () -> true, answers::add), "Retry");
                f.choose("gate.choice.name_roxy");
                f.choose("gate.kin.choice.tell_buena");
                f.next();
                f.next();
                h.assertTrue(answers.equals(List.of(Introduction.TEACHER)), "One live report");
            }
            var keys = List.of(Introduction.AMULET, Introduction.TEACHER, Introduction.GUARANTOR)
                    .stream().map(a -> MigurdLines.label(a, false)).toList();
            h.assertValueEqual(keys, List.of("gate.choice.show_amulet", "gate.choice.name_roxy",
                    "gate.choice.ruijerd_vouch"), "Three graduate choices retain their original order");
        });
    }

    @GameTest(template = "empty", batch = "migurdLines")
    public static void hearthPromiseIsNotSleepAndDoesNotReplayOnReturn(GameTestHelper h) {
        run(h, f -> {
            var actions = new ArrayList<String>();
            h.assertTrue(MigurdLines.hearth(f.p, f.actor, () -> true, NEVER, () -> actions.add("walk")), "Hearth");
            f.turn("rokus_migurdia", "hearth.rokus_plan");
            f.next();
            f.turn("ruijerd_superdia", "hearth.ruijerd_town_limit");
            f.next();
            f.turn("rokus_migurdia", "hearth.rokus_purpose");
            f.next();
            var past = f.turn("ruijerd_superdia", "hearth.ruijerd_past_1");
            h.assertTrue(past.pages().equals(List.of(text("hearth.ruijerd_past_1"),
                    text("hearth.ruijerd_past_2"), text("hearth.ruijerd_past_3"))), "One speaker, three pages");
            f.choose("hearth.choice.promise_help");
            f.turn("ruijerd_superdia", "hearth.ruijerd_accept");
            f.next();
            f.turn("eris_boreas", "hearth.eris_nod");
            f.next();
            var offer = f.turn("rokus_migurdia", "hearth.rokus_rest_offer");
            h.assertTrue(actions.isEmpty() && offer.choices().size() == 2, "Promise alone never starts the meal");
            f.choose("hearth.choice.walk_around");
            h.assertTrue(MigurdLines.rest(f.p, f.actor, () -> true, () -> actions.add("sleep"), NEVER), "Resume");
            f.p.answer(offer, 0);
            f.turn("rokus_migurdia", "hearth.rokus_rest_offer");
            f.choose("hearth.choice.eat_and_sleep");
            h.assertTrue(actions.equals(List.of("walk", "sleep")), "A stale reply never confirms the next offer");
        });
    }

    @GameTest(template = "empty", batch = "migurdLines")
    public static void farewellVariantsAndLaterRecognitionHaveIndependentCallbacks(GameTestHelper h) {
        run(h, f -> {
            var actions = new ArrayList<String>();
            for (boolean kin : List.of(false, true)) {
                h.assertTrue(MigurdLines.farewell(f.p, f.actor, () -> true, kin,
                        () -> actions.add("take"), () -> actions.add("later")), "Farewell");
                String branch = kin ? "farewell.kin." : "farewell.vouch.";
                f.turn("rowin_migurdia", branch + "rowin_call");
                f.next();
                f.turn("rokari_migurdia", branch + "rokari_greet");
                f.next();
                f.turn("rowin_migurdia", branch + "rowin_gift");
                if (kin) {
                    f.next();
                    f.turn("rokari_migurdia", "farewell.kin.rokari_bye");
                }
                f.choose(kin ? "farewell.choice.accept_blade" : "farewell.choice.claim_later");
            }
            h.assertTrue(MigurdLines.reclaim(f.p, f.actor, () -> true, () -> actions.add("reclaim")), "Reclaim prompt");
            f.choose("farewell.choice.reclaim_blade");
            h.assertFalse(MigurdLines.revisit(f.p, f.actor, () -> true, a -> NEVER.run(), NEVER), "No student evidence");
            f.taught(true);
            h.assertTrue(MigurdLines.revisit(f.p, f.actor, () -> true, a -> NEVER.run(),
                    () -> actions.add("skip")), "Optional topic");
            f.choose("revisit.choice.not_now");
            h.assertTrue(MigurdLines.revisit(f.p, f.actor, () -> true, a -> actions.add(a.name()), NEVER), "Retry topic");
            f.choose("revisit.choice.about_teacher");
            f.turn("rowin_migurdia", "revisit.rowin_ask");
            f.choose("revisit.choice.name_roxy");
            var reply = f.p.lastTurn();
            h.assertTrue(reply.speaker().equals(f.p.getDisplayName()) && reply.pages().equals(List.of(text("revisit.reply_name"))),
                    "The short answer belongs to this player, not Rowin");
            f.next();
            f.turn("rowin_migurdia", "revisit.rowin_response");
            f.next();
            f.turn("rokari_migurdia", "revisit.rokari_response");
            f.next();
            h.assertTrue(actions.equals(List.of("later", "take", "reclaim", "skip", "TEACHER")),
                    "Revisit has no blade callback");
        });
    }

    @GameTest(template = "empty", batch = "migurdLines")
    public static void staleGuardLostReachAndLostAnchorCloseWithoutAction(GameTestHelper h) {
        run(h, f -> {
            boolean[] live = {true};
            h.assertTrue(MigurdLines.halt(f.p, f.actor, () -> live[0], NEVER), "Live scene");
            h.assertFalse(MigurdLines.rest(f.p, f.actor, () -> true, NEVER, NEVER), "Never take over an active reader");
            live[0] = false;
            f.next();
            h.assertFalse(NpcDialogues.reading(f.p), "Lease expired");
            h.assertTrue(MigurdLines.reclaim(f.p, f.actor, () -> true, NEVER), "Reopen");
            var start = f.p.position();
            f.p.stand(start.add(9, 0, 0), 180);
            f.choose("farewell.choice.reclaim_blade");
            h.assertFalse(NpcDialogues.reading(f.p), "Out of reach");
            f.p.stand(start, 180);
            h.assertTrue(MigurdLines.reclaim(f.p, f.actor, () -> true, NEVER), "Try again");
            f.p.answer(f.p.lastTurn(), NpcDialogueChoicePayload.CLOSE);
            h.assertFalse(NpcDialogues.reading(f.p), "Closing does not pick an answer");
            h.assertTrue(MigurdLines.reclaim(f.p, f.actor, () -> true, NEVER), "One last prompt");
            f.actor.discard();
            f.choose("farewell.choice.reclaim_blade");
            h.assertFalse(NpcDialogues.reading(f.p), "Missing speaker");
        });
    }

    private record Fixture(GameTestHelper h, CampLessonProbe p, RoaActor actor) {
        NpcDialoguePayload turn(String speaker, String key) {
            var turn = p.lastTurn();
            h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && turn.npcId() == actor.getId()
                    && turn.npcUuid().equals(actor.getUUID()) && turn.speaker().equals(
                    Component.translatable("entity.jobless_reincarnation." + speaker))
                    && turn.pages().getFirst().equals(text(key)), "Named turn at original anchor: " + key);
            return turn;
        }

        void taught(boolean yes) {
            p.setData(ModAttachments.ICICLE_COURSE, yes ? new IcicleCourse(1, 0) : IcicleCourse.NEW);
        }

        void next() {
            var turn = p.lastTurn();
            h.assertTrue(turn.choices().equals(List.of(Component.translatable("dialogue.jobless_reincarnation.roa_event.next"))),
                    "Exactly one continue button");
            p.answer(turn, 0);
        }

        void choose(String key) {
            var turn = p.lastTurn();
            int i = turn.choices().indexOf(text(key));
            h.assertTrue(i >= 0, "Missing choice " + key);
            p.answer(turn, i);
        }
    }

    private static Component text(String key) { return Component.translatable(PREFIX + key); }

    private static void run(GameTestHelper h, Consumer<Fixture> check) {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(5, 4, 5)).getBottomCenter();
        try (var p = new CampLessonProbe(level, at)) {
            var actor = CampLessonProbe.companion(level, at.add(0, 0, -2));
            try {
                check.accept(new Fixture(h, p, actor));
            } finally {
                if (!actor.isRemoved()) actor.discard();
            }
        }
        h.succeed();
    }

    private MigurdLinesGameTests() {}
}
