package dev.joblessreincarnation.worldgen.buena;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Local safeguards for v02 village construction. Never search adjacent chunks or untouched caves. */
final class BuenaTerrainSupport {
    private BuenaTerrainSupport() {}

    /** Run before clearing the top of a construction column. Keep an existing natural ceiling in place. */
    static void protectCutCeiling(WorldGenLevel level, BoundingBox clip, int x, int top, int z) {
        BlockPos support = new BlockPos(x, top, z);
        BlockPos ceiling = support.above();
        if (!clip.isInside(support) || !clip.isInside(ceiling) || level.isOutsideBuildHeight(ceiling)) return;
        Block cap = level.getBlockState(ceiling).getBlock();
        Block stable = stableBase(cap);
        if (stable != cap && !FallingBlock.isFree(level.getBlockState(support)))
            level.setBlock(ceiling, stable.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    /** The first new river-bank layer occasionally crosses water or a cave. Cap the footing, not the whole column. */
    static Block supportedBankMaterial(WorldGenLevel level, int x, int y, int z, Block material) {
        if (material != Blocks.GRAVEL) return material;
        return FallingBlock.isFree(level.getBlockState(new BlockPos(x, y - 1, z))) ? Blocks.ANDESITE : material;
    }

    private static Block stableBase(Block block) {
        if (block == Blocks.SAND) return Blocks.SANDSTONE;
        if (block == Blocks.RED_SAND) return Blocks.RED_SANDSTONE;
        if (block == Blocks.GRAVEL) return Blocks.ANDESITE;
        return block;
    }
}
