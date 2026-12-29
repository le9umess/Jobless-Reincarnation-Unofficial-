package dev.joblessreincarnation.client.monster;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animation.keyframe.BoneAnimationQueue;
import software.bernie.geckolib.cache.object.GeoBone;

/**
 * Package-private animation helpers shared across Demon Continent GeckoLib entity renderers
 * (world-clock sampling, speed-matched locomotion phase clocks, bone queue clearing, and short per-entity pose blends).
 */
final class DemonGeoUtil {
    static final double MAX_STALE_GAP_TICKS = 3.0;
    private static final double END_EPSILON = 0.0001;

    private DemonGeoUtil() {}

    @FunctionalInterface
    interface TransitionDuration<P> {
        double ticks(P from, P to, boolean startTickChanged);
    }

    static double sampleOneShotTick(long gameTime, long motionStartTick, float partialTick) {
        long elapsedWhole = gameTime - motionStartTick;
        double sample = (double) elapsedWhole + (double) partialTick;
        return Math.max(0.0, sample);
    }

    static double clampOneShotTick(double sample, double clipLength) {
        if (clipLength <= 0.0) {
            return 0.0;
        }
        double maxTick = Math.max(0.0, clipLength - END_EPSILON);
        return Math.min(Math.max(0.0, sample), maxTick);
    }

    static double wrapLoopTick(double sample, double clipLength) {
        if (clipLength <= 0.0) {
            return 0.0;
        }
        double wrapped = sample % clipLength;
        return wrapped < 0.0 ? wrapped + clipLength : wrapped;
    }

    static double smoothstep(double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    static double tickDelta(long nowTick, float nowPartial, long prevTick, float prevPartial) {
        return (double) (nowTick - prevTick) + ((double) nowPartial - (double) prevPartial);
    }

    static float shortestAngleDelta(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360.0F;
        if (diff >= 180.0F) {
            diff -= 360.0F;
        } else if (diff < -180.0F) {
            diff += 360.0F;
        }
        return diff;
    }

    /**
     * Maps horizontal ground speed (blocks/tick) to a locomotion playback multiplier.
     * Zero or non-finite speed clamps to {@code minRate} so entities pushing against walls never snap up to 1.0x.
     * Scaled variants (such as a 1.10x initial alpha) divide cadence by {@code entityScale} to match their longer stride.
     */
    static double gaitPlaybackRate(
            double horizontalBlocksPerTick,
            double nominalBlocksPerTick,
            double entityScale,
            double minRate,
            double maxRate) {
        if (!Double.isFinite(horizontalBlocksPerTick) || horizontalBlocksPerTick <= 0.0) {
            return minRate;
        }
        if (!Double.isFinite(nominalBlocksPerTick) || nominalBlocksPerTick <= 0.0) {
            return minRate;
        }
        double safeScale = (Double.isFinite(entityScale) && entityScale > 0.0) ? entityScale : 1.0;
        double rate = horizontalBlocksPerTick / (nominalBlocksPerTick * safeScale);
        return Math.clamp(rate, minRate, maxRate);
    }

    static void clearBoneQueues(Collection<BoneAnimationQueue> queues) {
        for (BoneAnimationQueue queue : queues) {
            queue.rotationXQueue().clear();
            queue.rotationYQueue().clear();
            queue.rotationZQueue().clear();
            queue.positionXQueue().clear();
            queue.positionYQueue().clear();
            queue.positionZQueue().clear();
            queue.scaleXQueue().clear();
            queue.scaleYQueue().clear();
            queue.scaleZQueue().clear();
        }
    }

    /**
     * Smooth speed-matched loop phase integrator keyed by active gait ID.
     * Switching gait IDs resets the phase to 0; off-screen gaps exceeding {@link #MAX_STALE_GAP_TICKS} hold phase.
     */
    static final class LocomotionClock {
        private int activeGaitId = Integer.MIN_VALUE;
        private double phase;
        private long lastTick;
        private float lastPartial;

        double advance(int gaitId, double cycleTicks, long gameTime, float partialTick, double rate) {
            if (activeGaitId != gaitId) {
                activeGaitId = gaitId;
                phase = 0.0;
                lastTick = gameTime;
                lastPartial = partialTick;
                return phase;
            }
            double dt = tickDelta(gameTime, partialTick, lastTick, lastPartial);
            lastTick = gameTime;
            lastPartial = partialTick;
            if (dt < 0.0 || dt > MAX_STALE_GAP_TICKS) {
                return phase;
            }
            phase = wrapLoopTick(phase + dt * rate, cycleTicks);
            return phase;
        }

        void reset() {
            activeGaitId = Integer.MIN_VALUE;
            phase = 0.0;
        }
    }

    /**
     * Per-entity short bone pose blender keyed by bone name with zero per-frame heap allocations after warm-up.
     * Supports excluding a single bone (such as {@code exuvia}) that must never interpolate across transitions.
     */
    static final class PoseBlender<P> {
        private final TransitionDuration<P> transitionPolicy;
        private final @Nullable String excludedBone;
        private final Map<String, BonePose> lastVisible = new HashMap<>(32);
        private final Map<String, BonePose> blendFrom = new HashMap<>(32);
        private boolean hasPose;
        private P trackedPhase;
        private long trackedStartTick;
        private long lastSampleTick;
        private float lastSamplePartial;
        private long blendStartTick;
        private float blendStartPartial;
        private double blendDuration;

        PoseBlender(TransitionDuration<P> transitionPolicy, @Nullable String excludedBone) {
            this.transitionPolicy = transitionPolicy;
            this.excludedBone = excludedBone;
        }

        void apply(
                Collection<GeoBone> bones,
                P phase,
                long startTick,
                long gameTime,
                float partialTick) {
            if (!hasPose) {
                snapToLive(bones, phase, startTick, gameTime, partialTick);
                return;
            }

            double sampleGap = tickDelta(gameTime, partialTick, lastSampleTick, lastSamplePartial);
            if (sampleGap < 0.0 || sampleGap > MAX_STALE_GAP_TICKS) {
                snapToLive(bones, phase, startTick, gameTime, partialTick);
                return;
            }

            if (phase != trackedPhase || startTick != trackedStartTick) {
                double duration = transitionPolicy.ticks(trackedPhase, phase, startTick != trackedStartTick);
                trackedPhase = phase;
                trackedStartTick = startTick;
                if (duration > 0.0) {
                    copyPoseMap(lastVisible, blendFrom);
                    blendStartTick = gameTime;
                    blendStartPartial = partialTick;
                    blendDuration = duration;
                } else {
                    blendDuration = 0.0;
                }
            }

            if (blendDuration > 0.0) {
                double blendAge = tickDelta(gameTime, partialTick, blendStartTick, blendStartPartial);
                if (blendAge < 0.0 || blendAge >= blendDuration) {
                    blendDuration = 0.0;
                } else {
                    float alpha = (float) smoothstep(blendAge / blendDuration);
                    blendInto(bones, blendFrom, alpha);
                }
            }

            lastSampleTick = gameTime;
            lastSamplePartial = partialTick;
            capture(bones, lastVisible);
        }

        private void snapToLive(
                Collection<GeoBone> bones,
                P phase,
                long startTick,
                long gameTime,
                float partialTick) {
            trackedPhase = phase;
            trackedStartTick = startTick;
            lastSampleTick = gameTime;
            lastSamplePartial = partialTick;
            blendDuration = 0.0;
            capture(bones, lastVisible);
            hasPose = true;
        }

        boolean isBlending() {
            return blendDuration > 0.0;
        }

        private boolean isExcluded(GeoBone bone) {
            return excludedBone != null && excludedBone.equals(bone.getName());
        }

        private void capture(Collection<GeoBone> bones, Map<String, BonePose> dest) {
            for (GeoBone bone : bones) {
                if (isExcluded(bone)) {
                    continue;
                }
                BonePose pose = dest.computeIfAbsent(bone.getName(), ignored -> new BonePose());
                pose.setFrom(bone);
            }
        }

        private static void copyPoseMap(Map<String, BonePose> src, Map<String, BonePose> dest) {
            for (Map.Entry<String, BonePose> entry : src.entrySet()) {
                BonePose slot = dest.computeIfAbsent(entry.getKey(), ignored -> new BonePose());
                slot.copyFrom(entry.getValue());
            }
        }

        private void blendInto(Collection<GeoBone> bones, Map<String, BonePose> fromMap, float alpha) {
            float inv = 1.0F - alpha;
            for (GeoBone bone : bones) {
                if (isExcluded(bone)) {
                    continue;
                }
                BonePose from = fromMap.get(bone.getName());
                if (from == null) {
                    continue;
                }
                bone.updateRotation(
                        from.rotX * inv + bone.getRotX() * alpha,
                        from.rotY * inv + bone.getRotY() * alpha,
                        from.rotZ * inv + bone.getRotZ() * alpha);
                bone.updatePosition(
                        from.posX * inv + bone.getPosX() * alpha,
                        from.posY * inv + bone.getPosY() * alpha,
                        from.posZ * inv + bone.getPosZ() * alpha);
                bone.updateScale(
                        from.scaleX * inv + bone.getScaleX() * alpha,
                        from.scaleY * inv + bone.getScaleY() * alpha,
                        from.scaleZ * inv + bone.getScaleZ() * alpha);
            }
        }
    }

    private static final class BonePose {
        float rotX;
        float rotY;
        float rotZ;
        float posX;
        float posY;
        float posZ;
        float scaleX = 1.0F;
        float scaleY = 1.0F;
        float scaleZ = 1.0F;

        void setFrom(GeoBone bone) {
            rotX = bone.getRotX();
            rotY = bone.getRotY();
            rotZ = bone.getRotZ();
            posX = bone.getPosX();
            posY = bone.getPosY();
            posZ = bone.getPosZ();
            scaleX = bone.getScaleX();
            scaleY = bone.getScaleY();
            scaleZ = bone.getScaleZ();
        }

        void copyFrom(BonePose other) {
            rotX = other.rotX;
            rotY = other.rotY;
            rotZ = other.rotZ;
            posX = other.posX;
            posY = other.posY;
            posZ = other.posZ;
            scaleX = other.scaleX;
            scaleY = other.scaleY;
            scaleZ = other.scaleZ;
        }
    }
}
