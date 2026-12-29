package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The real FEATURES writer supplies all blocks, anchors, receipt shards and chest NBT. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenGroundGameTests {
    private static final String BATCH = "denGround01";
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("9bd34d9b-5826-4c8c-ac62-791de0a6deb1");
    private static final BlockPos CENTRE = new BlockPos(7234, 95, -2710);
    private static final BlockPos LOOKOUT = new BlockPos(7227, 95, -2710);
    private static final BlockPos BOX = new BlockPos(7240, 95, -2705);

    private record Patch(GameTestHelper h, IslandSurface surface, Map<ChunkPos, ProtoChunk> parts,
                         BlockPos box, BlockPos brick, CompoundTag saved) {
        ProtoChunk owner(BlockPos p) { return Objects.requireNonNull(parts.get(new ChunkPos(p))); }
        BlockState state(BlockPos p) { return owner(p).getBlockState(p); }
        DemonChestEntity load(BlockPos pos, CompoundTag tag) {
            var entity = BlockEntity.loadStatic(pos, state(pos), tag.copy(), h.getLevel().registryAccess());
            if (!(entity instanceof DemonChestEntity chest)) throw new AssertionError("Unreadable den chest " + pos);
            return chest;
        }
        DenGround inspect(BlockPos click, DemonChestEntity entity) {
            return DenGround.verify(WORLD, surface, click, parts::get, at -> entity);
        }
        DenGround at(BlockPos click) { return inspect(click, load(box, saved)); }
        int fitMask(DenGround den, float scale) {
            var dimensions = ModContent.PAX_COYOTE.get().getDimensions().scale(scale);
            int mask = 0;
            guards: for (int slot = 0; slot < 6; slot++) {
                var feet = den.pads().get(slot);
                var body = dimensions.makeBoundingBox(feet.getBottomCenter());
                for (var cell : BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 1, 1))) {
                    var shape = state(cell).getCollisionShape(owner(cell), cell);
                    for (var box : shape.toAabbs()) if (box.move(cell).intersects(body)) continue guards;
                }
                mask |= 1 << slot;
            }
            return mask;
        }
        void denyFloor(BlockPos floor) {
            var old = state(floor);
            try {
                owner(floor).setBlockState(floor, Blocks.STONE.defaultBlockState(), false);
                h.assertTrue(at(box) == null && at(brick) == null, "Foreign floor " + floor);
            } finally {
                owner(floor).setBlockState(floor, old, false);
            }
        }
    }

    private static Patch generate(GameTestHelper h, BlockPos centre, boolean structures) {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var surface = new IslandSurface(new DemonAtlas(SEED), structures, WORLD);
        var footprints = surface.footprints(centre.getX(), centre.getZ());
        var plot = footprints.stream().filter(f -> f.site().kind() == IslandSites.Kind.DEN).findFirst().orElseThrow();
        h.assertValueEqual(plot.site().centre(), centre, "Den origin");
        var brick = plot.anchors().stream().filter(a -> a.name().equals("lookout")).findFirst().orElseThrow().target();
        var claim = plot.anchors().stream().filter(a -> a.role() == IslandLandmarks.Role.CONTAINER)
                .findFirst().orElseThrow().feet();
        var owners = new HashSet<>(plot.chunks());
        // The cache may be on an adjacent shard outside the authored footprint.
        for (var face : Direction.Plane.HORIZONTAL) owners.add(new ChunkPos(claim.relative(face)));
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world read " + method.getName());
                });
        var parts = new HashMap<ChunkPos, ProtoChunk>();
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (var key : owners) {
            var part = new ProtoChunk(key, UpgradeData.EMPTY, level, registry, null);
            var fill = surface.fill(part);
            h.assertTrue(fill != null && fill.join() == part, "Fill " + key);
            part.setPersistedStatus(ChunkStatus.CARVERS);
            h.assertTrue(surface.decorate(world, part), "Decorate " + key);
            part.setPersistedStatus(ChunkStatus.FEATURES);
            parts.put(key, part);
        }
        for (var face : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
            var pos = claim.relative(face).above(dy);
            var owner = parts.get(new ChunkPos(pos));
            if (!owner.getBlockState(pos).is(DemonChests.get("coyote_seal_chest"))) continue;
            var saved = owner.getBlockEntityNbtForSaving(pos, level.registryAccess());
            return new Patch(h, surface, parts, pos, brick, Objects.requireNonNull(saved).copy());
        }
        throw new AssertionError("No real seal chest beside " + claim);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRecognisesOnlyTheLookoutFloorAndOriginalClasp(GameTestHelper h) {
        for (boolean structures : new boolean[]{false, true}) {
            var p = generate(h, CENTRE, structures);
            var den = Objects.requireNonNull(p.at(LOOKOUT));
            h.assertTrue(den.world().equals(WORLD) && den.centre().equals(CENTRE) && den.lookout().equals(LOOKOUT)
                    && den.chest().equals(BOX) && den.equals(p.at(BOX)), "Both original interactions");
            h.assertTrue(p.at(LOOKOUT.above()) == null && p.at(BOX.north().below()) == null && p.at(CENTRE) == null,
                    "Approach and claim brick must not start a den");
            h.assertValueEqual(den.pads(), List.of(new BlockPos(7231, 95, -2713), new BlockPos(7231, 96, -2707),
                    new BlockPos(7234, 95, -2713), new BlockPos(7234, 95, -2707),
                    new BlockPos(7237, 95, -2713), new BlockPos(7237, 95, -2707)), "Ordered guard feet");
            for (var feet : den.pads()) {
                h.assertTrue(DenGround.guard(p.owner(feet), feet) && p.at(feet.below()) == null, "Guard " + feet);
            }
            h.assertTrue(p.fitMask(den, 1F) == 63 && p.fitMask(den, 1.10F) == 62,
                    "All six ordinary guards fit, but reserve a later slot for the founder");
            h.assertTrue(DenGround.verify(UUID.randomUUID(), p.surface, BOX, p.parts::get,
                    at -> p.load(BOX, p.saved)) == null, "Foreign world");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denNegativeIslandRequiresEnabledStructuresAndActualReceipts(GameTestHelper h) {
        var remote = new BlockPos(-25378, 89, -25510);
        var p = generate(h, remote, true);
        var den = Objects.requireNonNull(p.at(p.brick));
        h.assertTrue(den.equals(p.at(p.box)) && den.centre().equals(remote), "Signed remote coordinates");
        var off = new IslandSurface(new DemonAtlas(SEED), false, WORLD);
        h.assertTrue(DenGround.verify(WORLD, off, p.box, p.parts::get, at -> p.load(p.box, p.saved)) == null,
                "An old enabled stamp cannot revive an absent remote plan");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denRetainsProvenanceAfterUnlockButDeniesMovedAndCopiedNbt(GameTestHelper h) {
        var p = generate(h, CENTRE, true);
        var initial = p.state(BOX);
        var owner = p.owner(BOX);
        var entity = p.load(BOX, p.saved);
        var pending = Objects.requireNonNull(entity.denMarker());
        pending.remove("origin");
        h.assertTrue(p.inspect(BOX, entity) != null, "Caller mutated the retained marker");
        var saved = entity.saveWithFullMetadata(h.getLevel().registryAccess());
        for (boolean locked : new boolean[]{false, true}) for (boolean open : new boolean[]{false, true}) {
            var model = initial.setValue(DemonChestBlock.OPEN, open).setValue(DemonChestBlock.LOCKED, locked);
            owner.setBlockState(BOX, model, false);
            h.assertTrue(p.inspect(BOX, p.load(BOX, saved)) != null, "Restored clasp state " + locked + "/" + open);
        }
        owner.setBlockState(BOX, initial.setValue(DemonChestBlock.FACING, Direction.SOUTH), false);
        h.assertTrue(p.at(BOX) == null, "Rotated seal");
        owner.setBlockState(BOX, initial, false);
        for (String key : List.of("world", "origin", "format", "pos", "feet", "face", "source")) {
            var bad = saved.copy();
            bad.getCompound(IslandCaches.SOURCE).remove(key);
            h.assertTrue(p.inspect(LOOKOUT, p.load(BOX, bad)) == null, "Missing marker field " + key);
        }
        var blank = saved.copy();
        blank.remove(IslandCaches.SOURCE);
        h.assertTrue(p.inspect(BOX, p.load(BOX, blank)) == null, "Player chest without saved marker");
        var moved = BOX.west();
        var old = p.state(moved);
        p.owner(moved).setBlockState(moved, initial, false);
        try {
            var copy = p.load(moved, saved);
            h.assertTrue(p.inspect(moved, copy) == null && p.inspect(LOOKOUT, copy) == null, "Copied or moved box");
        } finally {
            p.owner(moved).setBlockState(moved, old, false);
        }
        p.denyFloor(BOX.below());
        p.denyFloor(LOOKOUT);
        p.denyFloor(BOX.north().below());
        h.assertTrue(p.at(BOX) != null, "Restored genuine den");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denNeedsEveryOriginalShardAndLiveGuardSupport(GameTestHelper h) {
        var p = generate(h, CENTRE, true);
        var den = Objects.requireNonNull(p.at(BOX));
        var plot = p.surface.footprints(CENTRE.getX(), CENTRE.getZ()).stream()
                .filter(f -> f.site().kind() == IslandSites.Kind.DEN).findFirst().orElseThrow();
        h.assertTrue(plot.chunks().size() > 1, "Expected a cross-chunk den");
        var box = p.load(BOX, p.saved);
        for (var pos : plot.chunks()) {
            var part = p.parts.remove(pos);
            h.assertTrue(DenGround.verify(WORLD, p.surface, BOX, p.parts::get,
                    at -> box) == null, "Missing shard " + pos);
            p.parts.put(pos, part);
            var old = part.getData(ModAttachments.ISLAND_FEATURES).copy();
            for (var key : List.of("origin", "survey", "verified", "targets")) {
                var bad = old.copy();
                bad.getCompound("site_den").remove(key);
                part.setData(ModAttachments.ISLAND_FEATURES, bad);
                h.assertTrue(p.at(BOX) == null, "Missing " + key + " in " + pos);
            }
            part.setData(ModAttachments.ISLAND_FEATURES, old);
        }
        var boxOwner = p.owner(BOX);
        var old = boxOwner.getData(ModAttachments.ISLAND_FEATURES).copy();
        var copy = old.copy();
        copy.getCompound("caches").remove(Long.toString(BOX.asLong()));
        boxOwner.setData(ModAttachments.ISLAND_FEATURES, copy);
        h.assertTrue(p.at(LOOKOUT) == null, "A block entity cannot supply a missing chunk witness");
        boxOwner.setData(ModAttachments.ISLAND_FEATURES, old);
        var feet = den.pads().get(4);
        var chunk = p.owner(feet);
        for (var pos : List.of(feet.below(2), feet.below(), feet, feet.above())) {
            var state = p.state(pos);
            chunk.setBlockState(pos, pos.equals(feet) ? Blocks.WATER.defaultBlockState() : Blocks.STONE.defaultBlockState(), false);
            h.assertFalse(DenGround.guard(chunk, feet), "Edited guard cell " + pos);
            chunk.setBlockState(pos, state, false);
        }
        h.assertTrue(den.equals(p.at(LOOKOUT)) && DenGround.guard(chunk, feet), "Restore all witnesses");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denPadRejectsPlayersAndTheFoundersWiderShoulder(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var owner = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var feet = new BlockPos(owner.getMinBlockX() + 7, level.getMaxBuildHeight() - 16, owner.getMinBlockZ() + 7);
        var wolf = Objects.requireNonNull(ModContent.PAX_COYOTE.get().create(level));
        var side = feet.east();
        h.assertTrue(level.getBlockState(side).isAir() && level.getBlockEntity(side) == null
                && DenGround.clear(level, feet, null), "Empty hot cell");
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(feet.getBottomCenter());
            h.assertFalse(DenGround.clear(level, feet, null) || DenGround.clear(level, feet, player), "Occupied by a player");
            player.moveTo(feet.west(4).getBottomCenter());
            wolf.moveTo(feet.getBottomCenter());
            h.assertTrue(level.addFreshEntity(wolf) && level.getEntity(wolf.getUUID()) == wolf, "Indexed guard");
            h.assertTrue(DenGround.clear(level, feet, wolf) && !DenGround.clear(level, feet, null), "Self exemption only");
            h.assertTrue(level.setBlock(side, Blocks.STONE.defaultBlockState(), 2), "One-block rise");
            h.assertTrue(DenGround.clear(level, feet, wolf), "Ordinary guard fits the single column");
            Objects.requireNonNull(wolf.getAttribute(Attributes.SCALE)).setBaseValue(1.10);
            wolf.refreshDimensions();
            h.assertFalse(DenGround.clear(level, feet, wolf), "A founder must not clip the next column");
        } finally {
            wolf.discard();
            if (level.getBlockState(side).is(Blocks.STONE)) level.setBlock(side, Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denClosedCylinderAndColdQueriesFailClosed(GameTestHelper h) {
        h.assertTrue(DenGround.inside(CENTRE, CENTRE.east(18).above(7))
                && DenGround.inside(CENTRE, CENTRE.north(18).below(7)), "Exact cylinder boundaries");
        h.assertFalse(DenGround.inside(CENTRE, CENTRE.west(18).north())
                || DenGround.inside(CENTRE, CENTRE.below(8))
                || DenGround.inside(CENTRE, new BlockPos(Integer.MIN_VALUE, CENTRE.getY(), Integer.MAX_VALUE)),
                "Box or overflow accepted");
        var level = h.getLevel();
        var source = level.getChunkSource();
        var forged = new DenGround(WORLD, CENTRE, LOOKOUT, BOX, List.of());
        int before = source.getLoadedChunksCount();
        h.assertTrue(source.getChunkNow(BOX.getX() >> 4, BOX.getZ() >> 4) == null, "Cold den control");
        h.assertTrue(DenGround.at(level, BOX) == null && !forged.authentic(level)
                && forged.pad(level, 0, null) == null && !forged.safe(level, CENTRE), "Unverified test world");
        h.assertTrue(source.getLoadedChunksCount() == before
                && source.getChunkNow(BOX.getX() >> 4, BOX.getZ() >> 4) == null, "No ticket for a distant den");
        h.succeed();
    }

    private DenGroundGameTests() {}
}
