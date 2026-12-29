package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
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

/** A wild pack uses one already active chunk. No tickets, terrain work, entity creation or reservations. */
public final class CoyoteHabitat {
    static final ResourceKey<Biome> MESA = ResourceKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "demon_ochre_mesa"));
    private static final int[] OFFSETS = {3, -3};
    private static final int MIN_GROUND = 91;

    private CoyoteHabitat() {}

    /** The caller owns natural-spawn permission, players, population limits and atomic pack admission. */
    public static List<BlockPos> formation(ServerLevel world, BlockPos feet, @Nullable Entity actor) {
        if (feet.getY() <= MIN_GROUND || actor != null && (actor.level() != world || actor.isRemoved())) return List.of();
        var surface = StoneTreantHabitat.authorized(world, feet);
        if (surface == null) return List.of();
        var place = surface.habitat(feet.getX(), feet.getZ());
        if (place == null || !hot(world, feet)) return List.of();
        var owner = world.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
        if (owner == null) return List.of();
        return formationOn(surface, place, owner, feet, pos -> {
            // The cell is in the same ticking owner. Check live bed/spawn and border rules per actor;
            // even a biome quart at an edge must never be obtained from a cold neighbour.
            if (StoneTreantHabitat.authorized(world, pos) != surface || !world.isPositionEntityTicking(pos)
                    || !NpcLoadedChunks.ready(world, new AABB(pos).inflate(4)) || !world.getBiome(pos).is(MESA))
                return false;
            double scale = pos.equals(feet) ? 1.10 : 1;
            var box = AABB.ofSize(pos.getBottomCenter().add(0, .675 * scale, 0),
                    .98 * scale, 1.35 * scale, .98 * scale);
            return world.noCollision(actor, box) && world.getEntities(actor, box, other -> other.isAlive()
                    && !other.isSpectator() && (other instanceof LivingEntity || other.blocksBuilding
                    || other.canBeCollidedWith())).isEmpty();
        });
    }

    /** Horizontal pursuit/target gate, not a navigation or strike ray. No mesa, elevation or flat-pad
     * requirement here. Check each crossed column and recheck on contact. */
    public static boolean safe(ServerLevel world, BlockPos feet) {
        var surface = StoneTreantHabitat.authorized(world, feet);
        return surface != null && hot(world, feet) && safeColumn(surface, feet.getX(), feet.getZ());
    }

    // Retaliation relaxes only the trade road buffer. Keep every other exclusion.
    public static boolean chasing(ServerLevel world, BlockPos feet) {
        var surface = StoneTreantHabitat.authorized(world, feet);
        return surface != null && hot(world, feet) && chaseColumn(surface, feet.getX(), feet.getZ(),false);
    }

    static boolean chaseColumn(IslandSurface surface,int x,int z,boolean saltGully) {
        var place = surface.habitat(x, z);
        if (place == null || !place.inBand(x, z) || !place.awayFromDen(x, z)) return false;
        var column = place.terrain().sample(x, z);
        return column.blend() == 1 && !column.sea() && (saltGully || !column.salt())
                && place.outsideSites(x, z);
    }

    private static boolean hot(ServerLevel world, BlockPos pos) {
        return world.isPositionEntityTicking(pos) && world.areEntitiesLoaded(ChunkPos.asLong(pos))
                && NpcLoadedChunks.ready(world, new AABB(pos));
    }

    static boolean outsideDen(@Nullable IslandSites.Site den, int x, int z) {
        if (den == null || den.kind() != IslandSites.Kind.DEN) return false;
        long dx = (long) x - den.x(), dz = (long) z - den.z();
        return dx * dx + dz * dz > 64L * 64L;
    }

    static boolean safeColumn(IslandSurface surface, int x, int z) {
        var place = surface.habitat(x, z);
        return place != null && safeColumn(place, x, z);
    }

    private static boolean safeColumn(IslandSurface.Habitat place, int x, int z) {
        if (!place.inBand(x, z) || !place.awayFromDen(x, z)) return false;
        var column = place.terrain().sample(x, z);
        return column.blend() == 1 && !column.sea() && !column.salt() && !column.trail()
                && place.marginsClear(x, z);
    }

    /** Admission callbacks may outlive a published cache slot. Reacquire once, then check
     * every member against that same immutable island and the live server permissions. */
    public static boolean safePack(ServerLevel world, List<BlockPos> pads) {
        if (pads.size() != 4) return false;
        var first = pads.getFirst();
        var surface = StoneTreantHabitat.authorized(world, first);
        if (surface == null || !hot(world, first)) return false;
        for (int i = 1; i < pads.size(); i++) {
            var feet = pads.get(i);
            if (StoneTreantHabitat.authorized(world, feet) != surface || !hot(world, feet)) return false;
        }
        return safePackOn(surface, pads);
    }

    static boolean safePackOn(IslandSurface surface, List<BlockPos> pads) {
        if (pads.size() != 4) return false;
        var first = pads.getFirst();
        var place = surface.habitat(first.getX(), first.getZ());
        if (place == null) return false;
        for (var feet : pads) {
            int x = feet.getX(), z = feet.getZ();
            if (!place.contains(x, z) || !safeColumn(place, x, z)) return false;
        }
        return true;
    }

    /** Detached terrain stage for the owning chunk. Each horizontal/vertical wing is tested at most once. */
    static List<BlockPos> formationOn(IslandSurface surface, ChunkAccess owner, BlockPos feet,
                                      Predicate<BlockPos> live) {
        var place = surface.habitat(feet.getX(), feet.getZ());
        return place == null ? List.of() : formationOn(surface, place, owner, feet, live);
    }

    private static List<BlockPos> formationOn(IslandSurface surface, IslandSurface.Habitat place,
                                               ChunkAccess owner, BlockPos feet, Predicate<BlockPos> live) {
        if (feet.getY() <= MIN_GROUND || feet.getY() <= owner.getMinBuildHeight()
                || feet.getY() + 1 >= owner.getMaxBuildHeight()) return List.of();
        // Never resolve a second island for a wing. A published wild layout without
        // a den is admitted by awayFromDen; an unpublished layout never reaches here.
        return square(feet, pos -> pad(surface, place, owner, pos, live));
    }

    static List<BlockPos> square(BlockPos feet, Predicate<BlockPos> allowed) {
        var first = feet.immutable();
        if (!allowed.test(first)) return List.of();
        int tried = 0, valid = 0;
        for (int dx : OFFSETS) {
            var across = first.offset(dx, 0, 0);
            if (!allowed.test(across)) continue;
            for (int dz : OFFSETS) {
                int bit = dz > 0 ? 1 : 2;
                var along = first.offset(0, 0, dz);
                if ((tried & bit) == 0) {
                    tried |= bit;
                    if (allowed.test(along)) valid |= bit;
                }
                if ((valid & bit) == 0) continue;
                var last = first.offset(dx, 0, dz);
                if (allowed.test(last)) return List.of(first, across, along, last);
            }
        }
        return List.of();
    }

    static boolean inside(ChunkPos owner, BlockPos feet) {
        return feet.getX() > owner.getMinBlockX() && feet.getX() < owner.getMaxBlockX()
                && feet.getZ() > owner.getMinBlockZ() && feet.getZ() < owner.getMaxBlockZ();
    }

    private static boolean pad(IslandSurface surface, IslandSurface.Habitat place,
                               ChunkAccess chunk, BlockPos feet, Predicate<BlockPos> live) {
        int x = feet.getX(), y = feet.getY(), z = feet.getZ();
        if (!inside(chunk.getPos(), feet) || !place.contains(x, z) || !soil(chunk.getBlockState(feet.below()))
                || !chunk.getBlockState(feet).isAir() || !chunk.getBlockState(feet.above()).isAir()) return false;
        // The four disjoint pads form a level 6x6 square. No synthetic fill, cleared plants or stored validity.
        for (int u = x - 1; u <= x + 1; u++) for (int v = z - 1; v <= z + 1; v++) {
            if (!place.inBand(u, v) || !place.awayFromDen(u, v)) return false;
            var c = place.terrain().sample(u, v);
            if (c.region() != IslandTerrain.Region.MESA || !StoneTreantHabitat.dry(c, y)) return false;
            var floor = new BlockPos(u, y - 1, v);
            var actual = chunk.getBlockState(floor);
            if (!soil(actual) || actual != IslandStrata.naturalTop(surface.atlas().seed(), u, v, c, chunk)
                    || chunk.getBlockEntityNbt(floor) != null) return false;
            for (int i = 1; i <= 2; i++) {
                var at = floor.above(i);
                var block = chunk.getBlockState(at);
                if (chunk.getBlockEntityNbt(at) != null || !block.getFluidState().isEmpty()) return false;
                if (block.isAir()) continue;
                if (i != 1 || u == x && v == z || !scrub(block)) return false;
            }
            if (place.story() && (u != x || v != z) && !place.trailClear(u, v)) return false;
        }
        if (!StoneTreantHabitat.openSky(chunk, x, y, z) || !place.marginsClear(x, z)) return false;
        // Check the remote footprint's full landmark and cave margins only after
        // the cheaper height, soil and clearance checks have accepted all nine cells.
        if (!place.story()) {
            for (int u = x - 1; u <= x + 1; u++) for (int v = z - 1; v <= z + 1; v++) {
                if ((u != x || v != z) && !place.marginsClear(u, v)) return false;
            }
        }
        return live.test(feet);
    }

    private static boolean soil(BlockState state) {
        return state.is(DemonBlocks.get("dry_red_earth")) || state.is(DemonBlocks.get("cracked_red_earth"))
                || state.is(DemonBlocks.get("coarse_red_sand"));
    }

    private static boolean scrub(BlockState state) {
        // The margin can contain the existing non-colliding mesa scrub; the four feet must be air.
        return state.is(DemonBlocks.get("withered_tuft")) || state.is(DemonBlocks.get("hookthorn_bush"));
    }
}
