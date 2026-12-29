package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.Plan;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Short, physical detour on the existing road. Leaving the scene discards only this choreography. */
final class FireLookout {
    private final ServerPlayer owner;
    private final ServerLevel level;
    private final RoaActor girl;
    private final RuijerdActor guide;
    private final BlockPos stop, front, home;
    private final Plan plan;
    private final Vec3 viewer;
    private final long start;
    private @Nullable BlockPos aside, forward, back;
    private long signalled = -1;
    private boolean tried;

    FireLookout(ServerPlayer owner, RoaActor girl, RuijerdActor guide, Plan plan) {
        this.owner = owner;
        this.level = owner.serverLevel();
        this.girl = girl;
        this.guide = guide;
        this.plan = plan;
        stop = point(0);
        front = point(7);
        home = guide.blockPosition();
        viewer = owner.position();
        start = level.getGameTime();
    }

    private BlockPos point(int offset) {
        return plan.path().get(Math.clamp(plan.warningIndex() + offset, 0, plan.villageIndex() - 1));
    }

    /** Two preferred shoulders, then narrower alternates. Never place her in the line of sight. */
    static List<BlockPos> shoulders(Vec3 viewer, Vec3 leader, BlockPos stop, Vec3 road) {
        var sight = leader.subtract(viewer).multiply(1, 0, 1);
        var axis = road.multiply(1, 0, 1).normalize();
        var along = sight.lengthSqr() < 1 || sight.dot(axis) <= 0 ? axis : sight.normalize();
        var left = new Vec3(along.z, 0, -along.x);
        var seats = new ArrayList<BlockPos>();
        var p = BlockPos.containing(viewer);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            var d = p.offset(x, 0, z).getBottomCenter().subtract(viewer);
            double depth = d.dot(along), side = Math.abs(d.dot(left));
            if (depth < -1.45 || depth > .48 || side < 1.25 || side > 2.65) continue;
            if (sight.dot(along) > 1 && sight.dot(along) - depth < 1.15) continue;
            for (int y : new int[]{0, 1, -1}) {
                var at = p.offset(x, y, z);
                if (FireEscort.within(at.getBottomCenter(), stop, 6.7)) seats.add(at);
            }
        }
        seats.sort(Comparator.comparingDouble(at -> {
            var d = at.getBottomCenter().subtract(viewer);
            return Math.abs(d.dot(along)) + Math.abs(Math.abs(d.dot(left)) - 2)
                    + Math.abs(d.y) * 1.5 + (d.dot(left) < 0 ? .15 : 0);
        }));
        return seats;
    }

    /** Only short, reversible walks with no drops, fluids, missing chunks or occupied cells. */
    private boolean go(Mob actor, BlockPos goal, double speed) {
        if (!FireEscort.canStand(level, actor, goal) || actor.position().distanceToSqr(goal.getBottomCenter()) > 100)
            return false;
        Path path = actor.getNavigation().createPath(goal, 0);
        if (path == null || !path.canReach() || path.getNodeCount() > 12 || path.isDone()) return false;
        BlockPos previous = actor.blockPosition();
        for (int n = path.getNextNodeIndex(); n < path.getNodeCount(); n++) {
            var cell = path.getNodePos(n);
            if (Math.abs(cell.getY() - previous.getY()) > 1 || !FireEscort.canStand(level, actor, cell)) return false;
            previous = cell;
        }
        if (!goal.equals(previous) || !actor.getNavigation().moveTo(path, speed)) return false;
        pose(actor, CampPose.WALK);
        return true;
    }

    private static void pose(Mob actor, CampPose pose) {
        if (actor instanceof RuijerdActor leader) leader.campPose(pose);
        else ((RoaActor)actor).campPose(pose);
    }

    private static void halt(Mob actor) {
        actor.getNavigation().stop();
        pose(actor, CampPose.STAND);
    }

    private static boolean at(Mob mob, BlockPos point) {
        return mob.onGround() && mob.position().distanceToSqr(point.getBottomCenter()) <= .65 * .65;
    }

    private void standAside(long age) {
        if (aside != null && at(girl, aside)) { halt(girl); return; }
        if (age > 55) { halt(girl); return; }
        if (age % 10 != 1 || !girl.onGround() || !girl.getNavigation().isDone()) return;
        int attempts = 0;
        for (var seat : shoulders(viewer, guide.position(), stop,
                point(3).getBottomCenter().subtract(point(-2).getBottomCenter()))) {
            if (at(girl, seat) || go(girl, seat, 1.04)) { aside = seat; return; }
            if (++attempts >= 18) break;
        }
    }

    private void approach() {
        tried = true;
        for (int n = 3; n > 0; --n) {
            var at = point(n);
            // Do not run past the village or use the effect cell as a movement target.
            if (at.distSqr(home) < 2 || viewer.distanceToSqr(at.getBottomCenter()) > 11 * 11
                    || !FireEscort.canStand(level, guide, home)) continue;
            if (go(guide, at, 1.28)) { forward = at; return; }
        }
    }

    private void signal(long now) {
        if (!level.isInWorldBounds(front) || !level.isPositionEntityTicking(front)
                || !NpcLoadedChunks.ready(level, new AABB(front))) return;
        signalled = now;
        // A tell only. No monster, projectile, damage, block edit or loot.
        level.sendParticles(owner, ParticleTypes.POOF, false, front.getX() + .5, front.getY() + .35,
                front.getZ() + .5, 9, .55, .21, .55, .045);
        owner.playNotifySound(SoundEvents.STONE_BREAK, SoundSource.NEUTRAL, .65F, .72F);
        guide.swing(InteractionHand.MAIN_HAND);
    }

    private boolean returned(long elapsed) {
        if (back != null && at(guide, back)) { halt(guide); return true; }
        if (at(guide, home)) { halt(guide); return true; }
        if (guide.getNavigation().isDone() && elapsed % 8 == 0) {
            for (var goal : List.of(home, point(-1), stop, point(-2))) {
                if (!FireEscort.within(goal.getBottomCenter(), stop, 2.9)
                        || forward != null && goal.distSqr(forward) < 2) continue;
                if (go(guide, goal, 1.15)) { back = goal; break; }
            }
        }
        return false;
    }

    boolean finished(long now) {
        long age = now - start;
        standAside(age);
        girl.getLookControl().setLookAt(guide, 45, 45);
        if (age >= 13 && !tried) approach();
        if (signalled < 0) {
            boolean atFront = forward == null || at(guide, forward) || age >= 62;
            if (atFront) {
                halt(guide);
                var eye = front.getCenter();
                guide.getLookControl().setLookAt(eye.x, eye.y, eye.z, 45, 45);
                if (age >= 35 && guide.onGround() && girl.getNavigation().isDone()) signal(now);
            }
            return false;
        }
        long elapsed = now - signalled;
        if (elapsed < 11 || !returned(elapsed)) return false;
        guide.getLookControl().setLookAt(owner, 45, 45);
        return age >= 105;
    }

    boolean blocked(long now) {
        // Let the owner restart their saved WARNED segment rather than claim a false return.
        return now - start > 240 && (signalled < 0 || !at(guide, back == null ? home : back));
    }
}
