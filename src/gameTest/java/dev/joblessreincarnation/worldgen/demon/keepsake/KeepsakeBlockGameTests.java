package dev.joblessreincarnation.worldgen.demon.keepsake;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class KeepsakeBlockGameTests {
    private static final String BATCH = "keepsakeBlocks05";
    private static final BlockPos PRIMARY = new BlockPos(5, 2, 5);
    private static final BlockPos REPLACEMENT = new BlockPos(10, 2, 5);
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    @GameTest(template = "empty", batch = BATCH)
    public static void keepsakesUseTheirRegisteredBlocksAndNativeMounts(GameTestHelper h) {
        int mark = mark(h);
        assertId(h, Keepsakes.relief(), "island_relief");
        assertId(h, Keepsakes.lamp(), "commemorative_mine_lamp");

        for (Direction wall : Direction.Plane.HORIZONTAL) {
            try (Cell cell = new Cell(h, PRIMARY, wall)) {
                cell.prepare(false);
                BlockState placed = cell.place(Keepsakes.relief(mark), Keepsakes.relief(), mark);
                h.assertValueEqual(placed.getValue(BlockStateProperties.HORIZONTAL_FACING), wall,
                        "Wall relief must face outward from its real support");
            }
        }
        for (Direction face : List.of(Direction.UP, Direction.EAST, Direction.DOWN)) {
            try (Cell cell = new Cell(h, PRIMARY, face)) {
                cell.prepare(false);
                BlockState state = cell.place(Keepsakes.lamp(mark), Keepsakes.lamp(), mark);
                AttachFace expected = face == Direction.UP ? AttachFace.FLOOR
                        : face == Direction.DOWN ? AttachFace.CEILING : AttachFace.WALL;
                h.assertValueEqual(state.getValue(BlockStateProperties.ATTACH_FACE), expected,
                        "Lamp must seat on a floor, wall, or ceiling through ordinary placement");
                Direction outward = face.getAxis().isHorizontal() ? face : Direction.SOUTH;
                h.assertValueEqual(state.getValue(BlockStateProperties.HORIZONTAL_FACING), outward,
                        "Lamp must use the ordinary horizontal placement direction");
                assertLit(h, cell, state);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void survivalMiningAndReplacementPreserveOneMatchingItem(GameTestHelper h) {
        int mark = mark(h);
        roundTrip(h, Keepsakes.relief(), Keepsakes.relief(mark), mark, Direction.NORTH, Direction.EAST);
        roundTrip(h, Keepsakes.lamp(), Keepsakes.lamp(mark), mark, Direction.UP, Direction.WEST);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void losingSupportDropsExactlyOneMarkedKeepsake(GameTestHelper h) {
        int mark = mark(h);
        try (Cell cell = new Cell(h, PRIMARY, Direction.NORTH)) {
            cell.prepare(false);
            cell.place(Keepsakes.relief(mark), Keepsakes.relief(), mark);
            cell.removeSupport();
            cell.takeOnlyDrop(Keepsakes.relief(), mark);
        }
        try (Cell cell = new Cell(h, PRIMARY, Direction.DOWN)) {
            cell.prepare(false);
            cell.place(Keepsakes.lamp(mark), Keepsakes.lamp(), mark);
            cell.removeSupport();
            cell.takeOnlyDrop(Keepsakes.lamp(), mark);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void waterloggedLampLightsAndRecoversWithoutDeletingItsWater(GameTestHelper h) {
        int mark = mark(h);
        try (Cell cell = new Cell(h, PRIMARY, Direction.UP)) {
            cell.prepare(true);
            BlockState state = cell.place(Keepsakes.lamp(mark), Keepsakes.lamp(), mark);
            h.assertTrue(state.getValue(BlockStateProperties.WATERLOGGED)
                            && cell.level.getFluidState(cell.at).is(Fluids.WATER)
                            && cell.level.getFluidState(cell.at).isSource(),
                    "Normal placement must keep the water source in the lamp cell");
            assertLit(h, cell, state);
            cell.removeSupport();
            cell.takeOnlyDrop(Keepsakes.lamp(), mark);
            h.assertTrue(cell.level.getFluidState(cell.at).is(Fluids.WATER)
                            && cell.level.getFluidState(cell.at).isSource(),
                    "When unsupported the recoverable item and the water source must both survive");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void neitherKeepsakeCanBePushedCrushedOrPulled(GameTestHelper h) {
        int mark = mark(h);
        try (Cell cell = new Cell(h, PRIMARY, Direction.NORTH)) {
            cell.prepare(false);
            cell.place(Keepsakes.relief(mark), Keepsakes.relief(), mark);
            cell.assertPistonBlocked(Keepsakes.relief(), mark);
        }
        try (Cell cell = new Cell(h, PRIMARY, Direction.UP)) {
            cell.prepare(false);
            cell.place(Keepsakes.lamp(mark), Keepsakes.lamp(), mark);
            cell.assertPistonBlocked(Keepsakes.lamp(), mark);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void keepsakesDoNotSupplyOrdinaryLandmarkTargets(GameTestHelper h) {
        int mark = mark(h);
        try (Cell cell = new Cell(h, PRIMARY, Direction.EAST)) {
            cell.prepare(false);
            BlockState relief = cell.place(Keepsakes.relief(mark), Keepsakes.relief(), mark);
            h.assertFalse(relief.is(DemonBlocks.get("spiral_wall_panel")),
                    "A player-placed relief must not match the plain ruined seal panel");
        }

        // These fields only exercise the existing fast lamp filter; they do not create an island receipt.
        var fastFilterInput = new CompoundTag();
        fastFilterInput.putLong("mine_survey", 1L);
        fastFilterInput.putLong("maintenance", 1L);
        var oldLamp = DemonBlocks.get("directional_mine_lamp").defaultBlockState()
                .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.CEILING);
        h.assertTrue(IslandCaches.possibleSurveyLamp(fastFilterInput, oldLamp),
                "Positive control must pass the ordinary hanging-lamp prefilter");
        try (Cell cell = new Cell(h, PRIMARY, Direction.DOWN)) {
            cell.prepare(false);
            BlockState monument = cell.place(Keepsakes.lamp(mark), Keepsakes.lamp(), mark);
            h.assertValueEqual(monument.getValue(BlockStateProperties.ATTACH_FACE), AttachFace.CEILING,
                    "The same mounting geometry is required for this negative control");
            h.assertFalse(IslandCaches.possibleSurveyLamp(fastFilterInput, monument),
                    "A commemorative lamp must not pass the old mine survey check");
        }
        h.succeed();
    }

    private static void assertLit(GameTestHelper h, Cell cell, BlockState state) {
        h.assertTrue(state.getValue(BlockStateProperties.LIT), "A newly placed lamp starts lit");
        h.assertValueEqual(state.getLightEmission(cell.level, cell.at), 12, "Normal lamp emission");
    }

    private static void assertId(GameTestHelper h, Block block, String path) {
        var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
        h.assertValueEqual(BuiltInRegistries.BLOCK.getKey(block), id, "Keepsake must keep its own block ID");
        h.assertValueEqual(BuiltInRegistries.ITEM.getKey(block.asItem()), id, "Keepsake must keep its own item ID");
    }

    private static int mark(GameTestHelper h) {
        int mark = CoastMark.of(new DemonAtlas(945601272413284209L).main());
        h.assertTrue(CoastMark.valid(mark) && CoastMark.read(CoastMark.data(mark)) == mark
                        && CoastMark.read(CustomData.EMPTY) == 0,
                "Use a valid coastline from the production encoder, and reject missing marks");
        return mark;
    }

    private static void roundTrip(GameTestHelper h, Block block, ItemStack original, int mark,
                                  Direction firstMount, Direction nextMount) {
        ItemStack recovered;
        try (Cell first = new Cell(h, PRIMARY, firstMount)) {
            first.prepare(false);
            first.place(original, block, mark);
            first.mine();
            recovered = first.takeOnlyDrop(block, mark);
        }
        try (Cell next = new Cell(h, REPLACEMENT, nextMount)) {
            next.prepare(false);
            next.place(recovered, block, mark);
            next.mine();
            next.takeOnlyDrop(block, mark);
        }
    }

    private static final class Cell implements AutoCloseable {
        private final GameTestHelper h;
        private final ServerLevel level;
        private final BlockPos at;
        private final BlockPos support;
        private final Direction face;
        private final BlockState originalAt;
        private final BlockState originalSupport;
        private final AABB volume;
        private final Set<UUID> existingDrops;
        private final FakePlayer player;
        private Block placedBlock;

        private Cell(GameTestHelper h, BlockPos relative, Direction face) {
            this.h = h;
            level = h.getLevel();
            at = h.absolutePos(relative);
            support = at.relative(face.getOpposite());
            this.face = face;
            originalAt = level.getBlockState(at);
            originalSupport = level.getBlockState(support);
            h.assertTrue(!originalAt.hasBlockEntity() && !originalSupport.hasBlockEntity()
                            && level.getBlockEntity(at) == null && level.getBlockEntity(support) == null,
                    "Fixture must not replace an existing block entity");
            volume = new AABB(at);
            existingDrops = level.getEntitiesOfClass(ItemEntity.class, volume).stream()
                    .map(Entity::getUUID).collect(Collectors.toUnmodifiableSet());
            player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "KeepsakeQA"));
            player.setPos(Vec3.atBottomCenterOf(at).add(2.0, 0, 2.0));
            player.setYRot(0.0F); // Vanilla yaw 0 is south.
            h.assertFalse(player.isCreative(), "Fixture must use normal survival consumption and drops");
        }

        private void prepare(boolean wet) {
            level.setBlock(support, Blocks.STONE.defaultBlockState(), QUIET);
            level.setBlock(at, (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState(), QUIET);
        }

        private BlockState place(ItemStack stack, Block expected, int mark) {
            assertStack(stack, expected, mark);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var hit = new BlockHitResult(Vec3.atCenterOf(support).add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.5)),
                    face, support, false);
            var result = stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            h.assertTrue(result.consumesAction() && player.getMainHandItem().isEmpty(),
                    "One marked stack must pay for the real block placement");
            BlockState state = level.getBlockState(at);
            h.assertTrue(state.is(expected), "Placement must create the requested keepsake in the neighbor cell");
            placedBlock = expected;
            assertEntity(expected, mark);
            return state;
        }

        private void assertEntity(Block expected, int mark) {
            var blockEntity = level.getBlockEntity(at);
            h.assertTrue(blockEntity instanceof KeepsakeEntity && blockEntity.getType() == Keepsakes.type(),
                    "Both keepsake blocks require the registered keepsake block entity");
            var keepsake = (KeepsakeEntity) blockEntity;
            h.assertValueEqual(keepsake.mark(), mark, "Placed keepsake must retain the exact original mark");
            h.assertTrue(expected instanceof EntityBlock
                            && ((EntityBlock) expected).getTicker(level, level.getBlockState(at), Keepsakes.type()) == null,
                    "Keepsake display must not need a server-side block entity ticker");
        }

        private void mine() {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
            h.assertTrue(player.gameMode.destroyBlock(at), "Normal survival mining should remove the keepsake");
        }

        private void removeSupport() {
            h.assertTrue(level.destroyBlock(support, false), "Remove only the fixture support and let neighbors update");
        }

        private ItemStack takeOnlyDrop(Block expected, int mark) {
            h.assertTrue(!level.getBlockState(at).is(placedBlock) && level.getBlockEntity(at) == null,
                    "The removed keepsake must leave no duplicate block or stale block entity");
            List<ItemEntity> drops = ownDrops();
            h.assertValueEqual(drops.size(), 1, "Exactly one item entity from the removed keepsake");
            var actual = drops.getFirst();
            assertStack(actual.getItem(), expected, mark);
            ItemStack copy = actual.getItem().copy();
            actual.discard();
            return copy;
        }

        private void assertStack(ItemStack stack, Block block, int mark) {
            h.assertTrue(stack.is(block.asItem()) && stack.getCount() == 1, "Recover exactly one item of the same keepsake");
            h.assertTrue(CoastMark.of(stack) == mark && CoastMark.data(mark).equals(stack.get(DataComponents.CUSTOM_DATA)),
                    "Recovered CUSTOM_DATA must retain the canonical mark only");
        }

        private void assertPistonBlocked(Block block, int mark) {
            var state = level.getBlockState(at);
            for (Direction motion : Direction.values()) {
                h.assertFalse(PistonBaseBlock.isPushable(state, level, at, motion, true, motion),
                        "Piston must neither move nor crush the keepsake in direction " + motion);
            }
            var push = new PistonStructureResolver(level, at.west(), Direction.EAST, true);
            h.assertTrue(!push.resolve() && push.getToPush().isEmpty() && push.getToDestroy().isEmpty(),
                    "The real extending resolver must refuse the keepsake");
            var pull = new PistonStructureResolver(level, at.west(2), Direction.EAST, false);
            h.assertTrue(!pull.resolve() && pull.getToPush().isEmpty() && pull.getToDestroy().isEmpty(),
                    "The real retracting resolver must refuse the keepsake");
            h.assertTrue(level.getBlockState(at) == state && ownDrops().isEmpty(),
                    "No piston path may replace the source state or emit a drop");
            assertEntity(block, mark);
        }

        private List<ItemEntity> ownDrops() {
            return level.getEntitiesOfClass(ItemEntity.class, volume, item -> !existingDrops.contains(item.getUUID()));
        }

        @Override
        public void close() {
            try {
                level.setBlock(at, originalAt, QUIET);
                level.setBlock(support, originalSupport, QUIET);
            } finally {
                ownDrops().forEach(Entity::discard);
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        }
    }

    private KeepsakeBlockGameTests() {}
}
