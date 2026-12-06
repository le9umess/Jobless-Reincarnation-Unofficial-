package dev.joblessreincarnation.mixin.camera;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Epic Fight's bridge to tr7zw's First-person Model mod, which is loaded only when that mod is installed, asks the
 * player's "First-person Model" setting once more: whether to hold that mod back. While Punchy draws the arms the read
 * sees "off", as the other two reads do, so that combination looks as it did when the setting itself was forced off.
 * The target is an anonymous class of Epic Fight 21.17.3.1, hence the name and require = 0.
 */
@Mixin(targets = "yesman.epicfight.compat.firstperson.FirstPersonCompat$1", remap = false)
abstract class FirstPersonModelCompatMixin {
    @ModifyExpressionValue(method = "preventFirstperson()Z", require = 0, at = @At(value = "FIELD",
            opcode = Opcodes.GETSTATIC, target = "Lyesman/epicfight/config/ClientConfig;enableAnimatedFirstPersonModel:Z"))
    private boolean jobless$firstPersonModelForCompat(boolean player) {
        return player && !PunchyFirstPerson.drawsFirstPersonArms();
    }
}
