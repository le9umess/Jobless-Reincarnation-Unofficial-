package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Scene;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.jetbrains.annotations.Nullable;

/** The two observed halves are a personal record, independent of the shared chunk receipts. */
final class IslandDiscoveryData extends SavedData {
    static final String NAME = "jobless_island_discoveries";
    static final Factory<IslandDiscoveryData> FACTORY = new Factory<>(IslandDiscoveryData::new, IslandDiscoveryData::load);
    private static final int FORMAT = 1;
    private static final int BOTH_HALVES = 3;

    enum Change { UNAVAILABLE, ALREADY_SEEN, HALF, COMPLETE }

    // A derived index, never a second source of permissions. Rebuild once per loaded SavedData.
    private record Learner(UUID world, UUID player, int version) {}
    private record Pattern(boolean main, int column, int row) {}
    private final Map<Learner, Set<Pattern>> learned = new HashMap<>();
    // Each actual site stays distinct in the save. The wire needs only six kinds for this reader.
    private static final String SCENES = "survey_1";
    private final Map<Learner, EnumSet<Scene>> scenes = new HashMap<>();
    private final CompoundTag stored;
    private final CompoundTag visits;
    private final boolean readable;
    private final IslandSurveyBook book;
    private final Map<Learner, Map<ChartMemory.Cell, Map<Scene,Site>>> points = new HashMap<>();
    private final ChartMemory chart;

    ChartMemory chart() { return chart; }

    Map<ChartMemory.Cell, Map<Scene,Site>> observedIslands(UUID world, UUID owner) {
        return java.util.Collections.unmodifiableMap(points.getOrDefault(
                new Learner(world,owner,DemonAtlas.VERSION),Map.of()));
    }

    IslandDiscoveryData() {
        stored = new CompoundTag();
        stored.putInt("format", FORMAT);
        visits = new CompoundTag();
        stored.put("visits", visits);
        readable = true;
        book = new IslandSurveyBook(this, stored);
        chart = new ChartMemory(this, stored);
    }

    private IslandDiscoveryData(CompoundTag tag) {
        stored = tag.copy();
        book = new IslandSurveyBook(this, stored);
        chart = new ChartMemory(this, stored);
        readable = stored.contains("format", Tag.TAG_INT) && stored.getInt("format") == FORMAT
                && stored.contains("visits", Tag.TAG_COMPOUND);
        visits = readable ? stored.getCompound("visits") : new CompoundTag();
        for (String name : visits.getAllKeys()) {
            if (read(name) == BOTH_HALVES) index(name);
        }
        if (readable && stored.contains(SCENES, Tag.TAG_COMPOUND)) {
            var entries = stored.getCompound(SCENES);
            for (var name : entries.getAllKeys()) {
                if (read(entries, name) == BOTH_HALVES) indexScene(name);
            }
        }
    }

    static IslandDiscoveryData load(CompoundTag tag, HolderLookup.Provider registries) {
        return new IslandDiscoveryData(tag);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        // Includes unknown fields and entries, even if this version cannot interpret them.
        return stored.copy();
    }

    /**
     * Storage.get returns null both for a first visit and for a failed read.
     * Only the former may initialize a replacement. An unreadable record stays untouched.
     */
    static @Nullable IslandDiscoveryData forObservation(DimensionDataStorage storage, Path directory) {
        Path path = directory.resolve(NAME + ".dat");
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return null;
        boolean missing = Files.notExists(path, LinkOption.NOFOLLOW_LINKS);
        if (!missing && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
        var record = storage.get(FACTORY, NAME);
        if (record != null) return record;
        if (!missing || !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        return storage.computeIfAbsent(FACTORY, NAME);
    }

    private void index(String name) {
        // Format 1 uses the exact canonical key below. UUID.fromString alone accepts shortened UUIDs.
        String[] parts = name.split("/", 9);
        if (parts.length != 8 || !parts[6].equals("ruins")) return;
        try {
            UUID world = UUID.fromString(parts[0]);
            UUID owner = UUID.fromString(parts[1]);
            Site site = new Site(Integer.parseInt(parts[2]), parts[3].equals("main"),
                    Integer.parseInt(parts[4]), Integer.parseInt(parts[5]), parts[6],
                    BlockPos.of(Long.parseLong(parts[7])));
            if (!key(world, owner, site).equals(name) || site.layoutVersion() != DemonAtlas.VERSION) return;
            int col = site.islandColumn(), row = site.islandRow();
            if (site.main() != (col == 0 && row == 0)) return;
            learned.computeIfAbsent(new Learner(world, owner, site.layoutVersion()), ignored -> new HashSet<>())
                    .add(new Pattern(site.main(), col, row));
        } catch (IllegalArgumentException malformed) {
            // Leave opaque records intact. One malformed entry must not affect other owners.
        }
    }

    private void indexScene(String name) {
        String[] part = name.split("/", 9);
        if (part.length != 8) return;
        var kind = Scene.named(part[6]);
        if (kind == null) return;
        try {
            var world = UUID.fromString(part[0]);
            var owner = UUID.fromString(part[1]);
            var point = new Site(Integer.parseInt(part[2]), part[3].equals("main"), Integer.parseInt(part[4]),
                    Integer.parseInt(part[5]), part[6], BlockPos.of(Long.parseLong(part[7])));
            if (!valid(point) || !key(world, owner, point).equals(name)) return;
            if (kind == Scene.RUINS && !completed(world, owner, point)) return;
            var learner = new Learner(world, owner, point.layoutVersion());
            scenes.computeIfAbsent(learner, unused -> EnumSet.noneOf(Scene.class)).add(kind);
            var cell = new ChartMemory.Cell(point.islandColumn(),point.islandRow());
            points.computeIfAbsent(learner, unused -> new java.util.LinkedHashMap<>())
                    .computeIfAbsent(cell, unused -> new java.util.EnumMap<>(Scene.class)).put(kind,point);
        } catch (IllegalArgumentException malformed) {
            // Ignore the isolated entry without discarding it or granting a fact.
        }
    }

    private static boolean valid(Site site) {
        return site.layoutVersion() == DemonAtlas.VERSION && site.main() == (site.islandColumn() == 0 && site.islandRow() == 0)
                && site.origin().getY() >= -64 && site.origin().getY() < 320;
    }

    Set<Scene> memories(UUID world, UUID owner) {
        var earned = scenes.get(new Learner(world, owner, DemonAtlas.VERSION));
        return earned == null ? Set.of() : Set.copyOf(earned);
    }

    private boolean usableScenes() { return !stored.contains(SCENES) || stored.contains(SCENES, Tag.TAG_COMPOUND); }

    boolean surveysReadable() { return readable && usableScenes(); }

    /** Read only this exact current-generation survey. Old craft receipts are not scene observations. */
    boolean needsSurvey(UUID world, UUID owner, Site site, @Nullable Half half) {
        if (!surveysReadable() || !valid(site) || Scene.named(site.id()) == null) return false;
        String name = key(world, owner, site);
        int seen = read(stored.getCompound(SCENES), name);
        if (!site.id().equals("ruins")) return half == null && seen == 0;
        int prior = read(name);
        return half != null && seen >= 0 && prior >= 0 && (seen & prior) == seen && (seen & half.bit) == 0;
    }

    boolean observed(UUID world, UUID owner, Site site) {
        if (!surveysReadable() || !valid(site) || Scene.named(site.id()) == null) return false;
        return read(stored.getCompound(SCENES), key(world, owner, site)) == BOTH_HALVES
                && (!site.id().equals("ruins") || completed(world, owner, site));
    }

    boolean recordSurvey(UUID world, UUID owner, DemonAtlas.Island island, java.util.List<Site> core) {
        return book.register(world, owner, island, core);
    }

    int selected(UUID world, UUID owner) { return book.selected(world, owner); }
    boolean select(UUID world, UUID owner, int mark) { return book.select(world, owner, mark); }
    IslandSurveyBook rewards() { return book; }

    /** Successful real-world inspection of a verified, current, non-ruin site. */
    Change visit(UUID world, UUID owner, Site site, SurveyEvidence.Origin origin) {
        var kind = Scene.named(site.id());
        if (!readable || !usableScenes() || !valid(site) || origin != SurveyEvidence.Origin.CURRENT
                || kind == null || kind == Scene.RUINS) return Change.UNAVAILABLE;
        String name = key(world, owner, site);
        var entries = stored.getCompound(SCENES);
        int prior = read(entries, name);
        if (prior == BOTH_HALVES) return Change.ALREADY_SEEN;
        if (prior != 0) return Change.UNAVAILABLE;
        writeScene(entries, name, BOTH_HALVES);
        return Change.COMPLETE;
    }

    private void writeScene(CompoundTag entries, String name, int mask) {
        entries.putByte(name, (byte)mask);
        stored.put(SCENES, entries);
        if (mask == BOTH_HALVES) indexScene(name);
        setDirty();
    }

    boolean knowsRuinCraft(UUID world, UUID owner, String shortId) {
        return ("fossil_chisel".equals(shortId) || "trail_boots".equals(shortId))
                && learned.containsKey(new Learner(world, owner, DemonAtlas.VERSION));
    }

    boolean knowsIslandPattern(UUID world, UUID owner, int layoutVersion, boolean main, int column, int row) {
        var patterns = learned.get(new Learner(world, owner, layoutVersion));
        return patterns != null && patterns.contains(new Pattern(main, column, row));
    }

    boolean completed(UUID world, UUID owner, Site site) {
        return readable && read(key(world, owner, site)) == BOTH_HALVES;
    }

    /**
     * Format 1 already promised an owner the two designs on completing an existing half.
     * Later readers of an old ruin may still read both lines, but their observations
     * never enter visits or its derived craft index. A mixed ruin grants nothing.
     */
    Change examine(UUID world, UUID owner, Site site, Half half, SurveyEvidence.Origin origin) {
        if (!readable || !valid(site) || !site.id().equals("ruins")
                || origin == null || origin == SurveyEvidence.Origin.UNKNOWN) return Change.UNAVAILABLE;
        String name = key(world, owner, site);
        int prior = read(name);
        if (prior < 0) return Change.UNAVAILABLE;
        if (origin == SurveyEvidence.Origin.CURRENT) {
            if (!usableScenes()) return Change.UNAVAILABLE;
            // A v1 personal craft receipt cannot stand in for a new landmark visit.
            var entries = stored.getCompound(SCENES);
            int seen = read(entries, name);
            if (seen < 0 || (seen & prior) != seen) return Change.UNAVAILABLE;
            var outcome = observe(world, owner, site, half);
            if (outcome == Change.UNAVAILABLE || (seen & half.bit) != 0) return outcome;
            int after = seen | half.bit;
            writeScene(entries, name, after);
            // Completing an older craft and personally inspecting two current seals are distinct events.
            if (after == BOTH_HALVES) return Change.COMPLETE;
            return Change.HALF;
        }
        if (origin == SurveyEvidence.Origin.LEGACY && prior != 0) return observe(world, owner, site, half);
        if (prior == BOTH_HALVES) return Change.ALREADY_SEEN;

        // A later visit, restart or second click must not turn a text-only half into an old entitlement.
        String field = "ruin_notes";
        if (stored.contains(field) && !stored.contains(field, Tag.TAG_COMPOUND)) return Change.UNAVAILABLE;
        var notes = stored.getCompound(field);
        int mask = read(notes, name);
        if (mask < 0) return Change.UNAVAILABLE;
        if ((mask & half.bit) != 0) return Change.ALREADY_SEEN;
        notes.putByte(name, (byte)(mask | half.bit));
        stored.put(field, notes);
        setDirty();
        return (mask | half.bit) == BOTH_HALVES ? Change.COMPLETE : Change.HALF;
    }

    Change observe(UUID world, UUID owner, Site site, Half half) {
        if (!readable) return Change.UNAVAILABLE;
        String key = key(world, owner, site);
        int before = read(key);
        if (before < 0) return Change.UNAVAILABLE;
        if ((before & half.bit) != 0) return Change.ALREADY_SEEN;

        int after = before | half.bit;
        visits.putByte(key, (byte) after);
        if (after == BOTH_HALVES) index(key);
        setDirty();
        return after == BOTH_HALVES ? Change.COMPLETE : Change.HALF;
    }

    private int read(String key) { return read(visits, key); }

    private static int read(CompoundTag records, String key) {
        if (!records.contains(key)) return 0;
        if (!records.contains(key, Tag.TAG_BYTE)) return -1;
        int mask = records.getByte(key);
        return mask >= 1 && mask <= BOTH_HALVES ? mask : -1;
    }

    private static String key(UUID world, UUID owner, Site site) {
        return world + "/" + owner + "/" + site.layoutVersion() + "/" + (site.main() ? "main" : "wild") + "/"
                + site.islandColumn() + "/" + site.islandRow() + "/" + site.id() + "/" + site.origin().asLong();
    }
}
