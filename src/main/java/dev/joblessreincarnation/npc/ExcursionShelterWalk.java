package dev.joblessreincarnation.npc;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Only the current live visit owns these marks. The existing return ledger records the actual feet. */
final class ExcursionShelterWalk {
    enum Stage { UNTIE, LEAD, SETTLE, INSIDE, EXIT, GREET, OUTSIDE }

    final GraduationField.Site site;
    Stage stage = Stage.UNTIE;
    final long entered;
    long exiting;
    @Nullable BlockPos goal;
    @Nullable BlockPos studentAt;
    private long obstruction = Long.MIN_VALUE;
    private final Map<UUID, Long> nextNotice = new HashMap<>();
    private long lastSpaceWait = Long.MIN_VALUE;
    private boolean waitingWithoutPlayer;
    private int horseLaneTicks, occupiedTicks;
    boolean horseShifted;

    ExcursionShelterWalk(GraduationField.Site site, long now) {
        this.site = site;
        this.entered = now;
    }

    ExcursionTravel.Motion waitForSpace(long now) {
        if (obstruction == Long.MIN_VALUE) obstruction = now;
        return now - obstruction >= 60 ? ExcursionTravel.Motion.BLOCKED : ExcursionTravel.Motion.WAITING;
    }

    void spaceCleared() {
        waitingWithoutPlayer = false;
        obstruction = Long.MIN_VALUE;
    }

    void waitForOccupants(long now, Set<ServerPlayer> blockers, RoxyTutorEntity tutor, boolean horseLaneOnly) {
        waitingWithoutPlayer = blockers.isEmpty();
        if (now != lastSpaceWait) {
            if (lastSpaceWait != now - 1) horseLaneTicks = 0;
            lastSpaceWait = now;
            occupiedTicks++;
            horseLaneTicks = horseLaneOnly ? horseLaneTicks + 1 : 0;
        }
        obstruction = Long.MIN_VALUE;
        for (ServerPlayer player : blockers) {
            if (now < nextNotice.getOrDefault(player.getUUID(), Long.MIN_VALUE)) continue;
            nextNotice.put(player.getUUID(), now + 200);
            RoxyDialogues.narrate(player, tutor, Component.translatable("message.jobless_reincarnation.graduation.trip.step_aside"));
        }
    }

    int occupiedTicks() { return occupiedTicks; }

    boolean waitingWithoutPlayer(long now) { return waitingWithoutPlayer && lastSpaceWait == now; }

    boolean mayShiftHorse(long now) {
        return !horseShifted && (stage == Stage.LEAD || stage == Stage.SETTLE) && lastSpaceWait == now
                && horseLaneTicks >= 60 && horseLaneTicks % 20 == 0;
    }

    /** Choose a real landing just beyond the rim, on the student's side for the early pass.
     * Try nearby directions if the horse or terrain obstruct that doorway. */
    @Nullable BlockPos exitGoal(ServerLevel world, RoxyTutorEntity tutor, CaravaggioEntity horse,
            ServerPlayer student, boolean clever) {
        Vec3 centre = Vec3.atBottomCenterOf(site.shelter().ground().above());
        Vec3 towards = (clever ? student.position() : site.tetherPose()).subtract(centre).multiply(1,0,1);
        if (towards.horizontalDistanceSqr() < .01) towards = site.tetherPose().subtract(centre).multiply(1,0,1);
        towards = towards.normalize();
        for (int turn : TURNS) {
            Vec3 end = centre.add(towards.yRot((float) Math.toRadians(turn)).scale(4.5));
            BlockPos feet = destination(world, tutor, BlockPos.containing(end));
            if (feet == null) continue;
            Vec3 from = tutor.position(), line = Vec3.atBottomCenterOf(feet).subtract(from).multiply(1,0,1);
            double along = Math.clamp(horse.position().subtract(from).dot(line) / Math.max(.01, line.lengthSqr()), 0, 1);
            if (from.add(line.scale(along)).subtract(horse.position()).horizontalDistanceSqr() >= 1.4*1.4) return feet;
        }
        return null;
    }

    /** Long approaches consist of local reachable legs. The final mark is next to the living student. */
    @Nullable BlockPos greetingGoal(ServerLevel world, RoxyTutorEntity tutor, ServerPlayer student) {
        Vec3 delta = student.position().subtract(tutor.position()).multiply(1,0,1);
        double distance = delta.horizontalDistance();
        if (distance > 10) {
            for (int turn : TURNS) {
                if (Math.abs(turn) > 60) break;
                Vec3 step = tutor.position().add(delta.scale(8 / distance).yRot((float) Math.toRadians(turn)));
                BlockPos feet = destination(world, tutor, BlockPos.containing(step));
                if (feet != null) return feet;
            }
            return null;
        }
        BlockPos best = null;
        double closest = Double.POSITIVE_INFINITY;
        for (int[] offset : AROUND_STUDENT) {
            BlockPos column = student.blockPosition().offset(offset[0], 0, offset[1]);
            BlockPos feet = GraduationField.surface(world, column.getX(), column.getZ());
            if (feet == null || Math.abs(feet.getY() - student.getY()) > 2
                    || Vec3.atBottomCenterOf(feet).distanceToSqr(student.position()) > 9) continue;
            double gap = Vec3.atBottomCenterOf(feet).distanceToSqr(tutor.position());
            if (gap < closest && reachable(world, tutor, feet)) {
                closest = gap;
                best = feet;
            }
        }
        return best;
    }

    private static final int[] TURNS = {0, 30, -30, 60, -60, 90, -90, 180};
    private static final int[][] AROUND_STUDENT = {{2,0}, {-2,0}, {0,2}, {0,-2}, {1,1}, {-1,1}, {1,-1}, {-1,-1}};

    private static @Nullable BlockPos destination(ServerLevel world, RoxyTutorEntity tutor, BlockPos column) {
        BlockPos feet = GraduationField.surface(world, column.getX(), column.getZ());
        return feet != null && reachable(world, tutor, feet) ? feet : null;
    }

    private static boolean reachable(ServerLevel world, RoxyTutorEntity tutor, BlockPos feet) {
        var end = ExcursionFeet.surface(world, tutor, feet);
        return end != null && world.isPositionEntityTicking(feet)
                && world.noCollision(tutor, tutor.getDimensions(tutor.getPose()).makeBoundingBox(end))
                && ExcursionWalker.canReachFootstep(tutor, feet);
    }
}
