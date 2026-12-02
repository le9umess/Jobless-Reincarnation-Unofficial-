package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionHorsePassageGameTests {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template = "graduation_road", batch = "graduationWideHorseWaypoint", skyAccess = true)
    public static void transitUsesASafeHoofNodeButKeepsNamedHorseMarksExact(GameTestHelper h) {
        var village = new ExcursionTestVillage(h);
        try {
            village.install();
            village.player("HoofWitness");
            var w = village.world;
            var tutor = village.teacher;
            var horse = village.horse;
            h.assertTrue(ExcursionTravel.begin(w, UUID.randomUUID(), tutor, horse)
                            && ExcursionTravel.protectsOutboundCrops(w, horse),
                    "The original outbound horse has its live crop and collision checks");
            var goal = village.gate.south(22);
            for (int x = -12; x <= 4; x++) for (int z = -4; z <= 5; z++) {
                var p = goal.offset(x, 0, z);
                w.setBlock(p.below(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
                for (int y = 0; y <= 4; y++) w.setBlock(p.above(y), Blocks.AIR.defaultBlockState(), FLAGS);
            }
            w.setBlock(goal.north(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            w.setBlock(goal.east(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            var crop = goal.east().south();
            w.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), FLAGS);
            w.setBlock(crop, Blocks.WHEAT.defaultBlockState(), FLAGS);
            var water = goal.west().north().below();
            w.setBlock(water, Blocks.WATER.defaultBlockState(), FLAGS);
            tutor.moveTo(Vec3.atBottomCenterOf(goal.west(5)));
            horse.moveTo(Vec3.atBottomCenterOf(goal.west(8).south()));
            tutor.setOnGround(true);
            horse.setOnGround(true);

            var open = new Vec3(goal.getX(), goal.getY(), goal.getZ() + 1);
            h.assertTrue(ExcursionFeet.safe(tutor, goal) && !ExcursionFeet.safe(horse, goal)
                            && standingNodes(w, horse, goal).equals(List.of(open)),
                    "The half-centred hoofprint clips the step; only the southwest native endpoint has room");
            var node = goal.west();
            var nativePath = new GroundPathNavigation(horse, w).createPath(Set.of(node), 0);
            h.assertTrue(nativePath != null && nativePath.canReach() && nativePath.getNodeCount() > 0
                            && nativePath.getEntityPosAtNode(horse, nativePath.getNodeCount() - 1).equals(open)
                            && ExcursionFeet.safePath(horse, nativePath),
                    "Vanilla finds a complete, physically safe horse path to that specific integer centre");
            Vec3 previous = horse.position();
            for (int i = nativePath.getNextNodeIndex(); i < nativePath.getNodeCount(); i++) {
                var next = nativePath.getEntityPosAtNode(horse, i);
                var body = horse.getDimensions(horse.getPose()).makeBoundingBox(previous);
                var delta = next.subtract(previous);
                h.assertTrue(w.isPositionEntityTicking(nativePath.getNodePos(i))
                                && ExcursionFeet.cropFreeTravel(w, body, delta)
                                && !w.containsAnyLiquid(body.expandTowards(delta)),
                        "The entire walking hoofprint stays off the cultivated corner and water");
                previous = next;
            }
            h.assertTrue(ExcursionWalker.canReachFootstep(horse, goal),
                    "The normal short-leg probe accepts the same horse route");

            tutor.moveTo(Vec3.atBottomCenterOf(goal.west(10)));
            tutor.setOnGround(true);
            var distantTutorMark = goal.east(4);
            var finalHorseMark = goal.south(3);
            h.assertTrue(ExcursionFeet.safe(horse, finalHorseMark), "The actual final horse mark has a clear exact centre");
            new ExcursionWalker().move(tutor, distantTutorMark, horse, finalHorseMark);
            h.assertTrue(!tutor.getNavigation().isDone() && tutor.getNavigation().getPath().getTarget().equals(goal),
                    "On a fourteen-block leg the ten-block intermediate target only requires passage for the horse");
            ExcursionFeet.stop(tutor);
            tutor.moveTo(Vec3.atBottomCenterOf(goal.west(5)));
            tutor.setOnGround(true);
            new ExcursionWalker().move(tutor, goal, horse, goal);
            h.assertTrue(tutor.getNavigation().isDone(), "An explicitly assigned final horse mark still requires its own centre");
            new ExcursionWalker().move(tutor, goal, horse);
            h.assertTrue(!tutor.getNavigation().isDone() && tutor.getNavigation().getPath().getTarget().equals(goal),
                    "The teacher's actual transit navigator accepts the verified horse waypoint");

            ExcursionFeet.stop(tutor);
            w.setBlock(goal.south(), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            h.assertTrue(ExcursionWalker.canReachFootstep(tutor, goal) && standingNodes(w, horse, goal).isEmpty()
                            && !ExcursionWalker.canReachFootstep(horse, goal),
                    "Closing the fourth endpoint leaves a real tutor path and no horse-width path");
            new ExcursionWalker().move(tutor, goal, horse);
            h.assertTrue(tutor.getNavigation().isDone() && w.getBlockState(crop).is(Blocks.WHEAT)
                            && w.getBlockState(crop.below()).is(Blocks.FARMLAND) && w.getBlockState(water).is(Blocks.WATER),
                    "An impassable transit waypoint cannot start the teacher or alter either obstacle");
            h.succeed();
        } finally {
            village.close();
        }
    }

    private static List<Vec3> standingNodes(ServerLevel w, CaravaggioEntity horse, BlockPos foot) {
        var open = new ArrayList<Vec3>();
        for (int x = 0; x <= 1; x++) for (int z = 0; z <= 1; z++) {
            var centre = new Vec3(foot.getX() + x, foot.getY(), foot.getZ() + z);
            if (ExcursionFeet.surface(w, horse, centre) != null) open.add(centre);
        }
        return open;
    }
}
