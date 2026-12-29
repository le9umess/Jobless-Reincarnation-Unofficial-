package dev.joblessreincarnation.mixin.omen;

import dev.joblessreincarnation.client.omen.TurningPointOmenRenderer;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.client.turn.TurningPointEffects;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hands a shader pack the sky colour of the omen and the turning point. Complementary works out its whole sky, the fog and the
 * daylight from this one colour, so all of them turn together. With no pack on, the vanilla colour is returned untouched.
 */
@Mixin(value = ClientLevel.class, remap = false)
public abstract class OmenSkyColorMixin {
    @Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true, remap = false)
    private void jobless$tintSkyColor(Vec3 position, float partialTick, CallbackInfoReturnable<Vec3> cir) {
        if (!ShaderPacks.active()) return;
        ClientLevel level = (ClientLevel) (Object) this;
        Vec3 vanilla = cir.getReturnValue();
        Vec3 tinted = TurningPointEffects.tintSkyColor(level, partialTick, TurningPointOmenRenderer.tintSkyColor(level, partialTick, vanilla));
        if (tinted != vanilla) cir.setReturnValue(tinted);
    }
}
