package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.music.MusicRegion;
import java.util.concurrent.ThreadLocalRandom;

/** Tick on the local MusicManager clock. Pausing single player also freezes the dwell and rest timers. */
final class MusicSchedule {
    enum Cue {
        VANILLA(""), REST(""), SILENCE(""), BATTLE("battle"),
        BUENA("buena_village"), ROA("roa_city"), DEMON("demon_continent"), DUEL("sparring_duel");

        final String path;
        Cue(String path) { this.path = path; }

        boolean isTrack() { return !path.isEmpty(); }
        int fadeIn() { return this == DUEL || this == BATTLE ? 10 : 40; }
        int fadeOutTo(Cue next) {
            return next == BATTLE ? 8 : this == DUEL || this == BATTLE ? 12 : next == DUEL ? 8 : 30;
        }

        static Cue area(MusicRegion region) {
            return switch (region) {
                case BUENA -> BUENA;
                case ROA -> ROA;
                case DEMON -> DEMON;
                case NONE -> VANILLA;
            };
        }
    }

    /** A reserved silence still owns the selector. A rest leaves an existing vanilla song alone. */
    record Plan(Cue cue, boolean prepareBattle, float gain, int fadeTicks) {
        boolean exclusive() { return cue == Cue.SILENCE || cue == Cue.BATTLE; }
    }

    private static final Plan SILENT = new Plan(Cue.SILENCE, false, 0, 4);
    private static final int AMBUSH = 16, CLASH = 46, YIELD = 395, QUIET = 445;
    private static final int COMMENTARY = 120, KNOCKOUT = 8;

    Plan step(MusicRegion region, boolean practice, boolean battle, SceneMusic scene) {
        if (scene.mode() == SceneMusic.Mode.SILENCE || scene.mode() == SceneMusic.Mode.SKIP) {
            // In particular, never carry Roa across the curtain into the demon continent.
            suspend();
            return SILENT;
        }
        // Only server-confirmed fights own an aftermath. The scripted outdoor duel has its own clock.
        boolean active = battle && (scene.mode() == SceneMusic.Mode.NORMAL || scene.mode() == SceneMusic.Mode.PRELOAD);
        boolean knockout = scene.mode() == SceneMusic.Mode.BLACKOUT;
        if (fighting && !active || knockout && !blackedOut) {
            int tail = knockout ? KNOCKOUT : Cue.BATTLE.fadeOutTo(Cue.REST);
            commentaryUntil = clock + 1 + tail + COMMENTARY;
        }
        fighting = active;
        blackedOut = knockout;
        Cue areaCue = step(region, practice && !active);
        return switch (scene.mode()) {
            case OMEN -> new Plan(Cue.SILENCE, false, 0, 30);
            case PREPARE -> new Plan(Cue.SILENCE, true, 0, 40);
            case OUTSIDE -> ambush(scene.age());
            case BLACKOUT -> new Plan(Cue.SILENCE, false, 0, KNOCKOUT);
            case NORMAL, PRELOAD -> battle ? new Plan(Cue.BATTLE, true, 1, 8)
                    : new Plan(areaCue, scene.mode() == SceneMusic.Mode.PRELOAD, 1, 0);
            case SKIP, SILENCE -> SILENT;
        };
    }

    private static Plan ambush(int age) {
        if (age < AMBUSH) return new Plan(Cue.SILENCE, true, 0, Math.min(12, AMBUSH - age));
        if (age >= QUIET) return new Plan(Cue.SILENCE, false, 0, 1);
        // Absolute time, including late syncs. Keep a distinct attack on the first beat.
        float gain = age < CLASH ? .25F + .75F * (age - AMBUSH) / (CLASH - AMBUSH)
                : age <= YIELD ? 1F : (float) (QUIET - age) / (QUIET - YIELD);
        return new Plan(Cue.BATTLE, true, gain, 1);
    }

    private final long[] resumeAt = new long[Cue.values().length];
    private long clock;
    private long commentaryUntil;
    private boolean sparring, fighting, blackedOut;
    private Cue area = Cue.VANILLA;
    private Cue candidate = Cue.VANILLA;
    private int dwell;

    Cue step(MusicRegion region, boolean practice) {
        ++clock;
        Cue observed = Cue.area(region);
        if (candidate != observed) {
            candidate = observed;
            dwell = 0;
        }
        if (area != candidate && ++dwell >= (candidate == Cue.VANILLA ? 80 : 40)) area = candidate;

        if (sparring && !practice) commentaryUntil = clock + Cue.DUEL.fadeOutTo(Cue.REST) + COMMENTARY;
        sparring = practice;
        if (practice) return Cue.DUEL;
        if (clock < commentaryUntil || clock < resumeAt[area.ordinal()]) return Cue.REST;
        return area;
    }

    /** After an owned blackout, don't let zero vanilla delay start a song during area dwell. */
    boolean settling() { return area == Cue.VANILLA && candidate != Cue.VANILLA; }

    /** Stop carrying an old destination through disabled audio, discs or a different music selector. */
    void suspend() {
        ++clock;
        candidate = area = Cue.VANILLA;
        dwell = 0;
        sparring = fighting = blackedOut = false;
        commentaryUntil = 0;
    }

    void completed(Cue track) {
        if (track.isTrack() && track != Cue.DUEL && track != Cue.BATTLE) {
            int low = track == Cue.DEMON ? 75 : 45;
            resumeAt[track.ordinal()] = clock + ThreadLocalRandom.current().nextInt(low * 20, (low + 45) * 20 + 1);
        }
    }
}
