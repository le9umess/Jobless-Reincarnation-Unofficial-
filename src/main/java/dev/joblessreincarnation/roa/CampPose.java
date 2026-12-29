package dev.joblessreincarnation.roa;

/** Stable synchronized pose IDs. Only the camp director changes them on the server. */
public enum CampPose {
    STAND, SITTING, RISING, ASLEEP, WAKING, WALK;

    public static final int BLEND_TICKS = 24;
    private static final CampPose[] ALL = values();

    static CampPose from(byte value) { return value >= 0 && value < ALL.length ? ALL[value] : STAND; }
    boolean fixed() { return this != STAND && this != WALK; }
    boolean transitioning() { return this == RISING || this == WAKING; }
}
