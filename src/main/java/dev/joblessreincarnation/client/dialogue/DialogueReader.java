package dev.joblessreincarnation.client.dialogue;

import java.util.HashSet;
import java.util.Set;

/** Reading time and physical key edges for the open screen. Held keys survive a page or server turn change. */
final class DialogueReader {
    private final Set<Integer> heldKeys = new HashSet<>();
    private int length;
    private long milliGlyphs, readingMillis;
    private boolean fullyDrawn;

    void page(int glyphs, int revealed) {
        length = glyphs;
        milliGlyphs = 1000L * Math.clamp(revealed, 0, glyphs);
        readingMillis = 0;
        fullyDrawn = false;
    }

    void elapse(long millis, int speed) {
        long target = 1000L * length;
        long typing = Math.min(millis, Math.ceilDiv(target - milliGlyphs, speed));
        milliGlyphs = Math.min(target, milliGlyphs + typing * speed);
        readingMillis += millis - typing;
    }

    int visible() { return (int) (milliGlyphs / 1000); }
    boolean complete() { return visible() == length; }
    void drawn() { fullyDrawn = complete(); }
    void hidden() { fullyDrawn = false; }
    boolean acceptsAdvance() { return fullyDrawn && complete(); }

    /** A reveal consumes this input. Only the next physical press may advance or answer. */
    boolean reveal() {
        if (acceptsAdvance()) return false;
        milliGlyphs = 1000L * length;
        readingMillis = 0;
        return true;
    }

    void restartReadingTime() { readingMillis = 0; }
    boolean readyForAuto() { return acceptsAdvance() && readingMillis >= Math.clamp(900L + length * 45L, 1400, 5000); }
    boolean press(int key) { return heldKeys.add(key); }
    void release(int key) { heldKeys.remove(key); }
}
