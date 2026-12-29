package dev.joblessreincarnation.roa.lesson;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.roa.RoaActor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/** Advanced footwork after both demonstrations. Only the owner receives markers and feedback. */
final class AdvancedLessonCourt {
    private enum Beat { ALIGN, FIRST, SWITCH, RETURN }
    private static final double STEP = 1.25;
    private static final int RETURN_TICKS = 4;
    private final Lesson lesson;
    private final AdvancedLesson advanced;
    private final RoaActor partner;
    private Beat beat;
    private Vec3 origin, right, centred;
    private long since, nextMarker, centredAt, lastCentre;
    private boolean disarmed, firstShown, switchShown, corrected;

    AdvancedLessonCourt(Lesson lesson, AdvancedLesson advanced) {
        this.lesson = lesson;
        this.advanced = advanced;
        partner = lesson.stepPartner();
    }

    void begin() {
        partner.setDemonstrating(true);
        change(Beat.ALIGN, lesson.world.getGameTime());
    }

    private void change(Beat next, long now) {
        beat = next;
        since = nextMarker = now;
        centred = null;
    }

    void tick(long now) {
        if (!lesson.woodenSword()) {
            lesson.needSword(partner, now);
            disarmed = true;
            return;
        }
        if (disarmed) {
            disarmed = false;
            change(origin == null ? Beat.ALIGN : Beat.RETURN, now);
        }
        if (!LessonRoom.clearLane(lesson.player, partner)) {
            centred = null;
            lesson.askForRoom(now);
            return;
        }
        var p = lesson.player;
        var pos = p.position();
        if (now >= nextMarker && (origin == null || !clearPair(origin))) {
            // A changed floor or an occupied target invalidates the entire pair.
            // Never turn a partial switch into credit on a different axis.
            origin = findStart(pos);
            change(Beat.ALIGN, now);
            if (origin == null) {
                lesson.askForRoom(now);
                nextMarker = now + 12;
                return;
            }
        }
        if (origin == null) return;
        if (beat == Beat.ALIGN || beat == Beat.RETURN) {
            if (!atCentre(pos, now)) {
                mark(origin, "◎ ", beat == Beat.ALIGN ? "align" : "return", now);
                return;
            }
            right = sideAxis(origin);
            change(Beat.FIRST, now);
            if (!firstShown) {
                firstShown = true;
                lesson.coach(partner, advanced.key("cue_first"), advanced.key("right"));
            }
        }

        boolean first = beat == Beat.FIRST;
        Vec3 delta = pos.subtract(origin);
        double side = delta.dot(right);
        Vec3 target = origin.add(right.scale(first ? STEP : -STEP));
        boolean reached = pos.distanceToSqr(target) <= .8 * .8 && (first ? side >= 1 : side <= -1);
        if (p.onGround() && now - since >= 8) {
            if ((first && side <= -.85) || Math.abs(side) > 2.5
                    || Math.abs(delta.x * right.z - delta.z * right.x) > 1.5) {
                change(Beat.RETURN, now);
                if (!corrected) {
                    corrected = true;
                    lesson.coach(partner, advanced.key("wrong_step"), advanced.key("return"));
                }
                mark(origin, "◎ ", "return", now);
                return;
            }
            if (reached && clearPair(origin)) {
                if (first) {
                    change(Beat.SWITCH, now);
                    if (!switchShown) {
                        switchShown = true;
                        lesson.coach(partner, advanced.key("cue_switch"), advanced.key("left"));
                    }
                    mark(origin.subtract(right.scale(STEP)), "← ", "left", now);
                    return;
                }
                if (p.isShiftKeyDown() && p.getLookAngle().dot(toward(pos).normalize()) > .5) {
                    advanced.respond();
                    return;
                }
            }
        }
        if (!first && reached) mark(target, "◎ ", "settle", now);
        else mark(target, first ? "→ " : "← ", first ? "right" : "left", now);
    }

    /** Crossing the centre at walking speed cannot rearm a failed attempt. */
    private boolean atCentre(Vec3 pos, long now) {
        if (!lesson.player.onGround() || pos.distanceToSqr(origin) > .45 * .45) {
            centred = null;
            return false;
        }
        if (beat == Beat.ALIGN) return true;
        if (centred == null || now != lastCentre + 1 || centred.distanceToSqr(pos) > .15 * .15) {
            centred = pos;
            centredAt = now;
        }
        lastCentre = now;
        return now - centredAt >= RETURN_TICKS;
    }

    private Vec3 toward(Vec3 point) {
        return partner.position().subtract(point).multiply(1, 0, 1);
    }

    private Vec3 sideAxis(Vec3 point) {
        var facing = toward(point);
        return new Vec3(-facing.z, 0, facing.x).normalize();
    }

    private boolean clearPair(Vec3 point) {
        double distance = toward(point).lengthSqr();
        if (distance < 1.45 * 1.45 || distance > 3.5 * 3.5) return false;
        var stride = sideAxis(point).scale(STEP / 3);
        for (int i = -3; i <= 3; i++)
            if (!standable(point.add(stride.scale(i)))) return false;
        return true;
    }

    private Vec3 findStart(Vec3 current) {
        if (lesson.player.onGround() && clearPair(current)) return current;
        Vec3 best = null;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var mark = partner.position().add(direction.getStepX() * 2.0, 0, direction.getStepZ() * 2.0);
            if (clearPair(mark) && (best == null || mark.distanceToSqr(current) < best.distanceToSqr(current)))
                best = mark;
        }
        return best;
    }

    private boolean standable(Vec3 target) {
        var p = lesson.player;
        var world = lesson.world;
        var body = p.getDimensions(Pose.STANDING).makeBoundingBox(target);
        return (lesson.camp == null || CampStudy.inside(lesson.city(), target))
                && target.distanceToSqr(lesson.eris.position()) <= 64 && NpcLoadedChunks.ready(world, body)
                && world.isPositionEntityTicking(BlockPos.containing(target)) && world.getWorldBorder().isWithinBounds(body)
                && world.noCollision(p, body) && !world.containsAnyLiquid(body)
                && world.getBlockCollisions(p, body.move(0, -.1, 0)).iterator().hasNext()
                && world.getEntities(p, body, e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator()).isEmpty();
    }

    private void mark(Vec3 target, String arrow, String key, long now) {
        lesson.hint(now, arrow, advanced.key(key));
        if (now < nextMarker) return;
        nextMarker = now + 6;
        lesson.world.sendParticles(lesson.player, ParticleTypes.END_ROD, true,
                target.x, target.y + .07, target.z, 4, .15, .02, .15, .002);
    }
}
