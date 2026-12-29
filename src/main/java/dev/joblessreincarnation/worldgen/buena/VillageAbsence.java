package dev.joblessreincarnation.worldgen.buena;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.jetbrains.annotations.Nullable;

/** Read the Overworld's existing generation decision; observing it never creates a village ledger. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class VillageAbsence {
    private static final String SHOWN = "jobless_buena_absence_shown";
    private static final String ADMIN_SHOWN = "jobless_buena_admin_hint_shown";
    private static final String BANNER = "screen.jobless_reincarnation.journal.no_village_banner";
    public static final ResourceLocation FITTOA = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "fittoa");
    private static final byte PRESENT_OR_UNKNOWN = 0, ABSENT = 1, ABSENT_WITH_PRESET = 2;

    public enum Reason {
        NO_SITE("no_site"), STRUCTURES_DISABLED("no_structures"), LEGACY("pre_mod_or_timeout");

        private final String key;
        Reason(String suffix) {
            this.key = "message.jobless_reincarnation.buena." + suffix;
        }

        public static @Nullable Reason find(@Nullable BuenaVillageData data, boolean structures) {
            if (data != null && (!data.compatible() || data.plan() != null)) return null;
            if (!structures) return STRUCTURES_DISABLED;
            if (data == null || !data.eligible()) return LEGACY;
            return switch (data.note()) {
                case "no_suitable_unbuilt_site", "search_work_cap" -> NO_SITE;
                case "search_time_budget" -> LEGACY;
                default -> null; // Pending, active, interrupted or unknown is not a confirmed site rejection.
            };
        }
    }

    private static @Nullable Reason reason(MinecraftServer server) {
        if (dev.joblessreincarnation.worldgen.demon.DemonWorlds.noVillageSite(server.overworld())) return Reason.NO_SITE;
        return Reason.find(BuenaVillageData.get(server.overworld()), server.getWorldData().worldGenOptions().generateStructures());
    }

    private static boolean hasPreset(MinecraftServer server) {
        return server.registryAccess().registry(Registries.WORLD_PRESET)
                .map(registry -> registry.containsKey(FITTOA)).orElse(false);
    }

    public static boolean offersPreset(Player owner) {
        return owner.getData(ModAttachments.NO_VILLAGE) == ABSENT_WITH_PRESET;
    }

    public static @Nullable Component banner(Player owner) {
        return switch (owner.getData(ModAttachments.NO_VILLAGE)) {
            case ABSENT -> Component.translatable(BANNER + ".no_preset");
            case ABSENT_WITH_PRESET -> Component.translatable(BANNER);
            default -> null;
        };
    }

    @SubscribeEvent
    public static void serverStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!server.isDedicatedServer()) return;
        Reason reason = reason(server);
        if (reason == null) return;
        if (hasPreset(server)) {
            JoblessReincarnation.LOGGER.info("Buena Village is absent ({}). For a full start set level-type={} in server.properties and use a new world folder.", reason, FITTOA);
        } else {
            JoblessReincarnation.LOGGER.info("Buena Village is absent ({}). Village story and lessons are unavailable in this save. Existing terrain is preserved.", reason);
        }
    }

    private static void sendOnce(ServerPlayer player, String flag, Component message) {
        CompoundTag playerData = player.getPersistentData();
        CompoundTag persisted = playerData.getCompound(Player.PERSISTED_NBT_TAG);
        if (persisted.getBoolean(flag)) return;
        player.sendSystemMessage(message);
        persisted.putBoolean(flag, true);
        playerData.put(Player.PERSISTED_NBT_TAG, persisted);
    }

    public static void notifyPlayer(ServerPlayer player, Reason reason) {
        boolean preset = hasPreset(player.server);
        sendOnce(player, SHOWN, Component.translatable(reason.key + (preset ? "" : ".no_preset")));
        if (player.server.isDedicatedServer() && player.hasPermissions(2)) {
            String key = "message.jobless_reincarnation.buena.admin_server_hint";
            sendOnce(player, ADMIN_SHOWN, preset ? Component.translatable(key, FITTOA.toString())
                    : Component.translatable(key + ".no_preset"));
        }
    }

    public static void explainEggTutor(ServerPlayer player) {
        sendOnce(player, "jobless_egg_tutor_explained",
                Component.translatable("message.jobless_reincarnation.tutor.spawn_egg_no_story"));
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Reason absence = reason(player.server);
        if (absence != null) notifyPlayer(player, absence);
        syncBanner(player, absence);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncBanner(player, reason(player.server));
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncBanner(player, reason(player.server));
    }

    private static void syncBanner(ServerPlayer player, @Nullable Reason absence) {
        byte state = absence == null ? PRESENT_OR_UNKNOWN : hasPreset(player.server) ? ABSENT_WITH_PRESET : ABSENT;
        if (state != PRESENT_OR_UNKNOWN || player.hasData(ModAttachments.NO_VILLAGE))
            player.setData(ModAttachments.NO_VILLAGE, state);
    }

    private VillageAbsence() {}
}
