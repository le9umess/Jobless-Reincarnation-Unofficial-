package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity.Motion;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Short level walks only. Never ask the pathfinder to inspect an unloaded area. */
final class TortoiseWalk {
    // 07 standard walk: 1.20 blocks per 48 ticks for adults and 0.72 for the common size.
    static double stepLength(boolean adult) { return (adult ? 1.20 : .72) / 48; }
    private static final int RADIUS = 24;
    private Vec3 goal;
    private Vec3 threat;
    private int rest;
    private float heading;

    static float turn(float yaw, float goal, boolean adult) {
        float speed = adult ? .9f : 1.2f;
        return yaw+Mth.clamp(Mth.wrapDegrees(goal-yaw),-speed,speed);
    }

    boolean moving() { return goal != null; }

    void stop(@Nullable Vec3 danger) {
        goal = null;
        threat = danger;
        rest = 0;
    }

    boolean step(ServerLevel level, GreatTortoiseEntity mob, BlockPos home, boolean leaving) {
        if (!mob.onGround() || mob.isPassenger() || mob.isInWaterOrBubble()) {
            goal = null;
            return leaving;
        }
        if (goal == null) {
            if (!leaving && rest > 0) { rest--; return false; }
            rest = 60 + mob.getRandom().nextInt(100);
            choose(level, mob, home, leaving);
            if (goal == null) return false;
        }
        float current = mob.getYRot();
        float next = turn(current,heading,mob.isAdultSize());
        if (Math.abs(next-current) > .0001F) {
            if (!clear(level,mob,home,Vec3.ZERO,next,GreatTortoiseSpawns::safe)) {
                goal = null;
                return false;
            }
            mob.setYRot(next);
            mob.setYHeadRot(next);
            mob.setYBodyRot(next);
            return true;
        }
        Vec3 from = mob.position();
        Vec3 delta = goal.subtract(from);
        double left = delta.horizontalDistance();
        if (left < 1E-5 || Math.abs(delta.y) > 1E-5) {
            goal = null;
            return false;
        }
        double speed = stepLength(mob.isAdultSize());
        Vec3 step = new Vec3(delta.x, 0, delta.z).scale(Math.min(1, speed / left));
        if (!clear(level, mob, home, step, mob.getYRot(), GreatTortoiseSpawns::safe)) {
            goal = null;
            return false;
        }
        mob.move(MoverType.SELF, step);
        if (from.distanceToSqr(mob.position()) < 1E-10 || left <= speed + 1E-8) goal = null;
        return moving();
    }

    private void choose(ServerLevel level, GreatTortoiseEntity mob, BlockPos home, boolean leaving) {
        // Walking backwards is not a turn. Check straight and both sides before a U-turn.
        float side = mob.getRandom().nextBoolean() ? 90 : -90;
        float[] choices = mob.getRandom().nextBoolean()
                ? new float[]{0,side,-side,180} : new float[]{side,0,-side,180};
        double best = -Double.MAX_VALUE;
        for (float angle : choices) {
            if (angle == 180 && !leaving && goal != null) break;
            float yaw = mob.getYRot()+angle;
            Vec3 delta = Vec3.directionFromRotation(0, yaw).scale(leaving ? 4 : 2);
            Vec3 target = mob.position().add(delta);
            double merit = leaving && threat != null ? target.distanceToSqr(threat) : 0;
            if (leaving && threat != null && merit <= mob.position().distanceToSqr(threat)) continue;
            if (merit <= best || !clear(level, mob, home, delta, yaw, GreatTortoiseSpawns::safe)) continue;
            best = merit;
            goal = target;
            heading = yaw;
            if (!leaving) break;
        }
        threat = null;
    }

    @FunctionalInterface
    interface Column { boolean safe(ServerLevel level, BlockPos feet, boolean adult); }

    static boolean clear(ServerLevel level, GreatTortoiseEntity mob, BlockPos home, Vec3 delta, float yaw, Column protection) {
        Vec3 from = mob.position(), to = from.add(delta);
        if (home.getBottomCenter().distanceToSqr(from) > RADIUS * RADIUS
                || home.getBottomCenter().distanceToSqr(to) > RADIUS * RADIUS
                || Math.abs(from.y - Math.rint(from.y)) > 1E-5 || delta.y != 0) return false;
        AABB body = mob.getBoundingBox().expandTowards(delta);
        AABB head = TortoiseHead.bounds(from, yaw, mob.getScale(), Motion.WALK, 0).expandTowards(delta)
                .minmax(TortoiseHead.bounds(to, yaw, mob.getScale(), Motion.IDLE, 0));
        AABB swept = body.minmax(head).minmax(mob.getParts()[0].getBoundingBox());
        if (!NpcLoadedChunks.ready(level, swept) || !level.getWorldBorder().isWithinBounds(swept)) return false;
        int y = (int) Math.rint(from.y);
        for (int x = (int) Math.floor(swept.minX); x < Math.ceil(swept.maxX); x++) {
            for (int z = (int) Math.floor(swept.minZ); z < Math.ceil(swept.maxZ); z++) {
                BlockPos feet = new BlockPos(x, y, z);
                if (!protection.safe(level, feet, mob.isAdultSize())) return false;
                if (x + 1 <= body.minX || x >= body.maxX || z + 1 <= body.minZ || z >= body.maxZ) continue;
                var floor = feet.below();
                var support = level.getBlockState(floor);
                if (!support.getFluidState().isEmpty() || !support.isFaceSturdy(level, floor, Direction.UP)) return false;
            }
        }
        return level.noCollision(mob, body) && level.noCollision(mob, head)
                && !level.containsAnyLiquid(body) && !level.containsAnyLiquid(head);
    }
}
