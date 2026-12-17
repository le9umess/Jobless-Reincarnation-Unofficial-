package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaEventGameTests {
    @GameTest(template = "empty", batch = "roaMeet")
    public static void theMarketAndDisplayCaseNeedRealConversationReach(GameTestHelper h) {
        var city = new BlockPos(177,72,-651);
        var target = Vec3.atBottomCenterOf(SceneSite.MARKET.destination(city));
        h.assertValueEqual(target, new Vec3(297.5,76,-568.5), "The actual green and white stall");
        h.assertFalse(RoaEvent.inRange(target, target.add(4.22,0,0), 3), "R2 early stop outside reach");
        h.assertFalse(RoaEvent.inRange(target, target.add(0,0,4.18), 3), "The second NPC must keep moving too");
        h.assertFalse(RoaEvent.inRange(target, target, 3), "Never overlap a player on regroup");
        for (var site : SceneSite.values()) {
            var centre = Vec3.atBottomCenterOf(site.destination(city));
            for (boolean student : new boolean[]{true, false}) {
                boolean found = false;
                for (var pos : BlockPos.withinManhattan(site.mark(city, student), 4, 0, 4)) {
                    var spot = Vec3.atBottomCenterOf(pos);
                    if (site.near(city, spot, 4.5) && RoaEvent.inRange(centre, spot, 3)) { found = true; break; }
                }
                h.assertTrue(found, "A reachable speaking mark exists near " + site);
            }
        }
        h.succeed();
    }
    @GameTest(template = "empty", batch = "roaMeet")
    public static void noRegroupOnHazardousPlayerEdits(GameTestHelper h) {
        var world = h.getLevel();
        var spot = h.absolutePos(new BlockPos(3, 2, 3));
        world.setBlockAndUpdate(spot.above(), Blocks.AIR.defaultBlockState());
        world.setBlockAndUpdate(spot, Blocks.AIR.defaultBlockState());
        world.setBlockAndUpdate(spot.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
        h.assertFalse(SceneSite.safeGround(world, spot), "Reject a harmful but solid floor");
        world.setBlockAndUpdate(spot.below(), Blocks.STONE.defaultBlockState());
        for (var obstacle : java.util.List.of(Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH,
                Blocks.WITHER_ROSE, Blocks.POWDER_SNOW, Blocks.FIRE)) {
            world.setBlock(spot, obstacle.defaultBlockState(), 2);
            h.assertTrue(world.getBlockState(spot).is(obstacle) && !SceneSite.safeGround(world, spot)
                    && world.getBlockState(spot).is(obstacle), "Read, never clear the obstruction: " + obstacle);
        }
        world.setBlockAndUpdate(spot, Blocks.AIR.defaultBlockState());
        h.assertTrue(SceneSite.safeGround(world, spot), "Ordinary stone still supports the regroup");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMeet")
    public static void olderResidentKeepsIdentityAndAvoidsAnEditedLowCeiling(GameTestHelper h) {
        var world = h.getLevel();
        var at = h.absolutePos(new BlockPos(5, 2, 5));
        for (var p : BlockPos.withinManhattan(at, 2, 0, 2)) {
            world.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
            world.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            world.setBlockAndUpdate(p.above(), Blocks.AIR.defaultBlockState());
        }
        var top = Blocks.OAK_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                net.minecraft.world.level.block.state.properties.SlabType.TOP);
        world.setBlockAndUpdate(at.above(), top);
        var eris = dev.joblessreincarnation.registry.ModContent.ROA_ERIS.get().create(world);
        eris.moveTo(Vec3.atBottomCenterOf(at));
        eris.setNoAi(true);
        h.assertTrue(world.addFreshEntity(eris), "Start with a young resident under the author's upper slab");
        var id = eris.getUUID();
        try {
            h.assertTrue(!eris.olderEris() && world.noCollision(eris) && SceneSite.clear(world, eris, at),
                    "The earlier model fits in 1.5 blocks");
            RoaEstate.growSafely(world, eris);
            h.assertTrue(!eris.isRemoved() && world.getEntity(id) == eris && eris.olderEris()
                    && Math.abs(eris.getBbHeight() - 1.70) < .001 && !SceneSite.clear(world, eris, at)
                    && !eris.blockPosition().equals(at) && world.noCollision(eris)
                    && world.getBlockState(at.above()).equals(top),
                    "Recheck full height, move only the actor and preserve the ceiling and UUID");
            var position = eris.position();
            RoaEstate.growSafely(world, eris);
            h.assertValueEqual(eris.position(), position, "Do not move a settled resident on the next tick");
        } finally { eris.discard(); }
        h.succeed();
    }

    private RoaEventGameTests() {}
}
