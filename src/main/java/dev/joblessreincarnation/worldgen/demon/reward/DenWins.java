package dev.joblessreincarnation.worldgen.demon.reward;

import com.google.common.hash.Hashing;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.jetbrains.annotations.Nullable;

/** Append-only victories. The first entry for a player teaches all four designs, even before pickup. */
final class DenWins extends SavedData {
    static final String NAME = JoblessReincarnation.MOD_ID + "_den_victories";
    static final Factory<DenWins> FACTORY = new Factory<>(DenWins::new, DenWins::load);
    private static final int FORMAT = 1;
    private static final long DAY = 24_000;
    private static final int MINUTE = 1_200;
    private static final UUID NIL = new UUID(0, 0);

    // All indexes are derived from the same ordered log. No separate first-win flag to drift.
    private final Set<UUID> rounds = new HashSet<>();
    private final Map<BlockPos, Long> last = new HashMap<>();
    private final Map<BlockPos, BlockPos> centres = new HashMap<>();
    private final Map<UUID, UUID> first = new HashMap<>();
    private final Map<UUID, Map<BlockPos, List<UUID>>> byOwner = new HashMap<>();
    private final CompoundTag confirmed;
    private final CompoundTag stored;
    private final ListTag victories;
    private final boolean readable;
    private long latest = -1;
    private byte[] seal = new byte[0];

    DenWins() {
        stored = new CompoundTag();
        confirmed = new CompoundTag();
        victories = new ListTag();
        readable = true;
    }

    private DenWins(CompoundTag raw) {
        stored = raw.copy();
        confirmed = stored.getCompound("confirmed");
        victories = stored.getList("victories", Tag.TAG_COMPOUND);
        readable = rebuild();
    }

    static DenWins load(CompoundTag raw, HolderLookup.Provider registries) {
        return new DenWins(raw);
    }

    @Override public CompoundTag save(CompoundTag ignored, HolderLookup.Provider registries) {
        return stored.copy();
    }

    // A null SavedData can also mean a failed read. Only a definitely absent file may be initialized.
    static @Nullable DenWins forChallenge(DimensionDataStorage storage, Path directory) {
        var path = directory.resolve(NAME + ".dat");
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return null;
        boolean absent = Files.notExists(path, LinkOption.NOFOLLOW_LINKS);
        if (!absent && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
        var data = storage.get(FACTORY, NAME);
        if (data != null) return data.stored.isEmpty() && !absent ? null : data;
        if (!absent || !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        return storage.computeIfAbsent(FACTORY, NAME);
    }

    private boolean rebuild() {
        if (!stored.contains("format", Tag.TAG_INT) || stored.getInt("format") != FORMAT
                || !stored.contains("atlas", Tag.TAG_INT) || stored.getInt("atlas") != DemonAtlas.VERSION
                || !stored.hasUUID("world") || NIL.equals(stored.getUUID("world"))
                || !stored.contains("count", Tag.TAG_INT) || victories.isEmpty()
                || victories.size() != stored.getInt("count")) return false;
        var world = stored.getUUID("world");
        for (var element : victories) {
            var row = (CompoundTag) element;
            if (!row.hasUUID("round") || !row.contains("time", Tag.TAG_LONG)
                    || !row.contains("centre", Tag.TAG_LONG) || !row.contains("chest", Tag.TAG_LONG)
                    || !row.contains("players", Tag.TAG_LIST)) return false;
            var ids = row.getList("players", Tag.TAG_INT_ARRAY);
            if (ids != row.get("players")) return false;
            var owners = new LinkedHashSet<UUID>();
            for (var id : ids) {
                if (!(id instanceof IntArrayTag a) || a.getAsIntArray().length != 4
                        || !owners.add(NbtUtils.loadUUID(id))) return false;
            }
            var round = row.getUUID("round");
            var centre = BlockPos.of(row.getLong("centre"));
            var chest = BlockPos.of(row.getLong("chest"));
            var time = row.getLong("time");
            if (NIL.equals(round) || rounds.contains(round) || time < latest || time < 0
                    || owners.contains(NIL) || !matches(centre, chest) || minutes(chest, time) != 0) return false;
            index(world, round, centre, chest, time, owners);
        }
        if (!Arrays.equals(seal, stored.getByteArray("seal")) || !stored.contains("confirmed", Tag.TAG_COMPOUND)
                || !stored.contains("receivers", Tag.TAG_INT) || stored.getInt("receivers") != confirmed.size()) return false;
        for (String name : confirmed.getAllKeys()) {
            UUID id;
            try { id = UUID.fromString(name); }
            catch (IllegalArgumentException malformed) { return false; }
            if (!name.equals(id.toString()) || !DenReceipts.valid(confirmed.getCompound(name), first.get(id),
                    byOwner.getOrDefault(id, Map.of()))) return false;
        }
        return true;
    }

    private boolean matches(BlockPos centre, BlockPos chest) {
        return centre.equals(centres.getOrDefault(chest, centre));
    }

    private boolean worldMatches(UUID world) {
        return readable && !NIL.equals(world) && (stored.isEmpty() || stored.getUUID("world").equals(world));
    }

    boolean knows(UUID world, UUID owner) {
        return worldMatches(world) && first.containsKey(owner);
    }

    boolean won(UUID world, UUID owner, BlockPos chest) {
        return worldMatches(world) && byOwner.getOrDefault(owner, Map.of()).containsKey(chest);
    }

    int cooldown(DenGround den, long now) {
        if (!worldMatches(den.world()) || now < latest || now < 0 || !matches(den.centre(), den.chest())) return -1;
        return minutes(den.chest(), now);
    }

    private int minutes(BlockPos chest, long now) {
        Long tick = last.get(chest);
        if (tick == null) return 0;
        long remaining = DAY - (now - tick);
        return remaining <= 0 ? 0 : (int) ((remaining + MINUTE - 1) / MINUTE);
    }

    /** All qualified UUIDs are supplied by the final combat snapshot, including the fallen. */
    @Nullable Set<UUID> win(DenGround den, UUID round, List<UUID> winners, long now) {
        if (round == null || NIL.equals(round) || rounds.contains(round) || winners == null
                || cooldown(den, now) != 0) return null;
        var owners = new LinkedHashSet<>(winners);
        if (owners.size() != winners.size() || owners.contains(null) || owners.contains(NIL)) return null;
        var firsts = new HashSet<>(owners);
        firsts.removeAll(first.keySet());

        var row = new CompoundTag();
        row.putUUID("round", round);
        row.putLong("time", now);
        row.putLong("centre", den.centre().asLong());
        row.putLong("chest", den.chest().asLong());
        var players = new ListTag();
        for (UUID owner : owners) players.add(NbtUtils.createUUID(owner));
        row.put("players", players);

        index(den.world(), round, den.centre(), den.chest(), now, owners);
        victories.add(row);
        stored.putInt("format", FORMAT);
        stored.putInt("atlas", DemonAtlas.VERSION);
        stored.putUUID("world", den.world());
        stored.putInt("count", victories.size());
        stored.put("victories", victories);
        stored.putByteArray("seal", seal);
        stored.put("confirmed", confirmed);
        stored.putInt("receivers", confirmed.size());
        setDirty();
        return Set.copyOf(firsts);
    }

    private void index(UUID world, UUID round, BlockPos centre, BlockPos chest, long tick, Set<UUID> owners) {
        // A checksum over the ordered, typed fields also catches a syntactically valid UUID/position edit.
        var hash = Hashing.sha256().newHasher().putBytes(seal)
                .putLong(world.getMostSignificantBits()).putLong(world.getLeastSignificantBits())
                .putLong(round.getMostSignificantBits()).putLong(round.getLeastSignificantBits())
                .putLong(centre.asLong()).putLong(chest.asLong()).putLong(tick).putInt(owners.size());
        for (UUID owner : owners) {
            hash.putLong(owner.getMostSignificantBits()).putLong(owner.getLeastSignificantBits());
            first.putIfAbsent(owner, round);
            byOwner.computeIfAbsent(owner, ignored -> new HashMap<>())
                    .computeIfAbsent(chest, ignored -> new ArrayList<>()).add(round);
        }
        seal = hash.hash().asBytes();
        rounds.add(round);
        centres.put(chest, centre);
        last.put(chest, tick);
        latest = tick;
    }

    /** One FIFO cursor per original chest, even if the first bundle is still waiting on another island. */
    @Nullable Offer next(UUID owner, DenGround den, CompoundTag persisted) {
        if (!worldMatches(den.world()) || !matches(den.centre(), den.chest())) return null;
        var history = byOwner.getOrDefault(owner, Map.of());
        var firstRound = first.get(owner);
        var row = DenReceipts.read(persisted, den.world(), owner, firstRound, history, rounds,
                confirmed.getCompound(owner.toString()));
        if (row == null) return null;
        var queue = history.get(den.chest());
        if (queue == null || firstRound == null) return Offer.EMPTY;
        return DenReceipts.advance(persisted, den.world(), owner, firstRound, den.chest(), queue, row);
    }

    /** Only acknowledge the player's own cursor after NeoForge has written the bag snapshot. */
    void acknowledge(UUID world, UUID owner, CompoundTag persisted) {
        if (!knows(world, owner)) return;
        String key = owner.toString();
        var previous = confirmed.getCompound(key);
        var row = DenReceipts.read(persisted, world, owner, first.get(owner), byOwner.get(owner), rounds, previous);
        if (row == null || row.isEmpty() || row.equals(previous)) return;
        confirmed.put(key, row.copy());
        stored.putInt("receivers", confirmed.size());
        setDirty();
    }

    record Offer(boolean first, @Nullable CompoundTag receipt) {
        static final Offer EMPTY = new Offer(false, null);
    }
}
