package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Anchor;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.BoxSlot;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Role;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.SiteKey;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Deterministic shapes in local (forward, side) coordinates, split into owning world chunks. */
final class LandmarkPlot {
    record Edit(BlockPos pos, BlockState state) {}
    record Batch(List<Edit> edits, List<Anchor> anchors) {}
    record Layout(Footprint footprint, Map<ChunkPos, Batch> chunks) {}

    record Planned(Layout layout, Optional<BoxSlot> slot) {}

    private static final Direction[] CARDINAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private final IslandTerrain terrain;
    private final IslandSites survey;
    private final IslandSites.Site site;
    private final Direction forward;
    private final Direction side;
    private final int variation;
    private final int span;
    private final int[] grades;
    private final Map<BlockPos, BlockState> edits = new LinkedHashMap<>();
    private final List<Anchor> anchors = new ArrayList<>();

    static Layout plan(DemonAtlas atlas, IslandTerrain terrain, IslandSites survey, IslandSites.Site site) {
        return planned(atlas, terrain, survey, site).layout();
    }

    static Planned planned(DemonAtlas atlas, IslandTerrain terrain, IslandSites survey, IslandSites.Site site) {
        int variant = (int)mix(atlas.seed() ^ ((long)site.x() << 32) ^ (site.z() & 0xffffffffL)
                ^ site.kind().ordinal());
        Direction heading = CARDINAL[variant & 3];
        if (site.kind() == IslandSites.Kind.SALT_FALL) heading = uphill(terrain, site, variant);
        if (site.kind() == IslandSites.Kind.WRECK) heading = seaward(terrain.island(), site);
        LandmarkPlot p = new LandmarkPlot(terrain, survey, site, heading, variant);
        switch (site.kind()) {
            case BONES -> p.bones();
            case SALT_FALL -> p.saltFall();
            case HUNTERS -> p.hunters();
            case WRECK -> p.wreck();
            case RUINS -> p.ruins();
            case DEN -> p.den();
        }
        var layout = p.freeze();
        return new Planned(layout, p.boxSlot(layout.footprint().site()));
    }

    // The original CONTAINER target is an empty standing cell, including in the v1 receipt.
    // Step outward from it, using the same local rotation as the shelter, hull or ring.
    private Optional<BoxSlot> boxSlot(SiteKey key) {
        Direction outward = switch (site.kind()) {
            case WRECK -> forward;
            case RUINS -> side.getOpposite();
            case BONES, SALT_FALL, HUNTERS, DEN -> side;
        };
        for (Anchor anchor : anchors) {
            if (anchor.role() != Role.CONTAINER) continue;
            BlockPos feet = anchor.feet();
            BlockPos next = feet.relative(outward);
            int x = next.getX(), z = next.getZ();
            if (Math.abs(x - site.x()) > site.radius() || Math.abs(z - site.z()) > site.radius()) continue;
            int floor = survey.ground(x, z, terrain.sample(x, z).ground());
            BlockPos box = new BlockPos(x, floor + 1, z);
            // Never consume an authored cell, even an explicit AIR cut along a path.
            if (Math.abs(box.getY() - feet.getY()) > 1 || edits.containsKey(box) || edits.containsKey(box.above()))
                continue;
            return Optional.of(new BoxSlot(key, anchor.name(), box, outward.getOpposite(), feet));
        }
        return Optional.empty();
    }

    private LandmarkPlot(IslandTerrain terrain, IslandSites survey, IslandSites.Site site, Direction forward, int variation) {
        this.terrain = terrain;
        this.survey = survey;
        this.site = site;
        this.forward = forward;
        this.side = forward.getClockWise();
        this.variation = variation;
        this.span = 2 * site.radius() + 1;
        this.grades = new int[span * span];
        Arrays.fill(grades, Integer.MIN_VALUE);
        if (ground(0, 0) + 1 != site.y()) throw new IllegalArgumentException("Site feet disagree with terrain: " + site);
    }

    private static Direction uphill(IslandTerrain terrain, IslandSites.Site site, int variant) {
        int best = Integer.MIN_VALUE;
        Direction direction = CARDINAL[variant & 3];
        for (int i = 0; i < CARDINAL.length; i++) {
            Direction candidate = CARDINAL[(variant + i) & 3];
            int x = candidate.getStepX(), z = candidate.getStepZ(), r = site.radius();
            if (!terrain.sample(site.x() - x * (r + 6), site.z() - z * (r + 6)).salt()) continue;
            int rise = terrain.sample(site.x() + x * r, site.z() + z * r).ground()
                    - terrain.sample(site.x() - x * r, site.z() - z * r).ground();
            if (rise > best) {
                best = rise;
                direction = candidate;
            }
        }
        if (best < 4) throw new IllegalArgumentException("Salt fall has no lower wash: " + site);
        return direction;
    }

    private static Direction seaward(DemonAtlas.Island island, IslandSites.Site site) {
        int dx = site.x() - island.x(), dz = site.z() - island.z();
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? Direction.EAST : Direction.WEST;
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private void bones() {
        BlockState chalk = block("chalkstone");
        BlockState salt = block("halite_stone");
        int broken = (variation >>> 3) % 3;
        for (int i = 0; i < 3; i++) {
            int u = -4 + 3 * i;
            int grade = top(u, u, -4, 4);
            for (int bank : new int[]{-1, 1}) {
                column(u, 4 * bank, ground(u, 4 * bank) - 2, grade + 1, chalk);
                column(u, 3 * bank, grade + 1, grade + 2, chalk);
                column(u, 2 * bank, grade + 2, grade + 3, chalk);
                if (i != broken || bank == -1) column(u, bank, grade + 3, grade + 4, salt);
            }
            if (i != broken) put(u, grade + 4, 0, chalk);
        }
        // One exposed specimen; the long ribs use building stone.
        cover(-7, 2, axis("spiral_fossil", side.getAxis()));
        cover(-8, -3, chalk);
        clearLength(-site.radius(), site.radius(), 0);

        BlockState timber = block("windbent_log");
        BlockState boards = block("windbent_planks");
        int roof = top(6, 8, 4, 6) + 4;
        for (int u : new int[]{6, 8}) for (int v : new int[]{4, 6}) {
            column(u, v, ground(u, v) - 2, roof - 1, timber);
        }
        for (int u = 6; u <= 8; u++) for (int v = 4; v <= 6; v++) {
            if (u != 6 || v != 6) put(u, roof, v, boards);
        }
        clearCross(7, 0, 5);
        anchor("ribs", Role.INVESTIGATE, -1, 0, chalk);
        anchor("shelter", Role.CONTAINER, 7, 5, boards);
    }

    private void saltFall() {
        int r = site.radius();
        BlockState halite = block("halite_stone");
        BlockState crust = block("dry_salt_crust");
        BlockState chalk = block("chalkstone");
        for (int u = -r; u <= r; u++) {
            if (Math.abs(u) < 7) continue;
            for (int v = -2; v <= 1; v++) cover(u, v, v == -1 || v == 1 ? halite : crust);
            // The matching chalk band turns over the edge in two staggered tiers.
            if (Math.abs(u) % 3 != 0) {
                put(u, ground(u, -2) + 1, -2, chalk);
                if (Math.abs(u) >= 11) put(u, ground(u, -1) + 1, -1, halite);
            }
        }
        clearLength(-r, r, 3);
        clearLength(-r, r, 4);
        clearCross(-r, 0, 4);
        clearCross(r, 0, 4);
        clearCross(-10, 3, 6);
        cover(-11, 5, axis("spiral_fossil", forward.getAxis()));
        anchor("lower_bench", Role.INVESTIGATE, -r, 0, halite);
        anchor("upper_bench", Role.INVESTIGATE, r, 0, chalk);
        anchor("lower_cache", Role.CONTAINER, -10, 6, block("ochre_rock_bricks"));
    }

    private void hunters() {
        BlockState bricks = block("ochre_rock_bricks");
        BlockState wood = block("stonebark_planks");
        int roof = top(-6, -3, -4, -3) + 4;
        for (int u : new int[]{-6, -3}) {
            column(u, -4, ground(u, -4) - 2, roof - 1, block("stonebark_log"));
        }
        for (int u = -6; u <= -3; u++) {
            put(u, roof, -4, axis("stonebark_log", forward.getAxis()));
            if (u != -6) put(u, roof, -3, wood);
        }
        cover(1, -2, bricks);
        BlockPos hearth = put(1, ground(1, -2) + 1, -2,
                facing("camp_stone_hearth", side).setValue(BlockStateProperties.LIT, false));
        cover(2, 3, wood);
        BlockPos rack = put(2, ground(2, 3) + 1, 3, facing("drying_rack", side.getOpposite()));

        cover(5, 4, block("gravel_wash_stone"));
        put(5, ground(5, 4) + 1, 4, axis("branched_monolith", forward.getAxis()));
        cover(4, 5, axis("stripped_stonebark_log", side.getAxis()));
        clearLength(-site.radius(), site.radius(), 0);
        clearCross(-3, 0, 3);
        anchor("hearth", Role.INVESTIGATE, 1, -1, bricks, hearth);
        anchor("drying_rack", Role.INVESTIGATE, 2, 2, wood, rack);
        anchor("camp_cache", Role.CONTAINER, -3, 3, wood);
    }

    private void wreck() {
        BlockState planks = block("windbent_planks");
        BlockState dark = block("stonebark_planks");
        int broken = (variation & 4) == 0 ? -1 : 1;
        for (int u = -5; u <= 5; u++) {
            for (int v = -1; v <= 1; v++) cover(u, v, planks);
            int beam = Math.abs(u) == 5 ? 1 : 2;
            for (int bank : new int[]{-1, 1}) {
                if (bank == broken && (u == 0 || u == 1)) continue;
                int v = bank * beam;
                cover(u, v, dark);
                if (u != -5 && u != 5) {
                    put(u, ground(u, v) + 1, v, ((u + bank) & 1) == 0 ? dark : planks);
                    if (bank != broken && u % 3 == 0) put(u, ground(u, v) + 2, v, dark);
                }
            }
        }
        int mastSide = -broken;
        int mast = Math.max(ground(-2, mastSide), ground(-2, 2 * mastSide)) + 4;
        column(-2, mastSide, ground(-2, mastSide) - 2, mast, block("stonebark_log"));
        column(-2, 2 * mastSide, mast - 1, mast, axis("stonebark_log", side.getAxis()));
        for (int u : new int[]{-6, 5, 7}) {
            int v = 3 * broken;
            cover(u, v, block("halite_stone"));
            if (u != 5) put(u, ground(u, v) + 1, v, axis("stripped_windbent_log", forward.getAxis()));
        }
        clearLength(-site.radius(), site.radius(), 0);
        clearCross(1, Math.min(0, broken * site.radius()), Math.max(0, broken * site.radius()));
        anchor("keel", Role.INVESTIGATE, -3, 0, dark);
        anchor("broken_gunwale", Role.INVESTIGATE, 1, 2 * broken, planks);
        anchor("hold", Role.CONTAINER, 3, broken, planks);
    }

    private void ruins() {
        BlockState ochre = block("ochre_rock_bricks");
        BlockState charrock = block("charrock_bricks");
        for (int u = -6; u <= 6; u++) for (int v = -6; v <= 6; v++) {
            int square = u*u + v*v;
            if (square < 24 || square > 37 || Math.abs(v) <= 1 || Math.floorMod(variation + u*33 + v*19, 11) == 0)
                continue;
            cover(u, v, ((Math.abs(u) + Math.abs(v)) & 1) == 0 ? ochre : charrock);
            if (Math.abs(v) >= 5 && Math.abs(u) % 3 == 2) put(u, ground(u, v) + 1, v, charrock);
        }
        for (int mark : new int[]{-1, 1}) {
            int u = mark * 3, v = mark * 3;
            int plate = Math.max(ground(u, v), ground(u, v - mark)) + (mark < 0 ? 1 : 2);
            column(u, v, ground(u, v) - 2, plate, charrock);
            BlockPos panel = put(u, plate, v - mark, facing("spiral_wall_panel", mark < 0 ? side : side.getOpposite()));
            anchor(mark < 0 ? "first_seal" : "second_seal", Role.INVESTIGATE, u, mark, ochre, panel);
        }
        clearLength(-site.radius(), site.radius(), 0);
        clearCross(2, -3, 0);
        anchor("ring", Role.INVESTIGATE, 0, 0, charrock);
        anchor("stone_casket", Role.CONTAINER, 2, -3, charrock);
    }

    private void den() {
        BlockState basalt = block("charcoal_basalt");
        BlockState rubble = block("gravel_wash_stone");
        BlockState brick = block("charrock_bricks");
        for (int v : new int[]{-6, 6}) for (int u = -5; u <= 5; u++) {
            if (Math.floorMod(u + v + variation, 5) == 0) continue;
            cover(u, v, rubble);
            if ((Math.abs(u) & 1) == 0) put(u, ground(u, v) + 1, v, basalt);
        }
        for (int u : new int[]{-6, 6}) for (int v : new int[]{-6, 6}) {
            cover(u, v, brick);
            put(u, ground(u, v) + 1, v, basalt);
        }
        for (int u = -4; u <= 4; u++) for (int v = -4; v <= 4; v++) clear(u, v);
        clearLength(-site.radius(), site.radius(), 0);
        clearCross(6, 0, 4);
        for (int u = -2; u <= 2; u++) cover(u, 1, (u & 1) == 0 ? rubble : block("chalkstone"));
        anchor("lookout", Role.INVESTIGATE, -7, 0, brick);
        anchor("claim_site", Role.CONTAINER, 6, 4, brick);
        int n = 0;
        for (int u : new int[]{-3, 0, 3}) for (int v : new int[]{-3, 3}) {
            anchor("guard_" + (++n), Role.GUARD, u, v, rubble);
        }
    }

    private void anchor(String name, Role role, int u, int v, BlockState witness) {
        int y = ground(u, v);
        anchor(name, role, u, v, witness, pos(u, role == Role.INVESTIGATE ? y : y + 1, v));
    }

    private void anchor(String name, Role role, int u, int v, BlockState witness, BlockPos target) {
        cover(u, v, witness);
        clear(u, v);
        anchors.add(new Anchor(name, role, pos(u, ground(u, v) + 1, v), target, witness));
    }

    private void clearLength(int from, int to, int v) {
        for (int u = from; u <= to; u++) clear(u, v);
    }

    private void clearCross(int u, int from, int to) {
        for (int v = from; v <= to; v++) clear(u, v);
    }

    private void clear(int u, int v) {
        int y = ground(u, v);
        column(u, v, y + 1, y + 3, AIR);
    }

    private void cover(int u, int v, BlockState state) {
        int y = ground(u, v);
        column(u, v, y - 1, y, state);
    }

    private void column(int u, int v, int from, int to, BlockState state) {
        for (int y = from; y <= to; y++) put(u, y, v, state);
    }

    private BlockPos put(int u, int y, int v, BlockState state) {
        BlockPos at = pos(u, y, v);
        edits.put(at, state);
        return at;
    }

    private int top(int minU, int maxU, int minV, int maxV) {
        int max = Integer.MIN_VALUE;
        for (int u = minU; u <= maxU; u++) for (int v = minV; v <= maxV; v++) max = Math.max(max, ground(u, v));
        return max;
    }

    private int ground(int u, int v) {
        inside(u, v);
        int i = (v + site.radius()) * span + u + site.radius();
        if (grades[i] == Integer.MIN_VALUE) {
            BlockPos at = pos(u, 0, v);
            int natural = terrain.sample(at.getX(), at.getZ()).ground();
            grades[i] = survey.ground(at.getX(), at.getZ(), natural);
        }
        return grades[i];
    }

    private BlockPos pos(int u, int y, int v) {
        inside(u, v);
        return new BlockPos(site.x() + forward.getStepX()*u + side.getStepX()*v, y,
                site.z() + forward.getStepZ()*u + side.getStepZ()*v);
    }

    private void inside(int u, int v) {
        if (Math.abs(u) > site.radius() || Math.abs(v) > site.radius()) {
            throw new IllegalArgumentException("Landmark edit exceeds survey footprint: " + site);
        }
    }

    private Layout freeze() {
        Map<ChunkPos, List<Edit>> pieces = new HashMap<>();
        edits.forEach((pos, state) -> pieces.computeIfAbsent(new ChunkPos(pos), unused -> new ArrayList<>())
                .add(new Edit(pos, state)));
        Map<ChunkPos, List<Anchor>> anchorsByChunk = new HashMap<>();
        for (var a : anchors) {
            if (edits.get(a.feet().below()) != a.witness() || edits.get(a.feet()) != AIR
                    || edits.get(a.feet().above()) != AIR || edits.get(a.feet().above(2)) != AIR) {
                throw new IllegalStateException("Obstructed landmark anchor: " + a);
            }
            BlockState target = edits.get(a.target());
            boolean emptyTarget = a.role() != Role.INVESTIGATE;
            if (target == null || target.isAir() != emptyTarget) {
                throw new IllegalStateException("Missing landmark target: " + a);
            }
            anchorsByChunk.computeIfAbsent(new ChunkPos(a.feet()), unused -> new ArrayList<>()).add(a);
        }
        Map<ChunkPos, Batch> batches = new HashMap<>();
        pieces.forEach((chunk, part) -> batches.put(chunk, new Batch(List.copyOf(part),
                List.copyOf(anchorsByChunk.getOrDefault(chunk, List.of())))));
        List<ChunkPos> chunks = pieces.keySet().stream().sorted(Comparator
                .comparingInt((ChunkPos p) -> p.x).thenComparingInt(p -> p.z)).toList();
        var island = terrain.island();
        var key = new SiteKey(DemonAtlas.VERSION, island.col(), island.row(), island.story(), site.kind(),
                new BlockPos(site.x(), site.y(), site.z()));
        return new Layout(new Footprint(key, chunks, anchors, surveyTargets()), Map.copyOf(batches));
    }

    /** Only final, exposed parts of the authored shapes. Never add an edit or reserve another cell. */
    private Map<BlockPos, BlockState> surveyTargets() {
        if (site.kind() == IslandSites.Kind.RUINS || site.kind() == IslandSites.Kind.DEN) return Map.of();
        var targets = new LinkedHashMap<BlockPos, BlockState>();
        switch (site.kind()) {
            case BONES -> {
                for (int u : new int[]{-4, -1, 2}) {
                    int crown = top(u, u, -4, 4) + 4;
                    for (int v = -4; v <= 4; v++) {
                        // Each rib has an open aisle on either side. From an aisle the
                        // nearest vertical face must be above its floor and within reach.
                        int left = ground(u - 1, v), right = ground(u + 1, v);
                        for (int y = ground(u, v) + 1; y <= crown; y++) {
                            if (!beside(left, y) && !beside(right, y)) continue;
                            BlockPos at = pos(u, y, v);
                            var state = edits.get(at);
                            if (state == block("chalkstone") || state == block("halite_stone")) targets.put(at, state);
                        }
                    }
                }
            }
            case SALT_FALL -> {
                // Both bands, including their raised rim. Ignore the underlayer and the isolated fossil.
                for (int u = -site.radius(); u <= site.radius(); u++) {
                    if (Math.abs(u) < 7) continue;
                    for (int v = -2; v <= 1; v++) {
                        BlockPos at = pos(u, ground(u, v), v);
                        var above = edits.get(at.above());
                        if (above != null && !above.isAir()) at = at.above();
                        var state = edits.get(at);
                        if (state == block("halite_stone") || state == block("dry_salt_crust")
                                || state == block("chalkstone")) targets.put(at, state);
                    }
                }
            }
            case HUNTERS -> {
                for (var a : anchors) {
                    if (a.role() == Role.INVESTIGATE && (a.name().equals("hearth") || a.name().equals("drying_rack")))
                        targets.put(a.target(), edits.get(a.target()));
                }
            }
            case WRECK -> {
                // Central keel strip, raised planks on the broken bank and its surviving threshold.
                // Exclude the intact rail, mast, ordinary deck, loose timber and cache.
                int edge = (variation & 4) == 0 ? -2 : 2;
                for (int u = -5; u <= 5; u++) {
                    plank(targets, pos(u, ground(u, 0), 0));
                    if (Math.abs(u) < 5) plank(targets, pos(u, ground(u, edge) + 1, edge));
                }
                plank(targets, pos(1, ground(1, edge), edge));
            }
            default -> { }
        }
        return targets;
    }

    private static boolean beside(int floor, int y) {
        return y > floor && y <= floor + 6;
    }

    private void plank(Map<BlockPos, BlockState> targets, BlockPos at) {
        var state = edits.get(at);
        if (state == block("windbent_planks") || state == block("stonebark_planks")) targets.put(at, state);
    }

    private static BlockState block(String name) {
        return DemonBlocks.get(name).defaultBlockState();
    }

    private static BlockState axis(String name, Direction.Axis direction) {
        return block(name).setValue(BlockStateProperties.AXIS, direction);
    }

    private static BlockState facing(String name, Direction direction) {
        return block(name).setValue(BlockStateProperties.HORIZONTAL_FACING, direction);
    }

    private static long mix(long v) {
        v = (v ^ (v >>> 30)) * 0xbf58476d1ce4e5b9L;
        v = (v ^ (v >>> 27)) * 0x94d049bb133111ebL;
        return v ^ (v >>> 31);
    }
}
