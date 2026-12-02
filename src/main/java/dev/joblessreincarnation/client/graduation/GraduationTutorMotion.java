package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.npc.RoxyTutorEntity;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;

/**
 * Shared clock for the two renderers. All times come from the scene or the teacher's actual stride.
 */
public final class GraduationTutorMotion {
    public enum Clip {
        TETHER,
        CHANT,
        PANIC_RUN,
        HEAL
    }

    public record Sample(Clip clip, float seconds, float weight) {}

    private static final float TETHER_SECONDS = 76f / 60f;
    private static final float PANIC_SECONDS = 40f / 60f;
    private static final float PANIC_SPEED = .948f;
    public static @Nullable Sample sample(Entity entity, float partial) {
        return entity instanceof RoxyTutorEntity tutor ? GraduationSceneClient.tutorSample(tutor, partial) : null;
    }

    /** Only a viewer who witnessed the outgoing action gets its last weighted pose. */
    record Exit(Sample from, int startTick, int duration) {
        @Nullable Sample at(int tick, float partial) {
            float age = tick - startTick + partial;
            if (age < 0 || age >= duration) return null;
            if (from.clip() == Clip.HEAL) {
                var rising = timing(Phase.RETURNING, age, 0, 0, from.seconds());
                return new Sample(Clip.HEAL, rising.seconds(), from.weight() * rising.weight());
            }
            // Hold the interrupted pose as it loses weight. Never finish tying a cancelled knot.
            return new Sample(from.clip(), from.seconds(), from.weight() * (1f - ease(age / duration)));
        }
    }

    static @Nullable Exit exitFrom(GraduationScenePayload previous, GraduationScenePayload next,
                                   long gameTime, int clientTick) {
        if (next.phase() != Phase.RETURNING && next.phase() != Phase.END) return null;
        var from = timing(previous.phase(), GraduationPlayback.age(previous, gameTime, 0), 0, 0, -1);
        if (from == null || from.weight() <= 0) return null;
        int duration = from.clip() == Clip.HEAL ? 7 : 6;
        long alreadyElapsed = next.sentAt() - next.phaseStart();
        return alreadyElapsed >= duration ? null : new Exit(from, clientTick - (int) alreadyElapsed, duration);
    }

    static @Nullable Sample timing(
            Phase phase, float age, float walkSpeed, float walkPosition, float healExit) {
        age = Math.max(0, age);
        switch (phase) {
            case TETHERED -> {
                float seconds = age / 20f;
                if (seconds >= TETHER_SECONDS) return null;
                // The grip starts and ends in idle. Blend the live gaze back at the same edges.
                float weight = ease(age / 3f) * ease((TETHER_SECONDS * 20f - age) / 3f);
                return new Sample(Clip.TETHER, seconds, weight);
            }
            case CHANT, RAIN -> {
                float clock = phase == Phase.RAIN ? age + GraduationScenePayload.CHANT_TICKS : age;
                return new Sample(Clip.CHANT, (clock / 20f) % 5f, ease(clock / 8f));
            }
            case RESCUE -> {
                // Lower the raised staff after the strike. When the teacher stops beside the horse,
                // the normal idle can take over without running on the spot.
                if (age < 6f)
                    return new Sample(
                            Clip.CHANT,
                            ((GraduationScenePayload.CHANT_TICKS
                                                    + GraduationScenePayload.RAIN_TICKS
                                                    + age)
                                            / 20f)
                                    % 5f,
                            1f - ease(age / 6f));
                if (walkSpeed <= .006f) return null;
                // Vanilla walkAnimation accumulates the smoothed horizontal distance times four.
                // Dividing by the authored stride speed converts distance back into clip seconds.
                float seconds = (walkPosition / (4f * PANIC_SPEED)) % PANIC_SECONDS;
                return new Sample(
                        Clip.PANIC_RUN,
                        seconds,
                        ease((age - 6f) / 3f) * ease(walkSpeed * 5f / PANIC_SPEED));
            }
            case HEALING -> {
                return new Sample(Clip.HEAL, (age / 20f) % 2f, ease(age / 7f));
            }
            case RETURNING -> {
                if (healExit >= 0 && age < 7f)
                    return new Sample(Clip.HEAL, (healExit + age / 20f) % 2f, 1f - ease(age / 7f));
            }
            default -> {}
        }
        return null;
    }

    private static float ease(float fraction) {
        float t = Mth.clamp(fraction, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private GraduationTutorMotion() {}
}
