package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.Footprint;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.PlacedChunk;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks.SiteKey;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.CRC32C;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

/** Generation evidence only. Never changes a receipt, discovery, entitlement or physical cache. */
public final class SurveyEvidence {
    public enum Origin { CURRENT, LEGACY, MIXED, UNKNOWN }

    static final String MARK = "survey";
    private static final int GENERATION = 1;
    private SurveyEvidence() {}

    /** Called only on the new, detached site compound of a verified FEATURES portion. */
    public static void markNew(CompoundTag site, UUID world, PlacedChunk portion) {
        site.putLong(MARK, marker(world, portion.site(), portion.chunk(), portion.verifiedBlocks()));
    }

    // One long: independent generation number and a deterministic check against copied markers
    // and accidental corruption. This is not authentication against an editor of the whole save.
    private static long marker(UUID world, SiteKey site, ChunkPos chunk, int verified) {
        String fields = world + "/" + site.layoutVersion() + "/" + site.main() + "/"
                + site.islandColumn() + "/" + site.islandRow() + "/" + site.kind().name()
                + "/" + site.centre().asLong() + "/" + chunk.toLong() + "/" + verified;
        var crc = new CRC32C();
        crc.update(fields.getBytes(StandardCharsets.UTF_8));
        return ((long) GENERATION << 32) | crc.getValue();
    }

    /** Supply the complete server-derived footprint and a loaded-only receipt lookup.
     * An absent marker counts as legacy only on an otherwise complete, valid v1 shard. */
    public static Origin origin(UUID world, Footprint footprint,
                                Function<ChunkPos, @Nullable CompoundTag> loadedReceipt) {
        if (world == null || footprint == null || footprint.site() == null || loadedReceipt == null
                || footprint.site().layoutVersion() != DemonAtlas.VERSION) return Origin.UNKNOWN;

        // Use one lookup per shard for both checks. Never count the same owner twice.
        var receipts = new HashMap<ChunkPos, CompoundTag>();
        if (!IslandDiscovery.hasAllReceipts(world, footprint, pos -> {
            if (receipts.containsKey(pos)) return null;
            var tag = loadedReceipt.apply(pos);
            if (tag != null) receipts.put(pos, tag);
            return tag;
        })) return Origin.UNKNOWN;

        var key = footprint.site();
        String name = "site_" + key.kind().name().toLowerCase(Locale.ROOT);
        for (var anchor : footprint.anchors()) {
            if (!receipts.containsKey(new ChunkPos(anchor.feet()))
                    || !receipts.containsKey(new ChunkPos(anchor.target()))) return Origin.UNKNOWN;
        }
        int marked = 0;
        for (var pos : footprint.chunks()) {
            var receipt = receipts.get(pos);
            var site = receipt.getCompound(name);
            boolean present = site.contains(MARK);
            // v1 always wrote both maps, even on a chunk with no approach. The old
            // public-box check deliberately needs only its own fields; leave it unchanged.
            if (receipt.getByte("story") != (key.main() ? 1 : 0)
                    || site.size() != (present ? 5 : 4)
                    || !site.contains("anchors", Tag.TAG_COMPOUND) || !site.contains("targets", Tag.TAG_COMPOUND))
                return Origin.UNKNOWN;
            int count = 0;
            for (var anchor : footprint.anchors()) if (pos.equals(new ChunkPos(anchor.feet()))) count++;
            if (site.getCompound("anchors").size() != count || site.getCompound("targets").size() != count)
                return Origin.UNKNOWN;
            if (!present) continue;
            if (!site.contains(MARK, Tag.TAG_LONG)
                    || site.getLong(MARK) != marker(world, key, pos, site.getInt("verified")))
                return Origin.UNKNOWN;
            marked++;
        }
        if (marked == 0) return Origin.LEGACY;
        return marked == receipts.size() ? Origin.CURRENT : Origin.MIXED;
    }
}
