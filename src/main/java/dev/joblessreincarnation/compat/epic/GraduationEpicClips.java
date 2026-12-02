package dev.joblessreincarnation.compat.epic;

import yesman.epicfight.api.animation.AnimationManager.AnimationAccessor;
import yesman.epicfight.api.animation.AnimationManager.AnimationBuilder;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.MovementAnimation;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.gameasset.Armatures;

/**
 * Registered on both peers like the existing NPC clips; the client samples them with the public
 * scene clock.
 */
public final class GraduationEpicClips {
    public static AnimationAccessor<StaticAnimation> tether, chant, heal;
    public static AnimationAccessor<MovementAnimation> panicRun;

    static void register(AnimationBuilder builder) {
        tether =
                builder.nextAccessor(
                        "v02/roxy/tether",
                        key -> new StaticAnimation(.15F, false, key, Armatures.BIPED)
                                .addProperty(StaticAnimationProperty.FIXED_HEAD_ROTATION, true));
        chant =
                builder.nextAccessor(
                        "v02/roxy/chant",
                        key -> new StaticAnimation(.4F, true, key, Armatures.BIPED)
                                .addProperty(StaticAnimationProperty.FIXED_HEAD_ROTATION, true));
        panicRun =
                builder.nextAccessor(
                        "v02/roxy/panic_run",
                        key -> new MovementAnimation(.15F, true, key, Armatures.BIPED));
        heal =
                builder.nextAccessor(
                        "v02/roxy/heal",
                        key -> new StaticAnimation(.35F, true, key, Armatures.BIPED)
                                .addProperty(StaticAnimationProperty.FIXED_HEAD_ROTATION, true));
    }

    private GraduationEpicClips() {}
}
