package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MeadowApproachFrontierGameTests {
    private static final TicketType<ChunkPos> FIXTURE =
            TicketType.create("jr_meadow_reverse_frontier", Comparator.comparingLong(ChunkPos::toLong), 6000);
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private enum Stage { PREPARE, COOL_WEST, REOPEN_WEST, DONE }

    @GameTest(template = "empty", batch = "graduationMeadowReverseFrontier", timeoutTicks = 6000)
    public static void westBankCanBeTheOnlyWayToAnEasternField(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var origin = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        var eastBank = new ChunkPos(origin.x + 96, origin.z + 64);
        var westBank = new ChunkPos(eastBank.x - 1, eastBank.z);
        var start = new BlockPos(eastBank.getMinBlockX() + 3, world.getMaxBuildHeight() - 4, eastBank.getMiddleBlockZ());
        var goal = start.east(32);
        var bounds = new AABB(start.offset(-8, 0, -11)).minmax(new AABB(start.offset(35, 0, 11)));
        var east = new ArrayList<ChunkPos>();
        var west = new ArrayList<ChunkPos>();
        for (int z = -1; z <= 1; z++) {
            west.add(new ChunkPos(westBank.x, westBank.z + z));
            for (int x = 0; x <= 2; x++) east.add(new ChunkPos(eastBank.x + x, eastBank.z + z));
        }

        class Fixture implements Runnable {
            Stage stage = Stage.PREPARE;
            MeadowApproach reopened;

            void close() {
                if (stage == Stage.DONE) return;
                tickets(world, east, false);
                tickets(world, west, false);
                stage = Stage.DONE;
            }

            @Override public void run() {
                if (stage == Stage.DONE) return;
                try {
                    switch (stage) {
                        case PREPARE -> {
                            if (!NpcLoadedChunks.ready(world, bounds)) return;
                            for (int x = -8; x <= 35; x++) for (int z = -11; z <= 11; z++) {
                                var feet = start.offset(x, 0, z);
                                world.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                                for (int y = feet.getY(); y < world.getMaxBuildHeight(); y++)
                                    world.setBlock(feet.atY(y), Blocks.AIR.defaultBlockState(), FLAGS);
                            }
                            // All eight neighbours of the four-block lattice are known water.
                            for (int dx = -4; dx <= 4; dx += 4) for (int dz = -4; dz <= 4; dz += 4)
                                if (dx != 0 || dz != 0)
                                    world.setBlock(start.offset(dx, -1, dz), Blocks.WATER.defaultBlockState(), FLAGS);
                            var trapped = new MeadowApproach(start, goal, Set.of(), null);
                            trapped.survey(world);
                            h.assertTrue(trapped.failed() && !trapped.budgetLimited() && !trapped.needsExploration() && trapped.explorationTarget() == null,
                                    "Known water on all sides is a real failure");
                            // Leave the same five water columns on the east side in both runs.
                            for (int dz = -4; dz <= 4; dz += 4)
                                world.setBlock(start.offset(-4, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                            tickets(world, west, false);
                            stage = Stage.COOL_WEST;
                        }
                        case COOL_WEST -> {
                            if (west.stream().anyMatch(p -> world.getChunkSource().getChunkNow(p.x, p.z) != null)) return;
                            h.assertTrue(NpcLoadedChunks.ready(world, new AABB(start))
                                    && NpcLoadedChunks.ready(world, new AABB(goal)), "Both ends remain loaded");
                            var cold = new MeadowApproach(start, goal, Set.of(), null);
                            cold.survey(world);
                            var missing = cold.explorationTarget();
                            h.assertTrue(cold.failed() && !cold.budgetLimited() && cold.next() == null && cold.needsExploration()
                                            && start.west(4).equals(missing),
                                    "The guide points into the missing western column, away from the eastern field");
                            h.assertTrue(world.getChunkSource().getChunkNow(westBank.x, westBank.z) == null,
                                    "Surveying did not load the west bank");
                            tickets(world, west, true);
                            reopened = new MeadowApproach(start, goal, Set.of(), null);
                            stage = Stage.REOPEN_WEST;
                        }
                        case REOPEN_WEST -> {
                            if (!NpcLoadedChunks.ready(world, bounds)) return;
                            reopened.survey(world);
                            BlockPos leg = reopened.next();
                            if (leg == null && !reopened.failed()) return;
                            boolean wentWest = false, reached = false;
                            while (leg != null) {
                                wentWest |= leg.getX() < start.getX();
                                reached |= GraduationField.horizontalDistanceSquared(leg, goal) <= 7 * 7;
                                leg = reopened.next();
                            }
                            h.assertTrue(wentWest && reached && !reopened.budgetLimited() && !reopened.needsExploration() && reopened.explorationTarget() == null,
                                    "Replanning on the same ground takes the western detour and reaches the eastern approach");
                            close();
                            h.succeed();
                        }
                        case DONE -> { }
                    }
                } catch (RuntimeException | Error e) { close(); throw e; }
            }
        }
        var fixture = new Fixture();
        tickets(world, east, true);
        tickets(world, west, true);
        h.onEachTick(fixture);
        h.runAfterDelay(5970, () -> {
            if (fixture.stage == Stage.DONE) return;
            var stage = fixture.stage;
            fixture.close();
            h.fail("The western frontier fixture timed out during " + stage);
        });
    }

    @GameTest(template = "graduation_road", batch = "graduationMeadowExteriorBudget", rotationSteps = 1, skyAccess = true, timeoutTicks = 1500)
    public static void confirmedExteriorLegUsesTheCoarseGridAndKeepsACappedRoute(GameTestHelper h) {
        // The empty template measures 42 by 161. Run east along its long axis, clear of both
        // the GameTest barrier and any neighbouring test structure.
        var arena = h.getBounds();
        var gate = BlockPos.containing(arena.minX + 45, h.absolutePos(new BlockPos(0, 1, 0)).getY(), arena.minZ + 9);
        var f = new ExcursionTestVillage(h, gate);
        try {
            f.install();
            f.player("ExteriorField");
            var w = f.world;
            var perimeter = new MeadowScoutRoute(f.gate);
            // The gate is eight blocks inside the saved south edge. Aim for the actual exterior
            // exit so a native navigator finishing one block shy is still outside the buffer.
            var startMark = perimeter.toward(f.gate, f.gate.south(40)).atY(f.gate.getY());
            var lane = new AABB(startMark.offset(-8, 0, -4)).minmax(new AABB(startMark.offset(44, 0, 4)));
            h.assertTrue(arena.minX + 2 < lane.minX && lane.maxX < arena.maxX - 2
                            && arena.minZ + 2 < lane.minZ && lane.maxZ < arena.maxZ - 2,
                    "The complete forty-block runway and its collision halo fit inside the template: " + lane + ", " + arena);
            for (int x = -8; x <= 44; x++) for (int z = -4; z <= 4; z++) {
                var feet = startMark.offset(x, 0, z);
                w.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                for (int y = 0; y <= 4; y++) w.setBlock(feet.above(y), Blocks.AIR.defaultBlockState(), FLAGS);
            }
            var id = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w, id, f.teacher, f.horse), "The original pair can leave the gate");
            class Walk implements Runnable {
                boolean picked;

                @Override public void run() {
                    if (f.closed) return;
                    try {
                        if (!NpcLoadedChunks.ready(w, lane)) return;
                        if (!picked) {
                            var pickup = ExcursionTravel.pickup(w, id);
                            h.assertTrue(pickup != ExcursionTravel.Motion.BLOCKED, "The original horse can join");
                            picked = pickup == ExcursionTravel.Motion.ARRIVED;
                            return;
                        }
                        var walking = ExcursionTravel.walkWaypoint(w, id, startMark);
                        h.assertTrue(walking != ExcursionTravel.Motion.BLOCKED, "The pair can reach the exterior lane");
                        if (walking != ExcursionTravel.Motion.ARRIVED) return;

                        var start = f.teacher.blockPosition();
                        var goal = start.east(40);
                        var village = ExcursionTravel.villageWalk(w);
                        h.assertTrue(village != null, "The original pair is leading on the live trip");
                        h.assertTrue(village.nearSideApproach(start, goal),
                                "The exterior leg stays in the village neighbourhood: gate=" + f.gate + ", start=" + start + ", goal=" + goal);
                        h.assertTrue(perimeter.open(start, goal),
                                "The entire exterior leg clears the reserved box: exit=" + startMark + ", start=" + start + ", goal=" + goal);
                        for (int dx = 0; dx <= 40; dx++) {
                            var at = start.east(dx);
                            var surface = GraduationField.surface(w, at.getX(), at.getZ());
                            h.assertTrue(at.getY() == startMark.getY() && at.equals(surface)
                                            && w.getBlockState(at.below()).is(Blocks.GRASS_BLOCK),
                                    "The loaded runway has a dry level foot at each column: start=" + start + ", goal=" + goal
                                            + ", column=" + at + ", surface=" + surface + ", floor=" + w.getBlockState(at.below()));
                        }
                        var exterior = new MeadowApproach(start, goal, Set.of());
                        exterior.survey(w);
                        BlockPos last = start, next;
                        while ((next = exterior.next()) != null) last = next;
                        if (GraduationField.horizontalDistanceSquared(last, goal) > 49)
                            h.fail("The default planner crosses forty dry blocks in one sixteen-node survey: start=" + start
                                    + ", goal=" + goal + ", lastLeg=" + last + ", laneFull=" + NpcLoadedChunks.ready(w, lane)
                                    + ", " + plannerState(exterior));

                        var capped = new MeadowApproach(start, goal, Set.of(), 4);
                        capped.survey(w);
                        h.assertTrue(capped.failed() && capped.budgetLimited() && !capped.needsExploration()
                                        && capped.explorationTarget() == null && capped.next() == null,
                                "An unexpanded dry route has its own budget outcome");
                        var prefix = capped.shortPrefix(p -> ExcursionTravel.canWalkPrefix(w, p));
                        h.assertTrue(prefix != null && prefix.getX() >= start.getX() + 3
                                        && capped.shortPrefix(p -> true) == null,
                                "Both native navigators accept a forward prefix, offered once per capped plan");
                        var denied = new MeadowApproach(start, goal, Set.of(), 4);
                        denied.survey(w);
                        h.assertTrue(denied.shortPrefix(p -> false) == null && denied.budgetLimited()
                                        && !denied.needsExploration(),
                                "A denied native prefix leaves the budget outcome intact for temporary reselection");
                        f.close();
                        h.succeed();
                    } catch (RuntimeException | Error e) { f.close(); throw e; }
                }
            }
            h.onEachTick(new Walk());
            h.runAfterDelay(1470, () -> {
                if (f.closed) return;
                var actual = f.teacher.blockPosition();
                f.close();
                h.fail("The original pair did not reach the exterior budget fixture: gate=" + gate + ", exit=" + startMark
                        + ", tutor=" + actual + ", laneFull=" + NpcLoadedChunks.ready(w, lane));
            });
        } catch (RuntimeException | Error e) { f.close(); throw e; }
    }

    @GameTest(template = "graduation_road", batch = "graduationMeadowDetourPrefix", skyAccess = true)
    public static void shortPlansDoNotSendThePairBackIntoAWaterPocket(GameTestHelper h) {
        var w = h.getLevel();
        var localStart = new BlockPos(11, 6, 125);
        var start = h.absolutePos(localStart);
        var goal = start.offset(14, 0, -105);
        // Two five-wide banks join only to the south. The eastern bank then runs north to the
        // field. The first fourteen blocks of the complete route head away from the field.
        for (int x = -4; x <= 18; x++) for (int z = -109; z <= 20; z++) {
            boolean westBank = Math.abs(x) <= 2 && z >= -1 && z <= 18;
            boolean bridge = x >= -2 && x <= 16 && z >= 14 && z <= 18;
            boolean eastBank = Math.abs(x - 14) <= 2 && z >= -107 && z <= 18;
            var ground = westBank || bridge || eastBank ? Blocks.GRASS_BLOCK : Blocks.WATER;
            w.setBlock(start.offset(x, -1, z), ground.defaultBlockState(), FLAGS);
        }
        var layout = BuenaVillageLayout.load(w.getServer().getResourceManager(), w.getStructureManager());
        var survey = new MeadowVillageGround(GraduationFieldGameTests.village(h, start.south(340)), layout);
        var tutor = h.spawn(ModContent.ROXY_TUTOR.get(), localStart);
        var horse = h.spawn(ModContent.CARAVAGGIO.get(), localStart.east(1));
        tutor.setOnGround(true);
        horse.setOnGround(true);
        try {
            var reverse = start.south(10);
            boolean tutorCanReverse = ExcursionWalker.canReachFootstep(tutor, reverse);
            boolean horseCanReverse = ExcursionWalker.canReachFootstep(horse, reverse);
            h.assertTrue(tutorCanReverse && horseCanReverse,
                    "Both native navigators can walk the tempting reverse leg on the west bank: target=" + reverse
                            + ", tutor=" + tutor.position() + ", tutorCanReach=" + tutorCanReverse
                            + ", horse=" + horse.position() + ", horseCanReach=" + horseCanReverse);
            var detour = new MeadowApproach(start, goal, Set.of(), survey);
            double initialDistance = Math.sqrt(GraduationField.horizontalDistanceSquared(start, goal));
            int planningCalls = 0;
            BlockPos firstLeg = null, lastLeg = null;
            for (; planningCalls < 90 && firstLeg == null; planningCalls++) {
                detour.survey(w);
                firstLeg = detour.next();
                if (firstLeg != null) {
                    lastLeg = firstLeg;
                    BlockPos leg;
                    while ((leg = detour.next()) != null) lastLeg = leg;
                } else {
                    // Even a navigator that accepts every point must never be asked to reverse
                    // for a disposable plan. Only the complete route may round this bend.
                    var prefix = detour.shortPrefix(p -> {
                        double gain = initialDistance - Math.sqrt(GraduationField.horizontalDistanceSquared(p, goal));
                        h.assertTrue(gain >= 3, "An unfinished plan would restart farther from the field: from="
                                + start + ", candidate=" + p + ", gain=" + gain + ", " + plannerState(detour));
                        return true;
                    });
                    h.assertTrue(prefix == null && !detour.failed(), "Keep searching from the pocket until its detour is known");
                }
            }
            h.assertTrue(planningCalls >= 12 && firstLeg != null && firstLeg.getZ() > start.getZ()
                            && GraduationField.horizontalDistanceSquared(firstLeg, goal) > initialDistance * initialDistance
                            && GraduationField.horizontalDistanceSquared(lastLeg, goal) <= 49,
                    "The complete, initially southbound route rounds the water and reaches the northern field after multiple prefix windows");

            var clearStart = start.offset(14, 0, 16);
            var straight = new MeadowApproach(clearStart, goal, Set.of(), survey);
            BlockPos forward = null;
            for (int i = 0; i < 30 && forward == null; i++) {
                straight.survey(w);
                h.assertTrue(straight.next() == null && !straight.failed(), "Check the clear bank before the full route completes");
                forward = straight.shortPrefix(p -> true);
            }
            h.assertTrue(forward != null && forward.getZ() <= clearStart.getZ() - 3,
                    "An unfinished plan still offers a genuinely forward prefix on the eastern bank");
            h.succeed();
        } finally {
            tutor.discard();
            horse.discard();
        }
    }

    private static String plannerState(MeadowApproach planner) {
        try {
            var head = ((Queue<?>) field(planner, "pending")).peek();
            var advanced = field(planner, "advanced");
            return "spacing=" + field(planner, "spacing") + ", visits=" + field(planner, "visits")
                    + ", closest=" + (advanced == null ? null : field(advanced, "feet"))
                    + ", nextNode=" + (head == null ? null : field(head, "feet"))
                    + ", frontier=" + planner.explorationTarget() + ", budgetLimited=" + planner.budgetLimited();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Unable to read planner state for the failed fixture", e);
        }
    }

    private static Object field(Object value, String name) throws ReflectiveOperationException {
        var field = value.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(value);
    }

    private static void tickets(ServerLevel world, List<ChunkPos> chunks, boolean add) {
        for (var chunk : chunks) {
            if (add) world.getChunkSource().addRegionTicket(FIXTURE, chunk, 0, chunk);
            else world.getChunkSource().removeRegionTicket(FIXTURE, chunk, 0, chunk);
        }
    }
}
