package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Column;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Region;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Surface gates for a single already-published island. Never generate, warm or ticket an island from a habitat query. */
public final class WildHabitat {
    public enum Kind {
        TORTOISE(2.4, 1.62, 1), ADULT(4, 2.7, 3), ACID_WOLF(1.6, 1.5, 1);

        final double width, height;
        final int radius;

        Kind(double width, double height, int radius) {
            this.width = width;
            this.height = height;
            this.radius = radius;
        }
    }

    private static final ResourceKey<Biome> BADLANDS = biome("demon_salt_badlands");
    private static final ResourceKey<Biome> CANYON = biome("demon_rift_canyon");

    private WildHabitat() {}

    private static ResourceKey<Biome> biome(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path));
    }

    static boolean accepts(Kind kind, Holder<Biome> actual) {
        return actual.is(BADLANDS) || actual.is(CoyoteHabitat.MESA) || kind == Kind.ACID_WOLF && actual.is(CANYON);
    }

    /** Called before natural placement and again for the centred actor. Population and player gates belong to the caller. */
    public static boolean maySpawn(ServerLevel level, BlockPos feet, Kind kind, @Nullable Entity actor) {
        if (kind == null || actor != null && (actor.level() != level || !actor.isAlive() || actor.isRemoved()
                || actor.isPassenger() || actor.isVehicle() || !actor.position().closerThan(feet.getBottomCenter(), .001)))
            return false;
        var surface = StoneTreantHabitat.authorized(level, feet);
        if (surface == null || !ticking(level, feet)) return false;
        int x = feet.getX(), z = feet.getZ();
        var place = surface.habitat(x, z);
        if (place == null || !inRange(surface, place, x, z, kind)) return false;
        var source = level.getChunkSource();
        var chunk = source.getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
        if (chunk == null || !soil(kind, chunk.getBlockState(feet.below()))
                || !chunk.getBlockState(feet).isAir()) return false;
        // The biome manager can select a quart in the neighbouring chunk.
        if (!NpcLoadedChunks.ready(level, new AABB(feet).inflate(4)) || !accepts(kind, level.getBiome(feet))) return false;
        int r = kind.radius;
        for (int dx = -r; dx <= r; dx += 2 * r) for (int dz = -r; dz <= r; dz += 2 * r) {
            var corner = feet.offset(dx, 0, dz);
            if (!ticking(level, corner) || StoneTreantHabitat.authorized(level, corner) != surface) return false;
        }
        if (!spawnTerrain(surface, place, feet, kind, pos -> source.getChunkNow(pos.x, pos.z))) return false;
        return bodyClear(level, feet, kind, actor);
    }

    static boolean bodyClear(ServerLevel level, BlockPos feet, Kind kind, @Nullable Entity actor) {
        var box = body(feet, kind);
        if (actor != null) {
            var actual = actor.getBoundingBox();
            // Include float scale rounding, but never authorize a larger body on a smaller pad.
            if (actual.getXsize() > kind.width + .001 || actual.getZsize() > kind.width + .001
                    || actual.getYsize() > kind.height + .001) return false;
            box = box.minmax(actual);
        }
        return NpcLoadedChunks.ready(level, box) && !level.containsAnyLiquid(box) && level.noCollision(actor, box)
                && level.getEntities(actor, box, other -> other.isAlive() && !other.isSpectator()
                && (other instanceof LivingEntity || other.blocksBuilding || other.canBeCollidedWith())).isEmpty();
    }

    static AABB body(BlockPos feet, Kind kind) {
        double x = feet.getX() + .5, z = feet.getZ() + .5, w = kind.width / 2;
        return new AABB(x - w, feet.getY(), z - w, x + w, feet.getY() + kind.height, z + w);
    }

    private static boolean ticking(ServerLevel level, BlockPos pos) {
        return level.isPositionEntityTicking(pos) && level.areEntitiesLoaded(ChunkPos.asLong(pos));
    }

    /** One horizontal column. Apply to each crossed column of the swept body. No full pad or biome recheck. */
    public static boolean mayStay(ServerLevel level, BlockPos feet, Kind kind) {
        var surface = StoneTreantHabitat.authorized(level, feet);
        return surface != null && kind != null && ticking(level, feet)
                && NpcLoadedChunks.ready(level, new AABB(feet))
                && safeColumn(surface, feet.getX(), feet.getZ(), kind);
    }

    public static boolean chasing(ServerLevel level, BlockPos feet) {
        var surface = StoneTreantHabitat.authorized(level, feet);
        return surface != null && ticking(level,feet) && NpcLoadedChunks.ready(level,new AABB(feet))
                && chaseColumn(surface, feet.getX(), feet.getZ());
    }

    static boolean band(DemonAtlas atlas, int x, int z, Kind kind) {
        if (kind == Kind.ACID_WOLF) return StoneTreantHabitat.inBand(atlas, x, z);
        var points = atlas.marks();
        var camp = points.getFirst();
        double dx = (double) x - camp.x(), dz = (double) z - camp.z() + 3;
        double r2 = dx * dx + dz * dz;
        // Outer village slopes start at the inner edge of the existing 128-block warm-up apron.
        if (r2 < 392 * 392 || r2 > 1360 * 1360) return false;
        for (int i = 1; i < points.size(); i++) {
            dx = (double) x - points.get(i).x();
            dz = (double) z - points.get(i).z();
            int radius = i == 1 ? 180 : 48;
            if (dx * dx + dz * dz <= radius * radius) return false;
        }
        return true;
    }

    // The story tortoise starts at 392, not the predator's 520. Neither distance
    // applies to another island. Keep the same immutable owner across a whole pad.
    private static boolean inRange(IslandSurface surface, IslandSurface.Habitat place, int x, int z, Kind kind) {
        if (!place.story()) return place.contains(x, z);
        return kind == Kind.ACID_WOLF ? place.inBand(x, z) : band(surface.atlas(), x, z, kind);
    }

    static boolean safeColumn(IslandSurface surface, int x, int z, Kind kind) {
        return travel(surface, x, z, kind, false);
    }

    static boolean chaseColumn(IslandSurface surface, int x, int z) {
        return travel(surface, x, z, Kind.ACID_WOLF, true);
    }

    // TortoiseWalk and AcidWolfEntity check the swept columns against the same home
    // (24 / 32 / 40 blocks). Atlas-v1 influence areas are at least 1024 blocks apart.
    // Retaliation relaxes just the road exclusion; it never bypasses sites or dens.
    private static boolean travel(IslandSurface surface, int x, int z, Kind kind, boolean chase) {
        var place = surface.habitat(x, z);
        if (place == null || !inRange(surface, place, x, z, kind) || !place.awayFromDen(x, z)) return false;
        var c = place.terrain().sample(x, z);
        if (c.blend() != 1 || c.sea()) return false;
        if (kind != Kind.ACID_WOLF && (c.salt() || !place.story() && c.region() == Region.COAST)) return false;
        return chase ? place.outsideSites(x, z) : !c.trail() && place.marginsClear(x, z);
    }

    static boolean habitat(Kind kind, Column c) {
        if (c.blend() != 1 || c.sea() || c.trail()) return false;
        boolean upland = c.region() == Region.BADLANDS || c.region() == Region.MESA;
        if (kind == Kind.ACID_WOLF) return (upland || c.region() == Region.CANYON) && c.washEdge() <= 2.4;
        return upland && !c.salt() && c.washEdge() > 3;
    }

    private static boolean soil(Kind kind, BlockState state) {
        if (kind == Kind.ACID_WOLF) return state.is(DemonBlocks.get("dry_salt_crust"))
                || state.is(DemonBlocks.get("halite_stone")) || state.is(DemonBlocks.get("gravel_wash_stone"))
                || state.is(DemonBlocks.get("chalkstone"));
        return state.is(DemonBlocks.get("dry_red_earth")) || state.is(DemonBlocks.get("cracked_red_earth"))
                || state.is(DemonBlocks.get("coarse_red_sand"));
    }

    /** Detached and live paths share the same native-surface and headroom checks. */
    static boolean spawnTerrain(IslandSurface surface, BlockPos feet, Kind kind,
                                Function<ChunkPos, @Nullable ChunkAccess> loaded) {
        var place = surface.habitat(feet.getX(), feet.getZ());
        return place != null && inRange(surface, place, feet.getX(), feet.getZ(), kind)
                && spawnTerrain(surface, place, feet, kind, loaded);
    }

    private static boolean spawnTerrain(IslandSurface surface, IslandSurface.Habitat place, BlockPos feet, Kind kind,
                                        Function<ChunkPos, @Nullable ChunkAccess> loaded) {
        int x = feet.getX(), y = feet.getY(), z = feet.getZ(), r = kind.radius;
        var terrain = place.terrain();
        var centre = terrain.sample(x, z);
        if (!habitat(kind, centre) || centre.ground() + 1 != y || !place.marginsClear(x, z)) return false;
        int low = y - 1, high = low;
        // A centred four-block body touches five columns. The outer ring may differ by one
        // but the entire contact patch must support the same foot plane.
        int support = kind == Kind.ADULT ? 2 : 1;
        for (int cx = (x - r) >> 4; cx <= (x + r) >> 4; cx++) {
            for (int cz = (z - r) >> 4; cz <= (z + r) >> 4; cz++) {
                var at = new ChunkPos(cx, cz);
                var part = loaded.apply(at);
                if (part == null || !part.getPos().equals(at) || y <= part.getMinBuildHeight()
                        || y + 3 >= part.getMaxBuildHeight()) return false;
                for (int u = Math.max(x - r, at.getMinBlockX()); u <= Math.min(x + r, at.getMaxBlockX()); u++) {
                    for (int v = Math.max(z - r, at.getMinBlockZ()); v <= Math.min(z + r, at.getMaxBlockZ()); v++) {
                        if (!inRange(surface, place, u, v, kind)) return false;
                        var col = u == x && v == z ? centre : terrain.sample(u, v);
                        boolean under = Math.abs(u - x) <= support && Math.abs(v - z) <= support;
                        low = Math.min(low, col.ground());
                        high = Math.max(high, col.ground());
                        if (high - low > 1 || (under && col.ground() != y - 1) || !habitat(kind, col)
                                || !place.awayFromDen(u, v)
                                || !(place.story() ? place.trailClear(u, v) : place.marginsClear(u, v))) return false;
                        var floor = new BlockPos(u, col.ground(), v);
                        var state = part.getBlockState(floor);
                        if (!soil(kind, state) || state != IslandStrata.naturalTop(surface.atlas().seed(), u, v, col, part)
                                || part.getBlockEntityNbt(floor) != null) return false;
                        if (u == x && v == z && !StoneTreantHabitat.openSky(part, u, y, v)) return false;
                        int clearance = kind == Kind.ADULT ? 3 : 2;
                        for (int h = 1; h <= clearance; h++) {
                            var above = floor.above(h);
                            var block = part.getBlockState(above);
                            if (part.getBlockEntityNbt(above) != null || !block.getFluidState().isEmpty()) return false;
                            if (block.isAir()) continue;
                            if (h != 1 || u == x && v == z || !(block.is(DemonBlocks.get("withered_tuft"))
                                    || block.is(DemonBlocks.get("hookthorn_bush"))
                                    || block.is(DemonBlocks.get("rockfilm_lichen")))) return false;
                        }
                    }
                }
            }
        }
        return true;
    }
}
