package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Terrain admission only. The spawn owner enforces difficulty, player presence and shared mob limits. */
public final class StoneTreantHabitat {
    static final int SITE_BUFFER = 6;

    private StoneTreantHabitat() {}

    /** Called by the spawn owner once a second. Restored FULL chunks may not repeat FEATURES. */
    public static void prepareNearby(ServerLevel level) {
        var surface = admitted(level);
        if (surface == null) return;
        var atlas = surface.atlas();
        var nearby = new java.util.LinkedHashSet<DemonAtlas.Island>();
        boolean story = false;
        for (var player : level.players()) {
            if (!player.isAlive() || player.isRemoved() || player.isFakePlayer() || player.hasDisconnected()
                    || player.isSpectator()) continue;
            int x = player.getBlockX(), z = player.getBlockZ();
            if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) continue;
            if (nearBand(atlas, x, z, 128)) {
                if (!player.isCreative() && level.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL
                        && level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING))
                    story = true;
                continue;
            }
            var island = atlas.at(x, z).orElse(null);
            if (island == null || island.story()) continue;
            // Even the widest shore plus the native 120-block spawning apron fits here.
            double dx = (double) x - island.x(), dz = (double) z - island.z();
            int reach = island.radius() + 128;
            if (dx*dx + dz*dz <= reach*reach) nearby.add(island);
        }
        surface.prepareExploration(nearby, Util.backgroundExecutor());
        if (story) surface.prepareTreantTerrain(Util.backgroundExecutor());
    }

    public static void release(ServerLevel level) {
        if (level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed) {
            var surface = fixed.islands(level.getChunkSource().randomState());
            if (surface != null) surface.prepareExploration(java.util.Set.of(), Util.backgroundExecutor());
        }
    }

    /** Centre check. Feet are the first free block, centred on X/Z. */
    public static boolean permits(ServerLevel level, BlockPos feet) {
        var surface = authorized(level, feet);
        return surface != null && permitsTerrain(surface, feet, p -> level.getChunkSource().getChunkNow(p.x, p.z));
    }

    /** Recheck immediately before placing or unfolding. Do not let the existing actor obstruct itself. */
    public static boolean canUnfold(ServerLevel level, BlockPos feet, @Nullable Entity actor) {
        var surface = authorized(level, feet);
        if (surface == null || (actor != null && actor.level() != level)) return false;
        if (!canUnfoldTerrain(surface, feet, p -> level.getChunkSource().getChunkNow(p.x, p.z))) return false;
        return clearOccupants(level, feet, actor);
    }

    // Items, experience or an arrow in flight cannot pin the stone to the ground.
    static boolean clearOccupants(ServerLevel level, BlockPos feet, @Nullable Entity actor) {
        var body = AABB.ofSize(feet.getBottomCenter().add(0, 1.5, 0), 2, 3, 2);
        return level.getEntities(actor, body, entity -> !entity.isSpectator() && entity.isAlive()
                && (entity instanceof LivingEntity || entity.blocksBuilding || entity.canBeCollidedWith())).isEmpty();
    }

    private static @Nullable IslandSurface admitted(ServerLevel level) {
        var server = level.getServer();
        if (!server.isSameThread() || level.dimension() != Level.OVERWORLD || server.overworld() != level
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var state = level.getChunkSource().randomState();
        var atlas = DemonWorlds.active(state);
        if (atlas == null || atlas.seed() != level.getSeed()) return null;
        var surface = fixed.islands(state);
        var world = DemonWorlds.identity(level).orElse(null);
        return surface != null && world != null && surface.treantWorld(atlas, world) ? surface : null;
    }

    static @Nullable IslandSurface authorized(ServerLevel level, BlockPos feet) {
        var surface = admitted(level);
        if (surface == null || !level.isInWorldBounds(feet)) return null;
        var server = level.getServer();
        int x = feet.getX(), z = feet.getZ();
        var border = level.getWorldBorder();
        if (x - .5 < border.getMinX() || x + 1.5 > border.getMaxX()
                || z - .5 < border.getMinZ() || z + 1.5 > border.getMaxZ()) return null;
        // Read existing coordinates only. getSharedSpawnPos() can resolve an unloaded heightmap.
        var home = DemonWorlds.home(level).orElse(null);
        var spawn = level.getLevelData().getSpawnPos();
        int spread = server.getSpawnRadius(level);
        if (home == null || nearReturn(x, z, home, 0) || nearReturn(x, z, spawn, spread)) return null;
        if (!border.isWithinBounds(spawn)
                && nearReturn(x, z, BlockPos.containing(border.getCenterX(), 0, border.getCenterZ()), spread)) return null;
        for (var player : server.getPlayerList().getPlayers()) {
            var bed = player.getRespawnPosition();
            if (bed != null && player.getRespawnDimension() == Level.OVERWORLD && nearReturn(x, z, bed, 0)) return null;
        }
        return surface;
    }

    static boolean nearReturn(int x, int z, BlockPos centre, int radius) {
        long margin = 12L + Math.max(0, radius);
        return Math.abs((long) x - centre.getX()) <= margin && Math.abs((long) z - centre.getZ()) <= margin;
    }

    static boolean nearBand(DemonAtlas atlas, int x, int z, int margin) {
        var camp = atlas.marks().getFirst();
        // The hearth is three blocks north of the party's landing point.
        double dx = (double) x - camp.x(), dz = (double) z - camp.z() + 3;
        double range = dx * dx + dz * dz;
        int inner = 520 - margin, outer = 1360 + margin;
        return range >= inner * inner && range <= outer * outer;
    }

    static boolean inBand(DemonAtlas atlas, int x, int z) {
        if (!nearBand(atlas, x, z, 0)) return false;
        var route = atlas.marks();
        for (int i = 0; i < route.size(); i++) {
            var mark = route.get(i);
            double dx = (double) x - mark.x(), dz = (double) z - mark.z();
            int radius = i == 1 ? 180 : 48;
            if (dx * dx + dz * dz <= radius * radius) return false;
        }
        return true;
    }

    static boolean dry(IslandTerrain.Column column, int y) {
        return column.blend() == 1 && !column.sea() && !column.salt() && !column.trail()
                && column.ground() == y - 1;
    }

    /** A bounded per-surface cache of immutable layout decisions only. Never store players, chunks,
     * block state, cold failures, or the result of any runtime permission/clearance check. */
    static final class Margins {
        private record Entry(int x, int z, boolean clear) {}
        private final AtomicReferenceArray<Entry> entries = new AtomicReferenceArray<>(32);

        private final StoneTreantTrail trail;

        Margins(DemonAtlas atlas, IslandTerrain terrain) {
            trail = new StoneTreantTrail(atlas, terrain);
        }

        boolean trailClear(int x, int z) { return trail.clear(x, z); }

        boolean clear(IslandSurface surface, int x, int z) {
            int slot = (x * 31 + z * 17 + (x >> 5) + 7 * (z >> 5)) & 31;
            var prior = entries.get(slot);
            if (prior != null && prior.x == x && prior.z == z) return prior.clear;
            boolean clear = outsideSites(surface, x, z) && trail.clear(x, z);
            entries.set(slot, new Entry(x, z, clear));
            return clear;
        }

        static boolean outsideSites(IslandSurface surface, int x, int z) {
            for (int u = x - SITE_BUFFER; u <= x + SITE_BUFFER; u++)
                for (int v = z - SITE_BUFFER; v <= z + SITE_BUFFER; v++)
                    if (surface.treantReserved(u, v)) return false;
            return true;
        }
    }

    static boolean permitsTerrain(IslandSurface surface, BlockPos feet, Function<ChunkPos, @Nullable ChunkAccess> loaded) {
        return check(surface, feet, loaded, false);
    }

    static boolean canUnfoldTerrain(IslandSurface surface, BlockPos feet, Function<ChunkPos, @Nullable ChunkAccess> loaded) {
        return check(surface, feet, loaded, true);
    }

    private static boolean check(IslandSurface surface, BlockPos feet, Function<ChunkPos, @Nullable ChunkAccess> loaded,
                                 boolean unfold) {
        var atlas = surface.atlas();
        int x = feet.getX(), y = feet.getY(), z = feet.getZ();
        var place = surface.habitat(x, z);
        if (place == null || !place.inBand(x, z)) return false;
        var terrain = place.terrain();
        var owner = new ChunkPos(feet);
        var chunk = loaded.apply(owner);
        if (chunk == null || !owner.equals(chunk.getPos()) || !fitsHeight(chunk, y)
                || !chunk.getBlockState(feet.below()).is(DemonBlocks.get("gravel_wash_stone"))) return false;
        var c = terrain.sample(x, z);
        if (c.region() != IslandTerrain.Region.CANYON || !dry(c, y)
                || !IslandStrata.naturalTop(atlas.seed(), x, z, c, chunk).is(DemonBlocks.get("gravel_wash_stone"))
                || !openSky(chunk, x, y, z)) return false;
        if (!place.marginsClear(x, z)) return false;
        if (!unfold) return true;

        // A centred two-block span touches three columns on each axis. Require level natural
        // support under all of them and air through y+2. Read each touched chunk at most once.
        for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++) {
            for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++) {
                var pos = new ChunkPos(cx, cz);
                var part = pos.equals(owner) ? chunk : loaded.apply(pos);
                if (part == null || !pos.equals(part.getPos()) || !fitsHeight(part, y)) return false;
                for (int u = Math.max(x - 1, pos.getMinBlockX()); u <= Math.min(x + 1, pos.getMaxBlockX()); u++) {
                    for (int v = Math.max(z - 1, pos.getMinBlockZ()); v <= Math.min(z + 1, pos.getMaxBlockZ()); v++) {
                        if (u == x && v == z) continue;
                        if (!place.story() && !place.marginsClear(u, v)) return false;
                        var side = terrain.sample(u, v);
                        if (!dry(side, y)) return false;
                        var floor = new BlockPos(u, y - 1, v);
                        if (part.getBlockState(floor) != IslandStrata.naturalTop(atlas.seed(), u, v, side, part))
                            return false;
                        for (int h = 1; h <= 3; h++) {
                            var state = part.getBlockState(floor.above(h));
                            if (!state.isAir() || !state.getFluidState().isEmpty()) return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean fitsHeight(ChunkAccess chunk, int y) {
        return y > chunk.getMinBuildHeight() && y <= chunk.getMaxBuildHeight() - 3;
    }

    static boolean openSky(ChunkAccess chunk, int x, int y, int z) {
        // Do not prime or mutate heightmaps in a restored or detached chunk.
        int high = chunk.getHighestFilledSectionIndex();
        for (int i = chunk.getSectionIndex(y); i <= high; i++) {
            var section = chunk.getSection(i);
            if (section.hasOnlyAir()) continue;
            for (int h = Math.max(0, y - (chunk.getSectionYFromSectionIndex(i) << 4)); h < 16; h++) {
                var state = section.getBlockState(x & 15, h, z & 15);
                if (!state.isAir() || !state.getFluidState().isEmpty()) return false;
            }
        }
        return true;
    }
}
