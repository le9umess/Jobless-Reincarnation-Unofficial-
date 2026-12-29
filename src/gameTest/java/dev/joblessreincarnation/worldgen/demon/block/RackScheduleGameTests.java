package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures.RackState;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A rack timer belongs to one wet twig; the square itself can have unrelated block deadlines. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RackScheduleGameTests {
    private RackScheduleGameTests() {}

    @GameTest(template = "empty", batch = "rackTimerIsolation", timeoutTicks = 650)
    public static void oldCallbackDoesNotDryNewTwigOrClearOtherBlocksTimers(GameTestHelper h) {
        var world = h.getLevel();
        var rack = DemonBlocks.get("drying_rack");
        var rel = new BlockPos(3,2,3);
        var pos = h.absolutePos(rel);
        var wet = rack.defaultBlockState().setValue(DemonFixtures.RACK_STATE, RackState.WET);
        h.setBlock(rel.below(), Blocks.STONE);
        world.scheduleTick(pos, Blocks.STONE_BUTTON, 620);
        h.setBlock(rel,wet);
        h.assertTrue(world.getBlockTicks().hasScheduledTick(pos, rack), "First twig has a timer");
        h.setBlock(rel,Blocks.AIR);
        h.assertFalse(world.getBlockTicks().hasScheduledTick(pos, rack), "Removed twig retired");
        h.assertTrue(world.getBlockTicks().hasScheduledTick(pos, Blocks.STONE_BUTTON),
                "Unrelated future block tick at the same square is retained");
        h.setBlock(rel,wet);
        // Emulate a callback already drained by the level immediately before the replacement.
        world.getBlockState(pos).tick(world,pos,world.getRandom());
        h.assertTrue(world.getBlockState(pos).getValue(DemonFixtures.RACK_STATE) == RackState.WET
                        && world.getBlockTicks().hasScheduledTick(pos, rack),
                "A stale same-tick callback cannot dry a new item");
        h.runAfterDelay(602, () -> {
            h.assertTrue(world.getBlockState(pos).getValue(DemonFixtures.RACK_STATE) == RackState.DRY,
                    "Fresh deadline still executes");
            h.assertTrue(world.getBlockTicks().hasScheduledTick(pos, Blocks.STONE_BUTTON),
                    "Drying cannot swallow a later block tick");
            h.succeed();
        });
    }
}
