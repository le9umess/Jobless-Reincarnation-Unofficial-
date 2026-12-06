package dev.joblessreincarnation.mixin.camera;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import yesman.epicfight.client.events.engine.RenderEngine;

/**
 * While Punchy draws the first-person arms, Epic Fight must not take the first-person hands over as well. Its hand
 * handler asks the player's "First-person Model" setting here, and that read sees "off". The setting itself (and
 * Epic Fight's in-memory copy of it) is never written, so Epic Fight's settings screen saves the player's own choice.
 */
@Mixin(value = RenderEngine.class, remap = false)
abstract class FirstPersonModelRenderEngineMixin {
    @ModifyExpressionValue(method = "epicfight$renderHand(Lnet/neoforged/neoforge/client/event/RenderHandEvent;)V",
            at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
                    target = "Lyesman/epicfight/config/ClientConfig;enableAnimatedFirstPersonModel:Z"))
    private boolean jobless$firstPersonModelForHands(boolean player) {
        return player && !PunchyFirstPerson.drawsFirstPersonArms();
    }
}
