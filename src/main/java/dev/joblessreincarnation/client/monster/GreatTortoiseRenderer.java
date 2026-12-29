package dev.joblessreincarnation.client.monster;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity;
import dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity.Motion;
import java.util.Collection;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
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
 * Renders {@link GreatTortoiseEntity} from {@code assets/jobless_reincarnation/{geo,animations,textures}/entity/great_tortoise.*}
 * with a single client-owned {@code body} controller reusing {@link DemonGeoUtil}.
 *
 * <p>Rendering guarantees:
 * <ul>
 *   <li>Single adult master rig serves both adult (1.0x, nominal walk {@code 0.50} blocks/s) and common
 *       (0.60x via {@code generic.scale}, nominal walk {@code 0.30} blocks/s) sizes.</li>
 *   <li>{@code WALK} (48t cycle) advances via {@link DemonGeoUtil.LocomotionClock} divided by
 *       {@link GreatTortoiseEntity#getScale()}, combining horizontal translation and foot turning arc
 *       ({@code radius = 2.00 * scale} blocks) via RMS foot speed so in-place turns step without foot slip,
 *       clamping zero speed to {@link #MIN_WALK_RATE}.</li>
 *   <li>No standalone stand-up clip: leaving {@code PEEK} or {@code CLOSED} into {@code IDLE} or {@code WALK}
 *       uses an 8-tick {@link DemonGeoUtil.PoseBlender} rise transition.</li>
 *   <li>{@code RETRACT} (10t), {@code PEEK} (40t), and {@code DEATH} (20t) hold on their final frame with
 *       vanilla death roll disabled ({@link #getDeathMaxRotation(GreatTortoiseEntity)} returns {@code 0.0F}).</li>
 *   <li>When re-entering {@code RETRACT} from {@code PEEK} or {@code CLOSED}, sampling remaps into the
 *       already-retracted tail of {@code retract} ({@code 6.0 -> 10.0} ticks) with a 3.5-tick pose blend so
 *       the shell never pops up or lunges the head forward before closing.</li>
 * </ul>
 */
public final class GreatTortoiseRenderer extends GeoEntityRenderer<GreatTortoiseEntity> {
    static final String CONTROLLER_NAME = "body";
    static final double WALK_CYCLE_TICKS = 48.0;
    static final double WALK_ADULT_NOMINAL_BLOCKS_PER_TICK = 0.50 / 20.0;
    static final double ADULT_FOOT_RADIUS_BLOCKS = 2.00;
    static final double MIN_WALK_RATE = 0.45;
    static final double MAX_WALK_RATE = 3.00;
    static final double RETRACT_DURATION_TICKS = 10.0;
    static final double RETRACT_FROM_SHELL_START_TICK = 6.0;
    static final double STAND_UP_BLEND_TICKS = 8.0;
    static final double RETRACT_BLEND_TICKS = 2.5;
    static final double RETRACT_FROM_SHELL_BLEND_TICKS = 3.5;
    static final double SHELL_SEAM_BLEND_TICKS = 2.0;
    static final double LOCOMOTION_BLEND_TICKS = 4.0;
    static final double DEATH_BLEND_TICKS = 3.0;
    private static final float ADULT_SHADOW_RADIUS = 1.75F;
    private static final float ADULT_CLOSED_SHADOW_RADIUS = 1.80F;

    private static final ResourceLocation MODEL_ID =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "great_tortoise");

    private static final RawAnimation[] CLIPS = buildClips();

    private static RawAnimation[] buildClips() {
        RawAnimation[] clips = new RawAnimation[Motion.values().length];
        clips[Motion.IDLE.ordinal()] = RawAnimation.begin().thenLoop("animation.great_tortoise.idle");
        clips[Motion.WALK.ordinal()] = RawAnimation.begin().thenLoop("animation.great_tortoise.walk");
        clips[Motion.RETRACT.ordinal()] = holdOnce("animation.great_tortoise.retract");
        clips[Motion.CLOSED.ordinal()] = RawAnimation.begin().thenLoop("animation.great_tortoise.closed");
        clips[Motion.PEEK.ordinal()] = holdOnce("animation.great_tortoise.peek");
        clips[Motion.DEATH.ordinal()] = holdOnce("animation.great_tortoise.death");
        return clips;
    }

    private static RawAnimation holdOnce(String clipName) {
        return RawAnimation.begin().then(clipName, Animation.LoopType.HOLD_ON_LAST_FRAME);
    }

    public GreatTortoiseRenderer(EntityRendererProvider.Context context) {
        super(context, new GreatTortoiseModel());
        shadowRadius = ADULT_SHADOW_RADIUS;
    }

    @Override
    protected float getShadowRadius(GreatTortoiseEntity entity) {
        float base = entity.visualPhase() == Motion.CLOSED ? ADULT_CLOSED_SHADOW_RADIUS : ADULT_SHADOW_RADIUS;
        float scale = entity.getScale();
        if (!Float.isFinite(scale) || scale <= 0.0F) {
            scale = entity.isAdultSize() ? 1.0F : 0.60F;
        }
        return base * scale;
    }

    @Override
    protected float getDeathMaxRotation(GreatTortoiseEntity entity) {
        return 0.0F;
    }

    static RawAnimation clipFor(Motion phase) {
        return CLIPS[phase.ordinal()];
    }

    static boolean isLooping(Motion phase) {
        return phase == Motion.IDLE || phase == Motion.WALK || phase == Motion.CLOSED;
    }

    static double effectiveWalkSpeed(
            double linearBlocksPerTick,
            double yawDeltaDegPerTick,
            double entityScale) {
        double lin = Double.isFinite(linearBlocksPerTick) && linearBlocksPerTick > 0.0 ? linearBlocksPerTick : 0.0;
        double safeScale = Double.isFinite(entityScale) && entityScale > 0.0 ? entityScale : 1.0;
        double deg = Double.isFinite(yawDeltaDegPerTick) ? Math.abs(yawDeltaDegPerTick) : 0.0;
        double turnArc = Math.toRadians(deg) * (ADULT_FOOT_RADIUS_BLOCKS * safeScale);
        return Math.hypot(lin, turnArc);
    }

    static double walkPlaybackRate(double horizontalBlocksPerTick, double entityScale) {
        return DemonGeoUtil.gaitPlaybackRate(
                horizontalBlocksPerTick,
                WALK_ADULT_NOMINAL_BLOCKS_PER_TICK,
                entityScale,
                MIN_WALK_RATE,
                MAX_WALK_RATE);
    }

    static double remapRetractSample(double rawSample, boolean fromShell) {
        double clamped = Math.max(0.0, Math.min(RETRACT_DURATION_TICKS, rawSample));
        if (!fromShell) {
            return clamped;
        }
        double progress = clamped / RETRACT_DURATION_TICKS;
        return RETRACT_FROM_SHELL_START_TICK
                + progress * (RETRACT_DURATION_TICKS - RETRACT_FROM_SHELL_START_TICK);
    }

    static double transitionTicks(Motion from, Motion to, boolean startTickChanged) {
        if (from == to) {
            if (!isLooping(to) && startTickChanged) {
                return RETRACT_BLEND_TICKS;
            }
            return 0.0;
        }
        if (to == Motion.DEATH) {
            return DEATH_BLEND_TICKS;
        }
        if ((from == Motion.PEEK || from == Motion.CLOSED || from == Motion.RETRACT)
                && (to == Motion.IDLE || to == Motion.WALK)) {
            return STAND_UP_BLEND_TICKS;
        }
        if ((from == Motion.PEEK || from == Motion.CLOSED) && to == Motion.RETRACT) {
            return RETRACT_FROM_SHELL_BLEND_TICKS;
        }
        if (from == Motion.RETRACT && to == Motion.CLOSED) {
            return SHELL_SEAM_BLEND_TICKS;
        }
        if (to == Motion.RETRACT || to == Motion.PEEK) {
            return RETRACT_BLEND_TICKS;
        }
        return LOCOMOTION_BLEND_TICKS;
    }

    static ClockController ensureController(GreatTortoiseEntity entity, long instanceId) {
        AnimatableManager<GreatTortoiseEntity> manager =
                entity.getAnimatableInstanceCache().getManagerForId(instanceId);
        AnimationController<?> existing = manager.getAnimationControllers().get(CONTROLLER_NAME);
        if (existing instanceof ClockController controller) {
            return controller;
        }
        ClockController created = new ClockController(entity);
        manager.addController(created);
        return created;
    }

    static final class GreatTortoiseModel extends DefaultedEntityGeoModel<GreatTortoiseEntity> {
        GreatTortoiseModel() {
            super(MODEL_ID, false);
        }

        @Override
        public void handleAnimations(
                GreatTortoiseEntity entity,
                long instanceId,
                AnimationState<GreatTortoiseEntity> animationState,
                float partialTick) {
            ensureController(entity, instanceId);
            super.handleAnimations(entity, instanceId, animationState, partialTick);
        }

        @Override
        public void setCustomAnimations(
                GreatTortoiseEntity entity,
                long instanceId,
                AnimationState<GreatTortoiseEntity> animationState) {
            super.setCustomAnimations(entity, instanceId, animationState);
            if (entity.level() == null) {
                return;
            }
            AnimatableManager<GreatTortoiseEntity> manager =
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

    static final class ClockController extends AnimationController<GreatTortoiseEntity> {
        final DemonGeoUtil.PoseBlender<Motion> blender =
                new DemonGeoUtil.PoseBlender<>(GreatTortoiseRenderer::transitionTicks, null);
        final DemonGeoUtil.LocomotionClock gaitClock = new DemonGeoUtil.LocomotionClock();
        private double sample;
        private Motion observedPhase;
        private long observedStartTick;
        private boolean retractFromShell;

        ClockController(GreatTortoiseEntity entity) {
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
                GeoModel<GreatTortoiseEntity> model,
                AnimationState<GreatTortoiseEntity> state,
                Map<String, GeoBone> bones,
                Map<String, BoneSnapshot> snapshots,
                double localTick,
                boolean strict) {
            GreatTortoiseEntity entity = state.getAnimatable();
            Motion phase = entity.visualPhase();
            long startTick = entity.motionStartTick();
            long gameTime = entity.level() != null ? entity.level().getGameTime() : 0L;
            float partialTick = state.getPartialTick();

            if (phase == Motion.RETRACT) {
                if (observedPhase == Motion.PEEK || observedPhase == Motion.CLOSED) {
                    retractFromShell = true;
                } else if (observedPhase == Motion.RETRACT && startTick != observedStartTick) {
                    retractFromShell = true;
                } else if (observedPhase != Motion.RETRACT) {
                    retractFromShell = false;
                }
            } else {
                retractFromShell = false;
            }

            if (phase == Motion.WALK) {
                double dx = entity.getX() - entity.xo;
                double dz = entity.getZ() - entity.zo;
                double linear = Math.hypot(dx, dz);
                double yawDeltaDeg = Math.abs(Mth.wrapDegrees(entity.yBodyRot - entity.yBodyRotO));
                double scale = entity.getScale();
                if (!Double.isFinite(scale) || scale <= 0.0) {
                    scale = entity.isAdultSize() ? 1.0 : 0.60;
                }
                double speed = effectiveWalkSpeed(linear, yawDeltaDeg, scale);
                double rate = walkPlaybackRate(speed, scale);
                sample = gaitClock.advance(phase.ordinal(), WALK_CYCLE_TICKS, gameTime, partialTick, rate);
            } else {
                gaitClock.reset();
                double rawSample = DemonGeoUtil.sampleOneShotTick(gameTime, startTick, partialTick);
                sample = phase == Motion.RETRACT ? remapRetractSample(rawSample, retractFromShell) : rawSample;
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
