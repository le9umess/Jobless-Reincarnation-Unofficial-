package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Renders up to four flat-laid cooking items on {@link CampHearthEntity} using exact rotated slot coordinates from
 * 07's {@code hearth-1221/slots.json} (vanilla campfire transform order: translate, Y rotation, X rotation, scale,
 * {@link ItemDisplayContext#FIXED}). Performs zero heap allocations per frame.
 */
public final class CampHearthRenderer implements BlockEntityRenderer<CampHearthEntity> {
    static final int SLOT_COUNT = 4;
    static final float ITEM_SCALE = 0.21875F;
    private static final float PX = 1.0F / 16.0F;

    record SlotPose(float x, float y, float z, float yawDeg, float pitchDeg) {}

    private static SlotPose slot(float px, float py, float pz, float yawDeg, float pitchDeg) {
        return new SlotPose(px * PX, py * PX, pz * PX, yawDeg, pitchDeg);
    }

    private static final SlotPose[] NORTH_SLOTS = {
            slot(13.5F, 7.125F, 10.125F, 180.0F, 90.0F),
            slot(2.5F, 7.125F, 10.125F, 90.0F, 90.0F),
            slot(2.5F, 6.415F, 3.375F, 0.0F, 90.0F),
            slot(13.5F, 6.765F, 3.875F, 270.0F, 90.0F)
    };

    private static final SlotPose[] EAST_SLOTS = {
            slot(5.875F, 7.125F, 13.5F, 90.0F, 90.0F),
            slot(5.875F, 7.125F, 2.5F, 0.0F, 90.0F),
            slot(12.625F, 6.415F, 2.5F, 270.0F, 90.0F),
            slot(12.125F, 6.765F, 13.5F, 180.0F, 90.0F)
    };

    private static final SlotPose[] SOUTH_SLOTS = {
            slot(2.5F, 7.125F, 5.875F, 0.0F, 90.0F),
            slot(13.5F, 7.125F, 5.875F, 270.0F, 90.0F),
            slot(13.5F, 6.415F, 12.625F, 180.0F, 90.0F),
            slot(2.5F, 6.765F, 12.125F, 90.0F, 90.0F)
    };

    private static final SlotPose[] WEST_SLOTS = {
            slot(10.125F, 7.125F, 2.5F, 270.0F, 90.0F),
            slot(10.125F, 7.125F, 13.5F, 180.0F, 90.0F),
            slot(3.375F, 6.415F, 13.5F, 90.0F, 90.0F),
            slot(3.875F, 6.765F, 2.5F, 0.0F, 90.0F)
    };

    private final ItemRenderer itemRenderer;

    public CampHearthRenderer(BlockEntityRendererProvider.Context context) {
        this.itemRenderer = context.getItemRenderer();
    }

    static SlotPose[] slotsFor(Direction facing) {
        return switch (facing) {
            case EAST -> EAST_SLOTS;
            case SOUTH -> SOUTH_SLOTS;
            case WEST -> WEST_SLOTS;
            default -> NORTH_SLOTS;
        };
    }

    @Override
    public void render(
            CampHearthEntity entity,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource buffers,
            int packedLight,
            int packedOverlay) {
        var state = entity.getBlockState();
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                : Direction.NORTH;
        SlotPose[] slots = slotsFor(facing);
        int seed = (int) entity.getBlockPos().asLong();

        for (int i = 0; i < SLOT_COUNT; i++) {
            ItemStack item = entity.food(i);
            if (item == null || item.isEmpty()) {
                continue;
            }
            SlotPose pose = slots[i];
            poseStack.pushPose();
            try {
                poseStack.translate(pose.x, pose.y, pose.z);
                poseStack.mulPose(Axis.YP.rotationDegrees(pose.yawDeg));
                poseStack.mulPose(Axis.XP.rotationDegrees(pose.pitchDeg));
                poseStack.scale(ITEM_SCALE, ITEM_SCALE, ITEM_SCALE);
                itemRenderer.renderStatic(
                        item,
                        ItemDisplayContext.FIXED,
                        packedLight,
                        packedOverlay,
                        poseStack,
                        buffers,
                        entity.getLevel(),
                        seed + i);
            } finally {
                poseStack.popPose();
            }
        }
    }
}
