package dev.joblessreincarnation.mixin.camera;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import yesman.epicfight.client.world.capabilites.entitypatch.player.LocalPlayerPatch;

/**
 * While Punchy draws the first-person arms, Epic Fight must not take the local player's first-person rendering over.
 * It asks the player's "First-person Model" setting here, and that read sees "off". The setting itself is never
 * written; see FirstPersonModelRenderEngineMixin.
 */
@Mixin(value = LocalPlayerPatch.class, remap = false)
abstract class FirstPersonModelPlayerPatchMixin {
    @ModifyExpressionValue(method = "overrideRender()Z", at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
            target = "Lyesman/epicfight/config/ClientConfig;enableAnimatedFirstPersonModel:Z"))
    private boolean jobless$firstPersonModelForBody(boolean player) {
        return player && !PunchyFirstPerson.drawsFirstPersonArms();
    }
}
