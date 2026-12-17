package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Native, local fixtures on the empty template. Never rebind the test server's world or resident ledger. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaRampartGameTests {
    private static Vec3 feet(BlockPos at) { return Vec3.atBottomCenterOf(at); }

    private static AABB body(Vec3 at) {
        return new AABB(at.x-.34, at.y, at.z-.34, at.x+.34, at.y+1.95, at.z+.34);
    }

    @GameTest(template = "empty", batch = "roaRampart")
    public static void savedEditionProtectsTheWalkButNotTheStreet(GameTestHelper h) {
        for (var shift : List.of(BlockPos.ZERO, new BlockPos(-4096, -8, 340))) {
            var old = RoaRoutesGameTests.sample(shift);
            h.assertTrue(RoaRampart.of(null) == null && RoaRampart.of(old) == null,
                    "Missing environment and original template decisions leave actors alone");
            var wall = RoaRampart.of(new RoaEnvironment(old.layoutVersion(), old.worldSeed(), old.villageId(),
                    old.villageOriginX(), old.villageOriginZ(), old.villageLayoutVersion(), old.villageLayoutHash(),
                    old.landmarks(), 2));
            var city = old.landmarks().at("city_origin");
            int columns = 0;
            for (int x=0; x<44; x++) for (int z=72; z<=134; z++)
                if (wall.blocks(body(feet(city.offset(x,47,z))))) columns++;
            h.assertValueEqual(columns, 1016, "Rev02 plus three reachable stone caps");
            for (int x=0; x<=20; x++) for (int z=84; z<=90; z++) for (int y=4; y<=9; y++)
                h.assertFalse(wall.blocks(body(feet(city.offset(x,y,z)))), "Keep the entire arch clear at street level");
            for (var local : List.of(new BlockPos(21,4,92),new BlockPos(22,4,91),new BlockPos(24,4,92),
                    new BlockPos(20,4,81), new BlockPos(20,5,108))) {
                h.assertFalse(wall.blocks(body(feet(city.offset(local)))), "Foot height, not head height at " + local);
            }
            for (var local : List.of(new BlockPos(21,4,93),new BlockPos(22,4,93),new BlockPos(7,16,87),
                    new BlockPos(17,16,87),new BlockPos(17,14,113),new BlockPos(37,16,128),
                    new BlockPos(28,13,115),new BlockPos(30,13,117),new BlockPos(34,15,120))) {
                h.assertTrue(wall.blocks(body(feet(city.offset(local)))), "Exclude " + local);
            }
            for (int x : new int[]{21,22}) {
                var tread = feet(city.offset(x,4,94));
                h.assertTrue(!wall.blocks(body(tread)) && wall.blocks(body(tread.add(0,.5,0))),
                        "The low part of the first stair is already upstairs");
            }
            var front = feet(city.offset(22,4,92));
            var beside = feet(city.offset(23,4,93));
            h.assertTrue(!wall.blocks(body(beside)) && wall.blocks(body(front.add(0,0,.25)))
                    && wall.crosses(front, beside, .68) && wall.crosses(beside, front, .68),
                    "A shortcut can clip the open gate between two unrestricted centres");
            h.assertFalse(wall.crosses(feet(city.offset(-8,4,87)), feet(city.offset(24,4,87)), 2.375),
                    "West avenue and coach stop remain below the lookout");
        }
        h.succeed();
    }

    private static void floor(ServerLevel w, BlockPos p) {
        w.setBlock(p.below(), Blocks.STONE.defaultBlockState(), 2);
        w.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
        w.setBlock(p.above(), Blocks.AIR.defaultBlockState(), 2);
    }

    private static boolean enters(Path path, Mob mob, RoaRampart wall) {
        var from = mob.position();
        for (int i=path.getNextNodeIndex(); i<path.getNodeCount(); i++) {
            var next = path.getEntityPosAtNode(mob,i);
            if (wall.crosses(from,next,mob.getBbWidth())) return true;
            from = next;
        }
        return false;
    }

    @GameTest(template = "empty", batch = "roaRampart")
    public static void openGatesAreExcludedOnBothSearchAndRecomputation(GameTestHelper h) {
        var world = h.getLevel();
        var gate = h.absolutePos(new BlockPos(7,2,7));
        var wall = new RoaRampart(gate.offset(-21,-4,-93));
        for (var p : BlockPos.betweenClosed(gate.offset(-4,0,-4),gate.offset(4,0,4))) floor(world,p);
        // A flat lower corridor beyond the two gates has a legal detour around them.
        for (var p : List.of(gate,gate.east()))
            world.setBlock(p, Blocks.DARK_OAK_FENCE_GATE.defaultBlockState()
                    .setValue(FenceGateBlock.FACING,Direction.SOUTH).setValue(FenceGateBlock.OPEN,true), 2);
        var resident = ModContent.TOWNSFOLK.get().create(world);
        resident.setPlacement("roa", "coach_02", 0);
        var guide = ModContent.ROA_GHISLAINE.get().create(world);
        var goal = gate.south(2);
        var paused = new java.util.ArrayList<RoaRampartNavigation>();
        h.runAfterDelay(22, () -> {
            for (Mob mob : List.of(resident,guide)) {
                mob.moveTo(feet(gate.north(2)));
                mob.setOnGround(true);
                var ordinary = new GroundPathNavigation(mob,world).createPath(goal,0);
                h.assertTrue(ordinary != null && ordinary.canReach() && enters(ordinary,mob,wall),
                        "Control: vanilla can walk through an open fence gate");
                var nav = new RoaRampartNavigation(mob,world,wall);
                h.assertFalse(nav.moveTo(ordinary,1), "Reject an already-built unsafe path");
                h.assertTrue(nav.createPath(gate,1) == null, "Do not approach a forbidden goal by a partial route");
                var safe = nav.createPath(goal,0);
                h.assertTrue(safe != null && safe.canReach() && !enters(safe,mob,wall) && nav.moveTo(safe,1),
                        "The safe detour remains available");
                nav.recomputePath();
                var again = nav.getPath();
                h.assertTrue(again != null && again != safe && again.canReach() && !enters(again,mob,wall),
                        "A new search cannot silently restore the shortcut");
                nav.recomputePath();
                nav.stop();
                paused.add(nav);
            }
        });
        h.runAfterDelay(44, () -> {
            h.assertValueEqual(paused.size(), 2, "Both actors exercised the real path finder");
            for (var nav : paused) {
                nav.tick();
                h.assertTrue(nav.isDone(), "Pausing cannot reissue a delayed chase after the cooldown");
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "roaRampart")
    public static void regroupSkipsTheLandingAndKeepsTheStreet(GameTestHelper h) {
        var world = h.getLevel();
        var guide = ModContent.ROA_GHISLAINE.get().create(world);
        var landing = h.absolutePos(new BlockPos(6,2,6));
        var wall = new RoaRampart(landing.offset(-22,-10,-101));
        for (var p : BlockPos.betweenClosed(landing.offset(-1,0,-1),landing.offset(1,0,1))) floor(world,p);
        h.assertValueEqual(SceneSite.safeSpot(world,guide,landing,1,null),landing,
                "The original scene could place a companion on this full floor");
        h.assertTrue(SceneSite.safeSpot(world,guide,landing,1,wall)==null,
                "Reject all candidates, not just the first choice");
        var street = new RoaRampart(landing.offset(-21,-4,-93));
        var waiting = SceneSite.safeSpot(world,guide,landing,1,street);
        h.assertTrue(waiting != null && !waiting.equals(landing) && !street.blocks(body(feet(waiting))),
                "When a gate is blocked the companion can stand on a legal street cell");
        world.setBlock(landing.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
        h.assertTrue(SceneSite.safeSpot(world,guide,landing,0,null)==null, "Normal ground safety is still required");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaRampart")
    public static void companionsWaitBelowThenRejoinOnTheSameLeg(GameTestHelper h) {
        var w = h.getLevel();
        var step = h.absolutePos(new BlockPos(2,3,2));
        var city = step.offset(-21,-5,-94);
        var wall = new RoaRampart(city);
        var entrance = city.offset(21,4,92);
        var near = h.absolutePos(new BlockPos(8,2,4));
        var far = h.absolutePos(new BlockPos(15,2,15));
        for (var p : BlockPos.betweenClosed(entrance.west(),entrance.offset(3,0,2))) floor(w,p);
        for (var p : List.of(near,far,step,step.east(),step.offset(1,0,1))) floor(w,p);
        var eris = ModContent.ROA_ERIS.get().create(w);
        var guide = ModContent.ROA_GHISLAINE.get().create(w);
        eris.moveTo(feet(near));
        guide.moveTo(feet(far));
        try (var owner = new BanquetGameTests.Guest(w,feet(step))) {
            h.assertTrue(w.addFreshEntity(eris) && w.addFreshEntity(guide), "Both outing companions are present");
            h.assertTrue(guide.distanceToSqr(owner)>18*18 && eris.distanceToSqr(owner)>3.2*3.2
                    && eris.distanceToSqr(owner)<18*18, "Exercise catch-up and normal pursuit on the same tick");
            var outing = new RoaEvent(owner,city,eris,guide) {
                @Override void open(RoaActor speaker) {}
            };
            var goal = SceneSite.NORTH;
            outing.go(goal, () -> h.fail("Visiting the wall cannot complete a journey"));
            long start = (w.getGameTime()/12+1)*12;
            outing.walk(start,wall);
            owner.stand(feet(entrance));
            owner.setOnGround(false);
            outing.walk(start+48,wall);
            h.assertTrue(guide.position().equals(feet(far)) && eris.position().equals(feet(near))
                    && guide.getNavigation().isDone() && eris.getNavigation().isDone(),
                    "No pursuit, safeSpot relocation or airborne resume");
            owner.setOnGround(true);
            outing.walk(start+96,wall);
            h.assertTrue(guide.position().closerThan(owner.position(),4) && !wall.blocks(guide.getBoundingBox())
                    && !guide.getBoundingBox().intersects(owner.getBoundingBox())
                    && guide.getNavigation().isDone(), "Rejoin once on free ground, without issuing a second chase");
            // Ticks divisible by twelve also run the six-tick overlap check. Resolve it once.
            var shared = h.absolutePos(new BlockPos(14,2,14));
            floor(w,shared);
            floor(w,shared.east());
            eris.moveTo(feet(shared));
            guide.moveTo(feet(shared));
            outing.walk(start+108,wall);
            h.assertTrue(eris.position().equals(feet(shared)) && guide.position().equals(feet(shared.east())),
                    "A side step and a long catch-up must not both fire on one tick");
            var route = owner.received.stream().filter(RoaWaypointPayload.class::isInstance)
                    .map(RoaWaypointPayload.class::cast).toList();
            h.assertTrue(!route.isEmpty() && route.stream().allMatch(p -> !p.clear()
                    && p.target().equals(goal.destination(city)) && p.sessionId().equals(route.getFirst().sessionId())),
                    "No route to the tower or extra reservation replaces the original destination");
        } finally {
            guide.discard();
            eris.discard();
        }
        h.succeed();
    }

    private RoaRampartGameTests() {}
}
