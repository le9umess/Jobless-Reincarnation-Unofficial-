package dev.joblessreincarnation.worldgen.demon.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Plant survival depends on the supplied ground, not on the owner's world or progress. */
public final class DemonFlora {
    public static final BooleanProperty SEEDED = BooleanProperty.create("seeded");

    private DemonFlora() {}

    public static Block create(String id) {
        return switch (id) {
            case "windbent_sapling" -> new Sapling(plant().randomTicks(), true);
            case "stonebark_sapling" -> new Sapling(plant().randomTicks(), false);
            case "withered_tuft" -> new Scrub(plant(), Ground.DRY);
            case "hookthorn_bush" -> new Scrub(plant(), Ground.ROCK);
            case "salt_whisker" -> new Scrub(plant(), Ground.SALT);
            case "rockfilm_lichen" -> new GlowLichenBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.GLOW_LICHEN)
                    .lightLevel(state -> 0));
            case "droopleaf_crop" -> new Crop(plant().randomTicks());
            default -> throw new IllegalArgumentException("Unknown demon plant: " + id);
        };
    }

    private static BlockBehaviour.Properties plant() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.PLANT).sound(SoundType.GRASS)
                .instabreak().noCollission().noOcclusion().pushReaction(PushReaction.DESTROY);
    }

    static boolean rootSoil(BlockState state) {
        return Ground.DRY.supports(state);
    }

    private enum Ground {
        DRY, ROCK, SALT, FIELD;

        boolean supports(BlockState floor) {
            if (floor.is(DemonBlocks.get("dry_red_earth")) || floor.is(DemonBlocks.get("cracked_red_earth"))) return true;
            if (this == FIELD) return floor.is(DemonBlocks.get("sunbaked_earth")) || floor.is(Blocks.FARMLAND);
            if (floor.is(DemonBlocks.get("windblown_sand")) || floor.is(DemonBlocks.get("coarse_red_sand"))) return true;
            if (this == SALT) return floor.is(DemonBlocks.get("dry_salt_crust")) || floor.is(DemonBlocks.get("halite_stone"))
                    || floor.is(DemonBlocks.get("gravel_wash_stone"));
            return this == ROCK && (floor.is(DemonBlocks.get("ochre_shale")) || floor.is(DemonBlocks.get("gravel_wash_stone")));
        }
    }

    private static class Scrub extends BushBlock {
        private static final VoxelShape SHORT = Block.box(2, 0, 2, 14, 11, 14);
        private static final VoxelShape TALL = Block.box(2, 0, 2, 14, 14, 14);
        private final Ground ground;
        private final MapCodec<Scrub> type;

        Scrub(Properties properties, Ground ground) {
            super(properties);
            this.ground = ground;
            type = simpleCodec(p -> new Scrub(p, ground));
        }

        @Override protected MapCodec<? extends Scrub> codec() { return type; }

        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            BlockPos below = pos.below();
            BlockState floor = level.getBlockState(below);
            return ground.supports(floor) && (floor.is(Blocks.FARMLAND) || floor.isFaceSturdy(level, below, Direction.UP));
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return ground == Ground.SALT || ground == Ground.DRY ? SHORT : TALL;
        }
    }

    private static final class Sapling extends Scrub implements BonemealableBlock {
        private final boolean windbent;
        private final MapCodec<Sapling> type;

        Sapling(Properties properties, boolean windbent) {
            super(properties, Ground.DRY);
            this.windbent = windbent;
            type = simpleCodec(p -> new Sapling(p, windbent));
        }

        @Override protected MapCodec<Sapling> codec() { return type; }

        @Override protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (random.nextInt(7) == 0 && level.isAreaLoaded(pos, 1) && level.getMaxLocalRawBrightness(pos.above()) >= 9)
                DemonTrees.grow(level, pos, state, windbent);
        }

        @Override public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state) {
            return state.canSurvive(level, pos);
        }
        @Override public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
            return random.nextFloat() < .45F;
        }
        @Override public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
            DemonTrees.grow(level, pos, state, windbent);
        }
    }

    private static final class Crop extends Scrub {
        private static final MapCodec<Crop> CODEC = simpleCodec(Crop::new);

        Crop(Properties properties) {
            super(properties, Ground.FIELD);
            registerDefaultState(defaultBlockState().setValue(SEEDED, false));
        }

        @Override protected MapCodec<Crop> codec() { return CODEC; }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(SEEDED);
        }
        @Override protected boolean isRandomlyTicking(BlockState state) { return !state.getValue(SEEDED); }

        @Override protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (!state.getValue(SEEDED) && random.nextInt(7) == 0 && level.isAreaLoaded(pos, 1)
                    && level.getMaxLocalRawBrightness(pos) >= 9 && level.getBlockState(pos) == state && state.canSurvive(level, pos))
                level.setBlock(pos, state.setValue(SEEDED, true), Block.UPDATE_CLIENTS);
        }
    }
}
