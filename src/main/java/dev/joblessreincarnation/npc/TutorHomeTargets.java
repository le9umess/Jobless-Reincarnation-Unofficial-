package dev.joblessreincarnation.npc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Bounded batches for a blocked anchor. Each successive probe continues where the last one stopped. */
final class TutorHomeTargets {
    private static final int MAX_PROBES = 64, MAX_TARGETS = 8;
    private static final List<BlockPos> OFFSETS = homeOffsets();
    private int cursor;

    private static List<BlockPos> homeOffsets() {
        int radius = RoxyTutorEntity.HOME_RADIUS;
        List<BlockPos> offsets = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            for (int y = -radius; y <= radius; y++) if (x*x + y*y + z*z <= radius*radius) offsets.add(new BlockPos(x,y,z));
        }
        // Try the home floor first. An open ring outside a small obstruction is a useful first batch.
        offsets.sort(Comparator.comparingInt((BlockPos p) -> Math.abs(p.getY()))
                .thenComparingInt(p -> Math.abs(25 - p.getX()*p.getX() - p.getZ()*p.getZ())));
        return List.copyOf(offsets);
    }

    void reset() { cursor = 0; }

    Set<BlockPos> next(RoxyTutorEntity teacher, BlockPos home) {
        Set<BlockPos> candidates = new LinkedHashSet<>();
        for (int probe = 0; probe < MAX_PROBES && candidates.size() < MAX_TARGETS; probe++) {
            BlockPos pos = home.offset(OFFSETS.get(cursor));
            cursor = (cursor + 1) % OFFSETS.size();
            if (teacher.insideHome(Vec3.atBottomCenterOf(pos)) && standable(teacher, pos)) candidates.add(pos);
        }
        return candidates;
    }

    static boolean standable(RoxyTutorEntity teacher, BlockPos pos) {
        var level = teacher.level();
        if (level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())
                || !level.getWorldBorder().isWithinBounds(pos) || !NpcLoadedChunks.ready(level, new AABB(pos))) return false;
        BlockPos ground = pos.below();
        return !level.getBlockState(ground).getCollisionShape(level, ground).isEmpty() && level.getFluidState(ground).isEmpty()
                && level.getFluidState(pos).isEmpty() && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getFluidState(pos.above()).isEmpty() && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty();
    }
}
