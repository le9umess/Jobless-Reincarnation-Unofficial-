package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.JourneyDirectorAdmission;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampReturnGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_camp_return_test", UUID::compareTo, 2380);
    private static final String HINT = "hint.jobless_reincarnation.";

    @GameTest(template = "empty", batch = "campReturnSteps")
    public static void everyPersonalCheckpointMapsToOneStationAndNoForeignProgress(GameTestHelper h) {
        var atlas = new DemonAtlas(945601272413284209L);
        var fire = new FirstFireProgress(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Step.VILLAGE);
        for (var step : MigurdProgress.Step.values()) {
            var v = new MigurdProgress(fire.world(), fire.batch(), fire.player(), step,
                    step == MigurdProgress.Step.GATE ? MigurdProgress.Introduction.NONE : MigurdProgress.Introduction.GUARANTOR,
                    false, step == MigurdProgress.Step.GATE || step == MigurdProgress.Step.HEARTH ? -1 : 2, false);
            if (step != MigurdProgress.Step.TRAVEL) {
                var suffix = switch (step) {
                    case GATE -> "migurd.enter_gate";
                    case HEARTH -> "migurd.chief_hearth";
                    default -> "migurd.farewell_gate";
                };
                station(h, atlas, CampReturn.next(fire, v, null), 1, suffix);
                continue;
            }
            h.assertTrue(CampReturn.next(fire, v, null) == null, "No invented road when a read failed");
            for (var road : JourneyProgress.Step.values()) {
                var progress = new JourneyProgress(fire.world(), fire.batch(), fire.player(), road,
                        road == JourneyProgress.Step.SCOUT ? JourneyProgress.Opening.NONE : JourneyProgress.Opening.PLAYER, false);
                var next = CampReturn.next(fire, v, progress);
                switch (road) {
                    case SCOUT -> station(h, atlas, next, 2, "journey.treant_ahead");
                    case CAMP -> station(h, atlas, next, 3, "journey.light_camp");
                    case MEAL -> station(h, atlas, next, 3, "journey.talk_meal");
                    case SPEAR -> station(h, atlas, next, 3, "journey.talk_spear");
                    case CLIMB -> station(h, atlas, next, 4, "journey.climb_pass");
                    case VIEWED -> station(h, atlas, next, 4, "journey.talk_pass");
                    case COMPLETE -> h.assertTrue(next.key.equals(HINT + "journey.chapter_complete_070")
                            && next.destination(atlas) == null, "Completed chapter has no route");
                }
                var other = new JourneyProgress(fire.world(), UUID.randomUUID(), fire.player(), road, progress.opening(), false);
                h.assertTrue(CampReturn.next(fire, v, other) == null, "No foreign batch");
                var peer = new FirstFireProgress(fire.world(), fire.batch(), UUID.randomUUID(), Step.VILLAGE);
                h.assertTrue(CampReturn.next(peer, v, progress) == null, "No shared receipt");
                var early = new FirstFireProgress(fire.world(), fire.batch(), fire.player(), Step.CLEARED);
                h.assertTrue(CampReturn.next(early, v, progress) == null, "Old escort still owns the road");
            }
        }
        h.succeed();
    }

    private static void station(GameTestHelper h, DemonAtlas atlas, CampReturn.Target next, int index, String key) {
        var mark = atlas.marks().get(index);
        int y = new IslandTerrain(atlas, atlas.main()).sample(mark.x(), mark.z()).ground() + 1;
        h.assertTrue(next.key.equals(HINT + key) && new BlockPos(mark.x(), y, mark.z()).equals(next.destination(atlas)),
                "Wrong destination for " + key);
    }

    @GameTest(template = "empty", batch = "campReturnOld", timeoutTicks = 2400)
    public static void oldArrivalBothSpeakersAndBookShareOnePrivateDestination(GameTestHelper h) {
        atCamp(h, false);
    }

    @GameTest(template = "empty", batch = "campReturnEnd", timeoutTicks = 2400)
    public static void aCompletedTravellerGetsNoBeamWhileTheirPeerStillHasAQuarry(GameTestHelper h) {
        atCamp(h, true);
    }

    private static void atCamp(GameTestHelper h, boolean finished) {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w.getServer().overworld() == w, "GameTest server only");
        var atlas = new DemonAtlas(w.getSeed());
        var point = atlas.marks().getFirst();
        var camp = new BlockPos(point.x(), new IslandTerrain(atlas, atlas.main()).sample(point.x(), point.z()).ground()+1,
                point.z());
        var source = w.getChunkSource();
        var chunk = new ChunkPos(camp);
        var id = UUID.randomUUID();
        source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        source.addRegionTicket(PAD, chunk, 3, id, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (!started[0]) {
                source.removeRegionTicket(PAD, chunk, 3, id, false);
                h.fail("No active test camp");
            }
        });
        h.onEachTick(() -> {
            if (started[0]) return;
            for (var cell : BlockPos.betweenClosed(camp.offset(-5, 0, -6), camp.offset(5, 0, 2))) {
                if (!w.isPositionEntityTicking(cell) || !w.areEntitiesLoaded(ChunkPos.asLong(cell))) return;
            }
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                for (var cell : BlockPos.betweenClosed(camp.offset(-4, -1, -5), camp.offset(4, -1, 2))) {
                    h.assertTrue(w.getBlockState(cell).is(Blocks.AIR), "Only use empty test space");
                    floor.add(cell.immutable());
                    w.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
                }
                // The existing ticket fixtures admit inland visitors, before they return to P0.
                try (var a = new Visitor(w, camp.above(35)); var b = new Visitor(w, camp.above(38))) {
                    if (finished) JourneyDirectorAdmission.check(w, atlas, a.p, b.p, () -> {
                        var road = JourneyProgress.read(a.p).clear(a.p, JourneyProgress.Opening.PEACEFUL);
                        for (var stage : List.of(JourneyProgress.Step.MEAL, JourneyProgress.Step.SPEAR,
                                JourneyProgress.Step.CLIMB, JourneyProgress.Step.VIEWED, JourneyProgress.Step.COMPLETE))
                            road = road.advance(a.p, stage);
                        check(h, atlas, camp, a.p, b.p, true);
                    });
                    else MigurdVisitAdmission.check(w, atlas, a.p, b.p, () -> {
                        var fire = FirstFireProgress.read(a.p);
                        for (var stage : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                                Step.TRAVELLING, Step.WARNED, Step.CLEARED, Step.VILLAGE))
                            fire = fire.advance(a.p, stage);
                        check(h, atlas, camp, a.p, b.p, false);
                    });
                }
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception | AssertionError failure) {
                throw new IllegalStateException("Camp test: " + failure.getMessage(), failure);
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
    private static void check(GameTestHelper h, DemonAtlas atlas, BlockPos camp, CampLessonProbe a, CampLessonProbe b,
                              boolean finished) throws Exception {
        var w = h.getLevel();
        a.stand(camp.north().getBottomCenter(), 180);
        b.stand(camp.south().getBottomCenter(), 180);
        String suffix = finished ? "journey.chapter_complete_070" : "migurd.enter_gate";
        var destination = atlas.marks().get(1);
        var source = w.getChunkSource();
        var before = source.getChunkNow(destination.x() >> 4, destination.z() >> 4);
        var cast = (Map<ServerLevel, FirstFireParty>) field(FirstFire.class, "CAST").get(null);
        // The flat test server has no Fittoa generator. Only the route planner is
        // substituted. The constructor still reads the admitted camp and saved memory.
        var party = new FirstFireParty(a, java.util.concurrent.CompletableFuture.completedFuture(
                new FirstFireRoad.Plan(List.of(), -1, -1)));
        h.assertTrue(party.centre.equals(camp), "Use the actual centre of this atlas");
        h.assertTrue(cast.putIfAbsent(w, party) == null, "Never replace a live camp");
        try {
            FirstFire.arrived(a);
            h.assertTrue(party.atCamp(), "A VILLAGE receipt alone must bring back both camp companions");
            PlayerDiary.sync(a);
            h.assertTrue(a.received(RoaWaypointPayload.class).isEmpty(), "A passive snapshot cannot take over navigation");
            book(a);
            var snapshot = a.received(DiarySnapshotPayload.class).getLast();
            var advice = snapshot.advice().orElseThrow();
            h.assertTrue(snapshot.openBook() && advice.textKey().equals("diary.jobless_reincarnation.hint." + suffix)
                    && advice.pageId().equals(snapshot.pages().getLast().id()), "Personal hint on the final diary page");
            var bookMarkers = a.received(RoaWaypointPayload.class);
            h.assertTrue(finished ? bookMarkers.isEmpty() : !bookMarkers.getLast().clear()
                    && bookMarkers.getLast().target().equals(CampReturn.Target.GATE.destination(atlas)), "Book route");
            PlayerDiary.sync(a);
            h.assertTrue(a.received(RoaWaypointPayload.class).equals(bookMarkers), "No passive replacement");
            var hints = (List<ClientboundSystemChatPacket>) field(CampLessonProbe.class, "hints").get(a);
            for (var speaker : List.of(party.guard(), party.eris())) {
                int count = a.received(RoaWaypointPayload.class).size();
                int prior = hints.size();
                FirstFire.use(a, speaker);
                h.assertTrue(hints.size() == prior + 1 && DialogueChannelChecks.contains(hints.getLast().content(), HINT + suffix),
                        "Same destination from either speaker");
                var packets = a.received(RoaWaypointPayload.class);
                if (finished) h.assertTrue(packets.isEmpty(), "No beam for a completed chapter");
                else h.assertTrue(packets.size() == count + 2 && packets.get(count).clear()
                        && !packets.getLast().clear() && DialogueChannelChecks.contains(packets.getLast().label(), HINT + suffix),
                        "A deliberate new request retires the old beam");
            }
            h.assertTrue(!FirstFire.guiding(a) && b.received(RoaWaypointPayload.class).isEmpty(),
                    "No chart lock and no marker leaked to another reader");
            book(b);
            if (finished) {
                var own = b.received(RoaWaypointPayload.class).getLast();
                h.assertTrue(!own.clear() && own.target().equals(CampReturn.Target.SCOUT.destination(atlas)),
                        "A peer who has not scouted still has a personal destination");
            } else {
                h.assertTrue(b.received(RoaWaypointPayload.class).isEmpty() && !FirstFire.canVisitVillage(b)
                        && MigurdProgress.read(a).step() == MigurdProgress.Step.GATE,
                        "No new arrival inherits A's route; the old visit is not advanced");
                FirstFire.left(a);
                h.assertTrue(a.received(RoaWaypointPayload.class).getLast().clear()
                        && FirstFire.campHint(a, true) == null, "Returning home clears the active marker and eligibility");
            }
            h.assertTrue(source.getChunkNow(destination.x() >> 4, destination.z() >> 4) == before,
                    "Directions must not load the distant village");
        } finally {
            cast.remove(w, party);
            party.discard();
        }
    }

    private static void book(CampLessonProbe p) {
        var item = ModContent.DIARY.get();
        p.setItemInHand(InteractionHand.MAIN_HAND, item.getDefaultInstance());
        item.use(p.level(), p, InteractionHand.MAIN_HAND);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var f = owner.getDeclaredField(name);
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
