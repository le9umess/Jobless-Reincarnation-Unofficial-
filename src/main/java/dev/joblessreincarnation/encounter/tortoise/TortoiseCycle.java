package dev.joblessreincarnation.encounter.tortoise;

/** One server-side clock per tortoise. Hit testing is read-only until the parent accepts damage. */
public final class TortoiseCycle {
    public static final double KNOCKBACK_RESISTANCE = 1.0;
    public static final int RETRACT_TICKS = 10, CLOSED_TICKS = 100, PEEK_TICKS = 40, QUIET_TICKS = 200;
    public static final int EXPOSE_AT = 11;
    private static final int PEEK_AT = RETRACT_TICKS + CLOSED_TICKS;
    private static final int PERIOD = PEEK_AT + PEEK_TICKS;

    public enum Motion {
        ROAM, RETRACT, CLOSED, PEEK, LEAVE;

        boolean headExposed(long age) {
            return this == ROAM || this == LEAVE || this == PEEK && peekExposed(age);
        }
    }

    private Motion motion = Motion.ROAM;
    private long start;
    private long cycleStart;
    private long lastHurt;
    private long lastTick = Long.MIN_VALUE;

    public static float maxHealth(boolean adult) { return adult ? 80F : 40F; }
    public Motion motion() { return motion; }
    public long start() { return start; }
    public static boolean peekExposed(long age) { return age >= EXPOSE_AT && age < PEEK_TICKS; }
    public boolean headExposed() { return motion.headExposed(lastTick - start); }

    // Persist only the two time anchors. The current phase follows from the server clock.
    long defenceStart() { return cycleStart; }
    long lastDamageTick() { return lastHurt; }

    static TortoiseCycle restore(long now, long began, long hit) {
        var cycle = new TortoiseCycle();
        if (began >= 0 && began <= hit && hit <= now) {
            cycle.cycleStart = began;
            cycle.lastHurt = hit;
            cycle.motion = Motion.RETRACT;
            cycle.tick(now);
        }
        return cycle;
    }

    /** Advance before resolving a hit. Only the transition to LEAVE asks the host to start a path. */
    public boolean tick(long now) {
        if (now <= lastTick) return false;
        lastTick = now;
        if (motion == Motion.ROAM || motion == Motion.LEAVE) return false;
        if (now - lastHurt >= QUIET_TICKS) {
            motion = Motion.LEAVE;
            start = now;
            return true;
        }

        // A hit cannot restart a phase. Resolve skipped ticks directly without replaying earlier poses.
        int age = (int) ((now - cycleStart) % PERIOD);
        if (age < RETRACT_TICKS) {
            motion = Motion.RETRACT;
            start = now - age;
        } else if (age < PEEK_AT) {
            motion = Motion.CLOSED;
            start = now - (age - RETRACT_TICKS);
        } else {
            motion = Motion.PEEK;
            start = now - (age - PEEK_AT);
        }
        return false;
    }

    /** Called only after an accepted, damaging hit on a surviving parent. */
    public void hurt(long now) {
        if (now < lastTick) return;
        tick(now);
        lastHurt = now;
        if (motion == Motion.ROAM || motion == Motion.LEAVE) {
            cycleStart = start = now;
            motion = Motion.RETRACT;
        }
    }

    /** A stale path callback cannot interrupt another defence. */
    public void finishLeave(long now) {
        if (motion != Motion.LEAVE || now < lastTick) return;
        lastTick = start = now;
        motion = Motion.ROAM;
    }

    /**
     * dx and dz point from the parent's centre to the damage source, or NaN when absent.
     * Lightning and explosions use bodyOnly: ignore their duplicate part callback.
     * Zero rejects the hit. The caller passes the original source to the parent's usual damage path.
     */
    public float damage(float amount, boolean headHit, boolean bodyOnly, float bodyYaw, double dx, double dz) {
        if (!(amount > 0F) || !Float.isFinite(amount)) return 0F;
        if (headHit && (bodyOnly || !headExposed())) return 0F;
        if (headExposed() && Double.isFinite(dx) && Double.isFinite(dz)
                && (headHit || inFront(bodyYaw, dx, dz))) return amount;
        return amount * .25F;
    }

    private static boolean inFront(float yaw, double dx, double dz) {
        if (!Float.isFinite(yaw) || (dx == 0 && dz == 0)) return false;
        // Minecraft yaw zero faces +Z. Compare the horizontal angle, including the two boundary rays.
        double angle = Math.toRadians(yaw % 360F);
        double distance = Math.hypot(dx, dz);
        return Double.isFinite(distance)
                && dz * Math.cos(angle) - dx * Math.sin(angle) >= (.5 - 1.0E-12) * distance;
    }
}
