package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;

/** Nearby observers read the same verse on the demonstration's authoritative clock. */
final class GraduationChant {
    private static final int DURATION = GraduationScenePayload.CHANT_TICKS;
    private static final int VERSE_TICKS = GraduationScenePayload.VERSE_TICKS;
    // Keep each complete line on screen for the last half-second of its verse.
    private static final int REVEAL_TICKS = VERSE_TICKS - 10;

    static int verse(int age) {
        return age < 0 || age >= DURATION ? -1 : age / VERSE_TICKS;
    }

    static int secondsLeft(int age) {
        // Leave one fully filled frame at zero before the rain takes over.
        return age >= DURATION - 1 ? 0 : Math.ceilDiv(DURATION - age, 20);
    }

    static String reveal(String line, int age) {
        int count = line.codePointCount(0, line.length());
        int withinVerse = age % VERSE_TICKS;
        if (count <= 1 || withinVerse >= REVEAL_TICKS - 1) return line;
        int visible = 1 + withinVerse * (count - 1) / (REVEAL_TICKS - 1);
        return line.substring(0, line.offsetByCodePoints(0, visible));
    }

    private GraduationChant() {}
}
