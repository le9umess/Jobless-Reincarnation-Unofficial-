package dev.joblessreincarnation.mixin.omen;

import dev.joblessreincarnation.client.omen.TurningPointOmenRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Client-only hook to tint vanilla clouds into murky purple-brown solely while this client's
 * personal 028 sky omen is active. Returns the vanilla Vec3 untouched whenever inactive.
 */
@Mixin(value = ClientLevel.class, remap = false)
public abstract class TurningPointCloudMixin {
    @Inject(method = "getCloudColor", at = @At("RETURN"), cancellable = true, remap = false)
    private void jobless$tintOmenCloudColor(float partialTick, CallbackInfoReturnable<Vec3> cir) {
        Vec3 original = cir.getReturnValue();
        if (original == null) {
            return;
        }
        Vec3 tinted = TurningPointOmenRenderer.tintCloudColor((ClientLevel) (Object) this, partialTick, original);
        if (tinted != original) {
            cir.setReturnValue(tinted);
        }
    }
}
