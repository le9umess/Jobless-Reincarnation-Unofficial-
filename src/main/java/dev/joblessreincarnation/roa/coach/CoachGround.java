package dev.joblessreincarnation.roa.coach;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Current FULL chunks only. The horse and the tail extend beyond the entity's square pick box. */
final class CoachGround {
    private static final double HALF_WIDTH = 2.375 / 2;
    private static final double REAR = 1.625;
    private static final double NOSE = 4.9;
    private static final double HALF_LENGTH = (NOSE + REAR) / 2;
    private static final double HEIGHT = 2.95;
    private static final double EPS = 1.0e-6;

    /** Separating axes of the oriented coach and an axis-aligned block, rider or collision shape. */
    private record Footprint(double x, double z, double forwardX, double forwardZ) {
        static Footprint at(Vec3 point, float yaw) {
            double radians = Math.toRadians(yaw);
            double dx = -Math.sin(radians), dz = Math.cos(radians);
            double offset = (NOSE - REAR) / 2;
            return new Footprint(point.x + dx * offset, point.z + dz * offset, dx, dz);
        }

        AABB bounds(double y) {
            double rx = HALF_LENGTH * Math.abs(forwardX) + HALF_WIDTH * Math.abs(forwardZ);
            double rz = HALF_LENGTH * Math.abs(forwardZ) + HALF_WIDTH * Math.abs(forwardX);
            return new AABB(x-rx, y, z-rz, x+rx, y+HEIGHT, z+rz);
        }

        // Callers intersect the world-axis bounds first.
        boolean overlaps(double minX, double minZ, double maxX, double maxZ) {
            double dx = (minX + maxX) * .5 - x, dz = (minZ + maxZ) * .5 - z;
            double rx = (maxX - minX) * .5, rz = (maxZ - minZ) * .5;
            double along = Math.abs(dx * forwardX + dz * forwardZ);
            double across = Math.abs(dx * forwardZ - dz * forwardX);
            return along < HALF_LENGTH + Math.abs(forwardX) * rx + Math.abs(forwardZ) * rz - EPS
                    && across < HALF_WIDTH + Math.abs(forwardZ) * rx + Math.abs(forwardX) * rz - EPS;
        }

        boolean overlaps(Footprint other) {
            // Test both sets of local axes. Either vehicle's horse can meet the other's tail
            // while both native pick boxes are still several blocks apart.
            return reaches(other) && other.reaches(this);
        }

        private boolean reaches(Footprint other) {
            double dx=other.x-x, dz=other.z-z;
            double aligned=Math.abs(forwardX*other.forwardX+forwardZ*other.forwardZ);
            double across=Math.abs(forwardX*other.forwardZ-forwardZ*other.forwardX);
            return Math.abs(dx*forwardX+dz*forwardZ) < HALF_LENGTH*(1+aligned)+HALF_WIDTH*across-EPS
                    && Math.abs(dx*forwardZ-dz*forwardX) < HALF_WIDTH*(1+aligned)+HALF_LENGTH*across-EPS;
        }

        boolean overlaps(AABB box) {
            return overlaps(box.minX, box.minZ, box.maxX, box.maxZ);
        }
    }

    private static boolean hazard(BlockState block) {
        return !block.getFluidState().isEmpty() || block.is(BlockTags.FIRE) || block.is(BlockTags.PORTALS)
                || block.is(Blocks.CACTUS) || block.is(Blocks.MAGMA_BLOCK) || block.is(Blocks.POWDER_SNOW)
                || block.is(Blocks.CAMPFIRE) || block.is(Blocks.SOUL_CAMPFIRE) || block.is(Blocks.SWEET_BERRY_BUSH)
                || block.is(Blocks.WITHER_ROSE) || block.is(Blocks.FARMLAND);
    }

    /** Supports a full column (including path blocks and slabs), never liquids, fence tops or a void. */
    private static double floor(ServerLevel world, int x, int z, double min, double max) {
        var pos = new BlockPos.MutableBlockPos();
        for (int y = Mth.floor(max - EPS); y >= Mth.floor(min) - 1; --y) {
            pos.set(x,y,z);
            var state = world.getBlockState(pos);
            if (hazard(state)) return Double.NaN;
            if (state.isAir()) continue;
            var shape = state.getCollisionShape(world,pos);
            if (shape.isEmpty()) continue;
            var box = shape.bounds();
            double top = y + box.maxY;
            if (top < min-EPS || top > max+EPS || box.maxY > 1 || box.minX > EPS || box.minZ > EPS
                    || box.maxX < 1-EPS || box.maxZ < 1-EPS) return Double.NaN;
            return top;
        }
        return Double.NaN;
    }

    static boolean loaded(ServerLevel world, Vec3 point) {
        var area = AABB.ofSize(point, 11, 1, 11);
        return NpcLoadedChunks.ready(world,area) && world.isPositionEntityTicking(BlockPos.containing(point));
    }

    static @Nullable Vec3 fit(ServerLevel world, RoaCoachEntity coach, Vec3 point, float yaw, double maxGrade,
                              LivingEntity owner, @Nullable LivingEntity companion) {
        var footprint = Footprint.at(point,yaw);
        var bounds = footprint.bounds(point.y);
        if (!world.getWorldBorder().isWithinBounds(bounds) || !loaded(world,point)) return null;
        double highest = Double.NEGATIVE_INFINITY, lowest = Double.POSITIVE_INFINITY;
        var pos = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(bounds.minX+EPS); x <= Mth.floor(bounds.maxX-EPS); x++) {
            for (int z = Mth.floor(bounds.minZ+EPS); z <= Mth.floor(bounds.maxZ-EPS); z++) {
                if (!footprint.overlaps(x,z,x+1,z+1)) continue;
                double ground = floor(world,x,z,point.y-1.0625,maxGrade);
                if (!Double.isFinite(ground)) return null;
                highest = Math.max(highest,ground);
                lowest = Math.min(lowest,ground);
                for (int y=Mth.floor(ground);y<ground+HEIGHT;y++) {
                    if (hazard(world.getBlockState(pos.set(x,y,z)))) return null;
                }
            }
        }
        if (highest-lowest > 1.0625 || highest < world.getMinBuildHeight() || highest+HEIGHT > world.getMaxBuildHeight()) return null;
        var body = footprint.bounds(highest);
        for (var shape : world.getBlockCollisions(coach,body)) {
            for (var box : shape.toAabbs()) if (body.intersects(box) && footprint.overlaps(box)) return null;
        }
        var nearby=world.getEntities(coach,body.inflate(NOSE,0,NOSE),e -> e!=owner && e!=companion && blocks(e));
        for (var obstacle : nearby) {
            if (obstacle instanceof RoaCoachEntity other) {
                if (footprint.overlaps(Footprint.at(other.position(),other.getYRot()))) return null;
            } else if (body.intersects(obstacle.getBoundingBox()) && footprint.overlaps(obstacle.getBoundingBox())) return null;
        }
        Vec3 fitted = new Vec3(point.x,highest,point.z);
        if (!roomAtSeat(world,coach,fitted,yaw,owner)) return null;
        if (companion!=null && !roomAtSeat(world,coach,fitted,yaw,companion)) return null;
        return fitted;
    }

    private static boolean blocks(Entity entity) {
        if (entity.getRootVehicle() instanceof RoaCoachEntity other && !other.occupied()) return false;
        return entity.isAlive() && !entity.isSpectator() && (entity instanceof LivingEntity
                || entity instanceof RoaCoachEntity || entity.canBeCollidedWith() || entity.isVehicle());
    }

    private static boolean roomAtSeat(ServerLevel world, RoaCoachEntity coach, Vec3 point, float yaw, LivingEntity passenger) {
        Vec3 feet = point.add(RoaCoachEntity.seat(passenger,yaw)).subtract(passenger.getVehicleAttachmentPoint(coach));
        var box = passenger.getDimensions(Pose.STANDING).makeBoundingBox(feet);
        return box.maxY<=world.getMaxBuildHeight() && world.getWorldBorder().isWithinBounds(box)
                && NpcLoadedChunks.ready(world,box) && !world.containsAnyLiquid(box)
                && !world.getBlockCollisions(passenger,box).iterator().hasNext();
    }

    /** Give each occupant an independent dry standing space. No search beyond the loaded coach neighbourhood. */
    static @Nullable Vec3 exit(ServerLevel world, RoaCoachEntity coach, LivingEntity rider, @Nullable AABB reserved) {
        var forward = Vec3.directionFromRotation(0,coach.getYRot());
        var side = new Vec3(forward.z,0,-forward.x);
        for (int offset : new int[]{0,-1,1,-2,2}) {
            for (int direction : new int[]{1,-1}) {
                var point = coach.position().add(side.scale(2.2*direction)).add(forward.scale(offset));
                var landing = standing(world,coach,rider,point,reserved);
                if (landing!=null) return landing;
            }
        }
        return standing(world,coach,rider,coach.position().subtract(forward.scale(2.75)),reserved);
    }

    /** Last resort after the normal door checks time out: recheck the closest loaded pair,
     * including ground under the vehicle that will be free once the vehicle retires. */
    static @Nullable Vec3 nearbyExit(ServerLevel world, RoaCoachEntity coach, LivingEntity rider, @Nullable AABB reserved) {
        var origin=coach.position();
        Vec3 best=null;
        double nearest=Double.MAX_VALUE;
        for (int dx=-6;dx<=6;dx++) for (int dz=-6;dz<=6;dz++) {
            double distance=dx*dx+dz*dz;
            if (distance>=nearest || distance>36) continue;
            var safe=standing(world,coach,rider,origin.add(dx,0,dz),reserved);
            if (safe!=null) {
                best=safe;
                nearest=distance;
            }
        }
        return best;
    }

    private static @Nullable Vec3 standing(ServerLevel world, RoaCoachEntity coach, LivingEntity rider, Vec3 point, @Nullable AABB reserved) {
        int x=Mth.floor(point.x), z=Mth.floor(point.z);
        var dimensions = rider.getDimensions(Pose.STANDING);
        if (!NpcLoadedChunks.ready(world,dimensions.makeBoundingBox(point).inflate(1))) return null;
        double y=floor(world,x,z,point.y-1.0625,point.y+1);
        if (!Double.isFinite(y) || y<world.getMinBuildHeight() || y+dimensions.height()>world.getMaxBuildHeight()) return null;
        var feet = new Vec3(x+.5,y,z+.5);
        var box = dimensions.makeBoundingBox(feet);
        if (reserved!=null && box.intersects(reserved) || !world.getWorldBorder().isWithinBounds(box)
                || !world.isPositionEntityTicking(BlockPos.containing(feet)) || world.containsAnyLiquid(box)
                || !world.noCollision(rider,box) || !world.getEntities(rider,box,e->e!=coach && e.getVehicle()!=coach && blocks(e)).isEmpty()) return null;
        if (BlockPos.betweenClosedStream(box).anyMatch(p -> hazard(world.getBlockState(p)))) return null;
        return feet;
    }

    private CoachGround() {}
}
