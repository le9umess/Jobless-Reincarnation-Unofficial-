package dev.joblessreincarnation.worldgen.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

/** The main thread admits a verified record. Generation workers can query it without disk or chunk access. */
public final class RoaEnvironmentData extends SavedData {
    static final String NAME = "jobless_roa_environment";
    private static final Factory<RoaEnvironmentData> FACTORY = new Factory<>(
            () -> new RoaEnvironmentData(new CompoundTag()), (tag,registries) -> new RoaEnvironmentData(tag));
    private static final Map<RandomState,RoaEnvironment> ACTIVE = Collections.synchronizedMap(new WeakHashMap<>());
    private final CompoundTag record;

    private RoaEnvironmentData(CompoundTag tag) {
        record = tag.copy();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        return record.copy();
    }

    public static @Nullable RoaEnvironment active(RandomState state) {
        return ACTIVE.get(state);
    }

    /** Called only at initial spawn, after Buena's village and spawn pair are known. */
    public static void atCreation(ServerLevel level, BuenaVillagePlan village) {
        bind(level,village,true);
    }

    /** LevelEvent.Load runs before spawn chunk preparation and can only restore a persisted decision. */
    public static void onLoad(ServerLevel level, BuenaVillagePlan village) {
        bind(level,village,false);
    }

    private static void bind(ServerLevel level, BuenaVillagePlan village, boolean creating) {
        var generator = level.getChunkSource().getGenerator();
        if (!eligible(level.dimension(),generator)) return;
        var dataDir = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
        var environment = resolve(level.getDataStorage(),dataDir,level.getSeed(),village,level,creating);
        var state = level.getChunkSource().randomState();
        if (environment == null) ACTIVE.remove(state);
        else ACTIVE.put(state,environment);
    }

    static boolean eligible(ResourceKey<Level> dimension, ChunkGenerator generator) {
        return dimension.equals(Level.OVERWORLD) && generator instanceof FittoaChunkGenerator fixed
                && fixed.roaLayoutVersion() == RoaEnvironment.VERSION;
    }

    static @Nullable RoaEnvironment resolve(DimensionDataStorage storage, Path dataDir, long seed,
            BuenaVillagePlan village, LevelHeightAccessor heights, boolean creating) {
        var data = storage.get(FACTORY,NAME);
        if (data == null) {
            // A null cache entry can mean either no file or a native read failure.
            Path file = dataDir.resolve(NAME + ".dat");
            if (!Files.notExists(file)) {
                JoblessReincarnation.LOGGER.warn("Roa disabled for this run; no rebuild: environment file is unreadable or inaccessible at {} (expected readable NBT)",file);
                return null;
            }
            if (!creating) {
                JoblessReincarnation.LOGGER.warn("Roa disabled for this run; no rebuild: missing v{} environment record at {} for existing Buena village {}",
                        RoaEnvironment.VERSION,file,village.id);
                return null;
            }
            RoaEnvironment fresh;
            try {
                fresh = RoaEnvironment.planV1(seed,village);
                fresh.verifyGeometry(heights);
            } catch (IllegalArgumentException invalid) {
                JoblessReincarnation.LOGGER.warn("Roa disabled for this run; no record created: {}",invalid.getMessage());
                return null;
            }
            var created = new RoaEnvironmentData(fresh.save());
            storage.set(NAME,created);
            created.setDirty();
            return fresh;
        }

        RoaEnvironment saved;
        try {
            saved = RoaEnvironment.load(data.record);
            saved.verifyIdentity(seed,village);
            saved.verifyGeometry(heights);
        } catch (IllegalArgumentException ex) {
            JoblessReincarnation.LOGGER.warn("Roa disabled for this run; no rebuild: {} at {}",ex.getMessage(),dataDir.resolve(NAME + ".dat"));
            return null;
        }
        // The comparison is diagnostic. A future change in derivation cannot revoke a valid saved city.
        if (JoblessReincarnation.LOGGER.isInfoEnabled()) {
            try {
                var computed = RoaEnvironment.planV1(seed,village).landmarks();
                var differences = RoaEnvironment.ANCHORS.stream()
                        .filter(name -> !saved.landmarks().at(name).equals(computed.at(name))).toList();
                if (!differences.isEmpty()) JoblessReincarnation.LOGGER.info("Roa enabled with saved anchors; current calculation differs for {}",differences);
            } catch (RuntimeException diagnosticFailure) {
                JoblessReincarnation.LOGGER.info("Roa enabled with saved anchors; diagnostic comparison unavailable",diagnosticFailure);
            }
        }
        return saved;
    }
}
