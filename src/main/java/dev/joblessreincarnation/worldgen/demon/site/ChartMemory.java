package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/** A display cursor and a navigation hint, never a discovery or an entitlement.
 * Old saves continue to use their original survey rows and claim format. */
final class ChartMemory {
    private static final String ROOT = "personal_chart_1";
    private final IslandDiscoveryData data;
    private final CompoundTag root;

    record Cell(int col, int row) {
        static Cell of(Island island) { return new Cell(island.col(), island.row()); }
        @Nullable Island resolve(DemonAtlas atlas) {
            return col == 0 && row == 0 ? atlas.main() : atlas.wild(col,row).orElse(null);
        }
        String key() { return col + "/" + row; }
        static @Nullable Cell parse(String value) {
            String[] parts = value.split("/",3);
            if (parts.length != 2) return null;
            try {
                var cell = new Cell(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]));
                return cell.key().equals(value) ? cell : null;
            } catch (IllegalArgumentException malformed) { return null; }
        }
    }

    ChartMemory(IslandDiscoveryData data, CompoundTag root) {
        this.data = data;
        this.root = root;
    }

    private @Nullable CompoundTag page(UUID world, UUID player, boolean create) {
        if (!data.surveysReadable() || root.contains(ROOT) && !root.contains(ROOT, Tag.TAG_COMPOUND)) return null;
        var readers = root.getCompound(ROOT);
        String key = world + "/" + player + "/" + DemonAtlas.VERSION;
        if (readers.contains(key, Tag.TAG_COMPOUND)) return readers.getCompound(key);
        if (!create || readers.contains(key)) return null;
        var page = new CompoundTag();
        readers.put(key,page);
        root.put(ROOT,readers);
        data.setDirty();
        return page;
    }

    boolean routeUnavailable(UUID world, UUID player) {
        var page = page(world,player,false);
        return page != null && page.contains("unavailable", Tag.TAG_BYTE) && page.getByte("unavailable") == 1;
    }

    void unavailable(UUID world, UUID player) {
        var page = page(world,player,true);
        if (page == null || page.contains("unavailable")) return;
        page.putBoolean("unavailable",true);
        data.setDirty();
    }

    void inspected(UUID world, UUID player, Island island) {
        var page = page(world,player,true);
        if (page == null) return;
        var key = Cell.of(island).key();
        if (!key.equals(page.getString("last"))) {
            page.putString("last",key);
            data.setDirty();
        }
        if (page.contains("order") && !page.contains("order", Tag.TAG_COMPOUND)) return;
        var order = page.getCompound("order");
        if (order.contains(key)) return;
        order.putInt(key,order.size()+1);
        page.put("order",order);
        data.setDirty();
    }

    int order(UUID world, UUID player, Cell cell) {
        var page = page(world,player,false);
        if (page == null) return Integer.MAX_VALUE;
        var order = page.getCompound("order");
        String key = cell.key();
        int n = order.getInt(key);
        return order.contains(key,Tag.TAG_INT) && n > 0 && n <= order.size() ? n : Integer.MAX_VALUE;
    }

    @Nullable Cell last(UUID world, UUID player) {
        var page = page(world,player,false);
        return page == null ? null : Cell.parse(page.getString("last"));
    }

    /** A non-target completion never rolls the arrow. Even a negative search is remembered. */
    boolean advance(UUID world, UUID player, Island completed, Supplier<@Nullable Island> choose) {
        if (data.rewards().forIsland(world,player,completed) == null) return false;
        var page = page(world,player,true);
        if (page == null) return false;
        String key = Cell.of(completed).key();
        if (page.contains("route")) {
            if (!page.contains("route",Tag.TAG_COMPOUND)) return false;
            var current = page.getCompound("route");
            if (current.getString("source").equals(key) || current.contains("target")
                    && !key.equals(current.getString("target"))) return false;
        }
        var next = choose.get();
        var route = new CompoundTag();
        route.putString("source",key);
        if (next != null) {
            if (next.story() || next.equals(completed) || data.rewards().forIsland(world,player,next) != null)
                throw new IllegalArgumentException("Navigation target must be an unfinished outlying island");
            route.putString("target",Cell.of(next).key());
        }
        page.put("route",route);
        data.setDirty();
        return next != null;
    }

    boolean routed(UUID world, UUID player) {
        var page = page(world,player,false);
        return page != null && page.contains("route");
    }

    @Nullable Island target(UUID world, UUID player, DemonAtlas atlas) {
        var page = page(world,player,false);
        if (page == null) return null;
        var route = page.getCompound("route");
        var from = Cell.parse(route.getString("source"));
        var to = Cell.parse(route.getString("target"));
        if (from == null || to == null || Math.abs((long)from.col - to.col) > 6
                || Math.abs((long)from.row - to.row) > 6) return null;
        var start = from.resolve(atlas);
        var dest = to.resolve(atlas);
        return start != null && dest != null && !dest.story() && data.rewards().forIsland(world,player,start) != null
                && data.rewards().forIsland(world,player,dest) == null ? dest : null;
    }
}
