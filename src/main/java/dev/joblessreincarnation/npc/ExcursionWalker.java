package dev.joblessreincarnation.npc;

import java.util.Set;
import java.util.LinkedHashSet;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** A short real walk. Repeated calls observe displacement and rotate the intermediate goals on a failed leg. */
final class ExcursionWalker {
    private static final int[][] OFFSETS = {{0,0},{-2,0},{2,0},{0,-2},{0,2},{-2,-2},{2,2},{2,-2},{-2,2}};
    private BlockPos goal;
    private Vec3 witness;
    private int idle, stalledAtNode, attempt, resting;
    private double closest = Double.POSITIVE_INFINITY;
    private long nextPlan, observed = Long.MIN_VALUE;
    private GroundPathNavigation horseProbe;
    private Mob probeOwner;
    @Nullable private BiConsumer<Vec3, Vec3> observeFirstHorseStep;
    private Vec3 poseGoal;
    private long poseObserved;
    private int poseStill, poseWork;

    void reachedPose() { poseWork = 0; }

    void reset() { goal = null; witness = null; idle = stalledAtNode = attempt = resting = 0; closest = Double.POSITIVE_INFINITY; nextPlan = 0; observed = Long.MIN_VALUE; }
    ExcursionTravel.Motion move(Mob actor, BlockPos destination, @Nullable CaravaggioEntity widthControl) {
        return move(actor,destination,widthControl,null);
    }
    /** Only this actual outbound move may report its horse probe. All ordinary path queries remain read-only. */
    ExcursionTravel.Motion moveFromPasture(RoxyTutorEntity tutor, BlockPos destination, CaravaggioEntity horse,
            BiConsumer<Vec3, Vec3> onRefusal) {
        observeFirstHorseStep=onRefusal;
        try {
            return move(tutor,destination,horse,null);
        } finally {
            observeFirstHorseStep=null;
        }
    }
    ExcursionTravel.Motion move(Mob actor, BlockPos destination, @Nullable CaravaggioEntity widthControl, @Nullable BlockPos horseMark) {
        if (!ExcursionFeet.ticking(actor)) return ExcursionTravel.Motion.WAITING;
        ServerLevel world = (ServerLevel)actor.level();
        long now = world.getGameTime();
        if (goal == null || goal.distSqr(destination) > 4) {
            actor.getNavigation().stop();
            reset();
        }
        if (!destination.equals(goal)) { closest = Double.POSITIVE_INFINITY; idle = 0; }
        goal = destination;
        boolean fresh = observed != now;
        observed = now;
        if (ExcursionFeet.near(actor, goal) && ExcursionFeet.safe(actor, goal)) {
            ExcursionFeet.stop(actor);
            actor.setDeltaMovement(0, actor.getDeltaMovement().y, 0);
            if (fresh) resting++;
            return resting >= 3 ? ExcursionTravel.Motion.ARRIVED : ExcursionTravel.Motion.MOVING;
        }
        resting = 0;
        if (witness == null || actor.position().distanceToSqr(witness) > .25) {
            stalledAtNode = 0;
            witness = actor.position();
        } else if (fresh) stalledAtNode++;
        double remaining = actor.position().distanceTo(Vec3.atBottomCenterOf(goal));
        if (remaining < closest - .35) { closest = remaining; idle = 0; }
        else if (fresh) idle++;
        if (idle >= 240) { ExcursionFeet.stop(actor); return ExcursionTravel.Motion.BLOCKED; }
        if (actor.getNavigation().isDone() && remaining < 2
                && permitsHorseStep(widthControl, horseMark == null ? goal : horseMark, horseMark != null)) {
            Vec3 exact=ExcursionFeet.shortApproach(actor,goal);
            if (exact!=null) {
                actor.getMoveControl().setWantedPosition(exact.x,exact.y,exact.z,1.0);
                return ExcursionTravel.Motion.MOVING;
            }
        }
        if (!actor.getNavigation().isDone() && stalledAtNode < 40) {
            var current = actor.getNavigation().getPath();
            if (!ExcursionFeet.loadedPath(actor,current) || !tickingNodes(world,current)) {
                ExcursionFeet.stop(actor);
                idle = 0;
                return ExcursionTravel.Motion.WAITING;
            }
            if (ExcursionFeet.cropFreeNext(actor,current)) return ExcursionTravel.Motion.MOVING;
            ExcursionFeet.stop(actor); // Vanilla can advance or recalculate its actual next node.
            nextPlan=0;
        }
        if (now < nextPlan) return ExcursionTravel.Motion.MOVING;
        actor.getNavigation().stop();
        Vec3 delta = Vec3.atBottomCenterOf(goal).subtract(actor.position());
        boolean finalLeg = delta.lengthSqr() <= 12 * 12;
        BlockPos nominal = finalLeg ? goal : BlockPos.containing(actor.position().add(delta.normalize().scale(10)));
        if (!world.isPositionEntityTicking(nominal) || !NpcLoadedChunks.ready(world,actor.getDimensions(actor.getPose())
                .makeBoundingBox(Vec3.atBottomCenterOf(nominal)))) {
            idle = 0;
            return ExcursionTravel.Motion.WAITING;
        }
        int[] offset = OFFSETS[attempt++ % OFFSETS.length];
        if (!finalLeg) nominal = nominal.offset(offset[0], 0, offset[1]);
        BlockPos next = finalLeg ? nominal : floor(actor, nominal);
        if (next != null && (!finalLeg || world.isPositionEntityTicking(next)) && world.isPositionEntityTicking(actor.blockPosition())) {
            Path path = actor.getNavigation().createPath(nodes(actor,next), 0);
            if (ExcursionFeet.safePath(actor, path) && tickingNodes(world, path)
                    && permitsHorseStep(widthControl, finalLeg && horseMark != null ? horseMark : next, finalLeg && horseMark != null)
                    && actor.getNavigation().moveTo(path, 1.0)) {
                nextPlan = now + 12;
                return ExcursionTravel.Motion.MOVING;
            }
        }
        // Local detours can also be needed within twelve blocks of the ultimate target.
        if (finalLeg && attempt % OFFSETS.length != 1) {
            BlockPos detour = floor(actor, nominal.offset(offset[0]*2, 0, offset[1]*2));
            if (detour != null && !ExcursionFeet.near(actor, detour)) {
                Path path = actor.getNavigation().createPath(nodes(actor,detour), 0);
                if (ExcursionFeet.safePath(actor, path) && tickingNodes(world, path)
                        && permitsHorseStep(widthControl, detour, false))
                    actor.getNavigation().moveTo(path, 1.0);
            }
        }
        nextPlan = now + 10;
        return ExcursionTravel.Motion.MOVING;
    }
    private boolean permitsHorseStep(@Nullable CaravaggioEntity horse, BlockPos next, boolean exactMark) {
        if (horse == null) return true;
        // A named standing mark retains its half-block centre. On a passing leg vanilla
        // uses the wide animal's integer-centred nodes around the teacher's waypoint.
        if (!ExcursionFeet.ticking(horse) || exactMark && !ExcursionFeet.safe(horse, next)) return false;
        return horseCanPass(horse, next);
    }
    private boolean horseCanPass(CaravaggioEntity horse, BlockPos next) {
        var options = nodes(horse, next);
        if (options.isEmpty()) return false;
        if (probeOwner != horse) {
            probeOwner = horse;
            horseProbe = new GroundPathNavigation(horse, horse.level());
        }
        Path path = horseProbe.createPath(options, 0);
        boolean safe=observeFirstHorseStep==null ? ExcursionFeet.safePath(horse,path)
                : ExcursionFeet.safePath(horse,path,observeFirstHorseStep);
        return safe && tickingNodes((ServerLevel)horse.level(), path);
    }
    /** Vanilla positions a wide animal's centre at node + 1, rather than node + 0.5.
     * The four adjacent nodes are the equivalent endpoints around the requested standing cell. */
    private static Set<BlockPos> nodes(Mob actor, BlockPos feet) {
        if (actor.getBbWidth() <= 1) return ExcursionFeet.safe(actor,feet) ? Set.of(feet) : Set.of();
        Set<BlockPos> nodes = new LinkedHashSet<>();
        for (int dx=-1;dx<=0;dx++) for (int dz=-1;dz<=0;dz++) {
            var node = feet.offset(dx,0,dz);
            var centre = new Vec3(node.getX()+1, node.getY(), node.getZ()+1);
            if (ExcursionFeet.surface((ServerLevel)actor.level(),actor,centre) != null) nodes.add(node);
        }
        return nodes;
    }
    static boolean canReachFootstep(Mob actor, BlockPos foot) {
        if (Vec3.atBottomCenterOf(foot).distanceToSqr(actor.position())>16*16 || !ExcursionFeet.ticking(actor)) return false;
        var options=nodes(actor,foot);
        if (options.isEmpty()) return false;
        var local=new GroundPathNavigation(actor,actor.level());
        var path=local.createPath(options,0);
        return ExcursionFeet.safePath(actor,path) && tickingNodes((ServerLevel)actor.level(),path);
    }
    @Nullable BlockPos followerCell(CaravaggioEntity horse, RoxyTutorEntity teacher, Vec3 preferred) {
        if (probeOwner != horse) {
            probeOwner = horse;
            horseProbe = new GroundPathNavigation(horse,horse.level());
        }
        var world = (ServerLevel)horse.level();
        var choices = new java.util.LinkedHashMap<BlockPos,BlockPos>();
        var centre = ExcursionFeet.feet(teacher);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) {
            BlockPos cell = floor(horse,centre.offset(x,0,z));
            if (cell == null) continue;
            Vec3 feet = Vec3.atBottomCenterOf(cell);
            double gap = Math.hypot(feet.x-teacher.getX(),feet.z-teacher.getZ());
            if (gap<1.1 || gap>2.7 || feet.distanceToSqr(preferred)>9) continue;
            for (BlockPos node : nodes(horse,cell)) choices.putIfAbsent(node,cell);
        }
        if (choices.isEmpty()) return null;
        int attempts=ExcursionTravel.protectsOutboundCrops(world,horse) ? 3 : 1;
        for (int i=0;i<attempts && !choices.isEmpty();i++) {
            Path path=horseProbe.createPath(choices.keySet(),0);
            if (path==null || !path.canReach() || path.getNodeCount()==0) return null;
            BlockPos cell=choices.get(path.getTarget());
            if (cell==null) return null;
            if (ExcursionFeet.safePath(horse,path) && tickingNodes(world,path)) return cell;
            // Vanilla's closest target can fail the real horse's crop or shoulder check.
            // Try distinct nearby standing cells, never that unsafe route or an unchecked hop.
            choices.values().removeIf(cell::equals);
        }
        return null;
    }
    private static boolean tickingNodes(ServerLevel world, Path path) {
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++)
            if (!world.isPositionEntityTicking(path.getNodePos(i))) return false;
        return true;
    }
    static @Nullable BlockPos floor(Mob mob, BlockPos near) {
        for (int dy : HEIGHTS) {
            BlockPos pos = near.above(dy);
            if (ExcursionFeet.safe(mob, pos)) return pos;
        }
        return null;
    }
    private static final int[] HEIGHTS = {0,1,-1,2,-2,3,-3,4,-4};

    /** A contact animation needs a sub-block mark. Vanilla walks the long leg; the final
     * approach uses the same loaded, collision-swept ground as the ordinary last step. */
    ExcursionTravel.Motion pose(Mob actor, Vec3 mark, double tolerance, double speed) {
        return pose(actor, mark, tolerance, speed, .12);
    }

    ExcursionTravel.Motion pose(Mob actor, Vec3 mark, double tolerance, double speed, double minimumSpeed) {
        return pose(actor,mark,tolerance,speed,minimumSpeed,true);
    }

    /** A protected pasture exit may only use the checked fractional sweep. */
    ExcursionTravel.Motion shortPose(Mob actor, Vec3 mark, double tolerance, double speed) {
        return pose(actor,mark,tolerance,speed,.12,false);
    }

    private ExcursionTravel.Motion pose(Mob actor, Vec3 mark, double tolerance, double speed, double minimumSpeed,
            boolean allowNavigation) {
        if (!ExcursionFeet.ticking(actor)) return ExcursionTravel.Motion.WAITING;
        ServerLevel world = (ServerLevel) actor.level();
        long now = world.getGameTime();
        if (poseGoal == null || mark.distanceToSqr(poseGoal) > .02 * .02) {
            poseGoal = mark;
            poseObserved = Long.MIN_VALUE;
            poseStill = poseWork = 0;
            reset();
        }
        boolean fresh = poseObserved != now;
        if (fresh && poseObserved != Long.MIN_VALUE && now != poseObserved + 1) poseStill = 0;
        poseObserved = now;
        var end = ExcursionFeet.surface(world, actor, mark);
        if (end == null) return ExcursionTravel.Motion.BLOCKED;
        double distance = Math.hypot(end.x - actor.getX(), end.z - actor.getZ());
        if (distance <= tolerance && Math.abs(end.y - actor.getY()) < .12 && ExcursionFeet.standing(actor)) {
            ExcursionFeet.stop(actor);
            actor.setDeltaMovement(0, actor.getDeltaMovement().y, 0);
            if (fresh) poseStill++;
            if (poseStill < 3) return ExcursionTravel.Motion.MOVING;
            reachedPose();
            return ExcursionTravel.Motion.ARRIVED;
        }
        // Only active attempts to reach this mark spend the budget. Waiting for the student
        // neither spends those ticks nor refunds previously attempted movement.
        if (fresh) poseWork++;
        if (poseWork >= 200) return ExcursionTravel.Motion.BLOCKED;
        poseStill = 0;
        if (distance < 1.9 && ExcursionFeet.shortApproach(actor, mark) != null) {
            actor.getNavigation().stop();
            actor.getMoveControl().setWantedPosition(end.x, end.y, end.z, Math.min(speed, Math.max(minimumSpeed, distance * 2.5)));
            return ExcursionTravel.Motion.MOVING;
        }
        if (!allowNavigation) return ExcursionTravel.Motion.BLOCKED;
        // Even if the coarse waypoint is reported reached, never certify contact until the
        // exact approach above has succeeded. Replan to the centre to get around intervening bodies.
        var cell = BlockPos.containing(mark);
        if (now >= nextPlan && (actor.getNavigation().isDone() || now % 12 == 0)) {
            var path = actor.getNavigation().createPath(nodes(actor, cell), 0);
            if (ExcursionFeet.safePath(actor, path) && tickingNodes(world, path)) actor.getNavigation().moveTo(path, speed);
            nextPlan = now + 8;
        } else if (!actor.getNavigation().isDone() && (!ExcursionFeet.loadedPath(actor, actor.getNavigation().getPath())
                || !tickingNodes(world, actor.getNavigation().getPath()))) {
            ExcursionFeet.stop(actor);
            return ExcursionTravel.Motion.WAITING;
        }
        return ExcursionTravel.Motion.MOVING;
    }
}
