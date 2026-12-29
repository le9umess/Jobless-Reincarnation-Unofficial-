package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

/**
 * A read-only survey for a roster supplied by the chapter. No roster discovery, tickets or movement.
 * Put the initiator first. A missing UUID is a shortage, never approval to drop a normal voter.
 * The caller verifies the actual site, world receipts, session and player readiness again before use.
 */
public final class ChapterSeats {
    private ChapterSeats() {}

    public static Map<UUID, Vec3> meadow(ServerLevel level, TurningPointSite site, List<ServerPlayer> players) {
        if (!local(level) || players.isEmpty()) return Map.of();
        Set<BlockPos> stage = new HashSet<>();
        var seats = arc(site, players.getFirst().position(), stage);
        if (seats.isEmpty()) return Map.of();
        // The original viewer already has a checked view. Keep this exact spot as the
        // owner's last resort if every new corridor crosses an obstacle. Still reserve
        // their whole body and send a real orientation teleport with a matching ACK.
        var candidates = new ArrayList<>(seats);
        if (!candidates.contains(players.getFirst().position())) candidates.add(players.getFirst().position());
        return survey(level, players, candidates, stage, site);
    }

    /** Centre is the original central landing feet, three blocks south of the fire. */
    public static Map<UUID, Vec3> camp(ServerLevel level, BlockPos centre, List<ServerPlayer> players) {
        if (!local(level) || players.isEmpty()) return Map.of();
        BlockPos fire = centre.north(3);
        // The generation stamp was checked by the landing lease. The hearth may since have been moved.
        if (!loaded(level, new AABB(fire))) return Map.of();
        return survey(level, players, rows(centre), campReserve(centre), null);
    }

    private static boolean local(ServerLevel level) {
        return level.getServer().isSameThread() && level.dimension() == Level.OVERWORLD
                && level.getServer().overworld() == level;
    }

    /** The cue axis points out of town. Positive depth goes behind the audience. */
    static List<Vec3> arc(TurningPointSite site, Vec3 viewer, Set<BlockPos> stage) {
        Vec3 centre = site.centre().getBottomCenter();
        // Preserve the actual first viewer's stage corridor, including the margin and both short steps.
        if (!site.fits(viewer, p -> { stage.add(p); return true; })) return List.of();
        var seats = new LinkedHashSet<Vec3>();
        Vec3 back = site.axis();
        Vec3 right = new Vec3(back.z, 0, -back.x);
        // First the staggered front three rows, then spare places along the rear arc.
        for (int row : new int[]{0, 2, 4, 6, 5, 3}) {
            for (int n = (row / 2) % 2; n <= 5; n += 2) {
                for (int side : new int[]{1, -1}) {
                    double depth = row - n * n * .055;
                    Vec3 at = BlockPos.containing(centre.add(back.scale(depth)).add(right.scale(n * side))).getBottomCenter();
                    if (stage.contains(BlockPos.containing(at)) || !site.fits(at, p -> true)) continue;
                    seats.add(at);
                }
            }
        }
        return List.copyOf(seats);
    }

    private static Set<BlockPos> campReserve(BlockPos centre) {
        var keep = new HashSet<BlockPos>();
        // Include both companion flanks, the hearth, the rack, the box and its approach.
        for (int x = -5; x <= 5; x++) keep.add(centre.offset(x, 0, -3));
        for (int x : new int[]{-5, 5}) for (int z = -2; z <= 0; z++) keep.add(centre.offset(x, 0, z));
        // CampCompanion.companionSpot searches the whole 5x5 around (+2,+3).
        for (int x = 0; x <= 4; x++) for (int z = 1; z <= 5; z++) keep.add(centre.offset(x, 0, z));
        return keep;
    }

    /** The authored terrain guarantees the central radius-seven disk at the landing grade. */
    static List<Vec3> rows(BlockPos centre) {
        var seats = new ArrayList<Vec3>();
        for (int x : new int[]{0, -3, 3}) seats.add(centre.offset(x, 0, 0).getBottomCenter());
        var reserved = campReserve(centre);
        for (int z : new int[]{2, 4, 6, 1, 3, 5, 0}) {
            for (int x : new int[]{0, -2, 2, -4, 4, -6, 6, -1, 1, -3, 3, -5, 5}) {
                if (x*x + z*z > 49) continue;
                BlockPos at = centre.offset(x, 0, z);
                if (!reserved.contains(at) && !seats.contains(at.getBottomCenter())) seats.add(at.getBottomCenter());
            }
        }
        return List.copyOf(seats);
    }

    private static Map<UUID, Vec3> survey(ServerLevel level, List<ServerPlayer> players, List<Vec3> seats,
                                         Set<BlockPos> reserved, @Nullable TurningPointSite site) {
        var roster = new LinkedHashMap<UUID, ServerPlayer>();
        for (var player : players) {
            if (player.getServer() != level.getServer() || roster.putIfAbsent(player.getUUID(), player) != null)
                return Map.of();
        }
        return assign(List.copyOf(roster.keySet()), seats, (id, at) -> {
            var player = roster.get(id);
            var standing = player.getDimensions(Pose.STANDING).makeBoundingBox(at);
            var body = standing.minmax(player.getBoundingBox().move(at.subtract(player.position())));
            boolean owner = site != null && player == players.getFirst();
            boolean original = owner && at.equals(player.position());
            // A sight-line cell can overlap the viewer's own standing box. Only the
            // actual viewer at the original point may use that exception.
            if (!safe(level, player, body, original ? Set.of() : reserved)) return null;
            if (site != null) {
                if (!ChapterOrigin.safeField(level, player, at)) return null;
                Vec3 eye = at.add(0, player.getEyeHeight(Pose.STANDING), 0);
                Vec3 g = site.guard().getBottomCenter().add(0, 1.38, 0);
                Vec3 p = site.performer().getBottomCenter().add(0, 1.38, 0);
                if (!visible(level, eye, g.lerp(p, .5)) || !visible(level, eye, g) || !visible(level, eye, p)
                        || !visible(level, eye, site.companion().getBottomCenter().add(0, 1.3, 0))) return null;
                // Only the first member can change the central viewing line. No earlier assignment
                // can conflict with this first successful probe.
                if (owner && !reserveView(site, at, reserved,
                        pos -> TurningPointSite.clear(level, pos, player))) return null;
            }
            return body;
        });
    }

    static boolean reserveView(TurningPointSite site, Vec3 at, Set<BlockPos> reserved, Predicate<BlockPos> clear) {
        var tentative = new HashSet<BlockPos>();
        if (!site.fits(at, p -> { tentative.add(p); return clear.test(p); })) return false;
        reserved.addAll(tentative);
        return true;
    }

    /** Pure assignment. A failed probe keeps the place available for a smaller or differently located player. */
    static Map<UUID, Vec3> assign(List<UUID> roster, List<Vec3> seats, BiFunction<UUID, Vec3, @Nullable AABB> probe) {
        if (new HashSet<>(roster).size() != roster.size()) return Map.of();
        var result = new LinkedHashMap<UUID, Vec3>();
        var occupied = new ArrayList<AABB>();
        for (var id : roster) {
            for (var at : seats) {
                if (result.containsValue(at)) continue;
                AABB body = probe.apply(id, at);
                if (body == null || occupied.stream().anyMatch(body::intersects)) continue;
                result.put(id, at);
                occupied.add(body);
                break;
            }
            if (result.size() == seats.size()) break;
        }
        return Collections.unmodifiableMap(result);
    }

    private static boolean loaded(ServerLevel level, AABB box) {
        if (!level.getWorldBorder().isWithinBounds(box) || !NpcLoadedChunks.ready(level, box)) return false;
        for (int x = (int)Math.floor(box.minX) >> 4; x <= (int)Math.floor(box.maxX) >> 4; x++)
            for (int z = (int)Math.floor(box.minZ) >> 4; z <= (int)Math.floor(box.maxZ) >> 4; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null || !level.areEntitiesLoaded(ChunkPos.asLong(x, z))
                        || !level.isPositionEntityTicking(new BlockPos(x << 4, (int)box.minY, z << 4))) return false;
        return true;
    }

    private static boolean visible(ServerLevel level, Vec3 eye, Vec3 contact) {
        return loaded(level, new AABB(eye, contact))
                && level.clip(new ClipContext(eye, contact, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    private static boolean safe(ServerLevel level, ServerPlayer player, AABB body, Set<BlockPos> reserved) {
        if (body.minY < level.getMinBuildHeight() + 1 || body.maxY >= level.getMaxBuildHeight()
                || body.getXsize() > 4 || body.getZsize() > 4 || body.getYsize() > 10
                || !loaded(level, body)) return false;
        BlockPos low = BlockPos.containing(body.minX, body.minY, body.minZ);
        BlockPos high = BlockPos.containing(body.maxX - 1e-7, body.maxY - 1e-7, body.maxZ - 1e-7);
        if (Math.abs(body.minY - low.getY()) > 1e-5) return false;
        var wall = RoaRampart.active(level);
        if (wall != null && wall.blocks(body)) return false;
        for (var cell : BlockPos.betweenClosed(low, high)) {
            if (!level.getBlockState(cell).isAir()) return false;
            if (cell.getY() != low.getY()) continue;
            if (reserved.contains(cell) || !SceneSite.safeGround(level, cell)) return false;
            var below = cell.below();
            var floor = level.getBlockState(below);
            if (!floor.isCollisionShapeFullBlock(level, below) || !floor.getFluidState().isEmpty()
                    || player.getType().isBlockDangerous(floor) || floor.is(BlockTags.PORTALS)
                    || floor.is(Blocks.POWDER_SNOW) || floor.is(DemonBlocks.get("camp_stone_hearth"))
                    || floor.is(DemonBlocks.get("drying_rack"))) return false;
            var chunk = level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4);
            if (chunk == null || chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, cell.getX(), cell.getZ()) >= cell.getY()
                    || !level.canSeeSky(cell.above())) return false;
        }
        return level.noCollision(player, body) && level.getEntities(player, body, e -> e.isAlive()).isEmpty();
    }
}
