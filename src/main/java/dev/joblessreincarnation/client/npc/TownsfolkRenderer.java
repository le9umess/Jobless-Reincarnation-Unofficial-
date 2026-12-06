package dev.joblessreincarnation.client.npc;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import yesman.epicfight.client.renderer.EpicFightRenderTypes;

/** Keeps vanilla living-render events, visibility, shadow and name handling for every passer-by. */
public final class TownsfolkRenderer extends HumanoidMobRenderer<TownsfolkEntity, PlayerModel<TownsfolkEntity>> {
    public TownsfolkRenderer(EntityRendererProvider.Context context) {
        super(context, new TownsfolkBodyModel(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
    }

    @Override public ResourceLocation getTextureLocation(TownsfolkEntity entity) { return TownsfolkLook.skin(entity); }

    @Override protected @Nullable RenderType getRenderType(TownsfolkEntity entity, boolean visible, boolean translucent, boolean glowing) {
        RenderType type = visible && !translucent ? RenderType.entityCutoutNoCull(getTextureLocation(entity))
                : super.getRenderType(entity, visible, translucent, glowing);
        return type == null ? null : EpicFightRenderTypes.getTriangulated(type);
    }

    @Override protected void scale(TownsfolkEntity entity, PoseStack poses, float partialTick) {
        float scale = TownsfolkLook.meshScale(entity.role());
        poses.scale(scale, scale, scale);
    }
}
