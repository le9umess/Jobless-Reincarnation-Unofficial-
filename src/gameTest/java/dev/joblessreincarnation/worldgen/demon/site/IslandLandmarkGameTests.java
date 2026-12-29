package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Role;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandLandmarkGameTests {
    private static final long SEED = 945601272413284209L;
    private static final WorldGenLevel NO_LEVEL = (WorldGenLevel) Proxy.newProxyInstance(
            WorldGenLevel.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
            (proxy, method, args) -> { throw new AssertionError("Unexpected world access: " + method.getName()); });

    private static final class LocalChunk extends ProtoChunk {
        final Map<BlockPos, BlockState> writes = new HashMap<>();

        LocalChunk(ServerLevel level, ChunkPos pos) {
            super(pos, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            // Heightmap priming uses a mutable local cursor.
            if (!(pos instanceof BlockPos.MutableBlockPos && (pos.getX() | pos.getZ()) >>> 4 == 0)) checkOwner(pos);
            return super.getBlockState(pos);
        }

        @Override public BlockState setBlockState(BlockPos pos, BlockState state, boolean moving) {
            checkOwner(pos);
            writes.put(pos.immutable(), state);
            return super.setBlockState(pos, state, moving);
        }

        private void checkOwner(BlockPos pos) {
            if (!getPos().equals(new ChunkPos(pos))) throw new AssertionError("Neighbour chunk access: " + pos);
        }
    }

    @GameTest(template = "empty")
    public static void sixIslandLandmarksAreWalkableAndIndependentOfChunkOrder(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var survey = new IslandSites(atlas, terrain, true);
        var landmarks = new IslandLandmarks(atlas, terrain, survey);
        var footprints = landmarks.footprints();
        h.assertTrue(footprints.size() == 6, "All six approved sites");
        for (int i = 0; i < footprints.size(); i++) {
            var site = survey.all().get(i);
            var plot = footprints.get(i);
            var chunks = base(h.getLevel(), terrain, survey, site);
            var reversed = base(h.getLevel(), terrain, survey, site);
            for (ChunkPos pos : plot.chunks()) landmarks.place(NO_LEVEL, chunks.get(pos));
            for (ChunkPos pos : plot.chunks().reversed()) landmarks.place(NO_LEVEL, reversed.get(pos));
            verifyPlot(h, site, plot, chunks);

            Set<IslandLandmarks.Anchor> witnessed = new HashSet<>();
            for (ChunkPos pos : plot.chunks()) {
                var c = chunks.get(pos);
                h.assertTrue(c.writes.equals(reversed.get(pos).writes), "Chunk order changed " + pos + " at " + site);
                var pieces = landmarks.receipts(c);
                h.assertTrue(pieces.size() == 1 && pieces.getFirst().site().equals(plot.site()), "Missing receipt " + pos);
                witnessed.addAll(pieces.getFirst().anchors());
                c.writes.clear();
                landmarks.place(NO_LEVEL, c);
                h.assertTrue(c.writes.isEmpty(), "Second visit changed " + pos);
            }
            h.assertTrue(witnessed.equals(Set.copyOf(plot.anchors())), "Anchor receipts " + site);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void aForeignContainerOrFinishedChunkCannotBeRestamped(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var survey = new IslandSites(atlas, terrain, false);
        var landmarks = new IslandLandmarks(atlas, terrain, survey);
        h.assertTrue(landmarks.footprints().size() == 4, "The main island keeps the two required and two natural sites");
        var plot = landmarks.footprints().getFirst();
        var anchor = plot.anchors().stream().filter(a -> a.role() == Role.CONTAINER).findFirst().orElseThrow();
        var c = base(h.getLevel(), terrain, survey, survey.all().getFirst()).get(new ChunkPos(anchor.feet()));
        c.setBlockState(anchor.feet(), Blocks.CHEST.defaultBlockState(), false);
        landmarks.place(NO_LEVEL, c);
        h.assertTrue(c.getBlockState(anchor.feet()).is(Blocks.CHEST) && landmarks.receipts(c).isEmpty(),
                "Foreign storage was touched or accepted as a clear reserve");
        c.setPersistedStatus(ChunkStatus.FEATURES);
        c.writes.clear();
        landmarks.place(NO_LEVEL, c);
        h.assertTrue(c.writes.isEmpty() && landmarks.receipts(c).isEmpty(), "Restamping after FEATURES");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void independentBoxSlotsKeepEveryApproachAndAllFourRotations(GameTestHelper h) {
        var directions = new HashMap<IslandSites.Kind, Set<Direction>>();
        Set<Integer> brokenSides = new HashSet<>();
        // The western island supplies the south-facing hull and a box-only chunk.
        for (int cell : new int[]{0, -1}) {
            for (long seed : cell == 0 ? new long[]{0, 1, 2, 5, 16} : new long[]{5}) {
                var atlas = new DemonAtlas(seed);
                var island = cell == 0 ? atlas.main() : atlas.wild(cell, 0).orElseThrow();
                var terrain = new IslandTerrain(atlas, island);
                var survey = new IslandSites(atlas, terrain, true);
                var landmarks = new IslandLandmarks(atlas, terrain, survey);
                var off = new IslandLandmarks(atlas, terrain, new IslandSites(atlas, terrain, false));
                var footprints = landmarks.footprints();
                h.assertTrue(footprints.size() == 6, "Six actual sites for fixture " + seed + "/" + cell);
                for (int i = 0; i < footprints.size(); i++) {
                    var plot = footprints.get(i);
                    var site = survey.all().get(i);
                    var chunks = base(h.getLevel(), terrain, survey, site);
                    var owners = new ArrayList<>(chunks.keySet());
                    var slots = owners.stream().flatMap(pos -> landmarks.boxSlots(pos).stream()).toList();
                    h.assertTrue(slots.size() == 1 && slots.getFirst().site().equals(plot.site()), "One slot " + site);
                    var slot = slots.getFirst();
                    var box = slot.box();
                    var owner = new ChunkPos(box);
                    var anchor = plot.anchors().stream().filter(a -> a.role() == Role.CONTAINER).findFirst().orElseThrow();
                    h.assertTrue(slot.anchorName().equals(anchor.name()) && slot.feet().equals(anchor.feet())
                            && anchor.target().equals(anchor.feet()), "Do not move the v1 approach or target");
                    var front = box.relative(slot.facing());
                    h.assertTrue(slot.facing().getAxis().isHorizontal() && front.getX() == slot.feet().getX()
                            && front.getZ() == slot.feet().getZ() && Math.abs(front.getY() - slot.feet().getY()) <= 1,
                            "Box faces its own adjacent approach " + slot);
                    directions.computeIfAbsent(site.kind(), k -> new HashSet<>()).add(slot.facing());
                    if (site.kind() == IslandSites.Kind.WRECK) {
                        var side = slot.facing().getOpposite().getClockWise();
                        brokenSides.add((box.getX() - site.x()) * side.getStepX() + (box.getZ() - site.z()) * side.getStepZ());
                    }
                    boolean retained = island.story() && site.kind() != IslandSites.Kind.HUNTERS
                            && site.kind() != IslandSites.Kind.WRECK;
                    var hidden = owners.stream().flatMap(pos -> off.boxSlots(pos).stream()).toList();
                    h.assertTrue(retained ? hidden.equals(slots) : hidden.isEmpty(), "Follow the active survey");
                    for (var pos : plot.chunks().reversed()) landmarks.place(NO_LEVEL, chunks.get(pos));
                    h.assertTrue(chunks.get(owner).getBlockState(box).isAir()
                            && state(chunks, box.above()).isAir() && state(chunks, box.below())
                            .isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, box.below()), "Support and lid " + slot);

                    var receipts = plot.chunks().stream().flatMap(pos -> landmarks.receipts(chunks.get(pos)).stream()).toList();
                    h.assertTrue(receipts.size() == plot.chunks().size(), "Complete original plot");
                    // A two-high obstacle excludes even a jump across the proposed box. No actual reward block.
                    chunks.get(owner).setBlockState(box, Blocks.STONE.defaultBlockState(), false);
                    chunks.get(owner).setBlockState(box.above(), Blocks.STONE.defaultBlockState(), false);
                    verifyPlot(h, site, plot, chunks);
                    h.assertTrue(landmarks.footprints().get(i).equals(plot) && receipts.equals(plot.chunks().stream()
                            .flatMap(pos -> landmarks.receipts(chunks.get(pos)).stream()).toList()), "Original receipts intact");
                    var repeated = owners.reversed().stream().flatMap(pos -> landmarks.boxSlots(pos).stream()).toList();
                    h.assertTrue(slots.equals(repeated), "Same plan on repeat in reverse chunk order");
                }
            }
        }
        for (var kind : IslandSites.Kind.values())
            h.assertTrue(directions.getOrDefault(kind, Set.of()).size() == 4, "Four cardinal facings for " + kind);
        h.assertTrue(brokenSides.equals(Set.of(-1, 1)), "Both broken hulls");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void saltCacheAcrossANegativeChunkEdgeHasAnIndependentOwner(GameTestHelper h) {
        var atlas = new DemonAtlas(5);
        var terrain = new IslandTerrain(atlas, atlas.wild(-1, 0).orElseThrow());
        var survey = new IslandSites(atlas, terrain, true);
        var first = new IslandLandmarks(atlas, terrain, survey);
        var second = new IslandLandmarks(atlas, terrain, survey);
        var feet = new BlockPos(-13761, 80, 1107);
        var box = new BlockPos(-13760, 80, 1107);
        var owner = new ChunkPos(box);
        var approach = new ChunkPos(feet);
        var slots = first.boxSlots(owner);
        h.assertTrue(slots.size() == 1 && first.boxSlots(approach).isEmpty(), "Only the box chunk reports it");
        var slot = slots.getFirst();
        h.assertTrue(slot.site().kind() == IslandSites.Kind.SALT_FALL && slot.anchorName().equals("lower_cache")
                && slot.feet().equals(feet) && slot.box().equals(box) && slot.facing() == Direction.WEST, "Exact salt cache");
        var footprint = first.footprints().stream().filter(p -> p.site().equals(slot.site())).findFirst().orElseThrow();
        h.assertTrue(footprint.chunks().contains(approach) && !footprint.chunks().contains(owner),
                "A box-only chunk must not acquire a fabricated landmark receipt");
        h.assertTrue(second.boxSlots(approach).isEmpty() && slots.equals(second.boxSlots(owner))
                && first.footprints().equals(second.footprints()), "Independent cold lookup order");
        h.succeed();
    }

    private static Map<ChunkPos, LocalChunk> base(ServerLevel level, IslandTerrain terrain, IslandSites survey,
                                                 IslandSites.Site site) {
        Map<ChunkPos, LocalChunk> chunks = new HashMap<>();
        BlockState dirt = DemonBlocks.get("dry_red_earth").defaultBlockState();
        for (int z = site.z() - site.radius(); z <= site.z() + site.radius(); z++) {
            for (int x = site.x() - site.radius(); x <= site.x() + site.radius(); x++) {
                var pos = new ChunkPos(x >> 4, z >> 4);
                var c = chunks.computeIfAbsent(pos, p -> new LocalChunk(level, p));
                int floor = survey.ground(x, z, terrain.sample(x, z).ground());
                for (int y = floor - 4; y <= floor; y++) c.setBlockState(new BlockPos(x, y, z), dirt, false);
            }
        }
        chunks.values().forEach(c -> c.writes.clear());
        return chunks;
    }

    private static void verifyPlot(GameTestHelper h, IslandSites.Site site, Footprint plot,
                                   Map<ChunkPos, LocalChunk> chunks) {
        for (var c : chunks.values()) {
            for (var edit : c.writes.entrySet()) {
                boolean hearth = site.kind() == IslandSites.Kind.HUNTERS
                        && edit.getValue().is(DemonBlocks.get("camp_stone_hearth"));
                h.assertTrue(inside(site, edit.getKey()) && edit.getValue().hasBlockEntity() == hearth
                        && c.getBlockEntityNbt(edit.getKey()) == null && c.getBlockEntity(edit.getKey()) == null,
                        "Unexpected block or footprint " + edit);
            }
        }
        var reachable = walk(site, chunks, plot.anchors().getFirst().feet());
        for (var a : plot.anchors()) {
            h.assertTrue(reachable.contains(a.feet()) && state(chunks, a.feet().above(2)).isAir()
                    && state(chunks, a.feet().below()) == a.witness(), "Unreachable or obstructed approach " + a);
            h.assertTrue(state(chunks, a.target()).isAir() == (a.role() != Role.INVESTIGATE), "Target " + a);
        }
        int r = site.radius();
        boolean acrossX = reachable.stream().anyMatch(p -> p.getX() == site.x() - r)
                && reachable.stream().anyMatch(p -> p.getX() == site.x() + r);
        boolean acrossZ = reachable.stream().anyMatch(p -> p.getZ() == site.z() - r)
                && reachable.stream().anyMatch(p -> p.getZ() == site.z() + r);
        h.assertTrue(acrossX || acrossZ, "Both exits must remain reachable at " + site);
        if (site.kind() == IslandSites.Kind.WRECK) {
            h.assertTrue(reachable.stream().anyMatch(p -> acrossX ? Math.abs(p.getZ() - site.z()) == r
                    : Math.abs(p.getX() - site.x()) == r), "Broken side also opens to the shore");
        }
        if (site.kind() == IslandSites.Kind.SALT_FALL) {
            var lower = plot.anchors().stream().filter(a -> a.name().equals("lower_bench")).findFirst().orElseThrow();
            var upper = plot.anchors().stream().filter(a -> a.name().equals("upper_bench")).findFirst().orElseThrow();
            h.assertTrue(upper.feet().getY() - lower.feet().getY() >= 4, "Salt fall lacks distinct high and low ledges");
        }
    }

    private static Set<BlockPos> walk(IslandSites.Site site, Map<ChunkPos, LocalChunk> chunks, BlockPos start) {
        Set<BlockPos> seen = new HashSet<>();
        var open = new ArrayDeque<BlockPos>();
        seen.add(start);
        open.add(start);
        while (!open.isEmpty()) {
            BlockPos p = open.removeFirst();
            for (Direction direction : Direction.Plane.HORIZONTAL) for (int step = -1; step <= 1; step++) {
                BlockPos q = p.relative(direction).above(step);
                if (!inside(site, q) || seen.contains(q) || !state(chunks, q).isAir()
                        || !state(chunks, q.above()).isAir()) continue;
                if (!state(chunks, q.below()).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, q.below())) continue;
                if (step != 0 && !state(chunks, (step > 0 ? p : q).above(2)).isAir()) continue;
                seen.add(q);
                open.add(q);
            }
        }
        return seen;
    }

    private static BlockState state(Map<ChunkPos, LocalChunk> chunks, BlockPos pos) {
        return chunks.get(new ChunkPos(pos)).getBlockState(pos);
    }

    private static boolean inside(IslandSites.Site site, BlockPos pos) {
        return Math.abs(pos.getX() - site.x()) <= site.radius()
                && Math.abs(pos.getZ() - site.z()) <= site.radius();
    }
}
