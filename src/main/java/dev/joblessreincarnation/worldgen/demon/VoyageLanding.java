package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.VoyagePass.Place;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A single bounded loading request, held across the vanilla position acknowledgement.
 * A server preparing a ballot may sample only the three predetermined camp positions. */
final class VoyageLanding implements AutoCloseable {
    private static final int DISTANCE = 3, WAIT = 400;
    private static final TicketType<UUID> TICKET = TicketType.create("jr_voyage",UUID::compareTo,WAIT+120);
    private final UUID request = UUID.randomUUID();
    private final ServerLevel world;
    private final DemonLedger.Snapshot snapshot;
    private final List<Place> choices;
    private final boolean camp;
    private long until;
    private int index;
    private @Nullable ChunkPos held;
    private @Nullable Place landing;

    VoyageLanding(ServerLevel world, DemonLedger.Snapshot snapshot, @Nullable Place home) {
        this.world = world;
        this.snapshot = snapshot;
        camp = home == null;
        choices = camp ? campSpots(snapshot.atlas()) : returnSpots(home,snapshot.identity().home());
    }

    static List<Place> campSpots(DemonAtlas atlas) {
        var point = atlas.marks().getFirst();
        var profile = new IslandTerrain(atlas,atlas.main());
        var result = new ArrayList<Place>();
        for (int dx : new int[]{0,-3,3}) {
            int x = point.x()+dx, z = point.z();
            var feet = new BlockPos(x,profile.sample(x,z).ground()+1,z);
            result.add(Place.at(feet,180));
        }
        return List.copyOf(result);
    }

    static List<Place> returnSpots(Place original, BlockPos start) {
        var points = new ArrayList<Place>();
        points.add(original);
        for (var centre : List.of(BlockPos.containing(original.feet()),start)) {
            for (BlockPos pos : BlockPos.withinManhattan(centre,2,1,2)) {
                // Saturated edges or build-height endpoints must not discard the
                // remaining neighbours, nor the independent initial-spawn fallback.
                if (pos.getY() < -63 || pos.getY() > 318 || pos.getX() < -30_000_000
                        || pos.getX() >= 30_000_000 || pos.getZ() < -30_000_000 || pos.getZ() >= 30_000_000) continue;
                Place next = new Place(pos.getBottomCenter(),original.yaw(),original.pitch());
                if (!next.equals(original)) points.add(next);
            }
        }
        return List.copyOf(points);
    }

    enum Status { WAITING, READY, FAILED }

    Status advance(ServerPlayer traveler, long now) {
        if (landing != null) return Status.READY;
        while (index < choices.size()) {
            Place target = choices.get(index);
            Vec3 pos = target.feet();
            BlockPos at = BlockPos.containing(pos);
            if (!world.isInWorldBounds(at) || !world.getWorldBorder().isWithinBounds(at)) {
                index++;
                continue;
            }
            if (held == null || !near(held,at)) {
                close();
                held = new ChunkPos(at);
                until = now + WAIT;
                world.getChunkSource().addRegionTicket(TICKET,held,DISTANCE,request,false);
            }
            if (!ready(at)) {
                if (now < until) return Status.WAITING;
                // A cold origin must not prevent trying the independent home
                // anchor. Skip only the unavailable cluster, not every choice.
                var failed = held;
                close();
                do {
                    index++;
                } while (index < choices.size() && near(failed,BlockPos.containing(choices.get(index).feet())));
                continue;
            }
            if (safe(world,traveler,target) && (!camp || stamped())) {
                landing = target;
                return Status.READY;
            }
            index++;
        }
        close();
        return Status.FAILED;
    }

    /** Refresh a confirmed camp reservation while the outside chapter plays. Never replace missing terrain. */
    boolean retained(ServerPlayer traveler, long now) {
        if (!camp || landing == null || held == null) return false;
        if (now >= until - 100) {
            world.getChunkSource().addRegionTicket(TICKET, held, DISTANCE, request, false);
            until = now + WAIT;
        }
        return ready(BlockPos.containing(landing.feet())) && stamped() && safe(world, traveler, landing);
    }

    Place position() {
        if (landing == null) throw new IllegalStateException("No safe landing");
        return landing;
    }

    private static boolean near(ChunkPos p, BlockPos pos) {
        return pos.getX()-3 >= p.getMinBlockX()-16 && pos.getZ()-3 >= p.getMinBlockZ()-16
                && pos.getX()+3 <= p.getMaxBlockX()+16 && pos.getZ()+3 <= p.getMaxBlockZ()+16;
    }

    private boolean ready(BlockPos pos) {
        for (int x=(pos.getX()-3)>>4; x<=(pos.getX()+3)>>4; x++)
            for (int z=(pos.getZ()-3)>>4; z<=(pos.getZ()+3)>>4; z++)
                if (world.getChunkSource().getChunkNow(x,z)==null || !world.areEntitiesLoaded(ChunkPos.asLong(x,z))
                        || !world.isPositionEntityTicking(new BlockPos(x<<4,pos.getY(),z<<4))) return false;
        return !camp || world.getChunkSource().getChunkNow(fire().getX()>>4,fire().getZ()>>4) != null;
    }

    private BlockPos fire() { return BlockPos.containing(choices.getFirst().feet()).north(3); }
    private boolean stamped() { return stamped(world, snapshot, fire()); }

    static boolean stamped(ServerLevel world, DemonLedger.Snapshot snapshot, BlockPos fire) {
        var chunk = world.getChunkSource().getChunkNow(fire.getX()>>4,fire.getZ()>>4);
        if (chunk == null || !chunk.hasData(ModAttachments.ISLAND_FEATURES)) return false;
        var tag = chunk.getData(ModAttachments.ISLAND_FEATURES);
        return tag.hasUUID("world") && tag.getUUID("world").equals(snapshot.identity().world())
                && tag.getBoolean("story") && tag.getInt("atlas") == DemonAtlas.VERSION
                && tag.getLong("chunk") == chunk.getPos().toLong() && tag.getLong("camp") == fire.asLong();
    }

    static boolean safe(ServerLevel world, ServerPlayer player, Place place) {
        var p = place.feet();
        AABB body = player.getDimensions(Pose.STANDING).makeBoundingBox(p)
                .minmax(player.getBoundingBox().move(p.subtract(player.position())));
        if (body.minY < world.getMinBuildHeight()+1 || body.maxY >= world.getMaxBuildHeight()
                || body.minX < world.getWorldBorder().getMinX() || body.maxX > world.getWorldBorder().getMaxX()
                || body.minZ < world.getWorldBorder().getMinZ() || body.maxZ > world.getWorldBorder().getMaxZ()
                || body.getXsize() > 4 || body.getZsize() > 4 || body.getYsize() > 10) return false;
        BlockPos low = BlockPos.containing(body.minX,body.minY,body.minZ);
        BlockPos high = BlockPos.containing(body.maxX-1e-7,body.maxY-1e-7,body.maxZ-1e-7);
        if (Math.abs(body.minY-low.getY()) > 1e-5) return false;
        for (var cell : BlockPos.betweenClosed(low,high)) {
            if (!world.isPositionEntityTicking(cell) || !world.getBlockState(cell).isAir()) return false;
            if (cell.getY() == low.getY()) {
                var support = cell.below();
                var floor = world.getBlockState(support);
                if (!floor.isCollisionShapeFullBlock(world,support) || !floor.getFluidState().isEmpty()
                        || player.getType().isBlockDangerous(floor) || floor.is(BlockTags.PORTALS)
                        || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.POWDER_SNOW)) return false;
            }
        }
        return world.noCollision(player,body) && world.getEntities(player,body).isEmpty();
    }

    @Override public void close() {
        if (held != null) world.getChunkSource().removeRegionTicket(TICKET,held,DISTANCE,request,false);
        held = null;
    }
}
