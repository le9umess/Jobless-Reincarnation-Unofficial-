package dev.joblessreincarnation.client.storm;

import dev.joblessreincarnation.client.graduation.FieldStormSky;
import dev.joblessreincarnation.network.FieldStormPayload;

/**
 * What a field storm looks like at an age in ticks from the moment it was cast, following the server's phases: it
 * gathers while forming, rains, then opens holes and fades while clearing. Purely a function of age, so every viewer
 * sees the same storm, and one arriving late sees it where it is.
 */
final class FieldStormTimeline {
    private static final int FORMING = FieldStormPayload.FORMING_TICKS, RAIN = FieldStormPayload.RAIN_TICKS,
            CLEARING = FieldStormPayload.CLEARING_TICKS;
    /** Quiet flashes inside the cloud, in ticks of rain; the server's strikes come at 20, 80 and 140. */
    private static final int[] FLICKERS = {50, 110};
    private static final float FLICKER_LASTS = 14;

    /** fade is 1 while the storm is shown, falling to 0 after the server stops reporting it early. */
    static FieldStormSky.Look at(float age, float fade, long seed) {
        float formation = Math.clamp(age / FORMING, 0, 1);
        float mature = Math.max(0, age - FORMING);
        float clearing = Math.clamp((age - FORMING - RAIN) / CLEARING, 0, 1);
        float opacity = (1 - .12f * smooth(clearing / .8f)) * (1 - smooth((clearing - .65f) / .35f)) * fade;
        float curtain = smooth((age - (FORMING - 10)) / 24) * (1 - smooth((age - (FORMING + RAIN - 4)) / 28)) * fade;
        float rain = smooth((age - (FORMING - 4)) / 26) * (1 - smooth((age - (FORMING + RAIN - 2)) / 24)) * fade;
        float flickerAge = -1;
        int flicker = 0;
        for (int i = 0; i < FLICKERS.length; i++) {
            float since = age - FORMING - FLICKERS[i] - (int) (seed >>> 4 * i & 7);
            if (since >= 0 && since < FLICKER_LASTS) {
                flickerAge = since;
                flicker = i + 1;
            }
        }
        return new FieldStormSky.Look(formation, mature * 2.2f, opacity, curtain, rain, age,
                .35f * smooth(mature / 60), smooth(clearing / .7f), clearing, flickerAge, flicker);
    }

    private static float smooth(float value) {
        float t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private FieldStormTimeline() {}
}
