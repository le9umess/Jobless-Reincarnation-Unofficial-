package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/** PlayerPersisted is cloned on death. One cursor per personal FIFO is enough, without per-win player-file growth. */
final class DenReceipts {
    static final String KEY = JoblessReincarnation.MOD_ID + ":den_claims";
    private static final int FORMAT = 1;
    private static final UUID NIL = new UUID(0, 0);

    private DenReceipts() {}

    private static String key(UUID world, UUID owner) { return world + "/" + owner; }

    // Parse before attempting recovery. Wrong types, truncated rows and impossible counts are not rollback evidence.
    private static boolean intact(CompoundTag row) {
        if (!row.contains("format", Tag.TAG_INT) || row.getInt("format") != FORMAT
                || !row.hasUUID("first") || NIL.equals(row.getUUID("first"))
                || !row.contains("sites", Tag.TAG_COMPOUND) || !row.contains("count", Tag.TAG_INT)) return false;
        var sites = row.getCompound("sites");
        if (sites.isEmpty() || sites.size() != row.getInt("count")) return false;
        var seen = new HashSet<UUID>();
        for (String key : sites.getAllKeys()) {
            long address;
            try { address = Long.parseLong(key); }
            catch (NumberFormatException badAddress) { return false; }
            if (!Long.toString(address).equals(key) || !sites.contains(key, Tag.TAG_COMPOUND)) return false;
            var stamp = sites.getCompound(key);
            if (!stamp.contains("paid", Tag.TAG_INT) || stamp.getInt("paid") < 1 || !stamp.hasUUID("round")
                    || NIL.equals(stamp.getUUID("round")) || !seen.add(stamp.getUUID("round"))) return false;
        }
        return true;
    }

    private static boolean matches(Map<BlockPos, List<UUID>> history, String key, CompoundTag stamp) {
        var queue = history.get(BlockPos.of(Long.parseLong(key)));
        int paid = stamp.getInt("paid");
        return queue != null && paid <= queue.size() && queue.get(paid - 1).equals(stamp.getUUID("round"));
    }

    /** Confirmations live in the same world file as the wins. They must still match it exactly. */
    static boolean valid(CompoundTag row, @Nullable UUID first, Map<BlockPos, List<UUID>> history) {
        if (!intact(row) || !row.getUUID("first").equals(first)) return false;
        var sites = row.getCompound("sites");
        for (String site : sites.getAllKeys()) {
            if (!matches(history, site, sites.getCompound(site))) return false;
        }
        return true;
    }

    /**
     * A saved bag and the world may have rolled back independently. Start at the confirmed world
     * prefixes. Only a surviving round in this player's original queue can advance one of them.
     * Never advance by the old count alone: a later victory can reuse a lost round's ordinal.
     */
    static @Nullable CompoundTag read(CompoundTag persisted, UUID world, UUID owner, @Nullable UUID first,
                                      Map<BlockPos, List<UUID>> history, Set<UUID> rounds, CompoundTag confirmed) {
        if (persisted.contains(KEY) && !persisted.contains(KEY, Tag.TAG_COMPOUND)) return null;
        var book = persisted.getCompound(KEY);
        if (persisted.contains(KEY) && book.isEmpty()) return null;
        String scope = key(world, owner);
        if (!book.contains(scope)) return confirmed;
        var row = book.getCompound(scope);
        if (!intact(row)) return null;
        var paid = row.getCompound("sites");
        var merged = confirmed.getCompound("sites").copy();
        for (String site : paid.getAllKeys()) {
            var stamp = paid.getCompound(site);
            if (!rounds.contains(stamp.getUUID("round"))) continue;
            // A known UUID from another player/site or at a contradictory offset is corrupt, not missing.
            if (!matches(history, site, stamp)) return null;
            if (stamp.getInt("paid") > merged.getCompound(site).getInt("paid")) merged.put(site, stamp.copy());
        }
        if (merged.isEmpty() || first == null) return new CompoundTag();
        return anchor(row.copy(), first, merged);
    }

    private static CompoundTag anchor(CompoundTag row, UUID first, CompoundTag sites) {
        row.putInt("format", FORMAT);
        row.putUUID("first", first);
        row.putInt("count", sites.size());
        row.put("sites", sites);
        return row;
    }

    /** Prepare a receipt on a copy. The caller commits it only if the entire bundle fits. */
    static DenWins.Offer advance(CompoundTag persisted, UUID world, UUID owner, UUID first, BlockPos chest,
                                List<UUID> queue, CompoundTag row) {
        String here = Long.toString(chest.asLong());
        int offset = row.getCompound("sites").getCompound(here).getInt("paid");
        if (offset == queue.size()) return DenWins.Offer.EMPTY;
        UUID round = queue.get(offset);
        var updated = row.copy();
        var cursors = updated.getCompound("sites");
        var paid = cursors.getCompound(here);
        paid.putInt("paid", offset + 1);
        paid.putUUID("round", round);
        cursors.put(here, paid);
        var next = persisted.getCompound(KEY).copy();
        next.put(key(world, owner), anchor(updated, first, cursors));
        return new DenWins.Offer(round.equals(first), next);
    }
}
