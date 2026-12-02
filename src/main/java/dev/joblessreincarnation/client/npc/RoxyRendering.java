package dev.joblessreincarnation.client.npc;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.client.epic.NpcEyes;
import dev.joblessreincarnation.client.epic.RoxyEpicRenderer;
import dev.joblessreincarnation.compat.epic.RoxyEpicPatch;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import java.util.List;
import java.util.function.Function;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animation.Animation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.loading.json.raw.ModelProperties;
import software.bernie.geckolib.model.GeoModel;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

/** Gecko hosts its cancellable render event, nameplate and leash. Both body paths draw Roxy's production mesh. */
public final class RoxyRendering {
    public static final float SCALE = 0.79F;
    private static final RoxyEpicRenderer PORTRAIT = new RoxyEpicRenderer();

    /** Draw only the production body and optional staff, with a rig reserved for GUI portraits. */
    public static void drawPortrait(RoxyTutorEntity tutor, PoseStack poses, MultiBufferSource buffers, boolean staff) {
        poses.pushPose();
        try {
            poses.scale(SCALE, SCALE, SCALE);
            PORTRAIT.drawPortrait(tutor, poses, buffers, staff);
        } finally {
            poses.popPose();
        }
    }

    public static NpcGeoRenderer<RoxyTutorEntity> create(EntityRendererProvider.Context context) {
        return new Host<RoxyTutorEntity>(context, null).withNameTagClearance(2.15F);
    }

    public static <T extends LivingEntity & GeoAnimatable> NpcGeoRenderer<T> preview(
            EntityRendererProvider.Context context, Function<T,String> clip) {
        return new Host<>(context, clip).withNameTagClearance(2.15F);
    }

    private static final class Host<T extends LivingEntity & GeoAnimatable> extends NpcGeoRenderer<T> {
        private final RoxyEpicRenderer body = new RoxyEpicRenderer();
        private final @Nullable Function<T,String> previewClip;

        Host(EntityRendererProvider.Context context, @Nullable Function<T,String> previewClip) {
            super(context, new EventModel<>(), SCALE);
            this.previewClip = previewClip;
        }

        @Override public void actuallyRender(PoseStack poses, T entity, BakedGeoModel eventModel, @Nullable RenderType type,
                MultiBufferSource buffers, @Nullable VertexConsumer consumer, boolean reRender, float partial,
                int light, int overlay, int color) {
            if (reRender) return;
            // Gecko calls this only after an uncancelled Entity.Pre. If Epic cancelled it,
            // the registered RoxyEpicRenderer already drew the same mesh in that event.
            RoxyEpicPatch patch = entity instanceof RoxyTutorEntity tutor
                    ? EpicFightCapabilities.getEntityPatch(tutor, RoxyEpicPatch.class) : null;
            body.drawBody(entity, patch, previewClip == null ? null : previewClip.apply(entity), buffers, poses, light, partial);
        }
    }

    /** Gecko's Pre/Post events require a BakedGeoModel. This carrier has no renderable cubes
     * or held-item layers. Resource queries identify the actual production assets. */
    private static final class EventModel<T extends LivingEntity & GeoAnimatable> extends GeoModel<T> {
        private static final BakedGeoModel EVENT = new BakedGeoModel(List.of(), new ModelProperties(
                null, null, null, null, null, null, null, null, null, null,
                "geometry.roxy_epic_v01", null, 128, 256, null, null, null));
        @Override public ResourceLocation getModelResource(T entity) { return RoxyEpicRenderer.MESH_FILE; }
        @Override public ResourceLocation getTextureResource(T entity) { return NpcEyes.ROXY.skin(entity); }
        @Override public ResourceLocation getAnimationResource(T entity) { return RoxyEpicRenderer.IDLE_FILE; }
        @Override public BakedGeoModel getBakedModel(ResourceLocation location) { return EVENT; }
        @Override public @Nullable Animation getAnimation(T entity, String name) { return null; }
    }

    private RoxyRendering() {}
}
