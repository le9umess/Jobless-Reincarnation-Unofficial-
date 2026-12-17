package dev.joblessreincarnation.roa.lesson;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaActor;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the demonstration separately from admission, later practice and course persistence. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CourtDemonstrationGameTests {
    private static final class Observer extends ServerPlayer {
        final List<NpcDialoguePayload> messages = new ArrayList<>();

        Observer(ServerLevel level, String name, Vec3 pos) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            moveTo(pos);
            level.addNewPlayer(this);
            move(MoverType.SELF, new Vec3(0, -.08, 0));
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof NpcDialoguePayload m)
                messages.add(m);
        }

        long count(String key) {
            return messages.stream().filter(m -> DialogueChannelChecks.hasPage(m,
                    "dialogue.jobless_reincarnation.roa.lesson." + key)).count();
        }

        void leave() {
            serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
            getAdvancements().stopListening();
        }
    }

    private static final class Yard implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel world;
        final BlockPos city;
        final RoaActor teacher, pupil;
        final Vec3 a, b;
        final Observer owner;
        final CourtDemonstration demo;

        Yard(GameTestHelper h, int course, boolean advanced) {
            this.h = h;
            world = h.getLevel();
            var centre = h.absolutePos(new BlockPos(5, 2, 4));
            city = centre.subtract(new BlockPos(94, 4, 54));
            for (var floor : BlockPos.betweenClosed(centre.offset(-4, -1, -3), centre.offset(4, -1, 4)))
                world.setBlock(floor, Blocks.STONE.defaultBlockState(), 2);
            a = Vec3.atBottomCenterOf(LessonRoom.COURT.mark(city, false));
            b = Vec3.atBottomCenterOf(LessonRoom.COURT.mark(city, true));
            teacher = ModContent.ROA_GHISLAINE.get().create(world);
            pupil = ModContent.ROA_ERIS.get().create(world);
            for (var actor : List.of(teacher, pupil)) {
                actor.moveTo(actor == teacher ? a : b);
                h.assertTrue(world.addFreshEntity(actor), "Original actor in the level");
                actor.move(MoverType.SELF, new Vec3(0, -.08, 0));
                checkFeet(actor, 0);
            }
            owner = new Observer(world, "CourtObserver", Vec3.atBottomCenterOf(centre.south(2)));
            owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.PRACTICE_WOODEN_SWORD.get().getDefaultInstance());
            var lesson = new Lesson(owner, pupil, teacher, city, course, bit -> {
                throw new AssertionError("A demonstration cannot award a course");
            });
            demo = new CourtDemonstration(lesson, city, advanced);
        }

        void checkFeet(RoaActor actor, int tick) {
            var body = actor.getBoundingBox();
            var soles = new AABB(body.minX, body.minY - 1e-6, body.minZ, body.maxX, body.minY, body.maxZ);
            String sample = (actor.isEris() ? "Eris" : "Ghislaine") + " tick=" + tick
                    + " pos=" + actor.position() + " velocity=" + actor.getDeltaMovement()
                    + " grounded=" + actor.onGround() + " collisionBelow=" + actor.verticalCollisionBelow;
            h.assertTrue(Math.abs(body.minY - a.y) < 1e-6, "Wrong floor elevation: " + sample);
            h.assertTrue(world.getBlockCollisions(actor, soles).iterator().hasNext(), "Missing support: " + sample);
            h.assertTrue(actor.onGround(), "Unresolved floor contact: " + sample);
            h.assertTrue(world.noCollision(actor, body), "Body collision: " + sample);
        }

        void released() {
            for (var actor : List.of(teacher, pupil)) {
                h.assertTrue(!actor.demonstrating() && actor.getNavigation().isDone()
                        && actor.getDeltaMovement().lengthSqr() == 0, "Release motion and props");
            }
        }

        void verifyReturn() {
            h.assertTrue(teacher.position().distanceTo(a) < .001 && pupil.position().distanceTo(b) < .001,
                    "Both performers walked back to their own marks");
            h.assertTrue(owner.count("court.demo") == 1 && owner.count("court.follow") == 1,
                    "One introduction per actor");
            released();
        }

        @Override public void close() {
            demo.release();
            teacher.discard();
            pupil.discard();
            owner.leave();
        }
    }

    private static void show(GameTestHelper h, int course, boolean advanced, int duration) {
        var f = new Yard(h, course, advanced);
        float hp = f.owner.getHealth(), pupilHealth = f.pupil.getHealth(), teacherHealth = f.teacher.getHealth();
        var position = f.owner.position();
        boolean step = course == RoaLessons.FOOTWORK;
        var trace = new Object() {
            int ticks;
            double teacherMax, pupilMax, teacherMin, pupilMin;
            boolean teacherSwing, pupilSwing;

            void tick() {
                var beforeA = f.teacher.position();
                var beforeB = f.pupil.position();
                boolean complete = f.demo.tick(++ticks);
                double teacherX = f.teacher.getX() - f.a.x, pupilX = f.pupil.getX() - f.b.x;
                teacherMax = Math.max(teacherMax, teacherX);
                pupilMax = Math.max(pupilMax, pupilX);
                teacherMin = Math.min(teacherMin, teacherX);
                pupilMin = Math.min(pupilMin, pupilX);
                teacherSwing |= f.teacher.swinging;
                pupilSwing |= f.pupil.swinging;
                h.assertTrue(beforeA.distanceTo(f.teacher.position()) <= .12501
                        && beforeB.distanceTo(f.pupil.position()) <= .12501, "Only a physical step per tick");
                f.checkFeet(f.teacher, ticks);
                f.checkFeet(f.pupil, ticks);
                h.assertTrue(!f.teacher.getBoundingBox().intersects(f.pupil.getBoundingBox()),
                        "Actor overlap at tick " + ticks + " teacher=" + f.teacher.position() + " pupil=" + f.pupil.position());
                h.assertTrue(f.owner.count("room") == 0, "False obstruction at tick " + ticks);
                if (ticks <= 32) h.assertTrue(teacherX == 0 && pupilX == 0, "Read before the first move");
                if (Math.abs(pupilX) > .01) h.assertTrue(Math.abs(teacherX) < .001 && teacherMax > 1
                        && f.owner.count("court.follow") == 1, "Eris follows the completed example");
                if (!complete) {
                    h.assertTrue(ticks < duration, "Did not finish on schedule");
                    return;
                }
                h.assertTrue(ticks == duration && teacherSwing && pupilSwing, "Both actors performed their cues");
                if (step) {
                    h.assertTrue(teacherMax >= 1.24 && pupilMax >= 1.24, "Both covered the first side");
                    h.assertTrue(advanced ? teacherMin <= -1.24 && pupilMin <= -1.24
                            : teacherMin == 0 && pupilMin == 0, "Only advanced footwork crosses to the other side");
                } else {
                    double reach = advanced ? 1.75 : 1.5;
                    h.assertTrue(teacherMax >= reach - .001 && pupilMin <= -reach + .001,
                            "Each performer approaches their partner");
                }
                h.assertTrue(f.owner.position().distanceTo(position) < .01 && f.owner.getHealth() == hp
                        && f.teacher.getHealth() == teacherHealth && f.pupil.getHealth() == pupilHealth
                        && f.owner.getMainHandItem().getDamageValue() == 0, "No player movement, damage or wear");
                f.verifyReturn();
                f.close();
                h.succeed();
            }
        };
        h.onEachTick(trace::tick);
    }

    @GameTest(template = "empty", batch = "courtDemonstration", timeoutTicks = 210)
    public static void basicStepsAreShownInOrder(GameTestHelper h) {
        show(h, RoaLessons.FOOTWORK, false, 128);
    }

    @GameTest(template = "empty", batch = "courtDemonstration", timeoutTicks = 210)
    public static void advancedStepsCrossBothMarks(GameTestHelper h) {
        show(h, RoaLessons.FOOTWORK, true, 188);
    }

    @GameTest(template = "empty", batch = "courtDemonstration", timeoutTicks = 210)
    public static void basicExchangeReturnsToBothMarks(GameTestHelper h) {
        show(h, RoaLessons.SPARRING, false, 156);
    }

    @GameTest(template = "empty", batch = "courtDemonstration", timeoutTicks = 210)
    public static void advancedExchangeHasTwoApproaches(GameTestHelper h) {
        show(h, RoaLessons.SPARRING, true, 164);
    }

    @GameTest(template = "empty", batch = "courtDemonstration")
    public static void anotherPlayerInTheLanePausesWithoutReplaying(GameTestHelper h) {
        try (var f = new Yard(h, RoaLessons.FOOTWORK, false)) {
            var other = new Observer(f.world, "CourtGuest", f.a.add(.72, 0, 0));
            try {
                for (int n = 1; n <= 55; n++) {
                    h.assertFalse(f.demo.tick(n), "Blocked demonstration cannot finish");
                    h.assertFalse(f.demo.tick(n), "Duplicate tick cannot advance a step");
                }
                h.assertTrue(f.teacher.position().equals(f.a) && f.owner.count("court.demo") == 1
                        && f.owner.count("room") == 1 && f.owner.count("court.follow") == 0,
                        "Wait at the occupied leading edge without spamming");
                h.assertTrue(other.count("court.demo") == 0 && other.count("room") == 0, "Private lesson");
                other.moveTo(f.b.add(0, 0, 3));
                boolean finished = false;
                for (int n = 56; n < 220 && !finished; n++) finished = f.demo.tick(n);
                h.assertTrue(finished, "Clear path resumes the same example");
                f.verifyReturn();
            } finally {
                other.leave();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "courtDemonstration")
    public static void sharedStepRejectsBadSupportObstaclesAndWrongElevation(GameTestHelper h) {
        try (var f = new Yard(h, RoaLessons.SPARRING, false)) {
            BlockPos ahead = BlockPos.containing(f.a).east();
            Vec3 target = f.a.add(1.25, 0, 0);
            h.assertTrue(CourtDemonstration.move(f.teacher, f.a.add(.15, 0, 0), .125), "Already in range");
            h.assertFalse(CourtDemonstration.move(f.teacher, f.a.add(0, 1, 0), .125), "Not the same floor");
            for (var block : List.of(Blocks.STONE, Blocks.WATER, Blocks.FIRE)) {
                f.world.setBlock(ahead, block.defaultBlockState(), 2);
                h.assertFalse(CourtDemonstration.move(f.teacher, target, .25), "Occupied head or body");
                h.assertTrue(f.teacher.position().equals(f.a), "Never step into an obstacle");
            }
            f.world.setBlock(ahead, Blocks.AIR.defaultBlockState(), 2);
            for (var block : List.of(Blocks.AIR, Blocks.MAGMA_BLOCK)) {
                f.world.setBlock(ahead.below(), block.defaultBlockState(), 2);
                h.assertFalse(CourtDemonstration.move(f.teacher, target, .25), "Missing or dangerous support");
                h.assertTrue(f.teacher.position().equals(f.a), "The whole foot needs support");
            }
            f.world.setBlock(ahead.below(), Blocks.STONE.defaultBlockState(), 2);
            h.assertFalse(CourtDemonstration.move(f.teacher, target, .125), "In motion is not arrival");
            h.assertTrue(f.teacher.getX() > f.a.x, "Real forward displacement");
            for (int i = 0; i < 12; i++) if (CourtDemonstration.move(f.teacher, target, .125)) break;
            h.assertTrue(CourtDemonstration.move(f.teacher, target, .125)
                    && f.teacher.position().distanceTo(target) <= .16, "Arrival within tolerance");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "courtDemonstration")
    public static void zeroVerticalMotionNeedsActualFloorContactEvenAtRest(GameTestHelper h) {
        try (var f = new Yard(h, RoaLessons.FOOTWORK, false)) {
            var actor = f.teacher;
            actor.move(MoverType.SELF, Vec3.ZERO);
            h.assertFalse(actor.onGround(), "Vanilla zero move cleared the contact bit");
            h.assertTrue(CourtDemonstration.move(actor, f.a, .125), "Recheck the stationary mark");
            f.checkFeet(actor, 1);
            h.assertTrue(actor.position().equals(f.a) && actor.verticalCollisionBelow,
                    "A real floor collision resolved the flag without moving the mark");

            actor.move(MoverType.SELF, Vec3.ZERO);
            actor.setDeltaMovement(0, -.0784, 0);
            h.assertFalse(CourtDemonstration.move(actor, f.a.add(1, 0, 0), .125), "The first step is still in progress");
            h.assertTrue(Math.abs(actor.getX() - f.a.x - .125) < 1e-6, "No lost tick after a zero move");
            f.checkFeet(actor, 2);
            h.assertTrue(Math.abs(actor.getDeltaMovement().y + .0784) < 1e-6, "Preserve vanilla gravity");
            actor.move(MoverType.SELF, actor.getDeltaMovement());
            f.checkFeet(actor, 3);

            var before = actor.position();
            f.world.setBlock(BlockPos.containing(before).below(), Blocks.AIR.defaultBlockState(), 2);
            actor.move(MoverType.SELF, Vec3.ZERO);
            h.assertFalse(CourtDemonstration.move(actor, before, .125), "Never manufacture floor contact over a hole");
            h.assertTrue(!actor.onGround() && actor.position().equals(before), "No forced grounding or displacement");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "courtDemonstration")
    public static void interruptedDemoDoesNotCompleteOrLeaveResidualMotion(GameTestHelper h) {
        try (var f = new Yard(h, RoaLessons.FOOTWORK, true)) {
            for (int n = 1; n <= 35; n++) f.demo.tick(n);
            h.assertTrue(f.teacher.getX() > f.a.x, "Interrupted during the first actual step");
            var before = f.teacher.position();
            f.demo.release();
            f.released();
            h.assertFalse(f.demo.tick(36), "Retired sequence stays cancelled");
            h.assertTrue(before.equals(f.teacher.position()) && f.owner.count("court.follow") == 0,
                    "No snap-back or follow-up after release");
        }
        h.succeed();
    }

    private CourtDemonstrationGameTests() {}
}
