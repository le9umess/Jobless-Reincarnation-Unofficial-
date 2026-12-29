package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The connected viewer fixture lives for one server tick. Only tickAt advances the deadline. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyReturnDistanceGameTests {
    private JourneyReturnDistanceGameTests() {}

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void visiblePairWalksThroughOldCutoff(GameTestHelper h) throws ReflectiveOperationException {
        exercise(h, false, f -> {
            // Use height to test distance without moving anyone into a remote chunk. The
            // companions themselves cross the old radius under their own move controls.
            var start = f.eris.position();
            f.viewer.moveTo(start.add(0, 31.9999, 0));
            h.assertTrue(f.viewer.distanceToSqr(f.eris) < 1024 && f.viewer.distanceToSqr(f.guide) > 1024,
                    "Eris is the last witness target inside the former radius");
            f.kept(0);
            for (int tick = 1; tick <= 10; tick++) {
                var a = f.guide.position();
                var b = f.eris.position();
                f.guide.tick();
                f.eris.tick();
                h.assertTrue(a.distanceToSqr(f.guide.position()) < 1 && b.distanceToSqr(f.eris.position()) < 1,
                        "The original actors must walk without snapping");
                f.kept(tick);
            }
            h.assertTrue(f.eris.getX() < start.x - .25 && f.viewer.distanceToSqr(f.eris) > 1024
                    && f.viewer.distanceToSqr(f.guide) > 1024 && f.viewer.hasLineOfSight(f.eris)
                    && f.viewer.hasLineOfSight(f.guide), "Both are clearly visible beyond 32 blocks");
            f.kept(300);
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void lastVisibleActorAtSixtyFourThenBothOutOfRange(GameTestHelper h)
            throws ReflectiveOperationException {
        exercise(h, false, f -> {
            var feet = f.eris.position();
            f.viewer.moveTo(feet.add(0, 64, 0));
            h.assertTrue(f.viewer.distanceToSqr(f.eris) == 4096 && f.viewer.distanceToSqr(f.guide) > 4096
                    && f.viewer.hasLineOfSight(f.eris), "Only Eris lies on the inclusive distance limit");
            f.kept(1);
            f.viewer.moveTo(feet.add(0, 64.125, 0));
            h.assertTrue(f.viewer.distanceToSqr(f.eris) > 4096 && f.viewer.distanceToSqr(f.guide) > 4096
                    && f.viewer.hasLineOfSight(f.eris), "Only distance changed, the sightline is still clear");
            f.released(2);
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void lastWitnessBeyondRidgeKeepsBoth(GameTestHelper h) throws ReflectiveOperationException {
        exercise(h, true, f -> {
            f.kept(0);
            // The first observer loses both sightlines at the crest. The second can still
            // see the guide from exactly 64 blocks and is outside Eris's range.
            for (var pos : BlockPos.betweenClosed(f.at.offset(-5, 0, 0), f.at.offset(5, 2, 0))) {
                f.level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            h.assertTrue(!f.viewer.hasLineOfSight(f.guide) && !f.viewer.hasLineOfSight(f.eris)
                    && f.second.distanceToSqr(f.guide) == 4096 && f.second.distanceToSqr(f.eris) > 4096
                    && f.second.hasLineOfSight(f.guide), "Single remaining witness, guide only");
            f.kept(1);
            f.leaveSecond.run();
            h.assertTrue(f.level.players().contains(f.viewer) && !f.level.players().contains(f.second),
                    "Only the screened player remains");
            f.released(2);
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void fortySecondsFromHandoffEvenWhenTheFirstViewerLeaves(GameTestHelper h)
            throws ReflectiveOperationException {
        exercise(h, true, f -> {
            f.kept(0);
            f.kept(299);
            f.kept(300);
            f.viewer.moveTo(f.eris.position().add(0, 65, 0));
            f.kept(799);
            h.assertTrue(f.second.hasLineOfSight(f.guide) && f.second.distanceToSqr(f.guide) == 4096,
                    "Second player still witnesses the last tick");
            f.released(800);
            h.assertFalse(f.exit.tickAt(f.start + 801), "A timed out handle cannot resume");
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void aRetiringHandleDoesNotRemoveOrMoveReusedIdentities(GameTestHelper h)
            throws ReflectiveOperationException {
        exercise(h, false, f -> {
            f.kept(1);
            f.guide.discard();
            f.eris.discard();
            try (var next = new JourneyParty(f.level)) {
                h.assertTrue(next.settle(f.at.west(2), f.at.east(2), false), "New pair independently admitted");
                var guide = next.guide();
                var eris = next.eris();
                var a = guide.position();
                var b = eris.position();
                h.assertTrue(guide != f.guide && eris != f.eris && guide.getUUID().equals(f.guide.getUUID())
                        && eris.getUUID().equals(f.eris.getUUID()), "Distinct instances reuse the identity slots");
                h.assertFalse(f.exit.tickAt(f.start + 2), "Broken handoff closes immediately");
                f.exit.close();
                h.assertTrue(next.owns(guide) && next.owns(eris) && !f.exit.owns(guide) && !f.exit.owns(eris)
                        && guide.position().equals(a) && eris.position().equals(b),
                        "Neither UUID lookup nor late cleanup may adopt, move or discard the new owners");
            }
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnDistance")
    public static void stepCannotStraddleTheTickingEdgeOrLoadAColdColumn(GameTestHelper h)
            throws ReflectiveOperationException {
        exercise(h, false, f -> {
            f.kept(0);
            var w = f.level;
            var hot = f.route.pass();
            h.assertTrue(JourneyReturn.hotSpan(w, new AABB(hot)), "Local footprint is hot");
            // Resolve the ticking boundary using only the entity-manager predicate, never a ticket.
            var edge = new BlockPos((hot.getX() & ~15) + 16, hot.getY(), hot.getZ());
            for (int i = 0; i < 64 && w.isPositionEntityTicking(edge); i++) edge = edge.east(16);
            h.assertTrue(w.isPositionEntityTicking(edge.west()) && !w.isPositionEntityTicking(edge),
                    "Fixture must span a real ticking boundary");
            var sweep = new AABB(edge.west()).minmax(new AABB(edge));
            h.assertFalse(JourneyReturn.hotSpan(w, sweep), "A step may not cross the hot edge");
            var cold = hot.east(1_000_000);
            var source = w.getChunkSource();
            int x = cold.getX() >> 4, z = cold.getZ() >> 4;
            h.assertTrue(source.getChunkNow(x, z) == null, "Unloaded control column");
            h.assertFalse(JourneyReturn.hotSpan(w, new AABB(cold)), "No cold collision query");
            h.assertFalse(JourneyParty.safe(w, f.guide, cold), "No cold step");
            h.assertTrue(source.getChunkNow(x, z) == null, "Checks never made a remote chunk available");
            f.kept(1);
        });
    }

    @GameTest(template = "empty", batch = "journeyReturnHidden", timeoutTicks = 2400)
    public static void hiddenReturnCanReleaseBothUuidSlots(GameTestHelper h) {
        new HiddenPair(h).begin();
    }

    /** The pad ticket belongs only to this isolated test. No player holds the remote chunk open. */
    private static final class HiddenPair implements GameTestListener {
        private static final TicketType<UUID> PAD = TicketType.create("jr_test_hidden_return", UUID::compareTo, 2380);
        private final UUID ticket = UUID.randomUUID();
        private final GameTestHelper h;
        private final ServerLevel level;
        private final BlockPos home;
        private final ChunkPos chunk;
        private final BlockPos pad;
        private JourneyReturn exit;
        private Mob guide, eris;
        private boolean held, done;

        HiddenPair(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            h.assertTrue(level.getServer() instanceof GameTestServer && level == level.getServer().overworld(),
                    "Only use a dedicated GameTest overworld");
            home = h.absolutePos(new BlockPos(7, 4, 7));
            chunk = new ChunkPos(home.offset(1_200_000, 0, 1_200_000));
            pad = chunk.getMiddleBlockPosition(220);
        }

        void begin() {
            h.testInfo.addListener(this);
            var source = level.getChunkSource();
            source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, chunk, 3, ticket, false);
            held = true;
            h.onEachTick(this::observe);
        }

        private void observe() {
            if (done) return;
            h.assertTrue(h.getTick() < 2350, exit == null ? "Remote pad never ticked" : "Originals never became hidden");
            if (exit == null) {
                if (!level.areEntitiesLoaded(chunk.toLong()) || !level.isPositionEntityTicking(pad)) return;
                handOff();
                unticket();
                return;
            }
            h.assertTrue(!guide.isRemoved() && !eris.isRemoved(), "Expected unsaved actors pending explicit cleanup");
            if (level.isPositionEntityTicking(pad) || level.getEntity(guide.getUUID()) != null
                    || level.getEntity(eris.getUUID()) != null) return;

            exit.close();
            h.assertTrue(guide.isRemoved() && eris.isRemoved(), "Release both hidden references");
            var man = ModContent.RUIJERD.get().create(level);
            var girl = ModContent.ROA_ERIS.get().create(level);
            h.assertTrue(man != null && girl != null, "Replacement factory");
            try {
                man.setUUID(guide.getUUID());
                girl.setUUID(eris.getUUID());
                SceneSite.place(man, home.west(2));
                SceneSite.place(girl, home.east(2));
                h.assertTrue(level.addFreshEntity(man) && level.addFreshEntity(girl),
                        "Both UUIDs must be reusable while the old chunk is still hidden");
                exit.close();
                h.assertTrue(level.getEntity(man.getUUID()) == man && level.getEntity(girl.getUUID()) == girl
                        && !level.isPositionEntityTicking(pad), "Retired handle left the new owners alone");
            } finally {
                if (level.getEntity(man.getUUID()) == man) man.discard();
                if (level.getEntity(girl.getUUID()) == girl) girl.discard();
            }
            done = true;
            h.succeed();
        }

        private void handOff() {
            var road = route(pad);
            var a = road.cover().below();
            var b = road.pass().below();
            h.assertTrue(level.getBlockState(a).is(Blocks.AIR) && level.getBlockState(b).is(Blocks.AIR),
                    "Use two empty pad cells");
            try {
                level.setBlock(a, Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(b, Blocks.STONE.defaultBlockState(), 2);
                DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                    try (var party = new JourneyParty(level)) {
                        h.assertTrue(party.settle(road.cover(), road.pass(), false), "Remote handoff pair");
                        guide = party.guide();
                        eris = party.eris();
                        exit = JourneyReturn.start(party, road);
                        h.assertTrue(exit != null && exit.owns(guide) && exit.owns(eris)
                                && !guide.shouldBeSaved() && !eris.shouldBeSaved(), "Both actors are transient");
                        // The temporary floor is removed before the ticket. Keep the pair in its chunk.
                        guide.setNoGravity(true);
                        eris.setNoGravity(true);
                    }
                });
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            } finally {
                level.setBlock(a, Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(b, Blocks.AIR.defaultBlockState(), 2);
            }
        }

        private void unticket() {
            if (!held) return;
            level.getChunkSource().removeRegionTicket(PAD, chunk, 3, ticket, false);
            held = false;
        }

        private void release() {
            done = true;
            try {
                if (exit != null) exit.close();
                // Also clean up the test fixture if the production close itself failed a check.
                if (guide != null && !guide.isRemoved() && guide.level() == level) guide.discard();
                if (eris != null && !eris.isRemoved() && eris.level() == level) eris.discard();
            } finally {
                unticket();
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) { release(); }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { release(); }
    }

    private static JourneyRoute route(BlockPos at) {
        return new JourneyRoute(at.west(100), at.west(96), at.west(60), at.west(61), at.west(62),
                at.west(2).north(2), at.east(2).north(2));
    }

    private record Scene(GameTestHelper h, ServerLevel level, BlockPos at, JourneyRoute route, ServerPlayer viewer,
                         ServerPlayer second, Runnable leaveSecond, JourneyReturn exit, Mob guide, RoaActor eris,
                         long start) {
        void kept(int elapsed) {
            h.assertTrue(exit.tickAt(start + elapsed) && exit.owns(guide) && exit.owns(eris),
                    "Return must retain the exact visible pair at tick " + elapsed);
        }

        void released(int elapsed) {
            h.assertFalse(exit.tickAt(start + elapsed), "Expected end of return at tick " + elapsed);
            h.assertTrue(guide.isRemoved() && eris.isRemoved() && level.getEntity(guide.getUUID()) == null
                    && level.getEntity(eris.getUUID()) == null, "No actor or UUID slot remains after release");
        }
    }

    private static void exercise(GameTestHelper h, boolean peer, Consumer<Scene> test)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(7, 4, 7));
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        var route = route(at);
        try (var host = new StoneTreantParty(h); var guest = new StoneTreantParty(h)) {
            for (var cell : BlockPos.betweenClosed(at.offset(-6, -1, -4), at.offset(6, 3, 4))) {
                saved.put(cell.immutable(), level.getBlockState(cell));
                level.setBlock(cell, (cell.getY() < at.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
            var viewer = host.add(at.east(2).south(3).getBottomCenter());
            var second = peer ? guest.add(route.cover().above(64).getBottomCenter()) : null;
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                try (var party = new JourneyParty(level)) {
                    h.assertTrue(party.settle(route.cover(), route.pass(), false), "Both actors at the pass");
                    var guide = party.guide();
                    var eris = party.eris();
                    try (var exit = JourneyReturn.start(party, route)) {
                        h.assertTrue(exit != null && exit.owns(guide) && exit.owns(eris), "Live handoff");
                        test.accept(new Scene(h, level, at, route, viewer, second, guest::close, exit, guide, eris,
                                level.getGameTime()));
                    }
                    h.assertTrue(guide.isRemoved() && eris.isRemoved() && level.getEntity(guide.getUUID()) == null
                            && level.getEntity(eris.getUUID()) == null, "No leaked identities");
                }
            });
        } finally {
            saved.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        h.succeed();
    }
}
