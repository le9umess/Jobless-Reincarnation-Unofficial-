package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.BossBarPayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RemoveBossBarPayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.CampLessonProbe;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.RoaStudy;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercises the post-selection entry. Only the real-world reservation and persistent sink
 * are replaced by an in-memory Seat and the same personal receipt transitions. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampMakeupLessonGameTests {
    private static RoaProgress hired(int courses) {
        return new RoaProgress(RoaProgress.Stage.TUTOR, true, false, courses, Optional.empty(), Optional.empty(), 0);
    }

    private static final class Camp {
        final GameTestHelper h;
        final BlockPos centre;
        final Vec3 start;
        final CampLessonProbe owner, guest;
        final RoaActor actor;
        boolean held;
        int releases, payments, attempts;

        Camp(GameTestHelper h, int basics) {
            this.h = h;
            var world = h.getLevel();
            centre = h.absolutePos(new BlockPos(4, 2, 3));
            for (var floor : BlockPos.betweenClosed(centre.offset(-3,-1,-2), centre.offset(4,-1,5)))
                world.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            actor = CampLessonProbe.companion(world, Vec3.atBottomCenterOf(centre.offset(2, 0, 3)));
            start = actor.position().add(0, 0, 2);
            owner = new CampLessonProbe(world, start);
            guest = new CampLessonProbe(world, Vec3.atBottomCenterOf(centre.offset(-2, 0, 0)));
            owner.setData(ModAttachments.ROA, hired(basics));
            owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.align());
            h.assertTrue(actor.olderEris() && !actor.inCoach(), "One travelling companion");
        }

        void begin(int bit, boolean higher) {
            var history = RoaStory.read(owner);
            var study = RoaStudy.read(owner);
            var diary = new CampStudy(owner);
            held = true;
            var seat = new CampStudy.Seat(diary, centre,
                    () -> held && history.equals(RoaStory.read(owner)) && study.equals(RoaStudy.read(owner)),
                    () -> { releases++; held = false; });
            startCamp(owner, actor, seat, bit, higher, earned -> {
                attempts++;
                h.assertTrue(held && earned == bit && history.equals(RoaStory.read(owner))
                        && study.equals(RoaStudy.read(owner)), "Only the selected course and original snapshot");
                if (higher) {
                    var next = study.study(history, earned);
                    if (next == study) return false;
                    owner.setData(ModAttachments.ROA_STUDY, next);
                } else {
                    var next = history.finish(earned);
                    if (next == history) return false;
                    owner.setData(ModAttachments.ROA, next);
                }
                payments++;
                return true;
            });
        }

        void equip() {
            owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        }

        void check(int basic, int advanced, int earned, int released) {
            var study = RoaStudy.read(owner);
            h.assertTrue(attempts == earned && payments == earned && releases == released
                    && !held && !busy(actor) && !actor.demonstrating(), "One release per seat, no duplicate award");
            h.assertTrue(RoaStory.read(owner).equals(hired(basic)) && study.advancedCourses() == advanced
                    && study.checkpoint() == RoaStudy.Checkpoint.TWO_YEARS && study.missedAt() == RoaStudy.Checkpoint.NONE
                    && !study.givenEris() && !study.givenGhislaine() && !study.claimed(),
                    "Keep only earned course bits, no birthday, gift or omen");
            var registries = owner.registryAccess();
            var saved = RoaStudy.SERIALIZER.write(study, registries);
            h.assertValueEqual(RoaStudy.SERIALIZER.read(owner, saved, registries), study, "Personal study round trip");
            h.assertTrue(owner.received(RoaWaypointPayload.class).isEmpty() && !owner.saw("court.demo")
                    && !owner.saw("court.follow"), "No route back to the estate or absent referee");
            h.assertTrue(RoaStory.read(guest).courses() == 0 && RoaStudy.read(guest).advancedCourses() == 0
                    && guest.received(BossBarPayload.class).isEmpty() && guest.received(RemoveBossBarPayload.class).isEmpty()
                    && guest.received(NpcDialoguePayload.class).isEmpty(), "Guest gets neither lesson nor receipt");
        }

        void done() {
            h.assertTrue(!NpcDialogues.reading(owner), "No personal lesson left open");
            owner.close();
            guest.close();
            actor.discard();
            h.succeed();
        }
    }

    @GameTest(template = "empty")
    public static void campNeedsARealTutorAndMissingIndividualCredit(GameTestHelper h) {
        var study = RoaStudy.EMPTY.align();
        h.assertTrue(!missingAtCamp(RoaProgress.EMPTY, study), "Late arrival does not grant employment");
        var history = hired(0);
        for (int bit : List.of(READING, ARITHMETIC, MAGIC, FOOTWORK, SPARRING)) {
            int before = CampStudy.missing(history, study);
            h.assertTrue((before & bit) != 0 && study.study(history, bit) == study,
                    "An unearned prerequisite cannot be bypassed");
            history = history.finish(bit);
            h.assertTrue(history.finish(bit) == history && CampStudy.missing(history, study) == before,
                    "Basic course unlocks but does not award the advanced course");
            study = study.study(history, bit);
            h.assertTrue(study.study(history, bit) == study && CampStudy.missing(history, study) == (before & ~bit),
                    "Only this learner's completed subject leaves the menu");
        }
        h.assertTrue(!missingAtCamp(history, study) && !missingAtCamp(hired(0), study), "Complete or inconsistent record");
        var opaque = RoaStudy.SERIALIZER.read(h.getLevel(), StringTag.valueOf("future"), h.getLevel().registryAccess());
        h.assertTrue(!missingAtCamp(history, opaque), "Unknown records fail closed");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "campStudy04Read", timeoutTicks = 225)
    public static void campReadingHasIndependentBasicAndAdvancedReceipts(GameTestHelper h) {
        var f = new Camp(h, 0);
        var p = f.owner;
        f.begin(READING, true);
        f.check(0, 0, 0, 1);
        f.begin(READING, false);
        var old = p.lastTurn();
        h.assertTrue(p.saw("camp.read_question") && old.npcId() == p.getId()
                && old.speaker().equals(CampStudy.DIARY), "Diary owns the basic question");
        f.guest.answer(old, 0);
        p.choose("horse");
        p.answer(old, 0);
        h.assertTrue(p.saw("read_again") && NpcDialogues.reading(p), "Wrong choice replaces the original turn");
        p.choose("retry");
        p.choose("book");
        h.runAfterDelay(45, () -> h.assertTrue(busy(f.actor) && f.attempts == 0
                && p.saw("read_eris") && !p.saw("read_ghislaine"), "Wait for the actual reply"));
        h.runAfterDelay(85, () -> {
            f.check(READING, 0, 1, 2);
            f.begin(READING, false);
            f.check(READING, 0, 1, 3);
            f.begin(READING, true);
            h.assertTrue(p.saw("camp.adv_reading.start") && p.saw("adv_reading.question")
                    && p.lastTurn().choices().size() == 4, "Diary keeps all four advanced choices");
            p.answer(old, 0);
            p.choose("adv_reading.opt_price");
            p.choose("retry");
            p.choose("adv_reading.opt_unit");
        });
        h.runAfterDelay(175, () -> {
            f.check(READING, READING, 2, 4);
            h.assertTrue(p.saw("camp.adv_reading.done"), "Completion comes from the real feedback stage");
            f.begin(READING, true);
            f.check(READING, READING, 2, 5);
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "campStudy04Turn", timeoutTicks = 60)
    public static void replacingOrClosingTheDiaryCannotAwardOrDismissAnotherTurn(GameTestHelper h) {
        var f = new Camp(h, 0);
        var p = f.owner;
        f.begin(ARITHMETIC, false);
        var stale = p.lastTurn();
        p.answer(stale, NpcDialogueChoicePayload.CLOSE);
        var other = NpcDialogues.personal(p, Component.literal("Other"), Component.literal("Unrelated"),
                new NpcDialogues.Option(Component.literal("Leave"), () -> {}));
        h.assertTrue(other != null && other.open(), "Independent diary session established");
        p.answer(stale, 1);
        h.runAfterDelay(4, () -> {
            f.check(0, 0, 0, 1);
            h.assertTrue(other.open(), "Lost lesson releases only its own session");
            f.begin(READING, false);
            f.check(0, 0, 0, 2);
            h.assertTrue(other.open(), "Refused personal turn does not steal focus");
            other.dismiss();
            f.begin(ARITHMETIC, false);
            var pending = p.lastTurn();
            f.held = false;
            h.runAfterDelay(4, () -> {
                f.check(0, 0, 0, 3);
                p.answer(pending, 1);
                h.assertTrue(!NpcDialogues.reading(p) && f.attempts == 0, "Lost reservation closes its question");
                f.done();
            });
        });
    }

    @GameTest(template = "empty", batch = "campStudy04Refused", timeoutTicks = 220)
    public static void refusedArithmeticReceiptReleasesSeatAndAllowsOneRetry(GameTestHelper h) {
        var f = new Camp(h, ARITHMETIC);
        var p = f.owner;
        int[] declined = {0};
        f.held = true;
        var seat = new CampStudy.Seat(new CampStudy(p), f.centre, () -> f.held,
                () -> { f.releases++; f.held = false; });
        startCamp(p, f.actor, seat, ARITHMETIC, true, bit -> {
            h.assertTrue(bit == ARITHMETIC, "Correct receipt requested");
            declined[0]++;
            return false;
        });
        var first = p.lastTurn();
        p.choose("adv_arithmetic.opt_borrow");
        h.runAfterDelay(85, () -> {
            h.assertTrue(declined[0] == 1 && !p.saw("adv_arithmetic.done")
                    && !NpcDialogues.reading(p), "A failed sink cannot advertise a completed course");
            f.check(ARITHMETIC, 0, 0, 1);
            f.begin(ARITHMETIC, true);
            p.answer(first, 0);
            h.assertTrue(NpcDialogues.reading(p), "Old answer cannot complete the next attempt");
            p.choose("adv_arithmetic.opt_borrow");
        });
        h.runAfterDelay(175, () -> {
            f.check(ARITHMETIC, ARITHMETIC, 1, 2);
            h.assertTrue(p.saw("adv_arithmetic.done") && declined[0] == 1, "Only the successful retry is acknowledged");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "campStudy04Magic", timeoutTicks = 280)
    public static void campMagicKeepsSecondQuestionAndNeedsARealAnswer(GameTestHelper h) {
        var f = new Camp(h, MAGIC);
        var p = f.owner;
        f.begin(MAGIC, true);
        p.choose("adv_magic.step1_opt_steady");
        h.runAfterDelay(85, () -> h.assertTrue(f.attempts == 0 && busy(f.actor)
                && !p.saw("camp.adv_magic.step2_question"), "No early credit during the demonstration"));
        h.runAfterDelay(135, () -> {
            h.assertTrue(p.saw("camp.adv_magic.step2_question") && p.lastTurn().npcId() == p.getId(),
                    "A second private question survives the demonstration");
            p.choose("camp.adv_magic.step2_opt_praise");
            h.assertTrue(p.saw("camp.adv_magic.step2_wrong") && f.attempts == 0, "Unsafe response needs a retry");
            p.choose("retry");
            p.choose("camp.adv_magic.step2_opt_stop");
        });
        h.runAfterDelay(225, () -> {
            f.check(MAGIC, MAGIC, 1, 1);
            h.assertTrue(p.saw("camp.adv_magic.curtain_safe") && p.saw("camp.adv_magic.done"),
                    "Finish only after Eris responds");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "campStudy04Steps", timeoutTicks = 200)
    public static void basicAndAdvancedStepsFaceTheOnlyCompanion(GameTestHelper h) {
        var f = new Camp(h, 0);
        var p = f.owner;
        f.equip();
        f.begin(FOOTWORK, false);
        h.runAfterDelay(14, () -> {
            h.assertTrue(p.saw("camp.step") && f.actor.demonstrating(), "Companion demonstrates without a referee");
            p.stand(f.start.add(1.25, 0, 0), 0);
            p.setShiftKeyDown(true);
        });
        h.runAfterDelay(20, () -> {
            h.assertTrue(f.attempts == 0 && p.hinted("camp.adv_footwork.settle"),
                    "Facing away cannot complete the basic step");
            p.setYRot(180);
        });
        h.runAfterDelay(26, () -> {
            f.check(FOOTWORK, 0, 1, 1);
            p.setShiftKeyDown(false);
            p.stand(f.start, 180);
            f.begin(FOOTWORK, true);
        });
        h.runAfterDelay(41, () -> {
            h.assertTrue(p.saw("adv_footwork.cue_first") && p.saw("camp.adv_footwork.start"),
                    "The advanced drill is independently offered");
            p.stand(f.start.add(1.25, 0, 0), 180);
        });
        h.runAfterDelay(55, () -> {
            h.assertTrue(p.saw("adv_footwork.cue_switch"), "Right step accepted on the companion axis");
            p.stand(f.start.add(-1.25, 0, 0), 0);
            p.setShiftKeyDown(true);
        });
        h.runAfterDelay(65, () -> {
            h.assertTrue(!p.saw("adv_footwork.eris") && f.attempts == 1 && busy(f.actor),
                    "A left step looking away is still incomplete");
            p.setYRot(180);
        });
        h.runAfterDelay(155, () -> {
            f.check(FOOTWORK, FOOTWORK, 2, 2);
            h.assertTrue(p.saw("adv_footwork.eris") && p.saw("camp.adv_footwork.done"),
                    "Facing the travelling companion completes the switch");
            f.done();
        });
    }

    private static void checkMeters(Camp f) {
        var views = f.owner.received(BossBarPayload.class);
        var ids = views.stream().map(BossBarPayload::id).collect(Collectors.toSet());
        var removed = f.owner.received(RemoveBossBarPayload.class).stream().map(RemoveBossBarPayload::id).toList();
        f.h.assertTrue(views.size() >= 2 && ids.size() == 2 && views.get(0).progress() == 1
                && views.get(1).progress() == 1 && views.stream().allMatch(v -> v.participant()
                && v.centre().equals(Vec3.atBottomCenterOf(f.centre)) && v.progress() >= .5F),
                "Two private practice meters use the actual camp centre");
        f.h.assertTrue(removed.size() == 2 && removed.stream().distinct().count() == 2 && ids.containsAll(removed),
                "Each original meter is withdrawn once");
    }

    @GameTest(template = "empty", batch = "campStudy04Bout", timeoutTicks = 440)
    public static void campSparringNeedsFiveScoredContactsAndFeedback(GameTestHelper h) {
        var f = new Camp(h, SPARRING);
        var p = f.owner;
        f.equip();
        p.getFoodData().setFoodLevel(14);
        var wooden = p.getMainHandItem().copy();
        float hp = f.actor.getHealth();
        f.begin(SPARRING, true);
        long[] accepted = {-1};
        h.onEachTick(() -> {
            if (accepted[0] < 0) {
                if (!p.saw("camp.adv_sparring.start")) return;
                var invitation = p.lastTurn();
                f.guest.answer(invitation, 0);
                h.assertTrue(p.received(BossBarPayload.class).isEmpty() && f.attempts == 0,
                        "No score for an invitation or an answer from another player");
                p.choose("adv_sparring.accept");
                p.answer(invitation, 1);
                accepted[0] = h.getTick();
                return;
            }
            long age = h.getTick() - accepted[0];
            if (age >= 18 && age % 9 == 0 && !p.saw("adv_sparring.close")) {
                for (int i = 0; i < 25; i++) p.doTick();
                p.setOnGround(true);
                p.attack(f.actor);
                int count = p.received(BossBarPayload.class).size();
                p.attack(f.actor);
                h.assertValueEqual(p.received(BossBarPayload.class).size(), count, "No second contact this tick");
            }
            if (f.payments == 0) return;
            f.check(SPARRING, SPARRING, 1, 1);
            checkMeters(f);
            var views = p.received(BossBarPayload.class);
            h.assertTrue(views.size() >= 12 && views.get(views.size() - 2).progress() == .5F,
                    "Learner actually brought the partner to half");
            h.assertTrue(f.actor.getHealth() == hp && p.getHealth() == p.getMaxHealth()
                    && ItemStack.matches(wooden, p.getMainHandItem()), "No damage, item award or sword wear");
            h.assertTrue(p.saw("adv_sparring.close") && p.saw("camp.adv_sparring.done")
                    && !p.saw("adv_sparring.ghislaine_win") && !p.saw("adv_sparring.ghislaine_loss"),
                    "One partner and a personal receipt without the absent referee");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "campStudy04Cancel", timeoutTicks = 90)
    public static void leavingCampWithdrawsBothMetersWithoutPayment(GameTestHelper h) {
        var f = new Camp(h, SPARRING);
        var p = f.owner;
        f.equip();
        f.begin(SPARRING, true);
        boolean[] accepted = {false};
        h.onEachTick(() -> {
            if (!accepted[0]) {
                if (!p.saw("camp.adv_sparring.start")) return;
                p.choose("adv_sparring.accept");
                accepted[0] = true;
                return;
            }
            if (p.received(BossBarPayload.class).isEmpty()) return;
            if (f.held) {
                // Still close to Eris, but outside the six-block camp square.
                p.stand(Vec3.atBottomCenterOf(f.centre).add(2, 0, 6.25), 180);
                return;
            }
            f.check(SPARRING, 0, 0, 1);
            checkMeters(f);
            f.done();
        });
    }

    private CampMakeupLessonGameTests() {}
}
