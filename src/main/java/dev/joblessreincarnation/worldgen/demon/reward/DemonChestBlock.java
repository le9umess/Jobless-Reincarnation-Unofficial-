package dev.joblessreincarnation.worldgen.demon.reward;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** Single-block MODEL in every state. Only the fourth model has the locked property. */
class DemonChestBlock extends BaseEntityBlock {
    static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    static final BooleanProperty LOCKED = BlockStateProperties.LOCKED;
    private final double height;

    DemonChestBlock(Properties properties, double height) {
        super(properties);
        this.height = height;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(OPEN, false));
    }

    @Override protected MapCodec<? extends DemonChestBlock> codec() {
        return simpleCodec(p -> new DemonChestBlock(p, height));
    }

    static final class Clasp extends DemonChestBlock {
        Clasp(Properties properties) {
            super(properties, 9.375);
            registerDefaultState(defaultBlockState().setValue(LOCKED, true));
        }

        @Override protected MapCodec<Clasp> codec() { return simpleCodec(Clasp::new); }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LOCKED);
        }
    }

    static boolean sealed(BlockState state) {
        return state.hasProperty(LOCKED) && state.getValue(LOCKED);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        // BlockItem can apply state components after getStateForPlacement. Never import a viewer or an unsealed clasp.
        var placed = defaultBlockState().setValue(FACING, state.getValue(FACING));
        if (!level.isClientSide && state != placed) level.setBlock(pos, placed, Block.UPDATE_ALL);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    // Conservative closed envelope, with the hinge at the back. Opening cannot lift a standing player.
    private VoxelShape envelope(BlockState state, boolean open) {
        double top = open ? 15.75 : sealed(state) ? 10.4 : height;
        double back = open ? 15.75 : 12.75;
        return switch (state.getValue(FACING)) {
            case NORTH -> box(.4, 0, 1.45, 15.6, top, back);
            case EAST -> box(16 - back, 0, .4, 14.55, top, 15.6);
            case SOUTH -> box(.4, 0, 16 - back, 15.6, top, 14.55);
            case WEST -> box(1.45, 0, .4, back, top, 15.6);
            default -> throw new IllegalStateException("Vertical chest facing");
        };
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return envelope(state, state.getValue(OPEN) && !sealed(state));
    }

    @Override protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return envelope(state, false);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DemonChestEntity(pos, state);
    }

    @Override protected @Nullable MenuProvider getMenuProvider(BlockState state, Level level, BlockPos pos) {
        return sealed(state) ? null : super.getMenuProvider(state, level, pos);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                          Player player, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (sealed(state)) {
            player.displayClientMessage(Component.translatable("message.jobless_reincarnation.guard.challenge_required"), true);
        } else if (level.getBlockState(pos.above()).isRedstoneConductor(level, pos.above())) {
            player.displayClientMessage(Component.translatable("message.jobless_reincarnation.demon_chest.blocked"), true);
        } else if (level.getBlockEntity(pos) instanceof DemonChestEntity box) {
            player.openMenu(box);
        }
        return InteractionResult.CONSUME;
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.getBlockEntity(pos) instanceof DemonChestEntity box) box.recheck();
    }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !sealed(state)) Containers.dropContentsOnDestroy(state, next, level, pos);
        super.onRemove(state, level, pos, next, moving);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        // A portable clasp would relock far away from the site that can release it.
        if (state.hasProperty(LOCKED) || params.getOptionalParameter(LootContextParams.BLOCK_ENTITY)
                instanceof DemonChestEntity box && box.restricted()) return List.of();
        return List.of(new ItemStack(this));
    }

    private static boolean guarded(BlockState state, BlockGetter level, BlockPos pos) {
        if (sealed(state)) return true;
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return true;
            level = chunk;
        }
        return level.getBlockEntity(pos) instanceof DemonChestEntity box && box.guardBreak();
    }

    @Override protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
        if (!level.isClientSide && guarded(state, level, pos)) {
            player.displayClientMessage(Component.translatable(state.hasProperty(LOCKED)
                    ? "message.jobless_reincarnation.guard.challenge_required"
                    : "message.jobless_reincarnation.demon_chest.open_first"), true);
        }
    }

    @Override protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return guarded(state, level, pos) ? 0 : super.getDestroyProgress(state, player, level, pos);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos,
                                                  Player player, boolean harvest, FluidState fluid) {
        return !guarded(state, level, pos) && super.onDestroyedByPlayer(state, level, pos, player, harvest, fluid);
    }

    @Override public boolean canEntityDestroy(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
        return !guarded(state, level, pos) && super.canEntityDestroy(state, level, pos, entity);
    }

    @Override public float getExplosionResistance(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
        return guarded(state, level, pos) ? 3600000.0F : super.getExplosionResistance(state, level, pos, explosion);
    }

    @Override public boolean canDropFromExplosion(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
        return !guarded(state, level, pos) && super.canDropFromExplosion(state, level, pos, explosion);
    }

    @Override protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                             BiConsumer<ItemStack, BlockPos> drops) {
        if (!guarded(state, level, pos)) super.onExplosionHit(state, level, pos, explosion, drops);
    }

    @Override public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {
        if (!guarded(state, level, pos)) super.onBlockExploded(state, level, pos, explosion);
    }

    @Override public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        lines.add(Component.translatable("tooltip." + getDescriptionId().substring("block.".length()))
                .withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(false)));
    }
}
