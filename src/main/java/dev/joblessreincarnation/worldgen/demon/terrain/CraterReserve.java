package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent.PositionCheck;
import org.jetbrains.annotations.Nullable;

/** Frozen story-island datum. No surface preparation, chunk queries, structures or save IO. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class CraterReserve {
    public static final int RADIUS = 300;
    // Values are just two numbers. They retain neither the atlas nor a world after shutdown.
    private static final Map<DemonAtlas, Disk> DISKS = Collections.synchronizedMap(new WeakHashMap<>());

    private CraterReserve() {}

    /** Absolute column coordinates use the same integer lattice as IslandTerrain.sample. */
    public record Disk(double x, double z) {
        public boolean contains(int blockX, int blockZ) {
            double dx = blockX - x, dz = blockZ - z;
            return dx * dx + dz * dz <= RADIUS * RADIUS;
        }
    }

    /** Geometry only, also usable when comparing a future layout against this version. */
    public static Disk of(DemonAtlas atlas) {
        return DISKS.computeIfAbsent(atlas, key -> {
            var terrain = new IslandTerrain(key, key.main());
            return new Disk(terrain.nominalRingX(), terrain.nominalRingZ());
        });
    }

    /** Call on the actual target column. All Y share the same boundary. */
    public static boolean protectedAt(ServerLevel level, int x, int z) {
        if (level.dimension() != Level.OVERWORLD || level != level.getServer().overworld()) return false;
        return reserved(DemonWorlds.phase(level), DemonWorlds.active(level.getChunkSource().randomState()), x, z);
    }

    static boolean reserved(DemonWorlds.Phase phase, @Nullable DemonAtlas atlas, int x, int z) {
        return phase == DemonWorlds.Phase.OPEN && atlas != null && atlas.main().overlaps(x, z, x, z, atlas.main().radius())
                && of(atlas).contains(x, z);
    }

    // This is a spawn veto, never a movement/despawn or load-time filter. Keep manually
    // placed actors, commands, other mods and all non-wildlife entities outside the policy.
    static boolean managed(EntityType<?> type, MobSpawnType reason) {
        if (reason == MobSpawnType.EVENT) return type == ModContent.PAX_COYOTE.get();
        if (reason != MobSpawnType.NATURAL && reason != MobSpawnType.CHUNK_GENERATION) return false;
        return type == ModContent.STONE_TREANT.get() || type == ModContent.PAX_COYOTE.get()
                || type == ModContent.GREAT_TORTOISE.get() || type == ModContent.ACID_WOLF.get()
                || type == ModContent.SPIRAL_CARABID.get();
    }

    /** PositionCheck runs for individual pack members and both beetles before group commit.
     * Their existing transactions roll back the group if any actual seat is denied. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void position(PositionCheck event) {
        if (!managed(event.getEntity().getType(), event.getSpawnType())) return;
        var level = event.getLevel().getLevel();
        var feet = event.getEntity().blockPosition();
        if (protectedAt(level, feet.getX(), feet.getZ())) event.setResult(PositionCheck.Result.FAIL);
    }

    /** The den uses EVENT and goes directly to finalization. Also recheck the real feet
     * if the mob was moved since PositionCheck. Cancel admission, not just initialization. */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        var mob = event.getEntity();
        if (mob.isAddedToLevel() || !managed(mob.getType(), event.getSpawnType())) return;
        var feet = mob.blockPosition();
        if (protectedAt(event.getLevel().getLevel(), feet.getX(), feet.getZ())) event.setSpawnCancelled(true);
    }
}
