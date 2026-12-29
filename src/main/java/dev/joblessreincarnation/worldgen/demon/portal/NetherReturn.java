package dev.joblessreincarnation.worldgen.demon.portal;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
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
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A single confirmed rescue. No portal search, bed consumption, spawn mutation or forced dismount. */
final class NetherReturn implements AutoCloseable {
    enum Result { WAITING, HOME, FAILED }
    private enum Kind { BED, SPAWN, HOME }
    private record Site(Kind kind, BlockPos pos) {}
    // Level 30 at the centre leaves a one-chunk entity-ticking rim for a bed on a chunk seam.
    private static final int DISTANCE = 3;
    private static final int RANGE = 6;
    private static final TicketType<UUID> RETURN = TicketType.create("jr_nether_rescue", UUID::compareTo, PortalRules.LOAD_TICKS + 10);

    private final ServerLevel world;
    private final UUID id;
    private final List<Site> sites = new ArrayList<>(3);
    private int index;
    @Nullable private ChunkPos ticket;
    private long until;

    NetherReturn(ServerPlayer player, UUID id) {
        world = player.serverLevel().getServer().overworld();
        this.id = id;
        BlockPos bed = player.getRespawnPosition();
        if (player.getRespawnDimension() == Level.OVERWORLD && bed != null) sites.add(new Site(Kind.BED, bed.immutable()));
        // getSharedSpawnPos() may query a heightmap at the border centre before we check it.
        sites.add(new Site(Kind.SPAWN, world.getLevelData().getSpawnPos().immutable()));
        DemonWorlds.home(world).ifPresent(pos -> sites.add(new Site(Kind.HOME, pos.immutable())));
    }

    Result tick(ServerPlayer player, long now) {
        while (index < sites.size()) {
            Site site = sites.get(index);
            BlockPos pos = site.pos;
            if (current(player, site) && world.isInWorldBounds(pos)
                    && world.getWorldBorder().isWithinBounds(pos)
                    && DemonWorlds.permits(world, new AABB(pos).inflate(RANGE, 0, RANGE))) {
                if (ready(pos)) {
                    BlockPos feet = site.kind == Kind.BED ? bedside(player, pos) : nearby(player, pos);
                    if (feet != null) return transfer(player, feet);
                } else if (ticket != null) {
                    if (now < until) return Result.WAITING;
                } else if (request(pos, now)) {
                    return Result.WAITING;
                }
            }
            close();
            index++;
        }
        return Result.FAILED;
    }

    private boolean current(ServerPlayer player, Site site) {
        return switch (site.kind) {
            case BED -> player.getRespawnDimension() == Level.OVERWORLD && site.pos.equals(player.getRespawnPosition());
            case SPAWN -> site.pos.equals(world.getLevelData().getSpawnPos());
            case HOME -> DemonWorlds.home(world).filter(site.pos::equals).isPresent();
        };
    }

    private boolean ready(BlockPos p) {
        for (int x = (p.getX()-RANGE)>>4; x <= (p.getX()+RANGE)>>4; x++) {
            for (int z = (p.getZ()-RANGE)>>4; z <= (p.getZ()+RANGE)>>4; z++) {
                if (world.getChunkSource().getChunkNow(x, z) == null || !world.areEntitiesLoaded(ChunkPos.asLong(x, z))
                        || !world.isPositionEntityTicking(new BlockPos(x<<4, p.getY(), z<<4))) return false;
            }
        }
        return true;
    }

    private boolean request(BlockPos p, long now) {
        ChunkPos chunk = new ChunkPos(p);
        // Check even the generation dependencies of a cold ticket before adding it.
        int padding = (DISTANCE + ChunkLevel.RADIUS_AROUND_FULL_CHUNK) * 16;
        var footprint = new AABB(chunk.getMinBlockX()-padding, p.getY(), chunk.getMinBlockZ()-padding,
                chunk.getMaxBlockX()+1+padding, p.getY()+1, chunk.getMaxBlockZ()+1+padding);
        if (!DemonWorlds.permits(world, footprint)) return false;
        ticket = chunk;
        until = now + PortalRules.LOAD_TICKS;
        world.getChunkSource().addRegionTicket(RETURN, chunk, DISTANCE, id, false);
        return true;
    }

    @Override public void close() {
        if (ticket == null) return;
        world.getChunkSource().removeRegionTicket(RETURN, ticket, DISTANCE, id, false);
        ticket = null;
    }

    @Nullable private BlockPos bedside(ServerPlayer player, BlockPos pos) {
        var first = world.getBlockState(pos);
        if (!(first.getBlock() instanceof BedBlock) || !BedBlock.canSetSpawn(world)
                || first.getValue(BedBlock.OCCUPIED)) return null;
        Direction facing = first.getValue(BedBlock.FACING);
        BedPart part = first.getValue(BedBlock.PART);
        BlockPos other = pos.relative(part == BedPart.HEAD ? facing.getOpposite() : facing);
        if (!world.isInWorldBounds(other) || !world.getWorldBorder().isWithinBounds(other)
                || !world.getBlockState(pos.above()).isAir() || !world.getBlockState(other.above()).isAir()) return null;
        var second = world.getBlockState(other);
        if (!second.is(first.getBlock()) || second.getValue(BedBlock.PART) == part
                || second.getValue(BedBlock.FACING) != facing || second.getValue(BedBlock.OCCUPIED)) return null;
        for (BlockPos half : List.of(pos, other)) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos feet = half.relative(direction);
                if (safe(player, feet)) return feet;
            }
        }
        return null;
    }

    @Nullable private BlockPos nearby(ServerPlayer player, BlockPos pos) {
        for (BlockPos at : BlockPos.withinManhattan(pos, 1, 0, 1)) {
            for (int dy : new int[]{0,1,-1}) {
                BlockPos feet = at.offset(0,dy,0);
                if (safe(player, feet)) return feet.immutable();
            }
            var chunk = world.getChunkSource().getChunkNow(at.getX()>>4, at.getZ()>>4);
            if (chunk == null) continue;
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()) + 1;
            BlockPos feet = new BlockPos(at.getX(), y, at.getZ());
            if (safe(player, feet)) return feet;
        }
        return null;
    }

    private boolean safe(ServerPlayer player, BlockPos feet) {
        Vec3 centre = Vec3.atBottomCenterOf(feet);
        AABB body = player.getDimensions(Pose.STANDING).makeBoundingBox(centre)
                .minmax(player.getBoundingBox().move(centre.subtract(player.position())));
        if (!(body.getXsize() > 0 && body.getXsize() <= 4 && body.getZsize() > 0 && body.getZsize() <= 4
                && body.getYsize() > 0 && body.getYsize() <= 10)
                || body.minY - 1 < world.getMinBuildHeight() || body.maxY > world.getMaxBuildHeight()
                || !world.getWorldBorder().isWithinBounds(body) || !DemonWorlds.permits(world, body)) return false;

        BlockPos min = BlockPos.containing(body.minX, body.minY, body.minZ);
        BlockPos max = BlockPos.containing(body.maxX - 1e-7, body.maxY - 1e-7, body.maxZ - 1e-7);
        for (BlockPos at : BlockPos.betweenClosed(min, max)) {
            if (!world.getBlockState(at).isAir()) return false;
            if (at.getY() != min.getY()) continue;
            BlockPos under = at.below();
            var floor = world.getBlockState(under);
            if (!floor.isCollisionShapeFullBlock(world, under) || !floor.getFluidState().isEmpty()
                    || player.getType().isBlockDangerous(floor) || floor.is(BlockTags.PORTALS)
                    || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.POWDER_SNOW)) return false;
        }
        return world.noCollision(player, body) && world.getEntities(player, body).isEmpty();
    }

    private Result transfer(ServerPlayer player, BlockPos feet) {
        if (player.isPassenger() || player.isVehicle() || !DemonWorlds.locked(world)
                || player.serverLevel().dimension() != Level.NETHER
                || !player.canChangeDimensions(player.serverLevel(), world)) return Result.FAILED;
        Vec3 target = Vec3.atBottomCenterOf(feet);
        var transition = new DimensionTransition(world, target, Vec3.ZERO, player.getYRot(), player.getXRot(),
                DimensionTransition.DO_NOTHING);
        if (player.changeDimension(transition) != player || player.serverLevel() != world
                || player.position().distanceToSqr(target) > 1e-6) return Result.FAILED;
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        // Recompute support in the new level instead of reusing a block in the Nether.
        player.setOnGround(!player.getAbilities().flying);
        return Result.HOME;
    }
}
