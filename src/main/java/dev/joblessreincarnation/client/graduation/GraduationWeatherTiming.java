package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;
import net.minecraft.util.Mth;

/** The visible cloud grows through the chant; overhead rain arrives after the distant curtain. */
final class GraduationWeatherTiming {
    static float chantFraction(float stormTicks) {
        return Mth.clamp(stormTicks / GraduationScenePayload.CHANT_TICKS, 0f, 1f);
    }

    static float crownRise(float chantFraction) {
        return smooth((chantFraction - .52f) / .47f);
    }

    static float curtainStrength(float rainAge) {
        float lead = .05f * GraduationScenePayload.CHANT_TICKS;
        return smooth((rainAge + lead) / (lead + .34f * GraduationScenePayload.RAIN_TICKS));
    }

    static float localRainStrength(float rainAge) {
        return smooth((rainAge - 20f) / (.44f * GraduationScenePayload.RAIN_TICKS));
    }

    private static float smooth(float value) {
        float t = Mth.clamp(value, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private GraduationWeatherTiming() {}
}
