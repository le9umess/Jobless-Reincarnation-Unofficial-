package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Read-only survey of the earthen dome and the two short walks from the tree. */
final class GraduationShelterGround {
    static final int RADIUS = 3;
    // Forward and clockwise offsets from the chosen trunk face, starting on the horse's side.
    private static final int[][] OFFSETS = {
            {0,6}, {2,6}, {4,4}, {6,2}, {6,0}, {5,-3}, {3,-5}, {0,-6},
            {-3,5}, {-6,2}, {-5,-3}, {-6,0}, {0,7}, {7,0}, {0,-7}, {-7,0}
    };

    static GraduationField.Shelter defaultMark(BlockPos root, Direction face) {
        return mark(root.relative(face.getClockWise(), 6).below(), root, face);
    }

    private static GraduationField.Shelter mark(BlockPos ground, BlockPos root, Direction face) {
        int dx = ground.getX() - root.getX(), dz = ground.getZ() - root.getZ();
        Direction right = face.getClockWise();
        int forward = dx * face.getStepX() + dz * face.getStepZ();
        int across = dx * right.getStepX() + dz * right.getStepZ();
        // Put the tutor on the near shoulder of a side-by-side approach from the knot.
        Direction teacherSide = Math.abs(across) >= Math.abs(forward) ? face.getOpposite() : right.getOpposite();
        return new GraduationField.Shelter(ground, teacherSide);
    }

    static @Nullable GraduationField.Shelter find(ServerLevel world, GraduationField.Site site,
            @Nullable BlockPos remembered, boolean oneStep) {
        if (remembered != null) {
            var saved = mark(remembered, site.root(), site.face());
            return valid(world, site, saved, oneStep) ? saved : null;
        }
        for (int[] offset : OFFSETS) {
            BlockPos column = site.root().relative(site.face(), offset[0]).relative(site.face().getClockWise(), offset[1]);
            if (GraduationField.horizontalDistanceSquared(column, site.centre()) > GraduationField.RADIUS * GraduationField.RADIUS)
                continue;
            BlockPos feet = GraduationField.surface(world, column.getX(), column.getZ());
            if (feet == null) continue;
            var next = mark(feet.below(), site.root(), site.face());
            if (valid(world, site, next, oneStep)) return next;
        }
        return null;
    }

    static boolean valid(ServerLevel world, GraduationField.Site site, GraduationField.Shelter shelter) {
        return valid(world, site, shelter, GraduationField.RULES.oneStep());
    }

    static boolean valid(ServerLevel world, GraduationField.Site site, GraduationField.Shelter shelter, boolean oneStep) {
        long distance = GraduationField.horizontalDistanceSquared(site.root(), shelter.ground());
        if (distance < 25 || distance > 64 || !clear(world, site, shelter)) return false;
        if (!walk(world, site, ModContent.CARAVAGGIO.get().getDimensions(), oneStep,
                Vec3.atBottomCenterOf(site.horse()), Vec3.atBottomCenterOf(shelter.horseFeet()))) return false;
        var tutorSize = ModContent.ROXY_TUTOR.get().getDimensions();
        Vec3 knot = site.tetherPose(), end = Vec3.atBottomCenterOf(shelter.teacherFeet());
        if (walk(world, site, tutorSize, oneStep, knot, end)) return true;
        // Her knot pose is only a few centimetres from the bark. She can round the face before
        // turning towards the dome, just as native ground navigation does.
        Direction right = site.face().getClockWise();
        double side = (end.x - knot.x) * right.getStepX() + (end.z - knot.z) * right.getStepZ();
        Vec3 corner = knot.relative(right, side >= 0 ? 1 : -1);
        return walk(world, site, tutorSize, oneStep, knot, corner, end);
    }

    /** Natural full-height soil under every column touched by the dome, open to the sky, including
     * columns touched only at a corner. A transparent roof still raises WORLD_SURFACE. */
    static boolean clear(ServerLevel world, GraduationField.Site site, GraduationField.Shelter shelter) {
        BlockPos ground = shelter.ground();
        AABB box = volume(ground);
        if (!NpcLoadedChunks.ready(world, box) || !world.getWorldBorder().isWithinBounds(box)
                || world.isOutsideBuildHeight(ground) || world.isOutsideBuildHeight(ground.above(3))) return false;
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                double x = Math.max(0, Math.abs(dx) - .5), z = Math.max(0, Math.abs(dz) - .5);
                if (x*x + z*z >= RADIUS*RADIUS) continue;
                BlockPos floor = ground.offset(dx, 0, dz);
                if (GraduationField.horizontalDistanceSquared(floor, site.centre()) > GraduationField.RADIUS * GraduationField.RADIUS
                        || site.plant() && Math.abs(floor.getX() - site.root().getX()) <= 2
                                        && Math.abs(floor.getZ() - site.root().getZ()) <= 2) return false;
                var chunk = world.getChunkSource().getChunkNow(floor.getX() >> 4, floor.getZ() >> 4);
                if (chunk == null || !GraduationField.soil(chunk.getBlockState(floor))) return false;
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, floor.getX() & 15, floor.getZ() & 15);
                if (top > ground.getY() + 3) return false;
                for (int y = ground.getY() + 1; y <= top; y++) {
                    if (!GraduationField.grass(chunk.getBlockState(floor.atY(y)))) return false;
                }
            }
        }
        return true;
    }

    /** A flat, continuous, body-width passage suffices for this short walk. Sweeping between samples
     * also checks the horse's flanks and supporting columns between block centres. */
    private static boolean corridor(ServerLevel world, GraduationField.Site site, Vec3 start,
            Vec3 end, EntityDimensions size) {
        if (start.y != end.y) return false;
        AABB trunk = new AABB(site.root()).expandTowards(0, 2, 0);
        AABB previous = size.makeBoundingBox(start);
        int steps = Math.max(1, (int) Math.ceil(start.distanceTo(end) * 2));
        for (int i = 1; i <= steps; i++) {
            AABB next = size.makeBoundingBox(start.lerp(end, (double) i / steps));
            AABB swept = previous.minmax(next);
            if (trunk.intersects(swept) || !GraduationField.safeMark(world, site.centre(), swept)) return false;
            previous = next;
        }
        return true;
    }

    private static boolean walk(ServerLevel world, GraduationField.Site site, EntityDimensions size, boolean oneStep, Vec3... path) {
        boolean flat = true;
        for (int i = 1; i < path.length && flat; i++) flat = corridor(world, site, path[i-1], path[i], size);
        if (flat || !oneStep) return flat;
        int start = (int) path[0].y, end = (int) path[path.length-1].y;
        if (Math.abs(start-end) > 1) return false;
        // One consistent pair of elevations for the entire walk, including a turn around the trunk.
        return stepWalk(world, site, size, Math.min(start,end), path)
                || start == end && stepWalk(world, site, size, start-1, path);
    }

    private static boolean stepWalk(ServerLevel world, GraduationField.Site site, EntityDimensions size, int low, Vec3[] path) {
        AABB previous = size.makeBoundingBox(path[0]);
        if (support(world, site, previous, low) != previous.minY) return false;
        for (int leg = 1; leg < path.length; leg++) {
            Vec3 from = path[leg-1], to = path[leg];
            int steps = Math.max(1, (int)Math.ceil(Math.hypot(to.x-from.x,to.z-from.z)*4));
            for (int i = 1; i <= steps; i++) {
                Vec3 at = from.lerp(to,(double)i/steps);
                AABB nominal = size.makeBoundingBox(new Vec3(at.x,low,at.z));
                int y = support(world, site, nominal, low);
                if (y == Integer.MIN_VALUE) return false;
                AABB next = nominal.move(0,y-low,0);
                double top = Math.max(previous.minY,next.minY);
                AABB across = previous.move(0,top-previous.minY,0).minmax(next.move(0,top-next.minY,0));
                int middle = support(world, site, across, low);
                if (middle == Integer.MIN_VALUE || middle > top || !GraduationField.clearBody(world,across)) return false;
                if (previous.minY != next.minY) {
                    // Rise before crossing a riser; cross its lip before descending. A diagonal body
                    // sweep would cut through the very soil supporting the high side.
                    AABB lower = previous.minY < next.minY ? previous : next;
                    if (!GraduationField.clearBody(world,lower.expandTowards(0,1,0))) return false;
                }
                previous = next;
            }
        }
        return previous.minY == path[path.length-1].y;
    }

    /** Every column under the swept body must have an exposed, dry, full-height natural footing. */
    private static int support(ServerLevel world, GraduationField.Site site, AABB body, int low) {
        if (!NpcLoadedChunks.ready(world,body) || !world.getWorldBorder().isWithinBounds(body)
                || world.isOutsideBuildHeight(low-1) || world.isOutsideBuildHeight(low+1)) return Integer.MIN_VALUE;
        int highest = low;
        for (int x=(int)Math.floor(body.minX); x<=(int)Math.floor(Math.nextDown(body.maxX)); x++) {
            for (int z=(int)Math.floor(body.minZ); z<=(int)Math.floor(Math.nextDown(body.maxZ)); z++) {
                BlockPos foot = new BlockPos(x,low,z);
                if (GraduationField.horizontalDistanceSquared(foot,site.centre()) > GraduationField.RADIUS*GraduationField.RADIUS)
                    return Integer.MIN_VALUE;
                if (GraduationField.soil(world.getBlockState(foot))) {
                    foot = foot.above();
                    highest = low+1;
                } else if (!GraduationField.soil(world.getBlockState(foot.below()))) return Integer.MIN_VALUE;
                if (!GraduationField.grass(world.getBlockState(foot))) return Integer.MIN_VALUE;
                if (x == site.root().getX() && z == site.root().getZ()) return Integer.MIN_VALUE;
            }
        }
        return highest;
    }

    private static AABB volume(BlockPos ground) {
        Vec3 base = Vec3.atBottomCenterOf(ground.above());
        return new AABB(base.x - RADIUS, base.y, base.z - RADIUS, base.x + RADIUS, base.y + 3, base.z + RADIUS);
    }

    static boolean occupied(ServerLevel world, GraduationField.Shelter shelter, @Nullable ServerPlayer owner,
            @Nullable Entity teacher, @Nullable Entity horse) {
        AABB bounds = volume(shelter.ground());
        if (owner != null && !owner.isSpectator() && touches(bounds, owner.getBoundingBox())) return true;
        return !world.getEntities((Entity) null, bounds, e -> e != teacher && e != horse && blocksPassage(e)
                && touches(bounds, e.getBoundingBox())).isEmpty();
    }

    /** Only another solid body on the actor or on its remaining approach blocks that walk. */
    static boolean passageOccupied(ServerLevel world, LivingEntity actor, Entity companion, Vec3 feet) {
        return !passageBlockers(world, actor, companion, feet).isEmpty();
    }

    static List<Entity> passageBlockers(ServerLevel world, LivingEntity actor, Entity companion, Vec3 feet) {
        AABB body = actor.getBoundingBox();
        Vec3 travel = feet.subtract(actor.position());
        // Only inspect a short, local leg. The walk itself validates the subsequent terrain.
        if (travel.lengthSqr() > 16 * 16) travel = travel.normalize().scale(16);
        AABB destination = body.move(travel);
        return world.getEntities(actor, body.minmax(destination), other -> other != companion && blocksPassage(other)
                && intersectsPassage(body, destination, other.getBoundingBox()));
    }

    private static boolean intersectsPassage(AABB body, AABB destination, AABB obstacle) {
        return obstacle.intersects(body) || obstacle.intersects(destination)
                || obstacle.inflate(body.getXsize() / 2, body.getYsize() / 2, body.getZsize() / 2)
                        .clip(body.getCenter(), destination.getCenter()).isPresent();
    }

    /** Between choosing the site and raising the dome, people standing inside the footprint
     * need to make room. At the outside edge only contact with a real passage or mark matters. */
    static boolean constructionOccupied(ServerLevel world, GraduationField.Shelter shelter, Entity teacher, Entity horse) {
        return !constructionBlockers(world, shelter, teacher, horse).isEmpty();
    }

    static List<Entity> constructionBlockers(ServerLevel world, GraduationField.Shelter shelter, Entity teacher, Entity horse) {
        AABB bounds = volume(shelter.ground());
        Vec3 centre = bounds.getCenter();
        return world.getEntities(teacher, bounds, e -> e != horse && blocksPassage(e)
                && e.getBoundingBox().getCenter().subtract(centre).horizontalDistanceSqr() < RADIUS * RADIUS);
    }

    /** Recheck the actual approach after the actors have left the knot. A player may obstruct
     * that short walk, but a new wall or a missing support must invalidate the rescue. */
    static boolean safeHorseShift(ServerLevel world, GraduationField.Site site, RoxyTutorEntity tutor, CaravaggioEntity horse) {
        var mark = site.shelter();
        Vec3 tutorFeet = Vec3.atBottomCenterOf(mark.teacherFeet());
        Vec3 horseFeet = Vec3.atBottomCenterOf(mark.horseFeet());
        if (horse.position().distanceToSqr(horseFeet) > 16 * 16 || tutor.position().distanceToSqr(tutorFeet) > 16 * 16
                || !valid(world, site, mark) || tutor.isVehicle() || horse.isVehicle()
                || tutor.getLeashData() != null || horse.getLeashData() != null && horse.getLeashHolder() != tutor
                || horse.leaderId() >= 0 && horse.leaderId() != tutor.getId()
                || !ExcursionFeet.standing(tutor) || !ExcursionFeet.standing(horse)
                || !constructionBlockers(world, mark, tutor, horse).isEmpty()) return false;
        var teacherSize = tutor.getDimensions(tutor.getPose());
        var horseSize = horse.getDimensions(horse.getPose());
        AABB horseBox = horseSize.makeBoundingBox(horseFeet), tutorBox = teacherSize.makeBoundingBox(tutorFeet);
        if (intersectsPassage(tutor.getBoundingBox(), tutorBox, horseBox)
                || !tickingFootprint(world, horseBox) || !tickingFootprint(world, tutorBox)
                || !walk(world, site, horseSize, GraduationField.RULES.oneStep(), horse.position(), horseFeet)
                || !walk(world, site, teacherSize, GraduationField.RULES.oneStep(), tutor.position(), tutorFeet)
                || !world.getEntities(horse, horseBox, GraduationShelterGround::blocksPassage).isEmpty()
                || !world.getEntities(tutor, tutorBox, e -> e != horse && blocksPassage(e)).isEmpty()
                || passageOccupied(world, tutor, horse, tutorFeet)) return false;
        return ExcursionFeet.near(tutor, mark.teacherFeet()) || ExcursionWalker.canReachFootstep(tutor, mark.teacherFeet());
    }

    private static boolean tickingFootprint(ServerLevel world, AABB box) {
        if (!NpcLoadedChunks.ready(world, box)) return false;
        for (int x = (int)Math.floor(box.minX) >> 4; x <= (int)Math.floor(Math.nextDown(box.maxX)) >> 4; x++)
            for (int z = (int)Math.floor(box.minZ) >> 4; z <= (int)Math.floor(Math.nextDown(box.maxZ)) >> 4; z++)
                if (!world.isPositionEntityTicking(new BlockPos(x << 4, (int)box.minY, z << 4))) return false;
        return true;
    }

    private static boolean blocksPassage(Entity entity) {
        return !entity.isRemoved() && !entity.isSpectator() && (entity.blocksBuilding || entity instanceof LivingEntity);
    }

    private static boolean touches(AABB bounds, AABB body) {
        if (!bounds.intersects(body)) return false;
        Vec3 centre = bounds.getCenter();
        double dx = Math.clamp(centre.x, body.minX, body.maxX) - centre.x;
        double dz = Math.clamp(centre.z, body.minZ, body.maxZ) - centre.z;
        return dx*dx + dz*dz < RADIUS*RADIUS;
    }

    private GraduationShelterGround() {}
}
