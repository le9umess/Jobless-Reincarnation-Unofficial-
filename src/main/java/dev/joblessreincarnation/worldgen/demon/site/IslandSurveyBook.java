package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/** A frozen set of three addresses per award, backed by the owner's actual survey observations.
 * No wall plaque, shared container or aggregate diary bit can stand in for these observations.
 * Preserve extension fields. An invalid record never becomes a new, payable first visit. */
final class IslandSurveyBook {
    static final String ROOT = "island_rewards_1";
    private static final String ISLANDS = "completed";
    private static final String FIRST = "first";
    private static final String SELECTED = "selected";

    private final IslandDiscoveryData data;
    private final CompoundTag stored;
    // Validate the complete saved order once per loaded reader. New rows only append.
    private final java.util.Map<String, Boolean> validOrder = new java.util.HashMap<>();

    IslandSurveyBook(IslandDiscoveryData data, CompoundTag stored) {
        this.data = data;
        this.stored = stored;
    }

    record Award(UUID world, UUID player, String key, int mark, int order, boolean first) {}

    private static String ownerKey(UUID world, UUID player) { return world + "/" + player; }
    static String key(DemonAtlas.Island island) {
        return DemonAtlas.VERSION + "/" + island.col() + "/" + island.row();
    }

    private @Nullable CompoundTag book(UUID world, UUID player) {
        if (!data.surveysReadable() || !stored.contains(ROOT, Tag.TAG_COMPOUND)) return null;
        var players = stored.getCompound(ROOT);
        String who = ownerKey(world, player);
        if (!players.contains(who, Tag.TAG_COMPOUND)) return null;
        var book = players.getCompound(who);
        if (!book.contains(FIRST, Tag.TAG_STRING) || !book.contains(ISLANDS, Tag.TAG_COMPOUND)
                || !book.contains(SELECTED, Tag.TAG_STRING)) return null;
        var islands = book.getCompound(ISLANDS);
        String first = book.getString(FIRST);
        if (!islands.contains(first, Tag.TAG_COMPOUND) || !islands.contains(book.getString(SELECTED), Tag.TAG_COMPOUND)
                || islands.getCompound(first).getInt("order") != 1
                || !validOrder.computeIfAbsent(who, ignored -> consistent(islands))) return null;
        return book;
    }

    private static boolean consistent(CompoundTag islands) {
        var seen = new java.util.BitSet(islands.size());
        for (var id : islands.getAllKeys()) {
            if (!islands.contains(id, Tag.TAG_COMPOUND)) return false;
            var row = islands.getCompound(id);
            int k = row.getInt("order");
            if (!row.contains("order", Tag.TAG_INT) || k <= 0 || k > islands.size() || seen.get(k - 1)) return false;
            seen.set(k - 1);
        }
        return true;
    }

    /** Check a compact appearance against this world's atlas. No chunk or landmark creation. */
    static boolean matchesAtlas(DemonAtlas atlas, Award award) {
        if (atlas == null || award == null) return false;
        var components = award.key().split("/", 4);
        if (components.length != 3) return false;
        try {
            int x = Integer.parseInt(components[1]), z = Integer.parseInt(components[2]);
            var island = x == 0 && z == 0 ? atlas.main() : atlas.wild(x, z).orElse(null);
            return island != null && key(island).equals(award.key()) && CoastMark.of(island) == award.mark();
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    /** A server-produced address group, always for exactly one island and one reader. */
    private boolean qualifies(UUID world, UUID player, DemonAtlas.Island island, List<Site> core) {
        if (core == null || core.size() != 3 || island == null || !CoastMark.valid(CoastMark.of(island))
                || island.story() != (island.col() == 0 && island.row() == 0)) return false;
        var addresses = new HashSet<BlockPos>();
        var names = new HashSet<String>();
        for (var site : core) {
            if (site == null || site.main() != island.story() || site.islandColumn() != island.col()
                    || site.islandRow() != island.row() || !names.add(site.id()) || !addresses.add(site.origin())
                    || !data.observed(world, player, site)) return false;
            double dx = (double) site.origin().getX() - island.x(), dz = (double) site.origin().getZ() - island.z();
            double radius = island.radius() + 32.0;
            if (dx * dx + dz * dz > radius * radius) return false;
        }
        return true;
    }

    boolean register(UUID world, UUID player, DemonAtlas.Island island, List<Site> core) {
        if (!qualifies(world, player, island, core)
                || stored.contains(ROOT) && !stored.contains(ROOT, Tag.TAG_COMPOUND)) return false;
        var players = stored.getCompound(ROOT);
        String who = ownerKey(world, player), id = key(island);
        var book = book(world, player);
        if (book == null) {
            if (players.contains(who)) return false;
            book = new CompoundTag();
            book.putString(FIRST, id);
            book.put(ISLANDS, new CompoundTag());
        }
        var islands = book.getCompound(ISLANDS);
        if (islands.contains(id)) {
            var prior = award(book, world, player, id);
            if (prior == null || prior.mark() != CoastMark.of(island)
                    || !matches(islands.getCompound(id), core)) return false;
            if (book.getString(SELECTED).equals(id)) return true;
        } else {
            var receipt = new CompoundTag();
            receipt.putInt("order", islands.size() + 1);
            receipt.putInt("mark", CoastMark.of(island));
            for (int n = 0; n < core.size(); n++) {
                receipt.putString("kind" + n, core.get(n).id());
                receipt.putLong("origin" + n, core.get(n).origin().asLong());
            }
            islands.put(id, receipt);
        }
        book.putString(SELECTED, id);
        players.put(who, book);
        stored.put(ROOT, players);
        data.setDirty();
        return true;
    }

    private static boolean matches(CompoundTag row, List<Site> core) {
        for (int n = 0; n < 3; n++)
            if (!core.get(n).id().equals(row.getString("kind" + n))
                    || row.getLong("origin" + n) != core.get(n).origin().asLong()) return false;
        return true;
    }
    private @Nullable Award award(CompoundTag book, UUID world, UUID player, String id) {
        var all = book.getCompound(ISLANDS);
        if (!all.contains(id, Tag.TAG_COMPOUND)) return null;
        var row = all.getCompound(id);
        if (!row.contains("mark", Tag.TAG_INT) || !row.contains("order", Tag.TAG_INT)) return null;
        int mark = row.getInt("mark"), order = row.getInt("order");
        boolean first = book.getString(FIRST).equals(id);
        if (!CoastMark.valid(mark) || order < 1 || order > all.size()
                || first != (order == 1)) return null;
        String[] parts = id.split("/", 4);
        if (parts.length != 3 || !parts[0].equals(Integer.toString(DemonAtlas.VERSION))) return null;
        try {
            int col = Integer.parseInt(parts[1]), r = Integer.parseInt(parts[2]);
            boolean main = col == 0 && r == 0;
            if (!id.equals(DemonAtlas.VERSION + "/" + col + "/" + r) || main != ((mark & 0x40000000) != 0)) return null;
            var names = new HashSet<String>();
            var origins = new HashSet<Long>();
            for (int n = 0; n < 3; n++) {
                String name = row.getString("kind" + n);
                long origin = row.getLong("origin" + n);
                if (!row.contains("origin" + n, Tag.TAG_LONG) || IslandDiscovery.Scene.named(name) == null
                        || !names.add(name) || !origins.add(origin)
                        || !data.observed(world, player, new Site(DemonAtlas.VERSION, main, col, r, name, BlockPos.of(origin))))
                    return null;
            }
            return new Award(world, player, id, mark, order, first);
        } catch (IllegalArgumentException corrupt) {
            return null;
        }
    }

    @Nullable DemonAtlas.Island mostRecent(UUID world, UUID player, DemonAtlas atlas) {
        var book = book(world,player);
        if (book == null) return null;
        Award latest = null;
        for (var id : book.getCompound(ISLANDS).getAllKeys()) {
            var row = award(book,world,player,id);
            if (matchesAtlas(atlas,row) && (latest == null || row.order() > latest.order())) latest = row;
        }
        if (latest == null) return null;
        var cell = ChartMemory.Cell.parse(latest.key().substring(latest.key().indexOf('/')+1));
        return cell == null ? null : cell.resolve(atlas);
    }

    /** Use this reader's three recorded facts, never scan the world for previously completed islands. */
    List<Site> finishedSites(UUID world, UUID player, DemonAtlas.Island island) {
        var book = book(world,player);
        if (book == null || forIsland(world,player,island) == null) return List.of();
        var row = book.getCompound(ISLANDS).getCompound(key(island));
        var result = new java.util.ArrayList<Site>(3);
        for (int n=0; n<3; n++) result.add(new Site(DemonAtlas.VERSION,island.story(),island.col(),island.row(),
                row.getString("kind"+n),BlockPos.of(row.getLong("origin"+n))));
        return List.copyOf(result);
    }

    @Nullable Award forIsland(UUID world, UUID player, DemonAtlas.Island island) {
        var book = book(world, player);
        var award = book == null ? null : award(book, world, player, key(island));
        return award != null && award.mark() == CoastMark.of(island) ? award : null;
    }

    void revisit(UUID world, UUID player, DemonAtlas.Island island) {
        if (forIsland(world, player, island) == null) return;
        var record = book(world, player);
        if (record == null || record.getString(SELECTED).equals(key(island))) return;
        record.putString(SELECTED, key(island));
        data.setDirty();
    }

    @Nullable Award oldest(UUID world, UUID player, SurveyClaims claims) {
        var book = book(world, player);
        if (book == null) return null;
        Award earliest = null;
        var entries = book.getCompound(ISLANDS);
        for (String id : entries.getAllKeys()) {
            var next = award(book, world, player, id);
            if (next == null || claims.status(next) == SurveyClaims.Status.PAID) continue;
            if (earliest == null || next.order() < earliest.order()) earliest = next;
        }
        return earliest;
    }

    @Nullable Award selection(UUID world, UUID player) {
        var book = book(world, player);
        return book == null ? null : award(book, world, player, book.getString(SELECTED));
    }

    int selected(UUID world, UUID player) {
        var chosen = selection(world, player);
        return chosen == null ? 0 : chosen.mark();
    }

    boolean select(UUID world, UUID player, int mark) {
        return select(world, player, mark, candidate -> true);
    }

    boolean select(UUID world, UUID player, int mark, java.util.function.Predicate<Award> allowed) {
        if (!CoastMark.valid(mark)) return false;
        var book = book(world, player);
        if (book == null) return false;
        String match = null;
        var all = book.getCompound(ISLANDS);
        for (var id : all.getAllKeys()) {
            if (all.getCompound(id).getInt("mark") != mark || award(book, world, player, id) == null) continue;
            if (match != null) return false; // A portable decoration cannot disambiguate equal silhouettes.
            match = id;
        }
        if (match == null || !allowed.test(award(book, world, player, match))) return false;
        if (!book.getString(SELECTED).equals(match)) {
            book.putString(SELECTED, match);
            data.setDirty();
        }
        return true;
    }

    boolean current(UUID world, UUID player, Award expected) {
        var book = book(world, player);
        return book != null && expected != null && expected.equals(award(book, world, player, expected.key()));
    }
}
