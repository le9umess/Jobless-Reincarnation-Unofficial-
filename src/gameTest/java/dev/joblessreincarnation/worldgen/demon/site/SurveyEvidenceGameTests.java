package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.PlacedChunk;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurveyEvidenceGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("12a2f387-36c4-4eab-8759-2f623b035e16");
    private static final String RUINS = "site_ruins";

    @GameTest(template = "empty", batch = "surveyEvidence04")
    public static void surveyOriginRequiresEveryShardAndOneGeneration(GameTestHelper h) {
        var layout = ruins();
        var fp = layout.footprint();
        var all = receipts(layout, false);
        h.assertTrue(fp.chunks().size() > 1, "Need a cross-chunk ruin");
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, all::get) == Origin.LEGACY, "Unmarked valid v1");
        var current = receipts(layout, true);
        for (var pos : fp.chunks()) {
            var old = all.put(pos, current.get(pos));
            h.assertTrue(SurveyEvidence.origin(WORLD, fp, all::get) == Origin.MIXED, "One new shard");
            h.assertTrue(IslandDiscovery.hasAllReceipts(WORLD, fp, all::get), "Original footprint remains valid");
            all.remove(pos);
            h.assertTrue(SurveyEvidence.origin(WORLD, fp, all::get) == Origin.UNKNOWN, "Missing is not legacy");
            all.put(pos, old);
        }
        var read = new HashSet<ChunkPos>();
        var before = new HashMap<ChunkPos, CompoundTag>();
        current.forEach((key, tag) -> before.put(key, tag.copy()));
        var origin = SurveyEvidence.origin(WORLD, fp, key -> {
            if (!read.add(key)) throw new AssertionError("Duplicate lookup " + key);
            return current.get(key);
        });
        h.assertTrue(origin == Origin.CURRENT && read.equals(new HashSet<>(fp.chunks())), "All current, one read each");
        h.assertTrue(before.equals(current), "Classification may not rewrite stamps");
        h.assertTrue(SurveyEvidence.origin(UUID.randomUUID(), fp, current::get) == Origin.UNKNOWN, "Foreign save");
        h.assertTrue(SurveyEvidence.origin(WORLD, new Footprint(fp.site(), List.of(), fp.anchors()), current::get)
                == Origin.UNKNOWN, "Empty footprint");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "surveyEvidence04")
    public static void surveyUnknownOutranksMixedAndRejectsCopies(GameTestHelper h) {
        var layout = ruins();
        var fp = layout.footprint();
        var a = fp.chunks().getFirst();
        var b = fp.chunks().getLast();
        var records = receipts(layout, true);
        var first = records.get(a).getCompound(RUINS);
        var last = records.get(b).getCompound(RUINS);
        first.remove(SurveyEvidence.MARK);
        last.putString(SurveyEvidence.MARK, "1");
        h.assertTrue(IslandDiscovery.hasAllReceipts(WORLD, fp, records::get), "Old public check unchanged");
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, records::get) == Origin.UNKNOWN, "Malformed mixed stamp");
        for (int test = 0; test < 12; test++) {
            var map = receipts(layout, true);
            var stamp = map.get(a);
            var part = stamp.getCompound(RUINS);
            long mark = part.getLong(SurveyEvidence.MARK);
            switch (test) {
                case 0 -> part.putInt(SurveyEvidence.MARK, 1);
                case 1 -> part.putLong(SurveyEvidence.MARK, mark ^ (1L << 32));
                case 2 -> part.putLong(SurveyEvidence.MARK, map.get(b).getCompound(RUINS).getLong(SurveyEvidence.MARK));
                case 3 -> part.putInt("verified", part.getInt("verified") + 1);
                case 4 -> part.putLong("origin", part.getLong("origin") + 1);
                case 5 -> stamp.putLong("chunk", b.toLong());
                case 6 -> stamp.putInt("row", stamp.getInt("row") + 1);
                case 7 -> stamp.putByte("story", (byte) 2);
                case 8 -> stamp.putUUID("world", UUID.randomUUID());
                case 9 -> stamp.putInt("atlas", 0);
                case 10 -> part.putLong(SurveyEvidence.MARK, mark ^ 1);
                case 11 -> {
                    var anchor = fp.anchors().getFirst();
                    map.get(new ChunkPos(anchor.feet())).getCompound(RUINS).getCompound("targets")
                            .putLong(anchor.name(), anchor.target().east().asLong());
                }
            }
            h.assertTrue(SurveyEvidence.origin(WORLD, fp, map::get) == Origin.UNKNOWN, "Corruption case " + test);
        }
        var legacy = receipts(layout, false);
        legacy.get(a).getCompound(RUINS).remove("targets");
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, legacy::get) == Origin.UNKNOWN, "Lost legacy map");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "surveyEvidence04", timeoutTicks = 300)
    public static void surveyOnlySuccessfulFirstFeaturesCanStamp(GameTestHelper h) {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas, false, WORLD);
        var fp = surface.footprints(atlas.main().x(), atlas.main().z()).stream()
                .filter(site -> site.site().kind() == IslandSites.Kind.RUINS).findFirst().orElseThrow();
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world access " + method.getName());
                });
        var map = new HashMap<ChunkPos, CompoundTag>();
        for (var pos : fp.chunks().reversed()) {
            var chunk = filled(surface, level, pos);
            h.assertTrue(surface.decorate(world, chunk) && chunk.hasData(ModAttachments.ISLAND_FEATURES),
                    "Missing original FEATURES evidence");
            map.put(pos, chunk.getData(ModAttachments.ISLAND_FEATURES).copy());
        }
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, map::get) == Origin.CURRENT, "Generated ruin not current");
        var seal = fp.anchors().stream().filter(a -> a.name().equals("first_seal")).findFirst().orElseThrow();
        var pos = new ChunkPos(seal.target());
        var legacy = map.get(pos).copy();
        legacy.getCompound(RUINS).remove(SurveyEvidence.MARK);
        var restored = filled(surface, level, pos);
        restored.setData(ModAttachments.ISLAND_FEATURES, legacy.copy());
        surface.decorate(world, restored);
        h.assertTrue(legacy.equals(restored.getData(ModAttachments.ISLAND_FEATURES)), "Restamped an old shard");
        map.put(pos, legacy);
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, map::get) == Origin.MIXED, "Old and new shard joined");
        var done = filled(surface, level, pos);
        done.setPersistedStatus(ChunkStatus.FEATURES);
        surface.decorate(world, done);
        h.assertFalse(done.hasData(ModAttachments.ISLAND_FEATURES), "Repaired a finished chunk");
        var obstructed = filled(surface, level, pos);
        obstructed.setBlockState(seal.target(), Blocks.BEDROCK.defaultBlockState(), false);
        surface.decorate(world, obstructed);
        h.assertTrue(obstructed.getBlockState(seal.target()).is(Blocks.BEDROCK)
                && (!obstructed.hasData(ModAttachments.ISLAND_FEATURES)
                    || !obstructed.getData(ModAttachments.ISLAND_FEATURES).contains(RUINS)),
                "Failed construction must not obtain a site record");
        h.succeed();
    }

    private static ProtoChunk filled(IslandSurface surface, ServerLevel level, ChunkPos pos) {
        var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
        var fill = surface.fill(chunk);
        if (fill == null || fill.join() != chunk) throw new AssertionError("Missing real NOISE pass");
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        return chunk;
    }

    private static LandmarkPlot.Layout ruins() {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var sites = new IslandSites(atlas, terrain, false);
        return LandmarkPlot.plan(atlas, terrain, sites,
                sites.all().stream().filter(s -> s.kind() == IslandSites.Kind.RUINS).findFirst().orElseThrow());
    }

    private static Map<ChunkPos, CompoundTag> receipts(LandmarkPlot.Layout layout, boolean current) {
        var out = new HashMap<ChunkPos, CompoundTag>();
        var key = layout.footprint().site();
        layout.chunks().forEach((pos, batch) -> {
            var tag = new CompoundTag();
            tag.putUUID("world", WORLD);
            tag.putInt("atlas", key.layoutVersion());
            tag.putBoolean("story", key.main());
            tag.putInt("col", key.islandColumn());
            tag.putInt("row", key.islandRow());
            tag.putLong("chunk", pos.toLong());
            var part = new CompoundTag();
            part.putLong("origin", key.centre().asLong());
            part.putInt("verified", batch.edits().size());
            var feet = new CompoundTag();
            var targets = new CompoundTag();
            for (var point : batch.anchors()) {
                feet.putLong(point.name(), point.feet().asLong());
                targets.putLong(point.name(), point.target().asLong());
            }
            part.put("anchors", feet);
            part.put("targets", targets);
            if (current) SurveyEvidence.markNew(part, WORLD,
                    new PlacedChunk(key, pos, batch.edits().size(), batch.anchors()));
            tag.put(RUINS, part);
            out.put(pos, tag);
        });
        return out;
    }
}
