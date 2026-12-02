package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.StudentField.CloudForm;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * The examinee's cloud as everyone sees it. It forms during the six-second chant, rains within a few seconds
 * of forming, turns pale, thin and slow while let go, and fades when it ends. A clever pass swells it into a
 * supercell; after any pass it unwinds, breaks into holes and lets the sun through. The snapshot picks the
 * form; the client only eases between them, keyed by session and chant so the near and distant views agree.
 */
final class GraduationStudentStorm {
    /**
     * What the nearby scene and the distant sky both say about the cloud. clever is known only nearby, once the
     * combination has passed the exam; far viewers learn of the supercell from its own form.
     */
    record Source(UUID session, CloudForm form, long chantStart, long phaseStart, long formedAt, long sentAt,
            boolean clever) {}

    /**
     * One moment of the cloud. chant is formation progress and spin the mature mesh clock; cloud is opacity,
     * rain the strength of the streaks and their sound, density the share of streaks drawn and curtain the far
     * rain shaft. rainClock moves the textures; ending falls to zero as it dies; flash is -1 between flashes.
     * swell grows to 1 as a supercell; tighten winds the spiral and loosen unwinds it; holes is the clearing
     * threshold; sunbeam and sunbeams fade in the first and the later shafts; superAge counts the supercell's
     * ticks and is -1 otherwise.
     */
    record Look(float chant, float spin, float cloud, float rain, float density, float curtain,
            float rainClock, float ending, float flash, int flashIndex,
            float swell, float tighten, float loosen, float holes, float sunbeam, float sunbeams, float superAge) {
        /** A supercell is about 1.3 times as wide and 1.6 times as thick as the ordinary cloud. */
        float width() {
            return 1 + SWOLLEN_WIDER * swell;
        }

        float thickness() {
            return 1 + SWOLLEN_TALLER * swell;
        }
    }

    static final int CHANT = GraduationStudentPayload.CHANT_TICKS;
    static final int EASE_TICKS = 30, CLEARING_TICKS = 200, DISSIPATE_TICKS = 20, SWELL_TICKS = 30;
    /** How much of each quality is left while let go. */
    private static final float GRACE_CLOUD = 0.65f, GRACE_RAIN = 0.55f, GRACE_DENSITY = 0.45f, GRACE_SPIN = 0.35f;
    private static final float SWOLLEN_WIDER = .3f, SWOLLEN_TALLER = .6f, SWOLLEN_WINDING = .9f, SWOLLEN_SPIN = 4;
    private static final int FIRST_FLASH = 70, FLASH_PERIOD = 140, FLASH_LENGTH = 15;
    /** Snapshots arrive at least every five ticks; older ones no longer describe a cloud on screen. */
    private static final int FRESH_TICKS = 10, REWIND_TICKS = 40;

    private @Nullable Source last;
    private @Nullable Source cancelled;
    private long tick;
    private float weaken, spin;
    /** This cloud has been a supercell, so it stays swollen while it clears. */
    private boolean swollen;

    /** Brings the eased values up to this world tick. A cloud seen for the first time is assumed steady. */
    void advance(Source source, long gameTime) {
        long now = Math.max(gameTime, source.sentAt());
        if (!source.equals(cancelled)) cancelled = null;
        if (last == null || !last.session().equals(source.session()) || last.chantStart() != source.chantStart()
                || tick - now > REWIND_TICKS) {
            weaken = source.form() == CloudForm.GRACE
                    ? Math.clamp((now - source.phaseStart()) / (float) EASE_TICKS, 0, 1) : 0;
            spin = source.formedAt() >= 0 ? Math.max(0, now - source.formedAt()) : 0;
            swollen = isSupercell(source);
            tick = now;
        } else {
            swollen |= isSupercell(source);
            if (now > tick) {
                // A time correction can step the client clock back a little; the cloud then just waits.
                long passed = now - tick;
                weaken = approach(weaken, weakenTarget(source.form(), weaken), passed / (float) EASE_TICKS);
                // The mesh turns only once formed.
                if (source.formedAt() >= 0)
                    spin += Math.max(0, now - Math.max(tick, source.formedAt()))
                            * spinSpeed(source, weaken, swollen, now);
                tick = now;
            }
        }
        last = source;
    }

    private static boolean isSupercell(Source source) {
        return source.form() == CloudForm.SUPERCELL || source.clever();
    }

    Look look(Source source, long gameTime, float partial) {
        advance(source, gameTime);
        long now = Math.max(gameTime, source.sentAt());
        boolean formed = source.formedAt() >= 0;
        // A chant that ended unformed stays as far along as it had got while it fades.
        long clock = formed || source.form() == CloudForm.CHANTING ? now : source.phaseStart();
        float moving = formed || source.form() == CloudForm.CHANTING ? partial : 0;
        float chant = formed ? 1 : Math.clamp((clock - source.chantStart() + moving) / CHANT, 0, 1);
        float sinceFormed = clock - (formed ? source.formedAt() : source.chantStart() + CHANT) + moving;
        float eased = approach(weaken, weakenTarget(source.form(), weaken), partial / EASE_TICKS);

        float cloud = mix(eased, 1, GRACE_CLOUD);
        // The curtain shows just before the cloud is complete; rain reaches full strength four seconds after.
        float curtain = smooth((sinceFormed + 10) / 70) * mix(eased, 1, GRACE_RAIN);
        float rain = smooth((sinceFormed - 10) / 70) * mix(eased, 1, GRACE_RAIN);
        float density = mix(eased, 1, GRACE_DENSITY);
        float ending = 1;
        float sinceStop = Math.max(0, now - source.phaseStart() + partial);
        float swell = source.form() == CloudForm.SUPERCELL ? smooth(sinceStop / SWELL_TICKS) : swollen ? 1 : 0;
        float tighten = SWOLLEN_WINDING * swell, loosen = 0, holes = 0, sunbeam = 0, sunbeams = 0;
        if (source.form() == CloudForm.CLEARING) {
            // After the pass the spiral unwinds and the rain thins and stops; holes open, the sun comes through,
            // and the last patches fade with the shafts.
            float progress = Math.min(1, sinceStop / CLEARING_TICKS);
            ending = 1 - smooth(progress / 0.45f);
            density *= mix(1 - ending, 1, 0.4f);
            cloud *= (1 - .12f * smooth(progress / .8f)) * (1 - smooth((progress - .8f) / .2f));
            tighten *= 1 - smooth(progress / .5f);
            loosen = smooth(progress / .7f);
            holes = GraduationCloudDissolve.threshold(progress);
            float last = 1 - smooth((progress - .85f) / .15f);
            sunbeam = smooth((progress - .40f) / .08f) * last;
            sunbeams = smooth((progress - .60f) / .10f) * last;
        } else if (source.form() == CloudForm.DISSIPATING) {
            float fade = 1 - smooth(sinceStop / DISSIPATE_TICKS);
            ending = fade * fade;
            cloud *= fade;
        }
        rain *= ending;
        curtain *= ending;

        float flash = -1;
        int flashIndex = 0;
        if (source.form() == CloudForm.FEEDING && eased < 0.5f && sinceFormed >= FIRST_FLASH) {
            float cycle = sinceFormed - FIRST_FLASH;
            flashIndex = (int) (cycle / FLASH_PERIOD);
            if (cycle - flashIndex * FLASH_PERIOD < FLASH_LENGTH) flash = cycle - flashIndex * FLASH_PERIOD;
        }
        float turning = spin + (formed ? partial * spinSpeed(source, eased, swollen, now) : 0);
        return new Look(chant, turning, cloud, rain, density, curtain, Math.max(0, sinceFormed + 10),
                ending, flash, flashIndex, swell, tighten, loosen, holes, sunbeam, sunbeams,
                source.form() == CloudForm.SUPERCELL ? sinceStop : -1);
    }

    /**
     * A chant let go before the cloud formed leaves no fading cloud in the snapshot, so the wisps that were on
     * screen get the same short fade here.
     */
    @Nullable Source cancelledChant(UUID session, long gameTime) {
        if (cancelled == null) {
            if (last == null || last.form() != CloudForm.CHANTING || !last.session().equals(session)
                    || gameTime - tick > FRESH_TICKS) return null;
            cancelled = new Source(session, CloudForm.DISSIPATING, last.chantStart(), gameTime, -1, gameTime, false);
        }
        return cancelled.session().equals(session) && gameTime - cancelled.phaseStart() < DISSIPATE_TICKS
                ? cancelled : null;
    }

    private static float weakenTarget(CloudForm form, float now) {
        return form == CloudForm.GRACE ? 1 : form == CloudForm.DISSIPATING ? now : 0;
    }

    private static float spinSpeed(Source source, float weaken, boolean swollen, long now) {
        float speed = mix(weaken, 1, GRACE_SPIN);
        float since = now - source.phaseStart();
        if (source.form() == CloudForm.SUPERCELL) speed *= mix(smooth(since / 10f), 1, SWOLLEN_SPIN);
        if (source.form() == CloudForm.CLEARING) {
            speed *= mix(smooth(since / CLEARING_TICKS), 1, 0.4f);
            if (swollen) speed *= mix(smooth(since / 60f), SWOLLEN_SPIN, 1);
        }
        return speed;
    }

    private static float approach(float value, float target, float step) {
        return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
    }

    private static float mix(float t, float from, float to) {
        return from + (to - from) * t;
    }

    private static float smooth(float value) {
        float t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
