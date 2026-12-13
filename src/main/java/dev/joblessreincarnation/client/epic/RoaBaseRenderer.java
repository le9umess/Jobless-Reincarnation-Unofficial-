package dev.joblessreincarnation.client.epic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.RoaActor;
import yesman.epicfight.client.renderer.entity.NoopLivingEntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/** The Epic Fight entry point publishes the living pre-render event used by V02NpcRenderer. */
public final class RoaBaseRenderer extends NoopLivingEntityRenderer<RoaActor> {
    public RoaBaseRenderer(EntityRendererProvider.Context context) {
        super(context, .38F);
    }
    @Override public ResourceLocation getTextureLocation(RoaActor entity) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
                "textures/entity/" + (entity.isEris() ? "eris" : "ghislaine") + "_roa_epic.png");
    }
}
