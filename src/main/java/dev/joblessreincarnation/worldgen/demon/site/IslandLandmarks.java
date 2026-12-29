package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Writes the surface features approved by the island survey. Reuse with the same terrain and survey. */
public final class IslandLandmarks {
    public enum Role { INVESTIGATE, CONTAINER, GUARD }

    public record SiteKey(int layoutVersion, int islandColumn, int islandRow, boolean main,
                          IslandSites.Kind kind, BlockPos centre) {}

    /** Feet reserves a clear approach. The witness is its floor; target is the interaction cell. */
    public record Anchor(String name, Role role, BlockPos feet, BlockPos target, BlockState witness) {}

    /** Planned geometry only. The approach and the box can belong to different chunks. */
    public record BoxSlot(SiteKey site, String anchorName, BlockPos box, Direction facing, BlockPos feet) {}

    /** Predicted extent. Acceptance requires a receipt for every chunk in this list. */
    public record Footprint(SiteKey site, List<ChunkPos> chunks, List<Anchor> anchors,
                            Map<BlockPos, BlockState> surveyTargets) {
        public Footprint(SiteKey site, List<ChunkPos> chunks, List<Anchor> anchors) {
            this(site, chunks, anchors, Map.of());
        }

        public Footprint {
            chunks = List.copyOf(chunks);
            anchors = List.copyOf(anchors);
            // Derived server geometry only. Do not extend the saved anchor or receipt schema.
            var copy = new LinkedHashMap<BlockPos, BlockState>();
            surveyTargets.forEach((pos, state) -> copy.put(pos.immutable(), Objects.requireNonNull(state)));
            surveyTargets = Collections.unmodifiableMap(copy);
        }
    }

    public record PlacedChunk(SiteKey site, ChunkPos chunk, int verifiedBlocks, List<Anchor> anchors) {
        public PlacedChunk {
            anchors = List.copyOf(anchors);
        }
    }

    private static final List<String> GROUND = List.of("dry_red_earth", "cracked_red_earth", "sunbaked_earth",
            "windblown_sand", "coarse_red_sand", "gravel_wash_stone", "dry_salt_crust", "halite_stone", "ochre_shale",
            "chalkstone", "charcoal_basalt", "stagnant_violetstone", "crystal_dust_earth");

    private final DemonAtlas atlas;
    private final IslandTerrain terrain;
    private final IslandSites survey;
    private final List<IslandSites.Site> sites;
    private final Set<Block> ground;
    private final ConcurrentMap<IslandSites.Site, LandmarkPlot.Planned> layouts = new ConcurrentHashMap<>();

    public IslandLandmarks(DemonAtlas atlas, IslandTerrain terrain, IslandSites sites) {
        this.atlas = atlas;
        this.terrain = terrain;
        this.survey = sites;
        this.sites = List.copyOf(sites.all());
        this.ground = GROUND.stream().map(DemonBlocks::get).collect(Collectors.toUnmodifiableSet());
    }

    /** Called in FEATURES after the base surface and caves, before island decoration. */
    public void place(WorldGenLevel world, ProtoChunk chunk) {
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return;
        for (var site : sites) {
            if (!touches(site, chunk.getPos())) continue;
            var batch = layout(site).chunks().get(chunk.getPos());
            if (batch == null) continue;
            for (var edit : batch.edits()) {
                BlockPos pos = edit.pos();
                if (chunk.isOutsideBuildHeight(pos.getY())) continue;
                BlockState old = chunk.getBlockState(pos);
                if (old == edit.state() || old.hasBlockEntity() || chunk.getBlockEntityNbt(pos) != null) continue;
                if (old.isAir() || ground.contains(old.getBlock())) chunk.setBlockState(pos, edit.state(), false);
            }
        }
    }

    public List<Footprint> footprints() {
        return sites.stream().map(site -> layout(site).footprint()).toList();
    }

    /**
     * Read back the owning chunk during generation. Persist these observations at the generation
     * boundary before offering discovery or first claims: matching blocks on a later visit alone
     * are insufficient to establish provenance.
     */
    public List<PlacedChunk> receipts(ProtoChunk chunk) {
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return List.of();
        List<PlacedChunk> result = new ArrayList<>();
        for (var site : sites) {
            if (!touches(site, chunk.getPos())) continue;
            var layout = layout(site);
            var batch = layout.chunks().get(chunk.getPos());
            if (batch == null || !batch.edits().stream().allMatch(edit -> present(chunk, edit))) continue;
            result.add(new PlacedChunk(layout.footprint().site(), chunk.getPos(), batch.edits().size(), batch.anchors()));
        }
        return List.copyOf(result);
    }

    private static boolean present(ChunkAccess chunk, LandmarkPlot.Edit edit) {
        return !chunk.isOutsideBuildHeight(edit.pos().getY()) && chunk.getBlockState(edit.pos()) == edit.state()
                && chunk.getBlockEntityNbt(edit.pos()) == null;
    }

    /** Pure coordinates for the per-island cache plan, including box-only chunks. */
    public List<BoxSlot> allBoxSlots() {
        return sites.stream().flatMap(site -> planned(site).slot().stream()).toList();
    }

    public List<BoxSlot> boxSlots(ChunkPos chunk) {
        List<BoxSlot> slots = new ArrayList<>();
        for (var site : sites) {
            if (!touches(site, chunk)) continue;
            planned(site).slot().filter(slot -> chunk.equals(new ChunkPos(slot.box()))).ifPresent(slots::add);
        }
        return List.copyOf(slots);
    }

    private LandmarkPlot.Layout layout(IslandSites.Site site) {
        return planned(site).layout();
    }

    private LandmarkPlot.Planned planned(IslandSites.Site site) {
        return layouts.computeIfAbsent(site, point -> LandmarkPlot.planned(atlas, terrain, survey, point));
    }

    private static boolean touches(IslandSites.Site s, ChunkPos chunk) {
        return s.x() + s.radius() >= chunk.getMinBlockX() && s.x() - s.radius() <= chunk.getMaxBlockX()
                && s.z() + s.radius() >= chunk.getMinBlockZ() && s.z() - s.radius() <= chunk.getMaxBlockZ();
    }
}
