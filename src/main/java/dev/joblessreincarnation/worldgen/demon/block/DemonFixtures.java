package dev.joblessreincarnation.worldgen.demon.block;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.roa.JourneyCamp;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.KeepsakeEntity;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.gear.FoldingLadderItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.Nullable;

/** Physical blocks used by the Demon Continent structures. */
public final class DemonFixtures {
    private static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    private static final BooleanProperty LIT = BlockStateProperties.LIT;
    private static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    private static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final EnumProperty<AttachFace> FACE = BlockStateProperties.ATTACH_FACE;
    private static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    private static final EnumProperty<StairsShape> SHAPE = BlockStateProperties.STAIRS_SHAPE;
    public static final EnumProperty<RackState> RACK_STATE = EnumProperty.create("state", RackState.class);

    private DemonFixtures() {}

    public enum RackState implements StringRepresentable {
        EMPTY("empty"), MEAT("meat"), WOOD("wood"), WET("wet"), DRY("dry");
        private final String name;
        RackState(String name) { this.name = name; }
        @Override public String getSerializedName() { return name; }
    }

    public static Block create(String id) {
        return switch (id) {
            case "tooth_flower" -> new ToothFlower(properties(MapColor.PLANT, SoundType.GRASS, 0)
                    .noCollission().pushReaction(PushReaction.DESTROY));
            case "directional_mine_lamp" -> new MineLamp(properties(MapColor.METAL, SoundType.LANTERN, 1.5F)
                    .lightLevel(s -> s.getValue(LIT) ? 12 : 0));
            case "camp_stone_hearth" -> new Hearth(properties(MapColor.STONE, SoundType.STONE, 2)
                    .lightLevel(s -> s.getValue(LIT) && !s.getValue(WATERLOGGED) ? 13 : 0)
                    .pushReaction(PushReaction.DESTROY));
            case "drying_rack" -> new Rack(properties(MapColor.WOOD, SoundType.WOOD, 1));
            case "ochre_iron_ladder" -> new FoldingLadderItem.Section(properties(MapColor.WOOD, SoundType.LADDER, .8F));
            case "trestle_support" -> new Trestle(properties(MapColor.WOOD, SoundType.WOOD, 2));
            case "carved_bone_signpost" -> new BoneSign(properties(MapColor.SAND, SoundType.BONE_BLOCK, 1));
            case "spiral_wall_panel" -> new WallPanel(properties(MapColor.SAND, SoundType.STONE, 1.5F));
            case "giant_shell_ridge" -> new Ridge(properties(MapColor.TERRACOTTA_BROWN, SoundType.BONE_BLOCK, 2));
            case "giant_shell_eave" -> new Eave(properties(MapColor.TERRACOTTA_BROWN, SoundType.BONE_BLOCK, 2));
            default -> throw new IllegalArgumentException("Unknown demon fixture: " + id);
        };
    }

    /** Independently registered variants that preserve a keepsake mark. */
    public static Block keepsake(String id) {
        return switch (id) {
            case "island_relief" -> new Relief(properties(MapColor.SAND, SoundType.STONE, 1.5F)
                    .pushReaction(PushReaction.BLOCK));
            case "commemorative_mine_lamp" -> new MemorialLamp(properties(MapColor.METAL, SoundType.LANTERN, 1.5F)
                    .lightLevel(s -> s.getValue(LIT) ? 12 : 0).pushReaction(PushReaction.BLOCK));
            default -> throw new IllegalArgumentException("Unknown keepsake: " + id);
        };
    }

    private static BlockBehaviour.Properties properties(MapColor color, SoundType sound, float hardness) {
        return BlockBehaviour.Properties.of().mapColor(color).sound(sound).strength(hardness).noOcclusion();
    }

    private static final class ToothFlower extends Block {
        private static final MapCodec<ToothFlower> CODEC = simpleCodec(ToothFlower::new);
        private static final int RELEASE_DELAY = 12;

        ToothFlower(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(OPEN, false));
        }

        @Override protected MapCodec<ToothFlower> codec() { return CODEC; }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(OPEN);
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(OPEN) ? DemonFixtureShapes.FLOWER_OPEN : DemonFixtureShapes.FLOWER_CLOSED;
        }

        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            BlockPos soil = pos.below();
            return level.getBlockState(soil).is(Blocks.FARMLAND) || canSupportCenter(level, soil, Direction.UP);
        }

        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                    LevelAccessor level, BlockPos pos, BlockPos other) {
            if (side == Direction.DOWN && !state.canSurvive(level, pos)) return Blocks.AIR.defaultBlockState();
            return super.updateShape(state, side, neighbor, level, pos, other);
        }

        private static boolean trips(Entity entity) {
            return entity instanceof LivingEntity && entity.isAlive() && !entity.isSpectator() && !entity.isIgnoringBlockTriggers();
        }

        private void switchPetals(ServerLevel level, BlockPos pos, BlockState state, boolean open) {
            if (level.setBlock(pos, state.setValue(OPEN, open), UPDATE_CLIENTS)) {
                level.playSound(null, pos, SoundEvents.AZALEA_LEAVES_STEP, SoundSource.BLOCKS, .24F, open ? 1.3F : .92F);
            }
        }

        @Override protected void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
            if (level instanceof ServerLevel server && !state.getValue(OPEN) && trips(entity)) {
                switchPetals(server, pos, state, true);
                server.scheduleTick(pos, this, RELEASE_DELAY);
            }
        }

        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            if (level instanceof ServerLevel server && state.getValue(OPEN) && !old.is(this)) {
                server.scheduleTick(pos, this, RELEASE_DELAY);
            }
        }

        @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (!state.getValue(OPEN)) return;
            if (level.getEntitiesOfClass(LivingEntity.class, new AABB(pos).inflate(.06, 0, .06), ToothFlower::trips).isEmpty()) {
                switchPetals(level, pos, state, false);
            } else {
                level.scheduleTick(pos, this, RELEASE_DELAY);
            }
        }
    }

    /** The water bit is orthogonal to every model selector, like a vanilla ladder. */
    private abstract static class WaterFixture extends Block implements SimpleWaterloggedBlock {
        WaterFixture(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(WATERLOGGED, false));
        }

        @Override protected abstract MapCodec<? extends WaterFixture> codec();
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(WATERLOGGED);
        }

        protected BlockState select(BlockPlaceContext context) { return defaultBlockState(); }
        protected BlockState whenWet(BlockState state) { return state; }

        @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            BlockState state = select(context);
            if (context.getLevel().getFluidState(pos).getType() == Fluids.WATER) {
                state = whenWet(state.setValue(WATERLOGGED, true));
            }
            return state.canSurvive(context.getLevel(), pos) ? state : null;
        }

        @Override public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
            return SimpleWaterloggedBlock.super.placeLiquid(level, pos, whenWet(state), fluid);
        }

        @Override protected FluidState getFluidState(BlockState state) {
            return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
        }

        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                    LevelAccessor level, BlockPos pos, BlockPos other) {
            if (state.getValue(WATERLOGGED)) level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
            return super.updateShape(state, side, neighbor, level, pos, other);
        }
    }

    private abstract static class Horizontal extends WaterFixture {
        Horizontal(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(FACING);
        }

        @Override protected BlockState select(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
        }
    }

    private abstract static class Attached extends Horizontal {
        Attached(Properties properties) { super(properties); }

        protected Direction support(BlockState state) { return Direction.DOWN; }

        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            Direction side = support(state);
            BlockPos anchor = pos.relative(side);
            return side.getAxis().isHorizontal()
                    ? level.getBlockState(anchor).isFaceSturdy(level, anchor, side.getOpposite())
                    : canSupportCenter(level, anchor, side.getOpposite());
        }

        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                    LevelAccessor level, BlockPos pos, BlockPos other) {
            if (side == support(state) && !state.canSurvive(level, pos)) return Blocks.AIR.defaultBlockState();
            return super.updateShape(state, side, neighbor, level, pos, other);
        }
    }

    private static final class MineLamp extends LampBody {
        private static final MapCodec<MineLamp> CODEC = simpleCodec(MineLamp::new);
        MineLamp(Properties properties) { super(properties); }
        @Override protected MapCodec<MineLamp> codec() { return CODEC; }
    }

    private abstract static class LampBody extends Attached {
        LampBody(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACE, AttachFace.FLOOR).setValue(LIT, true));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(FACE, LIT);
        }

        @Override protected BlockState select(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            AttachFace mount = switch (face) {
                case UP -> AttachFace.FLOOR;
                case DOWN -> AttachFace.CEILING;
                default -> AttachFace.WALL;
            };
            Direction aim = mount == AttachFace.WALL ? face : context.getHorizontalDirection();
            return defaultBlockState().setValue(FACE, mount).setValue(FACING, aim);
        }

        @Override protected Direction support(BlockState state) {
            return switch (state.getValue(FACE)) {
                case FLOOR -> Direction.DOWN;
                case CEILING -> Direction.UP;
                case WALL -> state.getValue(FACING).getOpposite();
            };
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            DemonFixtureShapes.Turns housing = switch (state.getValue(FACE)) {
                case FLOOR -> DemonFixtureShapes.LAMP_FLOOR;
                case CEILING -> DemonFixtureShapes.LAMP_CEILING;
                case WALL -> DemonFixtureShapes.LAMP_WALL;
            };
            return housing.at(state.getValue(FACING));
        }
    }

    /** Cooking positions in model pixels, rotated about the centre just like the food. */
    static net.minecraft.world.phys.Vec3 smokeCentre(Direction facing, int slot) {
        double x = slot == 0 || slot == 3 ? 13.5 : 2.5;
        double z = switch (slot) { case 0,1 -> 10.125; case 2 -> 3.375; case 3 -> 3.875;
            default -> throw new IllegalArgumentException("Invalid hearth slot"); };
        double y = (slot < 2 ? 7.125 : slot == 2 ? 6.415 : 6.765) + .75;
        for (Direction d = Direction.NORTH; d != facing && facing.getAxis().isHorizontal(); d = d.getClockWise()) {
            double old = x;
            x = 16-z;
            z = old;
        }
        return new net.minecraft.world.phys.Vec3(x/16,y/16,z/16);
    }

    public static boolean hearthBurning(BlockState state) {
        return state.getBlock() instanceof Hearth && state.getValue(LIT) && !state.getValue(WATERLOGGED);
    }

    public static boolean igniteFromFireBall(ServerLevel level, BlockPos pos, Projectile projectile) {
        if (projectile.level() != level || !level.getServer().isSameThread() || !level.isLoaded(pos)) return false;
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof Hearth && Hearth.canLight(state) && projectile.mayInteract(level, pos)
                && Hearth.light(level, pos, state, projectile.getOwner(), SoundEvents.FIRECHARGE_USE);
    }

    /** Same lit-to-unlit transition as a shovel. Hearth.onRemove owns the four food slots. */
    public static boolean douseFromWaterBolt(ServerLevel level, BlockPos pos,
                                             dev.joblessreincarnation.magic.WaterBolt bolt) {
        if (bolt.level() != level || !level.getServer().isSameThread() || !level.isLoaded(pos)
                || !bolt.mayInteract(level, pos)) return false;
        var state = level.getBlockState(pos);
        if (!hearthBurning(state)) return false;
        var dark = state.setValue(LIT, false);
        if (!level.setBlock(pos, dark, Block.UPDATE_ALL)) return false;
        level.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(bolt.getOwner(), dark));
        return true;
    }

    // No persistent fuel slot: a container or crafting remainder cannot be spent as kindling.
    static boolean journeyFuel(ItemStack stack) {
        return !stack.isEmpty() && !stack.is(DemonSupplies.get("treant_wet_wood"))
                && !(stack.getItem() instanceof BucketItem) && !stack.is(Tags.Items.BUCKETS)
                && !stack.has(DataComponents.CONTAINER) && !stack.has(DataComponents.BUNDLE_CONTENTS)
                && !stack.has(DataComponents.BLOCK_ENTITY_DATA) && !stack.hasCraftingRemainingItem()
                && stack.getBurnTime(RecipeType.SMELTING) > 0;
    }

    /** The site decision comes from the current server interaction, never a block or item flag. */
    static boolean lightWithJourneyFuel(ServerLevel level, BlockPos pos, BlockState state,
                                        Player player, InteractionHand hand, Direction face, boolean camp) {
        if (!camp || !(state.getBlock() instanceof Hearth) || !Hearth.canLight(state)
                || !level.getServer().isSameThread() || player.level() != level || !player.isAlive()
                || player.isSpectator() || !level.isLoaded(pos) || !player.canInteractWithBlock(pos, 0)
                || !level.mayInteract(player, pos) || !DemonWorlds.permits(level, new AABB(pos))) return false;
        var stack = player.getItemInHand(hand);
        if (!player.mayUseItemAt(pos, face, stack) || player.getCooldowns().isOnCooldown(stack.getItem())
                || !journeyFuel(stack)) return false;
        // The burn-time event can re-enter game code. Never pay from a replaced hand or light a stale state.
        if (player.getItemInHand(hand) != stack || stack.isEmpty() || level.getBlockState(pos) != state
                || !Hearth.light(level, pos, state, player, SoundEvents.FLINTANDSTEEL_USE)
                || !hearthBurning(level.getBlockState(pos))) return false;
        stack.consume(1, player);
        return true;
    }

    private static final class Hearth extends Attached implements EntityBlock {
        private static final MapCodec<Hearth> CODEC = simpleCodec(Hearth::new);
        Hearth(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(LIT, true));
        }

        @Override protected MapCodec<Hearth> codec() { return CODEC; }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LIT);
        }
        @Override protected BlockState whenWet(BlockState state) { return state.setValue(LIT, false); }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.HEARTH.at(state.getValue(FACING));
        }

        private static boolean canLight(BlockState state) {
            return !state.getValue(WATERLOGGED) && !state.getValue(LIT);
        }

        private static boolean light(ServerLevel level, BlockPos pos, BlockState state, @Nullable Entity source,
                                     SoundEvent sound) {
            var lit = state.setValue(LIT, true);
            if (!level.setBlock(pos, lit, UPDATE_ALL)) return false;
            level.playSound(null, pos, sound, SoundSource.BLOCKS, 1F, 1F);
            level.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(source, lit));
            return true;
        }

        @Override public @Nullable BlockState getToolModifiedState(BlockState state, UseOnContext context,
                                                                   ItemAbility action, boolean simulate) {
            if (action == ItemAbilities.FIRESTARTER_LIGHT && context.getItemInHand().canPerformAction(action)) {
                return canLight(state) ? state.setValue(LIT, true) : null;
            }
            if (action == ItemAbilities.SHOVEL_DOUSE && context.getItemInHand().canPerformAction(action)) {
                return state.getValue(LIT) ? state.setValue(LIT, false) : null;
            }
            return super.getToolModifiedState(state, context, action, simulate);
        }

        @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                                            BlockPos pos, Player player, InteractionHand hand,
                                                            BlockHitResult hit) {
            if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (stack.canPerformAction(ItemAbilities.FIRESTARTER_LIGHT)) {
                // Let the vanilla item apply the tool state, sound, durability and permission hooks.
                return canLight(state) ? ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION : ItemInteractionResult.CONSUME;
            }
            if (stack.is(DemonSupplies.get("treant_dry_wood"))) {
                if (!canLight(state)) return ItemInteractionResult.CONSUME;
                if (level instanceof ServerLevel server && light(server, pos, state, player, SoundEvents.FLINTANDSTEEL_USE)) {
                    stack.consume(1, player);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (!hearthBurning(state)) {
                if (level instanceof ServerLevel server && canLight(state)
                        && lightWithJourneyFuel(server, pos, state, player, hand, hit.getDirection(), JourneyCamp.fire(server, pos))) {
                    return ItemInteractionResult.SUCCESS;
                }
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CAMPFIRE_COOKING, new SingleRecipeInput(stack), level);
            if (recipe.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CampHearthEntity entity
                    && entity.placeFood(server, player, stack, recipe.get().value().getCookingTime())) {
                return ItemInteractionResult.SUCCESS;
            }
            return ItemInteractionResult.CONSUME;
        }

        @Override public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
            boolean placed = super.placeLiquid(level, pos, state, fluid);
            if (placed && state.getValue(LIT) && level instanceof ServerLevel server) {
                server.playSound(null, pos, SoundEvents.GENERIC_EXTINGUISH_FIRE, SoundSource.BLOCKS, 1F, 1F);
                server.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(server.getBlockState(pos)));
            }
            return placed;
        }

        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
            if (level instanceof ServerLevel server && (!replacement.is(this) || !hearthBurning(replacement))) {
                var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk != null && chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) instanceof CampHearthEntity entity) {
                    entity.dropUncooked(server);
                }
            }
            super.onRemove(state, level, pos, replacement, moving);
        }

        @Override public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
            if (!hearthBurning(state)) return;
            if (random.nextInt(10) == 0) {
                level.playLocalSound(pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5,
                        SoundEvents.CAMPFIRE_CRACKLE, SoundSource.BLOCKS,
                        .5F + random.nextFloat(), random.nextFloat()*.7F + .6F, false);
            }
            if (!(level.getBlockEntity(pos) instanceof CampHearthEntity hearth)) return;
            for (int slot=0;slot<4;slot++) {
                if (hearth.food(slot).isEmpty() || random.nextInt(3) != 0) continue;
                var centre = smokeCentre(state.getValue(FACING),slot);
                level.addParticle(ParticleTypes.SMOKE, pos.getX()+centre.x, pos.getY()+centre.y,
                        pos.getZ()+centre.z, 0, .006, 0);
            }
        }

        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new CampHearthEntity(pos, state);
        }

        @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(
                Level level, BlockState state, BlockEntityType<T> type) {
            if (level.isClientSide || type != CampHearthEntity.type() || !hearthBurning(state)) return null;
            return (world, pos, current, entity) -> {
                if (world instanceof ServerLevel server && entity instanceof CampHearthEntity hearth) hearth.cook(server);
            };
        }
    }

    private static final class Rack extends Attached {
        private static final MapCodec<Rack> CODEC = simpleCodec(Rack::new);
        private static final int DRYING_TICKS = 600;
        private static final int WATER_RETRY_TICKS = 100;

        Rack(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(RACK_STATE, RackState.EMPTY));
        }

        @Override protected MapCodec<Rack> codec() { return CODEC; }

        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            BlockPos base = pos.below();
            return level.getBlockState(base).isFaceSturdy(level, base, Direction.UP);
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(RACK_STATE);
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.RACK.at(state.getValue(FACING));
        }

        @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                                            BlockPos pos, Player player, InteractionHand hand,
                                                            BlockHitResult hit) {
            state = level.getBlockState(pos);
            if (!state.is(this) || state.getValue(RACK_STATE) != RackState.EMPTY || !stack.is(DemonSupplies.get("treant_wet_wood"))) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }

            if (level instanceof ServerLevel server && server.setBlock(pos, state.setValue(RACK_STATE, RackState.WET), UPDATE_ALL)) {
                stack.consume(1, player);
                // This is a same-block state change, so start the new item's timer explicitly.
                if (isWet(server.getBlockState(pos))) restartDrying(server, pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                             Player player, BlockHitResult hit) {
            state = level.getBlockState(pos);
            if (!state.is(this) || !player.getMainHandItem().isEmpty()) return InteractionResult.PASS;

            var payload = state.getValue(RACK_STATE);
            if (payload != RackState.WET && payload != RackState.DRY) return InteractionResult.PASS;

            if (level instanceof ServerLevel server && server.setBlock(pos, state.setValue(RACK_STATE, RackState.EMPTY), UPDATE_ALL)) {
                var item = DemonSupplies.get(payload == RackState.WET ? "treant_wet_wood" : "treant_dry_wood");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            super.onPlace(state, level, pos, old, moving);
            if (level instanceof ServerLevel server && !old.is(this) && isWet(state)) restartDrying(server, pos);
        }

        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
            if (level instanceof ServerLevel server && isWet(state) && !isWet(replacement)) clearDrying(server, pos);
            super.onRemove(state, level, pos, replacement, moving);
        }

        private boolean isWet(BlockState state) {
            return state.is(this) && state.getValue(RACK_STATE) == RackState.WET;
        }

        private void clearDrying(ServerLevel server, BlockPos pos) {
            // LevelTicks.clearArea would erase other blocks' timers at the same position too.
            // Remove only this rack. The level rechecks the earliest deadline at the old wakeup.
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && chunk.getBlockTicks() instanceof LevelChunkTicks<Block> ticks
                    && ticks.hasScheduledTick(pos, this)) {
                ticks.removeIf(t -> t.type() == this && t.pos().equals(pos));
                chunk.setUnsaved(true);
            }
        }

        private void restartDrying(ServerLevel server, BlockPos pos) {
            clearDrying(server, pos);
            scheduleDrying(server, pos, DRYING_TICKS);
        }

        private void scheduleDrying(ServerLevel server, BlockPos pos, int delay) {
            server.scheduleTick(pos, this, delay);
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null) chunk.setUnsaved(true);
        }

        @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            // A previous item can already be in this tick's execution queue. If a replacement
            // has its own future deadline, the old callback may neither dry it nor restart it.
            if (!isWet(state) || level.getBlockTicks().hasScheduledTick(pos, this)) return;
            if (state.getValue(WATERLOGGED)) {
                scheduleDrying(level, pos, WATER_RETRY_TICKS);
            } else {
                level.setBlock(pos, state.setValue(RACK_STATE, RackState.DRY), UPDATE_ALL);
            }
        }

        @Override public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
            if (isWet(state) && random.nextInt(12) == 0) {
                level.addParticle(ParticleTypes.DRIPPING_WATER, pos.getX() + .3 + random.nextDouble() * .4,
                        pos.getY() + .52, pos.getZ() + .3 + random.nextDouble() * .4, 0, 0, 0);
            }
        }
    }

    private static final class BoneSign extends Attached {
        private static final MapCodec<BoneSign> CODEC = simpleCodec(BoneSign::new);
        BoneSign(Properties properties) { super(properties); }
        @Override protected MapCodec<BoneSign> codec() { return CODEC; }
        @Override protected BlockState select(BlockPlaceContext context) {
            // The arrow is a travel heading, not the side of a wall.
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.SIGN.at(state.getValue(FACING));
        }
    }

    private static final class WallPanel extends PanelBody {
        private static final MapCodec<WallPanel> CODEC = simpleCodec(WallPanel::new);
        WallPanel(Properties properties) { super(properties); }
        @Override protected MapCodec<WallPanel> codec() { return CODEC; }
    }

    private abstract static class PanelBody extends Attached {
        PanelBody(Properties properties) { super(properties); }
        @Override protected Direction support(BlockState state) { return state.getValue(FACING).getOpposite(); }
        @Override protected BlockState select(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            return face.getAxis().isHorizontal() ? defaultBlockState().setValue(FACING, face) : super.select(context);
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.PANEL.at(state.getValue(FACING));
        }
    }

    private interface KeepsakeBlock extends EntityBlock {
        @Override default KeepsakeEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new KeepsakeEntity(pos, state);
        }

        default void placed(Level level, BlockPos pos, ItemStack stack) {
            if (level.getBlockEntity(pos) instanceof KeepsakeEntity entity) entity.placed(stack);
        }

        // In 1.21.1 NeoForge's target-aware overload delegates to the three-argument block method.
        default ItemStack sample(LevelReader level, BlockPos pos, BlockState state) {
            if (level.getBlockEntity(pos) instanceof KeepsakeEntity entity
                    && entity.getBlockState().is(state.getBlock())) {
                int value = entity.mark();
                if (CoastMark.valid(value))
                    return state.is(Keepsakes.relief()) ? Keepsakes.relief(value) : Keepsakes.lamp(value);
            }
            return new ItemStack(state.getBlock());
        }
    }

    private static final class Relief extends PanelBody implements KeepsakeBlock {
        private static final MapCodec<Relief> CODEC = simpleCodec(Relief::new);
        Relief(Properties properties) { super(properties); }
        @Override protected MapCodec<Relief> codec() { return CODEC; }

        @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                                          @Nullable LivingEntity placer, ItemStack stack) {
            placed(level, pos, stack);
        }

        @Deprecated
        @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
            return sample(level, pos, state);
        }
    }

    private static final class MemorialLamp extends LampBody implements KeepsakeBlock {
        private static final MapCodec<MemorialLamp> CODEC = simpleCodec(MemorialLamp::new);
        MemorialLamp(Properties properties) { super(properties); }
        @Override protected MapCodec<MemorialLamp> codec() { return CODEC; }

        @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                                          @Nullable LivingEntity placer, ItemStack stack) {
            placed(level, pos, stack);
        }

        @Deprecated
        @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
            return sample(level, pos, state);
        }
    }

    private static final class Trestle extends Horizontal {
        private static final MapCodec<Trestle> CODEC = simpleCodec(Trestle::new);
        Trestle(Properties properties) { super(properties); }
        @Override protected MapCodec<Trestle> codec() { return CODEC; }

        // The rear upright may sit on a footing or be tied into a cliff/deck.
        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            Direction front = state.getValue(FACING);
            BlockPos wall = pos.relative(front.getOpposite());
            BlockPos base = pos.below();
            BlockPos deck = pos.above();
            return level.getBlockState(wall).isFaceSturdy(level, wall, front)
                    || level.getBlockState(base).isFaceSturdy(level, base, Direction.UP)
                    || level.getBlockState(deck).isFaceSturdy(level, deck, Direction.DOWN);
        }

        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                    LevelAccessor level, BlockPos pos, BlockPos other) {
            if ((side.getAxis().isVertical() || side == state.getValue(FACING).getOpposite())
                    && !state.canSurvive(level, pos)) return Blocks.AIR.defaultBlockState();
            return super.updateShape(state, side, neighbor, level, pos, other);
        }
        @Override protected BlockState select(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            return face.getAxis().isHorizontal() ? defaultBlockState().setValue(FACING, face) : super.select(context);
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.TRESTLE.at(state.getValue(FACING));
        }
    }

    private static final class Ridge extends WaterFixture {
        private static final MapCodec<Ridge> CODEC = simpleCodec(Ridge::new);
        Ridge(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z));
        }
        @Override protected MapCodec<Ridge> codec() { return CODEC; }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(AXIS);
        }
        @Override protected BlockState select(BlockPlaceContext context) {
            return defaultBlockState().setValue(AXIS, context.getHorizontalDirection().getAxis());
        }
        @Override protected BlockState rotate(BlockState state, Rotation rotation) {
            Direction along = state.getValue(AXIS) == Direction.Axis.Z ? Direction.NORTH : Direction.EAST;
            return state.setValue(AXIS, rotation.rotate(along).getAxis());
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(AXIS) == Direction.Axis.Z ? DemonFixtureShapes.RIDGE.north() : DemonFixtureShapes.RIDGE.east();
        }
    }

    private static final class Eave extends Horizontal {
        private static final MapCodec<Eave> CODEC = simpleCodec(Eave::new);
        Eave(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(SHAPE, StairsShape.STRAIGHT));
        }
        @Override protected MapCodec<Eave> codec() { return CODEC; }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(SHAPE);
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return DemonFixtureShapes.eave(state.getValue(SHAPE), state.getValue(FACING));
        }
        @Override protected BlockState select(BlockPlaceContext context) {
            BlockState state = super.select(context);
            return state.setValue(SHAPE, corner(state, context.getLevel(), context.getClickedPos()));
        }
        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                                    LevelAccessor level, BlockPos pos, BlockPos other) {
            BlockState next = super.updateShape(state, side, neighbor, level, pos, other);
            return side.getAxis().isHorizontal() ? next.setValue(SHAPE, corner(next, level, pos)) : next;
        }

        // FACING points downhill. At the high end a transverse neighbour clips
        // our ridge into an outer corner. At the low end it extends an inner return.
        private StairsShape corner(BlockState state, BlockGetter level, BlockPos pos) {
            Direction low = state.getValue(FACING);
            for (int pass = 0; pass < 2; pass++) {
                boolean outer = pass == 0;
                BlockState adjacent = level.getBlockState(pos.relative(outer ? low.getOpposite() : low));
                if (!adjacent.is(this)) continue;
                Direction otherLow = adjacent.getValue(FACING);
                if (otherLow.getAxis() == low.getAxis()) continue;
                Direction freeSide = outer ? otherLow : otherLow.getOpposite();
                BlockState continuation = level.getBlockState(pos.relative(freeSide));
                if (continuation.is(this) && continuation.getValue(FACING) == low) continue;
                boolean highOnLeft = otherLow == low.getClockWise();
                if (outer) return highOnLeft ? StairsShape.OUTER_LEFT : StairsShape.OUTER_RIGHT;
                return highOnLeft ? StairsShape.INNER_LEFT : StairsShape.INNER_RIGHT;
            }
            return StairsShape.STRAIGHT;
        }

        @Override protected BlockState mirror(BlockState state, Mirror mirror) {
            if (mirror == Mirror.NONE) return state;
            StairsShape reflected = switch (state.getValue(SHAPE)) {
                case INNER_LEFT -> StairsShape.INNER_RIGHT;
                case INNER_RIGHT -> StairsShape.INNER_LEFT;
                case OUTER_LEFT -> StairsShape.OUTER_RIGHT;
                case OUTER_RIGHT -> StairsShape.OUTER_LEFT;
                case STRAIGHT -> StairsShape.STRAIGHT;
            };
            return super.mirror(state, mirror).setValue(SHAPE, reflected);
        }
    }
}
