package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.ProtoChunkTicks;
import net.neoforged.neoforge.attachment.AttachmentHolder;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Real NOISE and FEATURES on detached chunks. Discovery starts at the server's target and evidence checks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandSurveyRealSitesGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("74000000-0000-4000-8000-000000000001");
    private static final UUID READER = UUID.fromString("74000000-0000-4000-8000-000000000002");

    @GameTest(template = "empty")
    public static void realMainIslandSurveyWithoutStructures(GameTestHelper h) throws IOException {
        verify(h, false, List.of("bones", "salt_fall", "ruins"));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void realMainIslandSurveyWithStructures(GameTestHelper h) throws IOException {
        verify(h, true, List.of("bones", "wreck", "mine"));
        h.succeed();
    }

    private static void verify(GameTestHelper h, boolean structures, List<String> expected) throws IOException {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        var island = atlas.main();
        var surface = new IslandSurface(atlas, structures, WORLD);
        var core = IslandSurveyPlan.choose(surface.structuresEnabled(), surface.surveySites(WORLD, island));
        h.assertValueEqual(core.stream().map(Site::id).toList(), expected, "Expected the real main-island trio");

        var footprints = new HashMap<Site, Footprint>();
        for (var fp : surface.footprints(island.x(), island.z())) {
            footprints.put(Site.from(fp.site()), fp);
        }
        var shards = new LinkedHashSet<ChunkPos>();
        @Nullable IslandCaves.MaintenanceChest mine = null;
        for (Site site : core) {
            if (site.id().equals("mine")) {
                var terrain = new IslandTerrain(atlas, island);
                mine = new IslandCaves(atlas, terrain, new IslandSites(atlas, terrain, structures))
                        .maintenanceChest(structures).orElseThrow();
                h.assertValueEqual(mine.box(), site.origin(), "Survey plan identifies the original maintenance chest");
                for (var witness : mine.witnesses()) shards.add(new ChunkPos(witness.pos()));
            } else {
                var fp = footprints.get(site);
                h.assertTrue(fp != null, "Survey plan has an exact footprint for " + site);
                shards.addAll(fp.chunks());
            }
        }
        var restored = generateAndRestore(level, surface, List.copyOf(shards));
        var data = new IslandDiscoveryData();
        for (Site expectedSite : core) {
            h.assertFalse(data.recordSurvey(WORLD, READER, island, core), "Incomplete until " + expectedSite.id());
            if (expectedSite.id().equals("mine")) {
                var site = inspectMine(h, surface, Objects.requireNonNull(mine), restored);
                h.assertValueEqual(site, expectedSite, "Hanging lamp resolves to the exact mine origin");
                h.assertValueEqual(data.visit(WORLD, READER, site, Origin.CURRENT), Change.COMPLETE,
                        "A verified original mine becomes one personal observation");
            } else {
                var fp = footprints.get(expectedSite);
                var site = Site.from(fp.site());
                var origin = SurveyEvidence.origin(WORLD, fp, restored::receipt);
                h.assertValueEqual(origin, Origin.CURRENT, "First FEATURES evidence survived for " + site.id());
                if (site.id().equals("ruins")) {
                    for (Half half : Half.values()) {
                        var anchor = fp.anchors().stream().filter(a -> a.name().equals(half.anchor)).findFirst().orElseThrow();
                        h.assertTrue(IslandDiscovery.matchesPanel(restored, anchor), "Original seal and support survived for " + half);
                        h.assertValueEqual(data.examine(WORLD, READER, site, half, origin),
                                half == Half.FIRST ? Change.HALF : Change.COMPLETE, "Personal ruin survey for " + half);
                        if (half == Half.FIRST) {
                            h.assertFalse(data.recordSurvey(WORLD, READER, island, core), "One current seal is insufficient");
                        }
                    }
                } else {
                    var target = fp.surveyTargets().keySet().stream().min(BlockPos::compareTo).orElseThrow();
                    var state = restored.getBlockState(target);
                    h.assertTrue(IslandDiscovery.possibleTarget(restored.receipt(new ChunkPos(target)), state)
                                    && IslandDiscovery.verifiedTarget(WORLD, fp, target, state, restored::receipt),
                            "The real block and restored proof agree at " + site.id() + " " + target);
                    h.assertValueEqual(data.visit(WORLD, READER, site, origin), Change.COMPLETE,
                            "Original target resolves to the survey-plan origin for " + site.id());
                }
            }
        }

        h.assertTrue(data.recordSurvey(WORLD, READER, island, core), "Three original observations complete this real island plan");
        var saved = data.save(new CompoundTag(), level.registryAccess());
        var reopened = IslandDiscoveryData.load(nbtRoundTrip(saved), level.registryAccess());
        h.assertValueEqual(reopened.selected(WORLD, READER), CoastMark.of(island), "The exact island mark survives reload");
        h.assertTrue(reopened.recordSurvey(WORLD, READER, island, core), "The same three original addresses recheck after reload");
    }

    private static Site inspectMine(GameTestHelper h, IslandSurface surface, IslandCaves.MaintenanceChest mine,
                                    RestoredChunks restored) {
        BlockPos lamp = mine.witnesses().stream().filter(w -> w.state().is(DemonBlocks.get("directional_mine_lamp")))
                .map(IslandCaves.MineWitness::pos).findFirst().orElseThrow();
        var stamp = restored.receipt(new ChunkPos(lamp));
        var state = restored.getBlockState(lamp);
        var caches = surface.caches(lamp);
        h.assertTrue(stamp != null && caches != null && IslandCaches.possibleSurveyLamp(stamp, state),
                "A real hanging lamp and its owner stamp survived chunk NBT");
        h.assertTrue(restored.chunks().get(new ChunkPos(mine.box())).getBlockEntityNbt(mine.box()) != null,
                "The original cache was placed and saved in its owning chunk");
        var found = caches.surveyedMine(lamp, state, restored::receipt);
        if (found == null) throw new AssertionError("Missing original mine survey at " + lamp);
        return found;
    }

    private static RestoredChunks generateAndRestore(ServerLevel level, IslandSurface surface, List<ChunkPos> shards)
            throws IOException {
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected generation-world access " + method.getName());
                });
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        for (var pos : shards.reversed()) {
            var generated = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
            var fill = surface.fill(generated);
            if (fill == null || fill.join() != generated) throw new AssertionError("Missing real NOISE at " + pos);
            generated.setPersistedStatus(ChunkStatus.CARVERS);
            if (!surface.decorate(world, generated)) throw new AssertionError("Missing real FEATURES at " + pos);
            generated.setPersistedStatus(ChunkStatus.FEATURES);
            chunks.put(pos, restore(level, pos, nbtRoundTrip(ChunkSerializer.write(level, generated))));
        }
        return new RestoredChunks(level, Map.copyOf(chunks));
    }

    // Decode saved palettes and attachments on one new detached chunk. ChunkSerializer.read would
    // schedule POI or light work against the GameTest level even for these unrelated coordinates.
    private static ProtoChunk restore(ServerLevel level, ChunkPos pos, CompoundTag saved) {
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var biomeCodec = PalettedContainer.codecRO(biomes.asHolderIdMap(), biomes.holderByNameCodec(),
                PalettedContainer.Strategy.SECTION_BIOMES, biomes.getHolderOrThrow(Biomes.PLAINS));
        var stateCodec = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC,
                PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState());
        var sections = new LevelChunkSection[level.getSectionsCount()];
        var sectionTags = saved.getList(ChunkSerializer.SECTIONS_TAG, Tag.TAG_COMPOUND);
        for (Tag entry : sectionTags) {
            var section = (CompoundTag) entry;
            if (!section.contains("block_states", Tag.TAG_COMPOUND)) continue;
            int index = level.getSectionIndexFromSectionY(section.getByte("Y"));
            var states = stateCodec.parse(NbtOps.INSTANCE, section.getCompound("block_states")).getOrThrow();
            var palette = biomeCodec.parse(NbtOps.INSTANCE, section.getCompound("biomes")).getOrThrow();
            sections[index] = new LevelChunkSection(states, palette);
        }
        var restored = new ProtoChunk(pos, UpgradeData.EMPTY, sections, new ProtoChunkTicks<>(),
                new ProtoChunkTicks<>(), level, biomes, null);
        restored.setPersistedStatus(ChunkStatus.byName(saved.getString("Status")));
        if (saved.contains(AttachmentHolder.ATTACHMENTS_NBT_KEY, Tag.TAG_COMPOUND)) {
            restored.readAttachmentsFromNBT(level.registryAccess(), saved.getCompound(AttachmentHolder.ATTACHMENTS_NBT_KEY));
        }
        for (Tag entry : saved.getList("block_entities", Tag.TAG_COMPOUND)) {
            restored.setBlockEntityNbt((CompoundTag) entry);
        }
        return restored;
    }

    private static CompoundTag nbtRoundTrip(CompoundTag tag) throws IOException {
        var compressed = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, compressed);
        return NbtIo.readCompressed(new ByteArrayInputStream(compressed.toByteArray()), NbtAccounter.unlimitedHeap());
    }

    private record RestoredChunks(LevelHeightAccessor height, Map<ChunkPos, ProtoChunk> chunks) implements BlockGetter {
        @Nullable CompoundTag receipt(ChunkPos pos) {
            var chunk = chunks.get(pos);
            return chunk == null ? null : chunk.getExistingDataOrNull(ModAttachments.ISLAND_FEATURES.get());
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            var chunk = chunks.get(new ChunkPos(pos));
            return chunk == null ? Blocks.BEDROCK.defaultBlockState() : chunk.getBlockState(pos);
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getHeight() { return height.getHeight(); }
        @Override public int getMinBuildHeight() { return height.getMinBuildHeight(); }
    }
}
