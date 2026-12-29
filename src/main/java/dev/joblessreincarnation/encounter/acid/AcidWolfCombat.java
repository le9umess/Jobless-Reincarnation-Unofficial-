package dev.joblessreincarnation.encounter.acid;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** One wolf, one server thread. Discard on unload or death; no world references or saved attacks. */
public final class AcidWolfCombat {
    public static final int HEALTH = 36, BITE_DAMAGE = 6, DIRECT_DAMAGE = 4, POOL_DAMAGE = 1;
    public static final int BITE_TICKS = 12, PAW_TICKS = 12, THROAT_TICKS = 12, REST_TICKS = 40;
    public static final int POOL_TICKS = 100, PULSE_TICKS = 20, MAX_POOLS = 2;
    public static final double RADIUS = 1.5;

    public enum Phase { IDLE, BITE, PAW, THROAT, REST }
    /** ELIGIBLE means a living, permitted victim. Items, blocks and misses are OTHER. */
    public enum Contact { ELIGIBLE, ACID_WOLF, OTHER }

    public record Point(double x, double y, double z) {
        private boolean finite() { return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z); }
    }

    /** Null target means absent, cold or ineligible. Only the release tick consumes ground. */
    public record Target(UUID id, double distanceSqr, boolean visible, boolean biteContact, Point ground) {
        private boolean valid() { return id != null && visible && distanceSqr >= 0 && distanceSqr <= 144; }
        private boolean close() { return distanceSqr < 16 && biteContact; }
    }

    /** Immutable destination. The original instance is a single-use impact ticket. */
    public record Shot(Point landing, long fired) {}
    public record Pool(Point centre, long born) {
        /** A water bolt must actually land here. A target exactly half a block past the rim misses. */
        public boolean washable(Point hit, double splash) {
            if (hit == null || !hit.finite() || !(splash >= 0 && splash <= 8)) return false;
            double dx = hit.x - centre.x, dy = hit.y - centre.y, dz = hit.z - centre.z;
            double reach = RADIUS + .5 + splash;
            return dx * dx + dy * dy + dz * dz < reach * reach;
        }

        /** Supply the actual foot contact on the same exposed surface. */
        public int damage(Point feet, Contact contact) {
            if (contact != Contact.ELIGIBLE || feet == null) return 0;
            double dx = feet.x - centre.x, dy = feet.y - centre.y, dz = feet.z - centre.z;
            return dx * dx + dy * dy + dz * dz <= RADIUS * RADIUS ? POOL_DAMAGE : 0;
        }
    }

    /** Consume once on the tick returned. Pulses include the final age-100 edge. */
    public record Effects(UUID bite, Shot spit, List<Pool> pulses) {}
    private static final Effects NONE = new Effects(null, null, List.of());

    private final List<Pool> pools = new ArrayList<>(MAX_POOLS);
    private Phase phase = Phase.IDLE;
    private long since, last = -1;
    private UUID locked;
    private Shot pending;

    public Phase phase() { return phase; }
    public long since() { return since; }
    public UUID target() { return locked; }
    public List<Pool> pools() { return List.copyOf(pools); }

    /** Only a still-live stain of this wolf can emit a rinse. Old snapshots and other wolves cannot. */
    boolean rinse(Pool pool) { return pools.removeIf(active -> active == pool); }

    private void change(Phase next, long now) {
        phase = next;
        since = now;
        if (next == Phase.REST || next == Phase.IDLE) locked = null;
    }

    /** Only accepted damage during the visible throat phase interrupts. Never queue a stun. */
    public boolean hurt(long now) {
        if (phase != Phase.THROAT || now < last || now - last > 1) return false;
        change(Phase.REST, now);
        return true;
    }

    /** Once per game tick, even without a target. The surface predicate must never load terrain. */
    public Effects tick(long now, Target seen, Predicate<Point> safe) {
        if (now <= last) return NONE;
        boolean gap = last >= 0 && now - last > 1;
        last = now;
        if (gap && locked != null) change(Phase.REST, now);
        if (pending != null && (gap || now - pending.fired >= REST_TICKS || !safe.test(pending.landing)))
            pending = null;
        var pulses = pulse(now, safe);
        if (phase == Phase.REST && now - since >= REST_TICKS) change(Phase.IDLE, now);

        UUID bite = null;
        Shot spit = null;
        if (seen == null || !seen.valid() || (locked != null && !locked.equals(seen.id))) {
            if (locked != null) change(Phase.REST, now);
        } else switch (phase) {
            case IDLE -> {
                if (seen.close() || seen.distanceSqr >= 16) {
                    locked = seen.id;
                    change(seen.close() ? Phase.BITE : Phase.PAW, now);
                }
            }
            case BITE -> {
                if (now - since >= BITE_TICKS) {
                    if (seen.close()) bite = locked;
                    change(Phase.REST, now);
                }
            }
            case PAW, THROAT -> {
                if (seen.distanceSqr < 16) change(Phase.REST, now);
                else if (phase == Phase.PAW && now - since >= PAW_TICKS) change(Phase.THROAT, now);
                else if (phase == Phase.THROAT && now - since >= THROAT_TICKS) {
                    if (seen.ground != null && seen.ground.finite() && safe.test(seen.ground))
                        pending = spit = new Shot(seen.ground, now);
                    change(Phase.REST, now);
                }
            }
            case REST -> {}
        }
        return bite == null && spit == null && pulses.isEmpty() ? NONE : new Effects(bite, spit, pulses);
    }

    /** After tick, settle a real shot once. An obstruction cancels it. A dodge on valid
     * ground leaves a pool without automatically hitting the target from the warning. */
    public int impact(long now, Shot shot, boolean reachedSafeGround, Contact hit) {
        if (shot == null || shot != pending || now != last) return 0;
        if (!reachedSafeGround) { pending = null; return 0; }
        return settle(now, shot.landing, hit);
    }

    /** First actual body contact on the fixed line. A hit in mid-air need not have a safe pool below. */
    int intercept(long now, Shot shot, Point floor) {
        if (shot == null || shot != pending || now != last) return 0;
        return settle(now, floor, Contact.ELIGIBLE);
    }

    boolean flying(Shot shot) { return shot != null && shot == pending; }

    private int settle(long now, Point floor, Contact hit) {
        pending = null;
        if (floor != null && floor.finite() && pools.size() < MAX_POOLS) pools.add(new Pool(floor, now));
        return hit == Contact.ELIGIBLE ? DIRECT_DAMAGE : 0;
    }

    private List<Pool> pulse(long now, Predicate<Point> safe) {
        List<Pool> due = List.of();
        for (int i = pools.size() - 1; i >= 0; --i) {
            var pool = pools.get(i);
            long age = now - pool.born;
            if (age > POOL_TICKS || !safe.test(pool.centre)) {
                pools.remove(i);
                continue;
            }
            if (age > 0 && age % PULSE_TICKS == 0)
                due = due.isEmpty() ? List.of(pool) : List.of(pool, due.getFirst());
            if (age == POOL_TICKS) pools.remove(i);
        }
        return due;
    }
}
