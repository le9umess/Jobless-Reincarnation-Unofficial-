package dev.joblessreincarnation.roa.lesson;

import static dev.joblessreincarnation.roa.lesson.RoaLessons.*;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RoaProgress;
import dev.joblessreincarnation.roa.RoaStory;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Use the normal reservation, actor ticks, player attacks and private answers. Only the persistence sink is local. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AdvancedLessonGameTests {
    private static final String PREFIX = "dialogue.jobless_reincarnation.roa.lesson.";

    static final class Tutor extends ServerPlayer {
        final List<NpcDialoguePayload> messages = new ArrayList<>();
        final List<CustomPacketPayload> payloads = new ArrayList<>();
        final List<Integer> credits = new ArrayList<>();
        final List<ClientboundSystemChatPacket> hints = new ArrayList<>();
        int flames, markers;

        Tutor(ServerLevel level, String name) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            var id = UUID.randomUUID();
            var hired = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                    .readLetter(id).arrive(id).admit().challenge().showMagic().appoint();
            for (int course : List.of(READING, ARITHMETIC, MAGIC, FOOTWORK, SPARRING)) hired = hired.finish(course);
            setData(ModAttachments.ROA, hired);
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundSystemChatPacket chat && chat.overlay()) hints.add(chat);
            if (packet instanceof ClientboundCustomPayloadPacket p) {
                payloads.add(p.payload());
                if (p.payload() instanceof NpcDialoguePayload turn) messages.add(turn);
            }
            if (packet instanceof ClientboundLevelParticlesPacket p) {
                if (p.getParticle() == ParticleTypes.FLAME) flames++;
                if (p.getParticle() == ParticleTypes.END_ROD) markers++;
            }
        }

        boolean saw(String suffix) {
            return messages.stream().anyMatch(p -> DialogueChannelChecks.hasPage(p, PREFIX + suffix));
        }

        long count(String suffix) {
            return messages.stream().filter(p -> DialogueChannelChecks.hasPage(p, PREFIX + suffix)).count();
        }

        boolean hint(String suffix) {
            return !hints.isEmpty() && DialogueChannelChecks.contains(hints.getLast().content(), PREFIX + suffix);
        }

        boolean instructionWithdrawn(String key) {
            var cue = messages.stream().filter(m -> DialogueChannelChecks.hasPage(m, PREFIX + key))
                    .findFirst().orElseThrow();
            return messages.stream().anyMatch(m -> m.mode() == NpcDialoguePayload.Mode.CLOSE && m.npcId() == -1
                    && m.sessionId().equals(cue.sessionId()) && m.revision() > cue.revision());
        }

        boolean offered(String suffix) {
            return !messages.isEmpty() && last().choices().stream()
                    .anyMatch(label -> DialogueChannelChecks.contains(label, PREFIX + suffix));
        }

        NpcDialoguePayload last() { return messages.getLast(); }

        void sendChoice(NpcDialoguePayload turn, int index) {
            NpcDialogues.answer(this, new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), index));
        }

        void choose(String suffix) {
            var turn = last();
            for (int i = 0; i < turn.choices().size(); i++) {
                if (!DialogueChannelChecks.contains(turn.choices().get(i), PREFIX + suffix)) continue;
                sendChoice(turn, i);
                return;
            }
            throw new AssertionError("Missing option " + suffix + " in " + turn);
        }

        void stand(Vec3 pos) {
            moveTo(pos);
            setYRot(180);
            setXRot(0);
            setOnGround(true);
        }

        void equip() {
            setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
        }

        void tap(RoaActor actor) {
            for (int i = 0; i < 25; i++) doTick();
            setOnGround(true);
            attack(actor);
        }
    }

    static final class Fixture {
        final GameTestHelper h;
        final BlockPos origin;
        final RoaActor eris, guide;
        final Tutor owner, guest;
        final int course;
        final Vec3 spot;

        Fixture(GameTestHelper h, int course) {
            this.h = h;
            this.course = course;
            var level = h.getLevel();
            boolean yard = course == FOOTWORK || course == SPARRING;
            var room = yard ? LessonRoom.COURT : LessonRoom.STUDY;
            var centre = h.absolutePos(new BlockPos(5, 2, 4));
            origin = centre.subtract(yard ? new BlockPos(94, 4, 54) : new BlockPos(62, 4, 56));
            if (yard) for (var floor : BlockPos.betweenClosed(centre.offset(-4,-1,-3), centre.offset(4,-1,4)))
                level.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            eris = ModContent.ROA_ERIS.get().create(level);
            guide = ModContent.ROA_GHISLAINE.get().create(level);
            for (var actor : List.of(eris, guide)) {
                actor.moveTo(Vec3.atBottomCenterOf(room.mark(origin, actor.isEris())));
                actor.setOnGround(true);
                h.assertTrue(level.addFreshEntity(actor), "Both original actors join");
            }
            owner = new Tutor(level, "RoaAdvOwner");
            guest = new Tutor(level, "RoaAdvGuest");
            spot = (course == FOOTWORK ? guide : eris).position().add(0, 0, 2);
            owner.stand(spot);
            guest.stand(yard ? eris.position().add(-2, 0, -2) : spot.add(1, 0, 0));
            level.addNewPlayer(owner);
            level.addNewPlayer(guest);
        }

        void begin(Tutor p, boolean review, boolean flashback) {
            RoaLessons.start(p, course == FOOTWORK ? guide : eris, origin, course,
                    p.credits::add, true, review, flashback);
        }

        void afterFirstStep(IntConsumer run) {
            long[] first = {-1};
            h.onEachTick(() -> {
                if (first[0] < 0) {
                    if (!owner.saw("adv_footwork.cue_first")) return;
                    h.assertTrue(owner.saw("court.demo") && owner.saw("court.follow")
                            && owner.credits.isEmpty(), "Both demonstrations precede the first instruction");
                    first[0] = h.getTick();
                }
                run.accept((int) (h.getTick() - first[0]));
            });
        }

        void checkCredit(Tutor p) {
            h.assertValueEqual(p.credits, List.of(course), "One personal advanced award");
            h.assertValueEqual(RoaStory.lessons(p), 31, "Original course bits are untouched");
            h.assertTrue(!busy(eris) && !busy(guide) && !eris.demonstrating() && !guide.demonstrating(), "Release both actors");
        }

        void discard() {
            if (!owner.isRemoved()) owner.discard();
            guest.discard();
            eris.discard();
            guide.discard();
        }

        void done() {
            discard();
            h.succeed();
        }
    }

    @GameTest(template = "empty", batch = "roaClassRoute", timeoutTicks = 45)
    public static void theClassMeetingPointBelongsOnlyToTheLearnerAndClearsOnArrival(GameTestHelper h) {
        // Align the yard's south entrance with the fixture. Neither the speakers nor the
        // learner should have to leave the test's ticking area to exercise the transition.
        var f = new Fixture(h, FOOTWORK);
        var p = f.owner;
        var city = p.blockPosition().subtract(new BlockPos(94, 4, 63));
        var destination = city.offset(94, 4, 57);
        try {
            h.assertTrue(!LessonRoom.COURT.contains(city, p) && NpcDialogues.validSpeaker(p, f.guide),
                    "Start outside the yard at the teacher's side");
            RoaLessons.start(p, f.guide, city, FOOTWORK, p.credits::add, true, false, false);
            var frames = p.payloads.stream().filter(RoaWaypointPayload.class::isInstance)
                    .map(RoaWaypointPayload.class::cast).toList();
            h.assertTrue(frames.size() == 1 && !frames.getFirst().clear()
                    && frames.getFirst().target().equals(destination)
                    && DialogueChannelChecks.contains(frames.getFirst().label(), PREFIX + "meet_court"),
                    "Expected one private court marker, got " + frames + ", busy=" + busy(f.eris));
            p.stand(Vec3.atBottomCenterOf(destination.south(3)));
        } catch (Throwable ex) {
            f.discard();
            throw ex;
        }
        h.runAfterDelay(4, () -> {
            try {
                var ended = p.payloads.stream().filter(RoaWaypointPayload.class::isInstance)
                        .map(RoaWaypointPayload.class::cast).toList();
                h.assertTrue(ended.size() == 2 && ended.getLast().clear()
                        && ended.getFirst().sessionId().equals(ended.getLast().sessionId())
                        && f.guest.payloads.stream().noneMatch(RoaWaypointPayload.class::isInstance),
                        "Clear before practice, no waypoints for the bystander. Frames " + ended);
            } finally {
                f.discard();
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "roaAdvNotice", timeoutTicks = 210)
    public static void marketNoticeRejectsBothDistractorsAndReviewNeverCredits(GameTestHelper h) {
        var f = new Fixture(h, READING);
        var p = f.owner;
        f.begin(p, false, false);
        var original = p.last();
        h.assertTrue(p.saw("adv_reading.start") && p.saw("adv_reading.question") && original.choices().size() == 4,
                "One notice, three distinct answers and an exit");
        f.guest.sendChoice(original, 0);
        h.assertTrue(NpcDialogues.reading(p) && !f.guest.saw("adv_reading.question"), "A spectator has no answer");
        p.choose("adv_reading.opt_place");
        h.assertTrue(p.saw("adv_reading.wrong_place"), "Place hint");
        p.choose("retry");
        p.choose("adv_reading.opt_price");
        h.assertTrue(p.saw("adv_reading.wrong_price") && p.credits.isEmpty(), "Price hint");
        p.choose("retry");
        p.sendChoice(original, 0);
        p.choose("adv_reading.opt_unit");
        h.runAfterDelay(48, () -> h.assertTrue(p.saw("adv_reading.eris") && p.saw("adv_reading.ghislaine")
                && p.credits.isEmpty() && !f.guest.saw("adv_reading.eris"), "Hear both readers before credit"));
        h.runAfterDelay(84, () -> {
            f.checkCredit(p);
            f.begin(p, true, true);
            h.assertTrue(DialogueChannelChecks.hasPage(p.last(), PREFIX + "adv_reading.flashback"), "Later era introduction");
            p.choose("adv_reading.opt_unit");
        });
        h.runAfterDelay(168, () -> {
            f.checkCredit(p);
            h.assertTrue(p.saw("adv_reading.done") && p.saw("adv_reading.reviewed"), "Review uses its own closing line");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaAdvBorrow", timeoutTicks = 120)
    public static void lostTutorCannotAnswerForTheNextArithmeticClass(GameTestHelper h) {
        var f = new Fixture(h, ARITHMETIC);
        f.begin(f.owner, false, false);
        var obsolete = f.owner.last();
        f.begin(f.guest, false, false);
        h.assertTrue(f.guest.saw("busy"), "The old teacher still owns both actors");
        f.guest.sendChoice(f.guest.last(), NpcDialogueChoicePayload.CLOSE);
        f.owner.discard();
        h.runAfterDelay(4, () -> {
            h.assertFalse(busy(f.guide), "Leaving releases the reservation");
            f.begin(f.guest, false, true);
            f.owner.sendChoice(obsolete, 0);
            f.guest.sendChoice(obsolete, 0);
            h.assertTrue(f.guest.saw("adv_arithmetic.flashback"), "A later first completion remains possible");
            f.guest.choose("adv_arithmetic.opt_swap");
            h.assertTrue(f.guest.saw("adv_arithmetic.wrong_swap"), "Borrowing hint");
            f.guest.choose("retry");
            f.guest.choose("adv_arithmetic.opt_borrow");
        });
        h.runAfterDelay(90, () -> {
            f.checkCredit(f.guest);
            h.assertTrue(f.owner.credits.isEmpty() && f.guest.saw("adv_arithmetic.eris")
                    && f.guest.saw("adv_arithmetic.ghislaine"), "Only the new teacher finishes");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaAdvFire", timeoutTicks = 550)
    public static void classroomFlameIsPrivateHarmlessAndLateAnswersCanRetry(GameTestHelper h) {
        var f = new Fixture(h, MAGIC);
        var p = f.owner;
        p.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.WATER_BOLT.id());
        var mana = p.getData(ModAttachments.MANA).mana();
        var curtain = f.eris.blockPosition().west(2).above();
        h.getLevel().setBlock(curtain, Blocks.RED_WOOL.defaultBlockState(), 2);
        float student = f.eris.getHealth(), teacher = f.guide.getHealth();
        f.begin(p, false, true);
        h.assertTrue(p.saw("adv_magic.flashback") && !p.saw("adv_magic.start"), "A recollection from the start");
        p.choose("adv_magic.step1_opt_rush");
        h.assertTrue(p.saw("adv_magic.step1_wrong"), "Regather without casting");
        p.choose("retry");
        p.choose("adv_magic.step1_opt_steady");
        cast(p, SpellCatalog.WATER_BOLT);
        var area = new AABB(f.eris.blockPosition()).inflate(5);
        h.onEachTick(() -> h.assertTrue(h.getLevel().getEntitiesOfClass(Projectile.class, area).isEmpty()
                && h.getLevel().getBlockState(curtain).is(Blocks.RED_WOOL) && !p.isOnFire() && !f.eris.isOnFire()
                && !f.guide.isOnFire(), "No projectile or ignition at tick " + h.getTick()));
        NpcDialoguePayload[] timed = new NpcDialoguePayload[1];
        h.runAfterDelay(130, () -> {
            h.assertTrue(p.flames > 0 && f.guest.flames == 0 && p.saw("adv_magic.eris_fire")
                    && p.saw("adv_magic.step2_question") && p.credits.isEmpty(), "A private performance still needs a second answer");
            p.choose("adv_magic.step2_opt_praise");
            h.assertTrue(p.saw("adv_magic.step2_wrong"), "The curtain needs attention");
            p.choose("retry");
            timed[0] = p.last();
        });
        h.runAfterDelay(130 + AdvancedLesson.REACTION_TICKS - 5, () ->
                h.assertTrue(p.last() == timed[0] && p.credits.isEmpty(), "The second choice keeps its full reading time"));
        h.runAfterDelay(130 + AdvancedLesson.REACTION_TICKS + 4, () -> {
            h.assertTrue(p.last() != timed[0] && DialogueChannelChecks.hasPage(p.last(), PREFIX + "adv_magic.step2_wrong"),
                    "Missing the window offers a retry");
            p.sendChoice(timed[0], 0);
            p.choose("retry");
            p.choose("adv_magic.step2_opt_stop");
        });
        h.runAfterDelay(518, () -> {
            f.checkCredit(p);
            h.assertTrue(p.saw("adv_magic.curtain_safe") && p.saw("adv_magic.ghislaine")
                    && p.getData(ModAttachments.MANA).mana() == mana && !SpellCatalog.FIRE_BALL.knows(p)
                    && p.getMainHandItem().isEmpty() && f.eris.getHealth() == student && f.guide.getHealth() == teacher,
                    "No mana, item, health or spell unlock was needed");
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaAdvSteps", timeoutTicks = 560)
    public static void footworkNeedsBothSidesInOrderThenTheCrouch(GameTestHelper h) {
        var f = new Fixture(h, FOOTWORK);
        var p = f.owner;
        f.begin(p, false, false);
        h.runAfterDelay(5, () -> {
            h.assertTrue(p.saw("equip"), "An empty hand gets a prompt");
            p.equip();
        });
        f.afterFirstStep(age -> {
            switch (age) {
                case 12 -> {
                    h.assertTrue(f.guide.demonstrating() && !f.eris.demonstrating() && p.hint("adv_footwork.right")
                            && p.markers > 0 && f.guest.markers == 0, "Private first step after the handoff");
                    p.stand(f.spot.add(-1.2, 0, 0));
                }
                case 16 -> {
                    h.assertTrue(p.saw("adv_footwork.wrong_step") && p.hint("adv_footwork.return")
                            && !p.saw("adv_footwork.cue_switch"), "Wrong side asks for the centre");
                    p.stand(f.spot);
                }
                case 17 -> p.stand(f.spot.add(1.2, 0, 0));
                case 36 -> {
                    h.assertTrue(p.hint("adv_footwork.return") && !p.saw("adv_footwork.cue_switch")
                            && DialogueChannelChecks.chatCount(p.hints, PREFIX + "adv_footwork.return")==1,
                            "Crossing the centre for one tick neither rearms nor repeats the correction");
                    p.stand(f.spot);
                }
                case 51 -> {
                    h.assertTrue(p.hint("adv_footwork.right") && p.instructionWithdrawn("adv_footwork.wrong_step"),
                            "Centre correction is withdrawn before the renewed right step");
                    p.stand(f.spot.add(-1.2, 0, 0));
                }
                case 62 -> {
                    h.assertTrue(p.hint("adv_footwork.return") && p.credits.isEmpty(), "Second miss still points home");
                    p.stand(f.spot);
                }
                case 77 -> p.stand(f.spot.add(1.2, 0, 0));
                case 90 -> {
                    h.assertTrue(p.count("adv_footwork.cue_first")==1 && p.count("adv_footwork.wrong_step")==1
                            && p.count("adv_footwork.cue_switch")==1 && p.count("court.demo")==1
                            && p.count("court.follow")==1 && p.hint("adv_footwork.left"),
                            "No correction backlog and no replay of the demonstration");
                    var instructions = p.messages.stream().filter(turn ->
                            DialogueChannelChecks.hasPage(turn,PREFIX+"adv_footwork.cue_first")
                            || DialogueChannelChecks.hasPage(turn,PREFIX+"adv_footwork.wrong_step")
                            || DialogueChannelChecks.hasPage(turn,PREFIX+"adv_footwork.cue_switch")).toList();
                    var intro = p.messages.stream().filter(turn ->
                            DialogueChannelChecks.hasPage(turn, PREFIX + "adv_footwork.start")).toList();
                    var demo = p.messages.stream().filter(turn ->
                            DialogueChannelChecks.hasPage(turn, PREFIX + "court.demo")).findFirst().orElseThrow();
                    h.assertTrue(intro.size() == 1 && p.messages.indexOf(intro.getFirst()) < p.messages.indexOf(demo)
                            && !intro.getFirst().sessionId().equals(instructions.getFirst().sessionId()),
                            "Opening precedes the demonstration and survives all step corrections");
                    h.assertTrue(instructions.stream().map(NpcDialoguePayload::sessionId).distinct().count()==1
                            && instructions.get(0).revision()<instructions.get(1).revision()
                            && instructions.get(1).revision()<instructions.get(2).revision(),
                            "Current guidance replaces earlier queued directions");
                    p.stand(f.spot.add(-1.2, 0, 0));
                }
                case 102 -> {
                    h.assertTrue(p.hint("adv_footwork.settle") && p.instructionWithdrawn("adv_footwork.cue_switch")
                            && !p.saw("adv_footwork.ghislaine")
                            && p.credits.isEmpty(), "On the mark, only facing and crouching remain");
                    p.setYRot(0);
                    p.setShiftKeyDown(true);
                }
                case 109 -> {
                    h.assertTrue(!p.saw("adv_footwork.ghislaine") && p.credits.isEmpty(), "Facing away cannot pass");
                    p.setYRot(180);
                }
                case 160 -> h.assertTrue(p.saw("adv_footwork.eris") && p.credits.isEmpty(),
                        "Eris comments before the grade");
                case 191 -> {
                    h.assertTrue(!p.instructionWithdrawn("adv_footwork.ghislaine")
                            && !p.instructionWithdrawn("adv_footwork.eris"), "Feedback is separate from temporary cues");
                    h.assertTrue(f.guest.credits.isEmpty() && !f.guest.saw("adv_footwork.wrong_step")
                            && !f.guest.hint("adv_footwork.settle"), "The other player has no instructions or grade");
                    f.checkCredit(p);
                    f.done();
                }
            }
        });
    }

    @GameTest(template = "empty", batch = "roaAdvRetry", timeoutTicks = 420)
    public static void losingTheSwordResetsBothSidesAndLeavingReleasesTheLesson(GameTestHelper h) {
        var f = new Fixture(h, FOOTWORK);
        var p = f.owner;
        p.equip();
        f.begin(p,false,false);
        f.afterFirstStep(age -> {
            switch (age) {
                case 12 -> p.stand(f.spot.add(1.2,0,0));
                case 24 -> {
                    h.assertTrue(p.hint("adv_footwork.left"), "First side accepted");
                    p.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
                }
                case 33 -> {
                    p.stand(f.spot.add(-1.2,0,0));
                    p.setShiftKeyDown(true);
                    p.equip();
                }
                case 50 -> {
                    h.assertTrue(p.hint("adv_footwork.return") && p.count("equip")==1
                            && !p.saw("adv_footwork.ghislaine") && p.credits.isEmpty(),
                            "Re-equipping cannot complete a switch from the previous attempt");
                    p.stand(f.spot.add(0,0,9));
                }
                case 53 -> {
                    h.assertTrue(!busy(f.guide) && !busy(f.eris) && !f.guide.demonstrating()
                            && !f.eris.demonstrating() && p.credits.isEmpty(), "Exit clears the retry with no credit");
                    f.done();
                }
            }
        });
    }

    @GameTest(template = "empty", batch = "roaAdvBlockedStep", timeoutTicks = 420)
    public static void occupiedSecondStepReplansAndForgetsTheFirstSide(GameTestHelper h) {
        var f = new Fixture(h, FOOTWORK);
        var p = f.owner;
        var spectator = f.guest.position();
        var blocked = f.spot.add(-1.25,0,0);
        p.equip();
        f.begin(p,false,false);
        f.afterFirstStep(age -> {
            switch (age) {
                case 12 -> p.stand(f.spot.add(1.2,0,0));
                case 23 -> {
                    h.assertTrue(p.hint("adv_footwork.left"),"Earned the first side on the original line");
                    f.guest.stand(blocked);
                }
                case 40 -> {
                    h.assertTrue(p.hint("adv_footwork.right") && f.guest.position().distanceToSqr(blocked)<.01,
                            "The new clear line restarts on the right without displacing the other player");
                    f.guest.stand(spectator);
                    p.stand(blocked);
                    p.setShiftKeyDown(true);
                }
                case 54 -> {
                    h.assertTrue(p.credits.isEmpty() && !p.saw("adv_footwork.ghislaine")
                            && p.hint("adv_footwork.return"),"The old left step is not credit on the new line");
                    p.stand(f.spot.add(0,0,9));
                }
                case 57 -> {
                    h.assertTrue(!busy(f.guide) && !busy(f.eris) && p.credits.isEmpty(),"No leaked reservation");
                    f.done();
                }
            }
        });
    }

    @GameTest(template = "empty", batch = "roaAdvSpar", timeoutTicks = 1200)
    public static void sparringRequiresConfirmationAndEndsAtHalfWithoutDamage(GameTestHelper h) {
        var f = new Fixture(h, SPARRING);
        var p = f.owner;
        p.equip();
        float hp = p.getHealth(), other = f.eris.getHealth();
        long[] accepted = {-1}, closed = {-1};
        f.begin(p, false, false);
        h.onEachTick(() -> {
            h.assertTrue(f.eris.getHealth()==other && p.getHealth()==hp && p.getMainHandItem().getDamageValue()==0,
                    "Neither the demonstration nor the practice fight costs real health or sword durability");
            if (accepted[0]<0) {
                h.assertTrue(p.credits.isEmpty() && !p.saw("adv_sparring.close"), "Watching cannot earn a receipt");
                if (!p.offered("adv_sparring.accept")) return;
                h.assertTrue(p.saw("court.demo") && p.saw("court.follow")
                        && !f.guest.offered("adv_sparring.accept"), "Only the owner can start after both demonstrations");
                p.choose("adv_sparring.accept");
                accepted[0]=h.getTick();
                return;
            }
            if (!p.saw("adv_sparring.close")) {
                h.assertTrue(p.credits.isEmpty(),"A live bout is not completed by its confirmation");
                long age=h.getTick()-accepted[0];
                if (age>=20 && age%20==0 && NpcDialogues.validSpeaker(p,f.eris)) p.tap(f.eris);
                return;
            }
            if (closed[0]<0) closed[0]=h.getTick();
            if (h.getTick()-closed[0]<70) {
                h.assertTrue(p.credits.isEmpty(),"Both closing comments precede the grade");
                return;
            }
            if (p.credits.isEmpty()) return;
            h.assertTrue(p.count("adv_sparring.close")==1
                    && p.count("adv_sparring.ghislaine_win")+p.count("adv_sparring.ghislaine_loss")==1,
                    "Whichever side reaches half, only one closing verdict is given");
            h.assertTrue(f.guest.credits.isEmpty() && !f.guest.saw("adv_sparring.close"),"Private bout");
            f.checkCredit(p);
            f.done();
        });
    }

    @GameTest(template = "empty", batch = "roaAdvExit", timeoutTicks = 420)
    public static void walkingAwayReleasesThePartnerAndDoesNotCredit(GameTestHelper h) {
        var f = new Fixture(h, SPARRING);
        var p=f.owner;
        p.equip();
        f.begin(p, false, false);
        long[] left={-1};
        h.onEachTick(() -> {
            if (left[0]<0) {
                if (!p.offered("adv_sparring.accept")) return;
                p.choose("adv_sparring.accept");
                p.stand(f.spot.add(0,0,7));
                left[0]=h.getTick();
                return;
            }
            if (h.getTick()-left[0]<4) return;
            h.assertTrue(p.saw("interrupted") && p.credits.isEmpty() && !f.eris.demonstrating()
                    && !f.guide.demonstrating() && !busy(f.eris) && !busy(f.guide), "No ghost lesson");
            f.done();
        });
    }

    private AdvancedLessonGameTests() {}
}
