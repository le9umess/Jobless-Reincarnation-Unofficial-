package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/** Absolute beats shared by the server clock, localized HUD, pose tracks and curtain. End is exclusive. */
public final class TurningPointScript {
    public static final int CLICK_GUARD = 10;
    private static final String LINE = "dialogue.jobless_reincarnation.tp1.";
    private static final String SPEAKER = "speaker.jobless_reincarnation.tp1.";
    private record Beat(int start, int end, String key, @Nullable String speaker) {
        boolean current(int age) { return age >= start && age < end; }
    }

    private static final List<Beat> OUTSIDE = List.of(
            new Beat(0, 46, "line.0_1_ambush", "ghislaine"),
            new Beat(46, 89, "line.1_1_who", "ghislaine"),
            new Beat(89, 154, "line.1_2_arumanfi", "arumanfi"),
            new Beat(154, 210, "line.1_3_threat", "arumanfi"),
            new Beat(224, 280, "line.1_5_hiramune", "ghislaine"),
            new Beat(280, 339, "line.1_6_oath", "ghislaine"),
            new Beat(339, 395, "line.1_7_yield", "arumanfi"),
            new Beat(395, 457, "line.2_1_thought", null),
            new Beat(457, 490, "line.2_2_rupture", "arumanfi"),
            new Beat(514, 572, "line.2_4_shield_eris", null));
    private static final List<Beat> DREAM = List.of(
            new Beat(0, 84, "dream.3_1_hello", "hitogami"),
            new Beat(84, 164, "dream.3_2_name", "hitogami"),
            new Beat(164, 248, "dream.3_3_demon", "hitogami"),
            new Beat(248, 328, "dream.3_4_home", "hitogami"),
            new Beat(328, 420, "dream.3_5_advice", "hitogami"));

    public static int duration(Stage stage) {
        return switch (stage) {
            case OUTSIDE -> OUTSIDE.getLast().end;
            case DREAM -> DREAM.getLast().end;
            case CROSSING -> 20;
            case WAKE -> 160;
            case CLEAR -> 0;
        };
    }

    private static @Nullable Beat at(Stage stage, int age) {
        if (stage != Stage.OUTSIDE && stage != Stage.DREAM) return null;
        for (var beat : stage == Stage.OUTSIDE ? OUTSIDE : DREAM)
            if (beat.current(age)) return beat;
        return null;
    }

    public static @Nullable String lineKey(Stage stage, int age) {
        var b = at(stage, age);
        return b == null ? null : LINE + b.key;
    }

    public static @Nullable String speakerKey(Stage stage, int age) {
        var b = at(stage, age);
        return b == null || b.speaker == null ? null : SPEAKER + b.speaker;
    }

    /** Zero-based camera/pose index for the live subtitle, or -1 outside the dream. */
    public static int dreamIndex(int age) {
        for (int i = 0; i < DREAM.size(); i++) {
            if (DREAM.get(i).current(age)) return i;
        }
        return -1;
    }

    /** The start of a valid camera/pose segment. */
    public static int dreamStart(int index) {
        return DREAM.get(index).start();
    }

    public static int nextDream(int age) {
        var beat = at(Stage.DREAM, age);
        return beat == null ? (age < 0 ? 0 : duration(Stage.DREAM)) : beat.end;
    }

    public static boolean canAdvance(int age) {
        var beat = at(Stage.DREAM, age);
        return beat != null && age - beat.start >= CLICK_GUARD;
    }

    private TurningPointScript() {}
}
