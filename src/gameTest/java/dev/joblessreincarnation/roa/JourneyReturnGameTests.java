package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the actual OPEN admission and original pair within one isolated GameTest server callback. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyReturnGameTests {
    @GameTest(template = "empty", batch = "journeyReturn")
    public static void bothWalkBackBeforeTheLastVisibleTick(GameTestHelper h) throws ReflectiveOperationException {
        check(h, 0, f -> {
            var a = f.guide.position();
            var b = f.eris.position();
            long start = f.level.getGameTime();
            try (var exit = f.start()) {
                f.party.close();
                h.assertTrue(exit.owns(f.guide) && exit.owns(f.eris) && !exit.owns(f.viewer)
                        && !f.party.owns(f.guide) && !f.party.owns(f.eris), "Only the return owns the original actors");
                h.assertTrue(exit.tick() && a.equals(f.guide.position()) && b.equals(f.eris.position()),
                        "Turning and issuing movement does not place either actor elsewhere");
                h.assertTrue(f.guide.getLookAngle().x < -.99 && f.eris.getLookAngle().x < -.99
                        && f.guide.getMoveControl().hasWanted() && f.eris.getMoveControl().hasWanted(),
                        "Both face the approach and have a real first step");
                // Tick the real mobs, not the world or the fixture clock. Never assign a position or velocity.
                for (int i = 1; i <= 10; i++) {
                    var oldA = f.guide.position();
                    var oldB = f.eris.position();
                    f.guide.tick();
                    f.eris.tick();
                    h.assertTrue(f.guide.position().distanceToSqr(oldA) < 1 && f.eris.position().distanceToSqr(oldB) < 1,
                            "Walking only, no snap");
                    h.assertTrue(exit.tickAt(start + i), "Visible pair remains present");
                }
                h.assertTrue(f.guide.getX() < a.x - .25 && f.eris.getX() < b.x - .25,
                        "Both game entities actually moved down the approach");
                h.assertTrue(exit.tickAt(start + 799) && !f.guide.isRemoved() && !f.eris.isRemoved(),
                        "Still in sight before the limit");
                h.assertFalse(exit.tickAt(start + 800), "Hard timeout even when watched");
                f.removed();
            }
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnSky")
    public static void exactlySixtyFourBlocksStillCountsForEitherActor(GameTestHelper h) throws ReflectiveOperationException {
        check(h, 64, f -> {
            try (var exit = f.start()) {
                h.assertTrue(f.viewer.distanceToSqr(f.eris) == 4096 && f.viewer.distanceToSqr(f.guide) > 4096,
                        "One actor exactly on the radius");
                h.assertTrue(exit.tick(), "A clear view on the radius still counts");
            }
            f.removed();
        });
    }

    @GameTest(template = "empty", skyAccess = true, batch = "journeyReturnSky")
    public static void observerInSameLevelOutsideBothRadiiDoesNotKeepThePair(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, 65, f -> {
            try (var exit = f.start()) {
                h.assertTrue(f.viewer.level() == f.level && f.viewer.distanceToSqr(f.eris) > 4096
                        && f.viewer.distanceToSqr(f.guide) > 4096, "Real connected but distant viewer");
                h.assertFalse(exit.tick(), "No nearby observer");
                f.removed();
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyReturn")
    public static void eitherActorInSightKeepsBothUntilOccluded(GameTestHelper h) throws ReflectiveOperationException {
        check(h, 0, f -> {
            try (var exit = f.start()) {
                for (int x = -6; x < 2; x++) for (int dy = 0; dy <= 3; dy++) {
                    f.level.setBlock(f.at.offset(x, dy, 0), Blocks.STONE.defaultBlockState(), 2);
                }
                h.assertTrue(!f.viewer.hasLineOfSight(f.guide) && f.viewer.hasLineOfSight(f.eris) && exit.tick(),
                        "One visible companion keeps both");
                for (int x = 2; x <= 6; x++) for (int dy = 0; dy <= 3; dy++)
                    f.level.setBlock(f.at.offset(x, dy, 0), Blocks.STONE.defaultBlockState(), 2);
                h.assertTrue(f.viewer.distanceToSqr(f.eris) < 4096 && !f.viewer.hasLineOfSight(f.eris),
                        "Both behind an actual wall, still within range");
                h.assertFalse(exit.tickAt(f.level.getGameTime() + 1), "No visible companions");
                f.removed();
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyReturn")
    public static void closeAllowsImmediateReuseWithoutStaleCleanup(GameTestHelper h) throws ReflectiveOperationException {
        check(h, 0, f -> {
            try (var exit = f.start(); var next = new JourneyParty(f.level)) {
                h.assertTrue(exit.tick(), "Visible before another group requests the companions");
                h.assertFalse(next.settle(f.route.cover(), f.route.pass(), false), "Cannot duplicate a returning pair");
                exit.close();
                f.removed();
                h.assertTrue(next.settle(f.route.cover(), f.route.pass(), false), "Release in the same tick");
                var guide = next.guide();
                var eris = next.eris();
                h.assertTrue(guide != f.guide && guide.getUUID().equals(f.guide.getUUID())
                        && eris != f.eris && eris.getUUID().equals(f.eris.getUUID()), "Same identities, different instances");
                exit.close();
                h.assertTrue(!exit.tick() && !exit.owns(guide) && !exit.owns(eris) && next.owns(guide) && next.owns(eris),
                        "A retired cleanup handle never acts on replacements");
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyReturn")
    public static void lastObserverDisconnectAndBrokenPairReleaseBoth(GameTestHelper h) throws ReflectiveOperationException {
        check(h, 0, f -> {
            try (var exit = f.start()) {
                h.assertTrue(exit.tick(), "Connected viewer of the departure");
                f.disconnect.run();
                h.assertFalse(exit.tickAt(f.level.getGameTime() + 1), "Disconnect retires the last observer");
                f.removed();
            }
            try (var next = new JourneyParty(f.level)) {
                h.assertTrue(next.settle(f.route.cover(), f.route.pass(), false), "Reacquire after release");
                var guide = next.guide();
                next.eris().discard();
                try (var rejected = JourneyReturn.start(next, f.route)) {
                    h.assertTrue(rejected == null && guide.isRemoved(), "No partial handoff or stranded guide");
                }
            }
        });
    }

    private record Stage(GameTestHelper h, ServerLevel level, BlockPos at, JourneyRoute route, ServerPlayer viewer,
                         JourneyParty party, Mob guide, RoaActor eris, Runnable disconnect) {
        JourneyReturn start() {
            var result = JourneyReturn.start(party, route);
            h.assertTrue(result != null && result.owns(guide) && result.owns(eris), "Real OPEN handoff required");
            return result;
        }

        void removed() {
            h.assertTrue(guide.isRemoved() && eris.isRemoved() && level.getEntity(guide.getUUID()) == null
                    && level.getEntity(eris.getUUID()) == null, "Neither live actor nor UUID slot remains");
        }
    }

    private static void check(GameTestHelper h, int height, Consumer<Stage> exercise) throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(7, 4, 7));
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        var route = new JourneyRoute(at.west(100), at.west(96), at.west(60), at.west(61), at.west(62),
                at.west(2).north(2), at.east(2).north(2));
        try (var seats = new StoneTreantParty(h)) {
            for (var pos : BlockPos.betweenClosed(at.offset(-6, -1, -4), at.offset(6, 3, 4))) {
                saved.put(pos.immutable(), level.getBlockState(pos));
                level.setBlock(pos, (pos.getY() < at.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
            var viewer = seats.add((height == 0 ? at.east(2).south(3) : route.pass().above(height)).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                try (var party = new JourneyParty(level)) {
                    h.assertTrue(party.settle(route.cover(), route.pass(), false), "Initial pair");
                    exercise.accept(new Stage(h, level, at, route, viewer, party, party.guide(), party.eris(), seats::close));
                }
            });
        } finally {
            saved.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        h.succeed();
    }

    private JourneyReturnGameTests() {}
}
