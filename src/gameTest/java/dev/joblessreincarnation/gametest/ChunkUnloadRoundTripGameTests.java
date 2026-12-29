package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.JoblessReincarnation;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Positive control for the pending-unload identity guard. Isolated GameTest server only. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChunkUnloadRoundTripGameTests {
    private static final int DEADLINE = 300;

    @GameTest(template = "empty", batch = "jrNormalChunkUnload", timeoutTicks = DEADLINE + 20)
    public static void ordinaryUnloadWritesTheChunkAndReloadsIt(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        h.assertTrue(server instanceof GameTestServer && server.isSameThread()
                && level == server.overworld() && level.isFlat() && !level.noSave(),
                "Requires a disposable flat GameTestServer overworld with saving enabled");
        Path region = server.getWorldPath(LevelResource.ROOT).resolve("region");
        ChunkPos pos = unusedRegionCentre(level, region);
        h.assertTrue(pos != null, "No untouched test region; refusing to overwrite any existing region");
        var cache = level.getChunkSource();
        BlockPos marker = pos.getMiddleBlockPosition(level.getMaxBuildHeight() - 12);
        h.assertTrue(level.getWorldBorder().isWithinBounds(marker), "Test site outside world border");

        // Vanilla getChunk(FULL, true) supplies its own short-lived UNKNOWN
        // ticket. Do not refresh it while waiting, and do not tick the whole
        // chunk source manually or edit the updating/pending maps.
        LevelChunk original = level.getChunk(pos.x, pos.z);
        var firstHolder = cache.chunkMap.getVisibleChunkIfPresent(pos.toLong());
        h.assertTrue(firstHolder != null && original.getBlockState(marker).isAir(),
                "Expected an empty marker cell in a fresh full chunk");
        BlockState value = Blocks.MAGENTA_GLAZED_TERRACOTTA.defaultBlockState();
        original.setBlockState(marker, value, false);
        h.assertTrue(original.isUnsaved() && original.getBlockState(marker).equals(value),
                "Setting the marker did not dirty the actual chunk");

        // Autosave can persist the block even before unload. A second, late
        // value written only by this chunk's Unload callback proves that the
        // ordinary unload path performed a real save after the event.
        final class Witness implements Consumer<ChunkEvent.Unload> {
            int events;
            long stamp;
            boolean finished;

            @Override
            public void accept(ChunkEvent.Unload event) {
                if (event.getChunk() != original || ++events != 1) return;
                stamp = original.getInhabitedTime() + 137L;
                original.setInhabitedTime(stamp);
                original.setUnsaved(true);
            }

            void poll() {
                if (finished) return;
                // The unload notification runs before save, and visibleChunkMap is a published
                // snapshot. Wait for the next promotion before using it as eviction evidence.
                if (h.getTick() < DEADLINE && (events == 0
                        || cache.chunkMap.getVisibleChunkIfPresent(pos.toLong()) != null
                        || cache.getChunkNow(pos.x, pos.z) != null || original.isUnsaved())) return;
                finished = true;
                NeoForge.EVENT_BUS.unregister(this);
                h.assertTrue(events == 1, "The cold chunk never reached its normal unload callback");
                h.assertTrue(cache.chunkMap.getVisibleChunkIfPresent(pos.toLong()) == null, "Chunk remained visible");
                h.assertTrue(cache.getChunkNow(pos.x, pos.z) == null, "Full chunk still reachable");
                h.assertFalse(original.isUnsaved(), "Unload marker remained unsaved");

                // Only drain queued region I/O. Never call saveAllChunks,
                // cache.save(), ChunkStorage.write() or ChunkSerializer.write().
                cache.chunkMap.flushWorker();
                try {
                    CompoundTag disk = readRegion(regionFile(region, pos), pos);
                    h.assertTrue(disk.getInt("xPos") == pos.x && disk.getInt("zPos") == pos.z
                                    && disk.getLong("InhabitedTime") == stamp,
                            "Wrong or pre-unload record on disk");
                    h.assertTrue(readBlock(disk, marker).equals(value),
                            "Marker missing at the expected coordinates in the physical region");
                } catch (IOException failure) {
                    h.fail("Could not verify normal region persistence: " + failure.getMessage());
                    return;
                }

                LevelChunk second = level.getChunk(pos.x, pos.z);
                var nextHolder = cache.chunkMap.getVisibleChunkIfPresent(pos.toLong());
                h.assertTrue(nextHolder != null && nextHolder != firstHolder && second != original,
                        "Reload reused the old holder or chunk");
                h.assertTrue(second.getBlockState(marker).equals(value) && second.getInhabitedTime() == stamp,
                        "Reload lost the marker or the unload-only value");
                h.succeed();
            }
        }

        Witness witness = new Witness();
        h.onEachTick(witness::poll);
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Unload.class, witness);
    }

    private static ChunkPos unusedRegionCentre(ServerLevel level, Path region) {
        if (Files.isSymbolicLink(region)) return null;
        var cache = level.getChunkSource();
        for (int i = 0; i < 16; i++) {
            ChunkPos p = new ChunkPos((521 + 3 * i) * 32 + 16, -563 * 32 + 16);
            if (cache.chunkMap.getVisibleChunkIfPresent(p.toLong()) == null
                    && cache.getChunkNow(p.x, p.z) == null
                    && Files.notExists(regionFile(region, p), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(region.resolve("c." + p.x + "." + p.z + ".mcc"), LinkOption.NOFOLLOW_LINKS)) {
                return p;
            }
        }
        return null;
    }

    private static Path regionFile(Path dir, ChunkPos pos) {
        return dir.resolve("r." + pos.getRegionX() + "." + pos.getRegionZ() + ".mca");
    }

    // Read-only, independent of the IOWorker's pending-write cache. A second
    // RegionFile instance can change headers or pad files on close, so use a
    // read-only stream and vanilla's registered compression wrapper instead.
    private static CompoundTag readRegion(Path path, ChunkPos pos) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("No region");
        try (var input = new DataInputStream(Files.newInputStream(path))) {
            int slot = pos.getRegionLocalX() + 32 * pos.getRegionLocalZ();
            input.skipNBytes(slot * 4L);
            int location = input.readInt();
            int sector = location >>> 8;
            int count = location & 255;
            if (sector < 2 || count == 0) throw new IOException("Missing sector");
            input.skipNBytes(sector * 4096L - (slot + 1) * 4L);
            int length = input.readInt();
            int format = input.readUnsignedByte();
            if (length < 2 || length > count * 4096 - 4 || (format & 128) != 0)
                throw new IOException("Invalid or external test payload");
            RegionFileVersion compression = RegionFileVersion.fromId(format);
            if (compression == null) throw new IOException("Unknown compression");
            byte[] bytes = new byte[length - 1];
            input.readFully(bytes);
            try (var nbt = new DataInputStream(compression.wrap(new ByteArrayInputStream(bytes)))) {
                return NbtIo.read(nbt, NbtAccounter.create(16L << 20));
            }
        }
    }

    private static BlockState readBlock(CompoundTag chunk, BlockPos marker) throws IOException {
        var sections = chunk.getList("sections", Tag.TAG_COMPOUND);
        for (int i = 0; i < sections.size(); i++) {
            CompoundTag section = sections.getCompound(i);
            if (section.getByte("Y") != (marker.getY() >> 4)) continue;
            var states = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC,
                    PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState())
                    .parse(NbtOps.INSTANCE, section.getCompound("block_states")).getOrThrow();
            return states.get(marker.getX() & 15, marker.getY() & 15, marker.getZ() & 15);
        }
        throw new IOException("Missing block section");
    }

    private ChunkUnloadRoundTripGameTests() {}
}
