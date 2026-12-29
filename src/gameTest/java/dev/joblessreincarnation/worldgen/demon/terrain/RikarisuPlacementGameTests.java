package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RikarisuPlacementGameTests {
    private static final UUID WORLD = UUID.fromString("21400000-0000-4000-8000-000000000407");
    private static final long TRIAL = 945601272413284209L;

    private RikarisuPlacementGameTests() {}

    @GameTest(template = "empty", batch = "rikarisuPlacement")
    public static void rikarisuDoorRequiresRealAdjoiningFeaturesAndIgnoresRemoteDamage(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var layout = RikarisuLayout.plan(atlas);
        var surface = surface(h, atlas);
        var owners = RikarisuPlacement.entrance(atlas);
        h.assertTrue(owners.size() >= 2 && !owners.contains(new ChunkPos(layout.keep())),
                "Missing trial door seam or remote keep was requested");
        var chunks = new HashMap<ChunkPos, ProtoChunk>();
        int lamps = 0;
        for (var owner : owners) {
            var chunk = filled(h, surface, owner);
            h.assertFalse(chunk.hasData(ModAttachments.ISLAND_FEATURES), "Receipt before decoration");
            h.assertTrue(surface.decorate(h.getLevel(), chunk), "Main island missed FEATURES");
            chunk.setPersistedStatus(ChunkStatus.FEATURES);
            h.assertTrue(RikarisuPlacement.confirmed(atlas, WORLD, chunk), "Incomplete gate shard: " + owner);
            h.assertFalse(RikarisuPlacement.confirmed(atlas, new UUID(7, 0), chunk), "Borrowed another save");
            chunks.put(owner, chunk);
            lamps += audit(h, atlas, layout, chunk);
        }
        h.assertTrue(lamps == 2 && RikarisuPlacement.gateReady(atlas, WORLD, chunks::get),
                "Full receipt set and both lamps must admit the gate");
        for (var owner : owners) {
            var shard = chunks.remove(owner);
            h.assertFalse(RikarisuPlacement.gateReady(atlas, WORLD, chunks::get), "Admitted an unloaded slice " + owner);
            chunks.put(owner, shard);
            var evidence = shard.getData(ModAttachments.ISLAND_FEATURES);
            var prior = evidence.copy();
            evidence.remove("rikarisu_r3");
            h.assertFalse(RikarisuPlacement.gateReady(atlas, WORLD, chunks::get), "Exact player copy on an old shard");
            surface.decorate(h.getLevel(), shard);
            h.assertTrue(!evidence.contains("rikarisu_r3"), "Repaired an old stamp on reload");
            shard.setData(ModAttachments.ISLAND_FEATURES, prior);
            var altered = prior.copy();
            altered.putLong("chunk", owner.toLong() ^ 1);
            shard.setData(ModAttachments.ISLAND_FEATURES, altered);
            h.assertFalse(RikarisuPlacement.gateReady(atlas, WORLD, chunks::get), "Admitted a foreign shard");
            shard.setData(ModAttachments.ISLAND_FEATURES, prior);
        }
        for (int side : new int[]{-5, -2, 0, 2, 5}) for (int above : new int[]{0, 1, 3, 7, 9}) {
            var pos = layout.atDoor(side, side == 0 ? 0 : 3).above(above);
            var shard = chunks.get(new ChunkPos(pos));
            var before = shard.getBlockState(pos);
            h.assertFalse(before.isAir(), "Door or sill is missing at " + pos);
            shard.setBlockState(pos, Blocks.AIR.defaultBlockState(), false);
            h.assertFalse(RikarisuPlacement.gateReady(atlas, WORLD, chunks::get), "Door damage ignored at " + pos);
            surface.decorate(h.getLevel(), shard);
            h.assertTrue(shard.getBlockState(pos).isAir(), "Backfilled an existing shard");
            shard.setBlockState(pos, before, false);
        }
        // A distant shoulder in the same chunk is outside the live summon check.
        var outer = layout.columns().stream().filter(c -> chunks.containsKey(new ChunkPos(c.x() >> 4, c.z() >> 4))
                && Math.hypot(c.x() - layout.gate().getX(), c.z() - layout.gate().getZ()) >= 11
                && c.runs().stream().noneMatch(r -> "directional_mine_lamp".equals(r.id()))).findFirst().orElseThrow();
        var top = new BlockPos(outer.x(), outer.runs().getLast().hi(), outer.z());
        var shard = chunks.get(new ChunkPos(top));
        shard.setBlockState(top, Blocks.AIR.defaultBlockState(), false);
        h.assertTrue(!RikarisuPlacement.confirmed(atlas, WORLD, shard)
                && RikarisuPlacement.gateReady(atlas, WORLD, chunks::get), "Tower damage was confused with the doorway");
        h.succeed();
    }

    private static int audit(GameTestHelper h, DemonAtlas atlas, RikarisuLayout layout, ProtoChunk chunk) {
        var terrain = new IslandTerrain(atlas, atlas.main());
        int lamps = 0;
        for (var col : layout.columns(chunk.getPos())) {
            var floor = new BlockPos(col.x(), col.ground(), col.z());
            var column = terrain.sample(col.x(), col.z());
            h.assertTrue(chunk.getBlockState(floor) == IslandStrata.naturalTop(atlas.seed(), col.x(), col.z(),
                    column, chunk), "Graded an existing support: " + floor);
            int next = col.ground() + 1;
            for (var run : col.runs()) {
                for (int y = next; y < run.lo(); y++) {
                    var air = new BlockPos(col.x(), y, col.z());
                    h.assertTrue(chunk.getBlockState(air).isAir(), "Filled an opening: " + air);
                }
                for (int y = run.lo(); y <= run.hi(); y++) {
                    var p = new BlockPos(col.x(), y, col.z());
                    var s = chunk.getBlockState(p);
                    h.assertTrue(s.is(DemonBlocks.get(run.id())), "Unexpected palette entry at " + p);
                    if (!s.is(DemonBlocks.get("directional_mine_lamp"))) continue;
                    lamps++;
                    h.assertTrue(s.getValue(BlockStateProperties.ATTACH_FACE) == AttachFace.FLOOR
                            && s.getValue(BlockStateProperties.HORIZONTAL_FACING) == layout.facing()
                            && s.getValue(BlockStateProperties.LIT) && !s.getValue(BlockStateProperties.WATERLOGGED)
                            && chunk.getBlockState(p.below()).isFaceSturdy(chunk, p.below(), Direction.UP),
                            "Lamp lost its own post or faced into the gate: " + p);
                }
                next = run.hi() + 1;
            }
        }
        return lamps;
    }

    @GameTest(template = "empty", batch = "rikarisuPlacement")
    public static void rikarisuNeverRestampsAnOldOrObstructedShard(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var surface = surface(h, atlas);
        var layout = RikarisuLayout.plan(atlas);
        var owner = new ChunkPos(layout.threshold());
        var columns = layout.columns(owner);
        var first = columns.getFirst();
        var last = columns.getLast();
        var start = new BlockPos(first.x(), first.runs().getFirst().lo(), first.z());
        var end = new BlockPos(last.x(), last.runs().getLast().hi(), last.z());
        var floor = new BlockPos(last.x(), last.ground(), last.z());

        var chunk = filled(h, surface, owner);
        for (var state : new BlockState[]{Blocks.CHEST.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                Blocks.STONE.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState()}) {
            chunk.setBlockState(end, state, false);
            refused(h, atlas, chunk, start);
            h.assertTrue(chunk.getBlockState(end) == state, "Overwrote an occupied cell " + end);
        }
        chunk.setBlockState(end, Blocks.AIR.defaultBlockState(), false);
        chunk.setBlockState(floor, Blocks.GOLD_BLOCK.defaultBlockState(), false);
        refused(h, atlas, chunk, start);
        h.assertTrue(chunk.getBlockState(floor).is(Blocks.GOLD_BLOCK), "Rebuilt a changed but sturdy floor");

        var stale = filled(h, surface, owner);
        stale.setPersistedStatus(ChunkStatus.FEATURES);
        refused(h, atlas, stale, start);
        var earlier = filled(h, surface, owner);
        var foreign = new CompoundTag();
        foreign.putLong("legacy", 13L);
        earlier.setData(ModAttachments.ISLAND_FEATURES, foreign);
        surface.decorate(h.getLevel(), earlier);
        h.assertTrue(earlier.getBlockState(start).isAir() && earlier.getData(ModAttachments.ISLAND_FEATURES).equals(foreign)
                && !RikarisuPlacement.confirmed(atlas, WORLD, earlier), "Clobbered an older feature record");

        var pending = filled(h, surface, owner);
        var pendingBox = new CompoundTag();
        pendingBox.putString("id", "minecraft:chest");
        pendingBox.putInt("x", end.getX());
        pendingBox.putInt("y", end.getY());
        pendingBox.putInt("z", end.getZ());
        pending.setBlockEntityNbt(pendingBox);
        refused(h, atlas, pending, start);
        h.assertTrue(pendingBox.equals(pending.getBlockEntityNbt(end)), "Discarded a pending chest");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rikarisuPlacement")
    public static void rikarisuGapsAndLateWriteFailureRemainUnclaimed(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var layout = RikarisuLayout.plan(atlas);
        var surface = surface(h, atlas);
        BlockPos hole = null;
        for (var col : layout.columns()) {
            int next = col.ground() + 1;
            for (var run : col.runs()) {
                if (run.lo() > next) {
                    hole = new BlockPos(col.x(), next, col.z());
                    break;
                }
                next = run.hi() + 1;
            }
            if (hole != null) break;
        }
        h.assertTrue(hole != null, "Trial layout lost its real lintel voids");
        var owner = new ChunkPos(hole);
        var pristine = filled(h, surface, owner);
        pristine.setBlockState(hole, Blocks.GLASS.defaultBlockState(), false);
        h.assertFalse(RikarisuPlacement.place(atlas, pristine, WORLD, new CompoundTag()), "Filled a blocked gap");
        h.assertTrue(!pristine.hasData(ModAttachments.ISLAND_FEATURES)
                && pristine.getBlockState(hole).is(Blocks.GLASS), "Existing glass in a real gap was consumed");
        pristine.setBlockState(hole, Blocks.AIR.defaultBlockState(), false);
        surface.decorate(h.getLevel(), pristine);
        h.assertTrue(pristine.hasData(ModAttachments.ISLAND_FEATURES) && pristine.getBlockState(hole).isAir(),
                "An open window prevented the shard, or a gap was filled");

        var columns = layout.columns(owner);
        var first = columns.getFirst();
        var last = columns.getLast();
        var start = new BlockPos(first.x(), first.runs().getFirst().lo(), first.z());
        var lastCell = new BlockPos(last.x(), last.runs().getLast().hi(), last.z());
        var level = h.getLevel();
        var dropped = new ProtoChunk(owner, UpgradeData.EMPTY, level,
                level.registryAccess().registryOrThrow(Registries.BIOME), null) {
            int rejected;
            boolean admittedEarlier;

            @Override public BlockState setBlockState(BlockPos at, BlockState state, boolean moving) {
                if (at.equals(start) && !state.isAir()) admittedEarlier = true;
                if (at.equals(lastCell) && !state.isAir()) {
                    rejected++;
                    return getBlockState(at); // Simulated write refusal in isolated ProtoChunk storage.
                }
                return super.setBlockState(at, state, moving);
            }
        };
        var fill = surface.fill(dropped);
        h.assertTrue(fill != null && fill.join() == dropped, "Missing substrate");
        dropped.setPersistedStatus(ChunkStatus.CARVERS);
        refused(h, atlas, dropped, start);
        h.assertTrue(dropped.admittedEarlier && dropped.rejected == 1, "Did not exercise write readback");
        for (var col : columns) {
            for (var run : col.runs()) for (int y = run.lo(); y <= run.hi(); y++) {
                var pos = new BlockPos(col.x(), y, col.z());
                h.assertTrue(dropped.getBlockState(pos).isAir(), "Partial unsupported remnant at " + pos);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rikarisuPlacement")
    public static void rikarisuPaletteIsLocalAndMineLampsAreNeverWallOrCeilingMounted(GameTestHelper h) {
        for (String id : new String[]{"charcoal_basalt", "ochre_shale", "gravel_wash_stone", "stagnant_violetstone",
                "stonebark_planks", "black_iron_bricks", "cracked_black_iron_bricks", "black_iron_pillar",
                "black_iron_lit_window"}) {
            var state = RikarisuPlacement.material(id, null);
            h.assertTrue(state != null && state.is(DemonBlocks.get(id)) && !state.hasBlockEntity()
                    && state.getFluidState().isEmpty() && RikarisuPlacement.material(id, Direction.EAST) == null,
                    "Rejected R3 material or accepted an unrelated orientation " + id);
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            var state = RikarisuPlacement.material("directional_mine_lamp", side);
            h.assertTrue(state != null && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == side
                    && state.getValue(BlockStateProperties.ATTACH_FACE) == AttachFace.FLOOR
                    && state.getValue(BlockStateProperties.LIT) && !state.getValue(BlockStateProperties.WATERLOGGED),
                    "Wrong lamp for " + side);
        }
        h.assertTrue(RikarisuPlacement.material("directional_mine_lamp", null) == null
                && RikarisuPlacement.material("directional_mine_lamp", Direction.UP) == null
                && RikarisuPlacement.material("minecraft:stone", null) == null
                && RikarisuPlacement.material("camp_stone_hearth", null) == null
                && RikarisuPlacement.material("unregistered", null) == null, "Palette accepted an unknown run");
        h.assertFalse(RikarisuPlacement.near(new DemonAtlas(TRIAL),
                new ChunkPos(Integer.MAX_VALUE, Integer.MIN_VALUE)), "Quick filter wrapped coordinates");
        h.succeed();
    }

    @GameTest(template="empty", batch="rikarisuPlacement")
    public static void oldCarversCannotGrowAGateButANewInterruptedPassCanResume(GameTestHelper h) {
        var atlas = new DemonAtlas(TRIAL);
        var surface = surface(h,atlas);
        var layout = RikarisuLayout.plan(atlas);
        var owner = new ChunkPos(layout.threshold());
        var state = layout.atDoor(0,0).above(2);
        var level = h.getLevel();
        var old = filled(h,surface,owner);
        var proof = old.writeAttachmentsToNBT(level.registryAccess());
        h.assertTrue(proof!=null && old.hasData(ModAttachments.PASS_SUBSTRATE), "Fresh surface proof persists");
        old.removeData(ModAttachments.PASS_SUBSTRATE);
        surface.fill(old).join();
        surface.decorate(level,old);
        h.assertTrue(old.getBlockState(state).isAir() && !old.hasData(ModAttachments.PASS_SUBSTRATE),
                "Old CARVERS was treated as newly written rock");

        var resumed = filled(h,surface,owner);
        resumed.removeData(ModAttachments.PASS_SUBSTRATE);
        resumed.readAttachmentsFromNBT(level.registryAccess(),proof.copy());
        h.assertFalse(RikarisuPlacement.place(atlas,resumed,new UUID(0,1),new CompoundTag()),"Borrowed fresh proof");
        h.assertTrue(resumed.getBlockState(state).isAir(),"Wrong save changed rock");
        surface.decorate(level,resumed);
        resumed.setPersistedStatus(ChunkStatus.FEATURES);
        h.assertTrue(RikarisuPlacement.confirmed(atlas,WORLD,resumed)
                && !resumed.hasData(ModAttachments.PASS_SUBSTRATE),"Lost resume or retained pending proof");
        var saved = resumed.writeAttachmentsToNBT(level.registryAccess());
        resumed.removeData(ModAttachments.ISLAND_FEATURES);
        resumed.readAttachmentsFromNBT(level.registryAccess(),saved.copy());
        h.assertTrue(RikarisuPlacement.confirmed(atlas,WORLD,resumed),"Receipt did not survive serialization");
        h.succeed();
    }

    private static void refused(GameTestHelper h, DemonAtlas atlas, ProtoChunk chunk, BlockPos start) {
        var value = new CompoundTag();
        value.putInt("keep", 17);
        h.assertFalse(RikarisuPlacement.place(atlas, chunk, WORLD, value), "Accepted damaged slice " + chunk.getPos());
        h.assertTrue(value.getAllKeys().equals(java.util.Set.of("keep")) && value.getInt("keep") == 17
                && chunk.getBlockState(start).isAir() && !chunk.hasData(ModAttachments.ISLAND_FEATURES),
                "Partial write or premature proof " + start);
    }

    private static IslandSurface surface(GameTestHelper h, DemonAtlas atlas) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        return new IslandSurface(atlas, true, WORLD);
    }

    private static ProtoChunk filled(GameTestHelper h, IslandSurface surface, ChunkPos owner) {
        var level = h.getLevel();
        var chunk = new ProtoChunk(owner, UpgradeData.EMPTY, level,
                level.registryAccess().registryOrThrow(Registries.BIOME), null);
        var fill = surface.fill(chunk);
        h.assertTrue(fill != null && fill.join() == chunk, "No island NOISE " + owner);
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        return chunk;
    }
}
