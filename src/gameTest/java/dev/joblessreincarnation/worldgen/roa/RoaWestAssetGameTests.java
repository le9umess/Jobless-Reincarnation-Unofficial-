package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the shipped slices with the normal server decoder, without touching any live city. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaWestAssetGameTests {
    private static final BlockPos SIZE = new BlockPos(44, 48, 36);
    private static final BlockPos SEAL = new BlockPos(133, 7, 65);
    private static final ResourceLocation HUMAN = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "human");

    // Coordinates in these isolated protochunks are city-relative. Adjacent slices share edge chunks.
    private static final class City {
        private final Map<Long, ProtoChunk> chunks = new HashMap<>();

        void read(GameTestHelper h, String edition, int row, int column) throws IOException {
            var level = h.getLevel();
            var offset = new BlockPos(column * SIZE.getX(), 0, row * SIZE.getZ());
            var id = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
                    "structure/roa/" + edition + "/city/r" + row + "_c" + column + ".nbt");
            RoaCityTile tile;
            try (var input = level.getServer().getResourceManager().open(id)) {
                tile = RoaCityTile.read(input, offset, SIZE, true);
            }
            for (int z = offset.getZ() >> 4; z <= ((offset.getZ() + SIZE.getZ() - 1) >> 4); z++) {
                for (int x = offset.getX() >> 4; x <= ((offset.getX() + SIZE.getX() - 1) >> 4); x++) {
                    var at = new ChunkPos(x, z);
                    var chunk = chunks.computeIfAbsent(at.toLong(), ignored -> new ProtoChunk(at, UpgradeData.EMPTY,
                            level, level.registryAccess().registryOrThrow(Registries.BIOME), null));
                    h.assertTrue(tile.place(level, chunk, BlockPos.ZERO, at.getMinBlockX(), at.getMinBlockZ()),
                            "No cells from " + id + " in " + at);
                }
            }
        }

        ProtoChunk chunk(BlockPos p) { return chunks.get(ChunkPos.asLong(p)); }
        BlockState at(BlockPos p) { return chunk(p).getBlockState(p); }
        CompoundTag data(BlockPos p) { return chunk(p).getBlockEntityNbt(p); }
        boolean supports(BlockPos p, Direction face) { return at(p).isFaceSturdy(chunk(p), p, face); }
    }

    @GameTest(template = "empty", batch = "roaWestAssets")
    public static void westSlicesPreserveContentsAndSupportNewLights(GameTestHelper h) throws IOException {
        var old = new City();
        var west = new City();
        int hanging = 0, standing = 0, fill = 0;
        for (int row : new int[]{2, 3}) {
            old.read(h, "v1", row, 0);
            west.read(h, "west_060", row, 0);
            var start = new BlockPos(0, 0, 36 * row);
            int edits = 0, containers = 0, signs = 0;
            for (var p : BlockPos.betweenClosed(start, start.offset(43, 47, 35))) {
                var before = old.at(p);
                var after = west.at(p);
                if (before.hasBlockEntity() || after.hasBlockEntity()) {
                    unchanged(h, old, west, p);
                    if (before.is(Blocks.CHEST) || before.is(Blocks.BARREL)) containers++;
                    if (before.is(Blocks.OAK_WALL_SIGN)) signs++;
                }
                if (before == after) continue;
                edits++;
                if (after.is(Blocks.LANTERN)) {
                    boolean suspended = after.getValue(LanternBlock.HANGING);
                    Direction anchor = suspended ? Direction.UP : Direction.DOWN;
                    h.assertTrue(!after.getValue(LanternBlock.WATERLOGGED)
                                    && west.supports(p.relative(anchor), anchor.getOpposite()),
                            "Missing lantern support or wet lantern at " + p);
                    if (suspended) hanging++;
                    else standing++;
                } else if (after.is(Blocks.LIGHT)) {
                    h.assertTrue(after.getValue(LightBlock.LEVEL) == 7 && !after.getValue(LightBlock.WATERLOGGED),
                            "Expected dry level-seven light at " + p);
                    fill++;
                }
            }
            h.assertTrue(edits == (row == 2 ? 3976 : 1787), "Unexpected rev02 cell count in row " + row + ": " + edits);
            h.assertTrue(containers == (row == 2 ? 7 : 1) && signs == (row == 2 ? 2 : 0),
                    "West wall must keep its original containers and street signs in row " + row);
        }
        h.assertTrue(hanging == 17 && standing == 11 && fill == 33,
                "Expected 17 hanging lanterns, 11 standing lanterns and 33 fill lights");
        h.succeed();
    }

    private static void unchanged(GameTestHelper h, City old, City west, BlockPos p) {
        var tag = old.data(p);
        h.assertTrue(old.at(p) == west.at(p) && tag != null && tag.equals(west.data(p)),
                "Original block entity changed at " + p);
        if (old.at(p).is(Blocks.CHEST) || old.at(p).is(Blocks.BARREL)) {
            String tier = p.getX() >= 132 || p.equals(new BlockPos(40, 4, 78)) ? "t2" : "t1";
            h.assertTrue(tag.getString("LootTable").equals("jobless_reincarnation:chests/roa/" + tier),
                    "Lost original reward table at " + p);
        }
    }

    @GameTest(template = "empty", batch = "roaWestAssets")
    public static void archTwoGatesAndPatrolHaveTheAuthoredClearances(GameTestHelper h) throws IOException {
        var west = new City();
        west.read(h, "west_060", 2, 0);
        west.read(h, "west_060", 3, 0);
        for (var p : BlockPos.betweenClosed(0, 4, 84, 20, 9, 90)) {
            h.assertTrue(west.at(p).isAir(), "Obstructed carriage arch at " + p);
            if (p.getY() == 4) h.assertTrue(west.supports(p.below(), Direction.UP), "Unsupported arch lane at " + p);
        }
        for (int x : new int[]{21, 22}) {
            var gate = west.at(new BlockPos(x, 4, 93));
            h.assertTrue(gate.is(Blocks.DARK_OAK_FENCE_GATE) && gate.getValue(FenceGateBlock.FACING) == Direction.SOUTH
                            && !gate.getValue(FenceGateBlock.OPEN) && !gate.getValue(FenceGateBlock.POWERED),
                    "Expected closed south-facing entrance at X " + x);
        }
        for (var p : new BlockPos[]{new BlockPos(18, 14, 109), new BlockPos(36, 16, 124)}) {
            var cap = west.at(p.above());
            h.assertTrue(west.at(p).is(Blocks.POLISHED_TUFF) && cap.is(Blocks.STONE_BRICK_SLAB)
                            && cap.getValue(SlabBlock.TYPE) == SlabType.BOTTOM,
                    "Lost the rev02 drop guard at " + p);
        }

        // Turns of the 117-position rev02 survey, including the two opposite views and the slice seam.
        // A stair mark denotes feet over the high half. Check the uphill facing on both climbs and descents.
        int[][] turns = {
                {21,4,93}, {21,10,99}, {21,10,100}, {19,10,100}, {19,16,94}, {19,16,93}, {12,16,93},
                {12,16,87}, {7,16,87}, {17,16,87}, {12,16,87}, {12,16,102}, {12,14,104}, {13,14,104},
                {13,12,106}, {14,12,106}, {14,12,107}, {15,12,107}, {15,12,108}, {15,14,110}, {16,14,110},
                {16,14,112}, {17,14,112}, {17,14,113}, {18,14,113}, {18,14,114}, {19,14,114}, {19,14,115},
                {20,14,115}, {22,12,115}, {23,12,115}, {23,12,116}, {25,12,116}, {25,12,117}, {27,12,117},
                {27,12,119}, {29,12,119}, {29,12,122}, {30,12,122}, {32,14,122}, {33,14,122}, {33,14,123},
                {34,14,123}, {34,14,124}, {34,16,126}, {34,16,128}, {37,16,128}
        };
        var feet = new BlockPos(21, 4, 92);
        checkStep(h, west, feet);
        int steps = 0;
        for (int[] turn : turns) {
            int dx = turn[0] - feet.getX(), dy = turn[1] - feet.getY(), dz = turn[2] - feet.getZ();
            int run = Math.abs(dx) + Math.abs(dz);
            for (int n = 0; n < run; n++) {
                var next = feet.offset(Integer.signum(dx), Integer.signum(dy), Integer.signum(dz));
                checkStep(h, west, next);
                if (dy != 0) {
                    var high = dy > 0 ? next : feet;
                    var stair = west.at(high.below());
                    h.assertTrue(stair.is(Blocks.STONE_BRICK_STAIRS), "Missing stair below " + high);
                    var up = stair.getValue(StairBlock.FACING);
                    h.assertTrue(up.getStepX() == Integer.signum(dx * dy) && up.getStepZ() == Integer.signum(dz * dy),
                            "Reversed stair below " + high);
                }
                feet = next;
                steps++;
            }
        }
        h.assertTrue(steps == 116 && feet.equals(new BlockPos(37, 16, 128)), "Incomplete southwest patrol");
        h.succeed();
    }

    private static void checkStep(GameTestHelper h, City city, BlockPos feet) {
        var floor = city.at(feet.below());
        if (floor.getBlock() instanceof StairBlock) {
            h.assertTrue(floor.is(Blocks.STONE_BRICK_STAIRS) && floor.getValue(StairBlock.HALF) == Half.BOTTOM
                            && floor.getValue(StairBlock.SHAPE) == StairsShape.STRAIGHT
                            && !floor.getValue(StairBlock.WATERLOGGED), "Unsafe stair below " + feet);
        } else h.assertTrue(city.supports(feet.below(), Direction.UP), "Missing walkway below " + feet);
        for (var p : new BlockPos[]{feet, feet.above()}) {
            if (p.equals(new BlockPos(21, 4, 93))) continue; // The player opens this gate.
            var state = city.at(p);
            h.assertTrue(state.isAir() || state.is(Blocks.LIGHT) && state.getFluidState().isEmpty(),
                    "Blocked patrol at " + p);
        }
    }

    @GameTest(template = "empty", batch = "roaWestAssets")
    public static void bookshopAddsOnlyTheWaxedSealAndRetainsBothPriceBoards(GameTestHelper h) throws IOException {
        var old = new City();
        var west = new City();
        old.read(h, "v1", 1, 3);
        west.read(h, "west_060", 1, 3);
        west.read(h, "v1", 1, 2);
        int containers = 0;
        for (var p : BlockPos.betweenClosed(132, 0, 36, 175, 47, 71)) {
            if (SEAL.equals(p)) continue;
            var before = old.at(p);
            if (before != west.at(p)) h.fail("Shop slice changed away from the new seal at " + p);
            if (before.hasBlockEntity()) unchanged(h, old, west, p);
            if (before.is(Blocks.CHEST) || before.is(Blocks.BARREL)) containers++;
        }
        h.assertTrue(containers == 4 && old.at(SEAL).isAir() && old.data(SEAL) == null
                && west.at(SEAL.below()).isAir(), "The old entrance must remain clear");
        h.assertTrue(west.at(SEAL.above()).is(Blocks.BOOKSHELF)
                        && west.at(SEAL.north()).is(Blocks.CALCITE) && west.supports(SEAL.north(), Direction.SOUTH),
                "Preserve the shelf emblem and the full backing");
        for (int x : new int[]{133, 134}) {
            h.assertTrue(west.at(new BlockPos(x, 4, 64)).is(Blocks.SPRUCE_DOOR)
                            && west.at(new BlockPos(x, 4, 65)).isAir() && west.at(new BlockPos(x, 5, 65)).isAir(),
                    "Blocked bookshop threshold at X " + x);
        }
        var sign = sign(h, west, SEAL);
        for (int i = 0; i < 4; i++)
            h.assertTrue(sign.getBackText().getMessage(i, false).getString().isEmpty(), "Unexpected back text");
        var front = sign.getFrontText();
        var stamp = front.getMessage(1, false);
        var name = front.getMessage(2, false);
        h.assertTrue(front.getMessage(0, false).getString().isEmpty() && front.getMessage(3, false).getString().isEmpty()
                        && !front.hasGlowingText(), "Plain blank top and bottom lines");
        h.assertTrue(stamp.getString().equals("\uE310") && stamp.getStyle().getFont().equals(HUMAN)
                        && stamp.getStyle().getColor() != null && stamp.getStyle().getColor().getValue() == 0x502916,
                "T04 private-use shop stamp in the human font");
        h.assertTrue(name.getContents() instanceof TranslatableContents title
                        && title.getKey().equals("sign.jobless_reincarnation.roa_bookshop")
                        && name.getStyle().getFont().equals(Style.DEFAULT_FONT)
                        && name.getStyle().getColor() != null && name.getStyle().getColor().getValue() == 0x302319,
                "Readable translated shop name in the default font");
        checkBoard(h, west, 129, "bookshop_shelves");
        checkBoard(h, west, 136, "bookshop_case");
        h.succeed();
    }

    private static SignBlockEntity sign(GameTestHelper h, City city, BlockPos p) {
        var state = city.at(p);
        h.assertTrue(state.is(Blocks.BIRCH_WALL_SIGN) && state.getValue(WallSignBlock.FACING) == Direction.SOUTH
                        && !state.getValue(WallSignBlock.WATERLOGGED), "Expected a dry south-facing birch sign at " + p);
        var tag = city.data(p);
        h.assertTrue(tag != null && tag.getString("id").equals("minecraft:sign")
                        && tag.getInt("x") == p.getX() && tag.getInt("y") == p.getY() && tag.getInt("z") == p.getZ(),
                "Sign attached to the wrong block at " + p);
        var entity = BlockEntity.loadStatic(p, state, tag.copy(), h.getLevel().registryAccess());
        h.assertTrue(entity instanceof SignBlockEntity sign && sign.isWaxed(), "Waxed sign failed to decode at " + p);
        return (SignBlockEntity) entity;
    }

    private static void checkBoard(GameTestHelper h, City city, int x, String board) {
        var text = sign(h, city, new BlockPos(x, 5, 48)).getFrontText();
        for (int i = 0; i < 4; i++) {
            h.assertTrue(text.getMessage(i, false).getContents() instanceof TranslatableContents line
                            && line.getKey().equals("sign.jobless_reincarnation.roa." + board + "." + (i + 1)),
                    "Missing " + board + " line " + (i + 1));
        }
    }

    private RoaWestAssetGameTests() {}
}
