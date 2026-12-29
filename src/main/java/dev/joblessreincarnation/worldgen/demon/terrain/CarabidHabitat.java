package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.CarabidShelf;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.jetbrains.annotations.Nullable;

/** A cave lives inside the treant exclusion, so share the world, return and road tests, not its surface test. */
public final class CarabidHabitat {
    public static final TagKey<Biome> BIOMES = TagKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "spiral_carabid_habitat"));

    private CarabidHabitat() {}

    public static @Nullable IslandSurface admitted(ServerLevel level) {
        var server = level.getServer();
        if (!server.isSameThread() || level.dimension() != Level.OVERWORLD || server.overworld() != level
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator generator)) return null;
        var state = level.getChunkSource().randomState();
        var atlas = DemonWorlds.active(state);
        var surface = generator.islands(state);
        var world = DemonWorlds.identity(level).orElse(null);
        return atlas != null && world != null && atlas.seed() == level.getSeed()
                && surface != null && surface.treantWorld(atlas, world) ? surface : null;
    }

    public static boolean safeReturnGap(ServerLevel level, BlockPos p) {
        int x = p.getX(), z = p.getZ();
        var home = DemonWorlds.home(level).orElse(null);
        var spawn = level.getLevelData().getSpawnPos();
        var border = level.getWorldBorder();
        int radius = level.getServer().getSpawnRadius(level);
        if (home == null || !border.isWithinBounds(p) || StoneTreantHabitat.nearReturn(x, z, home, 0)
                || StoneTreantHabitat.nearReturn(x, z, spawn, radius)
                || !border.isWithinBounds(spawn) && StoneTreantHabitat.nearReturn(x, z,
                        BlockPos.containing(border.getCenterX(), 0, border.getCenterZ()), radius)) return false;
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            var bed = player.getRespawnPosition();
            if (bed != null && player.getRespawnDimension() == Level.OVERWORLD
                    && StoneTreantHabitat.nearReturn(x, z, bed, 0)) return false;
        }
        return true;
    }

    /** Called on the layout worker. CavePlan already excludes reservedFull, including disabled sites. */
    public static boolean awayFromStory(DemonAtlas atlas, DemonAtlas.Island island, CarabidShelf shelf) {
        if (!island.story()) return true;
        var road = new StoneTreantTrail(atlas, new IslandTerrain(atlas, island));
        var feet = shelf.centre();
        for (var mark : atlas.marks()) {
            int r = mark.equals(atlas.marks().get(1)) ? 180 : 48;
            long dx = (long) feet.x() - mark.x(), dz = (long) feet.z() - mark.z();
            if (dx*dx + dz*dz <= (r+12)*(r+12)) return false;
        }
        for (int x = feet.x()-6; x <= feet.x()+6; ++x)
            for (int z = feet.z()-6; z <= feet.z()+6; ++z)
                if (!road.clear(x, z)) return false;
        return true;
    }

    public static BlockPos pos(CarabidShelf.Cell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    public static boolean biome(ServerLevel level, BlockPos p) {
        var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        return chunk != null && chunk.getNoiseBiome(p.getX() >> 2, p.getY() >> 2, p.getZ() >> 2).is(BIOMES);
    }

    /** A real layer, not just a portable fossil. Cold shards defer the whole check. */
    public static List<BlockPos> restingPlaces(CarabidShelf shelf, Function<ChunkPos, @Nullable ChunkAccess> loaded) {
        var axis = shelf.acrossX() ? Direction.Axis.X : Direction.Axis.Z;
        var expected = DemonBlocks.get("spiral_fossil").defaultBlockState().setValue(BlockStateProperties.AXIS, axis);
        var fossils = new ArrayList<BlockPos>();
        for (var cell : shelf.fossils()) {
            var p = pos(cell);
            var owner = new ChunkPos(p);
            var chunk = loaded.apply(owner);
            if (chunk == null || !owner.equals(chunk.getPos())) return List.of();
            if (chunk.getBlockState(p) == expected) fossils.add(p);
        }
        if (fossils.size() < 2) return List.of();
        var result = new ArrayList<BlockPos>();
        for (var cell : shelf.feet()) {
            var p = pos(cell);
            var owner = new ChunkPos(p);
            var chunk = loaded.apply(owner);
            if (chunk == null || !owner.equals(chunk.getPos())) return List.of();
            if (!chunk.getBlockState(p.below()).is(DemonBlocks.get("ochre_shale"))
                    || !chunk.getBlockState(p).isAir() || !chunk.getBlockState(p.above()).isAir()) continue;
            if (fossils.stream().anyMatch(f -> p.distSqr(f) <= 100)) result.add(p);
        }
        return List.copyOf(result);
    }
}
