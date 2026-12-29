package dev.joblessreincarnation.client.monster;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.SpiralCarabidEntity;
import dev.joblessreincarnation.encounter.SpiralCarabidEntity.Motion;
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
 * Renders {@link SpiralCarabidEntity} from {@code assets/jobless_reincarnation/{geo,animations,textures}/entity/spiral_carabid.*}
 * at scale 1.0 with a single client-owned {@code body} controller.
 *
 * <p>Rendering guarantees:
 * <ul>
 *   <li>One-shot clips ({@code MOLT} 32t, {@code HURT} 6t, {@code DEATH} 16t) lock to server world time and hold on
 *       their final frame, with vanilla death roll disabled ({@link #getDeathMaxRotation(SpiralCarabidEntity)} returns {@code 0.0F}).</li>
 *   <li>Leaving {@code MOLT} early (before tick 31.5) immediately hides {@code exuvia} until a fresh {@code MOLT}
 *       starts, and {@link DemonGeoUtil.PoseBlender} excludes {@code exuvia} from all bone blends.</li>
 *   <li>{@code SCURRY} (8t tripod cycle, nominal {@code 0.75} blocks/s) uses a speed-matched phase clock that clamps
 *       zero speed to {@link #MIN_SCURRY_RATE} rather than snapping back to 1.0x.</li>
 * </ul>
 */
public final class SpiralCarabidRenderer extends GeoEntityRenderer<SpiralCarabidEntity> {
    static final String CONTROLLER_NAME = "body";
    static final String EXUVIA_BONE = "exuvia";
    static final double IDLE_CYCLE_TICKS = 40.0;
    static final double SCURRY_CYCLE_TICKS = 8.0;
    static final double MOLT_COMPLETE_TICKS = 31.5;
    static final double NOMINAL_BLOCKS_PER_TICK = 0.75 / 20.0;
    static final double MIN_SCURRY_RATE = 0.65;
    static final double MAX_SCURRY_RATE = 2.25;
    static final double INTERRUPT_BLEND_TICKS = 2.5;
    static final double LOCOMOTION_BLEND_TICKS = 3.0;

    private static final ResourceLocation MODEL_ID =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "spiral_carabid");

    private static final RawAnimation[] CLIPS = buildClips();

    private static RawAnimation[] buildClips() {
        RawAnimation[] clips = new RawAnimation[Motion.values().length];
        clips[Motion.IDLE.ordinal()] = RawAnimation.begin().thenLoop("animation.spiral_carabid.idle");
        clips[Motion.SCURRY.ordinal()] = RawAnimation.begin().thenLoop("animation.spiral_carabid.scurry");
        clips[Motion.MOLT.ordinal()] = holdOnce("animation.spiral_carabid.molt");
        clips[Motion.HURT.ordinal()] = holdOnce("animation.spiral_carabid.hurt");
        clips[Motion.DEATH.ordinal()] = holdOnce("animation.spiral_carabid.death");
        return clips;
    }

    private static RawAnimation holdOnce(String clipName) {
        return RawAnimation.begin().then(clipName, Animation.LoopType.HOLD_ON_LAST_FRAME);
    }

    public SpiralCarabidRenderer(EntityRendererProvider.Context context) {
        super(context, new SpiralCarabidModel());
        shadowRadius = 0.34F;
    }

    @Override
    protected float getShadowRadius(SpiralCarabidEntity entity) {
        return entity.visualPhase() == Motion.DEATH ? 0.30F : 0.34F;
    }

    @Override
    protected float getDeathMaxRotation(SpiralCarabidEntity entity) {
        return 0.0F;
    }

    static RawAnimation clipFor(Motion phase) {
        return CLIPS[phase.ordinal()];
    }

    static boolean isLooping(Motion phase) {
        return phase == Motion.IDLE || phase == Motion.SCURRY;
    }

    static double scurryPlaybackRate(double horizontalBlocksPerTick) {
        return DemonGeoUtil.gaitPlaybackRate(
                horizontalBlocksPerTick, NOMINAL_BLOCKS_PER_TICK, 1.0, MIN_SCURRY_RATE, MAX_SCURRY_RATE);
    }

    static double transitionTicks(Motion from, Motion to, boolean startTickChanged) {
        if (from == to) {
            if ((to == Motion.HURT || to == Motion.MOLT) && startTickChanged) {
                return INTERRUPT_BLEND_TICKS;
            }
            return 0.0;
        }
        if (to == Motion.HURT || to == Motion.DEATH) {
            return INTERRUPT_BLEND_TICKS;
        }
        if (from == Motion.MOLT && to == Motion.SCURRY) {
            return INTERRUPT_BLEND_TICKS;
        }
        return LOCOMOTION_BLEND_TICKS;
    }

    static ClockController ensureController(SpiralCarabidEntity entity, long instanceId) {
        AnimatableManager<SpiralCarabidEntity> manager =
                entity.getAnimatableInstanceCache().getManagerForId(instanceId);
        AnimationController<?> existing = manager.getAnimationControllers().get(CONTROLLER_NAME);
        if (existing instanceof ClockController controller) {
            return controller;
        }
        ClockController created = new ClockController(entity);
        manager.addController(created);
        return created;
    }

    static final class SpiralCarabidModel extends DefaultedEntityGeoModel<SpiralCarabidEntity> {
        SpiralCarabidModel() {
            super(MODEL_ID, false);
        }

        @Override
        public void handleAnimations(
                SpiralCarabidEntity entity,
                long instanceId,
                AnimationState<SpiralCarabidEntity> animationState,
                float partialTick) {
            ensureController(entity, instanceId);
            super.handleAnimations(entity, instanceId, animationState, partialTick);
        }

        @Override
        public void setCustomAnimations(
                SpiralCarabidEntity entity,
                long instanceId,
                AnimationState<SpiralCarabidEntity> animationState) {
            super.setCustomAnimations(entity, instanceId, animationState);
            if (entity.level() == null) {
                return;
            }
            AnimatableManager<SpiralCarabidEntity> manager =
                    entity.getAnimatableInstanceCache().getManagerForId(instanceId);
            AnimationController<?> raw = manager.getAnimationControllers().get(CONTROLLER_NAME);
            if (!(raw instanceof ClockController controller)) {
                return;
            }
            Motion phase = entity.visualPhase();
            long startTick = entity.motionStartTick();
            long gameTime = entity.level().getGameTime();
            float partialTick = animationState.getPartialTick();

            Collection<GeoBone> bones = getAnimationProcessor().getRegisteredBones();
            controller.blender.apply(bones, phase, startTick, gameTime, partialTick);

            double moltTick = phase == Motion.MOLT
                    ? DemonGeoUtil.sampleOneShotTick(gameTime, startTick, partialTick)
                    : 0.0;
            boolean hideExuvia = controller.exuviaGuard.shouldHide(phase, startTick, moltTick);
            GeoBone exuvia = getAnimationProcessor().getBone(EXUVIA_BONE);
            if (exuvia != null) {
                exuvia.setHidden(hideExuvia);
            }
        }
    }

    static final class ClockController extends AnimationController<SpiralCarabidEntity> {
        final DemonGeoUtil.PoseBlender<Motion> blender =
                new DemonGeoUtil.PoseBlender<>(SpiralCarabidRenderer::transitionTicks, EXUVIA_BONE);
        final ExuviaGuard exuviaGuard = new ExuviaGuard();
        final DemonGeoUtil.LocomotionClock gaitClock = new DemonGeoUtil.LocomotionClock();
        private double sample;
        private Motion observedPhase;
        private long observedStartTick;

        ClockController(SpiralCarabidEntity entity) {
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
                GeoModel<SpiralCarabidEntity> model,
                AnimationState<SpiralCarabidEntity> state,
                Map<String, GeoBone> bones,
                Map<String, BoneSnapshot> snapshots,
                double localTick,
                boolean strict) {
            SpiralCarabidEntity entity = state.getAnimatable();
            Motion phase = entity.visualPhase();
            long startTick = entity.motionStartTick();
            long gameTime = entity.level() != null ? entity.level().getGameTime() : 0L;
            float partialTick = state.getPartialTick();

            if (phase == Motion.SCURRY) {
                double dx = entity.getX() - entity.xo;
                double dz = entity.getZ() - entity.zo;
                double rate = scurryPlaybackRate(Math.hypot(dx, dz));
                sample = gaitClock.advance(phase.ordinal(), SCURRY_CYCLE_TICKS, gameTime, partialTick, rate);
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
     * Tracks molt completion and hides {@code exuvia} immediately whenever {@code MOLT} exits before
     * {@link #MOLT_COMPLETE_TICKS}. Keeps {@code exuvia} hidden until a fresh {@code MOLT} starts.
     */
    static final class ExuviaGuard {
        private Motion lastPhase;
        private long lastMoltStartTick;
        private double lastMoltTick;
        private boolean hiddenByEarlyExit;

        boolean shouldHide(Motion phase, long startTick, double moltElapsedTick) {
            if (phase == Motion.MOLT) {
                if (lastPhase != Motion.MOLT || startTick != lastMoltStartTick) {
                    hiddenByEarlyExit = false;
                    lastMoltStartTick = startTick;
                    lastMoltTick = moltElapsedTick;
                } else {
                    lastMoltTick = Math.max(lastMoltTick, moltElapsedTick);
                }
                lastPhase = Motion.MOLT;
                return false;
            }

            if (lastPhase == Motion.MOLT && lastMoltTick < MOLT_COMPLETE_TICKS) {
                hiddenByEarlyExit = true;
            }
            lastPhase = phase;
            return hiddenByEarlyExit;
        }
    }
}
