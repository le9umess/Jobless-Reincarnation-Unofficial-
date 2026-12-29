package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyCampSiteGameTests {
    private static final long TRIAL = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("21400000-0000-4000-8000-000000000306");

    private JourneyCampSiteGameTests() {}

    @GameTest(template = "empty", batch = "journeyCampSite")
    public static void twentyNightCampsUseRealFeaturesWithUnchangedGround(GameTestHelper h) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        h.assertTrue(new ItemStack(DemonBlocks.get("windbent_log")).getBurnTime(RecipeType.SMELTING) > 0,
                "The fallen trunk must yield usable fuel");
        for (int i = 0; i < 20; i++) {
            int index = i;
            h.runAtTickTime(index + 1, () -> checkSeed(h, index));
        }
        h.runAtTickTime(21, h::succeed);
    }

    private static void checkSeed(GameTestHelper h, int index) {
        long seed = switch (index) {
            case 0 -> TRIAL;
            case 1 -> Long.MIN_VALUE;
            case 2 -> Long.MAX_VALUE;
            case 3 -> -42L;
            default -> (index - 4L) * 0x9e3779b97f4a7c15L;
        };
        var atlas = new DemonAtlas(seed);
        var route = JourneyRoute.plan(atlas);
        h.assertTrue(route != null, "Missing P3 route for " + seed);
        var site = JourneyCampSite.layout(atlas);
        h.assertTrue(site == JourneyCampSite.layout(atlas) && site.equals(JourneyCampSite.layout(new DemonAtlas(seed))),
                "Layout was not reused or changed on reopen: " + seed);
        var edits = new HashMap<BlockPos, BlockState>();
        var owners = new LinkedHashSet<ChunkPos>();
        owners.add(new ChunkPos(route.camp()));
        int logs = 0;
        BlockPos previous = null;
        for (var piece : site) {
            var p = piece.feet();
            var state = piece.state();
            h.assertTrue(edits.put(p, state) == null && p.getY() == piece.column().ground() + 1
                    && !piece.column().trail() && !CraterReserve.of(atlas).contains(p.getX(), p.getZ())
                    && p.distSqr(route.camp()) >= 16, "Occupied party lane or reserve: " + seed + " at " + p);
            owners.add(new ChunkPos(p));
            if (state.is(DemonBlocks.get("windbent_log"))) {
                var axis = state.getValue(BlockStateProperties.AXIS);
                h.assertTrue(axis.isHorizontal() && (previous == null || previous.distSqr(p) == 1
                        && (axis == Direction.Axis.X ? previous.getX() != p.getX() : previous.getZ() != p.getZ())),
                        "Broken or upright firewood: " + seed);
                previous = p;
                logs++;
            }
        }
        var fire = edits.get(route.hearth());
        var rack = edits.get(route.rack());
        h.assertTrue(logs >= 2 && logs <= 3 && edits.size() == logs + 2, "Missing or duplicate pieces: " + seed);
        h.assertTrue(fire != null && fire.is(DemonBlocks.get("camp_stone_hearth"))
                && !fire.getValue(BlockStateProperties.LIT) && !fire.getValue(BlockStateProperties.WATERLOGGED),
                "The night hearth must start dry and unlit: " + seed);
        h.assertTrue(rack != null && rack.is(DemonBlocks.get("drying_rack"))
                && rack.getValue(DemonFixtures.RACK_STATE) == DemonFixtures.RackState.EMPTY
                && !rack.getValue(BlockStateProperties.WATERLOGGED), "Expected an empty rack: " + seed);

        var surface = new IslandSurface(atlas, (index & 1) == 0, WORLD);
        for (var owner : owners) {
            var chunk = filled(h, surface, owner);
            var before = snapshot(chunk);
            h.assertTrue(surface.decorate(h.getLevel(), chunk), "Missing actual FEATURES: " + owner);
            checkChanges(h, chunk, before, edits, seed);
            JourneyCampSite.place(atlas, chunk);
            checkChanges(h, chunk, before, edits, seed);
        }
    }

    private static ProtoChunk filled(GameTestHelper h, IslandSurface surface, ChunkPos owner) {
        var level = h.getLevel();
        var chunk = new ProtoChunk(owner, UpgradeData.EMPTY, level,
                level.registryAccess().registryOrThrow(Registries.BIOME), null);
        var fill = surface.fill(chunk);
        h.assertTrue(fill != null && fill.join() == chunk, "Real NOISE stage at " + owner);
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        return chunk;
    }

    private static BlockState[] snapshot(ProtoChunk chunk) {
        var states = new BlockState[256 * chunk.getHeight()];
        var p = chunk.getPos();
        int i = 0;
        for (var at : BlockPos.betweenClosed(p.getMinBlockX(), chunk.getMinBuildHeight(), p.getMinBlockZ(),
                p.getMaxBlockX(), chunk.getMaxBuildHeight() - 1, p.getMaxBlockZ())) {
            states[i++] = chunk.getBlockState(at);
        }
        return states;
    }

    private static void checkChanges(GameTestHelper h, ProtoChunk chunk, BlockState[] before,
                                     Map<BlockPos, BlockState> edits, long seed) {
        var p = chunk.getPos();
        int i = 0;
        for (var at : BlockPos.betweenClosed(p.getMinBlockX(), chunk.getMinBuildHeight(), p.getMinBlockZ(),
                p.getMaxBlockX(), chunk.getMaxBuildHeight() - 1, p.getMaxBlockZ())) {
            var old = before[i++];
            var now = chunk.getBlockState(at);
            if (old == now) continue;
            h.assertTrue(old.isAir() && now == edits.get(at), "Unexpected terrain change: " + seed + " at " + at);
        }
        edits.forEach((at, state) -> {
            if (!new ChunkPos(at).equals(p)) return;
            var floor = at.below();
            h.assertTrue(chunk.getBlockState(at) == state && chunk.getBlockState(at.above()).isAir()
                    && chunk.getBlockState(floor).isFaceSturdy(chunk, floor, Direction.UP),
                    "Wrong or unsupported P3 block: " + seed + " at " + at);
        });
    }

    @GameTest(template = "empty", batch = "journeyCampSite")
    public static void nightCampNeverRestampsFinishedOrOccupiedCells(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var route = JourneyRoute.plan(atlas);
        h.assertTrue(route != null, "Missing trial plan");
        var pos = route.hearth();
        var surface = new IslandSurface(atlas, true, WORLD);
        var owner = new ChunkPos(pos);
        var chunk = filled(h, surface, owner);
        chunk.setBlockState(pos, Blocks.CHEST.defaultBlockState(), false);
        JourneyCampSite.place(atlas, chunk);
        h.assertTrue(chunk.getBlockState(pos).is(Blocks.CHEST), "Replaced an existing chest");
        chunk.setBlockState(pos, Blocks.AIR.defaultBlockState(), false);
        chunk.setPersistedStatus(ChunkStatus.FEATURES);
        JourneyCampSite.place(atlas, chunk);
        h.assertTrue(chunk.getBlockState(pos).isAir(), "Rebuilt a missing fixture after FEATURES");

        var stamped = filled(h, surface, owner);
        stamped.setData(ModAttachments.ISLAND_FEATURES, new CompoundTag());
        JourneyCampSite.place(atlas, stamped);
        h.assertTrue(stamped.getBlockState(pos).isAir(), "Wrote into a chunk with earlier generation evidence");

        var pending = filled(h, surface, owner);
        var tag = new CompoundTag();
        tag.putString("id", "minecraft:chest");
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        pending.setBlockEntityNbt(tag);
        JourneyCampSite.place(atlas, pending);
        h.assertTrue(pending.getBlockState(pos).isAir() && tag.equals(pending.getBlockEntityNbt(pos)),
                "Pending block entity was overwritten");

        var blocked = filled(h, surface, owner);
        blocked.setBlockState(pos.below(), Blocks.GOLD_BLOCK.defaultBlockState(), false);
        JourneyCampSite.place(atlas, blocked);
        h.assertTrue(blocked.getBlockState(pos).isAir() && blocked.getBlockState(pos.below()).is(Blocks.GOLD_BLOCK),
                "Built on an altered floor");
        var outside = new ProtoChunk(new ChunkPos(owner.x + 512, owner.z - 512), UpgradeData.EMPTY, h.getLevel(),
                h.getLevel().registryAccess().registryOrThrow(Registries.BIOME), null);
        outside.setPersistedStatus(ChunkStatus.CARVERS);
        var alias = pos.offset(8192, 0, -8192);
        outside.setBlockState(alias.below(), stamped.getBlockState(pos.below()), false);
        JourneyCampSite.place(atlas, outside);
        h.assertTrue(outside.getBlockState(alias).isAir(), "Local chunk coordinates aliased another island");
        for (int n : new int[]{0, 1, 2, 4}) {
            var mark = atlas.marks().get(n);
            h.assertFalse(JourneyCampSite.near(atlas, new ChunkPos(mark.x() >> 4, mark.z() >> 4)),
                    "Another route stop passed the P3 filter: " + n);
        }
        h.assertFalse(JourneyCampSite.near(atlas, new ChunkPos(Integer.MAX_VALUE, Integer.MIN_VALUE)),
                "Outlying chunk aliased into the P3 window");
        h.succeed();
    }
}
