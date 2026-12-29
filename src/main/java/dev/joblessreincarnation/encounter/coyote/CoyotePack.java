package dev.joblessreincarnation.encounter.coyote;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** One server-thread encounter. Persist the ordered roster and deadMask only, never an attack. */
public final class CoyotePack {
    public enum Kind { HOWL, WARN_HIGH, HIGH, WARN_LOW, LOW, CANCEL }
    public record Order(Kind kind, int slot, UUID target, long token) {}

    private final int all;
    private static final int WARNING = 14, REST = 20, REGROUP = 40, FLIGHT_LIMIT = 40;
    private final List<UUID> members;
    private int dead, first = -1, delay, age;
    private long last, serial;
    private boolean started, howl;
    private UUID locked;
    private Order active, cancellation;

    public CoyotePack(List<UUID> members, int deadMask) {
        this(members,deadMask,4);
    }

    static CoyotePack guards(List<UUID> ids) {
        if (ids.size() < 4 || ids.size() > 6) throw new IllegalArgumentException("Expected 4-6 guards");
        return new CoyotePack(ids,0,ids.size());
    }

    private CoyotePack(List<UUID> members,int deadMask,int size) {
        all = (1 << size) - 1;
        if (members == null || members.size() != size || members.stream().anyMatch(Objects::isNull)
                || new HashSet<>(members).size() != size || (deadMask & ~all) != 0)
            throw new IllegalArgumentException("Invalid coyote roster or death mask");
        this.members = List.copyOf(members);
        dead = deadMask;
    }

    public int leader() { return dead == all ? -1 : Integer.numberOfTrailingZeros(all & ~dead); }
    public int deadMask() { return dead; }
    public UUID target() { return locked; }
    public int firstSlot() { return first; }

    /** Confirmed death only. An absent entity stays on the roster at its original rank. */
    public boolean died(UUID member) {
        int slot = member == null ? -1 : members.indexOf(member);
        if (slot < 0 || (dead & (1 << slot)) != 0) return false;
        boolean chief = slot == leader();
        dead |= 1 << slot;
        if (chief) howl = dead != all;
        if (chief || first == slot || (active != null && active.slot() == slot)) {
            var stop = cancel();
            if (stop != null) cancellation = stop;
        }
        return true;
    }

    private void rest() {
        locked = null;
        first = -1;
        active = null;
        delay = Math.max(delay, REST);
    }

    private Order cancel() {
        var old = active;
        rest();
        return old == null ? null : new Order(Kind.CANCEL, old.slot(), old.target(), ++serial);
    }

    private Order issue(Kind kind, int slot) {
        age = 0;
        active = new Order(kind, slot, locked, ++serial);
        return active;
    }

    /** Call once per game tick per pack. Null means no new order. A warning requires continuous
     * readiness; flank bits certify a different approach relative to the high attack's locked bearing. */
    public Order tick(long now, UUID target, int presentMask, int readyMask, int flankMask) {
        if (started && now == last) return null;
        boolean gap = started && (now < last || now != last + 1);
        started = true;
        last = now;
        if (cancellation != null) {
            var stop = cancellation;
            cancellation = null;
            return stop;
        }
        if (gap) return cancel();
        int alive = all & ~dead;
        if (alive == 0) return null;
        int available = presentMask & alive;
        if (howl && (available & (1 << leader())) != 0 && active == null && first < 0) {
            howl = false;
            delay = REGROUP;
            return new Order(Kind.HOWL, leader(), null, ++serial);
        }
        if (delay > 0 && --delay > 0) return null;
        if (target == null || available == 0 || (locked != null && !locked.equals(target))
                || active != null && (available & (1 << active.slot())) == 0)
            return locked == null ? null : cancel();

        int ready = readyMask & available;
        if (active != null) {
            int slot = active.slot();
            if (active.kind() == Kind.HIGH || active.kind() == Kind.LOW)
                return ++age >= FLIGHT_LIMIT ? cancel() : null;
            boolean high = active.kind() == Kind.WARN_HIGH;
            if ((ready & (1 << slot)) == 0 || (!high && (flankMask & (1 << slot)) == 0)) return cancel();
            if (++age < WARNING) return null;
            return issue(high ? Kind.HIGH : Kind.LOW, slot);
        }
        if (first >= 0) {
            int flank = ready & flankMask & ~(1 << first);
            if (flank == 0) { rest(); return null; }
            return issue(Kind.WARN_LOW, Integer.numberOfTrailingZeros(flank));
        }
        if (ready == 0) return null;
        locked = target;
        first = Integer.numberOfTrailingZeros(ready);
        return issue(Kind.WARN_HIGH, first);
    }

    /** Pass the original order once on real landing/recovery, or immediately on interruption.
     * An aborted warning consumes the round. A normal finish is never inferred from elapsed time. */
    public boolean finish(Order order, boolean interrupted) {
        if (order == null || order != active) return false;
        if (!interrupted && order.kind() != Kind.HIGH && order.kind() != Kind.LOW) return false;
        active = null;
        if (interrupted || order.kind() == Kind.LOW) rest();
        return true;
    }
}
