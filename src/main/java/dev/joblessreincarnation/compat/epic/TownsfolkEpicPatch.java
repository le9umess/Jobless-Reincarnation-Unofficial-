package dev.joblessreincarnation.compat.epic;

import dev.joblessreincarnation.npc.TownsfolkEntity;
import yesman.epicfight.api.animation.Animator;
import yesman.epicfight.api.animation.LivingMotions;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.world.capabilities.entitypatch.Factions;
import yesman.epicfight.world.capabilities.entitypatch.MobPatch;
import yesman.epicfight.world.damagesource.StunType;

/**
 * A passer-by under Epic Fight: Epic Fight's own biped stand and walk, nothing else. The entity keeps its own home
 * and stroll goals, and it is never stunned.
 */
public final class TownsfolkEpicPatch extends MobPatch<TownsfolkEntity> {
    public TownsfolkEpicPatch(TownsfolkEntity entity) { super(entity, Factions.NEUTRAL); }
    @Override protected void initAI() { /* Keep the entity's own goals. */ }
    @Override protected void initAnimator(Animator animator) {
        super.initAnimator(animator);
        animator.addLivingAnimation(LivingMotions.IDLE, Animations.BIPED_IDLE);
        animator.addLivingAnimation(LivingMotions.WALK, Animations.BIPED_WALK);
        animator.addLivingAnimation(LivingMotions.FALL, Animations.BIPED_FALL);
        animator.addLivingAnimation(LivingMotions.MOUNT, Animations.BIPED_MOUNT);
        animator.addLivingAnimation(LivingMotions.DEATH, Animations.EMPTY_ANIMATION);
    }
    @Override public void updateMotion(boolean considerInaction) { commonMobUpdateMotion(considerInaction); }
    @Override public AssetAccessor<? extends StaticAnimation> getHitAnimation(StunType type) { return Animations.BIPED_HIT_SHORT; }
    @Override public boolean applyStun(StunType type, float duration) { return false; }
}
