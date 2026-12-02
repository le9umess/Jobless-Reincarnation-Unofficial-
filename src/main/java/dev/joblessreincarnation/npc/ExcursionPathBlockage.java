package dev.joblessreincarnation.npc;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A short courtesy stop when this student is persistently in the teacher's actual walking line. */
final class ExcursionPathBlockage {
    private static final int OBSERVE_TICKS = 24, PAUSE_TICKS = 24, CUE_INTERVAL = 200;
    private static final double LOOKAHEAD = 1.1;
    private long previousTick = Long.MIN_VALUE, pauseUntil, nextCue;
    private @Nullable BlockPos previousStep;
    private @Nullable Vec3 windowStart, pauseToward;
    private int samples, clearTicks;
    private boolean announced;

    boolean shouldWait(RoxyTutorEntity tutor, ServerPlayer student, BlockPos step, long now, boolean waitingForHorse) {
        if (now != previousTick + 1 || !step.equals(previousStep)) {
            windowStart = pauseToward = null;
            samples = 0;
        }
        previousTick = now;
        previousStep = step;
        if (tutor.distanceToSqr(student) > 9 || student.noPhysics || !EntitySelector.pushableBy(tutor).test(student)) {
            clear(true);
            return false;
        }
        if (waitingForHorse || tutor.isNoAi() || tutor.isPassenger()) {
            clear(false);
            return false;
        }
        // Pausing navigation removes its path. Keep precisely the short segment which caused
        // that stop, so stepping aside releases her immediately, even on the next tick.
        Vec3 toward = pauseToward != null ? pauseToward : nextMovement(tutor);
        if (toward == null || !inWalkingLine(tutor.getBoundingBox(), student.getBoundingBox(), toward)) {
            clear(toward != null);
            return false;
        }
        clearTicks = 0;
        if (pauseToward != null) {
            if (now < pauseUntil) return true;
            pauseToward = null;
            return false; // Let vanilla choose its next path even if the student stayed still.
        }
        if (samples++ == 0) windowStart = tutor.position();
        if (samples < OBSERVE_TICKS) return false;
        samples = 0;
        double distance = Math.hypot(tutor.getX() - windowStart.x, tutor.getZ() - windowStart.z);
        if (distance > .5) return false;
        pauseToward = toward;
        pauseUntil = now + PAUSE_TICKS;
        if (!announced && now >= nextCue) {
            RoxyDialogues.narrate(student, tutor, Component.translatable("message.jobless_reincarnation.graduation.trip.step_aside"));
            announced = true;
            nextCue = now + CUE_INTERVAL;
        }
        return true;
    }

    private void clear(boolean studentMovedClear) {
        pauseToward = windowStart = null;
        samples = 0;
        // Replanning and waiting for the horse do not constitute a new obstruction.
        if (!studentMovedClear) clearTicks = 0;
        else if (++clearTicks >= 8) announced = false;
    }

    private static @Nullable Vec3 nextMovement(RoxyTutorEntity tutor) {
        var path = tutor.getNavigation().getPath();
        if (path != null && !path.isDone()) {
            for (int i = path.getNextNodeIndex(); i < Math.min(path.getNodeCount(), path.getNextNodeIndex() + 3); i++) {
                Vec3 next = path.getEntityPosAtNode(tutor, i);
                if (Math.hypot(next.x - tutor.getX(), next.z - tutor.getZ()) > .15) return next;
            }
        }
        var move = tutor.getMoveControl();
        return move.hasWanted() && move.getSpeedModifier() > 0
                ? new Vec3(move.getWantedX(), move.getWantedY(), move.getWantedZ()) : null;
    }

    static boolean inWalkingLine(AABB teacher, AABB student, Vec3 next) {
        double bottom = Math.max(teacher.minY, student.minY), top = Math.min(teacher.maxY, student.maxY);
        if (top - bottom < .05 || !teacher.inflate(.28,0,.28).intersects(student)) return false;
        Vec3 base = teacher.getCenter();
        double dx = next.x - base.x, dz = next.z - base.z;
        double length = Math.hypot(dx, dz);
        if (length < .15) return false;
        Vec3 other = student.getCenter();
        if ((other.x - base.x) * dx + (other.z - base.z) * dz <= .12 * length) return false;
        // Sweep the tutor's real width over just the local path segment, inset slightly to
        // exclude mere grazing contact. The overlap height excludes someone on a bridge above.
        AABB obstacle = student.inflate(teacher.getXsize() * .5 - .02, 0, teacher.getZsize() * .5 - .02);
        Vec3 start = new Vec3(base.x, (bottom + top) * .5, base.z);
        double fraction = Math.min(1, LOOKAHEAD / length);
        return obstacle.contains(start) || obstacle.clip(start, start.add(dx * fraction, 0, dz * fraction)).isPresent();
    }
}
