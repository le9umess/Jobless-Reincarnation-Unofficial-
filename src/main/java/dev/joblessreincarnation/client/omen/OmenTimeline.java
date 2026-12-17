package dev.joblessreincarnation.client.omen;

import dev.joblessreincarnation.network.TurningPointOmenPayload;

/** Client ticks, independent of render frequency, weather and world time. */
final class OmenTimeline {
    static final int IN = 45, OUT = 50;
    private int age, rise, peak, fade;
    private float floor, ceiling;

    int age() { return age; }
    boolean active() { return age < fade + OUT; }

    OmenTimeline() { clear(); }

    void clear() {
        age = rise = peak = 0;
        fade = -OUT;
        floor = ceiling = 0;
    }

    void accept(TurningPointOmenPayload cue) {
        if (!cue.active()) {
            if (!active() || age >= fade) return;
            ceiling = intensity(0);
            fade = age;
            if (ceiling == 0) clear();
            return;
        }
        if (!active()) {
            clear();
            peak = IN;
        } else if (age >= fade) {
            // Sample the old fade before changing the hold. Keep the texture clock running.
            floor = intensity(0);
            rise = age;
            peak = age + Math.max(1, Math.round((1 - floor) * IN));
        }
        ceiling = 1;
        fade = Math.max(peak, age) + cue.holdTicks();
    }

    boolean tick() {
        if (!active()) return false;
        if (++age >= fade + OUT) {
            clear();
            return false;
        }
        return true;
    }

    float intensity(float partialTick) {
        if (!active()) return 0;
        float t = age + Math.clamp(partialTick, 0f, 1f);
        if (t >= fade) return ceiling * (1 - smooth((t - fade) / OUT));
        if (t >= peak) return 1;
        return floor + (1 - floor) * smooth((t - rise) / (peak - rise));
    }

    private static float smooth(float t) {
        return t * t * (3 - 2 * t);
    }
}
