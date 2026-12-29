package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.diary.WildNotes;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.roa.FirstFire;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import dev.joblessreincarnation.worldgen.demon.site.ChartMemory.Cell;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Scene;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Render facts for a single reader. The client cannot choose a source, island, dimension or recipe. */
public final class IslandChart {
    private IslandChart() {}

    static @Nullable IslandDiscoveryData data(ServerPlayer player) {
        var level = player.serverLevel().getServer().overworld();
        if (level == null || IslandDiscovery.openIdentity(level) == null) return null;
        return level.getDataStorage().get(IslandDiscoveryData.FACTORY, IslandDiscoveryData.NAME);
    }

    /** Explicit failure of the escort, never inferred from a cold settlement cache. */
    public static void noRoute(ServerPlayer player) {
        var level = player.serverLevel();
        var world = IslandDiscovery.openIdentity(level);
        if (world == null || player.isFakePlayer() || level.getEntity(player.getUUID()) != player) return;
        var record = IslandDiscoveryData.forObservation(level.getDataStorage(),
                level.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
        if (record != null) record.chart().unavailable(world,player.getUUID());
    }

    static boolean unlocked(@Nullable Step step, boolean active, boolean unavailable, boolean recorded) {
        if (active) return false;
        if (step == Step.VILLAGE || unavailable) return true;
        if (step == Step.TRAVELLING || step == Step.WARNED || step == Step.CLEARED) return false;
        return recorded;
    }

    public static boolean visible(ServerPlayer p) {
        var server = p.serverLevel().getServer();
        if (!server.isSameThread() || server.overworld() == null || p.isFakePlayer() || p.isSpectator()
                || !p.isAlive() || p.isRemoved() || p.connection == null || p.connection.player != p
                || p.hasDisconnected() || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        var world = IslandDiscovery.openIdentity(server.overworld());
        if (world == null) return false;
        var fire = FirstFire.known(p);
        var book = data(p);
        return unlocked(fire == null ? null : fire.step(), FirstFire.guiding(p),
                book != null && book.chart().routeUnavailable(world,p.getUUID()),
                book != null && !book.observedIslands(world,p.getUUID()).isEmpty());
    }

    public static boolean needsAdvice(ServerPlayer p) {
        if (!visible(p)) return false;
        var level = p.serverLevel().getServer().overworld();
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        var record = data(p);
        return p.serverLevel() == level && atlas != null && (record == null ||
                record.rewards().forIsland(IslandDiscovery.openIdentity(level),p.getUUID(),atlas.main()) == null);
    }

    private static boolean insideBorder(ServerLevel level, Island island) {
        var edge = level.getWorldBorder();
        return island.x() - island.reach() >= edge.getMinX() && island.x() + island.reach() < edge.getMaxX()
                && island.z() - island.reach() >= edge.getMinZ() && island.z() + island.reach() < edge.getMaxZ();
    }

    static List<Site> core(UUID world, IslandSurface surface, Island island) {
        return IslandSurveyPlan.choose(surface.structuresEnabled(),surface.chartPlan(world,island).sites());
    }

    static boolean track(IslandDiscoveryData data, UUID world, UUID owner, IslandSurface surface,
                         Island island, Predicate<Island> border) {
        return data.chart().advance(world,owner,island, () -> ChartNavigation.next(surface.atlas(),island,
                surface.structuresEnabled(), other -> data.rewards().forIsland(world,owner,other) != null,
                border, other -> core(world,surface,other).size() == 3));
    }

    static boolean completion(ServerPlayer p, UUID world, IslandDiscoveryData data,
                              IslandSurface surface, Island island) {
        return track(data,world,p.getUUID(),surface,island,other -> insideBorder(p.serverLevel(),other));
    }

    static String terrain(String id) {
        return switch (id) {
            case "bones", "hunters" -> "surface";
            case "wreck" -> "coast";
            case "mine" -> "underground";
            case "salt_fall" -> "salt";
            case "ruins" -> "highland";
            default -> throw new IllegalArgumentException("Unknown survey site");
        };
    }

    /** A point higher or lower than the reader is still nearby if its horizontal offset is small. */
    static SeaChart.Seal seal(Site point, boolean seen, @Nullable Vec3 feet, @Nullable BlockPos mineDoor) {
        int heading = -1;
        if (!seen && feet != null) {
            var target = point.id().equals("mine") ? mineDoor : point.origin();
            if (target != null) heading = ChartNavigation.hint(target.getX()+.5-feet.x,target.getZ()+.5-feet.z);
        }
        return new SeaChart.Seal(seen ? point.id() : "",terrain(point.id()),heading);
    }

    public static SeaChart snapshot(ServerPlayer p) {
        if (!visible(p)) return SeaChart.EMPTY;
        var level = p.serverLevel().getServer().overworld();
        var world = IslandDiscovery.openIdentity(level);
        if (world == null || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator generator))
            return SeaChart.EMPTY;
        var state = level.getChunkSource().randomState();
        var surface = generator.islands(state);
        if (surface == null || surface.atlas() != DemonWorlds.active(state)) return SeaChart.EMPTY;
        return project(world,p.getUUID(),data(p),surface,p.serverLevel().dimension(),p.position(),
                i -> insideBorder(level,i), () -> WildNotes.knowsCoyote(p),
                (owner, chest) -> DenRewards.won(level, owner, chest));
    }

    static SeaChart project(UUID world, UUID owner, @Nullable IslandDiscoveryData data,
                            IslandSurface surface, net.minecraft.resources.ResourceKey<Level> dimension,
                            Vec3 feet, Predicate<Island> border) {
        return project(world, owner, data, surface, dimension, feet, border, () -> false, (id, pos) -> false);
    }

    /** Resolve only the local row. No live terrain reads, surveys, loot rolls or implicit unlocks. */
    private static int den(UUID world, UUID owner, IslandSurface surface, Island island, Vec3 feet,
                           BooleanSupplier known, BiPredicate<UUID, BlockPos> won) {
        if ((!island.story() && !surface.structuresEnabled()) || !known.getAsBoolean()) return -1;
        var caches = surface.caches(new BlockPos(island.x(), 0, island.z()));
        var chest = caches == null ? null : caches.plannedDen(world, island);
        if (chest == null) return -1;
        if (won.test(owner, chest)) return -3;
        return ChartNavigation.hint(chest.getX() + .5 - feet.x, chest.getZ() + .5 - feet.z);
    }

    static SeaChart project(UUID world, UUID owner, @Nullable IslandDiscoveryData data,
                            IslandSurface surface, net.minecraft.resources.ResourceKey<Level> dimension,
                            Vec3 feet, Predicate<Island> border, BooleanSupplier knownCoyote,
                            BiPredicate<UUID, BlockPos> won) {
        var atlas = surface.atlas();
        var here = dimension == Level.OVERWORLD
                ? surface.chartIsland((int)Math.floor(feet.x),(int)Math.floor(feet.z)) : null;
        var memory = data == null ? null : data.chart();
        Map<Cell,Map<Scene,Site>> observed = data == null ? Map.of() : data.observedIslands(world,owner);
        var cells = new ArrayList<>(observed.keySet());
        if (here != null && !observed.containsKey(Cell.of(here))) cells.add(Cell.of(here));
        var cursor = memory == null ? null : memory.last(world,owner);
        var newest = data != null && (cursor == null || !memory.routed(world,owner))
                ? data.rewards().mostRecent(world,owner,atlas) : null;
        if (cursor == null && newest != null) cursor = Cell.of(newest);
        // An upgraded receipt is converted once, even if the bounded search found no target.
        if (memory != null && !memory.routed(world,owner) && newest != null)
            track(data,world,owner,surface,newest,border);
        var target = memory == null || !surface.structuresEnabled() ? null : memory.target(world,owner,atlas);
        if (target != null && !border.test(target)) target = null;
        cells.sort(Comparator.comparingInt((Cell cell) -> memory == null ? 0 : memory.order(world,owner,cell))
                .thenComparingInt(Cell::col).thenComparingInt(Cell::row));
        if (cells.size() > SeaChart.LIMIT) {
            var pinned = new HashSet<Cell>();
            if (here != null) pinned.add(Cell.of(here));
            if (cursor != null) pinned.add(cursor);
            if (target != null) pinned.add(Cell.of(target));
            int excess = cells.size() - SeaChart.LIMIT;
            var kept = new ArrayList<Cell>(SeaChart.LIMIT);
            for (Cell cell : cells) {
                if (excess > 0 && !pinned.contains(cell)) { --excess; continue; }
                kept.add(cell);
            }
            cells = kept;
        }
        var pages = new ArrayList<SeaChart.Island>();
        int selected = -1, current = -1;
        boolean marked = false;
        for (Cell cell : cells) {
            Island island = cell.resolve(atlas);
            if (island == null) continue;
            var known = observed.getOrDefault(cell,Map.of());
            boolean local = island.equals(here);
            boolean complete = data != null && data.rewards().forIsland(world,owner,island) != null;
            var plan = complete ? null : surface.chartPlan(world,island);
            var triple = complete ? data.rewards().finishedSites(world,owner,island)
                    : IslandSurveyPlan.choose(surface.structuresEnabled(),plan.sites());
            var extra = new ArrayList<String>();
            for (var point : known.values()) {
                if (!triple.contains(point) && (complete || plan.sites().contains(point))) extra.add(point.id());
            }
            var seals = new ArrayList<SeaChart.Seal>(3);
            for (var point : triple) {
                boolean seen = point.equals(known.get(Scene.named(point.id())));
                var entrance = plan == null ? null : plan.entrance();
                seals.add(seal(point,seen,local ? feet : null,entrance));
            }
            if (complete && (seals.size() != 3 || seals.stream().anyMatch(seal -> !seal.seen()))) continue;
            if (!local && extra.isEmpty() && seals.stream().noneMatch(SeaChart.Seal::seen)) continue;
            if (cell.equals(cursor)) selected = pages.size();
            if (local) current = pages.size();
            boolean next = island.equals(target) && !complete && seals.size() == 3;
            marked |= next;
            pages.add(new SeaChart.Island(island.col(),island.row(),CoastMark.of(island),seals,
                    extra,complete,local,next,local ? den(world,owner,surface,island,feet,knownCoyote,won) : -1));
        }
        if (selected < 0) selected = current >= 0 ? current : pages.size()-1;
        int arrow = marked ? -1 : ChartNavigation.bearing(dimension,feet,target);
        return new SeaChart(true,pages,selected,arrow);
    }
}
