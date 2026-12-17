package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.roa.RoaActor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Waypoints follow the two south entrances and the open strip outside the courtyard wall. */
final class LessonWalk {
    enum Result { WALKING, READY, OCCUPIED, RECOVERED }

    private final RoaActor actor;
    final BlockPos target;
    private final List<BlockPos> waypoints = new ArrayList<>();
    private int next;
    private double bestDistance = Double.POSITIVE_INFINITY;
    private long progressAt, planAt;

    LessonWalk(RoaActor actor, BlockPos origin, LessonRoom room, long now) {
        this.actor = actor;
        target = room.mark(origin, actor.isEris());
        progressAt = planAt = now;
        // Someone just outside the classroom door after an outing must not walk the entire
        // courtyard-to-classroom route. Use the cross-estate turns only from the far side.
        if (!room.contains(origin, actor) && !nearDoor(actor.position(), target))
            waypoints.addAll(turns(origin, room, actor.isEris()));
        waypoints.add(target);
    }

    static boolean nearDoor(Vec3 feet, BlockPos mark) {
        var delta = feet.subtract(Vec3.atBottomCenterOf(mark));
        return delta.horizontalDistanceSqr() <= 10 * 10 && Math.abs(delta.y) <= 1.5;
    }

    static List<BlockPos> turns(BlockPos origin, LessonRoom room, boolean eris) {
        // The classroom door spans x63..65. Leave z65 before the workbench and chest at x100/102.
        var route = new ArrayList<BlockPos>();
        if (eris) {
            route.add(origin.offset(63, 4, 65));
            route.add(origin.offset(81, 4, 65));
            route.add(origin.offset(97, 4, 65));
            route.add(origin.offset(102, 4, 64));
            route.add(origin.offset(102, 4, 55));
        } else {
            route.add(origin.offset(65, 4, 64));
            route.add(origin.offset(81, 4, 64));
            route.add(origin.offset(100, 4, 64));
            route.add(origin.offset(100, 4, 53));
        }
        if (room == LessonRoom.STUDY) Collections.reverse(route);
        return route;
    }

    static boolean reachedTurn(Vec3 position, Vec3 goal) {
        Vec3 delta = position.subtract(goal);
        return Math.abs(delta.y) < .75 && delta.horizontalDistanceSqr() <= 1.5 * 1.5;
    }

    Result tick(ServerLevel world, long now) {
        if (actor.onGround() && actor.position().distanceToSqr(Vec3.atBottomCenterOf(target)) < 1) {
            actor.getNavigation().stop();
            return Result.READY;
        }
        Vec3 goal = Vec3.atBottomCenterOf(waypoints.get(next));
        double distance = actor.position().distanceTo(goal);
        if (next + 1 < waypoints.size() && reachedTurn(actor.position(), goal)) {
            goal = Vec3.atBottomCenterOf(waypoints.get(++next));
            distance = actor.position().distanceTo(goal);
            bestDistance = Double.POSITIVE_INFINITY;
            planAt = now;
        }
        if (distance < bestDistance - .35) {
            bestDistance = distance;
            progressAt = now;
        }
        if (now < planAt) return Result.WALKING;
        planAt = now + 20;
        if (now - progressAt < 120) {
            if (world.isPositionEntityTicking(BlockPos.containing(goal)))
                actor.getNavigation().moveTo(goal.x, goal.y, goal.z, 0, 1.05);
            return Result.WALKING;
        }
        if (!LessonRoom.clear(world, actor, target)) return Result.OCCUPIED;
        actor.getNavigation().stop();
        actor.moveTo(Vec3.atBottomCenterOf(target));
        actor.setDeltaMovement(Vec3.ZERO);
        actor.resetFallDistance();
        actor.setOnGround(true);
        actor.hasImpulse = true;
        return Result.RECOVERED;
    }
}
