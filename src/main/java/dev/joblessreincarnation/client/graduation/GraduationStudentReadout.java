package dev.joblessreincarnation.client.graduation;

/**
 * The examinee's chant and channelling readout, worked out from the private snapshot. Plain arithmetic with
 * no client classes; the server alone decides what is paid for and when the exam is passed.
 */
final class GraduationStudentReadout {
    static final int VERSES = 3;
    /** Each verse is complete for its last half second, like the demonstration's. */
    private static final int VERSE_HOLD = 10;
    /** The server reports the infused ticks about once a second; the readout never runs further ahead. */
    static final int REPORT_TICKS = 20;
    /** "Keep holding" appears with the last verse and stays for the cloud's first three seconds. */
    static final int REMINDER_TICKS = 60;
    private static final int REMINDER_FADE_OUT = 10;
    private static final int BLINK_TICKS = 10;

    static int verse(int age, int chantTicks) {
        return Math.clamp(age / (chantTicks / VERSES), 0, VERSES - 1);
    }

    /** The visible part of the verse at this age, growing over the verse and whole before it changes. */
    static String reveal(String line, int age, int chantTicks) {
        int verseTicks = chantTicks / VERSES, growTicks = verseTicks - VERSE_HOLD;
        int count = line.codePointCount(0, line.length());
        int within = age % verseTicks;
        if (age >= chantTicks || count <= 1 || within >= growTicks - 1) return line;
        int visible = 1 + Math.max(0, within) * (count - 1) / (growTicks - 1);
        return line.substring(0, line.offsetByCodePoints(0, visible));
    }

    /** Counts down to one and stays there: until the server forms the cloud it is still being chanted. */
    static int chantSeconds(int age, int chantTicks) {
        return secondsLeft(chantTicks - Math.min(age, chantTicks - 1));
    }

    static int secondsLeft(long ticks) {
        return ticks <= 0 ? 0 : (int) Math.ceilDiv(ticks, 20L);
    }

    /**
     * Smooths the infused count between reports: at most one report ahead, and never to the goal, which only
     * the server can declare reached.
     */
    static float infused(int reported, float sinceReport, int goal) {
        return Math.min(goal - 1, reported + Math.clamp(sinceReport, 0, REPORT_TICKS));
    }

    /** The keep-holding reminder appears with the last verse. */
    static float chantReminder(float age, int chantTicks) {
        return age >= chantTicks - chantTicks / VERSES ? 1 : 0;
    }

    /** The reminder lingers over the first seconds of channelling and fades out in the last half second. */
    static float channelReminder(float infused) {
        return Math.clamp((REMINDER_TICKS - infused) / REMINDER_FADE_OUT, 0, 1);
    }

    /** Two beats a second while the let-go cloud runs out, starting with a bright one at the release. */
    static boolean graceBright(long sinceRelease) {
        return Math.floorMod(sinceRelease, BLINK_TICKS) < BLINK_TICKS / 2;
    }

    private GraduationStudentReadout() {}
}
