package dev.joblessreincarnation.worldgen.roa;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.IOException;
import java.io.InputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;

/** Indexed by column, then Y. An omitted cell (null) and an authored air state have different meanings. */
final class RoaCityTile {
    private final BlockPos offset;
    private final BlockPos size;
    private final BlockState[] cells;
    private final Int2ObjectOpenHashMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();

    private RoaCityTile(BlockPos offset, BlockPos size) {
        this.offset = offset;
        this.size = size;
        cells = new BlockState[size.getX() * size.getY() * size.getZ()];
    }

    static RoaCityTile read(InputStream input, BlockPos offset, BlockPos size, boolean city) throws IOException {
        var root = NbtIo.readCompressed(input, NbtAccounter.create(64L << 20));
        var dimensions = root.getList("size", Tag.TAG_INT);
        // Raw 1.21.1 states and block-entity components are read without a data-fixer pass.
        if (root.getInt("DataVersion") != 3955 || dimensions.size() != 3 || dimensions.getInt(0) != size.getX()
                || dimensions.getInt(1) != size.getY() || dimensions.getInt(2) != size.getZ()
                || root.contains("palettes") || !(root.get("entities") instanceof ListTag entities) || !entities.isEmpty()) {
            throw new IOException("Unexpected template version, dimensions, palettes or template entities");
        }
        var tile = new RoaCityTile(offset, size);
        var palette = readPalette(root.getList("palette", Tag.TAG_COMPOUND));
        var blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        if (palette.length == 0 || blocks.isEmpty() || (city && blocks.size() != tile.cells.length)) {
            throw new IOException("Incomplete template block data");
        }
        for (int i = 0; i < blocks.size(); i++) {
            var cell = blocks.getCompound(i);
            var pos = cell.getList("pos", Tag.TAG_INT);
            int x = pos.getInt(0), y = pos.getInt(1), z = pos.getInt(2);
            int paletteIndex = cell.getInt("state");
            if (pos.size() != 3 || x < 0 || x >= size.getX() || y < 0 || y >= size.getY()
                    || z < 0 || z >= size.getZ() || !cell.contains("state", Tag.TAG_INT)
                    || paletteIndex < 0 || paletteIndex >= palette.length) {
                throw new IOException("Invalid template cell " + i);
            }
            int index = tile.index(x, y, z);
            if (tile.cells[index] != null) throw new IOException("Duplicate template cell " + i);
            var state = palette[paletteIndex];
            tile.cells[index] = state;
            if (cell.contains("nbt")) {
                var nbt = cell.getCompound("nbt");
                var type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(ResourceLocation.parse(nbt.getString("id")));
                if (!state.hasBlockEntity() || type.isEmpty() || !type.get().isValid(state)) {
                    throw new IOException("Invalid block entity for " + state);
                }
                tile.blockEntities.put(index, nbt);
            }
        }
        return tile;
    }

    private static BlockState[] readPalette(ListTag entries) throws IOException {
        var states = new BlockState[entries.size()];
        for (int i = 0; i < states.length; i++) {
            var tag = entries.getCompound(i);
            var name = ResourceLocation.parse(tag.getString("Name"));
            if (!BuiltInRegistries.BLOCK.containsKey(name)) throw new IOException("Unknown Roa block " + name);
            var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), tag);
            var properties = tag.getCompound("Properties");
            var decoded = NbtUtils.writeBlockState(state).getCompound("Properties");
            for (String key : properties.getAllKeys()) {
                if (!properties.get(key).equals(decoded.get(key))) throw new IOException("Invalid property " + key + " of " + name);
            }
            states[i] = state;
        }
        return states;
    }

    private int index(int x, int y, int z) {
        return (z * size.getX() + x) * size.getY() + y;
    }

    boolean place(WorldGenLevel world, ProtoChunk chunk, BlockPos origin, int chunkX, int chunkZ) {
        int startX = Math.max(0, chunkX - offset.getX());
        int endX = Math.min(size.getX(), chunkX + 16 - offset.getX());
        int startZ = Math.max(0, chunkZ - offset.getZ());
        int endZ = Math.min(size.getZ(), chunkZ + 16 - offset.getZ());
        if (startX >= endX || startZ >= endZ) return false;
        var base = origin.offset(offset);
        var pos = new BlockPos.MutableBlockPos();
        boolean hasAuthoredCell = false;
        for (int z = startZ; z < endZ; z++) {
            for (int x = startX; x < endX; x++) {
                int first = index(x, 0, z);
                for (int y = 0; y < size.getY(); y++) {
                    int index = first + y;
                    var state = cells[index];
                    if (state == null || state.is(Blocks.STRUCTURE_VOID)) continue;
                    hasAuthoredCell = true;
                    pos.set(base.getX() + x, base.getY() + y, base.getZ() + z);
                    // Preserve authored shapes (including cross-slice ladders, hooks and the wall banner).
                    // Neither their write nor a neighbor-shape pass may look up the backing chunk.
                    var old = chunk.getBlockState(pos);
                    if (old != state) {
                        chunk.setBlockState(pos, state, false);
                        if (world instanceof WorldGenRegion) world.getLevel().onBlockStateChange(pos, old, state);
                    }
                    if (old.hasBlockEntity()) chunk.removeBlockEntity(pos);
                    if (state.hasBlockEntity()) {
                        var authored = blockEntities.get(index);
                        var nbt = authored == null ? new CompoundTag() : authored.copy();
                        if (authored == null) nbt.putString("id", "DUMMY");
                        nbt.putInt("x", pos.getX());
                        nbt.putInt("y", pos.getY());
                        nbt.putInt("z", pos.getZ());
                        chunk.setBlockEntityNbt(nbt);
                    }
                }
            }
        }
        return hasAuthoredCell;
    }
}
