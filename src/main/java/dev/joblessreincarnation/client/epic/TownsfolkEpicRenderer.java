package dev.joblessreincarnation.client.epic;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.joblessreincarnation.client.npc.TownsfolkLook;
import dev.joblessreincarnation.client.npc.TownsfolkRenderer;
import dev.joblessreincarnation.compat.epic.TownsfolkEpicPatch;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.EntityType;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.client.mesh.HumanoidMesh;
import yesman.epicfight.client.renderer.patched.entity.PHumanoidRenderer;

/**
 * Epic Fight selects the role mesh per entity and uses the original renderer for its matching skin.
 */
public final class TownsfolkEpicRenderer extends PHumanoidRenderer<TownsfolkEntity, TownsfolkEpicPatch, PlayerModel<TownsfolkEntity>,
        TownsfolkRenderer, HumanoidMesh> {
    public TownsfolkEpicRenderer(EntityRendererProvider.Context context, EntityType<?> type) {
        super(TownsfolkLook.mesh(TownsfolkEntity.Role.MAN), context, type);
    }

    @Override public AssetAccessor<HumanoidMesh> getMeshProvider(TownsfolkEpicPatch patch) {
        return TownsfolkLook.mesh(patch.getOriginal().role());
    }

    @Override public void mulPoseStack(PoseStack poses, Armature armature, TownsfolkEntity entity, TownsfolkEpicPatch patch, float partialTick) {
        super.mulPoseStack(poses, armature, entity, patch, partialTick);
        float scale = TownsfolkLook.meshScale(entity.role());
        if (scale != 1.0F) poses.scale(scale, scale, scale);
    }
}
