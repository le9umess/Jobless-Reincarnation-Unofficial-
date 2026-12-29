package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.Plan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FireLookoutGameTests {
    @GameTest(template = "empty", batch = "storyCamp")
    public static void keepBothShouldersBehindTheLeaderOnEveryBearing(GameTestHelper h) {
        var stop = new BlockPos(7752, 82, -2999);
        for (var dir : Direction.Plane.HORIZONTAL) {
            var axis = Vec3.atLowerCornerOf(dir.getNormal());
            Vec3 viewer = stop.getBottomCenter().subtract(axis.scale(5.83));
            Vec3 guide = stop.getBottomCenter().subtract(axis.scale(1.23));
            var options = FireLookout.shoulders(viewer, guide, stop, axis);
            var left = new Vec3(axis.z, 0, -axis.x);
            h.assertTrue(options.size() >= 2, "Both sides available");
            for (int n = 0; n < 2; n++) {
                var seat = options.get(n).getBottomCenter();
                Vec3 d = seat.subtract(viewer);
                h.assertTrue(Math.abs(d.dot(axis)) < .5 && d.dot(left) == (n == 0 ? 2 : -2)
                        && d.y == 0 && FireEscort.within(seat, stop, 7), "Stand beside the viewer on either side");
            }
            for (var p : FireLookout.shoulders(viewer, viewer, stop, axis)) {
                var delta = p.getBottomCenter().subtract(viewer);
                h.assertTrue(Math.abs(delta.dot(left)) >= 1.25 && delta.dot(axis) < .5, "Degenerate sight uses road");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCampWalk", timeoutTicks = 210)
    public static void aLiveLookoutWalksOverAStepSignalsAndReturnsToAnUnmovedOwner(GameTestHelper h) {
        var level = h.getLevel();
        var stop = h.absolutePos(new BlockPos(7, 4, 6));
        var cells = new ArrayList<BlockPos>();
        var before = new LinkedHashMap<BlockPos, BlockState>();
        for (int x = -7; x <= 10; x++) {
            var at = stop.offset(x, x >= 2 ? 1 : 0, 0);
            cells.add(at);
            if (x > 7) continue;
            for (int z = -3; z <= 3; z++) for (int dy = -1; dy <= 3; dy++) {
                var cell = at.offset(0, dy, z);
                before.put(cell, level.getBlockState(cell));
                level.setBlock(cell, (dy < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
        }
        var route = new Plan(cells, 7, 16);
        var feet = stop.west(6).getBottomCenter().add(.17, 0, 0);
        var owner = new CampLessonProbe(level, feet);
        var girl = CampLessonProbe.companion(level, stop.west(4).getBottomCenter());
        var man = ModContent.RUIJERD.get().create(level);
        var home = stop.west().getBottomCenter();
        man.moveTo(home);
        man.setOnGround(true);
        girl.campPose(CampPose.STAND);
        h.assertTrue(level.addFreshEntity(man), "Guide admitted");
        var event = new FireLookout(owner, girl, man, route);
        class Scene implements Runnable {
            int age;
            boolean closed, reached, steppedAside, acted;
            void clean() {
                if (closed) return;
                closed = true;
                man.discard();
                girl.discard();
                owner.close();
                before.forEach((pos, old) -> level.setBlock(pos, old, 2));
            }
            public void run() {
                if (closed) return;
                try {
                    age++;
                    boolean done = event.finished(level.getGameTime());
                    if (man.getX() > stop.getX() + 2 && man.getY() > stop.getY() + .75) reached = true;
                    if (Math.abs(girl.getZ() - feet.z) > 1.2 && girl.getX() < feet.x + .65) steppedAside = true;
                    if (man.getAttackAnim(1F) > .3f) {
                        acted = true;
                        h.assertTrue(steppedAside && reached, "Sight line and signal position before the swing");
                    }
                    h.assertFalse(event.blocked(level.getGameTime()), "Open lane cannot abort the event");
                    h.assertTrue(owner.position().distanceToSqr(feet) < .001 && owner.getHealth() == 20, "Never move or hurt owner");
                    if (done) {
                        h.assertTrue(age >= 105 && reached && acted && steppedAside && !man.swinging
                                && man.position().distanceToSqr(home) < .5 && !girl.walkAnimation.isMoving(),
                                "A real outward step, swing, recovery and return precede the next marker");
                        clean();
                        h.succeed();
                    } else if (age >= 190) {
                        h.fail("No return, guide " + man.position() + ", companion " + girl.position());
                    }
                } catch (RuntimeException | Error problem) {
                    clean();
                    throw problem;
                }
            }
        }
        h.onEachTick(new Scene());
    }
}
