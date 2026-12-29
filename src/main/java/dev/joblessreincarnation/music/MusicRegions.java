package dev.joblessreincarnation.music;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.coyote.DenBattles;
import dev.joblessreincarnation.npc.GraduationJourney;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.RoaStory;
import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import dev.joblessreincarnation.worldgen.fittoa.FittoaRegion;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaTerrain;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

/** Sample only saved geography. No biome reads, chunk requests, proximity to NPCs or new story data. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class MusicRegions {
    static MusicRegion at(ServerLevel level, int x, int y, int z) {
        if (level.dimension() != Level.OVERWORLD) return MusicRegion.NONE;
        if (DemonMusic.contains(level, x, y, z)) return MusicRegion.DEMON;
        // The existing journey check caches the layout per resource manager and verifies the saved plan.
        var village = GraduationJourney.villagePlan(level);
        if (village == null) return MusicRegion.NONE;
        var generator = level.getChunkSource().getGenerator();
        return mainland(village, generator instanceof FittoaChunkGenerator fixed ? fixed.region() : null,
                RoaStory.world(level), x, y, z);
    }

    static MusicRegion mainland(BuenaVillagePlan village, @Nullable FittoaRegion region,
                                @Nullable RoaEnvironment city, int x, int y, int z) {
        if (city != null && city.villageId().equals(village.id) && RoaTerrain.of(city).meadowAt(x, y, z)) {
            return MusicRegion.ROA;
        }
        int localX = x - village.originX;
        int localZ = z - village.originZ;
        if (region != null) {
            return village.originX == region.originX() && village.originZ == region.originZ()
                    && y >= region.grade() - 24 && region.weight(x, z) >= .5 ? MusicRegion.BUENA : MusicRegion.NONE;
        }
        return localX >= 0 && localX < 176 && localZ >= 0 && localZ < 176
                && y >= village.height(localX, localZ) - 24 ? MusicRegion.BUENA : MusicRegion.NONE;
    }

    /** Only explicit, server-owned battle memberships belong here. */
    private static boolean battle(ServerPlayer player) {
        return DenBattles.fighting(player) || PaulFarewell.fighting(player);
    }

    private static void refresh(ServerPlayer player, boolean force) {
        if (player.isFakePlayer() || player.isRemoved()) return;
        byte next = player.isAlive() && !player.isSpectator()
                ? at(player.serverLevel(), player.getBlockX(), player.getBlockY(), player.getBlockZ()).hint(battle(player))
                : MusicRegion.NONE.id();
        Byte previous = player.getExistingDataOrNull(ModAttachments.MUSIC_REGION);
        // setData also sends the explicit owner update required after a new tracking session.
        if (force || previous == null || previous != next) player.setData(ModAttachments.MUSIC_REGION, next);
    }

    /** Call after changing membership. Never let a presentation failure abort a challenge or its settlement. */
    public static void battleChanged(ServerPlayer player) {
        if (!player.serverLevel().getServer().isSameThread() || player.isFakePlayer() || player.isRemoved()
                || player.connection == null || player.connection.player != player || player.hasDisconnected()
                || !player.connection.isAcceptingMessages()) return;
        try {
            Byte previous = player.getExistingDataOrNull(ModAttachments.MUSIC_REGION);
            if ((previous != null && MusicRegion.battle(previous)) != battle(player)) refresh(player, false);
        } catch (RuntimeException error) {
            JoblessReincarnation.LOGGER.warn("Could not refresh the private battle music hint", error);
        }
    }

    /** The world permission changed independently of movement. Send the new region to its owner now. */
    public static void opened(ServerPlayer player) {
        refresh(player, true);
    }

    @SubscribeEvent
    public static void sample(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player
                && (player.serverLevel().getGameTime() + player.getId()) % 10 == 0) refresh(player, false);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player, true);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player, true);
    }

    @SubscribeEvent
    public static void changeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player, true);
    }

    private MusicRegions() {}
}
