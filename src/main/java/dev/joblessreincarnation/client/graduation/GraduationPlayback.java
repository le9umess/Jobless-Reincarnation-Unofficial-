package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;

import net.minecraft.util.Mth;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The last authoritative transition and its renewable viewing lease. Runs on the client main
 * thread.
 */
final class GraduationPlayback {
    enum Cue {
        IGNORED,
        NONE,
        STRIKE
    }

    private final Map<UUID, Long> retired = new HashMap<>();
    private @Nullable GraduationScenePayload last;
    private boolean visible;
    private long receivedAt;
    private boolean sawTree, treeChanged, liveStrike;
    private int strikeTick, riseTick;
    private float riseFrom;
    private @Nullable GraduationTutorMotion.Exit tutorExit;
    static final int FLASH_TICKS = 7;
    static final int ABORT_RISE_TICKS = 24;

    Cue accept(GraduationScenePayload next, long now, int clientTick) {
        retired.values().removeIf(until -> until < now);
        if (retired.containsKey(next.session())
                || now - next.sentAt() >= GraduationScenePayload.LEASE_TICKS) return Cue.IGNORED;
        if (last != null && next.sentAt() < last.sentAt()) return Cue.IGNORED;
        boolean same = last != null && next.session().equals(last.session());
        if (same
                && (next.revision() < last.revision()
                        || next.revision() == last.revision()
                                && (next.phase() != last.phase()
                                        || next.phaseStart() != last.phaseStart()
                                        || next.sentAt() <= last.sentAt()))) return Cue.IGNORED;
        var previous = current(now);
        if (next.phase() == Phase.END) {
            retired.put(next.session(), now + GraduationScenePayload.LEASE_TICKS);
            if (!same) return Cue.IGNORED;
            var exit = witnessedExit(previous, next, now, clientTick);
            last = next;
            leave();
            tutorExit = exit; // A visible actor can settle while all scene effects have already stopped.
            return Cue.NONE;
        }
        if (!same && last != null)
            retired.put(last.session(), now + GraduationScenePayload.LEASE_TICKS);
        if (!same) sawTree = treeChanged = false;
        Cue cue = Cue.NONE;
        if (previous == null || !sameActors(previous, next) || previous.phase() != next.phase()) {
            tutorExit = witnessedExit(previous, next, now, clientTick);
        }
        if (!same || previous == null || previous.phase() != next.phase()) {
            float lastTilt = same && previous != null ? horseTilt(previous, now, clientTick, 0) : 0;
            liveStrike =
                    same
                            && previous != null
                            && previous.phase() == Phase.RAIN
                            && next.phase() == Phase.RESCUE
                            && next.sentAt() - next.phaseStart() <= 5;
            if (liveStrike) {
                // The client game clock can run ahead between vanilla time packets. Show the
                // witnessed server transition once, starting with the frame in which it arrived.
                strikeTick = clientTick;
                cue = Cue.STRIKE;
            }
            riseFrom = 0;
            long returnAge = next.sentAt() - next.phaseStart();
            if (next.phase() == Phase.RETURNING
                    && next.tree() == null
                    && lastTilt > 0
                    && returnAge < ABORT_RISE_TICKS) {
                riseFrom = lastTilt;
                riseTick = clientTick - (int) returnAge;
            }
        }
        last = next;
        receivedAt = now;
        visible = true;
        return cue;
    }

    @Nullable
    GraduationScenePayload current(long now) {
        if (last == null || !visible) return null;
        if (now - last.sentAt() >= GraduationScenePayload.LEASE_TICKS
                || now - receivedAt >= GraduationScenePayload.LEASE_TICKS) leave();
        return visible ? last : null;
    }

    void leave() {
        visible = false;
        liveStrike = false;
        riseFrom = 0;
        tutorExit = null;
    }

    private static boolean sameActors(GraduationScenePayload a, GraduationScenePayload b) {
        return a.session().equals(b.session()) && a.dimension().equals(b.dimension())
                && b.matchesTutor(a.tutorId(), a.tutorUuid())
                && b.matchesHorse(a.horseId(), a.horseUuid());
    }

    private @Nullable GraduationTutorMotion.Exit witnessedExit(@Nullable GraduationScenePayload previous,
            GraduationScenePayload next, long now, int tick) {
        if (previous == null || !sameActors(previous, next)) return null;
        if (previous.phase() == Phase.RETURNING && next.phase() == Phase.END) return tutorExit;
        return GraduationTutorMotion.exitFrom(previous, next, now, tick);
    }

    /** END retires the snapshot immediately. Only its short, witnessed body blend can survive. */
    @Nullable GraduationScenePayload tutorScene(long now, int tick) {
        var active = current(now);
        if (tutorExit != null && tick - tutorExit.startTick() >= tutorExit.duration()) tutorExit = null;
        if (active != null) return active;
        return tutorExit != null && last != null && last.phase() == Phase.END ? last : null;
    }

    void discardTutorExit() {
        tutorExit = null;
    }

    @Nullable GraduationTutorMotion.Sample tutorPose(@Nullable GraduationScenePayload s, long now, int tick, float partial,
            float walkSpeed, float walkPosition) {
        if (s == null || s != last) return null;
        if (tutorExit != null) return tutorExit.at(tick, partial);
        return visible ? GraduationTutorMotion.timing(s.phase(), age(s, now, partial), walkSpeed, walkPosition, -1) : null;
    }

    void clear() {
        last = null;
        leave();
        sawTree = treeChanged = false;
        retired.clear();
    }

    static float age(GraduationScenePayload scene, long gameTime, float partial) {
        return Math.max(0f, Math.max(gameTime, scene.sentAt()) - scene.phaseStart() + partial);
    }

    boolean observesTree(GraduationScenePayload scene, int blockStateId) {
        if (!visible || last != scene || scene.tree() == null || treeChanged) return false;
        if (blockStateId == scene.tree().expectedStateId()) {
            sawTree = true;
            return true;
        }
        // Air before the first matching chunk update is expected at a newly planted landmark.
        treeChanged = sawTree;
        return false;
    }

    boolean strikeWindow(int clientTick) {
        return liveStrike && clientTick - strikeTick >= 0 && clientTick - strikeTick < FLASH_TICKS;
    }

    float visualAge(GraduationScenePayload scene, long gameTime, int clientTick, float partial) {
        if (scene == last && scene.phase() == Phase.RESCUE && liveStrike)
            return Math.max(0, clientTick - strikeTick + partial);
        return age(scene, gameTime, partial);
    }

    float horseTilt(GraduationScenePayload scene, long gameTime, int clientTick, float partial) {
        if (scene == last && scene.phase() == Phase.RETURNING && riseFrom > 0)
            return riseFrom * (1 - smooth((clientTick - riseTick + partial) / ABORT_RISE_TICKS));
        return prone(scene.phase(), visualAge(scene, gameTime, clientTick, partial));
    }

    static float prone(Phase phase, float age) {
        float t =
                switch (phase) {
                    case RESCUE -> Mth.clamp(age / 10f, 0, 1);
                    case HEALING -> 1 - Mth.clamp((age - 12) / 36f, 0, 1);
                    default -> 0;
                };
        return smooth(t);
    }

    private static float smooth(float fraction) {
        float t = Mth.clamp(fraction, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
