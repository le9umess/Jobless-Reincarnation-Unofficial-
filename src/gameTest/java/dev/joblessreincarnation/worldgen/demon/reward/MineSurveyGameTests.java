package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MineSurveyGameTests {
    private static final UUID WORLD = UUID.fromString("afacc04e-e065-4188-8c03-ff9c9a2e5802");
    private static final long SEED = 945601272413284209L;
    private static final String MARK = "mine_survey";

    // The wild (-1,1) lamp is across a negative chunk boundary from the box.
    private record Niche(IslandCaches caches, BlockPos box, BlockPos lamp,
                         Map<ChunkPos, ProtoChunk> chunks) {
        ProtoChunk at(BlockPos pos) { return chunks.get(new ChunkPos(pos)); }
        BlockState light() { return at(lamp).getBlockState(lamp); }

        Map<ChunkPos, CompoundTag> receipts() {
            Map<ChunkPos, CompoundTag> result = new HashMap<>();
            chunks.forEach((pos, chunk) -> {
                if (chunk.hasData(ModAttachments.ISLAND_FEATURES))
                    result.put(pos, chunk.getData(ModAttachments.ISLAND_FEATURES).copy());
            });
            return result;
        }
    }

    private static Niche generate(GameTestHelper h, boolean main, boolean structures, @Nullable BlockPos obstruction) {
        var level = h.getLevel();
        var atlas = new DemonAtlas(SEED);
        var island = main ? atlas.main() : atlas.wild(-1, 1).orElseThrow();
        var terrain = new IslandTerrain(atlas, island);
        // The enabled geometry is the control even when generating a structures-off world.
        var plan = new IslandCaves(atlas, terrain, new IslandSites(atlas, terrain, true))
                .maintenanceChest(true).orElseThrow();
        var lamp = plan.witnesses().stream().filter(w -> w.state().is(DemonBlocks.get("directional_mine_lamp")))
                .findFirst().orElseThrow().pos();
        var box = plan.box();
        h.assertValueEqual(box, main ? new BlockPos(9406,32,-3476) : new BlockPos(-10303,37,12069), "v61 shelf");
        h.assertValueEqual(lamp, main ? new BlockPos(9406,35,-3478) : new BlockPos(-10305,40,12069), "v61 lamp");
        if (main) MigurdVillage.prepare(level.getServer().getResourceManager());
        var surface = new IslandSurface(atlas, structures, WORLD);
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var owners = plan.witnesses().stream().map(w -> new ChunkPos(w.pos())).distinct().toList();
        h.assertTrue(owners.size() == (main ? 1 : 2), "Witness coverage");
        Map<ChunkPos, ProtoChunk> chunks = new HashMap<>();
        for (var pos : owners.reversed()) {
            var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level,
                    level.registryAccess().registryOrThrow(Registries.BIOME), null);
            var fill = surface.fill(chunk);
            h.assertTrue(fill != null && fill.join() == chunk, "Real island fill");
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            if (obstruction != null && pos.equals(new ChunkPos(obstruction)))
                chunk.setBlockState(obstruction, Blocks.BEDROCK.defaultBlockState(), false);
            h.assertTrue(surface.decorate(world, chunk), "FEATURES owns the mine");
            chunks.put(pos, chunk);
        }
        return new Niche(surface.caches(lamp), box, lamp, chunks);
    }

    @GameTest(template = "empty")
    public static void mineSurveySurvivesLampAdjustmentAndChestRemoval(GameTestHelper h) {
        for (boolean main : new boolean[]{true, false}) {
            var n = generate(h, main, true, null);
            var stamps = n.receipts();
            var before = n.receipts();
            var site = new IslandDiscovery.Site(DemonAtlas.VERSION, main, main ? 0 : -1, main ? 0 : 1, "mine", n.box());
            h.assertTrue(n.light().is(DemonBlocks.get("directional_mine_lamp")), "The generated lamp exists");
            var hits = new HashSet<ChunkPos>();
            var found = n.caches().surveyedMine(n.lamp(), n.light(), pos -> {
                if (!n.chunks().containsKey(pos) || !hits.add(pos)) throw new AssertionError("Unexpected lookup " + pos);
                return stamps.get(pos);
            });
            h.assertTrue(site.equals(found) && hits.equals(n.chunks().keySet()), "Exact island, origin and all owners");
            var boxChunk = n.at(n.box());
            var physical = boxChunk.getBlockState(n.box());
            var marker = boxChunk.getBlockEntityNbt(n.box()).getCompound(IslandCaches.SOURCE);
            var legacy = n.receipts();
            legacy.values().forEach(t -> t.remove(MARK));
            h.assertTrue(n.caches().original(n.box(), physical, marker, legacy::get) != null,
                    "The original public chest remains independent of survey generation");
            h.assertTrue(n.caches().surveyedMine(n.lamp(), n.light(), legacy::get) == null, "No legacy award");
            h.assertTrue(n.caches().surveyedMine(n.box(), physical, stamps::get) == null
                    && n.caches().surveyedMine(n.lamp().above(), n.light(), stamps::get) == null
                    && n.caches().surveyedMine(n.lamp(), Blocks.TORCH.defaultBlockState(), stamps::get) == null,
                    "No chest, nearby substitute or wrong material");
            boxChunk.removeBlockEntity(n.box());
            boxChunk.setBlockState(n.box(), Blocks.AIR.defaultBlockState(), false);
            var receipt = stamps.get(new ChunkPos(n.lamp()));
            h.assertTrue(IslandCaches.possibleSurveyLamp(receipt, n.light()), "The actual hanging lamp is a candidate");
            for (var face : java.util.List.of(AttachFace.FLOOR, AttachFace.WALL)) {
                var replacement = n.light().setValue(BlockStateProperties.ATTACH_FACE, face);
                h.assertTrue(!IslandCaches.possibleSurveyLamp(receipt, replacement)
                        && n.caches().surveyedMine(n.lamp(), replacement, stamps::get) == null,
                        "A new wall or floor lamp at the authored coordinates is not the ceiling fixture");
            }
            var changed = n.light().cycle(BlockStateProperties.HORIZONTAL_FACING)
                    .setValue(BlockStateProperties.WATERLOGGED, true).setValue(BlockStateProperties.LIT, false);
            n.at(n.lamp()).setBlockState(n.lamp(), changed, false);
            h.assertTrue(boxChunk.getBlockState(n.box()).isAir() && boxChunk.getBlockEntityNbt(n.box()) == null
                    && n.light() == changed && site.equals(n.caches().surveyedMine(n.lamp(), n.light(), stamps::get)),
                    "The original hanging lamp works with changed direction, light or water");
            var reopened = new IslandSurface(new DemonAtlas(SEED), true, WORLD).caches(n.lamp());
            h.assertTrue(site.equals(reopened.surveyedMine(n.lamp(), changed, n.receipts()::get)),
                    "A rebuilt plan reads the same saved evidence without the chest");
            h.assertTrue(before.equals(stamps) && before.equals(n.receipts()), "Investigations cannot rewrite receipts");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coldMixedOrCopiedMineShardsFailClosed(GameTestHelper h) {
        var n = generate(h, false, true, null);
        var stamps = n.receipts();
        var box = new ChunkPos(n.box());
        var lamp = new ChunkPos(n.lamp());
        h.assertTrue(!box.equals(lamp) && n.caches().surveyedMine(n.lamp(), n.light(), stamps::get) != null,
                "Cross-chunk positive control");
        for (var pos : stamps.keySet()) {
            var other = pos.equals(box) ? lamp : box;
            var tag = stamps.get(pos);
            h.assertTrue(tag.contains(MARK, Tag.TAG_LONG) && tag.contains("maintenance", Tag.TAG_LONG), "Dual evidence");
            h.assertTrue(n.caches().surveyedMine(n.lamp(), n.light(), p -> p.equals(pos) ? null : stamps.get(p)) == null,
                    "A cold shard is not requested");
            for (String fault : new String[]{"old", "wrong_type", "future", "copied", "world", "atlas",
                    "column", "row", "story", "chunk", "maintenance", "missing_origin"}) {
                if (fault.equals("missing_origin") && !pos.equals(box)) continue;
                var bad = tag.copy();
                switch (fault) {
                    case "old" -> bad.remove(MARK);
                    case "wrong_type" -> bad.putInt(MARK, 1);
                    case "future" -> bad.putLong(MARK, tag.getLong(MARK) + (1L << 32));
                    case "copied" -> bad.putLong(MARK, stamps.get(other).getLong(MARK));
                    case "world" -> bad.putUUID("world", new UUID(1,2));
                    case "atlas" -> bad.putInt("atlas", DemonAtlas.VERSION + 1);
                    case "column" -> bad.putInt("col", 0);
                    case "row" -> bad.putInt("row", 0);
                    case "story" -> bad.putByte("story", (byte) 1);
                    case "chunk" -> bad.putLong("chunk", other.toLong());
                    case "maintenance" -> bad.putLong("maintenance", n.box().above().asLong());
                    case "missing_origin" -> bad.remove("caches");
                }
                h.assertTrue(n.caches().surveyedMine(n.lamp(), n.light(),
                        p -> p.equals(pos) ? bad : stamps.get(p)) == null, "Reject " + fault + " at " + pos);
            }
        }
        h.assertTrue(n.caches().surveyedMine(n.lamp(), n.light(), stamps::get) != null, "Loaded again without re-stamping");
        var off = generate(h, false, false, null);
        h.assertTrue(off.receipts().values().stream().noneMatch(t -> t.contains(MARK))
                && off.caches().surveyedMine(n.lamp(), n.light(), stamps::get) == null, "Structures off");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void failedNichesAndRevisitedChunksCannotGainSurveyEvidence(GameTestHelper h) {
        for (var blocked : new BlockPos[]{new BlockPos(-10303,37,12069), new BlockPos(-10305,40,12069)}) {
            var n = generate(h, false, true, blocked);
            var stamps = n.receipts();
            var owner = new ChunkPos(blocked);
            var stamp = stamps.get(owner);
            h.assertTrue(n.at(blocked).getBlockState(blocked).is(Blocks.BEDROCK)
                    && (stamp == null || !stamp.contains(MARK)), "No survey mark on a failed shard");
            if (blocked.equals(n.box())) {
                h.assertTrue(stamp != null && stamp.contains("maintenance", Tag.TAG_LONG),
                        "Old maintenance evidence alone cannot prove chest placement");
            }
            h.assertTrue(n.caches().surveyedMine(n.lamp(), DemonBlocks.get("directional_mine_lamp").defaultBlockState(),
                    stamps::get) == null, "A replacement lamp cannot repair generation");
        }
        var n = generate(h, false, true, null);
        for (var chunk : n.chunks().values()) {
            var original = chunk.getData(ModAttachments.ISLAND_FEATURES);
            original.remove(MARK);
            var detached = original.copy();
            n.caches().record(chunk, detached);
            h.assertTrue(original.equals(detached) && !detached.contains(MARK), "No write on an existing receipt");
            chunk.setPersistedStatus(ChunkStatus.FEATURES);
            chunk.removeData(ModAttachments.ISLAND_FEATURES);
            n.caches().record(chunk, detached);
            h.assertTrue(original.equals(detached), "No retroactive mark after FEATURES");
        }
        h.succeed();
    }

    private MineSurveyGameTests() {}
}
