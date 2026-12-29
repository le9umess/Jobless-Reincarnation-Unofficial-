package dev.joblessreincarnation.client.monster;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantEntity;
import dev.joblessreincarnation.encounter.StoneTreantEntity.Motion;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.Animation;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationProcessor;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.animation.keyframe.BoneAnimationQueue;
import software.bernie.geckolib.animation.state.BoneSnapshot;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.DefaultedEntityGeoModel;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

/**
 * Renders {@link StoneTreantEntity} from {@code assets/jobless_reincarnation/{geo,animations,textures}/entity/stone_treant.*}
 * at scale 1.0 with a single client-owned {@code body} controller locked to server world time.
 *
 * <p>Main-chain transitions ({@code DORMANT -> QUAKE -> UNFOLD -> STRIKE -> RECOVER -> DORMANT})
 * run with zero blend so the vertex-matched clip seams stay exact. During the first 8 ticks of
 * {@code QUAKE}, clients that observed the preceding {@code DORMANT} frame rotate smoothly along
 * the shortest yaw arc to {@link StoneTreantEntity#lockedYaw()} (settling before tick 12), while
 * late joiners snap directly. Transitions entering or leaving {@code HURT}/{@code DEATH} (and any
 * non-seam emergency abort) use a short world-clock bone blend from the last rendered pose into
 * the live target clip, except when the entity was off-screen for more than 3 ticks, in which case
 * both pose and yaw snap directly to the live frame without replaying stale poses.
 */
public final class StoneTreantRenderer extends GeoEntityRenderer<StoneTreantEntity> {
    static final String CONTROLLER_NAME = "body";
    static final double ENTER_INTERRUPT_BLEND_TICKS = 3.0;
    static final double EXIT_HURT_BLEND_TICKS = 4.0;
    static final double QUAKE_TURN_TICKS = 8.0;
    static final double MAX_STALE_GAP_TICKS = 3.0;
    private static final double END_EPSILON = 0.0001;

    private static final ResourceLocation MODEL_ID =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "stone_treant");

    private static final RawAnimation[] CLIPS = buildClips();

    private static RawAnimation[] buildClips() {
        RawAnimation[] clips = new RawAnimation[Motion.values().length];
        clips[Motion.DORMANT.ordinal()] = RawAnimation.begin().thenLoop("animation.stone_treant.idle");
        clips[Motion.QUAKE.ordinal()] = holdOnce("animation.stone_treant.quake");
        clips[Motion.UNFOLD.ordinal()] = holdOnce("animation.stone_treant.unfold");
        clips[Motion.STRIKE.ordinal()] = holdOnce("animation.stone_treant.strike");
        clips[Motion.RECOVER.ordinal()] = holdOnce("animation.stone_treant.recover");
        clips[Motion.HURT.ordinal()] = holdOnce("animation.stone_treant.hurt");
        clips[Motion.DEATH.ordinal()] = holdOnce("animation.stone_treant.death");
        return clips;
    }

    private static RawAnimation holdOnce(String clipName) {
        return RawAnimation.begin().then(clipName, Animation.LoopType.HOLD_ON_LAST_FRAME);
    }

    public StoneTreantRenderer(EntityRendererProvider.Context context) {
        super(context, new StoneTreantModel());
        shadowRadius = 0.62F;
    }

    @Override
    protected float getShadowRadius(StoneTreantEntity entity) {
        return shadowRadiusFor(entity.visualPhase());
    }

    static float shadowRadiusFor(Motion phase) {
        return switch (phase) {
            case DORMANT -> 0.62F;
            case QUAKE -> 0.72F;
            case UNFOLD, STRIKE, RECOVER, HURT -> 0.85F;
            case DEATH -> 0.65F;
        };
    }

    @Override
    protected void applyRotations(
            StoneTreantEntity entity,
            PoseStack poseStack,
            float ageInTicks,
            float rotationYaw,
            float partialTick,
            float nativeScale) {
        Motion phase = entity.visualPhase();
        float yaw;
        if (entity.level() == null) {
            yaw = phase == Motion.DORMANT ? rotationYaw : entity.lockedYaw();
        } else {
            ClockController controller = ensureController(entity, getInstanceId(entity));
            yaw = controller.yawTracker.resolveYaw(
                    phase,
                    entity.motionStartTick(),
                    rotationYaw,
                    entity.lockedYaw(),
                    entity.level().getGameTime(),
                    partialTick);
        }
        super.applyRotations(entity, poseStack, ageInTicks, yaw, partialTick, nativeScale);
    }

    static ClockController ensureController(StoneTreantEntity entity, long instanceId) {
        AnimatableManager<StoneTreantEntity> manager =
                entity.getAnimatableInstanceCache().getManagerForId(instanceId);
        AnimationController<?> existing = manager.getAnimationControllers().get(CONTROLLER_NAME);
        if (existing instanceof ClockController controller) {
            return controller;
        }
        ClockController created = new ClockController(entity);
        manager.addController(created);
        return created;
    }

    @Override
    protected float getDeathMaxRotation(StoneTreantEntity entity) {
        // The death clip already collapses the treant into a low drywood pile.
        return 0.0F;
    }

    static RawAnimation clipFor(Motion phase) {
        return CLIPS[phase.ordinal()];
    }

    static double sampleTick(Motion phase, long gameTime, long motionStartTick, float partialTick) {
        if (phase == Motion.DORMANT) {
            return 0.0;
        }
        // Subtract longs before floating-point conversion to keep precision on long-running saves.
        long elapsedWhole = gameTime - motionStartTick;
        double sample = (double) elapsedWhole + (double) partialTick;
        return Math.max(0.0, sample);
    }

    static double clampClipTick(double sample, double clipLength) {
        if (clipLength <= 0.0) {
            return 0.0;
        }
        double maxTick = Math.max(0.0, clipLength - END_EPSILON);
        return Math.min(Math.max(0.0, sample), maxTick);
    }

    static boolean isMainChainSeam(Motion from, Motion to) {
        return (from == Motion.DORMANT && to == Motion.QUAKE)
                || (from == Motion.QUAKE && to == Motion.UNFOLD)
                || (from == Motion.UNFOLD && to == Motion.STRIKE)
                || (from == Motion.STRIKE && to == Motion.RECOVER)
                || (from == Motion.RECOVER && to == Motion.DORMANT);
    }

    /**
     * Returns the short bone-blend duration in ticks for an observed transition on this client.
     * Returns {@code 0.0} for all five vertex-matched main-chain seams and same-pose refreshes.
     */
    static double transitionTicks(Motion from, Motion to, boolean startTickChanged) {
        if (from == to) {
            if (to == Motion.HURT && startTickChanged) {
                return ENTER_INTERRUPT_BLEND_TICKS;
            }
            return 0.0;
        }
        if (isMainChainSeam(from, to)) {
            return 0.0;
        }
        if (to == Motion.HURT || to == Motion.DEATH) {
            return ENTER_INTERRUPT_BLEND_TICKS;
        }
        if (from == Motion.HURT) {
            return EXIT_HURT_BLEND_TICKS;
        }
        // Emergency abort jumps (e.g. QUAKE -> DORMANT, UNFOLD -> DORMANT/RECOVER).
        return ENTER_INTERRUPT_BLEND_TICKS;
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

    static final class StoneTreantModel extends DefaultedEntityGeoModel<StoneTreantEntity> {
        StoneTreantModel() {
            super(MODEL_ID, false);
        }

        @Override
        public void handleAnimations(
                StoneTreantEntity entity,
                long instanceId,
                AnimationState<StoneTreantEntity> animationState,
                float partialTick) {
            ensureController(entity, instanceId);
            super.handleAnimations(entity, instanceId, animationState, partialTick);
        }

        @Override
        public void setCustomAnimations(
                StoneTreantEntity entity,
                long instanceId,
                AnimationState<StoneTreantEntity> animationState) {
            super.setCustomAnimations(entity, instanceId, animationState);
            if (entity.level() == null) {
                return;
            }
            AnimatableManager<StoneTreantEntity> manager =
                    entity.getAnimatableInstanceCache().getManagerForId(instanceId);
            AnimationController<?> raw = manager.getAnimationControllers().get(CONTROLLER_NAME);
            if (!(raw instanceof ClockController controller)) {
                return;
            }
            controller.blender.apply(
                    getAnimationProcessor().getRegisteredBones(),
                    entity.visualPhase(),
                    entity.motionStartTick(),
                    entity.level().getGameTime(),
                    animationState.getPartialTick());
        }
    }

    static final class ClockController extends AnimationController<StoneTreantEntity> {
        final PoseBlender blender = new PoseBlender();
        final YawTracker yawTracker = new YawTracker();
        private double sample;
        private Motion observedPhase;
        private long observedStartTick;

        ClockController(StoneTreantEntity entity) {
            super(entity, CONTROLLER_NAME, 0, state -> state.setAndContinue(clipFor(state.getAnimatable().visualPhase())));
        }

        @Override
        protected double adjustTick(double localTick) {
            double normal = super.adjustTick(localTick);
            AnimationProcessor.QueuedAnimation active = getCurrentAnimation();
            if (getAnimationState() != State.RUNNING || active == null) {
                return normal;
            }
            return clampClipTick(sample, active.animation().length());
        }

        @Override
        public void process(
                GeoModel<StoneTreantEntity> model,
                AnimationState<StoneTreantEntity> state,
                Map<String, GeoBone> bones,
                Map<String, BoneSnapshot> snapshots,
                double localTick,
                boolean strict) {
            StoneTreantEntity entity = state.getAnimatable();
            Motion phase = entity.visualPhase();
            long startTick = entity.motionStartTick();
            long gameTime = entity.level() != null ? entity.level().getGameTime() : 0L;
            sample = sampleTick(phase, gameTime, startTick, state.getPartialTick());

            // Re-triggering the same enum phase (e.g. consecutive HURT hits) must reload the clip.
            if (observedPhase == phase && startTick != observedStartTick && phase != Motion.DORMANT) {
                forceAnimationReset();
            }
            observedPhase = phase;
            observedStartTick = startTick;

            super.process(model, state, bones, snapshots, localTick, strict);

            // A 0-tick transition polls the new clip on pass 1 and queues dummy 0-tick transition points.
            // Clear those FIFO queues before pass 2 so this exact frame samples the live world-clock
            // pose without pushing a permanent 1-frame backlog into boneAnimationQueues.
            if (getAnimationState() == State.TRANSITIONING
                    && !justStartedTransition
                    && getCurrentAnimation() != null) {
                clearBoneQueues(boneAnimationQueues.values());
                super.process(model, state, bones, snapshots, localTick, strict);
            }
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
    }

    /**
     * Per-entity yaw tracker: smoothly turns from the last observed {@code DORMANT} body yaw to
     * {@code lockedYaw} along the shortest arc during the first {@link #QUAKE_TURN_TICKS} (8 ticks)
     * of {@code QUAKE}, settling cleanly before tick 12. Late joiners and returns after off-screen
     * gaps exceeding {@link #MAX_STALE_GAP_TICKS} snap directly to {@code lockedYaw}.
     */
    static final class YawTracker {
        private boolean hasDormantSample;
        private float lastDormantYaw;
        private long lastDormantTick;
        private float lastDormantPartial;

        private boolean turnActive;
        private long turnMotionStartTick;
        private float turnFromYaw;
        private long turnLastTick;
        private float turnLastPartial;

        float resolveYaw(
                Motion phase,
                long motionStartTick,
                float entityBodyYaw,
                float lockedYaw,
                long gameTime,
                float partialTick) {
            if (phase == Motion.DORMANT) {
                hasDormantSample = true;
                lastDormantYaw = entityBodyYaw;
                lastDormantTick = gameTime;
                lastDormantPartial = partialTick;
                turnActive = false;
                return entityBodyYaw;
            }

            if (phase != Motion.QUAKE) {
                hasDormantSample = false;
                turnActive = false;
                return lockedYaw;
            }

            double elapsed = sampleTick(Motion.QUAKE, gameTime, motionStartTick, partialTick);
            if (elapsed >= QUAKE_TURN_TICKS) {
                hasDormantSample = false;
                turnActive = false;
                return lockedYaw;
            }

            if (!turnActive || turnMotionStartTick != motionStartTick) {
                if (!hasDormantSample) {
                    turnActive = false;
                    return lockedYaw;
                }
                double gap = tickDelta(gameTime, partialTick, lastDormantTick, lastDormantPartial);
                hasDormantSample = false;
                if (gap < 0.0 || gap > MAX_STALE_GAP_TICKS) {
                    turnActive = false;
                    return lockedYaw;
                }
                turnActive = true;
                turnMotionStartTick = motionStartTick;
                turnFromYaw = lastDormantYaw;
                turnLastTick = gameTime;
                turnLastPartial = partialTick;
            } else {
                double gap = tickDelta(gameTime, partialTick, turnLastTick, turnLastPartial);
                if (gap < 0.0 || gap > MAX_STALE_GAP_TICKS) {
                    turnActive = false;
                    return lockedYaw;
                }
                turnLastTick = gameTime;
                turnLastPartial = partialTick;
            }

            float t = (float) smoothstep(elapsed / QUAKE_TURN_TICKS);
            return turnFromYaw + shortestAngleDelta(turnFromYaw, lockedYaw) * t;
        }
    }

    /**
     * Per-entity short bone blender keyed by bone name (survives resource reloads and multi-pass
     * shader rendering without drift). Allocates one mutable slot per bone name once.
     */
    static final class PoseBlender {
        private final Map<String, BonePose> lastVisible = new HashMap<>(16);
        private final Map<String, BonePose> blendFrom = new HashMap<>(16);
        private boolean hasPose;
        private Motion trackedPhase;
        private long trackedStartTick;
        private long lastSampleTick;
        private float lastSamplePartial;
        private long blendStartTick;
        private float blendStartPartial;
        private double blendDuration;

        void apply(
                Collection<GeoBone> bones,
                Motion phase,
                long startTick,
                long gameTime,
                float partialTick) {
            if (!hasPose) {
                // First frame on this client (including late joiners): snap directly to live pose.
                snapToLive(bones, phase, startTick, gameTime, partialTick);
                return;
            }

            double sampleGap = tickDelta(gameTime, partialTick, lastSampleTick, lastSamplePartial);
            if (sampleGap < 0.0 || sampleGap > MAX_STALE_GAP_TICKS) {
                // Off-screen/culled for more than 3 ticks (or clock rewound): discard stale pose.
                snapToLive(bones, phase, startTick, gameTime, partialTick);
                return;
            }

            if (phase != trackedPhase || startTick != trackedStartTick) {
                double duration = transitionTicks(trackedPhase, phase, startTick != trackedStartTick);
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
                Motion phase,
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

        private static void capture(Collection<GeoBone> bones, Map<String, BonePose> dest) {
            for (GeoBone bone : bones) {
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

        private static void blendInto(Collection<GeoBone> bones, Map<String, BonePose> fromMap, float alpha) {
            float inv = 1.0F - alpha;
            for (GeoBone bone : bones) {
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
