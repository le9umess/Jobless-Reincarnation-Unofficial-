package dev.joblessreincarnation.client.turn;

import dev.joblessreincarnation.client.music.SceneMusic;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;

/** Pure client-tick timing. A stationary player can stop ticking while chunks are missing. */
final class TurningPointClock {
    private static final int CROSS_TICKS = TurningPointScript.duration(Stage.CROSSING);
    // A normal transfer can linger for a few frames once the curtain is opaque.
    private static final int WAIT_CAPTION = CROSS_TICKS + 20;
    private static final int LEASE = 600, READY_LIMIT = 140;
    private Stage stage = Stage.CLEAR;
    private int age, sinceCue;
    private boolean skipped, revealed;

    int age() { return age; }
    boolean revealed() { return revealed; }
    boolean skipped() { return skipped; }

    SceneMusic music() {
        // The music selector runs just before ClientTickEvent.Post, which advances and plays SFX.
        return SceneMusic.of(stage, stage == Stage.OUTSIDE ? age + 1 : age, skipped, revealed, false, false);
    }

    boolean awaitingTerrain() { return stage == Stage.WAKE && !revealed; }
    boolean busy() { return stage != Stage.CLEAR && !revealed; }
    boolean hidden() { return skipped && stage == Stage.OUTSIDE; }
    boolean crossing() { return stage == Stage.CROSSING || skipped && stage == Stage.DREAM; }
    boolean waiting() {
        return crossing() && age >= WAIT_CAPTION || awaitingTerrain() && age + sinceCue >= WAIT_CAPTION;
    }

    void sync(Stage next, int elapsed) {
        // A repeated WAKE cannot restart its watchdog or trigger a second acknowledgement.
        if (stage == next && (stage == Stage.WAKE || skipped)) return;
        // A prompt server reply after a local dream skip must not flash the dream white again.
        int prior = crossing() ? age : 0;
        age = switch (next) {
            case CROSSING -> Math.max(prior, elapsed);
            // Keep the wait caption continuous. The independent terrain deadline starts now.
            case WAKE -> Math.min(prior, WAIT_CAPTION);
            default -> elapsed;
        };
        sinceCue = 0;
        stage = next;
        skipped = false;
        revealed = false;
    }

    void skip() {
        skipped = true;
        if (stage == Stage.DREAM) age = sinceCue = 0;
    }

    boolean reveal() {
        if (!awaitingTerrain()) return false;
        revealed = true;
        age = 0;
        return true;
    }

    boolean expiredAfterTick(boolean paused) {
        if (awaitingTerrain()) return ++sinceCue >= READY_LIMIT;
        if (crossing()) {
            if (!paused) age++;
            return ++sinceCue >= LEASE;
        }
        if (!paused) age++;
        int duration = TurningPointScript.duration(stage);
        return age >= duration + (stage == Stage.WAKE ? 0 : LEASE);
    }

    float pictureAge(float partial) {
        if (awaitingTerrain()) return CROSS_TICKS - 1;
        if (stage == Stage.WAKE && age == 0) return 0;
        int duration = crossing() ? CROSS_TICKS : TurningPointScript.duration(stage);
        return Math.min(duration - 1F, age + partial);
    }
}
