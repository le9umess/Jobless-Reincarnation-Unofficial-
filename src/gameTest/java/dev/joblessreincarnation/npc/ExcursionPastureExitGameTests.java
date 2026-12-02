package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionPastureExitGameTests {
    private enum Obstacle { NONE, WATER, CROP, BYSTANDER }
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template = "graduation_road", batch = "graduationPastureAxisExit", skyAccess = true, timeoutTicks = 1400)
    public static void originalHorseLeavesTheBarnEdgeOnItsOwnFeet(GameTestHelper h) { check(h, Obstacle.NONE); }

    @GameTest(template = "graduation_road", batch = "graduationPastureAxisWater", skyAccess = true, timeoutTicks = 1400)
    public static void waterAtTheOnlyExitKeepsThePairStill(GameTestHelper h) { check(h, Obstacle.WATER); }

    @GameTest(template = "graduation_road", batch = "graduationPastureAxisCrop", skyAccess = true, timeoutTicks = 1400)
    public static void liveCropsAtTheOnlyExitRemainUntouched(GameTestHelper h) { check(h, Obstacle.CROP); }

    @GameTest(template = "graduation_road", batch = "graduationPastureAxisBystander", skyAccess = true, timeoutTicks = 1400)
    public static void aBystanderCannotBePushedAsideToLeaveThePasture(GameTestHelper h) { check(h, Obstacle.BYSTANDER); }

    private static void check(GameTestHelper h, Obstacle obstacle) {
        var f = new ExcursionTestVillage(h);
        try {
            f.install();
            f.player("PastureWitness");
            var w = f.world;
            for (int x = -10; x <= 12; x++) for (int z = -6; z <= 14; z++) {
                var at = f.gate.offset(x, 0, z);
                w.setBlock(at.below(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                for (int y = 0; y < 4; y++) w.setBlock(at.above(y), Blocks.AIR.defaultBlockState(), FLAGS);
            }
            // Exact X/Z offsets of the #05 horse at pickup. The registered barn's southernmost
            // protected cell is local z=172. The narrow tutor waits on the public row z=173.
            Vec3 original = new Vec3(f.gate.getX() + 4.957794349938, f.gate.getY(), f.gate.getZ() - 2.459373808873);
            var pasture = f.gate.east(3).north(3);
            var ledger = ExcursionTravelData.get(w);
            ledger.pasture = pasture;
            ledger.setDirty();
            f.horse.pasture(pasture);
            f.horse.moveTo(original);
            f.horse.setOnGround(true);
            var id = UUID.randomUUID();
            h.assertTrue(ExcursionTravel.begin(w, id, f.teacher, f.horse), "The original horse and tutor begin at the registered pasture");
            f.teacher.moveTo(Vec3.atBottomCenterOf(f.gate.east(3).north(2)));
            f.teacher.setOnGround(true);
            var goal = f.gate.south(8);
            var south = original.add(0, 0, 1.25);
            var obstacleCell = BlockPos.containing(original).south(2);
            var barrierBase = Vec3.atBottomCenterOf(obstacleCell);
            class Walk implements Runnable {
                @Nullable ArmorStand bystander;
                boolean picked, cleared, resumed;
                long pauseAt = -1;
                @Nullable Vec3 held;
                int calls;
                Vec3 previous = original;

                void close() { if (bystander != null) bystander.discard(); f.close(); }

                @Override public void run() {
                    if (f.closed) return;
                    try {
                        if (!picked) {
                            var pickup = ExcursionTravel.pickup(w, id);
                            h.assertTrue(pickup != ExcursionTravel.Motion.BLOCKED, "The original pair can take the reins");
                            if (pickup != ExcursionTravel.Motion.ARRIVED) return;
                            picked = true;
                            h.assertTrue(f.horse.position().distanceToSqr(original) < 1e-6
                                            && f.horse.leaderId() == f.teacher.getId() && f.teacher.hasLineOfSight(f.horse)
                                            && ExcursionFeet.shortApproach(f.horse, south) != null
                                            && ExcursionFeet.shortApproach(f.horse, new Vec3(Math.ceil(original.x), original.y, Math.ceil(original.z))) == null,
                                    "From the recorded fractional hoofprint the monotonically southward sweep passes; the rounded native corner fails");
                            var nativePath = new GroundPathNavigation(f.horse,w).createPath(goal,0);
                            h.assertTrue(nativePath != null && nativePath.canReach() && !ExcursionFeet.safePath(f.horse,nativePath)
                                            && !ExcursionTravel.canWalkPrefix(w,goal),
                                    "A real rounded route exists but fails the protected first sweep; inspecting it cannot move the pair");
                            if (obstacle == Obstacle.WATER)
                                w.setBlock(obstacleCell.below(), Blocks.WATER.defaultBlockState(), FLAGS);
                            if (obstacle == Obstacle.CROP) {
                                w.setBlock(obstacleCell.below(), Blocks.FARMLAND.defaultBlockState(), FLAGS);
                                w.setBlock(obstacleCell, Blocks.WHEAT.defaultBlockState(), FLAGS);
                            }
                            if (obstacle == Obstacle.BYSTANDER) {
                                bystander = EntityType.ARMOR_STAND.create(w);
                                h.assertTrue(bystander != null, "Create the standing witness");
                                bystander.moveTo(barrierBase);
                                bystander.setNoGravity(true);
                                h.assertTrue(w.addFreshEntity(bystander), "The bystander occupies the actual exit");
                            }
                        }
                        long tick = w.getGameTime();
                        if (obstacle == Obstacle.NONE && pauseAt < 0 && !cleared
                                && f.horse.getZ() > original.z + .08 && f.horse.getBoundingBox().minZ < f.gate.getZ() - 2) {
                            pauseAt = tick;
                            held = f.horse.position();
                            f.viewer.moveTo(f.teacher.position().add(15,0,-4));
                        }
                        ExcursionTravel.Motion motion;
                        if (pauseAt >= 0 && tick - pauseAt < 100) {
                            h.assertTrue(GraduationExcursion.shouldWaitForStudent(f.teacher.position(),f.viewer.position(),goal)
                                            && f.horse.position().distanceToSqr(held) < 1e-10,
                                    "Waiting for the student holds the partially withdrawn real hoofprint");
                            ExcursionTravel.pause(w,id);
                            motion = ExcursionTravel.Motion.WAITING;
                        } else {
                            boolean firstResumedTick = pauseAt >= 0 && !resumed;
                            if (firstResumedTick) {
                                resumed = true;
                                f.viewer.moveTo(f.teacher.position().add(-3,0,0));
                                h.assertFalse(GraduationExcursion.shouldWaitForStudent(f.teacher.position(),f.viewer.position(),goal),
                                        "The student has rejoined the same outbound pair");
                            }
                            calls++;
                            motion = ExcursionTravel.walkWaypoint(w,id,goal);
                            if (firstResumedTick) {
                                for (int repeat=0;repeat<80;repeat++) {
                                    h.assertTrue(ExcursionTravel.walkWaypoint(w,id,goal) == ExcursionTravel.Motion.MOVING,
                                            "Several observations in this one active tick cannot consume the release budget");
                                }
                            }
                        }
                        Vec3 now = f.horse.position();
                        h.assertTrue(w.getEntity(f.horse.getUUID()) == f.horse && w.getEntity(f.teacher.getUUID()) == f.teacher
                                        && now.distanceTo(previous) < .55, "The same horse walks each tick without relocation");
                        if (!cleared && obstacle == Obstacle.NONE) {
                            h.assertTrue(Math.abs(now.x - original.x) <= 1e-6 && now.z >= previous.z - 1e-6,
                                    "Until the hoofprint clears the plot it stays on the measured axis: " + now + ", previous=" + previous);
                            var oldBox = f.horse.getDimensions(f.horse.getPose()).makeBoundingBox(previous);
                            var currentBox = f.horse.getBoundingBox();
                            var swept = oldBox.minmax(currentBox);
                            h.assertTrue(ExcursionFeet.standing(f.horse) && w.noCollision(f.horse,swept)
                                            && !w.containsAnyLiquid(swept) && ExcursionFeet.cropFreeTravel(w,swept,Vec3.ZERO),
                                    "Each actual tick keeps dry supported feet and real collision clearance");
                            for (int x=Math.max(f.gate.getX()+2,(int)Math.floor(swept.minX)); x<=Math.min(f.gate.getX()+17,(int)Math.floor(swept.maxX)); x++)
                                for (int z=Math.max(f.gate.getZ()-18,(int)Math.floor(swept.minZ)); z<=Math.min(f.gate.getZ()-3,(int)Math.floor(swept.maxZ)); z++)
                                    h.assertTrue(overlap(currentBox,x,z) <= overlap(oldBox,x,z)+1e-6,
                                            "No protected barn column receives new or deeper contact at " + x + "," + z);
                            cleared = f.horse.getBoundingBox().minZ >= f.gate.getZ() - 2;
                            if (cleared) {
                                h.assertTrue(calls >= 160 && motion != ExcursionTravel.Motion.ARRIVED && f.horse.onGround(),
                                        "A genuinely exhausted departure preceded the physical release; the distant waypoint is still owed");
                            }
                        }
                        if (obstacle == Obstacle.NONE) {
                            h.assertTrue(motion != ExcursionTravel.Motion.BLOCKED,
                                    "The checked short release and the original waypoint must be attainable: calls=" + calls + ", horse=" + now);
                            if (motion == ExcursionTravel.Motion.ARRIVED) {
                                h.assertTrue(cleared && resumed && tick - pauseAt >= 100
                                                && ExcursionFeet.near(f.teacher, goal) && f.teacher.distanceToSqr(f.horse) <= 16,
                                        "After a hundred paused world ticks the same pair delivers the original waypoint");
                                close(); h.succeed(); return;
                            }
                        } else {
                            h.assertTrue(now.distanceToSqr(original) < .01 && motion != ExcursionTravel.Motion.ARRIVED,
                                    "The obstructed escape leaves the original horse at its registered edge");
                            if (motion == ExcursionTravel.Motion.BLOCKED) {
                                h.assertTrue(calls >= 160, "The normal route was physically attempted before the special exit");
                                if (obstacle == Obstacle.CROP)
                                    h.assertTrue(w.getBlockState(obstacleCell).is(Blocks.WHEAT)
                                                    && w.getBlockState(obstacleCell.below()).is(Blocks.FARMLAND), "The crop and soil survive");
                                if (obstacle == Obstacle.WATER)
                                    h.assertTrue(w.getBlockState(obstacleCell.below()).is(Blocks.WATER), "Water remains in the blocked lane");
                                if (bystander != null)
                                    h.assertTrue(bystander.position().distanceToSqr(barrierBase) < .01, "The bystander remains in place");
                                close(); h.succeed(); return;
                            }
                        }
                        previous = now;
                    } catch (RuntimeException | Error e) { close(); throw e; }
                }
            }
            var walk = new Walk();
            h.onEachTick(walk);
            h.runAfterDelay(1370, () -> {
                if (f.closed) return;
                Vec3 at = f.horse.position();
                walk.close();
                h.fail("Pasture release timed out: obstacle=" + obstacle + ", calls=" + walk.calls + ", horse=" + at);
            });
        } catch (RuntimeException | Error e) { f.close(); throw e; }
    }

    private static double overlap(AABB box,int x,int z) {
        return Math.max(0,Math.min(box.maxX,x+1)-Math.max(box.minX,x))
                * Math.max(0,Math.min(box.maxZ,z+1)-Math.max(box.minZ,z));
    }
}
