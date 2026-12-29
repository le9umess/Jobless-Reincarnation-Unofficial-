package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.Plan;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Flat test server. Supply only the surveyed gate/meeting and the existing actors' approach.
 * Both personal stores, the actual arrival, the transfer and the cancellation paths are live. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireHandoffGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_fire_handoff", UUID::compareTo, 2380);
    private enum Scenario { READY, LATE, LEFT, LOGOUT, TIMEOUT }

    @GameTest(template = "empty", batch = "fireGateHandoff", timeoutTicks = 2400)
    public static void theOriginalPairReachTheWaitingGatekeeper(GameTestHelper h) { run(h, Scenario.READY); }

    @GameTest(template = "empty", batch = "fireGateRetry", timeoutTicks = 2400)
    public static void aLateVillageTakesTheSamePairWithoutRepeatingArrival(GameTestHelper h) { run(h, Scenario.LATE); }

    @GameTest(template = "empty", batch = "fireGateAway", timeoutTicks = 2400)
    public static void leavingTheGateEndsTheWaitImmediately(GameTestHelper h) { run(h, Scenario.LEFT); }

    @GameTest(template = "empty", batch = "fireGateLogout", timeoutTicks = 2400)
    public static void disconnectCannotLeaveAnOrphanedEscort(GameTestHelper h) { run(h, Scenario.LOGOUT); }

    @GameTest(template = "empty", batch = "fireGateTimeout", timeoutTicks = 2400)
    public static void aMissingReceiverCannotHoldTheWorldForever(GameTestHelper h) { run(h, Scenario.TIMEOUT); }

    private static void run(GameTestHelper h, Scenario scenario) {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld(), "Isolated test only");
        var atlas = new DemonAtlas(w.getSeed());
        var mark = atlas.marks().get(1);
        var chunk = new ChunkPos(mark.x() >> 4, mark.z() >> 4);
        var gate = chunk.getMiddleBlockPosition(220);
        var id = UUID.randomUUID();
        var source = w.getChunkSource();
        // Only this test requests a warm pad. The production arrival never loads a destination.
        source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        source.addRegionTicket(PAD, chunk, 3, id, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (started[0]) return;
            source.removeRegionTicket(PAD, chunk, 3, id, false);
            h.fail("Missing ticking handoff pad");
        });
        h.onEachTick(() -> {
            if (started[0] || source.getChunkNow(chunk.x, chunk.z) == null
                    || !w.areEntitiesLoaded(chunk.toLong()) || !w.isPositionEntityTicking(gate)) return;
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                h.assertTrue(w.getEntities((Entity) null, new AABB(gate).inflate(7)).isEmpty(), "Use a vacant test pad");
                for (var pos : BlockPos.betweenClosed(gate.offset(-6,-1,-7), gate.offset(6,-1,6))) {
                    h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "Only use empty space");
                    floor.add(pos.immutable());
                    w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                }
                try (var a = new Visitor(w, gate.west(2)); var b = new Visitor(w, gate.east(5))) {
                    MigurdVisitAdmission.check(w, atlas, a.p, b.p, () -> exercise(h, gate, a.p, b.p, scenario));
                }
            } catch (RuntimeException error) {
                throw error;
            } catch (Exception | AssertionError error) {
                throw new IllegalStateException("Gate fixture: " + error.getMessage(), error);
            } finally {
                try {
                    for (var cell : floor) w.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    source.removeRegionTicket(PAD, chunk, 3, id, false);
                }
            }
            h.succeed();
        });
    }

    @SuppressWarnings("unchecked")
    private static void exercise(GameTestHelper h, BlockPos gate, CampLessonProbe p, CampLessonProbe peer,
                                 Scenario scenario) throws Exception {
        var w = p.serverLevel();
        var casts = (Map<ServerLevel,FirstFireParty>) field(FirstFire.class,"CAST").get(null);
        var active = (Map<ServerLevel,FireConversation>) field(FirstFire.class,"ACTIVE").get(null);
        var visits = (Map<ServerLevel,MigurdVisit>) field(MigurdVisit.class,"VISITS").get(null);
        h.assertFalse(casts.containsKey(w) || active.containsKey(w) || visits.containsKey(w), "No live lease to replace");
        var route = new Plan(List.of(gate.north(5), gate.north(4), gate.north(), gate, gate.south(4)), 1, 3);
        var progress = FirstFireProgress.read(p);
        for (var step : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY, Step.TRAVELLING,
                Step.WARNED, Step.CLEARED)) progress = progress.advance(p, step);
        FirstFire.arrived(p);
        h.assertFalse(FirstFire.canVisitVillage(p), "The approach has not granted VILLAGE");
        var cast = new FirstFireParty(p, CompletableFuture.completedFuture(route));
        var guide = Objects.requireNonNull(ModContent.RUIJERD.get().create(w));
        var eris = Objects.requireNonNull(ModContent.ROA_ERIS.get().create(w));
        guide.setUUID(cast.guardId);
        eris.setUUID(cast.erisId);
        eris.grow();
        guide.campPose(CampPose.WALK);
        eris.campPose(CampPose.WALK);
        FirstFireParty.face(guide, gate, 0);
        FirstFireParty.face(eris, gate.north(3), 0);
        var originalMan = guide.position();
        var originalGirl = eris.position();
        field(FirstFireParty.class, "guard").set(cast, guide);
        field(FirstFireParty.class, "eris").set(cast, eris);
        field(FirstFireParty.class, "awake").setBoolean(cast, true);
        try {
            h.assertTrue(w.addFreshEntity(guide) && w.addFreshEntity(eris) && cast.live(), "Live original escort");
            casts.put(w, cast);
            var talk = new FireConversation(p, cast, progress);
            active.put(w, talk);
            var road = new FireEscort(talk, route);
            field(FireConversation.class, "road").set(talk, road);
            road.start();
            h.assertTrue(talk.present() && FirstFire.guiding(p) && !FirstFire.engaged(peer), "Exclusive walking escort");
            MigurdParty village = scenario == Scenario.READY ? preview(w, gate, visits) : null;
            var rowin = village == null ? null : village.actor(Role.GATEKEEPER);
            if (village != null) {
                h.assertTrue(rowin != null && rowin.blockPosition().equals(gate.south(2)), "Original gatekeeper leaves room");
                h.assertFalse(MigurdVisit.takeEscort(p,guide,eris), "Cannot accept a CLEARED visitor");
            }

            // Flat levels cannot pass the Fittoa generator check. Enter the actual gate logic
            // immediately after that check; do not set receipt, target, arrival or handoff state.
            var arrive = FireEscort.class.getDeclaredMethod("arriveAtGate");
            arrive.setAccessible(true);
            p.stand(gate.north(7).getBottomCenter(), 0);
            arrive.invoke(road);
            h.assertTrue(FirstFireProgress.read(p).equals(progress) && cast.live(), "Owner must reach the gate");
            p.stand(gate.west(2).getBottomCenter(), 0);
            eris.setOnGround(false);
            arrive.invoke(road);
            h.assertTrue(FirstFireProgress.read(p).equals(progress) && cast.live(), "Wait for both escorts' feet");
            eris.setOnGround(true);
            arrive.invoke(road);
            var saved = FirstFireProgress.read(p);
            h.assertTrue(saved.step() == Step.VILLAGE && FirstFire.canVisitVillage(p)
                    && FirstFireProgress.read(peer).step() == Step.NEW && !FirstFire.guiding(p),
                    "Only the owner reached the personal checkpoint; no lingering escort marker");
            h.assertTrue(p.received(RoaWaypointPayload.class).stream().anyMatch(RoaWaypointPayload::clear),
                    "The escort retired its own marker");
            if (scenario != Scenario.READY) {
                h.assertTrue(cast.live() && FirstFire.engaged(p) && !FirstFire.yieldToVillage(w),
                        "No village yet: keep the same pair during the bounded retry");
                talk.tick();
                if (scenario == Scenario.LATE) {
                    village = preview(w, gate, visits);
                    rowin = village.actor(Role.GATEKEEPER);
                    field(FireEscort.class,"nextHandoff").setLong(road, w.getGameTime());
                    talk.tick();
                } else if (scenario == Scenario.LEFT) {
                    p.stand(gate.north(7).getBottomCenter(), 0);
                    talk.tick();
                } else if (scenario == Scenario.LOGOUT) {
                    FirstFire.logout(new PlayerEvent.PlayerLoggedOutEvent(p));
                } else {
                    field(FireEscort.class,"handoffStarted").setLong(road,w.getGameTime()-40);
                    talk.tick();
                }
            }

            h.assertTrue(!FirstFire.engaged(p) && !casts.containsKey(w) && !active.containsKey(w)
                    && !cast.live() && cast.guard() == null && cast.eris() == null, "No outgoing references");
            h.assertTrue(FirstFireProgress.read(p).equals(saved) && p.received(NpcDialoguePayload.class).stream()
                    .filter(m -> DialogueChannelChecks.hasPage(m, FirstFire.LINE+"r_arrived_village")).count()==1,
                    "One durable arrival and one announcement");
            if (village != null) {
                h.assertTrue(village.actor(Role.GATEKEEPER) == rowin && village.actor(Role.RUIJERD) == guide
                        && village.actor(Role.ERIS) == eris && w.getEntity(cast.guardId) == guide
                        && w.getEntity(cast.erisId) == eris && MigurdVisit.holdsCompanions(w)
                        && guide.position().equals(originalMan) && eris.position().equals(originalGirl),
                        "Same gatekeeper and both original bodies, without moving their feet");
                FirstFire.release(talk);
                cast.discard();
                h.assertTrue(village.actor(Role.RUIJERD)==guide && village.actor(Role.ERIS)==eris,
                        "Late first-fire cleanup cannot discard village actors");
            } else {
                h.assertTrue(guide.isRemoved() && eris.isRemoved() && !MigurdVisit.holdsCompanions(w),
                        "No village accepted: collect both original bodies");
            }
        } finally {
            try {
                var talk = active.get(w);
                if (talk != null && talk.cast == cast) FirstFire.release(talk);
                casts.remove(w,cast);
                var visit = visits.get(w);
                if (visit != null) {
                    var close = MigurdVisit.class.getDeclaredMethod("close");
                    close.setAccessible(true);
                    close.invoke(visit);
                }
            } finally {
                if (!guide.isRemoved()) guide.discard();
                if (!eris.isRemoved()) eris.discard();
            }
        }
    }

    private static MigurdParty preview(ServerLevel world, BlockPos gate, Map<ServerLevel,MigurdVisit> visits)
            throws Exception {
        var plan = new MigurdMeeting.Plan(gate.south(4),gate,gate.south(4),gate.south(5));
        var ctor = MigurdVisit.class.getDeclaredConstructor(ServerLevel.class, MigurdMeeting.Plan.class);
        ctor.setAccessible(true);
        var scene = ctor.newInstance(world,plan);
        if (visits.putIfAbsent(world, scene) != null) throw new AssertionError("Already installed");
        var actors = (MigurdParty) field(MigurdVisit.class,"actors").get(scene);
        if (!actors.show(Role.GATEKEEPER,gate.south(2),Component.translatable("entity.jobless_reincarnation.rowin_migurdia")))
            throw new AssertionError("Failed to stage the waiting gatekeeper");
        return actors;
    }

    private static Field field(Class<?> type, String key) throws ReflectiveOperationException {
        var field = type.getDeclaredField(key);
        field.setAccessible(true);
        return field;
    }

    /** Reuse the existing registered probe and its logout / packet / per-UUID cleanup. */
    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;

        Visitor(ServerLevel w, BlockPos at) throws Exception {
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            var player = field(type,"p");
            host = (AutoCloseable) ctor.newInstance(w, at);
            p = (CampLessonProbe) player.get(host);
        }

        @Override public void close() throws Exception { host.close(); }
    }
}
