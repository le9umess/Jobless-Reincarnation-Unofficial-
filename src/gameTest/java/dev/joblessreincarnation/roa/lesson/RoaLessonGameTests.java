package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.magic.MagicKnowledge;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The empty GameTest level has no generated city. Supply local feet and apply the same personal
 * progress transition as the city, keeping the live actors, choice packets, timers and combat events. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaLessonGameTests {
    private static final String PREFIX = "dialogue.jobless_reincarnation.roa.lesson.";

    private static class Pupil extends ServerPlayer {
        final List<NpcDialoguePayload> messages = new ArrayList<>();
        int credits;

        Pupil(ServerLevel world, String name) {
            super(world.getServer(), world, new GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            UUID trip = UUID.randomUUID();
            var escort = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(trip, RoaProgress.Line.ESCORT));
            setData(ModAttachments.ROA, escort.readLetter(trip).keepLetter().arrive(trip).admit().challenge().showMagic().appoint());
        }

        void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload turn)
                messages.add(turn);
        }

        void choose(int option) {
            var menu = messages.getLast();
            NpcDialogues.answer(this, new NpcDialogueChoicePayload(menu.sessionId(), menu.revision(), option));
        }

        boolean saw(String key) {
            return messages.stream().anyMatch(m -> DialogueChannelChecks.hasPage(m, PREFIX + key));
        }

        boolean credit(int bit) {
            var old = RoaStory.read(this);
            var next = old.finish(bit);
            if (next == old) return false;
            credits++;
            setData(ModAttachments.ROA, next);
            return true;
        }
    }

    private static final class Fixture {
        final GameTestHelper h;
        final ServerLevel world;
        final Pupil owner, guest;
        final RoaActor eris, teacher;
        final BlockPos origin;

        Fixture(GameTestHelper h, LessonRoom room) {
            this.h = h;
            world = h.getLevel();
            owner = new Pupil(world, "TutorOwner");
            guest = new Pupil(world, "TutorGuest");
            BlockPos centre = h.absolutePos(new BlockPos(5, 2, 4));
            origin = centre.subtract(room == LessonRoom.STUDY ? new BlockPos(62, 4, 56) : new BlockPos(94, 4, 54));
            for (var floor : BlockPos.betweenClosed(centre.offset(-4,-1,-3), centre.offset(4,-1,4)))
                world.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            eris = ModContent.ROA_ERIS.get().create(world);
            teacher = ModContent.ROA_GHISLAINE.get().create(world);
            for (var actor : List.of(eris, teacher)) {
                actor.moveTo(Vec3.atBottomCenterOf(room.mark(origin, actor.isEris())));
                actor.setOnGround(true);
                h.assertTrue(world.addFreshEntity(actor), "Both permanent actors joined the level");
            }
            owner.moveTo(eris.position().add(0, 0, 2));
            guest.moveTo(eris.position().add(1, 0, 2));
            for (var p : List.of(owner, guest)) {
                p.setOnGround(true);
                world.addNewPlayer(p);
            }
        }

        void begin(Pupil player, int bit) {
            RoaLessons.start(player, eris, origin, bit, player::credit);
        }

        void expectPractice(RoaActor holder, int from, int until) {
            h.onEachTick(() -> {
                long tick = h.getTick();
                if (tick < from || tick >= until) return;
                h.assertTrue(teacher.demonstrating() == (holder == teacher) && eris.demonstrating() == (holder == eris),
                        "Wrong practice sword at tick " + tick + ": teacher=" + teacher.demonstrating()
                                + " eris=" + eris.demonstrating());
            });
        }

        void expectReleased() {
            h.assertTrue(!teacher.demonstrating() && !eris.demonstrating() && !busy(teacher) && !busy(eris),
                    "Both actors put away their practice swords as the lesson ends");
        }

        void done() {
            owner.discard();
            guest.discard();
            eris.discard();
            teacher.discard();
            h.succeed();
        }
    }

    @GameTest(template="empty", batch="roa_reading", timeoutTicks=230)
    public static void twoPupilsAnswerButOnlyTheTutorGetsCredit(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.STUDY);
        f.begin(f.owner, READING);
        f.begin(f.guest, ARITHMETIC);
        h.assertTrue(f.owner.saw("read_question") && f.guest.saw("busy") && busy(f.teacher), "A class reserves the pair");
        f.owner.choose(1);
        h.assertTrue(f.owner.saw("read_again") && f.owner.credits == 0, "A wrong answer can be corrected");
        f.owner.choose(0);
        f.owner.choose(0);
        h.runAfterDelay(52, () -> h.assertTrue(f.owner.saw("read_eris") && f.owner.saw("read_ghislaine")
                && f.owner.credits == 0 && !f.guest.saw("read_eris"), "Private responses precede credit"));
        h.runAfterDelay(84, () -> {
            h.assertTrue(RoaStory.lessons(f.owner) == READING && !busy(f.eris), "Reading finished and released both actors");
            f.begin(f.guest, ARITHMETIC);
            f.guest.choose(1);
        });
        h.runAfterDelay(172, () -> {
            h.assertTrue(RoaStory.lessons(f.owner) == READING && RoaStory.lessons(f.guest) == ARITHMETIC
                    && f.guest.saw("count_eris") && f.guest.saw("count_ghislaine"), "Different players keep their own pages");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_magic", timeoutTicks=140)
    public static void onlyTheAcceptedTutorCanDemonstrate(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.STUDY);
        f.begin(f.owner, MAGIC);
        h.assertTrue(f.owner.saw("learn_magic") && !busy(f.eris), "No spell is not a funded demonstration");
        for (var p : List.of(f.owner, f.guest)) {
            var knowledge = new MagicKnowledge();
            knowledge.learn(SpellCatalog.WATER_BOLT.id());
            p.setData(ModAttachments.KNOWLEDGE, knowledge);
        }
        f.begin(f.owner, MAGIC);
        cast(f.guest, SpellCatalog.WATER_BOLT);
        cast(f.owner, SpellCatalog.FIRE_BALL);
        h.runAfterDelay(8, () -> {
            h.assertFalse(f.owner.saw("magic_eris"), "An unrelated or unknown spell cannot trigger the attempt");
            cast(f.owner, SpellCatalog.WATER_BOLT);
            cast(f.owner, SpellCatalog.WATER_BOLT);
        });
        h.runAfterDelay(94, () -> {
            h.assertTrue(f.owner.credits == 1 && RoaStory.lessons(f.owner) == MAGIC && f.guest.credits == 0
                    && f.owner.saw("magic_eris") && f.owner.saw("magic_ghislaine"), "The first accepted release counts once");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_step", timeoutTicks=100)
    public static void footworkNeedsThePracticeSwordAndASideStep(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.moveTo(f.teacher.position().add(0, 0, 2));
        f.owner.setYRot(180);
        f.owner.setXRot(0);
        RoaLessons.start(f.owner, f.teacher, f.origin, FOOTWORK, f.owner::credit);
        h.runAfterDelay(5, () -> {
            h.assertTrue(f.owner.saw("equip") && f.owner.credits == 0, "An empty hand cannot finish sword training");
            f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        });
        // Wait past the original 30-tick pose before giving the qualifying input.
        f.expectPractice(f.teacher, 8, 50);
        h.runAfterDelay(50, () -> {
            f.owner.setShiftKeyDown(true);
            f.owner.moveTo(f.teacher.position().add(1.2, 0, 2));
            f.owner.setOnGround(true);
        });
        h.runAfterDelay(51, () -> {
            f.expectReleased();
            h.assertTrue(RoaStory.lessons(f.owner) == FOOTWORK && !Lesson.knowsArmStrike(f.owner),
                    "Only a private footwork receipt, no implicit skill");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_spar", timeoutTicks=120)
    public static void twoRealContactsAndARetreatAreNonLethal(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.guest.moveTo(f.eris.position().add(2,0,2));
        float before = f.eris.getHealth();
        f.begin(f.owner, SPARRING);
        // Check the ready stance, first contact, retreat and second invitation on consecutive ticks.
        f.expectPractice(f.eris, 4, 67);
        h.runAfterDelay(46, () -> {
            f.owner.setOnGround(true);
            for (int i = 0; i < 25; i++) f.owner.doTick();
            f.owner.attack(f.eris);
            h.assertTrue(f.eris.swinging && f.eris.swingingArm == InteractionHand.MAIN_HAND
                    && f.eris.demonstrating() && !f.teacher.demonstrating(), "First contact starts Eris's main-hand swing");
            f.owner.attack(f.eris);
            h.assertTrue(f.owner.saw("evade") && f.owner.credits == 0, "A second tap without evading cannot finish");
            f.owner.moveTo(f.eris.position().add(0,0,3.2));
            f.owner.setOnGround(true);
        });
        h.runAfterDelay(49, () -> h.assertTrue(f.eris.swinging && f.eris.swingTime > 0
                && f.eris.swingTime < f.eris.getCurrentSwingDuration(), "Swing advances on native actor ticks: " + f.eris.swingTime));
        h.runAfterDelay(65, () -> h.assertTrue(!f.eris.swinging && f.eris.swingTime == 0 && f.eris.demonstrating(),
                "The swing ends while Eris still holds her practice sword"));
        h.runAfterDelay(67, () -> {
            h.assertTrue(f.owner.saw("again"), "Eris invites the second contact after the retreat");
            f.owner.moveTo(f.eris.position().add(0,0,2));
            for (int i = 0; i < 25; i++) f.owner.doTick();
            f.owner.setOnGround(true);
            f.owner.attack(f.eris);
            f.expectReleased();
            h.assertTrue(RoaStory.lessons(f.owner) == SPARRING && f.eris.getHealth() == before && !busy(f.teacher),
                    "Only the second recovered contact awards sparring and neither actor takes damage");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_court_exit", timeoutTicks=60)
    public static void walkingOutOfPracticeImmediatelyPutsAwayBothSwords(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.begin(f.owner, SPARRING);
        h.runAfterDelay(8, () -> {
            h.assertTrue(f.owner.saw("touch") && f.eris.demonstrating() && !f.teacher.demonstrating(), "Sparring started");
            f.owner.moveTo(f.eris.position().add(0, 0, 9));
        });
        h.runAfterDelay(9, () -> {
            f.expectReleased();
            h.assertTrue(f.owner.saw("interrupted") && f.owner.credits == 0 && RoaStory.lessons(f.owner) == 0,
                    "Walking out before contact ends practice without a receipt");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_abort", timeoutTicks=60)
    public static void leavingClassInvalidatesTheOldChoice(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.STUDY);
        f.begin(f.owner, READING);
        var old = f.owner.messages.getLast();
        f.owner.moveTo(f.eris.position().add(0, 0, 12));
        h.runAfterDelay(4, () -> {
            NpcDialogues.answer(f.owner, new NpcDialogueChoicePayload(old.sessionId(), old.revision(), 0));
            h.assertTrue(!busy(f.eris) && f.owner.credits == 0, "An expired choice cannot award a page");
            f.begin(f.guest, READING);
            h.assertTrue(f.guest.saw("read_question"), "A different reader can take the vacant lesson");
            f.guest.choose(2);
            h.assertFalse(busy(f.teacher), "Explicit stop releases the class immediately");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_receipts", timeoutTicks=125)
    public static void appointmentAndReviewKeepPersonalCourseBits(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.STUDY);
        var hired = RoaStory.read(f.owner);
        f.owner.setData(ModAttachments.ROA, RoaProgress.EMPTY.visit());
        f.begin(f.owner, READING);
        h.assertTrue(!busy(f.eris) && f.owner.messages.isEmpty(), "A visit cannot authorize teaching");
        f.owner.setData(ModAttachments.ROA, hired.finish(READING).finish(SPARRING));
        f.begin(f.owner, READING);
        f.owner.choose(0);
        h.runAfterDelay(88, () -> {
            h.assertTrue(f.owner.saw("reviewed") && f.owner.credits == 0
                    && RoaStory.lessons(f.owner) == (READING | SPARRING) && RoaStory.lessons(f.guest) == 0,
                    "A review preserves the earlier class and yard receipts without granting a second completion");
            f.done();
        });
    }

    @GameTest(template="empty", batch="roa_room", timeoutTicks=40)
    public static void aBlockedMarkNeverMovesANpcIntoAnotherPlayer(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        var mark = LessonRoom.COURT.mark(f.origin, true);
        f.eris.moveTo(Vec3.atBottomCenterOf(mark.east(2)));
        Vec3 start = f.eris.position();
        f.guest.moveTo(Vec3.atBottomCenterOf(mark));
        var route = new LessonWalk(f.eris, f.origin, LessonRoom.COURT, 0);
        route.tick(f.world, 0);
        h.assertTrue(route.tick(f.world, 120) == LessonWalk.Result.OCCUPIED && start.equals(f.eris.position()),
                "An occupied landing cannot be used to recover a delayed walk");
        f.guest.moveTo(Vec3.atBottomCenterOf(mark.south(3)));
        f.world.setBlock(mark.above(), Blocks.GLASS.defaultBlockState(), 2);
        h.assertTrue(route.tick(f.world, 140) == LessonWalk.Result.OCCUPIED && start.equals(f.eris.position()),
                "Head clearance is checked after the bystander leaves");
        f.world.removeBlock(mark.above(), false);
        h.assertTrue(route.tick(f.world, 160) == LessonWalk.Result.RECOVERED
                && f.eris.position().equals(Vec3.atBottomCenterOf(mark)), "The original can recover once the whole mark clears");
        h.assertTrue(f.owner.credits == 0 && f.guest.credits == 0, "Arriving alone never completes a lesson");
        f.done();
    }

    @GameTest(template="empty", batch="roa_lesson_turns")
    public static void classroomAndYardUseSeparateReversibleTurns(GameTestHelper h) {
        BlockPos origin = new BlockPos(177, 72, -651);
        Vec3 corner = Vec3.atBottomCenterOf(origin.offset(64, 4, 64));
        // Observed stopping positions in yard-1 before either actor reached the old first turn.
        h.assertTrue(LessonWalk.reachedTurn(new Vec3(241.238, 76, -587.748), corner)
                && LessonWalk.reachedTurn(new Vec3(241.258, 76, -587.715), corner),
                "Both native stops at the classroom exit must advance to the outdoor leg");
        h.assertFalse(LessonWalk.reachedTurn(corner.add(0, 1, 0), corner)
                || LessonWalk.reachedTurn(corner.add(0, 0, -1.6), corner),
                "A different floor or a distant stop cannot consume the turn");
        var eris = LessonWalk.turns(origin, LessonRoom.COURT, true);
        var teacher = LessonWalk.turns(origin, LessonRoom.COURT, false);
        h.assertTrue(eris.contains(origin.offset(81, 4, 65)) && teacher.contains(origin.offset(81, 4, 64))
                && eris.stream().noneMatch(teacher::contains), "Each actor has a separate outdoor lane");
        for (boolean isEris : List.of(true, false)) {
            var outward = isEris ? eris : teacher;
            h.assertValueEqual(LessonWalk.turns(origin, LessonRoom.STUDY, isEris), outward.reversed(),
                    "Return through the same two entrances in reverse order");
            h.assertTrue(outward.contains(origin.offset(isEris ? 102 : 100, 4, 64))
                    && !outward.contains(origin.offset(100, 4, 65)) && !outward.contains(origin.offset(102, 4, 65)),
                    "Pass the courtyard door on the paved side of the smithing table and chest");
        }
        h.succeed();
    }

    private RoaLessonGameTests() {}
}
