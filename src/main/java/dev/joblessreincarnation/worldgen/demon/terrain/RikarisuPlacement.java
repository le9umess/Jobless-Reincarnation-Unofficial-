package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jetbrains.annotations.Nullable;

/** One FEATURES owner at a time, no neighbour lookups, no repairs on load. */
public final class RikarisuPlacement {
    private static final String RECEIPT = "rikarisu_r3";
    private static final String LAMP = "directional_mine_lamp";
    private static final String DOOR = "stonebark_planks";
    private RikarisuPlacement() {}

    static boolean near(DemonAtlas atlas, ChunkPos pos) {
        return RikarisuLayout.near(atlas, pos);
    }

    /** Mark only the newly written substrate. Persist the origin in case the world
     * closes before FEATURES. No on-load reconstruction from seed or surface shape. */
    static void prepared(DemonAtlas atlas, ChunkAccess chunk, UUID world) {
        if (!near(atlas,chunk.getPos()) || chunk.hasData(ModAttachments.ISLAND_FEATURES)
                || chunk.hasData(ModAttachments.PASS_SUBSTRATE)) return;
        var tag = new CompoundTag();
        tag.putUUID("world",world);
        tag.putLong("chunk",chunk.getPos().toLong());
        tag.putInt("atlas",DemonAtlas.VERSION);
        tag.putLong("seed",atlas.seed());
        chunk.setData(ModAttachments.PASS_SUBSTRATE,tag);
    }

    private static boolean fresh(DemonAtlas atlas, ProtoChunk chunk, UUID world) {
        var tag = chunk.getExistingDataOrNull(ModAttachments.PASS_SUBSTRATE);
        return tag!=null && tag.hasUUID("world") && world.equals(tag.getUUID("world"))
                && tag.contains("chunk",Tag.TAG_LONG) && tag.getLong("chunk")==chunk.getPos().toLong()
                && tag.contains("seed",Tag.TAG_LONG) && tag.getLong("seed")==atlas.seed()
                && tag.getInt("atlas")==DemonAtlas.VERSION;
    }

    /** Fresh protochunks only. The generation owner supplies its existing island receipt. */
    static boolean place(DemonAtlas atlas, ProtoChunk chunk, UUID world, CompoundTag evidence) {
        var owner = chunk.getPos();
        if (!near(atlas, owner) || chunk instanceof ImposterProtoChunk
                || chunk.isUpgrading() || chunk.getPersistedStatus() != ChunkStatus.CARVERS
                || chunk.hasData(ModAttachments.ISLAND_FEATURES) || evidence.contains(RECEIPT)
                || !fresh(atlas,chunk,world) || !chunk.getEntities().isEmpty()) return false;
        var columns = RikarisuLayout.plan(atlas).columns(owner);
        if (columns.isEmpty()) return false;
        var edits = new ArrayList<Edit>();
        if (!inspect(atlas, chunk, columns, edits) || edits.isEmpty()) return false;

        // No write before the whole shard is admitted. Within each column work upwards.
        for (int i = 0; i < edits.size(); i++) {
            var edit = edits.get(i);
            var at = edit.at();
            if (!empty(chunk, at)) {
                undo(chunk, edits, i);
                return false;
            }
            chunk.setBlockState(at, edit.state(), false);
            if (chunk.getBlockState(at) != edit.state()) {
                undo(chunk, edits, i + 1);
                return false;
            }
        }
        // Repeat the full audit including the floors and both lamp anchors after the final write.
        if (!inspect(atlas, chunk, columns, null)) {
            undo(chunk, edits, edits.size());
            return false;
        }
        evidence.putLong(RECEIPT, signature(atlas, owner, columns));
        return true;
    }

    private record Edit(BlockPos at, BlockState state) {}

    private static void undo(ProtoChunk chunk, List<Edit> edits, int size) {
        for (int i = size - 1; i >= 0; i--) {
            var edit = edits.get(i);
            if (chunk.getBlockState(edit.at()) == edit.state() && !occupied(chunk, edit.at()))
                chunk.setBlockState(edit.at(), Blocks.AIR.defaultBlockState(), false);
        }
    }

    private static boolean occupied(ChunkAccess chunk, BlockPos at) {
        return chunk.getBlockEntityNbt(at) != null || chunk.getBlockEntity(at) != null;
    }

    private static boolean empty(ChunkAccess chunk, BlockPos at) {
        return chunk.getBlockState(at).is(Blocks.AIR) && !occupied(chunk, at);
    }

    /** A non-null output collects edits only. A null output verifies already written states.
     * Reconstruct supports independently of the planner: neither a solid replacement nor a
     * correct-looking wall on the wrong island can substitute for the original stratum. */
    private static boolean inspect(DemonAtlas atlas, ChunkAccess chunk, List<RikarisuLayout.Column> columns,
                                   @Nullable List<Edit> edits) {
        var owner = chunk.getPos();
        if (columns.isEmpty() || columns.size() > 256) return false;
        var terrain = new IslandTerrain(atlas, atlas.main());
        var seen = new boolean[256];
        for (var col : columns) {
            int x = col.x(), z = col.z(), floorY = col.ground();
            int index = (x & 15) | (z & 15) << 4;
            if ((x >> 4) != owner.x || (z >> 4) != owner.z || seen[index] || col.runs().isEmpty()
                    || (col.site() != RikarisuLayout.GATE && col.site() != RikarisuLayout.KEEP) || chunk.isOutsideBuildHeight(floorY)) return false;
            seen[index] = true;
            var c = terrain.sample(x, z);
            var base = new BlockPos(x, floorY, z);
            if (c.blend() != 1 || c.sea() || c.ground() != floorY || occupied(chunk, base)) return false;
            var support = chunk.getBlockState(base);
            if (support != IslandStrata.naturalTop(atlas.seed(), x, z, c, chunk)
                    || !support.isFaceSturdy(chunk, base, Direction.UP)) return false;

            int next = floorY + 1;
            for (var run : col.runs()) {
                if (run.lo() < next || run.hi() < run.lo() || chunk.isOutsideBuildHeight(run.hi())) return false;
                var state = material(run.id(), run.facing());
                if (state == null) return false;
                // Corbels and lintels may span a real opening. Preserve every gap as air.
                // A lamp, unlike a beam above it, needs solid contact immediately below.
                if (LAMP.equals(run.id()) && (run.lo() != next || run.hi() != run.lo()
                        || !support.isFaceSturdy(chunk, new BlockPos(x, next - 1, z), Direction.UP))) return false;
                for (int y = next; y < run.lo(); y++) {
                    if (!empty(chunk, new BlockPos(x, y, z))) return false;
                }
                for (int y = run.lo(); y <= run.hi(); y++) {
                    var at = new BlockPos(x, y, z);
                    if (edits == null) {
                        if (chunk.getBlockState(at) != state || occupied(chunk, at)) return false;
                    } else {
                        if (!empty(chunk, at)) return false;
                        edits.add(new Edit(at, state));
                    }
                    support = state;
                }
                next = run.hi() + 1;
            }
        }
        return true;
    }

    /** Only the ten approved R3 materials; the mine lamp is always dry, lit and floor-mounted. */
    static @Nullable BlockState material(String id, @Nullable Direction facing) {
        if (id == null) return null;
        if (LAMP.equals(id)) {
            if (facing == null || !facing.getAxis().isHorizontal()) return null;
            return DemonBlocks.get(LAMP).defaultBlockState()
                    .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                    .setValue(BlockStateProperties.LIT, true)
                    .setValue(BlockStateProperties.WATERLOGGED, false);
        }
        if (facing != null) return null;
        return switch (id) {
            case "charcoal_basalt", "ochre_shale", "gravel_wash_stone", "stagnant_violetstone", DOOR,
                    "black_iron_bricks", "cracked_black_iron_bricks", "black_iron_pillar", "black_iron_lit_window" ->
                    DemonBlocks.get(id).defaultBlockState();
            default -> null;
        };
    }

    /** No tickets, generation or loading: unavailable or unverified chunks are not a gate. */
    public static boolean confirmed(ServerLevel level, ChunkPos owner) {
        var atlas = admitted(level);
        if (atlas == null || !near(atlas, owner)) return false;
        var world = DemonWorlds.identity(level).orElse(null);
        var chunk = level.getChunkSource().getChunkNow(owner.x, owner.z);
        return world != null && chunk != null && owner.equals(chunk.getPos()) && confirmed(atlas, world, chunk);
    }

    private static @Nullable DemonAtlas admitted(ServerLevel level) {
        if (!level.getServer().isSameThread() || level != level.getServer().overworld()
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN) return null;
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        return atlas != null && atlas.hasRoom() && level.getSeed() == atlas.seed() ? atlas : null;
    }

    static boolean confirmed(DemonAtlas atlas, UUID world, ChunkAccess chunk) {
        if (!near(atlas, chunk.getPos()) || !chunk.hasData(ModAttachments.ISLAND_FEATURES)) return false;
        var columns = RikarisuLayout.plan(atlas).columns(chunk.getPos());
        return !columns.isEmpty() && stamped(atlas, world, chunk, signature(atlas, chunk.getPos(), columns))
                && inspect(atlas, chunk, columns, null);
    }

    // Use the complete planned shard, not only its entrance subset, to bind the receipt.
    // Run boundaries, voids, orientation and materials must agree even on a seam.
    private static long signature(DemonAtlas atlas, ChunkPos owner, List<RikarisuLayout.Column> columns) {
        long stamp = atlas.seed() ^ owner.toLong();
        for (var col : columns) {
            stamp = 31 * stamp + BlockPos.asLong(col.x(), col.ground(), col.z());
            stamp = 31 * stamp + col.site();
            for (var run : col.runs()) {
                stamp = 31 * stamp + run.lo();
                stamp = 31 * stamp + run.hi();
                stamp = 31 * stamp + run.id().hashCode();
                stamp = 31 * stamp + (run.facing() == null ? -1 : run.facing().ordinal());
            }
        }
        return stamp == 0 ? 1 : stamp;
    }

    private static boolean stamped(DemonAtlas atlas, UUID world, ChunkAccess chunk, long expected) {
        if (!chunk.hasData(ModAttachments.ISLAND_FEATURES)
                || !chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return false;
        var tag = chunk.getData(ModAttachments.ISLAND_FEATURES);
        var island = atlas.main();
        if (!tag.hasUUID("world") || !world.equals(tag.getUUID("world"))
                || !tag.contains("atlas", Tag.TAG_INT) || tag.getInt("atlas") != DemonAtlas.VERSION
                || !tag.contains("chunk", Tag.TAG_LONG) || tag.getLong("chunk") != chunk.getPos().toLong()
                || !tag.contains("story", Tag.TAG_BYTE) || !tag.getBoolean("story")
                || !tag.contains("col", Tag.TAG_INT) || tag.getInt("col") != island.col()
                || !tag.contains("row", Tag.TAG_INT) || tag.getInt("row") != island.row()
                || !tag.contains(RECEIPT, Tag.TAG_LONG)) return false;
        return tag.getLong(RECEIPT) == expected;
    }

    /** Every shard of the door, both lit posts and the immediately surrounding wall must
     * be admitted in this save. Do not depend on a far tower or stamps of unrelated sites.
     * Check actors' standing cells and loaded corridors separately before creating them. */
    public static boolean gateReady(ServerLevel level) {
        var atlas = admitted(level);
        if (atlas == null) return false;
        var world = DemonWorlds.identity(level).orElse(null);
        if (world == null) return false;
        return gateReady(atlas, world, pos -> level.getChunkSource().getChunkNow(pos.x, pos.z));
    }

    static boolean gateReady(DemonAtlas atlas, UUID world, Function<ChunkPos, ? extends ChunkAccess> loaded) {
        var entrance = gate(atlas);
        if (entrance.isEmpty()) return false;
        for (var entry : entrance.entrySet()) {
            var owner = entry.getKey();
            var part = entry.getValue();
            var chunk = loaded.apply(owner);
            if (chunk == null || !owner.equals(chunk.getPos()) || !stamped(atlas, world, chunk, part.signature)
                    || !inspect(atlas, chunk, part.doorway, null)) return false;
        }
        return true;
    }

    private record GatePart(long signature, List<RikarisuLayout.Column> doorway) {}

    // Only the small entrance index survives a lookup. No chunk or save is retained.
    private static final Map<DemonAtlas, Map<ChunkPos, GatePart>> GATES = new WeakHashMap<>();

    static Set<ChunkPos> entrance(DemonAtlas atlas) { return gate(atlas).keySet(); }

    private static synchronized Map<ChunkPos, GatePart> gate(DemonAtlas atlas) {
        return GATES.computeIfAbsent(atlas, RikarisuPlacement::door);
    }

    private static Map<ChunkPos, GatePart> door(DemonAtlas atlas) {
        var layout = RikarisuLayout.plan(atlas);
        var throat = new HashSet<Long>();
        if (!layout.threshold().equals(layout.atDoor(0, 0))) return Map.of();
        for (int side = -5; side <= 5; side++) for (int depth = 0; depth <= 3; depth++) {
            var p = layout.atDoor(side, depth);
            throat.add(BlockPos.asLong(p.getX(), 0, p.getZ()));
        }
        var pieces = new HashMap<ChunkPos, List<RikarisuLayout.Column>>();
        int lamps = 0;
        for (var col : layout.columns()) {
            if (col.site() != RikarisuLayout.GATE) continue;
            boolean frame = throat.remove(BlockPos.asLong(col.x(), 0, col.z()));
            for (var run : col.runs()) if (LAMP.equals(run.id())) {
                lamps++;
                frame = true;
            }
            if (frame) {
                var owner = new ChunkPos(col.x() >> 4, col.z() >> 4);
                pieces.computeIfAbsent(owner, unused -> new ArrayList<>()).add(col);
            }
        }
        if (!throat.isEmpty() || lamps != 2) return Map.of();
        var shards = new HashMap<ChunkPos, GatePart>();
        pieces.forEach((owner, cols) -> shards.put(owner,
                new GatePart(signature(atlas, owner, layout.columns(owner)), List.copyOf(cols))));
        return Map.copyOf(shards);
    }
}
