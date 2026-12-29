package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.caves.CarabidShelf;
import dev.joblessreincarnation.worldgen.demon.terrain.CarabidHabitat;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/** Single targeted pair attempt. No independent single-beetle entries in vanilla spawn pools. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class SpiralCarabidSpawns {
    private static final int PERIOD = 40;
    static final int RECOVERY = 10 * 60 * 20;
    // Per level, transient. A resting shelf is never held alive by a timer.
    private static final WeakHashMap<ServerLevel, java.util.Map<Long, Long>> DEATHS = new WeakHashMap<>();

    static void died(ServerLevel level, BlockPos home) {
        var times = DEATHS.computeIfAbsent(level, ignored -> new java.util.HashMap<>());
        long now = level.getGameTime();
        times.values().removeIf(at -> !resting(now,at));
        times.put(home.asLong(), now);
    }

    static boolean resting(long now,long loss) { return now >= loss && now - loss < RECOVERY; }

    static boolean cooling(ServerLevel level, BlockPos home) {
        var times = DEATHS.get(level);
        if (times == null) return false;
        Long loss = times.get(home.asLong());
        if (loss == null) return false;
        if (resting(level.getGameTime(),loss)) return true;
        times.remove(home.asLong());
        return false;
    }

    static boolean tooClose(ServerLevel level, BlockPos pos) {
        var centre = pos.getBottomCenter();
        return level.players().stream().anyMatch(p -> p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && !p.isFakePlayer() && p.distanceToSqr(centre) <= 24 * 24);
    }
    private static final WeakHashMap<IslandSurface, Plans> PLANS = new WeakHashMap<>();

    private SpiralCarabidSpawns() {}

    public static void register(IEventBus bus) {
        bus.addListener((EntityAttributeCreationEvent event) ->
                event.put(ModContent.SPIRAL_CARABID.get(), SpiralCarabidEntity.attributes().build()));
    }

    private static final class Plans {
        final LinkedHashMap<DemonAtlas.Island, CompletableFuture<Optional<CarabidShelf>>> entries =
                new LinkedHashMap<>(32, .75F, true);
        long lastStart = Long.MIN_VALUE;

        Optional<CarabidShelf> lookup(IslandSurface surface, DemonAtlas.Island island, long now) {
            var found = entries.get(island);
            if (found != null) return found.getNow(Optional.empty());
            if (lastStart == now) return Optional.empty();
            if (entries.size() >= 32) {
                var first = entries.firstEntry();
                if (!first.getValue().isDone()) return Optional.empty();
                entries.pollFirstEntry();
            }
            lastStart = now;
            var atlas = surface.atlas();
            boolean structures = surface.structuresEnabled();
            // Capture no server, chunks or mutable generation state. A cold plan defers, never joins.
            try {
                entries.put(island, CompletableFuture.supplyAsync(() ->
                        CarabidShelf.plan(atlas, island, structures)
                                .filter(site -> CarabidHabitat.awayFromStory(atlas, island, site)), Util.backgroundExecutor())
                        .exceptionally(error -> {
                            JoblessReincarnation.LOGGER.error("Could not resolve a spiral shelf at {},{}",
                                    island.col(), island.row(), error);
                            return Optional.empty();
                        }));
            } catch (java.util.concurrent.RejectedExecutionException stopped) {
                // During shutdown, leave the shelf untouched. Never fall back to a synchronous plan.
            }
            return Optional.empty();
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % PERIOD != 0
                || level.players().isEmpty() || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) return;
        var surface = CarabidHabitat.admitted(level);
        if (surface == null) return;
        var world = DemonWorlds.identity(level).orElseThrow();
        var seen = new HashSet<DemonAtlas.Island>();
        for (var player : level.players()) {
            if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.isFakePlayer()) continue;
            var island = surface.atlas().at(player.getBlockX(), player.getBlockZ()).orElse(null);
            if (island == null) continue;
            double distance = Math.hypot(player.getX() - island.x(), player.getZ() - island.z());
            if (distance < .54 * island.radius() - 150 || distance > .57 * island.radius() + 150
                    || !seen.add(island)) continue;
            var plans = PLANS.computeIfAbsent(surface, ignored -> new Plans());
            plans.lookup(surface, island, level.getGameTime()).ifPresent(site -> attempt(level, world, site));
        }
    }

    static UUID id(UUID world, BlockPos home, int slot) {
        return UUID.nameUUIDFromBytes(("jr:carabid/" + world + "/" + home.asLong() + "/" + slot)
                .getBytes(StandardCharsets.UTF_8));
    }

    static boolean hot(ServerLevel level, BlockPos centre, int radius) {
        for (int x = (centre.getX()-radius) >> 4; x <= (centre.getX()+radius) >> 4; x++)
            for (int z = (centre.getZ()-radius) >> 4; z <= (centre.getZ()+radius) >> 4; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null
                        || !level.areEntitiesLoaded(ChunkPos.asLong(x, z))
                        || !level.isPositionEntityTicking(new BlockPos(x << 4, centre.getY(), z << 4))) return false;
        return true;
    }

    /** The original seam must still exist when material is produced. Never wait for cold geology. */
    static boolean intact(ServerLevel level, BlockPos home) {
        var surface = CarabidHabitat.admitted(level);
        if (surface == null || !hot(level,home,9)) return false;
        var island = surface.atlas().at(home.getX(),home.getZ()).orElse(null);
        if (island == null) return false;
        var shelf = PLANS.computeIfAbsent(surface, ignored -> new Plans())
                .lookup(surface,island,level.getGameTime()).orElse(null);
        return shelf != null && CarabidHabitat.pos(shelf.centre()).equals(home)
                && !CarabidHabitat.restingPlaces(shelf,p -> level.getChunkSource().getChunkNow(p.x,p.z)).isEmpty();
    }

    static boolean room(ServerLevel level, BlockPos home) {
        Vec3 centre = home.getBottomCenter();
        int count = 0;
        for (var mob : level.getEntitiesOfClass(Mob.class, AABB.ofSize(centre, 130, 130, 130),
                mob -> mob.isAlive() && mob.getType().getCategory() == MobCategory.AMBIENT)) {
            if (mob.distanceToSqr(centre) > 64*64) continue;
            if (mob instanceof SpiralCarabidEntity || ++count > 4) return false;
        }
        return true;
    }

    private static void attempt(ServerLevel level, UUID world, CarabidShelf site) {
        var home = CarabidHabitat.pos(site.centre());
        if (cooling(level, home) || tooClose(level, home)
                || level.players().stream().noneMatch(p -> p.isAlive() && !p.isSpectator() && !p.isFakePlayer()
                && p.distanceToSqr(home.getBottomCenter()) <= 64*64)
                || !hot(level, home, 9) || level.getEntity(id(world, home, 0)) != null
                || level.getEntity(id(world, home, 1)) != null || !room(level, home)) return;
        var seats = CarabidHabitat.restingPlaces(site, pos -> level.getChunkSource().getChunkNow(pos.x, pos.z))
                .stream().filter(p -> available(level, p)).toList();
        for (int i = 0; i < seats.size(); i++) for (int j = i + 1; j < seats.size(); j++) {
            var a = seats.get(i);
            var b = seats.get(j);
            double gap = a.distSqr(b);
            if (gap < 4 || gap > 16) continue;
            var first = member(level, world, home, a, 0, site.wallYaw());
            var second = member(level, world, home, b, 1, site.wallYaw());
            if (first != null && second != null)
                addPair(first, second, level::addFreshEntity);
            return;
        }
    }

    static boolean available(ServerLevel level, BlockPos pos) {
        if (!CarabidHabitat.biome(level, pos) || !CarabidHabitat.safeReturnGap(level, pos)
                || level.getBrightness(LightLayer.SKY, pos) >= 15
                || level.getBrightness(LightLayer.BLOCK, pos) > 7) return false;
        var at = pos.getBottomCenter();
        return !tooClose(level, pos) && SpiralCarabidEntity.clear(level, at, null);
    }

    private static @Nullable SpiralCarabidEntity member(ServerLevel level, UUID world, BlockPos home,
                                                       BlockPos at, int slot, float yaw) {
        var beetle = ModContent.SPIRAL_CARABID.get().create(level);
        if (beetle == null) return null;
        beetle.setUUID(id(world, home, slot));
        beetle.moveTo(at.getBottomCenter(), yaw, 0);
        beetle.setYHeadRot(yaw);
        beetle.setYBodyRot(yaw);
        beetle.bind(world, home, slot);
        if (!EventHooks.checkSpawnPosition(beetle, level, MobSpawnType.NATURAL)) return null;
        EventHooks.finalizeMobSpawn(beetle, level, level.getCurrentDifficultyAt(at), MobSpawnType.NATURAL, null);
        return beetle.isSpawnCancelled() || !beetle.position().equals(at.getBottomCenter())
                || !id(world, home, slot).equals(beetle.getUUID()) || !available(level, at) ? null : beetle;
    }

    static boolean addPair(SpiralCarabidEntity first, SpiralCarabidEntity second, Predicate<SpiralCarabidEntity> add) {
        boolean both = false;
        try {
            both = add.test(first) && first.isAlive() && add.test(second) && first.isAlive() && second.isAlive();
            return both;
        } finally {
            if (!both) {
                first.discard();
                second.discard();
            }
        }
    }
}
