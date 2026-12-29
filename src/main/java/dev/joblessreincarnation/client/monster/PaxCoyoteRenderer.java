package dev.joblessreincarnation.client.monster;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity.Motion;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.Animation;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationProcessor;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.animation.state.BoneSnapshot;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.DefaultedEntityGeoModel;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

/**
 * Renders {@link PaxCoyoteEntity} from {@code assets/jobless_reincarnation/{geo,animations,textures}/entity/pax_coyote.*}
 * with a single client-owned {@code body} controller locked to server world time for one-shot actions.
 *
 * <p>Rendering guarantees:
 * <ul>
 *   <li>Single skeleton and single texture serve ordinary coyotes, in-pack successors (1.0x), and initial alphas
 *       (1.10x driven by server {@code generic.scale}).</li>
 *   <li>Mutually exclusive alpha feature toggles: when {@link PaxCoyoteEntity#isAlpha()} is {@code true}, alpha
 *       groups ({@code mantle}, {@code hackles}, {@code brow_flag}) are shown and {@code ordinary_face} is hidden.</li>
 *   <li>{@code WALK} (16t, nominal {@code 1.426719} blocks/s) and {@code RUN} (8t, nominal {@code 4.066148} blocks/s)
 *       advance via {@link DemonGeoUtil.LocomotionClock} with cadence divided by {@link PaxCoyoteEntity#getScale()} so
 *       1.10x initial alphas match ground velocity without foot sliding, and zero speed clamps to the minimum rate.</li>
 *   <li>Telegraph-to-attack seams ({@code WARN_HIGH -> HIGH}, {@code WARN_LOW -> LOW}) run with zero pose blend and
 *       lock yaw smoothly to {@link PaxCoyoteEntity#lockedYaw()} during the first 6 ticks of the 14-tick warning.</li>
 *   <li>{@code HURT} (8t), {@code DEATH} (20t), and {@code HOWL} (40t) hold on their final frame with
 *       {@link #getDeathMaxRotation(PaxCoyoteEntity)} returning {@code 0.0F}.</li>
 * </ul>
 */
public final class PaxCoyoteRenderer extends GeoEntityRenderer<PaxCoyoteEntity> {
    static final String CONTROLLER_NAME = "body";
    static final double WALK_CYCLE_TICKS = 16.0;
    static final double RUN_CYCLE_TICKS = 8.0;
    static final double WALK_NOMINAL_BLOCKS_PER_TICK = 1.426719 / 20.0;
    static final double RUN_NOMINAL_BLOCKS_PER_TICK = 4.066148 / 20.0;
    static final double MIN_WALK_RATE = 0.50;
    static final double MAX_WALK_RATE = 2.00;
    static final double MIN_RUN_RATE = 0.55;
    static final double MAX_RUN_RATE = 1.85;
    static final double WARN_TURN_TICKS = 6.0;
    /** Shifts the rendered model toward the tail (+Z in model space) so torso midpoint aligns with hitbox center. */
    static final float MODEL_TAIL_SHIFT_Z = 0.34F;
    static final double INTERRUPT_BLEND_TICKS = 2.5;
    static final double LOCOMOTION_BLEND_TICKS = 3.5;

    static final List<String> ALPHA_ONLY_BONES = List.of("mantle", "hackles", "brow_flag");
    static final List<String> ORDINARY_ONLY_BONES = List.of(
            "ordinary_face",
            "ordinary_eyes",
            "ordinary_brows",
            "eye_r",
            "eye_l",
            "orbital_r",
            "orbital_l",
            "skull_eye_r",
            "skull_eye_l",
            "skull_orbital_r",
            "skull_orbital_l");

    private static final ResourceLocation MODEL_ID =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "pax_coyote");

    private static final RawAnimation[] CLIPS = buildClips();

    private static RawAnimation[] buildClips() {
        RawAnimation[] clips = new RawAnimation[Motion.values().length];
        clips[Motion.IDLE.ordinal()] = RawAnimation.begin().thenLoop("animation.pax_coyote.idle");
        clips[Motion.WALK.ordinal()] = RawAnimation.begin().thenLoop("animation.pax_coyote.walk");
        clips[Motion.RUN.ordinal()] = RawAnimation.begin().thenLoop("animation.pax_coyote.run");
        clips[Motion.WARN_HIGH.ordinal()] = holdOnce("animation.pax_coyote.warn_high");
        clips[Motion.HIGH.ordinal()] = holdOnce("animation.pax_coyote.high");
        clips[Motion.WARN_LOW.ordinal()] = holdOnce("animation.pax_coyote.warn_low");
        clips[Motion.LOW.ordinal()] = holdOnce("animation.pax_coyote.low");
        clips[Motion.HOWL.ordinal()] = holdOnce("animation.pax_coyote.howl");
        clips[Motion.HURT.ordinal()] = holdOnce("animation.pax_coyote.hurt");
        clips[Motion.DEATH.ordinal()] = holdOnce("animation.pax_coyote.death");
        return clips;
    }

    private static RawAnimation holdOnce(String clipName) {
        return RawAnimation.begin().then(clipName, Animation.LoopType.HOLD_ON_LAST_FRAME);
    }

    public PaxCoyoteRenderer(EntityRendererProvider.Context context) {
        super(context, new PaxCoyoteModel());
        shadowRadius = 0.62F;
    }

    @Override
    protected float getShadowRadius(PaxCoyoteEntity entity) {
        return entity.visualPhase() == Motion.HIGH ? 0.48F : 0.62F;
    }

    @Override
    protected float getDeathMaxRotation(PaxCoyoteEntity entity) {
        return 0.0F;
    }

    @Override
    protected void applyRotations(
            PaxCoyoteEntity entity,
            PoseStack poseStack,
            float ageInTicks,
            float rotationYaw,
            float partialTick,
            float nativeScale) {
        Motion phase = entity.visualPhase();
        float yaw;
        if (entity.level() == null) {
            yaw = isLockedBearingPhase(phase) ? entity.lockedYaw() : rotationYaw;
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
        // Applied after Y rotation and inside GeoEntityRenderer's nativeScale, so 1.10x alphas scale the shift cleanly.
        poseStack.translate(0.0F, 0.0F, MODEL_TAIL_SHIFT_Z);
    }

    static RawAnimation clipFor(Motion phase) {
        return CLIPS[phase.ordinal()];
    }

    static boolean isLooping(Motion phase) {
        return phase == Motion.IDLE || phase == Motion.WALK || phase == Motion.RUN;
    }

    static boolean isWarningPhase(Motion phase) {
        return phase == Motion.WARN_HIGH || phase == Motion.WARN_LOW;
    }

    static boolean isLockedBearingPhase(Motion phase) {
        return phase == Motion.WARN_HIGH
                || phase == Motion.HIGH
                || phase == Motion.WARN_LOW
                || phase == Motion.LOW;
    }

    static boolean isAttackSeam(Motion from, Motion to) {
        return (from == Motion.WARN_HIGH && to == Motion.HIGH)
                || (from == Motion.WARN_LOW && to == Motion.LOW);
    }

    static double walkPlaybackRate(double horizontalBlocksPerTick, double entityScale) {
        return DemonGeoUtil.gaitPlaybackRate(
                horizontalBlocksPerTick, WALK_NOMINAL_BLOCKS_PER_TICK, entityScale, MIN_WALK_RATE, MAX_WALK_RATE);
    }

    static double runPlaybackRate(double horizontalBlocksPerTick, double entityScale) {
        return DemonGeoUtil.gaitPlaybackRate(
                horizontalBlocksPerTick, RUN_NOMINAL_BLOCKS_PER_TICK, entityScale, MIN_RUN_RATE, MAX_RUN_RATE);
    }

    static double transitionTicks(Motion from, Motion to, boolean startTickChanged) {
        if (from == to) {
            if (!isLooping(to) && startTickChanged) {
                return INTERRUPT_BLEND_TICKS;
            }
            return 0.0;
        }
        if (isAttackSeam(from, to)) {
            return 0.0;
        }
        if (to == Motion.HURT || to == Motion.DEATH || to == Motion.WARN_HIGH || to == Motion.WARN_LOW) {
            return INTERRUPT_BLEND_TICKS;
        }
        return LOCOMOTION_BLEND_TICKS;
    }

    /**
     * Applies strict R2 mutual exclusion between alpha feature groups and {@code ordinary_face} so coplanar eye and
     * brow faces never render together.
     */
    static void applyAlphaVisibility(Collection<GeoBone> bones, boolean alpha) {
        for (GeoBone bone : bones) {
            String name = bone.getName();
            if (ALPHA_ONLY_BONES.contains(name)) {
                bone.setHidden(!alpha);
            } else if (ORDINARY_ONLY_BONES.contains(name)) {
                bone.setHidden(alpha);
            }
        }
    }

    static ClockController ensureController(PaxCoyoteEntity entity, long instanceId) {
        AnimatableManager<PaxCoyoteEntity> manager =
                entity.getAnimatableInstanceCache().getManagerForId(instanceId);
        AnimationController<?> existing = manager.getAnimationControllers().get(CONTROLLER_NAME);
        if (existing instanceof ClockController controller) {
            return controller;
        }
        ClockController created = new ClockController(entity);
        manager.addController(created);
        return created;
    }

    static final class PaxCoyoteModel extends DefaultedEntityGeoModel<PaxCoyoteEntity> {
        PaxCoyoteModel() {
            super(MODEL_ID, false);
        }

        @Override
        public void handleAnimations(
                PaxCoyoteEntity entity,
                long instanceId,
                AnimationState<PaxCoyoteEntity> animationState,
                float partialTick) {
            ensureController(entity, instanceId);
            super.handleAnimations(entity, instanceId, animationState, partialTick);
        }

        @Override
        public void setCustomAnimations(
                PaxCoyoteEntity entity,
                long instanceId,
                AnimationState<PaxCoyoteEntity> animationState) {
            super.setCustomAnimations(entity, instanceId, animationState);
            Collection<GeoBone> bones = getAnimationProcessor().getRegisteredBones();
            applyAlphaVisibility(bones, entity.isAlpha());

            if (entity.level() == null) {
                return;
            }
            AnimatableManager<PaxCoyoteEntity> manager =
                    entity.getAnimatableInstanceCache().getManagerForId(instanceId);
            AnimationController<?> raw = manager.getAnimationControllers().get(CONTROLLER_NAME);
            if (!(raw instanceof ClockController controller)) {
                return;
            }
            controller.blender.apply(
                    bones,
                    entity.visualPhase(),
                    entity.motionStartTick(),
                    entity.level().getGameTime(),
                    animationState.getPartialTick());
        }
    }

    static final class ClockController extends AnimationController<PaxCoyoteEntity> {
        final DemonGeoUtil.PoseBlender<Motion> blender =
                new DemonGeoUtil.PoseBlender<>(PaxCoyoteRenderer::transitionTicks, null);
        final DemonGeoUtil.LocomotionClock gaitClock = new DemonGeoUtil.LocomotionClock();
        final YawTracker yawTracker = new YawTracker();
        private double sample;
        private Motion observedPhase;
        private long observedStartTick;

        ClockController(PaxCoyoteEntity entity) {
            super(entity, CONTROLLER_NAME, 0, state -> state.setAndContinue(clipFor(state.getAnimatable().visualPhase())));
        }

        @Override
        protected double adjustTick(double localTick) {
            double normal = super.adjustTick(localTick);
            AnimationProcessor.QueuedAnimation active = getCurrentAnimation();
            if (getAnimationState() != State.RUNNING || active == null) {
                return normal;
            }
            double clipLen = active.animation().length();
            if (observedPhase != null && isLooping(observedPhase)) {
                return DemonGeoUtil.wrapLoopTick(sample, clipLen);
            }
            return DemonGeoUtil.clampOneShotTick(sample, clipLen);
        }

        @Override
        public void process(
                GeoModel<PaxCoyoteEntity> model,
                AnimationState<PaxCoyoteEntity> state,
                Map<String, GeoBone> bones,
                Map<String, BoneSnapshot> snapshots,
                double localTick,
                boolean strict) {
            PaxCoyoteEntity entity = state.getAnimatable();
            Motion phase = entity.visualPhase();
            long startTick = entity.motionStartTick();
            long gameTime = entity.level() != null ? entity.level().getGameTime() : 0L;
            float partialTick = state.getPartialTick();

            if (phase == Motion.WALK || phase == Motion.RUN) {
                double dx = entity.getX() - entity.xo;
                double dz = entity.getZ() - entity.zo;
                double speed = Math.hypot(dx, dz);
                double scale = entity.getScale();
                double rate = phase == Motion.WALK
                        ? walkPlaybackRate(speed, scale)
                        : runPlaybackRate(speed, scale);
                double cycle = phase == Motion.WALK ? WALK_CYCLE_TICKS : RUN_CYCLE_TICKS;
                sample = gaitClock.advance(phase.ordinal(), cycle, gameTime, partialTick, rate);
            } else {
                gaitClock.reset();
                sample = DemonGeoUtil.sampleOneShotTick(gameTime, startTick, partialTick);
            }

            if (observedPhase == phase && startTick != observedStartTick && !isLooping(phase)) {
                forceAnimationReset();
            }
            observedPhase = phase;
            observedStartTick = startTick;

            super.process(model, state, bones, snapshots, localTick, strict);

            if (getAnimationState() == State.TRANSITIONING
                    && !justStartedTransition
                    && getCurrentAnimation() != null) {
                DemonGeoUtil.clearBoneQueues(boneAnimationQueues.values());
                super.process(model, state, bones, snapshots, localTick, strict);
            }
        }
    }

    /**
     * Smoothly aligns coyote body yaw to {@code lockedYaw} over the first {@link #WARN_TURN_TICKS} (6 ticks) of
     * {@code WARN_HIGH}/{@code WARN_LOW}, then holds {@code lockedYaw} strictly through the lunge ({@code HIGH}/{@code LOW}).
     */
    static final class YawTracker {
        private boolean hasFreeSample;
        private float lastFreeYaw;
        private long lastFreeTick;
        private float lastFreePartial;

        private boolean turnActive;
        private Motion turnPhase;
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
            if (!isLockedBearingPhase(phase)) {
                hasFreeSample = true;
                lastFreeYaw = entityBodyYaw;
                lastFreeTick = gameTime;
                lastFreePartial = partialTick;
                turnActive = false;
                return entityBodyYaw;
            }

            if (!isWarningPhase(phase)) {
                hasFreeSample = false;
                turnActive = false;
                return lockedYaw;
            }

            double elapsed = DemonGeoUtil.sampleOneShotTick(gameTime, motionStartTick, partialTick);
            if (elapsed >= WARN_TURN_TICKS) {
                hasFreeSample = false;
                turnActive = false;
                return lockedYaw;
            }

            if (!turnActive || turnPhase != phase || turnMotionStartTick != motionStartTick) {
                if (!hasFreeSample) {
                    turnActive = false;
                    return lockedYaw;
                }
                double gap = DemonGeoUtil.tickDelta(gameTime, partialTick, lastFreeTick, lastFreePartial);
                hasFreeSample = false;
                if (gap < 0.0 || gap > DemonGeoUtil.MAX_STALE_GAP_TICKS) {
                    turnActive = false;
                    return lockedYaw;
                }
                turnActive = true;
                turnPhase = phase;
                turnMotionStartTick = motionStartTick;
                turnFromYaw = lastFreeYaw;
                turnLastTick = gameTime;
                turnLastPartial = partialTick;
            } else {
                double gap = DemonGeoUtil.tickDelta(gameTime, partialTick, turnLastTick, turnLastPartial);
                if (gap < 0.0 || gap > DemonGeoUtil.MAX_STALE_GAP_TICKS) {
                    turnActive = false;
                    return lockedYaw;
                }
                turnLastTick = gameTime;
                turnLastPartial = partialTick;
            }

            float t = (float) DemonGeoUtil.smoothstep(elapsed / WARN_TURN_TICKS);
            return turnFromYaw + DemonGeoUtil.shortestAngleDelta(turnFromYaw, lockedYaw) * t;
        }
    }
}
