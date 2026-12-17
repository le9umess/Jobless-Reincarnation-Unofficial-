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
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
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
        final List<ClientboundSystemChatPacket> actions = new ArrayList<>();
        int credits;
        boolean promptedToSettle;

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
            if (packet instanceof ClientboundSystemChatPacket chat && chat.overlay()) {
                actions.add(chat);
                if (DialogueChannelChecks.contains(chat.content(), PREFIX + "adv_footwork.settle")) promptedToSettle = true;
            }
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

        NpcDialoguePayload line(String key) {
            return messages.stream().filter(m -> DialogueChannelChecks.hasPage(m, PREFIX + key)).findFirst().orElseThrow();
        }

        boolean shortCue(String key) {
            return !actions.isEmpty() && DialogueChannelChecks.contains(actions.getLast().content(), PREFIX + key + "_cue")
                    && DialogueChannelChecks.chatCount(actions, PREFIX + key) == 0;
        }

        boolean withdrawn(String key) {
            var cue = line(key);
            return messages.stream().anyMatch(m -> m.sessionId().equals(cue.sessionId())
                    && m.mode() == NpcDialoguePayload.Mode.CLOSE && m.npcId() == -1 && m.revision() > cue.revision());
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

        void expectPractice(RoaActor holder) {
            h.assertTrue(teacher.demonstrating() == (holder == teacher) && eris.demonstrating() == (holder == eris),
                    "Wrong practice sword at tick " + h.getTick() + ": teacher=" + teacher.demonstrating()
                            + " eris=" + eris.demonstrating());
        }

        void afterCue(String key, java.util.function.IntConsumer task) {
            long[] started={-1};
            h.onEachTick(() -> {
                if (started[0]<0) {
                    if (!owner.saw(key)) return;
                    h.assertTrue(owner.saw("court.demo") && owner.saw("court.follow") && owner.credits==0,
                            "The instructor and pupil both demonstrated before practice");
                    started[0]=h.getTick();
                }
                task.accept((int)(h.getTick()-started[0]));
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

    @GameTest(template="empty", batch="roa_step", timeoutTicks=410)
    public static void footworkNeedsThePracticeSwordAndASideStep(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.moveTo(f.teacher.position().add(0, 0, 2));
        f.owner.setYRot(180);
        f.owner.setXRot(0);
        RoaLessons.start(f.owner, f.teacher, f.origin, FOOTWORK, f.owner::credit);
        h.runAfterDelay(5, () -> {
            h.assertTrue(f.owner.saw("equip") && f.owner.credits == 0 && !f.owner.saw("court.demo"),
                    "An empty hand cannot begin the demonstration");
            f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        });
        f.afterCue("step", age -> {
            if (age<50) f.expectPractice(f.teacher);
            if (age==42) {
                f.owner.moveTo(f.teacher.position().add(1.2, 0, 2));
                f.owner.setOnGround(true);
            } else if (age==49) {
                h.assertTrue(f.owner.credits==0 && f.owner.promptedToSettle && f.owner.withdrawn("step")
                        && f.owner.withdrawn("equip"), "On the mark only the crouch instruction remains");
                f.owner.setShiftKeyDown(true);
            } else if (age==50) {
                f.expectReleased();
                h.assertTrue(f.owner.credits==1 && RoaStory.lessons(f.owner)==FOOTWORK && !Lesson.knowsArmStrike(f.owner),
                        "Only a private footwork receipt, no implicit skill");
                f.done();
            }
        });
    }

    @GameTest(template="empty", batch="roa_court_prompts")
    public static void temporaryCourtInstructionsDoNotCancelInteractiveTurns(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        var p = f.owner;
        var lesson = new Lesson(p, f.eris, f.teacher, f.origin, SPARRING, p::credit);
        long now = f.world.getGameTime();
        lesson.needSword(f.teacher, now);
        lesson.needSword(f.teacher, now + 30);
        var first = p.line("equip");
        h.assertTrue(p.messages.size() == 1 && p.actions.size() == 2, "Only the action bar refreshes");
        lesson.askForRoom(now + 31);
        var room = p.line("room");
        h.assertTrue(first.sessionId().equals(room.sessionId()) && first.revision() < room.revision(),
                "An obstruction supersedes the previous equipment instruction");
        NpcDialogues.say(p, f.eris, text("talk_here"));
        var talk = p.line("talk_here");
        lesson.clearPreparation();
        lesson.clearPreparation();
        h.assertTrue(p.withdrawn("room") && !p.withdrawn("talk_here") && NpcDialogues.reading(p)
                && talk.mode() == NpcDialoguePayload.Mode.TALK && !room.sessionId().equals(talk.sessionId())
                && p.messages.stream().filter(m -> m.mode() == NpcDialoguePayload.Mode.CLOSE).count() == 1
                && f.guest.messages.isEmpty(), "A single private close leaves the interactive answer live");
        NpcDialogues.answer(p, new NpcDialogueChoicePayload(talk.sessionId(), talk.revision(), NpcDialogueChoicePayload.CLOSE));
        lesson.release();
        f.done();
    }

    @GameTest(template="empty", batch="roa_spar", timeoutTicks=480)
    public static void twoRealContactsAndARetreatAreNonLethal(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.guest.moveTo(f.eris.position().add(2,0,2));
        float before = f.eris.getHealth(), tutor = f.owner.getHealth();
        var home=f.eris.position();
        double[] approach={0}, farthest={0};
        int[] invited={-1};
        f.begin(f.owner, SPARRING);
        h.runAfterDelay(15, () -> {
            f.owner.attack(f.eris);
            h.assertTrue(!f.owner.saw("evade") && f.owner.credits==0 && f.eris.getHealth()==before,
                    "Contact during the demonstration cannot leak into practice");
        });
        f.afterCue("touch", age -> {
            f.expectPractice(f.eris);
            if (age==0) {
                h.assertTrue(f.eris.getZ()>home.z+.35,"Eris really approaches before giving the cue");
                approach[0]=f.eris.getZ();
                h.assertTrue(f.owner.shortCue("touch") && !f.owner.withdrawn("touch"),
                        "First approach supplies a short action prompt with a separate spoken line");
            } else if (age==12) {
                for (int i=0; i<25; i++) f.owner.doTick();
                f.owner.setOnGround(true);
                f.owner.attack(f.eris);
                h.assertTrue(f.eris.swinging && f.eris.swingingArm == InteractionHand.MAIN_HAND
                        && f.eris.demonstrating() && !f.teacher.demonstrating(),"First touch starts Eris's main-hand swing");
                f.owner.attack(f.eris);
                h.assertTrue(f.owner.saw("evade") && f.owner.credits==0,"Two taps do not replace dodging");
                var touch = f.owner.line("touch");
                var evade = f.owner.line("evade");
                h.assertTrue(f.owner.shortCue("evade") && touch.sessionId().equals(evade.sessionId())
                        && evade.revision() > touch.revision() && evade.npcUuid().equals(f.eris.getUUID()),
                        "Dodge supersedes the tap immediately and keeps Eris as the speaker");
                f.owner.moveTo(f.eris.position().add(0,0,3.2));
                f.owner.setOnGround(true);
            } else if (age==15) {
                h.assertTrue(f.eris.swinging && f.eris.swingTime>0 && f.eris.swingTime<f.eris.getCurrentSwingDuration(),
                        "The real swing clock advances once per actor tick");
            } else if (age==31) {
                h.assertTrue(!f.eris.swinging && f.eris.swingTime==0 && f.eris.demonstrating(),
                        "The swing ends while Eris still holds her practice sword");
                f.owner.attack(f.eris);
                h.assertTrue(f.owner.credits==0 && f.owner.withdrawn("evade"),
                        "After the dodge there is no more retreat cue or extra credit");
            }
            if (age<=12) return;
            farthest[0]=Math.max(farthest[0],approach[0]-f.eris.getZ());
            if (invited[0]<0 && f.owner.saw("again")) {
                h.assertTrue(farthest[0]>.8 && f.eris.getZ()>approach[0]+.5,
                        "Eris pulls away and physically closes the distance again");
                var again = f.owner.line("again");
                var evade = f.owner.line("evade");
                h.assertTrue(f.owner.shortCue("again") && again.sessionId().equals(evade.sessionId())
                        && again.revision() > evade.revision() && !f.owner.withdrawn("again"),
                        "The return cue is the only live direction");
                invited[0]=age;
            }
            if (invited[0]>=0 && age-invited[0]>=10) {
                f.owner.moveTo(f.eris.position().add(0,0,2));
                for (int i=0; i<25; i++) f.owner.doTick();
                f.owner.setOnGround(true);
                f.owner.attack(f.eris);
                f.expectReleased();
                h.assertTrue(f.owner.credits==1 && RoaStory.lessons(f.owner)==SPARRING && f.eris.getHealth()==before
                        && f.owner.getHealth()==tutor && f.owner.getMainHandItem().getDamageValue()==0,
                        "Only the second recovered contact awards sparring, with no real injury or wear");
                var stream = f.owner.line("again").sessionId();
                h.assertTrue(f.owner.withdrawn("again") && !f.owner.line("done").sessionId().equals(stream)
                        && !f.owner.line("court.demo").sessionId().equals(stream)
                        && !f.owner.line("court.follow").sessionId().equals(stream)
                        && f.guest.messages.stream().noneMatch(m -> m.sessionId().equals(stream)),
                        "The last cue is withdrawn without dropping the grade, demos or exposing private notices");
                f.done();
            }
        });
    }

    @GameTest(template="empty", batch="roa_court_exit", timeoutTicks=390)
    public static void walkingOutOfPracticeImmediatelyPutsAwayBothSwords(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.begin(f.owner, SPARRING);
        f.afterCue("touch", age -> {
            if (age==0) {
                f.expectPractice(f.eris);
                f.owner.moveTo(f.eris.position().add(0,0,9));
            } else if (age==1) {
                f.expectReleased();
                h.assertTrue(f.owner.withdrawn("touch") && f.owner.saw("interrupted")
                        && !f.owner.line("interrupted").sessionId().equals(f.owner.line("touch").sessionId())
                        && f.owner.credits==0 && RoaStory.lessons(f.owner)==0,
                        "Walking out before contact ends practice without a receipt");
                f.done();
            }
        });
    }

    @GameTest(template="empty", batch="roa_court_demo_exit", timeoutTicks=70)
    public static void leavingDuringTheDemonstrationStopsBothActors(GameTestHelper h) {
        var f=new Fixture(h,LessonRoom.COURT);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND,ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.begin(f.owner,SPARRING);
        h.runAfterDelay(40, () -> {
            h.assertTrue(f.owner.saw("court.demo") && !f.owner.saw("touch"),"Only the demonstration has started");
            f.owner.moveTo(f.eris.position().add(0,0,9));
        });
        h.runAfterDelay(43, () -> {
            f.expectReleased();
            h.assertTrue(f.owner.credits==0 && f.eris.getNavigation().isDone() && f.teacher.getNavigation().isDone(),
                    "Neither movement nor credit survives cancellation");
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

    @GameTest(template="empty", batch="roa_court_recover", timeoutTicks=190)
    public static void recoveredWalkDoesNotAnnounceEachResidentsCoordinates(GameTestHelper h) {
        var f = new Fixture(h, LessonRoom.COURT);
        var target = f.eris.position();
        f.eris.setNoAi(true);
        f.eris.moveTo(target.add(2, 0, 0));
        f.eris.setOnGround(true);
        f.owner.setItemInHand(InteractionHand.MAIN_HAND,ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        f.begin(f.owner,SPARRING);
        h.runAfterDelay(90, () -> h.assertTrue(!f.owner.saw("court.demo")
                && f.eris.position().distanceToSqr(target)>1, "A delayed arrival really holds the lesson"));
        h.runAfterDelay(145, () -> {
            h.assertTrue(f.eris.position().distanceToSqr(target)<.01 && f.owner.saw("court.demo")
                    && !f.owner.saw("arrived") && !f.guest.saw("arrived") && f.owner.credits==0,
                    "Recovery is silent and admission still waits for both actors");
            f.done();
        });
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
