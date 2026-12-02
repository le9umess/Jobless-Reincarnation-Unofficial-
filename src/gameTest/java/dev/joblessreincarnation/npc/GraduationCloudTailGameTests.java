package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.StudentField;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationCloudTailGameTests {
    private static final class Observer extends FakePlayer {
        GraduationScenePayload scene;
        GraduationSkyPayload sky;
        GraduationStudentPayload privateProgress;
        int customPackets;

        Observer(ServerLevel world, String name) {
            super(world, new GameProfile(UUID.randomUUID(), name));
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener callback) { capture(packet); }
            };
        }

        void capture(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket message)) return;
            customPackets++;
            if (message.payload() instanceof GraduationScenePayload seen) scene = seen;
            if (message.payload() instanceof GraduationSkyPayload seen) sky = seen;
            if (message.payload() instanceof GraduationStudentPayload seen) privateProgress = seen;
        }
    }

    @GameTest(template = "empty", batch = "graduationCloudDeparture", timeoutTicks = 600)
    public static void departureKeepsTheFirstDissipationClockForBothObservers(GameTestHelper h) {
        var world = h.getLevel();
        var centre = h.absolutePos(new BlockPos(2, 2, 2));
        var mark = Vec3.atBottomCenterOf(centre);
        var plan = GraduationFieldGameTests.village(h, centre.north(80));
        var teacher = ModContent.ROXY_TUTOR.get().create(world);
        var horse = ModContent.CARAVAGGIO.get().create(world);
        teacher.setPos(mark);
        var owner = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "CloudStudent"));
        var near = new Observer(world, "CloseObserver");
        var far = new Observer(world, "FarObserver");
        owner.setPos(mark);
        near.setPos(mark.add(5, 0, 0));
        far.setPos(mark.add(100, 0, 0));
        world.addNewPlayer(owner);
        world.addNewPlayer(near);
        world.addNewPlayer(far);

        class Trial {
            GraduationExcursion.Session session;
            StudentField.Cloud formed;
            boolean exitWhileFeeding;
            long fadeAt, exitAt;

            void start(boolean activeControl) {
                exitWhileFeeding = activeControl;
                fadeAt = exitAt = -1;
                formed = null;
                session = new GraduationExcursion.Session(world, plan, UUID.randomUUID(), owner.getUUID(), 1);
                startChant(h, session, owner, centre);
            }

            void tick() {
                long now = world.getGameTime();
                if (session.turn != null) session.turn.tick();
                session.broadcast(world, teacher, horse, now);
                h.assertTrue(near.scene != null && near.scene.session().equals(session.id), "The nearby observer receives the current scene");
                var field = near.scene.studentField();
                if (formed == null && field != null && field.cloud().form() == StudentField.CloudForm.FEEDING) {
                    formed = field.cloud();
                    h.assertTrue(formed.attempt() == 2, "The formed cloud belongs to the second attempt");
                    if (exitWhileFeeding) fadeAt = now;
                    else owner.releaseUsingItem();
                }
                if (fadeAt < 0 && field != null && field.cloud().form() == StudentField.CloudForm.DISSIPATING) {
                    h.assertTrue(formed != null && now == formed.formedAt() + GraduationStormCasting.GRACE_TICKS,
                            "The original cloud failed at the end of the actual release grace period");
                    fadeAt = now;
                }
                if (fadeAt < 0) return;
                if (now == fadeAt + (exitWhileFeeding ? 0 : 10)) {
                    exitAt = now;
                    session.finish(world, null, "aborted");
                    session.broadcast(world, teacher, horse, now);
                    field = near.scene.studentField();
                }
                h.assertTrue(far.scene == null && near.privateProgress == null && far.privateProgress == null,
                        "Only the nearby observer receives the detailed scene and progress stays private");
                if (now - fadeAt < 20) {
                    var cloud = new StudentField.Cloud(formed.attempt(), StudentField.CloudForm.DISSIPATING,
                            formed.chantStart(), fadeAt, formed.formedAt());
                    var anonymous = new GraduationSkyPayload.SkyCloud(cloud.form(), cloud.chantStart(), cloud.formedAt());
                    h.assertTrue(field != null && field.cloud().equals(cloud) && far.sky != null && far.sky.session().equals(session.id)
                                    && far.sky.phase() == GraduationSkyPayload.SkyPhase.CLEARING && far.sky.phaseStart() == fadeAt
                                    && anonymous.equals(far.sky.cloud()),
                            "Both observers keep the same cloud and its original fade at age " + (now - fadeAt));
                } else {
                    h.assertTrue((field == null || field.cloud().equals(StudentField.Cloud.NONE)) && far.sky != null
                                    && far.sky.phase() == GraduationSkyPayload.SkyPhase.END && far.sky.cloud() == null
                                    && far.sky.sentAt() == fadeAt + 20 && far.sky.centre().equals(Vec3.ZERO),
                            "The distant observer received the anonymous end at tick 20 and the nearby cloud stays gone");
                }
                if (exitAt < 0) return;
                if (now - exitAt < 20) {
                    h.assertTrue(field != null && field.shelter().form() == StudentField.ShelterForm.COLLAPSING
                                    && field.shelter().since() == exitAt,
                            "The shelter collapses on its own departure clock");
                } else h.assertTrue(field == null, "The field is gone twenty ticks after departure");
                if (now == exitAt + 21) {
                    if (!exitWhileFeeding) start(true);
                    else { close(); h.succeed(); }
                }
            }

            void close() {
                if (session != null) session.closeTurn();
                owner.discard();
                near.discard();
                far.discard();
            }
        }
        var trial = new Trial();
        try {
            trial.start(false);
            h.onEachTick(() -> {
                try { trial.tick(); }
                catch (RuntimeException | Error failure) { trial.close(); throw failure; }
            });
            h.runAfterDelay(580, () -> { trial.close(); h.fail("The two cloud departures did not finish"); });
        } catch (RuntimeException | Error failure) { trial.close(); throw failure; }
    }

    @GameTest(template = "graduation_road", batch = "graduationDistantRainReturn", skyAccess = true, timeoutTicks = 180)
    public static void missingReturnActorEndsRainForTheSoleDistantObserver(GameTestHelper h) {
        var village = new ExcursionTestVillage(h);
        var world = village.world;
        var far = new Observer(world, "DistantWitness");
        class Trial {
            GraduationExcursion.Session session;
            GraduationSkyPayload rain;

            void start() {
                village.install();
                var owner = village.player("CloudStudent");
                var centre = Vec3.atBottomCenterOf(village.gate);
                owner.setPos(centre);
                far.setPos(centre.add(100, 0, 0));
                world.addNewPlayer(far);
                var id = UUID.randomUUID();
                h.assertTrue(ExcursionTravel.begin(world, id, village.teacher, village.horse), "The original actors own this trip");
                session = new GraduationExcursion.Session(world, GraduationJourney.villagePlan(world), id, owner.getUUID(), 1);
                startChant(h, session, owner, village.gate);
            }

            void tick() {
                long now = world.getGameTime();
                if (rain == null) {
                    session.turn.tick();
                    if (session.turn.snapshot().phase() != GraduationStormCasting.Phase.CHANNELING) return;
                    village.viewer.setPos(far.position().add(100, 0, 0));
                    session.broadcast(world, village.teacher, village.horse, now);
                    rain = far.sky;
                    h.assertTrue(rain != null && rain.phase() == GraduationSkyPayload.SkyPhase.RAIN
                                    && rain.cloud() != null && rain.cloud().form() == StudentField.CloudForm.FEEDING
                                    && session.viewers.isEmpty() && session.skyViewers.equals(java.util.Set.of(far.getUUID())),
                            "The only audience is the observer at 100 blocks, who received the formed cloud's rain");
                    session.tick(world);
                    h.assertTrue(session.phase == GraduationScenePayload.Phase.RETURNING && far.sky == rain,
                            "The out-of-range student starts the return with the distant rain still subscribed");
                    village.teacher.discard();
                    return;
                }
                h.assertTrue(now == rain.sentAt() + 1 && session.id.equals(ExcursionTravel.sessionId(world))
                                && ExcursionTravel.teacher(world) == null && ExcursionTravel.horse(world) == village.horse,
                        "The first return tick still owns the trip with the original horse alone");
                var expected = GraduationSkyPayload.end(session.id, session.revision, world.dimension().location(), now);
                int before = far.customPackets;
                session.tick(world);
                h.assertTrue(session.phase == GraduationScenePayload.Phase.RETURNING && session.skyViewers.isEmpty()
                                && expected.equals(far.sky) && far.customPackets == before + 1
                                && far.scene == null && far.privateProgress == null,
                        "The first return tick sent only the anonymous END and retired the distant subscription");
                JoblessReincarnation.LOGGER.info("[graduation-far-return] distance={} RAIN={} END={} customPackets={}",
                        far.position().distanceTo(rain.centre()), rain.sentAt(), far.sky.sentAt(), far.customPackets - before);
                close();
                h.succeed();
            }

            void close() {
                if (session != null) session.closeTurn();
                far.discard();
                village.close();
            }
        }
        var trial = new Trial();
        try {
            trial.start();
            h.onEachTick(() -> {
                try { trial.tick(); }
                catch (RuntimeException | Error error) { trial.close(); throw error; }
            });
            h.runAfterDelay(170, () -> { trial.close(); h.fail("The distant rain did not end on return"); });
        } catch (RuntimeException | Error error) { trial.close(); throw error; }
    }

    private static void startChant(GameTestHelper h, GraduationExcursion.Session session, FakePlayer owner, BlockPos centre) {
        var world = h.getLevel();
        var site = new GraduationField.Site(centre, centre.north(8), centre.east(2), centre.west(2),
                centre.south(4), centre.north(7), Direction.SOUTH, false, 0);
        session.site = site;
        session.raisedAt = session.openedAt = world.getGameTime();
        session.phase(GraduationScenePayload.Phase.STUDENT_TURN, session.openedAt);
        var staff = ModContent.TRAINING_STAFF.get();
        owner.setItemInHand(InteractionHand.MAIN_HAND, staff.getDefaultInstance());
        owner.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
        owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
        owner.setData(ModAttachments.MANA, ManaData.full(100));
        var field = new GraduationStormCasting.Field(world, Vec3.atBottomCenterOf(centre), site.root(), site.shelter().ground().above());
        session.turn = GraduationStormCasting.openTurn(owner, session.id, field, session);
        h.assertTrue(session.turn != null, "Opened the student turn");
        staff.use(world, owner, InteractionHand.MAIN_HAND);
        owner.releaseUsingItem();
        staff.use(world, owner, InteractionHand.MAIN_HAND);
        h.assertTrue(owner.isUsingItem(), "The student started a second staff chant");
    }

    private GraduationCloudTailGameTests() {}
}
