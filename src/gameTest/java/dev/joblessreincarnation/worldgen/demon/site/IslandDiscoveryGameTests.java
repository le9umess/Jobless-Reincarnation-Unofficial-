package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandDiscoveryGameTests {
    @GameTest(template = "empty")
    public static void eitherRuinHalfCanComeFirstButCompletionBelongsToOnePlayerAndSite(GameTestHelper h) {
        var world = new UUID(1L, 2L);
        var otherWorld = new UUID(1L, 3L);
        var alice = new UUID(4L, 1L);
        var bob = new UUID(4L, 2L);
        BlockPos origin = new BlockPos(15, 82, -9);
        var ruin = new Site(1, true, 0, 0, "ruins", origin);
        var data = new IslandDiscoveryData();

        h.assertTrue(data.observe(world, alice, ruin, Half.SECOND) == Change.HALF, "Either half can start");
        h.assertTrue(data.observe(world, alice, ruin, Half.SECOND) == Change.ALREADY_SEEN, "Same half does not advance");
        var registries = h.getLevel().registryAccess();
        data = IslandDiscoveryData.load(data.save(new CompoundTag(), registries), registries);
        h.assertTrue(!data.completed(world, alice, ruin), "Partial stays partial across save and load");
        h.assertTrue(data.observe(world, bob, ruin, Half.FIRST) == Change.HALF, "Another player's half is separate");
        h.assertTrue(data.observe(otherWorld, alice, ruin, Half.FIRST) == Change.HALF, "Another world is separate");
        h.assertTrue(data.observe(world, alice, ruin, Half.FIRST) == Change.COMPLETE, "The opposite half completes once");
        data = IslandDiscoveryData.load(data.save(new CompoundTag(), registries), registries);
        h.assertTrue(data.completed(world, alice, ruin) && !data.completed(world, bob, ruin)
                && !data.completed(otherWorld, alice, ruin), "One durable personal visit");
        h.assertTrue(!data.completed(world, alice, new Site(2, true, 0, 0, "ruins", origin))
                && !data.completed(world, alice, new Site(1, false, 0, 0, "ruins", origin))
                && !data.completed(world, alice, new Site(1, false, -1, 2, "ruins", origin))
                && !data.completed(world, alice, new Site(1, true, 0, 0, "bones", origin))
                && !data.completed(world, alice, new Site(1, true, 0, 0, "ruins", origin.east())),
                "Layout, island, landmark kind and origin remain independent");
        h.assertTrue(data.observe(world, alice, ruin, Half.FIRST) == Change.ALREADY_SEEN
                && data.observe(world, alice, ruin, Half.SECOND) == Change.ALREADY_SEEN, "No repeat after reload");

        var future = data.save(new CompoundTag(), registries);
        future.putInt("format", 2);
        var unknown = IslandDiscoveryData.load(future, registries);
        h.assertTrue(unknown.observe(world, alice, ruin, Half.SECOND) == Change.UNAVAILABLE
                && unknown.save(new CompoundTag(), registries).equals(future), "Incompatible data is preserved");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void aCopiedRuinCannotStandInForEveryOriginalChunkReceipt(GameTestHelper h) {
        var world = new UUID(7L, 1L);
        var plot = mainRuin().footprint();
        var records = new HashMap<ChunkPos, CompoundTag>();
        for (var chunk : plot.chunks()) records.put(chunk, receipt(world, plot, chunk));
        h.assertTrue(plot.chunks().size() > 1 && IslandDiscovery.hasAllReceipts(world, plot, records::get),
                "Every authored shard checks out");

        var missing = plot.chunks().getLast();
        var saved = records.remove(missing);
        h.assertTrue(!IslandDiscovery.hasAllReceipts(world, plot, records::get), "Missing or unloaded shard never qualifies");
        records.put(missing, saved);

        var seal = plot.anchors().stream().filter(a -> "first_seal".equals(a.name())).findFirst().orElseThrow();
        var chunk = new ChunkPos(seal.feet());
        CompoundTag stamp = records.get(chunk);
        var targets = stamp.getCompound("site_ruins").getCompound("targets");
        targets.putLong(seal.name(), seal.target().east().asLong());
        h.assertTrue(!IslandDiscovery.hasAllReceipts(world, plot, records::get), "Copied or moved target position");
        targets.putLong(seal.name(), seal.target().asLong());
        stamp.putLong("chunk", ChunkPos.asLong(chunk.x + 1, chunk.z));
        h.assertTrue(!IslandDiscovery.hasAllReceipts(world, plot, records::get), "A receipt from another chunk");
        records.put(chunk, receipt(new UUID(7L, 2L), plot, chunk));
        h.assertTrue(!IslandDiscovery.hasAllReceipts(world, plot, records::get), "A receipt from another world");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void bothOriginalRuinPanelsCanBeReachedBySightFromTheirApproach(GameTestHelper h) {
        var layout = mainRuin();
        var edits = new HashMap<BlockPos, BlockState>();
        layout.chunks().values().forEach(batch -> batch.edits().forEach(edit -> edits.put(edit.pos(), edit.state())));
        var blocks = new PlotBlocks(edits);
        for (var a : layout.footprint().anchors()) {
            if (!a.name().endsWith("_seal")) continue;
            BlockPos pos = a.target();
            h.assertTrue(IslandDiscovery.matchesPanel(blocks, a), "Original panel, facing and support " + a.name());
            var panel = blocks.getBlockState(pos);
            var facing = panel.getValue(BlockStateProperties.HORIZONTAL_FACING);
            Vec3 eye = Vec3.atBottomCenterOf(a.feet()).add(0, 1.62, 0);
            Vec3 intoPanel = Vec3.atCenterOf(pos).add(-0.48 * facing.getStepX(), 0, -0.48 * facing.getStepZ());
            var context = CollisionContext.empty();
            var hit = blocks.clip(new ClipContext(eye, intoPanel, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, context));
            h.assertTrue(IslandDiscovery.seesPanel(blocks, eye, pos, hit, context), "Panel is visible and clickable " + a.name());
            var obstruction = BlockPos.containing(eye);
            edits.put(obstruction, Blocks.STONE.defaultBlockState());
            h.assertTrue(!IslandDiscovery.seesPanel(blocks, eye, pos, hit, context), "Blocked sight rejects a panel hit");
            edits.put(obstruction, Blocks.AIR.defaultBlockState());
            edits.put(pos, panel.setValue(BlockStateProperties.HORIZONTAL_FACING, facing.getOpposite()));
            h.assertTrue(!IslandDiscovery.matchesPanel(blocks, a), "A rotated replacement is not the intended seal");
            edits.put(pos, panel);
        }
        h.succeed();
    }

    private record PlotBlocks(Map<BlockPos, BlockState> edits) implements BlockGetter {
        @Override public int getMinBuildHeight() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public BlockState getBlockState(BlockPos pos) { return edits.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }
    }

    private static LandmarkPlot.Layout mainRuin() {
        var atlas = new DemonAtlas(945601272413284209L);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var survey = new IslandSites(atlas, terrain, false);
        var ruin = survey.all().stream().filter(s -> s.kind() == IslandSites.Kind.RUINS).findFirst().orElseThrow();
        return LandmarkPlot.plan(atlas, terrain, survey, ruin);
    }

    private static CompoundTag receipt(UUID world, Footprint plot, ChunkPos chunk) {
        var tag = new CompoundTag();
        var key = plot.site();
        tag.putUUID("world", world);
        tag.putInt("atlas", key.layoutVersion());
        tag.putBoolean("story", key.main());
        tag.putInt("col", key.islandColumn());
        tag.putInt("row", key.islandRow());
        tag.putLong("chunk", chunk.toLong());
        var site = new CompoundTag();
        site.putLong("origin", key.centre().asLong());
        site.putInt("verified", 1);
        var feet = new CompoundTag();
        var targets = new CompoundTag();
        for (var a : plot.anchors()) {
            if (!chunk.equals(new ChunkPos(a.feet()))) continue;
            feet.putLong(a.name(), a.feet().asLong());
            targets.putLong(a.name(), a.target().asLong());
        }
        site.put("anchors", feet);
        site.put("targets", targets);
        tag.put("site_ruins", site);
        return tag;
    }
}
