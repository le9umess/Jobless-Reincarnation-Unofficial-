package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Furnish the existing P3 shoulder. Never grade the road or repair a previously generated chunk. */
public final class JourneyCampSite {
    private JourneyCampSite() {}

    // P3 = camp. Fixtures are <= 5 blocks away and the fallen trunk is <= 9 on either axis.
    // This fits inside the existing 25-block flora exclusion and the wider landmark exclusion.
    private static final int LIMIT = 9;
    record Piece(BlockPos feet, IslandTerrain.Column column, BlockState state) {}

    // No route, world or atlas retained by the value. Chunks share one immutable layout even at a seam.
    private static final Map<DemonAtlas, List<Piece>> PLANS = Collections.synchronizedMap(new WeakHashMap<>());

    static boolean near(DemonAtlas atlas, ChunkPos chunk) {
        var p = atlas.marks().get(3);
        long x = 16L * chunk.x, z = 16L * chunk.z;
        return x <= p.x() + LIMIT && x + 15 >= p.x() - LIMIT
                && z <= p.z() + LIMIT && z + 15 >= p.z() - LIMIT;
    }

    public static void place(DemonAtlas atlas, ProtoChunk chunk) {
        var owner = chunk.getPos();
        if (!near(atlas, owner) || chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus() != ChunkStatus.CARVERS
                || chunk.hasData(ModAttachments.ISLAND_FEATURES)) return;
        for (var piece : layout(atlas)) {
            BlockPos at = piece.feet();
            if ((at.getX() >> 4) != owner.x || (at.getZ() >> 4) != owner.z) continue;
            BlockPos floor = at.below();
            if (chunk.isOutsideBuildHeight(floor) || chunk.isOutsideBuildHeight(at.above())
                    || !chunk.getBlockState(at).isAir() || !chunk.getBlockState(at.above()).isAir()
                    || occupied(chunk, at) || occupied(chunk, at.above()) || occupied(chunk, floor)) continue;
            var support = chunk.getBlockState(floor);
            if (support != IslandStrata.naturalTop(atlas.seed(), at.getX(), at.getZ(), piece.column(), chunk)
                    || !support.isFaceSturdy(chunk, floor, Direction.UP)) continue;
            chunk.setBlockState(at, piece.state(), false);
        }
    }

    private static boolean occupied(ProtoChunk chunk, BlockPos at) {
        return chunk.getBlockEntityNbt(at) != null || chunk.getBlockEntity(at) != null;
    }

    static List<Piece> layout(DemonAtlas atlas) {
        return PLANS.computeIfAbsent(atlas, JourneyCampSite::plan);
    }

    private static List<Piece> plan(DemonAtlas atlas) {
        var route = JourneyRoute.plan(atlas);
        if (route == null) return List.of();
        var terrain = new IslandTerrain(atlas, atlas.main());
        var edits = new ArrayList<Piece>(5);
        BlockPos camp = route.camp(), fire = route.hearth(), rack = route.rack();
        if (camp.equals(fire) || camp.equals(rack) || fire.equals(rack)) return List.of();
        fixture(atlas, terrain, edits, camp, fire, DemonBlocks.get("camp_stone_hearth").defaultBlockState()
                .setValue(BlockStateProperties.LIT, false));
        fixture(atlas, terrain, edits, camp, rack, DemonBlocks.get("drying_rack").defaultBlockState()
                .setValue(DemonFixtures.RACK_STATE, DemonFixtures.RackState.EMPTY));
        // Select the log from terrain only. Occupation never moves it or spawns a second pile on replay.
        List<Piece> shorter = List.of();
        for (int r = 5; r <= LIMIT; r++) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var along = side.getClockWise();
                var log = DemonBlocks.get("windbent_log").defaultBlockState()
                        .setValue(BlockStateProperties.AXIS, along.getAxis());
                var centre = camp.relative(side, r);
                var middle = terrain.sample(centre.getX(), centre.getZ());
                if (Math.abs(middle.ground() + 1 - camp.getY()) > 1) continue;
                var run = new ArrayList<Piece>(3);
                for (int i = -1; i <= 1; i++) {
                    var at = centre.relative(along, i);
                    int x = at.getX(), z = at.getZ();
                    var c = i == 0 ? middle : terrain.sample(x, z);
                    if (c.ground() != middle.ground() || c.sea() || c.salt() || c.trail()
                            || !inside(atlas, x, z) || close(at, fire) || close(at, rack)) {
                        if (i == 0) break; // A two-block log must still include its middle.
                        continue;
                    }
                    run.add(new Piece(new BlockPos(x, c.ground() + 1, z), c, log));
                }
                if (run.size() == 2 && shorter.isEmpty()) shorter = run;
                if (run.size() == 3) {
                    edits.addAll(run);
                    return List.copyOf(edits);
                }
            }
        }
        edits.addAll(shorter);
        return List.copyOf(edits);
    }

    private static boolean close(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) <= 1 && Math.abs(a.getZ() - b.getZ()) <= 1;
    }

    private static void fixture(DemonAtlas atlas, IslandTerrain terrain, List<Piece> edits,
                                BlockPos camp, BlockPos feet, BlockState block) {
        int x = feet.getX(), z = feet.getZ();
        if (!inside(atlas, x, z)) return;
        var c = terrain.sample(x, z);
        if (c.sea() || c.salt() || c.trail() || c.ground() + 1 != feet.getY()) return;
        int dx = camp.getX() - x, dz = camp.getZ() - z;
        Direction facing = Math.abs(dx) > Math.abs(dz) ? (dx < 0 ? Direction.WEST : Direction.EAST)
                : (dz < 0 ? Direction.NORTH : Direction.SOUTH);
        edits.add(new Piece(feet.immutable(), c, block.setValue(BlockStateProperties.HORIZONTAL_FACING, facing)));
    }

    private static boolean inside(DemonAtlas atlas, int x, int z) {
        var p = atlas.marks().get(3);
        return Math.abs(x - p.x()) <= LIMIT && Math.abs(z - p.z()) <= LIMIT
                && !CraterReserve.of(atlas).contains(x, z);
    }
}
