package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandFloraGameTests {
    private static final long SEED = 945601272413284209L;

    private static Map<BlockPos, BlockState> group(GameTestHelper h, IslandFlora flora, IslandTerrain terrain,
                                                   int blockX, int blockZ, boolean reverse) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (int step = 0; step < 16; step++) {
            int n = reverse ? 15 - step : step;
            var chunk = new ChunkPos(((blockX >> 6) << 2) + n % 4, ((blockZ >> 6) << 2) + n / 4);
            flora.scatter(chunk, new IslandFlora.Sink() {
                @Override public boolean accepts(BlockPos pos, boolean foot) {
                    h.assertTrue(new ChunkPos(pos).equals(chunk), "Read outside current slice");
                    return !result.containsKey(pos);
                }
                @Override public void put(BlockPos pos, BlockState state, boolean foot) {
                    h.assertTrue(new ChunkPos(pos).equals(chunk), "Write outside current slice");
                    var c = terrain.sample(pos.getX(), pos.getZ());
                    h.assertTrue(c.blend() == 1 && !c.sea() && !c.salt() && !c.trail(), "Only dry natural ground");
                    h.assertTrue(pos.getY() > c.ground() && foot == (pos.getY() == c.ground() + 1), "Surface contract");
                    h.assertTrue(result.putIfAbsent(pos, state) == null, "Single deterministic owner");
                    if (state.is(DemonBlocks.get("rockfilm_lichen")))
                        h.assertTrue(state.getValue(MultifaceBlock.getFaceProperty(Direction.DOWN)), "Lichen has a supporting face");
                }
            });
        }
        return result;
    }

    private static void checkContacts(GameTestHelper h, IslandTerrain terrain, Map<BlockPos, BlockState> sites) {
        var open = new ArrayDeque<BlockPos>();
        var connected = new HashSet<BlockPos>();
        for (var entry : sites.entrySet()) {
            var p = entry.getKey();
            if (p.getY() == terrain.sample(p.getX(), p.getZ()).ground() + 1 && connected.add(p)) open.add(p);
            if (entry.getValue().is(BlockTags.LEAVES)) {
                int min = 7;
                for (Direction d : Direction.values()) {
                    var other = sites.get(p.relative(d));
                    if (other == null) continue;
                    if (other.is(BlockTags.LOGS)) min = 1;
                    if (other.is(BlockTags.LEAVES)) min = Math.min(min, 1 + other.getValue(LeavesBlock.DISTANCE));
                }
                h.assertTrue(min < 7 && min == entry.getValue().getValue(LeavesBlock.DISTANCE), "Leaf distance across chunks");
            }
        }
        while (!open.isEmpty()) {
            var p = open.removeFirst();
            for (Direction d : Direction.values()) {
                var adjacent = p.relative(d);
                if (sites.containsKey(adjacent) && connected.add(adjacent)) open.add(adjacent);
            }
        }
        h.assertTrue(connected.size() == sites.size(), "Every outcrop, tree or plant connects to the surface");
    }

    @GameTest(template="empty")
    public static void negativeCoordinatesAndTreeSeamsMatchInBothDirections(GameTestHelper h) {
        // These are sample windows, not fixed placement coordinates in the generator.
        for (var example : List.of(new BlockPos(7849, 90, -3024), new BlockPos(8559, 94, -3014),
                new BlockPos(-12625, 82, 2193))) {
            boolean wild = example.getX() < 0;
            var atlas = new DemonAtlas(wild ? -42L : SEED);
            var terrain = new IslandTerrain(atlas, wild ? atlas.wild(-1, 0).orElseThrow() : atlas.main());
            var flora = new IslandFlora(atlas, terrain, (x,z) -> false);
            int x = example.getX(), z = example.getZ();
            var forward = group(h, flora, terrain, x, z, false);
            h.assertTrue(forward.equals(group(h, flora, terrain, x, z, true)), "Order-independent assembly");
            checkContacts(h, terrain, forward);
            boolean seam = false;
            for (var e : forward.entrySet()) {
                if (wild ? !e.getValue().is(DemonBlocks.get("branched_monolith")) : !e.getValue().is(BlockTags.LOGS)) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos next = e.getKey().relative(d);
                    if (!new ChunkPos(next).equals(new ChunkPos(e.getKey())) && forward.containsKey(next)
                            && forward.get(next).is(e.getValue().getBlock())) seam = true;
                }
            }
            h.assertTrue(seam, "Actual cross-chunk specimen required");
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void exposedFinsHaveShouldersAndNoChalkRings(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var flora = new IslandFlora(atlas, terrain, (x,z) -> false);
        int forks = 0, tilted = 0;
        // Only the primary fin in each complete 64-square cell can bear a chalk seam.
        for (int i = 0; i < 32 && (forks < 3 || tilted == 0); i++) {
            int x = atlas.main().x() - 256 + (i % 8) * 64;
            int z = atlas.main().z() - 128 + (i / 8) * 64;
            var sites = group(h, flora, terrain, x, z, false);
            var bands = new HashSet<Integer>();
            int height = 0, elbows = 0;
            for (var e : sites.entrySet()) {
                var pos = e.getKey();
                var state = e.getValue();
                if (state.is(DemonBlocks.get("chalkstone")))
                    h.assertTrue(bands.add(pos.getY()), "A chalk trace cannot wrap around at constant height");
                if (!state.is(DemonBlocks.get("branched_monolith"))) continue;
                height = Math.max(height, pos.getY() - terrain.sample(pos.getX(), pos.getZ()).ground());
                if (state.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y) elbows++;
            }
            if (height >= 12) h.assertTrue(elbows >= 4, "A tall main fin must branch");
            if (elbows > 0) {
                checkContacts(h, terrain, sites);
                forks++;
                if (bands.size() > 1) tilted++;
            }
        }
        h.assertTrue(forks >= 3 && tilted >= 1, "Include actual forks and a multilevel chalk trace");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void wakeVillageTrailAndRemoteReservationRemainClear(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var flora = new IslandFlora(atlas, terrain, (x,z) -> false);
        for (int i : List.of(0,1,2,4)) {
            var mark = atlas.marks().get(i);
            var sites = group(h, flora, terrain, mark.x(), mark.z(), false);
            for (var p : sites.keySet()) {
                var wake = atlas.marks().get(0);
                var village = atlas.marks().get(1);
                h.assertTrue(Math.abs(p.getX()-wake.x()) > 25 || Math.abs(p.getZ()-wake.z()) > 25, "Wake");
                h.assertTrue(Math.abs(p.getX()-village.x()) > 110 || Math.abs(p.getZ()-village.z()) > 96, "Village");
            }
        }
        int x = 8559, z = -3014;
        var protectedFlora = new IslandFlora(atlas, terrain, (px,pz) -> px == x && pz == z);
        var filtered = group(h, protectedFlora, terrain, x, z, true);
        h.assertTrue(filtered.keySet().stream().noneMatch(p -> p.getX()==x && p.getZ()==z), "Reserved opening");
        checkContacts(h, terrain, filtered);
        var empty = new IslandFlora(atlas, terrain, (px,pz) -> true);
        h.assertTrue(group(h,empty,terrain,x,z,false).isEmpty(), "Fully reserved");
        int seaX = atlas.main().x() + atlas.main().radius() + 600;
        h.assertTrue(group(h,flora,terrain,seaX,atlas.main().z(),false).isEmpty(), "No decoration in ocean");
        h.succeed();
    }

    @GameTest(template="empty")
    public static void protoSliceRetainsFloorAndRespectsBlockAndStatus(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var terrain = new IslandTerrain(atlas, atlas.main());
        var flora = new IslandFlora(atlas, terrain, (x,z) -> false);
        var cell = new ChunkPos(new BlockPos(7849, 90, -3024));
        var level = h.getLevel();
        for (int mode = 0; mode < 3; mode++) {
            var chunk = new ProtoChunk(cell, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
            chunk.setPersistedStatus(ChunkStatus.NOISE);
            var expected = new HashMap<BlockPos, BlockState>();
            flora.scatter(cell, (p,state,foot) -> expected.putIfAbsent(p, state));
            h.assertTrue(!expected.isEmpty(), "Specimen chunk contains trees");
            var obstacle = expected.keySet().stream().filter(p -> expected.get(p).is(BlockTags.LOGS)).findFirst().orElseThrow();
            var soil = DemonBlocks.get("dry_red_earth");
            for (int x = cell.getMinBlockX(); x <= cell.getMaxBlockX(); x++) {
                for (int z = cell.getMinBlockZ(); z <= cell.getMaxBlockZ(); z++) {
                    chunk.setBlockState(new BlockPos(x, terrain.sample(x,z).ground(), z), soil.defaultBlockState(), false);
                }
            }
            if (mode == 1) chunk.setBlockState(obstacle, Blocks.OAK_PLANKS.defaultBlockState(), false);
            if (mode == 2) chunk.setPersistedStatus(ChunkStatus.FEATURES);
            flora.place(chunk);
            for (var e : expected.entrySet()) {
                var p = e.getKey();
                var actual = chunk.getBlockState(p);
                if (mode == 0) h.assertTrue(actual.equals(e.getValue()), "The local plan matches the actual surface");
                if (mode == 1 && p.equals(obstacle)) h.assertTrue(actual.is(Blocks.OAK_PLANKS), "Existing material retained");
                if (mode == 2) h.assertTrue(actual.isAir(), "Do not replay decoration");
                h.assertTrue(chunk.getBlockState(new BlockPos(p.getX(),terrain.sample(p.getX(),p.getZ()).ground(),p.getZ())).is(soil),
                        "The generator's ground stays untouched");
            }
        }
        h.succeed();
    }

    private IslandFloraGameTests() {}
}
