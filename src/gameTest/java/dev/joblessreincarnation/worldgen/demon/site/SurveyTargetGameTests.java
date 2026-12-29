package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurveyTargetGameTests {
    private static final UUID WORLD = UUID.fromString("12a2f387-36c4-4eab-8759-2f623b035e16");

    @GameTest(template = "empty", batch = "surveyTargets04")
    public static void surveyFootprintRetainsThreeArgumentConstructor(GameTestHelper h) {
        var atlas = new DemonAtlas(0);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var survey = new IslandSites(atlas, terrain, true);
        var site = survey.all().stream().filter(s -> s.kind() == IslandSites.Kind.HUNTERS).findFirst().orElseThrow();
        var fp = LandmarkPlot.plan(atlas, terrain, survey, site).footprint();
        var old = new Footprint(fp.site(), fp.chunks(), fp.anchors());
        h.assertTrue(old.surveyTargets().isEmpty(), "Old constructor invented targets");
        var mutable = new BlockPos.MutableBlockPos(2, 80, 1);
        var input = new HashMap<BlockPos, BlockState>();
        input.put(mutable, Blocks.STONE.defaultBlockState());
        var copy = new Footprint(fp.site(), fp.chunks(), fp.anchors(), input);
        input.clear();
        mutable.set(0, 0, 0);
        h.assertTrue(copy.surveyTargets().containsKey(new BlockPos(2, 80, 1)), "Mutable key retained");
        try {
            fp.surveyTargets().clear();
            h.fail("Survey mapping was mutable");
        } catch (UnsupportedOperationException expected) {
            h.succeed();
        }
    }

    @GameTest(template = "empty", batch = "surveyTargets04", timeoutTicks = 300)
    public static void surveyFinalComponentsReachableAcrossRotations(GameTestHelper h) {
        var directions = new HashMap<IslandSites.Kind, Set<Direction>>();
        for (int cell : new int[]{0, -1}) {
            for (long seed : cell == 0 ? new long[]{0, 1, 2, 5, 16} : new long[]{5}) {
                var atlas = new DemonAtlas(seed);
                var island = cell == 0 ? atlas.main() : atlas.wild(cell, 0).orElseThrow();
                var terrain = new IslandTerrain(atlas, island);
                var survey = new IslandSites(atlas, terrain, true);
                for (var site : survey.all()) {
                    var plan = LandmarkPlot.planned(atlas, terrain, survey, site);
                    var layout = plan.layout();
                    var fp = layout.footprint();
                    var slot = plan.slot().orElseThrow();
                    var targets = fp.surveyTargets();
                    h.assertTrue(!targets.containsKey(slot.box()) && !targets.containsKey(slot.feet()), "Box or its approach");
                    h.assertTrue(fp.equals(LandmarkPlot.plan(atlas, terrain, survey, site).footprint()), "Nondeterministic plan");
                    checkReceipts(h, layout);
                    if (site.kind() == IslandSites.Kind.RUINS || site.kind() == IslandSites.Kind.DEN) {
                        h.assertTrue(targets.isEmpty(), "Seal or den handled twice");
                        continue;
                    }
                    directions.computeIfAbsent(site.kind(), k -> new HashSet<>()).add(slot.facing());
                    var blocks = new PlotBlocks();
                    layout.chunks().values().forEach(batch -> batch.edits().forEach(e -> blocks.edits.put(e.pos(), e.state())));
                    for (var entry : targets.entrySet()) {
                        h.assertTrue(blocks.edits.get(entry.getKey()) == entry.getValue() && !entry.getValue().isAir()
                                && fp.chunks().contains(new ChunkPos(entry.getKey())), "Not a final owned edit");
                    }
                    var centre = fp.site().centre();
                    int r = site.radius();
                    for (int x = site.x() - r; x <= site.x() + r; x++) for (int z = site.z() - r; z <= site.z() + r; z++) {
                        int y = survey.ground(x, z, terrain.sample(x, z).ground());
                        blocks.edits.putIfAbsent(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                    }
                    blocks.edits.put(slot.box(), Blocks.STONE.defaultBlockState());
                    var feet = blocks.walk(fp.anchors().getFirst().feet(), centre, r);
                    for (var pos : targets.keySet())
                        h.assertTrue(blocks.canHit(feet, pos), "No eye-to-shape hit: " + site.kind() + " " + pos);
                    switch (site.kind()) {
                        case BONES -> {
                            h.assertTrue(targets.size() >= 12, "Rib arches reduced to a single floor marker");
                            h.assertTrue(targets.values().stream().allMatch(b -> b.is(DemonBlocks.get("chalkstone"))
                                    || b.is(DemonBlocks.get("halite_stone"))), "Not an arch");
                            h.assertFalse(targets.containsKey(fp.anchors().getFirst().target()), "Ribs floor included");
                        }
                        case SALT_FALL -> {
                            h.assertTrue(targets.size() == 56, "Expected two exposed seven-by-four bands");
                            h.assertTrue(fp.anchors().stream().filter(a -> a.role() == IslandLandmarks.Role.INVESTIGATE)
                                    .allMatch(a -> targets.containsKey(a.target())), "Missing ledge");
                        }
                        case HUNTERS -> h.assertTrue(targets.size() == 2
                                && targets.values().stream().anyMatch(s -> s.is(DemonBlocks.get("camp_stone_hearth")))
                                && targets.values().stream().anyMatch(s -> s.is(DemonBlocks.get("drying_rack"))), "Hearth and rack only");
                        case WRECK -> {
                            h.assertTrue(targets.size() == 19 && targets.values().stream().allMatch(b ->
                                    b.is(DemonBlocks.get("windbent_planks")) || b.is(DemonBlocks.get("stonebark_planks"))),
                                    "Only central strip, broken rail and threshold");
                            h.assertTrue(fp.anchors().stream().filter(a -> a.role() == IslandLandmarks.Role.INVESTIGATE)
                                    .allMatch(a -> targets.containsKey(a.target())), "Lost authored keel or threshold");
                        }
                        default -> h.fail("Unexpected survey site");
                    }
                }
            }
        }
        h.assertTrue(directions.size() == 4 && directions.values().stream().allMatch(set -> set.size() == 4),
                "Incomplete orientation coverage");
        h.succeed();
    }

    private static void checkReceipts(GameTestHelper h, LandmarkPlot.Layout layout) {
        var fp = layout.footprint();
        var stamps = new HashMap<ChunkPos, CompoundTag>();
        var key = fp.site();
        layout.chunks().forEach((pos, part) -> {
            var tag = new CompoundTag();
            tag.putUUID("world", WORLD);
            tag.putInt("atlas", key.layoutVersion());
            tag.putLong("chunk", pos.toLong());
            tag.putBoolean("story", key.main());
            tag.putInt("col", key.islandColumn());
            tag.putInt("row", key.islandRow());
            var site = new CompoundTag();
            site.putLong("origin", key.centre().asLong());
            site.putInt("verified", part.edits().size());
            var anchors = new CompoundTag();
            var targets = new CompoundTag();
            for (var a : part.anchors()) {
                anchors.putLong(a.name(), a.feet().asLong());
                targets.putLong(a.name(), a.target().asLong());
            }
            site.put("anchors", anchors);
            site.put("targets", targets);
            SurveyEvidence.markNew(site, WORLD, new IslandLandmarks.PlacedChunk(key, pos, part.edits().size(), part.anchors()));
            tag.put("site_" + key.kind().name().toLowerCase(java.util.Locale.ROOT), site);
            stamps.put(pos, tag);
        });
        var old = new Footprint(key, fp.chunks(), fp.anchors());
        h.assertTrue(SurveyEvidence.origin(WORLD, fp, stamps::get) == SurveyEvidence.Origin.CURRENT
                && SurveyEvidence.origin(WORLD, old, stamps::get) == SurveyEvidence.Origin.CURRENT,
                "Survey targets changed receipt validation");
        if (fp.surveyTargets().isEmpty()) return;
        var first = fp.surveyTargets().entrySet().iterator().next();
        var at = first.getKey();
        var live = first.getValue();
        for (var target : fp.surveyTargets().entrySet()) {
            var local = stamps.get(new ChunkPos(target.getKey()));
            h.assertTrue(IslandDiscovery.possibleTarget(local, target.getValue())
                    && !IslandDiscovery.possibleTarget(local, Blocks.CHEST.defaultBlockState())
                    && !IslandDiscovery.possibleTarget(new CompoundTag(), target.getValue()),
                    "Pre-filter covers every intended shape without querying arbitrary blocks or old unrelated chunks");
            h.assertTrue(IslandDiscovery.verifiedTarget(WORLD, fp, target.getKey(), target.getValue(), stamps::get),
                    "Each real component can identify this landmark");
        }
        h.assertFalse(IslandDiscovery.verifiedTarget(WORLD, old, at, live, stamps::get), "No authored target");
        h.assertFalse(IslandDiscovery.verifiedTarget(WORLD, fp, at, Blocks.BEDROCK.defaultBlockState(), stamps::get),
                "Wrong physical block at the original site");
        h.assertFalse(IslandDiscovery.verifiedTarget(WORLD, fp, at.offset(256, 0, 0), live, stamps::get),
                "Matching block moved elsewhere");
        h.assertFalse(IslandDiscovery.verifiedTarget(new UUID(0, 1), fp, at, live, stamps::get), "Foreign world");
        var shard = fp.chunks().getLast();
        var legacy = stamps.remove(shard);
        h.assertFalse(IslandDiscovery.verifiedTarget(WORLD, fp, at, live, stamps::get), "Unloaded or missing data");
        legacy.getCompound("site_" + key.kind().name().toLowerCase(java.util.Locale.ROOT)).remove(SurveyEvidence.MARK);
        stamps.put(shard, legacy);
        h.assertFalse(IslandDiscovery.verifiedTarget(WORLD, fp, at, live, stamps::get), "An old last piece must not grant");
        h.assertTrue(IslandDiscovery.hasAllReceipts(WORLD, fp, stamps::get), "Existing public checks still independent");
    }

    private static final class PlotBlocks implements BlockGetter {
        final Map<BlockPos, BlockState> edits = new HashMap<>();
        @Override public int getMinBuildHeight() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public BlockState getBlockState(BlockPos pos) { return edits.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return null; }

        Set<BlockPos> walk(BlockPos start, BlockPos centre, int radius) {
            var seen = new HashSet<BlockPos>();
            var queue = new ArrayDeque<BlockPos>();
            seen.add(start);
            queue.add(start);
            while (!queue.isEmpty()) {
                var p = queue.removeFirst();
                for (var dir : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
                    var next = p.relative(dir).above(dy);
                    if (Math.abs(next.getX() - centre.getX()) > radius || Math.abs(next.getZ() - centre.getZ()) > radius
                            || seen.contains(next) || !getBlockState(next).isAir() || !getBlockState(next.above()).isAir()
                            || !getBlockState(next.below()).isCollisionShapeFullBlock(this, next.below())
                            || dy != 0 && !getBlockState((dy > 0 ? p : next).above(2)).isAir()) continue;
                    seen.add(next);
                    queue.add(next);
                }
            }
            return seen;
        }

        boolean canHit(Set<BlockPos> feet, BlockPos target) {
            var context = CollisionContext.empty();
            var boxes = getBlockState(target).getShape(this, target, context).toAabbs();
            for (var p : feet) {
                var eye = Vec3.atBottomCenterOf(p).add(0, 1.62, 0);
                if (eye.distanceToSqr(Vec3.atCenterOf(target)) > 4.5 * 4.5) continue;
                for (var box : boxes) {
                    var ray = new ClipContext(eye, box.move(target).getCenter(), ClipContext.Block.OUTLINE,
                            ClipContext.Fluid.NONE, context);
                    var hit = clip(ray);
                    if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target)) return true;
                }
            }
            return false;
        }
    }
}
