package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironmentData;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import dev.joblessreincarnation.worldgen.demon.site.IslandLandmarks;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Authoritative Overworld state. Hot paths never read the save, load chunks or survey remote positions. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class DemonWorlds {
    public enum Phase { LEGACY, INVALID, SEALED, OPEN }
    private record Admission(Phase phase, @Nullable DemonAtlas atlas, @Nullable DemonLedger.Snapshot snapshot,
                             @Nullable BlockPos home, boolean smallWorld, boolean noVillageSite) {}
    private static final Admission LEGACY = new Admission(Phase.LEGACY,null,null,null,false,false);
    private static final Map<RandomState,Admission> ACTIVE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ServerPlayer,Integer> WARNED = new WeakHashMap<>();
    private DemonWorlds() {}

    private static Admission current(ServerLevel level) {
        var overworld = level.getServer().overworld();
        return overworld == null ? LEGACY : ACTIVE.getOrDefault(overworld.getChunkSource().randomState(),LEGACY);
    }

    public static Phase phase(ServerLevel level) { return current(level).phase; }
    public static boolean locked(ServerLevel level) {
        var phase = phase(level);
        return phase == Phase.SEALED || phase == Phase.INVALID;
    }
    public static boolean portalSealed(ServerLevel level) { return phase(level) == Phase.SEALED; }
    public static Optional<BlockPos> home(ServerLevel level) { return Optional.ofNullable(current(level).home); }

    /** Only a consistent, verified ledger may feed terrain and story. */
    public static @Nullable DemonAtlas active(RandomState state) {
        var record = ACTIVE.get(state);
        return record != null && record.snapshot != null ? record.atlas : null;
    }

    static @Nullable DemonLedger.Snapshot snapshot(ServerLevel level) {
        return current(level).snapshot;
    }

    /** The first durable commit is the opening itself. Nothing may clear or
     * repeat it. Individual trips use the recorded id even after a restart. */
    static boolean open(ServerLevel level, DemonLedger.Snapshot previous, DemonLedger.Departure departure) {
        var server = level.getServer();
        if (!server.isSameThread() || server.overworld() != level || previous == null || previous.open()
                || previous != snapshot(level) || !portalSealed(level)) return false;
        var state = level.getChunkSource().randomState();
        var id = previous.identity();
        var birth = DemonBirth.get(server.getWorldData());
        try {
            if (birth == null || !id.world().equals(birth.id())
                    || !birth.onDisk(server.getWorldPath(LevelResource.LEVEL_DATA_FILE))) return false;
            var city = RoaEnvironmentData.active(state);
            if (city == null || !city.villageId().equals(id.village()) || city.worldSeed() != id.seed()
                    || city.landmarks().fingerprint()!=id.cityFingerprint()) return false;
            var next = DemonLedger.write(path(level),previous,new DemonLedger.Snapshot(id,previous.atlas(),departure));
            ACTIVE.put(state,new Admission(Phase.OPEN,previous.atlas(),next,id.home(),false,false));
            return true;
        } catch (IOException | RuntimeException failure) {
            JoblessReincarnation.LOGGER.error("Refused to publish voyage before durable readback",failure);
            return false;
        }
    }

    public static Optional<UUID> identity(ServerLevel level) {
        var s = snapshot(level);
        return level.dimension() == Level.OVERWORLD && s != null && s.open()
                ? Optional.of(s.identity().world()) : Optional.empty();
    }

    public static List<IslandLandmarks.Footprint> landmarks(ServerLevel level,int x,int z) {
        if (identity(level).isEmpty() || !level.getServer().isSameThread()
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return List.of();
        var surface = fixed.islands(level.getChunkSource().randomState());
        return surface == null ? List.of() : surface.footprints(x,z);
    }

    public static boolean permits(ServerLevel level, AABB box) {
        if (level.dimension() != Level.OVERWORLD) return true;
        var a = current(level);
        return a.phase == Phase.OPEN || a.atlas == null
                || !a.atlas.intersects(box.minX,box.minZ,box.maxX,box.maxZ);
    }

    public static boolean permitsMove(ServerLevel level, AABB from, AABB to) {
        if (level.dimension() != Level.OVERWORLD) return true;
        var a = current(level);
        return a.phase == Phase.OPEN || a.atlas == null || !a.atlas.swept(from.minX,from.minZ,from.maxX,from.maxZ,
                to.minX,to.minZ,to.maxX,to.maxZ);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void load(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        if (!(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return;
        var birth = DemonBirth.get(level.getServer().getWorldData());
        if (fixed.atlasVersion() == 0 && (birth == null || !birth.present())
                && Files.notExists(path(level),LinkOption.NOFOLLOW_LINKS)) return;
        if (birth != null && birth.issued() && !level.getServer().getWorldData().overworldData().isInitialized()) {
            // This load event precedes CreateSpawnPosition. Only that event may initialise the ledger.
            ACTIVE.put(level.getChunkSource().randomState(),invalid(level,null));
            return;
        }
        if (!startRejected(level)) bind(level,fixed,false);
    }

    static boolean confirmedNoSite(@Nullable BuenaVillageData data) {
        return data != null && data.compatible() && data.eligible() && data.requiresInitialPair()
                && data.plan() == null && data.initialSpawn() == null && data.startLandmarks() == null
                && "no_suitable_unbuilt_site".equals(data.note());
    }

    /** An explicit, clean failure to place the village is not a damaged save.
     * Let the existing village notice be the only player-facing explanation. */
    public static boolean startRejected(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)
                || fixed.atlasVersion() != DemonAtlas.VERSION || !confirmedNoSite(BuenaVillageData.get(level))
                || !Files.notExists(path(level),LinkOption.NOFOLLOW_LINKS)) return false;
        var birth = DemonBirth.get(level.getServer().getWorldData());
        if (birth == null || birth.id() == null) return false;
        try {
            if (!birth.onDisk(level.getServer().getWorldPath(LevelResource.LEVEL_DATA_FILE))) return false;
            var disk = DemonLedger.read(path(level).resolveSibling(BuenaVillageData.NAME+".dat"));
            if (!confirmedNoSite(BuenaVillageData.load(disk,level.registryAccess()))) return false;
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
        ACTIVE.put(level.getChunkSource().randomState(),
                new Admission(Phase.INVALID,new DemonAtlas(level.getSeed()),null,null,false,true));
        return true;
    }

    public static boolean noVillageSite(ServerLevel level) { return current(level).noVillageSite; }

    /** Called from the existing new-world reservation after both local records have been queued for save. */
    public static void atCreation(ServerLevel level) {
        if (level.dimension() == Level.OVERWORLD
                && level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed
                && fixed.atlasVersion() == DemonAtlas.VERSION) bind(level,fixed,true);
    }

    private static Path path(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(DemonLedger.FILE);
    }

    private static Admission invalid(ServerLevel level, @Nullable BlockPos home) {
        var atlas = new DemonAtlas(level.getSeed());
        boolean small = false;
        if (home != null && Files.notExists(path(level),LinkOption.NOFOLLOW_LINKS)) {
            try {
                small = !new DemonAtlas(level.getSeed(),initialLimits(level)).hasRoom();
            } catch (IllegalArgumentException ignored) {
                // An unreadable extent takes the generic maintenance path.
            }
        }
        return new Admission(Phase.INVALID,atlas,null,home,small,false);
    }

    private static DemonAtlas.Limits initialLimits(ServerLevel level) {
        var border = level.getServer().getWorldData().overworldData().getWorldBorder();
        int limit = Math.min(DemonAtlas.LIMIT,level.getServer().getAbsoluteMaxWorldSize());
        double half = border.getSize()/2, x = border.getCenterX(), z = border.getCenterZ();
        return new DemonAtlas.Limits((int)Math.ceil(Math.max(-limit,x-half)), (int)Math.ceil(Math.max(-limit,z-half)),
                (int)Math.floor(Math.min(limit,x+half)), (int)Math.floor(Math.min(limit,z+half)));
    }

    private static void bind(ServerLevel level, FittoaChunkGenerator fixed, boolean creating) {
        var state = level.getChunkSource().randomState();
        var server = level.getServer();
        var birth = DemonBirth.get(server.getWorldData());
        BlockPos home = null;
        try {
            if (birth == null || birth.id() == null || (creating && !birth.issued())
                    || fixed.atlasVersion() != DemonAtlas.VERSION || fixed.region().originX() != 0 || fixed.region().originZ() != 0
                    || fixed.roaLayoutVersion() != RoaEnvironment.VERSION
                    || !birth.onDisk(server.getWorldPath(LevelResource.LEVEL_DATA_FILE)))
                throw new IllegalStateException("Unverified origin, version or world certificate");
            var data = BuenaVillageData.get(level);
            var city = RoaEnvironmentData.active(state);
            if (data == null || !data.eligible() || data.plan() == null || data.initialSpawn() == null
                    || data.startLandmarks() == null || city == null || !data.plan().id.equals(city.villageId())
                    || city.worldSeed() != level.getSeed() || !data.initialSpawn().equals(data.startLandmarks().at("spawn")))
                throw new IllegalStateException("Missing Buena, Roa or initial anchor");
            home = data.initialSpawn().immutable();
            checkStart(fixed,state,data,city);
            var id = new DemonLedger.Identity(birth.id(),level.getSeed(),city.villageId(),city.layoutVersion(),
                    city.landmarks().fingerprint(),city.landmarks().at("city_origin"),home,data.startLandmarks().fingerprint());
            var path = path(level);
            DemonLedger.Snapshot snapshot;
            if (creating) {
                IOUtilities.waitUntilIOWorkerComplete();
                var village = DemonLedger.read(path.resolveSibling(BuenaVillageData.NAME + ".dat"));
                var town = DemonLedger.read(path.resolveSibling("jobless_roa_environment.dat"));
                if (!data.save(new net.minecraft.nbt.CompoundTag(),level.registryAccess()).equals(village)
                        || !city.landmarks().save().equals(town.getCompound("landmarks"))
                        || !town.hasUUID("village") || !city.villageId().equals(town.getUUID("village"))
                        || town.getLong("world_seed") != level.getSeed())
                    throw new IllegalStateException("Village or city was not durably saved");
                var atlas = new DemonAtlas(level.getSeed(),initialLimits(level));
                if (!atlas.hasRoom()) throw new IllegalStateException("New world too small for the complete story island");
                snapshot = DemonLedger.write(path,null,new DemonLedger.Snapshot(id,atlas,null));
            } else {
                snapshot = DemonLedger.parse(DemonLedger.read(path),id);
            }
            MigurdVillage.prepare(server.getResourceManager());
            var surface = new IslandSurface(snapshot.atlas(),server.getWorldData().worldGenOptions().generateStructures(),id.world());
            fixed.bindContinent(state,surface);
            var phase = snapshot.open() ? Phase.OPEN : Phase.SEALED;
            ACTIVE.put(state,new Admission(phase,snapshot.atlas(),snapshot,home,false,false));
            JoblessReincarnation.LOGGER.info("Continent atlas v{} {} ({})",DemonAtlas.VERSION,phase,creating ? "created" : "restored");
        } catch (RuntimeException | IOException failure) {
            ACTIVE.put(state,invalid(level,home));
            JoblessReincarnation.LOGGER.error("Continent admission refused. Retaining original data; check a backup of this world.",failure);
        }
    }

    // All v1 non-island assets fit in the surveyed reserve. Do not silently
    // reuse the v1 rule for an expanded town or a custom region origin.
    private static void checkStart(FittoaChunkGenerator fixed, RandomState state, BuenaVillageData data,
                                   RoaEnvironment city) {
        var village = data.plan().bounds();
        checkReserve(village.minX(),village.minZ(),village.maxX(),village.maxZ(),16);
        for (var pos : data.startLandmarks().points().values())
            checkReserve(pos.getX(),pos.getZ(),pos.getX(),pos.getZ(),64);
        for (var pos : city.landmarks().points().values())
            checkReserve(pos.getX(),pos.getZ(),pos.getX(),pos.getZ(),160);
        var c = city.landmarks().at("city_origin");
        checkReserve(c.getX()-125,c.getZ()-31,c.getX()+206,c.getZ()+197,160);
        if (fixed.generatesFarmsteads()) for (var plan : fixed.farmsteads(state)) {
            var box = plan.bounds();
            checkReserve(box.minX(),box.minZ(),box.maxX(),box.maxZ(),16);
            for (var pos : plan.paving()) checkReserve(pos.getX(),pos.getZ(),pos.getX(),pos.getZ(),16);
        }
    }
    private static void checkReserve(int x0, int z0, int x1, int z1, int extra) {
        // 5,792 (minimum centre separation on one axis) - 3,584 (maximum island
        // influence) leaves 2,208. Align the outward margin to complete chunks.
        int protectedRadius = 2_192 - extra;
        if (x0 < DemonAtlas.ORIGIN_X-protectedRadius || z0 < DemonAtlas.ORIGIN_Z-protectedRadius
                || x1 > DemonAtlas.ORIGIN_X+protectedRadius || z1 > DemonAtlas.ORIGIN_Z+protectedRadius)
            throw new IllegalStateException("Existing facilities exceed the safe start reserve");
    }

    @SubscribeEvent
    public static void playerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 0) return;
        var a = current(player.serverLevel());
        if (a.phase == Phase.INVALID && !a.noVillageSite && !WARNED.containsKey(player)) {
            WARNED.put(player,player.tickCount);
            player.sendSystemMessage(Component.translatable(a.smallWorld
                    ? "message.jobless_reincarnation.world_record.small_world_border"
                    : "message.jobless_reincarnation.voyage.record_invalid"));
        }
        if (a.phase != Phase.SEALED || player.serverLevel().dimension() != Level.OVERWORLD) return;
        var box = player.getBoundingBox().inflate(64,0,64);
        if (a.atlas.intersects(box.minX,box.minZ,box.maxX,box.maxZ)) {
            if (WARNED.putIfAbsent(player,player.tickCount) == null)
                player.sendSystemMessage(Component.translatable("message.jobless_reincarnation.voyage.mist_near"));
        } else if (player.tickCount - WARNED.getOrDefault(player,0) >= 100) {
            WARNED.remove(player);
        }
    }
}
