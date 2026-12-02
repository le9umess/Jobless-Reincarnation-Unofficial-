package dev.joblessreincarnation.npc;

import java.util.UUID;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One physical, straight step out of a saved plot already under the newly collected horse. */
final class ExcursionPastureExit {
    private static final double[] DISTANCES = {.75, 1.25, 1.75};
    private static final double TOLERANCE = .04;
    private static final double AXIS_EPSILON = 1e-6;
    private static final int WALK_TICKS = 80;
    private final UUID horseId;
    private final Vec3 pickup;
    private final MeadowVillageGround village;
    @Nullable private BlockPos refusedGoal, activeGoal;
    @Nullable private Vec3 refusedFrom, mark;
    @Nullable private Direction direction;
    private long refusedAt, lastActiveTick = Long.MIN_VALUE;
    private int activeTicks;
    private double progress;

    private ExcursionPastureExit(CaravaggioEntity horse, MeadowVillageGround village) {
        horseId = horse.getUUID();
        pickup = horse.position();
        this.village = village;
    }

    static @Nullable ExcursionPastureExit atPickup(CaravaggioEntity horse, @Nullable BlockPos pasture,
            @Nullable MeadowVillageGround village) {
        if (village == null || pasture == null || horse.position().distanceToSqr(Vec3.atBottomCenterOf(pasture)) >= 36
                || village.plotContact(horse.getBoundingBox()) != MeadowVillageGround.PlotContact.EDGE) return null;
        return new ExcursionPastureExit(horse, village);
    }

    boolean atOriginalFeet(CaravaggioEntity horse) {
        return horseId.equals(horse.getUUID()) && pickup.distanceToSqr(horse.position()) < .02 * .02;
    }

    boolean active() { return mark != null; }

    void forgetRefusal() { refusedGoal = null; }

    private static final class Refusal implements BiConsumer<Vec3,Vec3> {
        private final Vec3 origin;
        private boolean seen;
        Refusal(Vec3 origin) { this.origin = origin; }
        @Override public void accept(Vec3 from,Vec3 through) {
            if (from.equals(origin) && !through.equals(from)) seen = true;
        }
    }

    ExcursionTravel.Motion observeMove(ExcursionWalker walker, RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
        // Only the real tutor's requested move owns this receiver. No later standability, follower
        // or inspection probe can replace its evidence.
        if (!goal.equals(refusedGoal) || !horse.position().equals(refusedFrom)) refusedGoal = null;
        var receipt = new Refusal(horse.position());
        var motion = walker.moveFromPasture(tutor, goal, horse, receipt);
        if (!tutor.getNavigation().isDone() || motion == ExcursionTravel.Motion.ARRIVED) {
            refusedGoal = null;
        } else if (receipt.seen && receipt.origin.equals(horse.position())) {
            refusedGoal = goal.immutable();
            refusedFrom = receipt.origin;
            refusedAt = tutor.level().getGameTime();
        }
        return motion;
    }

    /** Called only after the ordinary forward or follower leg spent its real blockage budget. */
    boolean begin(RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
        var world = (ServerLevel)horse.level();
        long now = world.getGameTime();
        if (!goal.equals(refusedGoal) || !horse.position().equals(refusedFrom) || now < refusedAt || now - refusedAt > 12
                || !atOriginalFeet(horse) || !linked(tutor,horse) || !terrainReady(world,tutor,horse.getBoundingBox())
                || !steadyAndVisible(tutor,horse)
                || village.plotContact(horse.getBoundingBox()) != MeadowVillageGround.PlotContact.EDGE) return false;
        Vec3 here = new Vec3(horse.getX(), ExcursionFeet.feet(horse).getY(), horse.getZ());
        for (double distance : DISTANCES) for (Direction side : Direction.Plane.HORIZONTAL) {
            Vec3 candidate = here.relative(side, distance);
            AABB end = horse.getDimensions(horse.getPose()).makeBoundingBox(candidate);
            if (village.plotContact(end.inflate(TOLERANCE, 0, TOLERANCE)) != MeadowVillageGround.PlotContact.CLEAR
                    || !passage(world, tutor, horse, candidate)) continue;
            direction = side;
            mark = candidate;
            activeGoal = goal.immutable();
            return true;
        }
        return false;
    }

    ExcursionTravel.Motion walk(ExcursionWalker walker, RoxyTutorEntity tutor, CaravaggioEntity horse, BlockPos goal) {
        if (mark == null || direction == null || refusedFrom == null || !goal.equals(activeGoal) || !horseId.equals(horse.getUUID())
                || !linked(tutor,horse)) return ExcursionTravel.Motion.BLOCKED;
        var world = (ServerLevel)horse.level();
        var area = horse.getBoundingBox().minmax(horse.getDimensions(horse.getPose()).makeBoundingBox(mark));
        if (!terrainReady(world,tutor,area)) return ExcursionTravel.Motion.WAITING;
        if (!steadyAndVisible(tutor,horse)) return ExcursionTravel.Motion.BLOCKED;
        boolean alongX = direction.getAxis() == Direction.Axis.X;
        double drift = alongX ? horse.getZ() - mark.z : horse.getX() - mark.x;
        double advanced = (horse.getX()-refusedFrom.x)*direction.getStepX() + (horse.getZ()-refusedFrom.z)*direction.getStepZ();
        if (Math.abs(drift) > AXIS_EPSILON || advanced + AXIS_EPSILON < progress) return ExcursionTravel.Motion.BLOCKED;
        progress = Math.max(progress, advanced);
        // Preserve the live perpendicular coordinate even under sub-pixel physics rounding.
        Vec3 aim = alongX ? new Vec3(mark.x, mark.y, horse.getZ()) : new Vec3(horse.getX(), mark.y, mark.z);
        double remaining = Math.hypot(aim.x - horse.getX(), aim.z - horse.getZ());
        double signed = (aim.x-horse.getX())*direction.getStepX() + (aim.z-horse.getZ())*direction.getStepZ();
        if (remaining <= TOLERANCE || signed <= 0) {
            if (village.plotContact(horse.getBoundingBox()) != MeadowVillageGround.PlotContact.CLEAR
                    || !ExcursionFeet.standing(horse)) return ExcursionTravel.Motion.BLOCKED;
            aim = new Vec3(horse.getX(), ExcursionFeet.feet(horse).getY(), horse.getZ());
            Vec3 stand = ExcursionFeet.surface((ServerLevel)horse.level(), horse, aim);
            if (stand == null || Math.abs(stand.y-horse.getY()) >= .12
                    || !clearSpace((ServerLevel)horse.level(),tutor,horse,stand)) return ExcursionTravel.Motion.BLOCKED;
        } else {
            if (!passage((ServerLevel)horse.level(), tutor, horse, aim)) return ExcursionTravel.Motion.BLOCKED;
            ExcursionTravel.face(horse, aim.add(0, horse.getEyeHeight(), 0));
        }
        // The checked sub-block branch uses MoveControl. An invalid sweep above never falls
        // back to a rounded native node at the edge of the plot.
        long now = world.getGameTime();
        if (lastActiveTick != now && activeTicks >= WALK_TICKS) return ExcursionTravel.Motion.BLOCKED;
        var motion = walker.shortPose(horse, aim, TOLERANCE, .65);
        if (motion != ExcursionTravel.Motion.WAITING && lastActiveTick != now) {
            lastActiveTick = now;
            activeTicks++;
        }
        return motion;
    }

    private static boolean linked(RoxyTutorEntity tutor, CaravaggioEntity horse) {
        return tutor.level() == horse.level() && tutor.isAlive() && !tutor.isRemoved() && horse.isAlive() && !horse.isRemoved()
                && !horse.isPassenger() && !tutor.isPassenger() && !horse.isNoAi() && !tutor.isNoAi()
                && horse.leaderId() == tutor.getId() && tutor.distanceToSqr(horse) <= 5.5 * 5.5;
    }

    private static boolean steadyAndVisible(RoxyTutorEntity tutor, CaravaggioEntity horse) {
        return ExcursionFeet.ticking(horse) && ExcursionFeet.ticking(tutor) && tutor.hasLineOfSight(horse)
                && ExcursionFeet.standing(tutor) && ExcursionFeet.standing(horse);
    }

    private static boolean passage(ServerLevel world, RoxyTutorEntity tutor, CaravaggioEntity horse, Vec3 aim) {
        Vec3 stand = ExcursionFeet.shortApproach(horse, aim);
        return stand != null && Math.abs(stand.y - horse.getY()) <= .06 && clearSpace(world,tutor,horse,stand);
    }

    private static boolean clearSpace(ServerLevel world, RoxyTutorEntity tutor, CaravaggioEntity horse, Vec3 stand) {
        AABB swept = horse.getBoundingBox().expandTowards(stand.subtract(horse.position()));
        if (!terrainReady(world,tutor,swept) || !ExcursionFeet.cropFreeTravel(world, swept, Vec3.ZERO)
                || world.containsAnyLiquid(swept) || !world.noCollision(horse, swept)
                || !world.getEntities(horse, swept, e -> !e.isRemoved() && !e.isSpectator()
                        && (e.blocksBuilding || e instanceof LivingEntity)).isEmpty()) return false;
        Vec3 endEye = stand.add(0, horse.getEyeHeight(), 0);
        Vec3 teacherEye = tutor.getEyePosition();
        return world.clip(new ClipContext(teacherEye, endEye, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, tutor)).getType() == HitResult.Type.MISS;
    }

    private static boolean terrainReady(ServerLevel world, RoxyTutorEntity tutor, AABB swept) {
        // Includes the tutor's line of sight and the collision halo around the entire horse step.
        return NpcLoadedChunks.ready(world, swept.minmax(tutor.getBoundingBox()))
                && world.isPositionEntityTicking(tutor.blockPosition())
                && world.isPositionEntityTicking(BlockPos.containing(swept.minX,swept.minY,swept.minZ))
                && world.isPositionEntityTicking(BlockPos.containing(swept.maxX,swept.minY,swept.minZ))
                && world.isPositionEntityTicking(BlockPos.containing(swept.minX,swept.minY,swept.maxZ))
                && world.isPositionEntityTicking(BlockPos.containing(swept.maxX,swept.minY,swept.maxZ));
    }
}
