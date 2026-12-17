package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.roa.RoaActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One demonstration on the two existing yard marks. Lesson owns admission, timeouts and credit. */
final class CourtDemonstration {
    private static final double SPEED = .125;
    private static final int TEACHER_READ = 32, PUPIL_READ = 26, STEP_HOLD = 10, EXCHANGE = 20, END = 10;

    private enum Phase { READ, OUT, HOLD, BACK, FINISH, DONE, CANCELLED }
    private enum Step { BLOCKED, WALKING, ARRIVED }

    private final Lesson lesson;
    private final Vec3 teacherMark, pupilMark;
    private final boolean footwork, advanced;
    private final int side;
    private Phase phase = Phase.READ;
    private boolean following, crossed;
    private RoaActor blocked;
    private int age;
    private long last = Long.MIN_VALUE;

    CourtDemonstration(Lesson lesson, BlockPos city, boolean advanced) {
        this.lesson = lesson;
        this.advanced = advanced;
        footwork = lesson.course == RoaLessons.FOOTWORK;
        teacherMark = Vec3.atBottomCenterOf(LessonRoom.COURT.mark(city, false));
        pupilMark = Vec3.atBottomCenterOf(LessonRoom.COURT.mark(city, true));
        // The same visible side for both performers, even if the viewer stands north of them.
        side = lesson.player.getZ() >= teacherMark.z ? 1 : -1;
    }

    /** Only count active, unobstructed ticks. The caller pauses this during menus and equipment changes. */
    boolean tick(long now) {
        if (phase == Phase.DONE) return true;
        if (phase == Phase.CANCELLED || now == last) return false;
        last = now;

        var lead = following ? lesson.eris : lesson.ghislaine;
        var partner = following ? lesson.ghislaine : lesson.eris;
        var home = following ? pupilMark : teacherMark;
        var other = following ? teacherMark : pupilMark;
        lead.setDemonstrating(true);
        partner.setDemonstrating(true);
        face(partner, lead);
        face(lead, footwork ? lesson.player : partner);

        // LessonWalk can hand off just short of a mark. Close that last gap on foot.
        if (!atMark(partner, other, now)) {
            halt(lead);
            return false;
        }
        Vec3 target = home;
        if (phase == Phase.OUT || phase == Phase.HOLD) {
            double offset = footwork ? side * (crossed ? -1.25 : 1.25)
                    : (following ? -1 : 1) * (advanced ? 1.75 : 1.5);
            target = home.add(offset, 0, 0);
        }
        if (!atMark(lead, target, now)) return false;

        switch (phase) {
            case READ -> {
                if (age == 0) {
                    if (following) lesson.tell(lesson.eris, "court.follow");
                    else lesson.tell(lesson.ghislaine, "court.demo");
                }
                if (++age >= (following ? PUPIL_READ : TEACHER_READ)) enter(Phase.OUT);
            }
            case OUT -> {
                lead.swing(InteractionHand.MAIN_HAND);
                enter(Phase.HOLD);
            }
            case HOLD -> {
                age++;
                if (!footwork && age == 8) partner.swing(InteractionHand.MAIN_HAND);
                if (age >= (footwork ? STEP_HOLD : EXCHANGE)) {
                    if (footwork && advanced && !crossed) {
                        crossed = true;
                        enter(Phase.OUT);
                    } else enter(Phase.BACK);
                }
            }
            case BACK -> {
                if (following) enter(Phase.FINISH);
                else {
                    following = true;
                    crossed = false;
                    enter(Phase.READ);
                }
            }
            case FINISH -> {
                if (++age >= END) {
                    phase = Phase.DONE;
                    release();
                }
            }
            case DONE, CANCELLED -> { }
        }
        return phase == Phase.DONE;
    }

    private void enter(Phase next) {
        phase = next;
        age = 0;
    }

    private boolean atMark(RoaActor actor, Vec3 target, long now) {
        // Do not make a stationary player fail Lesson.together() by widening the formation.
        Step step = target.distanceToSqr(lesson.player.position()) > 64
                ? Step.BLOCKED : advance(actor, target, SPEED, .001);
        if (step == Step.BLOCKED) {
            halt(actor);
            blocked = actor;
            lesson.askForRoom(now);
        } else if (blocked == actor) {
            blocked = null;
            lesson.clearHint();
        }
        return step == Step.ARRIVED;
    }

    private static void face(RoaActor actor, LivingEntity target) {
        double dx = target.getX() - actor.getX(), dz = target.getZ() - actor.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        actor.setYRot(Mth.approachDegrees(actor.getYRot(), yaw, 24));
        actor.setYBodyRot(actor.getYRot());
        actor.getLookControl().setLookAt(target, 35, 30);
    }

    void release() {
        if (phase != Phase.DONE) phase = Phase.CANCELLED;
        for (var actor : new RoaActor[]{lesson.ghislaine, lesson.eris}) {
            halt(actor);
            actor.setDeltaMovement(Vec3.ZERO);
            actor.setDemonstrating(false);
        }
    }

    private static void halt(RoaActor actor) {
        actor.getNavigation().stop();
        actor.setSpeed(0);
        actor.setDeltaMovement(0, actor.getDeltaMovement().y, 0);
    }

    /** One server-side step for the court drills. False for both blocked and unfinished travel. */
    static boolean move(RoaActor actor, Vec3 target, double speed) {
        return advance(actor, target, speed, .16) == Step.ARRIVED;
    }

    private static Step advance(RoaActor actor, Vec3 target, double speed, double tolerance) {
        if (!(actor.level() instanceof ServerLevel world) || !world.getServer().isSameThread()
                || !actor.isAlive() || actor.isRemoved() || actor.inCoach()) return Step.BLOCKED;
        halt(actor);
        var delta = target.subtract(actor.position());
        double distance = delta.horizontalDistance();
        double vertical = actor.getDeltaMovement().y;
        if (actor.noPhysics || vertical > 0 || !(Math.abs(delta.y) <= .001) || !Double.isFinite(distance)
                || !(speed > 0) || !Double.isFinite(speed)) return Step.BLOCKED;
        boolean here = distance <= tolerance;
        Vec3 step = here ? Vec3.ZERO : delta.multiply(1, 0, 1).scale(Math.min(1, speed / distance));
        AABB body = actor.getBoundingBox();
        if (!clear(world, actor, body.expandTowards(step))) return Step.BLOCKED;
        // Entity.move(SELF, ZERO) clears onGround even on a flat floor. Check the same
        // thin support slice as Entity.checkSupportingBlock, including on a stationary beat.
        var soles = new AABB(body.minX, body.minY - 1e-6, body.minZ, body.maxX, body.minY, body.maxZ);
        if (world.findSupportingBlock(actor, soles).isEmpty()) return Step.BLOCKED;
        if (here && actor.onGround()) return Step.ARRIVED;
        Vec3 before = actor.position();
        actor.move(MoverType.SELF, step.add(0, -.08, 0));
        if (!actor.onGround() || Math.abs(actor.getY() - target.y) > .001) return Step.BLOCKED;
        // A second floor collision zeroes the gravity already calculated by LivingEntity.travel.
        // Keep that tick's normal downward motion for the next vanilla tick.
        if (vertical < 0 && vertical >= -.08) actor.setDeltaMovement(0, vertical, 0);
        if (actor.position().subtract(target).horizontalDistanceSqr() <= tolerance * tolerance)
            return Step.ARRIVED;
        return before.equals(actor.position()) ? Step.BLOCKED : Step.WALKING;
    }

    private static boolean clear(ServerLevel world, RoaActor actor, AABB sweep) {
        if (!NpcLoadedChunks.ready(world, sweep) || !world.getWorldBorder().isWithinBounds(sweep)
                || world.containsAnyLiquid(sweep) || !world.noCollision(actor, sweep)
                || !world.getEntities(actor, sweep, e -> e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty()) return false;
        // Every column under the swept body needs support, including the leading corners.
        var low = BlockPos.containing(sweep.minX, sweep.minY, sweep.minZ);
        var high = BlockPos.containing(sweep.maxX - 1e-7, sweep.maxY - 1e-7, sweep.maxZ - 1e-7);
        if (Math.abs(sweep.minY - low.getY()) > .001) return false;
        for (var pos : BlockPos.betweenClosed(low, high)) {
            if (!world.isPositionEntityTicking(pos)) return false;
            if (pos.getY() == low.getY()) {
                var below = pos.below();
                var floor = world.getBlockState(below);
                if (!floor.isFaceSturdy(world, below, Direction.UP) || !floor.isCollisionShapeFullBlock(world, below)
                        || !floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK)
                        || floor.is(Blocks.POWDER_SNOW) || floor.is(Blocks.CACTUS)) return false;
            }
            var state = world.getBlockState(pos);
            if (state.is(BlockTags.FIRE) || state.is(BlockTags.PORTALS) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                    || state.is(Blocks.COBWEB)) return false;
        }
        return true;
    }
}
