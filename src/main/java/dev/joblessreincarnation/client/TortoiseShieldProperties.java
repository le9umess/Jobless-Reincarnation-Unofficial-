package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.gear.WastelandGear;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/** Match the vanilla shield's visual use state, including a shield in the other hand. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TortoiseShieldProperties {
    private TortoiseShieldProperties() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            // Only the active stack may rise. The delayed physical block is still ShieldItem's job.
            ItemProperties.register(WastelandGear.get("tortoise_shield"), ResourceLocation.withDefaultNamespace("blocking"),
                    (stack, level, holder, seed) -> holder != null && holder.isUsingItem()
                            && holder.getUseItem() == stack ? 1.0F : 0.0F);
        });
    }
}
