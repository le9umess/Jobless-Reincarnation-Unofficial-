package dev.joblessreincarnation.client;

import java.util.IdentityHashMap;
import java.util.Map;

/** Client thread only. One instance per spell. Never store a projectile, a particle or a frame list. */
final class CastVisibility<T> {
    private static final double NEAR_OWNER = 2.6;
    private static final int LATE_TICKS = 2;
    private static final Focus UNTRACKED = new Focus();

    // Entity equality is by network id. A different player reusing that id must get a different focus.
    private final Map<T, Focus> current = new IdentityHashMap<>();

    static boolean hideWater(Object local, Object camera, Object owner, boolean detached, double distance) {
        return !detached && local != null && camera == local && owner == local && distance < NEAR_OWNER;
    }

    /** A chant can emit several overlapping cores. They all retain the same one-way flag. */
    static final class Focus {
        private boolean released;
        private int tick;

        boolean released() { return released; }
    }

    Focus gather(T caster, int now) {
        if (caster == null) return UNTRACKED;
        Focus f = current.get(caster);
        if (f != null) {
            // Also suppress an old focus delivered just after the corresponding spawn packet.
            int elapsed = now - f.tick;
            if (!f.released || (elapsed >= 0 && elapsed <= LATE_TICKS)) return f;
        }
        Focus next = new Focus();
        current.put(caster, next);
        return next;
    }

    void release(T owner, int now) {
        if (owner == null) return;
        Focus f = current.computeIfAbsent(owner, ignored -> new Focus());
        f.released = true;
        f.tick = now;
    }

    void forget(T player) {
        Focus f = current.remove(player);
        if (f != null) f.released = true;
    }

    void clear() {
        for (Focus f : current.values()) f.released = true;
        current.clear();
    }
}
