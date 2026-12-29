package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;

/** The local presentation clock is authoritative for cuts, including a hidden or skipped view. */
public record SceneMusic(Mode mode, int age) {
    public enum Mode { NORMAL, PRELOAD, OMEN, PREPARE, OUTSIDE, SKIP, SILENCE, BLACKOUT }
    public static final SceneMusic NORMAL = new SceneMusic(Mode.NORMAL, 0);
    public static final SceneMusic PRELOAD = new SceneMusic(Mode.PRELOAD, 0);
    public static final SceneMusic BLACKOUT = new SceneMusic(Mode.BLACKOUT, 0);
    public static final int WAKE_FADE_TICKS = 15;

    public static SceneMusic of(Stage stage, int age, boolean skipped, boolean revealed,
                                boolean omen, boolean preparing) {
        if (skipped && (stage == Stage.OUTSIDE || stage == Stage.DREAM)) return new SceneMusic(Mode.SKIP, age);
        return switch (stage) {
            case OUTSIDE -> new SceneMusic(Mode.OUTSIDE, age);
            case DREAM, CROSSING -> new SceneMusic(Mode.SILENCE, age);
            case WAKE -> revealed && age >= WAKE_FADE_TICKS ? NORMAL : new SceneMusic(Mode.SILENCE, age);
            case CLEAR -> preparing ? new SceneMusic(Mode.PREPARE, 0)
                    : omen ? new SceneMusic(Mode.OMEN, 0) : NORMAL;
        };
    }

    public static boolean prepare(TurningPointCountdownPayload.Stage stage, int remaining) {
        return switch (stage) {
            case COUNTDOWN -> remaining > 0 && remaining <= 60;
            case WAITING, GATHERING -> true;
            case CLEAR -> false;
        };
    }
}
