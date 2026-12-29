package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Status;
import dev.joblessreincarnation.worldgen.demon.boundary.DemonBoundary;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One bounded request. No dimension creation, portal search, movement, bed use or synchronous terrain reads. */
final class ChapterLanding implements AutoCloseable {
    private static final int DISTANCE = 3, WAIT = 160, RADIUS = 4;
    private static final TicketType<UUID> TICKET = TicketType.create("jr_chapter_home", UUID::compareTo, WAIT + 120);
    private enum Kind { ORIGINAL, BED, SPAWN, HOME }
    private record Site(Kind kind, ServerLevel level, BlockPos centre) {}

    private final ChapterOrigin origin;
    private final List<Site> sites = new ArrayList<>(4);
    private final UUID ticket = UUID.randomUUID();
    private int index;
    private long until;
    private @Nullable Site held;
    private @Nullable Spot selected;

    ChapterLanding(ServerPlayer p, ChapterOrigin origin, BlockPos home) {
        this.origin = origin;
        var server = p.serverLevel().getServer();
        var world = server.overworld();
        var source = server.getLevel(origin.source().dimension());
        if (source != null) {
            sites.add(new Site(Kind.ORIGINAL, source, originalCentre(source, origin)));
        }
        var bed = p.getRespawnPosition();
        if (p.getRespawnDimension() == Level.OVERWORLD && bed != null)
            sites.add(new Site(Kind.BED, world, bed.immutable()));
        // getSharedSpawnPos may read a cold heightmap when the default spawn is outside the border.
        sites.add(new Site(Kind.SPAWN, world, world.getLevelData().getSpawnPos().immutable()));
        sites.add(new Site(Kind.HOME, world, home.immutable()));
    }

    // World bounds can change after gathering. The saved dry backup always belongs to this dimension.
    static BlockPos originalCentre(ServerLevel world, ChapterOrigin origin) {
        var at = BlockPos.containing(origin.source().feet());
        return world.isInWorldBounds(at) && world.getWorldBorder().isWithinBounds(at)
                ? at : BlockPos.containing(origin.safe().feet());
    }

    Spot position() {
        if (selected == null) throw new IllegalStateException("No safe return point");
        return selected;
    }

    Status advance(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        long now = server.getTickCount();
        while (index < sites.size()) {
            var site = sites.get(index);
            var world = site.level;
            var at = site.centre;
            if (server.getLevel(world.dimension()) == world && current(p, site)
                    && (p.serverLevel() == world || p.canChangeDimensions(p.serverLevel(), world))
                    && world.isInWorldBounds(at) && world.getWorldBorder().isWithinBounds(at)
                    && DemonWorlds.permits(world, new AABB(at).inflate(8, 0, 8))) {
                if (held == null && !request(site, now)) { index++; continue; }
                if (loaded(world, at, 8)) {
                    selected = switch (site.kind) {
                        case ORIGINAL -> original(world, p);
                        case BED -> bedside(world, p, at);
                        case SPAWN, HOME -> fallback(world, p, at);
                    };
                    if (selected != null) return Status.READY;
                } else if (now < until && now >= until - WAIT) return Status.WAITING;
            }
            close();
            index++;
        }
        return Status.FAILED;
    }

    private boolean current(ServerPlayer p, Site site) {
        return switch (site.kind) {
            case ORIGINAL -> true;
            case BED -> p.getRespawnDimension() == Level.OVERWORLD && site.centre.equals(p.getRespawnPosition());
            case SPAWN -> site.centre.equals(site.level.getLevelData().getSpawnPos());
            case HOME -> DemonWorlds.home(site.level).filter(site.centre::equals).isPresent();
        };
    }

    private boolean request(Site site, long now) {
        var chunk = new ChunkPos(site.centre);
        int padding = (DISTANCE + ChunkLevel.RADIUS_AROUND_FULL_CHUNK) * 16;
        var footprint = new AABB(chunk.getMinBlockX() - padding, site.centre.getY(), chunk.getMinBlockZ() - padding,
                chunk.getMaxBlockX() + 1 + padding, site.centre.getY() + 1, chunk.getMaxBlockZ() + 1 + padding);
        if (!DemonWorlds.permits(site.level, footprint)) return false;
        held = site;
        until = now + WAIT;
        site.level.getChunkSource().addRegionTicket(TICKET, chunk, DISTANCE, ticket, false);
        return true;
    }

    @Override public void close() {
        if (held == null) return;
        held.level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(held.centre), DISTANCE, ticket, false);
        held = null;
    }

    private static boolean loaded(ServerLevel world, BlockPos at, int radius) {
        for (int x = (at.getX() - radius) >> 4; x <= (at.getX() + radius) >> 4; x++)
            for (int z = (at.getZ() - radius) >> 4; z <= (at.getZ() + radius) >> 4; z++)
                if (world.getChunkSource().getChunkNow(x, z) == null || !world.areEntitiesLoaded(ChunkPos.asLong(x, z))
                        || !world.isPositionEntityTicking(new BlockPos(x << 4, at.getY(), z << 4))) return false;
        return true;
    }

    private @Nullable Spot original(ServerLevel world, ServerPlayer p) {
        if (safe(world, p, origin.source())) return origin.source();
        if (safe(world, p, origin.safe())) return origin.safe();
        return nearby(world, p, origin.source());
    }

    /** Recheck the exact sub-block stance before trying any block centre. */
    static @Nullable Spot nearby(ServerLevel level, ServerPlayer p, Spot source) {
        if (safe(level, p, source)) return source;
        for (var pos : BlockPos.withinManhattan(BlockPos.containing(source.feet()), RADIUS, 2, RADIUS)) {
            var candidate = centre(level, p, source, pos);
            if (candidate != null) return candidate;
        }
        return null;
    }

    private static @Nullable Spot centre(ServerLevel level, ServerPlayer p, Spot angles, BlockPos pos) {
        if (!level.isInWorldBounds(pos)) return null;
        var next = new Spot(level.dimension(), pos.getBottomCenter(), angles.yaw(), angles.pitch());
        return safe(level, p, next) ? next : null;
    }

    private @Nullable Spot fallback(ServerLevel level, ServerPlayer p, BlockPos at) {
        for (var pos : BlockPos.withinManhattan(at, 2, 0, 2)) {
            for (int dy : new int[]{0, 1, -1}) {
                var spot = centre(level, p, origin.source(), pos.above(dy));
                if (spot != null) return spot;
            }
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) continue;
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()) + 1;
            var spot = centre(level, p, origin.source(), new BlockPos(pos.getX(), y, pos.getZ()));
            if (spot != null) return spot;
        }
        return null;
    }

    private @Nullable Spot bedside(ServerLevel level, ServerPlayer p, BlockPos at) {
        var first = level.getBlockState(at);
        if (!(first.getBlock() instanceof BedBlock))
            return p.isRespawnForced() ? centre(level, p, origin.source(), at) : null;
        if (!BedBlock.canSetSpawn(level) || first.getValue(BedBlock.OCCUPIED)) return null;
        var facing = first.getValue(BedBlock.FACING);
        var part = first.getValue(BedBlock.PART);
        var other = at.relative(part == BedPart.HEAD ? facing.getOpposite() : facing);
        if (!level.isInWorldBounds(other) || !level.getWorldBorder().isWithinBounds(other)
                || !level.getBlockState(at.above()).isAir() || !level.getBlockState(other.above()).isAir()) return null;
        var second = level.getBlockState(other);
        if (!second.is(first.getBlock()) || second.getValue(BedBlock.PART) == part
                || second.getValue(BedBlock.FACING) != facing || second.getValue(BedBlock.OCCUPIED)) return null;
        for (var half : List.of(at, other)) for (var side : Direction.Plane.HORIZONTAL) {
            var spot = centre(level, p, origin.source(), half.relative(side));
            if (spot != null) return spot;
        }
        return null;
    }

    static boolean safe(ServerLevel level, ServerPlayer p, Spot spot) {
        if (spot.dimension() != level.dimension()) return false;
        var feet = spot.feet();
        var body = p.getDimensions(Pose.STANDING).makeBoundingBox(feet)
                .minmax(p.getBoundingBox().move(feet.subtract(p.position())));
        if (!(body.getXsize() > 0 && body.getXsize() <= 4 && body.getZsize() > 0 && body.getZsize() <= 4
                && body.getYsize() > 0 && body.getYsize() <= 10)
                || body.minY - 1 < level.getMinBuildHeight() || body.maxY > level.getMaxBuildHeight()
                || body.minX < level.getWorldBorder().getMinX() || body.maxX > level.getWorldBorder().getMaxX()
                || body.minZ < level.getWorldBorder().getMinZ() || body.maxZ > level.getWorldBorder().getMaxZ()
                || !DemonWorlds.permits(level, body) || !DemonBoundary.allowsArrival(level, p, feet, 0)
                || !loaded(level, BlockPos.containing(feet), 4)) return false;
        var floor = BlockPos.containing(body.minX, body.minY - 1e-6, body.minZ);
        var top = BlockPos.containing(body.maxX - 1e-7, body.maxY - 1e-7, body.maxZ - 1e-7);
        for (var cell : BlockPos.betweenClosed(floor, top)) {
            var state = level.getBlockState(cell);
            if (cell.getY() != floor.getY()) {
                if (!state.isAir()) return false;
                continue;
            }
            if (!state.getFluidState().isEmpty() || p.getType().isBlockDangerous(state)
                    || state.is(BlockTags.PORTALS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)) return false;
            double height = state.isCollisionShapeFullBlock(level, cell) ? 1
                    : state.is(Blocks.DIRT_PATH) ? 15.0 / 16
                    : state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM ? 0.5 : 0;
            if (height == 0 || Math.abs(body.minY - cell.getY() - height) > 1e-6) return false;
        }
        return level.noCollision(p, body) && level.getEntities(p, body).isEmpty();
    }
}
