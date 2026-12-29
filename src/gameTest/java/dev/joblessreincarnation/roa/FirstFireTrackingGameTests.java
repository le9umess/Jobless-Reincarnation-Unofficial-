package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointActionPayload;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Isolate the interval between a camp arrival and vanilla's next player position report.
 * Only the test creates a pad. Inside each callback the server clock does not advance. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireTrackingGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_test_wake_watch", UUID::compareTo, 2380);

    private FirstFireTrackingGameTests() {}

    @GameTest(template = "empty", batch = "wakeTracking", timeoutTicks = 2400)
    public static void aStationaryArrivalSeesBothActorsAfterTheFirstRealChunkBatch(GameTestHelper h) {
        run(h, false);
    }

    @GameTest(template = "empty", batch = "wakeTrackingTimeout", timeoutTicks = 2400)
    public static void aStalledChunkSenderCannotHoldTheWakeOrPollForever(GameTestHelper h) {
        run(h, true);
    }

    private static void run(GameTestHelper h, boolean delayed) {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w.getServer().overworld() == w, "Isolated server only");
        var atlas = new DemonAtlas(w.getSeed());
        var m = atlas.marks().getFirst();
        var camp = new BlockPos(m.x(), new IslandTerrain(atlas, atlas.main()).sample(m.x(), m.z()).ground()+1, m.z());
        var source = w.getChunkSource();
        var chunk = new ChunkPos(camp);
        var ticket = UUID.randomUUID();
        source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        source.addRegionTicket(PAD, chunk, 3, ticket, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (!started[0]) {
                source.removeRegionTicket(PAD, chunk, 3, ticket, false);
                h.fail("Camp chunks not ready for actual sending");
            }
        });
        h.onEachTick(() -> {
            if (started[0]) return;
            for (var pos : BlockPos.betweenClosed(camp.offset(-5,0,-6), camp.offset(5,0,2))) {
                if (!w.isPositionEntityTicking(pos) || !w.areEntitiesLoaded(ChunkPos.asLong(pos))
                        || source.chunkMap.getChunkToSend(ChunkPos.asLong(pos)) == null) return;
            }
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                for (var pos : BlockPos.betweenClosed(camp.offset(-4,-1,-5), camp.offset(4,-1,2))) {
                    h.assertTrue(w.getBlockState(pos).is(Blocks.AIR), "Only use empty test space");
                    floor.add(pos.immutable());
                    w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                }
                // Same inland credentials as CampReturnGameTests. Neither visitor moves after reaching the pad.
                try (var a = new Visitor(w, camp.above(35)); var b = new Visitor(w, camp.above(38));
                     var scope = MigurdVisitAdmission.open(w, atlas, a.p, b.p, MigurdProgress.Step.GATE)) {
                    exercise(h, camp, a.p, b.p, delayed);
                }
            } catch (Exception | AssertionError failure) {
                throw new IllegalStateException("Camp tracking: " + failure.getMessage(), failure);
            } finally {
                try {
                    for (var pos : floor) w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    source.removeRegionTicket(PAD, chunk, 3, ticket, false);
                }
            }
            h.succeed();
        });
    }

    @SuppressWarnings("unchecked")
    private static void exercise(GameTestHelper h, BlockPos camp, CampLessonProbe a, CampLessonProbe b,
                                 boolean delayed) throws Exception {
        var w = h.getLevel();
        var casts = (Map<ServerLevel,FirstFireParty>) field(FirstFire.class, "CAST").get(null);
        // The flat server has no Fittoa road planner. Do not substitute either actor or its chunk tracking.
        var pair = new FirstFireParty(a, CompletableFuture.completedFuture(new FirstFireRoad.Plan(List.of(), -1, -1)));
        h.assertTrue(casts.putIfAbsent(w, pair) == null, "Never replace a live camp");
        var post = new ServerTickEvent.Post(() -> true, w.getServer());
        try {
            a.stand(camp.getBottomCenter(), 180);
            var feet = a.position();
            long now = w.getGameTime();
            FirstFire.arrived(a);
            h.assertTrue(pair.atCamp() && !pair.isAwake() && pair.eris().campPose() == CampPose.ASLEEP
                    && pair.guard().campPose() == CampPose.SITTING, "A real resting pair must already exist");
            var girl = pair.eris();
            var man = pair.guard();
            pending(h, pair, a);
            FirstFire.tick(post);
            pending(h, pair, a);

            // Start at the existing, post-ACK presentation seam. No level clock or travel record edits.
            UUID session = UUID.randomUUID();
            TurningPointScene.hold(a, session);
            var scene = (TurningPointScene) ((Map<?,?>) field(TurningPointScene.class,"SESSIONS").get(null)).get(a);
            var step = field(TurningPointScene.class, "step");
            var crossing = step.getType().getField("CROSSING");
            crossing.setAccessible(true);
            var change = TurningPointScene.class.getDeclaredMethod("change", step.getType());
            change.setAccessible(true);
            change.invoke(scene, crossing.get(null));
            TurningPointScene.sent(a, session);
            TurningPointScene.wake(a);
            TurningPointScene.release(a, session);
            boolean earlyWake = !a.received(TurningPointPayload.class).isEmpty();
            if (delayed) {
                h.assertFalse(earlyWake, "No early reveal before the chunk batch");
                // Only advance this private scene's and the pair's clocks to exercise the watchdog.
                var since = field(TurningPointScene.class, "since");
                since.setLong(scene, now - 39);
                pair.tick(now + 39);
                TurningPointScene.tick(post);
                h.assertTrue(a.received(TurningPointPayload.class).isEmpty(), "The first 39 ticks are still covered");
                since.setLong(scene, now - 40);
                pair.tick(now + 40);
                TurningPointScene.tick(post);
                pending(h, pair, a);
                send(h, pair, a);
                pair.tick(now + 41);
                h.assertTrue(w.getChunkSource().chunkMap.getPlayersWatching(girl).isEmpty()
                        && w.getChunkSource().chunkMap.getPlayersWatching(man).isEmpty(), "No permanent polling");
            } else {
                send(h, pair, a);
                FirstFire.tick(post);
                tracked(h, pair, a);
                h.assertFalse(earlyWake, "Reveal must follow pairing");
                TurningPointScene.tick(post);
            }
            var cues = a.received(TurningPointPayload.class);
            h.assertTrue(cues.size() == 1 && cues.getFirst().session().equals(session)
                    && cues.getFirst().stage() == TurningPointPayload.Stage.WAKE && cues.getFirst().elapsed() == 0
                    && TurningPointScene.busy(a), "Exactly one fresh WAKE still needs REVEALED");
            TurningPointScene.answer(a, new TurningPointActionPayload(session, cues.getFirst().revision(),
                    TurningPointActionPayload.Action.REVEALED));
            h.assertFalse(TurningPointScene.busy(a), "The original acknowledgment releases the player");
            TurningPointScene.finishWake(a);
            h.assertTrue(a.position().equals(feet) && w.getGameTime() == now, "No player motion or position heartbeat");
            if (!delayed) {
                // A later arrival with a finished road checkpoint must not replay a wake.
                var fire = FirstFireProgress.read(b);
                for (var s : List.of(FirstFireProgress.Step.ASK_FIRST, FirstFireProgress.Step.CALM_AFTER_ASK,
                        FirstFireProgress.Step.FRIENDS, FirstFireProgress.Step.READY, FirstFireProgress.Step.TRAVELLING,
                        FirstFireProgress.Step.WARNED, FirstFireProgress.Step.CLEARED, FirstFireProgress.Step.VILLAGE))
                    fire = fire.advance(b, s);
                pair.tick(now + 41); // The original assembly window has expired.
                b.stand(camp.south().getBottomCenter(), 180);
                var second = b.position();
                FirstFire.arrived(b);
                pending(h, pair, b);
                send(h, pair, b);
                FirstFire.tick(post);
                tracked(h, pair, b);
                tracked(h, pair, a);
                h.assertTrue(pair.eris() == girl && pair.guard() == man && second.equals(b.position())
                        && FirstFireProgress.read(a).step() == FirstFireProgress.Step.NEW
                        && FirstFireProgress.read(b).equals(fire) && b.received(TurningPointPayload.class).isEmpty(),
                        "Returning visitor reuses both bodies without replaying a wake or advancing the first reader");
            }
        } finally {
            TurningPointScene.logout(new PlayerEvent.PlayerLoggedOutEvent(a));
            casts.remove(w, pair);
            pair.discard();
        }
    }

    private static void pending(GameTestHelper h, FirstFireParty pair, CampLessonProbe p) {
        var map = pair.level.getChunkSource().chunkMap;
        for (var actor : List.of(pair.eris(), pair.guard())) {
            var chunk = actor.chunkPosition();
            h.assertTrue(p.getChunkTrackingView().contains(chunk) && p.connection.chunkSender.isPending(chunk.toLong())
                    && !map.getPlayersWatching(actor).contains(p), "Expected queued, unpaired actor chunk: " + chunk);
        }
    }

    private static void send(GameTestHelper h, FirstFireParty pair, CampLessonProbe p) {
        p.connection.chunkSender.sendNextChunks(p);
        for (var actor : List.of(pair.eris(), pair.guard()))
            h.assertFalse(p.connection.chunkSender.isPending(actor.chunkPosition().toLong()), "Missing real chunk batch");
    }

    private static void tracked(GameTestHelper h, FirstFireParty pair, CampLessonProbe p) {
        var map = pair.level.getChunkSource().chunkMap;
        for (var actor : List.of(pair.eris(), pair.guard()))
            h.assertTrue(map.getPlayersWatching(actor).contains(p), "Stationary player still missing " + actor.getType());
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static final class Visitor implements AutoCloseable {
        final AutoCloseable host;
        final CampLessonProbe p;

        Visitor(ServerLevel w, BlockPos at) throws Exception {
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            host = (AutoCloseable) ctor.newInstance(w, at);
            p = (CampLessonProbe) field(type, "p").get(host);
        }

        @Override public void close() throws Exception { host.close(); }
    }
}
