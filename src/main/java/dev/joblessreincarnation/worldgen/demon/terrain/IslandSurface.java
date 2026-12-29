package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches;
import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.nbt.CompoundTag;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

/** A generation context is published once, after the world identity is admitted.
 * The story never gates terrain. No geometry here consults the time, opened
 * containers, player state, loaded neighbours or the current border. */
public final class IslandSurface {
    private final DemonAtlas atlas;
    private final UUID worldId;
    private final boolean structures;
    private final Area main;
    private final AtomicReferenceArray<Area> cache = new AtomicReferenceArray<>(32);

    public IslandSurface(DemonAtlas atlas, boolean structures, UUID worldId) {
        this.worldId = worldId;
        this.atlas = atlas;
        this.structures = structures;
        main = new Area(atlas.main());
        home = new Habitat(main.terrain,null);
        treantMargins = new StoneTreantHabitat.Margins(atlas, main.terrain);
    }
    public DemonAtlas atlas() { return atlas; }

    private boolean treantWarmup;
    private long mainRetryAfter;
    private final StoneTreantHabitat.Margins treantMargins;

    // Keep only the immutable terrain, sites and cave footprint for each occupied island. The 32-slot
    // terrain cache can evict or rebuild its heavyweight entries without changing this view.
    private static final int MAX_WARMING = 2;
    private static final int RETRY_POLLS = 10;
    private final Set<DemonAtlas.Island> warming = new HashSet<>();
    private final Map<DemonAtlas.Island, Long> retryAfter = new HashMap<>();
    private Set<DemonAtlas.Island> wanted = Set.of();
    private long poll;
    private volatile Map<DemonAtlas.Island, Habitat> ready = Map.of();
    private final Habitat home;

    final class Habitat {
        private final IslandTerrain terrain;
        private final List<IslandSites.Site> sites;
        private final @Nullable IslandSites.Site den;
        private final @Nullable IslandCaves.Footprint cave;

        private Habitat(IslandTerrain terrain, @Nullable Land layout) {
            this.terrain = terrain;
            sites = layout == null ? List.of() : layout.sites.exclusions();
            den = layout == null ? null : layout.sites.all().stream()
                    .filter(s -> s.kind() == IslandSites.Kind.DEN).findFirst().orElse(null);
            // A cave exists even when its structures are disabled. Resolve its geometry here,
            // never from a spawn attempt or the AI checking a single step.
            cave = layout == null ? null : layout.caves.surveyBounds().orElse(null);
        }

        IslandTerrain terrain() { return terrain; }
        DemonAtlas.Island island() { return terrain.island(); }
        boolean story() { return island().story(); }
        boolean contains(int x, int z) {
            // The maximum radial shore factor is 1.0. Padded habitat disks cannot overlap.
            // Each species still checks the actual, irregular coast in every occupied column.
            return inside(island(), x, z, island().radius());
        }
        boolean inBand(int x, int z) {
            return story() ? StoneTreantHabitat.inBand(atlas, x, z) : contains(x,z);
        }
        boolean awayFromDen(int x, int z) {
            if (story()) return CoyoteHabitat.outsideDen(coyoteDen(), x, z);
            return contains(x,z) && (den == null || CoyoteHabitat.outsideDen(den,x,z));
        }
        boolean outsideSites(int x, int z) {
            if (story()) return StoneTreantHabitat.Margins.outsideSites(IslandSurface.this,x,z);
            if (!contains(x,z)) return false;
            int gap = StoneTreantHabitat.SITE_BUFFER;
            if (cave != null && cave.near(x,z,gap)) return false;
            for (var site : sites) {
                int r = site.radius()+gap;
                if (Math.abs(x-site.x()) <= r && Math.abs(z-site.z()) <= r) return false;
            }
            return true;
        }
        boolean trailClear(int x, int z) { return story() ? coyoteTrailClear(x,z) : contains(x,z); }
        boolean marginsClear(int x, int z) { return story() ? treantMarginsClear(x,z) : outsideSites(x,z); }
    }

    /** Read-only. Absence, cold layout and a fully surveyed island with no den are distinct. */
    @Nullable Habitat habitat(int x, int z) {
        if (inside(main.island,x,z,main.island.radius())) return main.land == null ? null : home;
        var snapshot = ready;
        if (snapshot.isEmpty()) return null;
        var island = atlas.at(x,z).orElse(null);
        if (island == null || island.story()) return null;
        var place = snapshot.get(island);
        return place != null && place.contains(x,z) ? place : null;
    }

    /** Worker or detached survey only. Never hold the publication lock while building terrain. */
    boolean prepareHabitat(DemonAtlas.Island island) {
        if (island.story()) return island.equals(atlas.main()) && (main.land != null || prepareSettlement());
        return surveyHabitat(island, false);
    }

    private boolean surveyHabitat(DemonAtlas.Island island, boolean online) {
        if (!island.equals(atlas.wild(island.col(),island.row()).orElse(null))) return false;
        if (ready.containsKey(island)) return true;
        var region = area(island);
        var result = new Habitat(region.terrain, region.features());
        synchronized (warming) {
            if (online && !wanted.contains(island)) return false;
            if (!ready.containsKey(island)) {
                var map = new LinkedHashMap<>(ready);
                map.put(island, result);
                ready = Collections.unmodifiableMap(map);
            }
        }
        return true;
    }

    /** Keep the lightweight views only for occupied islands. A pending job
     * cannot publish after everyone has left. A repeat failure yields its slot for ten polls. */
    void prepareExploration(Set<DemonAtlas.Island> nearby, Executor worker) {
        synchronized (warming) {
            ++poll;
            wanted = Set.copyOf(nearby);
            retryAfter.keySet().retainAll(wanted);
            if (!wanted.containsAll(ready.keySet())) {
                var map = new LinkedHashMap<>(ready);
                map.keySet().retainAll(wanted);
                ready = Collections.unmodifiableMap(map);
            }
        }
        int started = 0;
        for (var island : nearby) {
            if (island.story() || ready.containsKey(island)) continue;
            synchronized (warming) {
                if (warming.size() >= MAX_WARMING || started >= MAX_WARMING) break;
                if (ready.containsKey(island) || retryAfter.getOrDefault(island, 0L) > poll
                        || !warming.add(island)) continue;
            }
            try {
                ++started;
                worker.execute(() -> {
                    try {
                        synchronized (warming) {
                            if (!wanted.contains(island)) return;
                        }
                        surveyHabitat(island, true);
                    } catch (RuntimeException problem) {
                        defer(island);
                        dev.joblessreincarnation.JoblessReincarnation.LOGGER.warn(
                                "Exploration habitat survey failed for cell {},{}", island.col(),island.row(),problem);
                    } finally {
                        synchronized (warming) { warming.remove(island); }
                    }
                });
            } catch (RejectedExecutionException stopped) {
                defer(island);
                synchronized (warming) { warming.remove(island); }
            }
        }
    }

    private void defer(DemonAtlas.Island island) {
        synchronized (warming) {
            if (wanted.contains(island)) retryAfter.put(island,poll+RETRY_POLLS);
        }
    }

    void prepareTreantTerrain(Executor worker) {
        if (main.land != null) return;
        synchronized (warming) {
            if (main.land != null || treantWarmup || poll < mainRetryAfter) return;
            treantWarmup = true;
        }
        try {
            worker.execute(() -> {
                try { prepareSettlement(); }
                finally { finishMainSurvey(); }
            });
        } catch (RejectedExecutionException stopped) {
            // Server shutdown. Never rebuild terrain synchronously on a rejected submission.
            finishMainSurvey();
        }
    }

    private void finishMainSurvey() {
        synchronized (warming) {
            if (main.land == null) mainRetryAfter = poll+RETRY_POLLS;
            treantWarmup = false;
        }
    }

    // Habitat checks must not call Area.features() or sites() on a cold, restored island.
    boolean treantWorld(DemonAtlas expected, UUID id) {
        return expected == atlas && id.equals(worldId);
    }

    @Nullable IslandTerrain treantTerrain() {
        return main.land == null ? null : main.terrain;
    }

    boolean treantMarginsClear(int x, int z) {
        return main.land != null && treantMargins.clear(this, x, z);
    }

    // Consult only the already-published story-island layout. No construction or new tickets.
    @Nullable IslandSites.Site coyoteDen() {
        var ready = main.land;
        if (ready == null) return null;
        for (var site : ready.sites.all()) if (site.kind() == IslandSites.Kind.DEN) return site;
        return null;
    }

    boolean coyoteTrailClear(int x, int z) {
        return main.land != null && treantMargins.trailClear(x, z);
    }

    boolean treantReserved(int x, int z) {
        var ready = main.land;
        // When structures are on, Land has already resolved the maintenance niche and its cave plan.
        return ready == null || ready.sites.reservedFull(x, z)
                || (ready.village != null && ready.village.reserved(x, z))
                || (structures && ready.caves.reserved(x, z));
    }

    /** A reopened world can have fully saved terrain while the in-memory plan is cold.
     * Prepare the immutable village layout off the main thread without reading any chunks. */
    public boolean prepareSettlement() {
        try {
            main.features();
            return settlement() != null;
        } catch (RuntimeException error) {
            dev.joblessreincarnation.JoblessReincarnation.LOGGER.error(
                    "Could not prepare the saved settlement in world {}", worldId, error);
            return false;
        }
    }

    /** A cached layout with no houses is not a destination. */
    public @Nullable BlockPos settlement() {
        var built = main.land;
        return built == null || built.village == null || built.village.doors().isEmpty()
                ? null : built.village.meeting();
    }

    /** Immutable survey only. Never build features or request a chunk from a story lookup. */
    @Nullable MigurdVillage preparedVillage() {
        var built = main.land;
        return built == null ? null : built.village;
    }

    private @Nullable MigurdVillage planVillage(IslandTerrain terrain) {
        if (!terrain.island().story()) return null;
        try {
            return new MigurdVillage(atlas, terrain);
        } catch (RuntimeException problem) {
            // A broken palette or a conversion error must not poison the main island's
            // feature cache. No partial write occurs in this constructor.
            dev.joblessreincarnation.JoblessReincarnation.LOGGER.error(
                    "Migurd unavailable at {} for world {}. Preserving the main trail without a village.",
                    atlas.marks().get(1), worldId, problem);
            return null;
        }
    }

    public List<IslandLandmarks.Footprint> footprints(int x, int z) {
        var local = near(x,z,0);
        if (local == null || !inside(local.island,x,z,local.island.radius()+32)) return List.of();
        return local.features().landmarks.footprints();
    }

    /** Keep the small immutable survey projection separate from the 32 heavy terrain slots.
     * Two islands colliding in the terrain cache must not rebuild each other on every page turn. */
    public record ChartPlan(List<IslandDiscovery.Site> sites, @Nullable BlockPos entrance) {}
    private final LinkedHashMap<DemonAtlas.Island, ChartPlan> chartPlans =
            new LinkedHashMap<>(16,.75F,true);

    public ChartPlan chartPlan(UUID world, DemonAtlas.Island island) {
        if (!worldId.equals(world) || island == null || !island.equals(island.story() ? atlas.main()
                : atlas.wild(island.col(), island.row()).orElse(null))) return new ChartPlan(List.of(),null);
        synchronized (chartPlans) {
            var cached = chartPlans.get(island);
            if (cached != null) return cached;
        }
        var sites = surveySites(world,island);
        var entrance = sites.stream().anyMatch(s -> s.id().equals("mine")) ? chartEntrance(island) : null;
        var value = new ChartPlan(sites,entrance);
        synchronized (chartPlans) {
            if (chartPlans.size() >= 4096) chartPlans.pollFirstEntry();
            chartPlans.put(island,value);
        }
        return value;
    }

    /** The immutable plan is independent of which chunks were loaded at the last inspection. */
    public List<IslandDiscovery.Site> surveySites(
            UUID world, DemonAtlas.Island island) {
        if (!worldId.equals(world) || island == null || !island.equals(island.story() ? atlas.main()
                : atlas.wild(island.col(), island.row()).orElse(null))) return List.of();
        var land = area(island).features();
        var candidates = new java.util.ArrayList<IslandDiscovery.Site>();
        for (var fp : land.landmarks.footprints()) {
            if (fp.site().kind() != IslandSites.Kind.DEN)
                candidates.add(IslandDiscovery.Site.from(fp.site()));
        }
        var mine = land.caches.plannedMine();
        if (mine != null) candidates.add(mine);
        return List.copyOf(candidates);
    }

    public boolean structuresEnabled() { return structures; }

    /** No tickets or live block reads. The mine is surveyed at the lamp but approached at the cave lip. */
    public @Nullable BlockPos chartEntrance(DemonAtlas.Island island) {
        var features = area(island).features();
        if (features.caches.plannedMine() == null) return null;
        var mouths = features.caves.entrances();
        return mouths.isEmpty() ? null : mouths.getFirst();
    }

    /** Dry side of the actual, irregular coastline; atlas.at alone returns a padded square. */
    public @Nullable DemonAtlas.Island chartIsland(int x, int z) {
        var local = near(x,z,0);
        if (local == null) return null;
        var col = local.terrain.sample(x,z);
        return col.sea() || col.blend() <= 0 ? null : local.island;
    }

    public @Nullable IslandCaches caches(BlockPos pos) {
        var local = near(pos.getX(), pos.getZ(), 0);
        if (local == null || !inside(local.island, pos.getX(), pos.getZ(), local.island.radius() + 32)) return null;
        return local.features().caches;
    }

    private final class Area {
        final DemonAtlas.Island island;
        final IslandTerrain terrain;
        private volatile @Nullable IslandSites survey;
        private volatile @Nullable Land land;

        Area(DemonAtlas.Island island) {
            this.island = island;
            this.terrain = new IslandTerrain(atlas,island);
        }

        IslandSites sites() {
            var result = survey;
            if (result != null) return result;
            synchronized (this) {
                if (survey == null) survey = new IslandSites(atlas,terrain,structures);
                return survey;
            }
        }

        IslandTerrain.Column grade(int x, int z, IslandTerrain.Column c) {
            if (!island.story() || c.sea() || c.blend() == 0) return c;
            int y = sites().ground(x,z,c.ground());
            return y == c.ground() ? c : new IslandTerrain.Column(c.region(),y,false,false,c.blend(),false);
        }

        Land features() {
            Land value = land;
            if (value != null) return value;
            synchronized (this) {
                if (land == null) land = new Land(terrain,sites());
                return land;
            }
        }
    }

    private final class Land {
        final IslandSites sites;
        final IslandCaves caves;
        final IslandCaches caches;
        final IslandLandmarks landmarks;
        final IslandFlora flora;
        final @Nullable MigurdVillage village;
        Land(IslandTerrain terrain, IslandSites sites) {
            this.sites = sites;
            landmarks = new IslandLandmarks(atlas,terrain,sites);
            caves = new IslandCaves(atlas,terrain,sites);
            caches = new IslandCaches(worldId, atlas, terrain, landmarks, caves, structures);
            village = planVillage(terrain);
            flora = new IslandFlora(atlas, terrain, (x,z) -> {
                if (terrain.island().story()) {
                    if (RikarisuLayout.shoulder(atlas, x, z)) return true;
                    var centre = atlas.marks().get(1);
                    if (village != null ? village.reserved(x,z) : Math.abs((long)x - centre.x()) <= 110
                            && Math.abs((long)z - centre.z()) <= 96) return true;
                    for (var point : atlas.marks()) {
                        if (Math.abs(x-point.x()) <= 25 && Math.abs(z-point.z()) <= 25) return true;
                    }
                }
                return sites.reserved(x,z) || caves.reserved(x,z);
            });
        }
    }

    private Area area(DemonAtlas.Island island) {
        if (island.story()) return main;
        int key = (island.col()*11 + island.row()*23) & 31;
        Area value = cache.get(key);
        if (value != null && value.island.equals(island)) return value;
        synchronized (cache) {
            value = cache.get(key);
            if (value == null || !value.island.equals(island)) {
                value = new Area(island);
                cache.set(key,value);
            }
        }
        return value;
    }

    private @Nullable Area near(int x, int z, int pad) {
        var m = main.island;
        if (inside(m,x,z,m.reach()+pad)) return main;
        // Wild influence always ends >=512 columns before its cell edge.
        var wild = atlas.wild(DemonAtlas.column(x),DemonAtlas.row(z));
        if (wild.isEmpty()) return null;
        var w = wild.get();
        return inside(w,x,z,w.reach()+pad) ? area(w) : null;
    }

    private static boolean inside(DemonAtlas.Island i, int x, int z, int r) {
        double dx = (double)x - i.x(), dz = (double)z - i.z();
        return dx*dx + dz*dz <= (double)r*r;
    }

    /** A whole chunk is eligible for the dedicated NOISE pass only when all
     * four corners are inside the permanent ocean, before the outer blend. */
    private @Nullable Area interior(ChunkPos chunk, int margin) {
        var area = near(chunk.getMiddleBlockX(),chunk.getMiddleBlockZ(),12);
        if (area == null) return null;
        var i = area.island;
        int dx = Math.max(Math.abs(chunk.getMinBlockX()-i.x()),Math.abs(chunk.getMaxBlockX()-i.x()));
        int dz = Math.max(Math.abs(chunk.getMinBlockZ()-i.z()),Math.abs(chunk.getMaxBlockZ()-i.z()));
        int r = i.radius()+1280+margin;
        return dx*dx + dz*dz <= r*r ? area : null;
    }

    public @Nullable IslandTerrain.Column sample(int x,int z) {
        var area = near(x,z,0);
        if (area == null) return null;
        var c = area.terrain.sample(x,z);
        return c.blend() <= 0 ? null : area.grade(x,z,c);
    }

    public @Nullable IslandTerrain.Region region(int x,int z) {
        var area = near(x,z,0);
        if (area == null) return null;
        var c = area.terrain.sample(x,z);
        return c.blend() >= .5 ? c.region() : null;
    }

    public boolean controlled(ChunkPos p) { return interior(p,0) != null; }

    public boolean protect(BoundingBox box) {
        if (overlaps(main.island,box)) return true;
        int x1 = DemonAtlas.column(box.maxX()), z1 = DemonAtlas.row(box.maxZ());
        int x0 = DemonAtlas.column(box.minX()), z0 = DemonAtlas.row(box.minZ());
        if ((long)(x1-x0+1)*(z1-z0+1)>256) return true;
        for (int x=x0; x<=x1; x++) for (int z=z0; z<=z1; z++) {
            var next = atlas.wild(x,z);
            if (next.isPresent() && overlaps(next.get(),box)) return true;
        }
        return false;
    }
    private static boolean overlaps(DemonAtlas.Island island,BoundingBox box) {
        int r = island.radius()+1440;
        return island.distanceSquared(box.minX(),box.minZ(),box.maxX(),box.maxZ()) <= (double)r*r;
    }

    public @Nullable CompletableFuture<ChunkAccess> fill(ChunkAccess chunk) {
        var area = interior(chunk.getPos(),0);
        if (area == null) return null;
        if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.NOISE))
            return CompletableFuture.completedFuture(chunk);
        return CompletableFuture.supplyAsync(Util.wrapThreadWithTaskName("jobless_island_noise", () -> {
            IslandStrata.fill(atlas.seed(),area.terrain,area::grade,chunk);
            if (area.island.story()) RikarisuPlacement.prepared(atlas,chunk,worldId);
            return chunk;
        }),Util.backgroundExecutor());
    }

    public boolean needsBlend(ChunkPos pos) {
        return near(pos.getMiddleBlockX(),pos.getMiddleBlockZ(),12) != null && !controlled(pos);
    }

    public void blend(ChunkAccess chunk) {
        if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.NOISE)) return;
        var a = near(chunk.getPos().getMiddleBlockX(),chunk.getPos().getMiddleBlockZ(),12);
        if (a != null) IslandStrata.blend(atlas.seed(),a.terrain,chunk);
    }

    public NoiseColumn column(int x, int z, IslandTerrain.Column c, LevelHeightAccessor span,
                              @Nullable NoiseColumn natural) {
        return IslandStrata.column(atlas.seed(),x,z,c,span,natural);
    }

    public int height(int x, int z, IslandTerrain.Column c, LevelHeightAccessor span, Heightmap.Types type,
                      @Nullable NoiseColumn natural) {
        if (c.blend() >= 1) {
            int top = c.sea() && type.isOpaque().test(Blocks.WATER.defaultBlockState()) ? 62 : c.ground();
            return Math.clamp(top+1,span.getMinBuildHeight(),span.getMaxBuildHeight());
        }
        var column = column(x,z,c,span,natural);
        for (int y=span.getMaxBuildHeight()-1; y>=span.getMinBuildHeight(); y--)
            if (type.isOpaque().test(column.getBlock(y))) return y+1;
        return span.getMinBuildHeight();
    }

    /** Keep the vanilla decoration source ring outside the fully controlled
     * shelf. No legal vanilla structure intersects this ring (see protect). */
    public boolean decorate(WorldGenLevel world, ProtoChunk chunk) {
        var area = interior(chunk.getPos(),56);
        if (area == null) return false;
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return true;
        var p = chunk.getPos();
        if (!inside(area.island,p.getMiddleBlockX(),p.getMiddleBlockZ(),area.island.radius()+32)) return true;
        var land = area.features();
        // A restored partial generation must never restamp previously admitted landmarks.
        if (chunk.hasData(ModAttachments.ISLAND_FEATURES)) return true;
        land.caves.place(chunk, structures);
        land.landmarks.place(world,chunk);
        land.flora.place(chunk);
        if (land.village != null) land.village.place(world,chunk);
        if (area.island.story()) {
            placeCamp(chunk);
            JourneyCampSite.place(atlas,chunk);
        }
        recordEvidence(land,area.island,chunk);
        return true;
    }

    private void recordEvidence(Land land, DemonAtlas.Island island, ProtoChunk chunk) {
        var records = land.landmarks.receipts(chunk);
        var at = chunk.getPos();
        var centre = atlas.marks().getFirst();
        boolean hearth = island.story() && (centre.x() >> 4) == at.x && ((centre.z()-3) >> 4) == at.z;
        var value = new CompoundTag();
        value.putUUID("world",worldId);
        value.putInt("atlas",DemonAtlas.VERSION);
        value.putLong("chunk",at.toLong());
        value.putBoolean("story",island.story());
        value.putInt("col",island.col());
        value.putInt("row",island.row());
        if (hearth) {
            var fire = new BlockPos(centre.x(),main.terrain.sample(centre.x(),centre.z()).ground()+1,centre.z()-3);
            if (chunk.getBlockState(fire).is(DemonBlocks.get("camp_stone_hearth"))) value.putLong("camp",fire.asLong());
        }
        for (var portion : records) {
            var data = new CompoundTag();
            var site = portion.site();
            data.putLong("origin",site.centre().asLong());
            data.putInt("verified",portion.verifiedBlocks());
            var anchors = new CompoundTag();
            var targets = new CompoundTag();
            for (var point : portion.anchors()) {
                anchors.putLong(point.name(),point.feet().asLong());
                targets.putLong(point.name(),point.target().asLong());
            }
            data.put("anchors",anchors);
            data.put("targets",targets);
            dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.markNew(data, worldId, portion);
            value.put("site_"+site.kind().name().toLowerCase(java.util.Locale.ROOT),data);
        }
        land.caches.record(chunk, value);
        boolean pass = island.story() && RikarisuPlacement.place(atlas, chunk, worldId, value);
        if (chunk.hasData(ModAttachments.PASS_SUBSTRATE)) chunk.removeData(ModAttachments.PASS_SUBSTRATE);
        if (pass || !records.isEmpty() || hearth || value.contains("caches") || value.contains("maintenance"))
            chunk.setData(ModAttachments.ISLAND_FEATURES,value);
    }

    private void placeCamp(ProtoChunk chunk) {
        var start = atlas.marks().getFirst();
        int cx = start.x(), cz = start.z();
        if (Math.abs(chunk.getPos().getMiddleBlockX()-cx)>20 || Math.abs(chunk.getPos().getMiddleBlockZ()-cz)>20) return;
        // The centre and its two flanking arrival lanes stay empty.
        for (int dz=-6; dz<=6; dz++) for (int dx=-6; dx<=6; dx++) {
            if (((cx+dx) >> 4) != chunk.getPos().x || ((cz+dz) >> 4) != chunk.getPos().z) continue;
            int fire = dx*dx + (dz+3)*(dz+3);
            int grit = Math.floorMod((int)atlas.seed()+dx*29+dz*13+dx*dz*7,11);
            boolean ring = fire <= 5 || fire <= 10 && grit >= 2 || fire <= 16 && grit >= 8;
            if (!ring && Math.abs(dx) < 5) continue;
            var floor = new BlockPos(cx+dx,main.terrain.sample(cx+dx,cz+dz).ground(),cz+dz);
            if (ring && !chunk.getBlockState(floor).hasBlockEntity()) {
                var ground = fire <= 1 || fire <= 5 && grit >= 6 ? "gravel_wash_stone"
                        : grit <= 2 ? "cracked_red_earth" : grit <= 5 && fire > 5 ? "ochre_shale" : "sunbaked_earth";
                chunk.setBlockState(floor,DemonBlocks.get(ground).defaultBlockState(),false);
            }
            if (!chunk.getBlockState(floor.above()).isAir()) continue;
            BlockState object = null;
            if (fire == 0) object = DemonBlocks.get("camp_stone_hearth").defaultBlockState();
            else if (dx == -5 && dz == -3) object = DemonBlocks.get("drying_rack").defaultBlockState();
            else if ((dx == 5 || dx == -5) && dz >= -2 && dz <= 0)
                object = DemonBlocks.get("stonebark_slab").defaultBlockState();
            if (object != null) chunk.setBlockState(floor.above(),object,false);
        }
    }
}
