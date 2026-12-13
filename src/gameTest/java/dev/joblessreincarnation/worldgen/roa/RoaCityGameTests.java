package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaCityGameTests {
    // Both sets of showcase t019 attachments land in the last row/column of their owning chunk.
    private static final BlockPos ORIGIN = new BlockPos(-36, 70, -44);
    private static final RoaEnvironment ENV = new RoaEnvironment(1, 42, new UUID(1, 2), 0, 0, "v02", "city-geometry-fixture",
            new RegionLandmarks(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_environment_v1"),
                    31, Map.of("city_origin", ORIGIN)));

    @GameTest(template = "empty", batch = "roaCity")
    public static void attachmentsSurviveEitherChunkOrderAndReplay(GameTestHelper h) {
        var ladder = ORIGIN.offset(131, 4, 21);
        var hook = ORIGIN.offset(57, 6, 107);
        var banner = ORIGIN.offset(92, 6, 107);
        var backs = new Block[]{Blocks.STONE_BRICKS, Blocks.SMOOTH_SANDSTONE,
                Blocks.SMOOTH_SANDSTONE, Blocks.SMOOTH_SANDSTONE, Blocks.SPRUCE_LOG, Blocks.CHISELED_STONE_BRICKS};
        for (boolean reverse : new boolean[]{false, true}) {
            Map<ChunkPos, ProtoChunk> chunks = new LinkedHashMap<>();
            for (var pos : new BlockPos[]{ladder, ladder.east(), hook, hook.south(), banner, banner.south()}) {
                var owner = new ChunkPos(pos);
                chunks.computeIfAbsent(owner, at -> fresh(h, at));
            }
            var order = new ArrayList<>(chunks.values());
            if (reverse) Collections.reverse(order);
            for (var chunk : order) RoaCity.place(h.getLevel(), chunk, ENV);
            for (int dy = 0; dy < backs.length; dy++) {
                var state = chunks.get(new ChunkPos(ladder)).getBlockState(ladder.above(dy));
                h.assertTrue(state.is(Blocks.LADDER) && state.getValue(LadderBlock.FACING) == Direction.WEST
                        && !state.getValue(LadderBlock.WATERLOGGED), "Six west-facing dry ladders");
                h.assertTrue(chunks.get(new ChunkPos(ladder.east())).getBlockState(ladder.east().above(dy)).is(backs[dy]),
                        "Authored backing in adjacent chunk at ladder level " + dy);
            }
            for (var pos : new BlockPos[]{hook, hook.east(2)}) {
                var state = chunks.get(new ChunkPos(pos)).getBlockState(pos);
                h.assertTrue(state.is(Blocks.TRIPWIRE_HOOK) && state.getValue(TripWireHookBlock.FACING) == Direction.NORTH
                        && !state.getValue(TripWireHookBlock.ATTACHED) && !state.getValue(TripWireHookBlock.POWERED),
                        "Detached, unpowered north-facing hook");
                h.assertTrue(chunks.get(new ChunkPos(pos.south())).getBlockState(pos.south()).is(Blocks.SPRUCE_LOG),
                        "Both hook supports belong to the adjacent chunk");
            }
            var owner = chunks.get(new ChunkPos(banner));
            var flag = owner.getBlockState(banner);
            h.assertTrue(flag.is(Blocks.WHITE_WALL_BANNER) && flag.getValue(WallBannerBlock.FACING) == Direction.NORTH
                    && owner.getBlockEntityNbt(banner) != null
                    && chunks.get(new ChunkPos(banner.south())).getBlockState(banner.south()).is(Blocks.SPRUCE_LOG),
                    "Wall banner, block entity and backing");
            owner.setBlockState(banner, Blocks.GOLD_BLOCK.defaultBlockState(), false);
            RoaCity.place(h.getLevel(), owner, ENV);
            h.assertTrue(owner.getBlockState(banner).is(Blocks.GOLD_BLOCK) && RoaCity.assembled(owner, ENV),
                    "A revisit preserves edits to an assembled chunk");
            RoaCity.markSlot(owner, ENV, "test_slot");
            var other = new RoaEnvironment(1, 42, new UUID(3, 4), ENV.villageOriginX(), ENV.villageOriginZ(),
                    ENV.villageLayoutVersion(), ENV.villageLayoutHash(), ENV.landmarks());
            h.assertTrue(RoaCity.slotDone(owner, ENV, "test_slot") && !RoaCity.slotDone(owner, other, "test_slot"),
                    "Resident receipts bind to the saved instance");
            var failure = owner.getData(ModAttachments.ROA_CHUNK).copy();
            failure.remove("assembled");
            failure.putBoolean("failed", true);
            owner.setData(ModAttachments.ROA_CHUNK, failure);
            RoaCity.place(h.getLevel(), owner, ENV);
            h.assertTrue(!RoaCity.assembled(owner, ENV) && owner.getBlockState(banner).is(Blocks.GOLD_BLOCK),
                    "A failed slice can never backfill its building or residents");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaCity")
    public static void revisitingAnOpenedChestNeverRestoresItsLootTable(GameTestHelper h) {
        if (RoaBuildStage.RESIDENTS_AND_LOOT) {
            var chest = ORIGIN.offset(74, 9, 17);
            var owner = fresh(h, new ChunkPos(chest));
            RoaCity.place(h.getLevel(), owner, ENV);
            var initial = owner.getBlockEntityNbt(chest);
            h.assertTrue(owner.getBlockState(chest).is(Blocks.CHEST) && initial != null
                    && initial.getString("LootTable").equals("jobless_reincarnation:chests/roa/t2")
                    && initial.getInt("x") == chest.getX() && initial.getInt("y") == chest.getY()
                    && initial.getInt("z") == chest.getZ(), "Authored first-access reward has owner-world coordinates");
            var opened = initial.copy();
            opened.remove("LootTable");
            var items = new ListTag();
            var stack = new CompoundTag();
            stack.putString("id", "minecraft:apple");
            stack.putInt("count", 2);
            stack.putByte("Slot", (byte) 0);
            items.add(stack);
            opened.put("Items", items);
            owner.setBlockEntityNbt(opened);

            RoaCity.place(h.getLevel(), owner, ENV);
            h.assertTrue(opened.equals(owner.getBlockEntityNbt(chest)), "Inventory edits survive a generation replay");
            var second = fresh(h, new ChunkPos(chest));
            RoaCity.place(h.getLevel(), second, ENV);
            h.assertTrue(initial.equals(second.getBlockEntityNbt(chest)), "The shared template retained its first-access table");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaCity")
    public static void sparseApproachWritesOnlyAuthoredCells(GameTestHelper h) {
        var water = ORIGIN.offset(-26, 2, 80);
        var owner = fresh(h, new ChunkPos(water));
        owner.setBlockState(water.above(), Blocks.STONE.defaultBlockState(), false);
        owner.setBlockState(water.above(4), Blocks.GOLD_BLOCK.defaultBlockState(), false);
        RoaCity.place(h.getLevel(), owner, ENV);
        if (RoaBuildStage.OUTER_AND_ROAD) {
            h.assertTrue(owner.getBlockState(water).is(Blocks.WATER) && owner.getBlockState(water.above()).isAir()
                    && RoaCity.assembled(owner, ENV), "Open culvert writes its source and clears its explicit air");
        } else {
            h.assertTrue(owner.getBlockState(water).isAir() && owner.getBlockState(water.above()).is(Blocks.STONE)
                    && !owner.hasData(ModAttachments.ROA_CHUNK), "City-only stage leaves the outer tile untouched");
        }
        h.assertTrue(owner.getBlockState(water.above(4)).is(Blocks.GOLD_BLOCK), "An omitted cell preserves existing terrain");
        var full = fresh(h, new ChunkPos(ORIGIN));
        full.setPersistedStatus(ChunkStatus.FULL);
        RoaCity.place(h.getLevel(), full, ENV);
        h.assertTrue(!full.hasData(ModAttachments.ROA_CHUNK), "A FULL chunk cannot acquire an assembly receipt");
        h.succeed();
    }

    private static ProtoChunk fresh(GameTestHelper h, ChunkPos at) {
        var level = h.getLevel();
        return new ProtoChunk(at, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
    }

    private RoaCityGameTests() {}
}
