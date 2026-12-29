package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandCacheGenerationGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("12a2f387-36c4-4eab-8759-2f623b035e16");
    private static final String T1 = "camp_crate";
    private static final String T2 = "workshop_chest";
    private static final String T3 = "spiral_coffer";
    private static final String T4 = "coyote_seal_chest";
    private static final ResourceLocation STORAGE = id("demon_chest");
    private static final Set<ResourceLocation> CACHES = Set.of(id(T1), id(T2), id(T3), id(T4));
    private static final String SOURCE = "jobless_cache";
    private static final BlockPos FIRE = new BlockPos(7598, 75, -2955);

    private record Box(String source, String type, BlockPos position, Direction facing, BlockPos approach,
                       BlockPos siteOrigin) {
        CompoundTag marker() {
            var tag = new CompoundTag();
            tag.putInt("format", 1);
            tag.putUUID("world", WORLD);
            tag.putLong("pos", position.asLong());
            tag.putLong("feet", approach.asLong());
            tag.putString("id", type);
            tag.putString("source", source);
            tag.putString("face", facing.getName());
            if (siteOrigin != null) tag.putLong("origin", siteOrigin.asLong());
            return tag;
        }
    }

    private record CacheProof(BlockState state, CompoundTag chunkEntry, CompoundTag entityOrigin) {}

    private record Readback(Map<BlockPos, CacheProof> boxes, Map<ChunkPos, CompoundTag> generation) {}

    private static final class LocalChunk extends ProtoChunk {
        int writes;

        LocalChunk(ServerLevel level, ChunkPos pos) {
            super(pos, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            // Vanilla heightmap priming samples a mutable section-local cursor.
            if (!(pos instanceof BlockPos.MutableBlockPos && (pos.getX() | pos.getZ()) >>> 4 == 0)) owner(pos);
            return super.getBlockState(pos);
        }

        @Override public FluidState getFluidState(BlockPos pos) {
            owner(pos);
            return super.getFluidState(pos);
        }

        @Override public BlockState setBlockState(BlockPos pos, BlockState state, boolean moving) {
            owner(pos);
            writes++;
            return super.setBlockState(pos, state, moving);
        }

        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            owner(pos);
            return super.getBlockEntity(pos);
        }

        @Override public CompoundTag getBlockEntityNbt(BlockPos pos) {
            owner(pos);
            return super.getBlockEntityNbt(pos);
        }

        @Override public void setBlockEntity(BlockEntity entity) {
            owner(entity.getBlockPos());
            super.setBlockEntity(entity);
        }

        @Override public void setBlockEntityNbt(CompoundTag tag) {
            owner(BlockEntity.getPosFromTag(tag));
            super.setBlockEntityNbt(tag);
        }

        private void owner(BlockPos pos) {
            if (!getPos().equals(new ChunkPos(pos))) {
                throw new AssertionError("FEATURES must stay in its supplied chunk " + getPos() + ": " + pos);
            }
        }
    }

    @GameTest(template = "empty")
    public static void structureEnabledCachesKeepTheirSourcesInEitherFeaturesOrder(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var expected = expectedBoxes();
        var owners = candidateChunks(h, atlas, expected);
        var surface = surface(h, atlas, true);
        var forward = generate(h, surface, owners);
        var reverse = generate(h, surface(h, new DemonAtlas(SEED), true), owners.reversed());

        var a = readback(h, forward, expected);
        var b = readback(h, reverse, expected);
        verifyAllReceipts(h, surface, a);
        h.assertTrue(a.equals(b), "Same world identity has the same boxes and receipts in opposite orders");

        var hearth = new ChunkPos(FIRE);
        var supply = new ChunkPos(expected.getFirst().position());
        h.assertTrue(!hearth.equals(supply), "The supply crate must exercise a separate owning chunk");
        h.assertTrue(a.generation().get(hearth).getLong("camp") == FIRE.asLong(), "Original hearth receipt survives");
        var boxOnly = a.generation().get(supply);
        h.assertTrue(boxOnly != null && !boxOnly.contains("camp")
                && boxOnly.getAllKeys().stream().noneMatch(key -> key.startsWith("site_"))
                && boxOnly.getCompound("caches").size() == 1, "Box-only owner has its own entry and no borrowed hearth");

        var owner = forward.get(supply);
        var complete = owner.getData(ModAttachments.ISLAND_FEATURES).copy();
        var marker = owner.getBlockEntityNbtForSaving(expected.getFirst().position(), h.getLevel().registryAccess()).copy();
        int writes = owner.writes;
        var replay = surface(h, new DemonAtlas(SEED), true);
        owner.setPersistedStatus(ChunkStatus.CARVERS);
        decorate(h, replay, owner);
        h.assertTrue(owner.writes == writes && complete.equals(owner.getData(ModAttachments.ISLAND_FEATURES))
                && marker.equals(owner.getBlockEntityNbtForSaving(expected.getFirst().position(), h.getLevel().registryAccess())),
                "Replay of a recorded chunk must not reinstall the crate");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void structureDisabledStillCreatesTheMainRuinAndDenBoxes(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var all = expectedBoxes();
        var retained = all.stream().filter(box -> box.type().equals(T3) || box.type().equals(T4)).toList();
        var owners = candidateChunks(h, atlas, all);
        var surface = surface(h, atlas, false);
        var chunks = generate(h, surface, owners.reversed());
        var proof = readback(h, chunks, retained);
        verifyAllReceipts(h, surface, proof);
        h.assertTrue(proof.boxes().size() == 2, "Only the two required main-island caches survive structures off");

        var hearth = proof.generation().get(new ChunkPos(FIRE));
        h.assertTrue(hearth != null && hearth.getLong("camp") == FIRE.asLong(),
                "The hearth remains even when its artificial supply crate is omitted");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void completedAndPreviouslyRecordedChunksCannotReceiveNewCaches(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var surface = surface(h, atlas, true);
        var camp = expectedBoxes().getFirst();
        var owner = new ChunkPos(camp.position());
        var completed = filled(h.getLevel(), surface, owner);
        var existing = completed.getBlockState(camp.position());
        completed.setPersistedStatus(ChunkStatus.FEATURES);
        int completedWrites = completed.writes;
        decorate(h, surface, completed);
        h.assertTrue(completed.writes == completedWrites && completed.getBlockState(camp.position()) == existing
                && completed.getBlockEntityNbtForSaving(camp.position(), h.getLevel().registryAccess()) == null
                && !completed.hasData(ModAttachments.ISLAND_FEATURES), "An old FEATURES chunk is not repaired");

        var partial = filled(h.getLevel(), surface, owner);
        var legacy = new CompoundTag();
        legacy.putUUID("world", WORLD);
        legacy.putInt("atlas", DemonAtlas.VERSION);
        legacy.putLong("chunk", owner.toLong());
        legacy.putBoolean("story", true);
        legacy.putInt("col", atlas.main().col());
        legacy.putInt("row", atlas.main().row());
        partial.setData(ModAttachments.ISLAND_FEATURES, legacy.copy());
        var before = partial.getBlockState(camp.position());
        int partialWrites = partial.writes;
        decorate(h, surface, partial);
        h.assertTrue(partial.writes == partialWrites && partial.getBlockState(camp.position()) == before
                && legacy.equals(partial.getData(ModAttachments.ISLAND_FEATURES))
                && partial.getBlockEntityNbtForSaving(camp.position(), h.getLevel().registryAccess()) == null,
                "A previously recorded piece remains untouched even before persisted FEATURES");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void existingLiveOrPendingBlockEntitiesAreNeitherOverwrittenNorAccepted(GameTestHelper h) {
        var level = h.getLevel();
        var atlas = new DemonAtlas(SEED);
        var surface = surface(h, atlas, true);
        var camp = expectedBoxes().getFirst();
        var pos = camp.position();
        var owner = new ChunkPos(pos);
        var state = Blocks.CHEST.defaultBlockState();
        var foreign = new ChestBlockEntity(pos, state);
        foreign.setItem(7, new ItemStack(Items.COPPER_INGOT, 13));
        var saved = foreign.saveWithFullMetadata(level.registryAccess());

        var live = filled(level, surface, owner);
        live.setBlockState(pos, state, false);
        live.setBlockEntity(foreign);
        decorate(h, surface, live);
        h.assertTrue(live.getBlockState(pos) == state && live.getBlockEntity(pos) == foreign
                && saved.equals(live.getBlockEntityNbtForSaving(pos, level.registryAccess()))
                && !hasCacheRecord(live, pos), "Keep the original foreign container and its exact inventory");

        var queued = filled(level, surface, owner);
        var originalState = queued.getBlockState(pos);
        h.assertTrue(originalState.isAir(), "The sentinel must be pending NBT on an otherwise valid empty cache slot");
        queued.setBlockEntityNbt(saved.copy());
        decorate(h, surface, queued);
        h.assertTrue(queued.getBlockState(pos) == originalState
                && saved.equals(queued.getBlockEntityNbt(pos)) && queued.getBlockEntity(pos) == null
                && !hasCacheRecord(queued, pos), "Pending foreign NBT prevents placement without being loaded or rewritten");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void playerPlacedSupplyBoxesHaveNoNaturalCacheReceipt(GameTestHelper h) {
        var level = h.getLevel();
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(2, 2, 3)));
            int column = 2;
            for (var type : List.of(T1, T2, T3)) {
                var support = h.absolutePos(new BlockPos(column++, 1, 2));
                var box = support.above();
                level.setBlock(support, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(box, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                player.moveTo(Vec3.atBottomCenterOf(support.south().above()));
                var stack = new ItemStack(BuiltInRegistries.BLOCK.get(id(type)));
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0, 0.5, 0), Direction.UP, support, false);
                var result = stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
                var entity = level.getBlockEntity(box);
                h.assertTrue(result.consumesAction() && id(type).equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(box).getBlock()))
                        && entity != null && STORAGE.equals(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType())),
                        "Normal BlockItem placement creates a player storage box: " + type);
                var tag = entity.saveWithFullMetadata(level.registryAccess());
                emptyStorage(h, tag, type);
                h.assertTrue(entity instanceof Container inventory && inventory.getContainerSize() == 27
                        && !tag.contains(SOURCE) && !hasCacheRecord(level.getChunkAt(box), box),
                        "Manual storage never adopts a generated source: " + type);
            }
        });
        h.succeed();
    }

    private static IslandSurface surface(GameTestHelper h, DemonAtlas atlas, boolean structures) {
        // The detached test world bypasses DemonWorlds.bind, including its palette initialization.
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        return new IslandSurface(atlas, structures, WORLD);
    }

    private static void verifyAllReceipts(GameTestHelper h, IslandSurface surface, Readback result) {
        for (var e : result.boxes().entrySet()) {
            var pos = e.getKey();
            var box = e.getValue();
            var cache = surface.caches(pos);
            var seat = cache.original(pos, box.state(), box.entityOrigin(), result.generation()::get);
            h.assertTrue(seat != null, "The complete generated site must recognize its actual cache: " + pos);
            if (seat.site() == null) continue;
            for (var missing : seat.site().chunks()) {
                var partial = cache.original(pos, box.state(), box.entityOrigin(),
                        key -> missing.equals(key) ? null : result.generation().get(key));
                h.assertTrue(partial == null, "An absent generation receipt forbids claiming: " + missing);
            }
        }
    }

    private static List<Box> expectedBoxes() {
        // Frozen main-island survey, independently recorded before the FEATURES writer was connected.
        return List.of(
                new Box("arrival", T1, new BlockPos(7603, 75, -2955), Direction.WEST,
                        new BlockPos(7602, 75, -2955), null),
                new Box("camp_cache", T1, new BlockPos(8991, 93, -4144), Direction.SOUTH,
                        new BlockPos(8991, 93, -4143), new BlockPos(8988, 93, -4140)),
                new Box("hold", T1, new BlockPos(10223, 64, -3018), Direction.WEST,
                        new BlockPos(10222, 64, -3018), new BlockPos(10219, 64, -3019)),
                new Box("shelter", T1, new BlockPos(8506, 87, -3980), Direction.EAST,
                        new BlockPos(8507, 88, -3980), new BlockPos(8512, 88, -3987)),
                new Box("lower_cache", T1, new BlockPos(8547, 79, -3363), Direction.EAST,
                        new BlockPos(8548, 79, -3363), new BlockPos(8554, 82, -3353)),
                new Box("maintenance", T2, new BlockPos(9406, 32, -3476), Direction.NORTH,
                        new BlockPos(9406, 32, -3477), null),
                new Box("stone_casket", T3, new BlockPos(8765, 86, -3084), Direction.SOUTH,
                        new BlockPos(8765, 86, -3083), new BlockPos(8763, 86, -3080)),
                new Box("claim_site", T4, new BlockPos(7240, 95, -2705), Direction.NORTH,
                        new BlockPos(7240, 95, -2706), new BlockPos(7234, 95, -2710))
        );
    }

    private static List<ChunkPos> candidateChunks(GameTestHelper h, DemonAtlas atlas, List<Box> boxes) {
        Set<ChunkPos> chunks = new HashSet<>();
        chunks.add(new ChunkPos(FIRE));
        for (var box : boxes) {
            chunks.add(new ChunkPos(box.position()));
            chunks.add(new ChunkPos(box.approach()));
        }
        // Include even remote shards, not just the box and the approach.
        for (var fp : surface(h, atlas, true).footprints(FIRE.getX(), FIRE.getZ())) chunks.addAll(fp.chunks());
        var terrain = new IslandTerrain(atlas, atlas.main());
        var caves = new IslandCaves(atlas, terrain, new IslandSites(atlas, terrain, true));
        var mine = caves.maintenanceChest(true).orElseThrow();
        h.assertTrue(mine.box().equals(boxes.get(5).position()) && mine.feet().equals(boxes.get(5).approach()),
                "Pinned mine design is still the reported T2 alcove");
        for (var witness : mine.witnesses()) chunks.add(new ChunkPos(witness.pos()));
        return chunks.stream().sorted(Comparator.comparingInt((ChunkPos p) -> p.x).thenComparingInt(p -> p.z)).toList();
    }

    private static Map<ChunkPos, LocalChunk> generate(GameTestHelper h, IslandSurface surface, List<ChunkPos> order) {
        Map<ChunkPos, LocalChunk> result = new HashMap<>();
        for (var owner : order) {
            var chunk = filled(h.getLevel(), surface, owner);
            decorate(h, surface, chunk);
            chunk.setPersistedStatus(ChunkStatus.FEATURES);
            result.put(owner, chunk);
        }
        return result;
    }

    private static LocalChunk filled(ServerLevel level, IslandSurface surface, ChunkPos owner) {
        var chunk = new LocalChunk(level, owner);
        var fill = surface.fill(chunk);
        if (fill == null || fill.join() != chunk) throw new AssertionError("Expected the real island NOISE pass: " + owner);
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        return chunk;
    }

    private static void decorate(GameTestHelper h, IslandSurface surface, LocalChunk chunk) {
        var level = h.getLevel();
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected detached world access: " + method.getName()
                            + " from " + chunk.getPos());
                });
        h.assertTrue(surface.decorate(world, chunk), "The island FEATURES pass must own " + chunk.getPos());
    }

    private static Readback readback(GameTestHelper h, Map<ChunkPos, LocalChunk> chunks, List<Box> expected) {
        Map<BlockPos, BlockState> actual = new HashMap<>();
        Map<ChunkPos, CompoundTag> generation = new HashMap<>();
        Set<String> recordedPositions = new HashSet<>();
        for (var chunk : chunks.values()) {
            chunk.findBlocks(state -> CACHES.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock())),
                    (pos, state) -> actual.put(pos.immutable(), state));
            if (!chunk.hasData(ModAttachments.ISLAND_FEATURES)) continue;
            var tag = chunk.getData(ModAttachments.ISLAND_FEATURES);
            generation.put(chunk.getPos(), tag.copy());
            for (String key : tag.getCompound("caches").getAllKeys()) {
                var position = BlockPos.of(Long.parseLong(key));
                h.assertTrue(chunk.getPos().equals(new ChunkPos(position)) && recordedPositions.add(key),
                        "Exactly one cache owner for " + position);
            }
        }
        var expectedPositions = expected.stream().map(Box::position).collect(Collectors.toUnmodifiableSet());
        h.assertTrue(actual.keySet().equals(expectedPositions),
                "Physical cache locations: expected " + expectedPositions + ", found " + actual.keySet());
        h.assertTrue(recordedPositions.equals(expectedPositions.stream()
                        .map(pos -> Long.toString(pos.asLong())).collect(Collectors.toUnmodifiableSet())),
                "Every physical box has one same-chunk record and there are no phantom records");

        Map<BlockPos, CacheProof> proven = new HashMap<>();
        var registry = h.getLevel().registryAccess();
        for (var box : expected) {
            var pos = box.position();
            var chunk = chunks.get(new ChunkPos(pos));
            var state = actual.get(pos);
            h.assertTrue(id(box.type()).equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()))
                    && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == box.facing()
                    && !state.getValue(BlockStateProperties.OPEN), "Correct type, facing and closed lid at " + box);
            boolean sealed = box.type().equals(T4);
            h.assertTrue(state.hasProperty(BlockStateProperties.LOCKED) == sealed
                    && (!sealed || state.getValue(BlockStateProperties.LOCKED)), "Exactly the den clasp is locked");
            var owner = generation.get(chunk.getPos());
            h.assertTrue(owner.hasUUID("world") && owner.getUUID("world").equals(WORLD)
                    && owner.getInt("atlas") == DemonAtlas.VERSION && owner.getLong("chunk") == chunk.getPos().toLong()
                    && owner.getBoolean("story"), "Owner provenance belongs to this world, atlas and chunk");

            var entry = owner.getCompound("caches").getCompound(Long.toString(pos.asLong()));
            var saved = chunk.getBlockEntityNbtForSaving(pos, registry);
            h.assertTrue(saved != null && STORAGE.toString().equals(saved.getString("id")),
                    "Stored real demon_chest NBT rather than a dummy at " + box);
            emptyStorage(h, saved, box.source());
            var marker = box.marker();
            h.assertTrue(marker.equals(entry) && marker.equals(saved.getCompound(SOURCE)),
                    "Owning chunk and block entity agree on the exact source, approach and orientation: " + box);
            var entity = BlockEntity.loadStatic(pos, state, saved.copy(), registry);
            h.assertTrue(entity != null, "Normal block entity loading accepts the placed cache");
            var origin = entity.saveWithFullMetadata(registry).getCompound(SOURCE);
            h.assertTrue(marker.equals(origin), "Saved provenance survives a real block entity NBT reload: " + box);
            if (box.type().equals(T2)) {
                h.assertTrue(owner.contains("maintenance", Tag.TAG_LONG) && owner.getLong("maintenance") == pos.asLong(),
                        "The mine carries its independent maintenance witness");
            }

            var feet = box.approach();
            var approachChunk = chunks.get(new ChunkPos(feet));
            h.assertTrue(approachChunk.getBlockState(feet).isAir() && approachChunk.getBlockState(feet.above()).isAir()
                    && approachChunk.getFluidState(feet).isEmpty() && chunk.getBlockState(pos.above()).isAir(),
                    "The original standing position and lid clearance remain usable: " + box);
            proven.put(pos, new CacheProof(state, entry.copy(), origin.copy()));
        }
        return new Readback(Map.copyOf(proven), Map.copyOf(generation));
    }

    private static void emptyStorage(GameTestHelper h, CompoundTag tag, String source) {
        var items = tag.get("Items");
        h.assertTrue(!tag.contains("LootTable") && !tag.contains("LootTableSeed")
                && (items == null || items instanceof ListTag list && list.isEmpty()), "No immediate loot in " + source);
    }

    private static boolean hasCacheRecord(ChunkAccess chunk, BlockPos pos) {
        return chunk.hasData(ModAttachments.ISLAND_FEATURES) && chunk.getData(ModAttachments.ISLAND_FEATURES)
                .getCompound("caches").contains(Long.toString(pos.asLong()), Tag.TAG_COMPOUND);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private IslandCacheGenerationGameTests() {}
}
