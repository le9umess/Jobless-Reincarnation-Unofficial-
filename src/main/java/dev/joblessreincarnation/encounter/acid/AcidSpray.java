package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Contact;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Point;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Pool;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Shot;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One straight, server-swept shot. Only the visual adapter talks to clients. */
final class AcidSpray {
    private static final double RADIUS = AcidWolfCombat.RADIUS;
    private final AcidWolfEntity wolf;
    private Flight flying;

    private record Flight(Shot shot, UUID target, int entity, Vec3 mouth, Vec3 end, int duration) {
        Vec3 at(long age) { return mouth.lerp(end, Math.min(1, (double) age / duration)); }
    }

    AcidSpray(AcidWolfEntity wolf) { this.wolf = wolf; }

    private void land() {
        if (flying == null) return;
        flying = null;
        AcidVisuals.land(wolf);
    }

    void clear() {
        land();
        AcidVisuals.pools(wolf, List.of());
    }

    private static Vec3 centre(Point p) { return new Vec3(p.x(), p.y(), p.z()); }
    private static Vec3 above(Point p) { return centre(p).add(0, .06, 0); }

    /** Guard both neighbouring shapes and crossed columns before asking for a ray. */
    boolean clearLine(ServerLevel w, Vec3 from, Vec3 to) {
        return wolf.permitted(w, new AABB(from, to).inflate(.025))
                && w.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, wolf))
                        .getType() == HitResult.Type.MISS;
    }

    /** Short downward cast only. Reject liquids, holes, sides, protected margins and unloaded cells. */
    @Nullable Point floor(ServerLevel w, Vec3 from) {
        if (!wolf.permitted(w, AABB.ofSize(from, .05, .05, .05))) return null;
        var hit = w.clip(new ClipContext(from, from.add(0, -2.5, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, wolf));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP || hit.isInside()) return null;
        var at = hit.getLocation();
        var point = new Point(at.x, at.y, at.z);
        return surface(w, point) ? point : null;
    }

    boolean surface(ServerLevel w, Point point) {
        var from = above(point);
        if (!wolf.permitted(w, AABB.ofSize(from, 2 * RADIUS, .08, 2 * RADIUS))) return false;
        var hit = w.clip(new ClipContext(from, from.add(0, -.13, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, wolf));
        return hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP && !hit.isInside()
                && Math.abs(hit.getLocation().y - point.y()) < .005
                && w.getFluidState(hit.getBlockPos()).isEmpty();
    }

    void launch(ServerLevel w, AcidWolfCombat combat, Shot shot, ServerPlayer target, float yaw) {
        var origin = wolf.position().add(0, 1.18 * wolf.getScale(), 0);
        var mouth = origin.add(Vec3.directionFromRotation(0, yaw).scale(1.33 * wolf.getScale()));
        if (!clearLine(w, origin, mouth)) {
            combat.impact(shot.fired(), shot, false, Contact.OTHER);
            return;
        }
        var end = above(shot.landing());
        int duration = flightTicks(mouth.distanceTo(end));
        flying = new Flight(shot, target.getUUID(), target.getId(), mouth, end, duration);
        AcidVisuals.launch(wolf, mouth, end, shot.fired(), duration);
    }

    static int flightTicks(double distance) { return Math.max(1, Mth.ceil(distance / .85)); }

    void tick(ServerLevel w, AcidWolfCombat combat, List<Pool> due, long now) {
        if (flying != null && !combat.flying(flying.shot)) land();
        if (flying != null && now > flying.shot.fired()) step(w, combat, now);
        if (!wolf.isAlive()) return;
        AcidVisuals.pools(wolf, combat.pools());
        if (due.isEmpty()) return;
        for (var p : w.players()) {
            for (var stain : due) {
                int damage = stain.damage(new Point(p.getX(), p.getY(), p.getZ()), Contact.ELIGIBLE);
                if (damage == 0 || !p.onGround() || !wolf.eligible(w, p)
                        || !clearLine(w, above(stain.centre()), p.position().add(0, .06, 0))) continue;
                p.hurt(w.damageSources().spit(wolf, wolf), damage);
                if (!wolf.isAlive()) return;
                break; // Overlapping pools of this wolf cannot double-hit a player.
            }
        }
    }

    private void step(ServerLevel w, AcidWolfCombat combat, long now) {
        var f = flying;
        long age = now - f.shot.fired();
        var start = f.at(age - 1);
        var end = f.at(age);
        if (!(w.getEntity(f.entity) instanceof ServerPlayer original) || !original.getUUID().equals(f.target)
                || !wolf.eligible(w, original) || !clearLine(w, start, end)) {
            land();
            combat.impact(now, f.shot, false, Contact.OTHER);
            return;
        }
        // An attacker taking aggro during this warning cannot inherit its direct hit. The locked
        // player still has to intersect this segment; a miss only leaves the fixed ground hazard.
        var body = original.getBoundingBox();
        var contact = body.contains(start) ? start : body.clip(start, end).orElse(null);
        if (contact != null) {
            land();
            int damage = combat.intercept(now, f.shot, floor(w, contact));
            flood(w, combat);
            if (damage > 0) original.hurt(w.damageSources().spit(wolf, wolf), damage);
        } else if (age >= f.duration) {
            land();
            combat.impact(now, f.shot, true, Contact.OTHER);
            flood(w, combat);
        }
    }

    /** Cast from the exposed stain outwards. A bolt touching the same floor is a valid endpoint;
     * a wall or ceiling between the two points is not. Water itself does not obstruct a rinse. */
    private boolean connected(ServerLevel w, Vec3 from, Vec3 to) {
        if (!NpcLoadedChunks.ready(w, new AABB(from, to))) return false;
        var hit = w.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, wolf));
        return hit.getType() == HitResult.Type.MISS || !hit.isInside() && hit.getLocation().distanceToSqr(to) < 1e-10;
    }

    void wash(ServerLevel w, AcidWolfCombat combat, Vec3 point, double splash) {
        var hit = new Point(point.x, point.y, point.z);
        boolean changed = false;
        for (var pool : combat.pools()) {
            if (pool.washable(hit, splash) && connected(w, above(pool.centre()), point) && combat.rinse(pool)) {
                AcidVisuals.rinse(wolf, centre(pool.centre()));
                changed = true;
            }
        }
        if (changed) AcidVisuals.pools(wolf, combat.pools());
    }

    void flood(ServerLevel w, AcidWolfCombat combat) {
        boolean changed = false;
        for (var pool : combat.pools()) {
            if (flooded(w, pool.centre()) && combat.rinse(pool)) {
                AcidVisuals.rinse(wolf, centre(pool.centre()));
                changed = true;
            }
        }
        if (changed) AcidVisuals.pools(wolf, combat.pools());
    }

    /** Check the actual water footprint and height, including shallow flowing water entering the rim. */
    private boolean flooded(ServerLevel w, Point point) {
        var from = above(point);
        if (!NpcLoadedChunks.ready(w, AABB.ofSize(from, 2 * RADIUS, .15, 2 * RADIUS))) return false;
        int y = Mth.floor(point.y() + .001);
        for (int x = Mth.floor(from.x - RADIUS); x <= Mth.floor(from.x + RADIUS); x++) {
            for (int z = Mth.floor(from.z - RADIUS); z <= Mth.floor(from.z + RADIUS); z++) {
                double u = Math.clamp(from.x, x, x + 1.0), v = Math.clamp(from.z, z, z + 1.0);
                if (from.distanceToSqr(u, from.y, v) >= RADIUS * RADIUS) continue;
                var pos = new BlockPos(x, y, z);
                var water = w.getFluidState(pos);
                if (!water.is(FluidTags.WATER) || y + water.getHeight(w, pos) <= point.y()) continue;
                if (connected(w, from, new Vec3(Math.clamp(u, x + .001, x + .999), point.y() + .001,
                        Math.clamp(v, z + .001, z + .999)))) return true;
            }
        }
        return false;
    }
}
