package dev.joblessreincarnation.client.monster;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.acid.AcidWolfEntity;
import dev.joblessreincarnation.encounter.acid.AcidWolfEntity.Motion;
import java.util.Collection;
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
 * Renders {@link AcidWolfEntity} from {@code assets/jobless_reincarnation/{geo,animations,textures}/entity/acid_wolf.*}
 * with a single client-owned {@code body} controller reusing {@link DemonGeoUtil}.
 *
 * <p>Rendering guarantees:
 * <ul>
 *   <li>Model origin centering (+9 model px / +0.5625 blocks toward tail) is baked into the exported asset; no
 *       additional Z shift is applied by this renderer.</li>
 *   <li>{@code WALK} (24t, nominal {@code 2.00} blocks/s) and {@code RUN} (12t, nominal {@code 6.00} blocks/s)
 *       advance via {@link DemonGeoUtil.LocomotionClock} divided by {@link AcidWolfEntity#getScale()}, clamping zero
 *       speed to minimum gait rates rather than snapping back to 1.0x.</li>
 *   <li>Telegraph chain {@code PAW -> THROAT -> SPIT} runs with zero pose blend so the 24-tick paw/throat build-up
 *       and T0 spit release stay crisp and locked to server world time.</li>
 *   <li>{@code BITE} (20t), {@code PAW} (12t), {@code THROAT} (12t), {@code SPIT} (10t), {@code HURT} (8t), and
 *       {@code DEATH} (20t) hold on their final frame with vanilla death roll disabled
 *       ({@link #getDeathMaxRotation(AcidWolfEntity)} returns {@code 0.0F}).</li>
 * </ul>
 */
public final class AcidWolfRenderer extends GeoEntityRenderer<AcidWolfEntity> {
    static final String CONTROLLER_NAME = "body";
    static final double WALK_CYCLE_TICKS = 24.0;
    static final double RUN_CYCLE_TICKS = 12.0;
    static final double WALK_NOMINAL_BLOCKS_PER_TICK = 2.00 / 20.0;
    static final double RUN_NOMINAL_BLOCKS_PER_TICK = 6.00 / 20.0;
    static final double MIN_WALK_RATE = 0.50;
    static final double MAX_WALK_RATE = 2.00;
    static final double MIN_RUN_RATE = 0.55;
    static final double MAX_RUN_RATE = 1.85;
    static final double INTERRUPT_BLEND_TICKS = 2.5;
    static final double THROAT_INTERRUPT_BLEND_TICKS = 2.0;
    static final double LOCOMOTION_BLEND_TICKS = 3.5;

    private static final ResourceLocation MODEL_ID =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "acid_wolf");

    private static final RawAnimation[] CLIPS = buildClips();

    private static RawAnimation[] buildClips() {
        RawAnimation[] clips = new RawAnimation[Motion.values().length];
        clips[Motion.IDLE.ordinal()] = RawAnimation.begin().thenLoop("animation.acid_wolf.idle");
        clips[Motion.WALK.ordinal()] = RawAnimation.begin().thenLoop("animation.acid_wolf.walk");
        clips[Motion.RUN.ordinal()] = RawAnimation.begin().thenLoop("animation.acid_wolf.run");
        clips[Motion.BITE.ordinal()] = holdOnce("animation.acid_wolf.bite");
        clips[Motion.PAW.ordinal()] = holdOnce("animation.acid_wolf.paw");
        clips[Motion.THROAT.ordinal()] = holdOnce("animation.acid_wolf.throat");
        clips[Motion.SPIT.ordinal()] = holdOnce("animation.acid_wolf.spit");
        clips[Motion.HURT.ordinal()] = holdOnce("animation.acid_wolf.hurt");
        clips[Motion.DEATH.ordinal()] = holdOnce("animation.acid_wolf.death");
        return clips;
    }

    private static RawAnimation holdOnce(String clipName) {
        return RawAnimation.begin().then(clipName, Animation.LoopType.HOLD_ON_LAST_FRAME);
    }

    public AcidWolfRenderer(EntityRendererProvider.Context context) {
        super(context, new AcidWolfModel());
        shadowRadius = 0.95F;
    }

    @Override
    protected float getShadowRadius(AcidWolfEntity entity) {
        float scale = entity.getScale();
        return 0.95F * (Float.isFinite(scale) && scale > 0.0F ? scale : 1.0F);
    }

    @Override
    protected float getDeathMaxRotation(AcidWolfEntity entity) {
        return 0.0F;
    }

    static RawAnimation clipFor(Motion phase) {
        return CLIPS[phase.ordinal()];
    }

    static boolean isLooping(Motion phase) {
        return phase == Motion.IDLE || phase == Motion.WALK || phase == Motion.RUN;
    }

    static boolean isSpitSeam(Motion from, Motion to) {
        return (from == Motion.PAW && to == Motion.THROAT)
                || (from == Motion.THROAT && to == Motion.SPIT);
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
        if (isSpitSeam(from, to)) {
            return 0.0;
        }
        if (from == Motion.THROAT && to == Motion.HURT) {
            return THROAT_INTERRUPT_BLEND_TICKS;
        }
        if (to == Motion.HURT || to == Motion.DEATH || to == Motion.BITE || to == Motion.PAW) {
            return INTERRUPT_BLEND_TICKS;
        }
        return LOCOMOTION_BLEND_TICKS;
    }

    static ClockController ensureController(AcidWolfEntity entity, long instanceId) {
        AnimatableManager<AcidWolfEntity> manager =
                entity.getAnimatableInstanceCache().getManagerForId(instanceId);
        AnimationController<?> existing = manager.getAnimationControllers().get(CONTROLLER_NAME);
        if (existing instanceof ClockController controller) {
            return controller;
        }
        ClockController created = new ClockController(entity);
        manager.addController(created);
        return created;
    }

    static final class AcidWolfModel extends DefaultedEntityGeoModel<AcidWolfEntity> {
        AcidWolfModel() {
            super(MODEL_ID, false);
        }

        @Override
        public void handleAnimations(
                AcidWolfEntity entity,
                long instanceId,
                AnimationState<AcidWolfEntity> animationState,
                float partialTick) {
            ensureController(entity, instanceId);
            super.handleAnimations(entity, instanceId, animationState, partialTick);
        }

        @Override
        public void setCustomAnimations(
                AcidWolfEntity entity,
                long instanceId,
                AnimationState<AcidWolfEntity> animationState) {
            super.setCustomAnimations(entity, instanceId, animationState);
            if (entity.level() == null) {
                return;
            }
            AnimatableManager<AcidWolfEntity> manager =
                    entity.getAnimatableInstanceCache().getManagerForId(instanceId);
            AnimationController<?> raw = manager.getAnimationControllers().get(CONTROLLER_NAME);
            if (!(raw instanceof ClockController controller)) {
                return;
            }
            Collection<GeoBone> bones = getAnimationProcessor().getRegisteredBones();
            controller.blender.apply(
                    bones,
                    entity.visualPhase(),
                    entity.motionStartTick(),
                    entity.level().getGameTime(),
                    animationState.getPartialTick());
        }
    }

    static final class ClockController extends AnimationController<AcidWolfEntity> {
        final DemonGeoUtil.PoseBlender<Motion> blender =
                new DemonGeoUtil.PoseBlender<>(AcidWolfRenderer::transitionTicks, null);
        final DemonGeoUtil.LocomotionClock gaitClock = new DemonGeoUtil.LocomotionClock();
        private double sample;
        private Motion observedPhase;
        private long observedStartTick;

        ClockController(AcidWolfEntity entity) {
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
                GeoModel<AcidWolfEntity> model,
                AnimationState<AcidWolfEntity> state,
                Map<String, GeoBone> bones,
                Map<String, BoneSnapshot> snapshots,
                double localTick,
                boolean strict) {
            AcidWolfEntity entity = state.getAnimatable();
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
}
