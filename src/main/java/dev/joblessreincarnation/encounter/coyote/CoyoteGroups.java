package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

/** One roster for the whole pack, even if the last witness to a death unloads before its siblings.
 * The original first member remains the group key. Never serialize a target, order, or live reference. */
final class CoyoteGroups extends SavedData {
    private static final String NAME = "jobless_pax_coyotes";
    private static final Factory<CoyoteGroups> FACTORY = new Factory<>(CoyoteGroups::new, CoyoteGroups::load);
    private static final int FORMAT = 1;
    private static final int LIVE_GAP = 128; // Admission only. Keep the legacy read floor and death radius separate.
    private final Map<UUID, Group> groups = new HashMap<>();
    private final HashSet<UUID> claimed = new HashSet<>();
    private final CompoundTag stored;
    private UUID world;
    private boolean valid;

    record Group(BlockPos home, List<UUID> members, CoyotePack brain, CoyoteHunt hunt) {
        Group(BlockPos home, List<UUID> members, int dead) {
            this(home.immutable(), List.copyOf(members), new CoyotePack(members, dead), new CoyoteHunt());
        }

        boolean alive(int slot, UUID mob) {
            return slot >= 0 && slot < members.size() && members.get(slot).equals(mob) && (brain.deadMask() & 1 << slot) == 0;
        }
    }

    CoyoteGroups() {
        stored = new CompoundTag();
        stored.putInt("format", FORMAT);
        stored.put("groups", new CompoundTag());
        valid = true;
    }

    private CoyoteGroups(CompoundTag data) {
        stored = data.copy();
        if (!data.contains("format", Tag.TAG_INT) || data.getInt("format") != FORMAT
                || !data.hasUUID("world") || !data.contains("groups", Tag.TAG_COMPOUND)) return;
        world = data.getUUID("world");
        var rows = data.getCompound("groups");
        for (String key : rows.getAllKeys()) {
            var row = rows.getCompound(key);
            if (!row.contains("home", Tag.TAG_LONG) || !row.contains("dead", Tag.TAG_INT)) return;
            int dead = row.getInt("dead");
            if (dead < 0 || dead >= 15) return;
            UUID[] members = new UUID[4];
            for (int slot = 0; slot < 4; ++slot) {
                if (!row.hasUUID("m" + slot)) return;
                members[slot] = row.getUUID("m" + slot);
                if (!claimed.add(members[slot])) return;
            }
            if (!members[0].toString().equals(key)) return;
            var home = BlockPos.of(row.getLong("home"));
            // Earlier worlds legitimately have packs between 64 and 160 blocks apart.
            if (!clear(home,64)) return;
            groups.put(members[0], new Group(home, List.of(members), dead));
        }
        valid = true;
    }

    static CoyoteGroups load(CompoundTag tag, HolderLookup.Provider provider) { return new CoyoteGroups(tag); }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) { return stored.copy(); }

    static @Nullable CoyoteGroups of(ServerLevel level) {
        if (!level.getServer().isSameThread() || DemonWorlds.identity(level).isEmpty()) return null;
        var storage = level.getDataStorage();
        var existing = storage.get(FACTORY, NAME);
        if (existing != null) return existing;
        // Never overwrite a file that the game failed to parse.
        var data = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
        if (!Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(data.resolve(NAME + ".dat"), LinkOption.NOFOLLOW_LINKS)) return null;
        return storage.computeIfAbsent(FACTORY, NAME);
    }

    private boolean clear(BlockPos home, int spacing) {
        for (var group : groups.values()) {
            double dx = (double)home.getX() - group.home.getX(), dz = (double)home.getZ() - group.home.getZ();
            if (dx * dx + dz * dz <= spacing * spacing) return false;
        }
        return true;
    }

    boolean clearOf(UUID id, BlockPos home) {
        return valid && id != null && (world == null || world.equals(id)) && home != null && clear(home, LIVE_GAP);
    }

    boolean authoritative(UUID id) { return valid && world != null && world.equals(id); }

    @Nullable Group find(UUID id, UUID pack) {
        return valid && world != null && world.equals(id) ? groups.get(pack) : null;
    }

    boolean register(UUID id, BlockPos home, List<UUID> members) {
        return register(id,home,members,CoyoteHunt.WILD);
    }

    boolean register(UUID id, BlockPos home, List<UUID> members, CoyoteHunt.Site site) {
        if (!clearOf(id, home) || members == null || members.size() != 4 || new HashSet<>(members).size() != 4
                || members.stream().anyMatch(m -> m == null || claimed.contains(m))) return false;
        var group = new Group(home.immutable(), List.copyOf(members), new CoyotePack(members,0), new CoyoteHunt(site));
        var key = members.getFirst();
        var row = new CompoundTag();
        row.putLong("home", home.asLong());
        row.putInt("dead", 0);
        for (int slot = 0; slot < 4; ++slot) row.putUUID("m" + slot, members.get(slot));
        groups.put(key, group);
        claimed.addAll(members);
        world = id;
        stored.putUUID("world", world);
        stored.getCompound("groups").put(key.toString(), row);
        setDirty();
        return true;
    }

    boolean death(UUID id, UUID pack, UUID mob) {
        var group = find(id, pack);
        if (group == null || !group.brain.died(mob)) return false;
        if (group.brain.leader() < 0) return retire(id, pack);
        stored.getCompound("groups").getCompound(pack.toString()).putInt("dead", group.brain.deadMask());
        setDirty();
        return true;
    }

    boolean retire(UUID id, UUID pack) {
        var group = find(id, pack);
        if (group == null) return false;
        groups.remove(pack);
        claimed.removeAll(group.members);
        stored.getCompound("groups").remove(pack.toString());
        setDirty();
        return true;
    }
}
