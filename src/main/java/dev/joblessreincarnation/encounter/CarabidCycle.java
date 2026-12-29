package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.encounter.SpiralCarabidEntity.Motion;

/** Only quiet simulated ticks count. Never infer work from a difference in world time. */
final class CarabidCycle {
    static final int INTERVAL = 12000, RETRY = 200, MOLT = 32, SHED = 24, HURT = 6;
    interface Site {
        boolean leave();
        boolean step();
        boolean canShed();
        boolean shed();
    }

    private Motion motion = Motion.IDLE;
    private long start, last = Long.MIN_VALUE;
    private int quiet;
    private int remaining;
    private boolean startled;

    CarabidCycle(int first) { restore(first); }
    int remaining() { return remaining; }
    Motion motion() { return motion; }
    long start() { return start; }

    void restore(int ticks) {
        remaining = ticks > 0 && ticks <= INTERVAL ? ticks : INTERVAL;
        last = Long.MIN_VALUE;
        quiet = 0;
        startled = false;
        change(Motion.IDLE, 0);
    }

    private void change(Motion next, long now) {
        motion = next;
        start = now;
    }

    void hurt(long now) {
        if (motion == Motion.DEATH) return;
        quiet = 60;
        change(Motion.HURT, now);
    }

    void die(long now) {
        if (motion != Motion.DEATH) change(Motion.DEATH, now);
    }

    void tick(long now, boolean active, boolean alarm, Site site) {
        if (motion == Motion.DEATH || last == now) return;
        boolean gap = last != Long.MIN_VALUE && (now < last || now != last + 1);
        last = now;
        if (!active || gap) {
            if (motion != Motion.IDLE) change(Motion.IDLE, now);
            startled = false;
            return;
        }
        long age = now - start;
        boolean struck = motion == Motion.HURT;
        if (struck && age < HURT) return;
        if (motion == Motion.SCURRY) {
            if (!site.step()) change(Motion.IDLE, now);
            return;
        }
        if (struck || alarm) {
            boolean flee = struck || (!startled && quiet == 0);
            startled = true;
            quiet = 60;
            if (flee && site.leave()) change(Motion.SCURRY, now);
            else if (motion != Motion.IDLE) change(Motion.IDLE, now);
            return;
        }
        startled = false;
        if (quiet > 0) { quiet--; return; }
        if (motion == Motion.MOLT) {
            if (age == SHED) {
                // Reserve the whole interval first, even if a spawn listener saves this entity.
                remaining = INTERVAL;
                if (!site.canShed() || !site.shed()) {
                    remaining = RETRY;
                    change(Motion.IDLE, now);
                }
            } else if (age >= MOLT) change(Motion.IDLE, now);
            return;
        }
        if (--remaining > 0) return;
        // Any interruption, unload or save before T24 retains a retry delay, never a pending drop.
        remaining = RETRY;
        if (site.canShed()) change(Motion.MOLT, now);
    }
}
