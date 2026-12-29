package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds.Phase;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

/** One private legacy notice per save and account. No milestone, vote or travel permission is written here. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class LegacyOmenNotice extends SavedData {
    private static final String FILE = "jobless_roa_legacy_notices";
    private static final Factory<LegacyOmenNotice> FACTORY = new Factory<>(
            () -> new LegacyOmenNotice(new CompoundTag()), (tag, provider) -> new LegacyOmenNotice(tag));

    // The play connection survives a respawn, but a reconnect must wait for the new client again.
    private static final Map<ServerGamePacketListenerImpl, Integer> WAITING =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final CompoundTag record;

    LegacyOmenNotice(CompoundTag data) { record = data.copy(); }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) { return record.copy(); }

    static LegacyOmenNotice empty(UUID village) {
        var tag = new CompoundTag();
        tag.putInt("version", 1);
        tag.putUUID("village", village);
        tag.put("seen", new CompoundTag());
        return new LegacyOmenNotice(tag);
    }

    // A host's Data.Player can be inherited by another account. Keep receipts in this world's
    // own file, with separate UUIDs for both hosts, independently of the player's copied items.
    boolean deliver(UUID village, UUID player, Runnable send) {
        if (record.size() != 3 || !record.contains("version", Tag.TAG_INT) || record.getInt("version") != 1
                || !record.hasUUID("village") || !record.getUUID("village").equals(village)
                || !record.contains("seen", Tag.TAG_COMPOUND)) return false;
        var seen = record.getCompound("seen");
        String key = player.toString();
        if (seen.contains(key)) return false;
        send.run();
        seen.putBoolean(key, true);
        setDirty();
        return true;
    }

    private static @Nullable LegacyOmenNotice receipts(ServerLevel world, UUID village) {
        var storage = world.getDataStorage();
        var saved = storage.get(FACTORY, FILE);
        if (saved != null) return saved;
        // A failed native read also yields null. Never replace an existing or inaccessible file.
        var path = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(FILE + ".dat");
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        var fresh = empty(village);
        storage.set(FILE, fresh);
        return fresh;
    }

    public static boolean completed(RoaProgress story, RoaStudy study) {
        return story.visited() && story.tutor() && study.checkpoint() == RoaStudy.Checkpoint.OMEN
                && study.claimed() && study.usable(story);
    }

    static String key(Phase phase) {
        return switch (phase) {
            case LEGACY -> "message.jobless_reincarnation.roa_omen.legacy_end";
            case SEALED, OPEN -> "message.jobless_reincarnation.roa_omen.new_end";
            case INVALID -> "message.jobless_reincarnation.voyage.record_invalid";
        };
    }

    /** Called after the final choice is committed, or once the returning reader has a free HUD. */
    static void finish(ServerPlayer p, Component speaker) {
        var world = p.serverLevel();
        if (!RoaStory.eligible(p) || !FittoaChunkGenerator.selected(world)
                || world.getServer().getPlayerList().getPlayer(p.getUUID()) != p || p.connection == null
                || !p.connection.isAcceptingMessages() || p.hasDisconnected()
                || !completed(RoaStory.read(p), RoaStudy.read(p)) || !RoaEra.consistent(p)) return;
        var city = RoaStory.world(world);
        if (city == null) return;
        var phase = DemonWorlds.phase(world);
        Runnable send = () -> NpcDialogues.travelNotice(p, speaker, Component.translatable(key(phase)));
        if (phase == Phase.LEGACY) {
            var saved = receipts(world, city.villageId());
            if (saved != null) saved.deliver(city.villageId(), p.getUUID(), send);
        } else send.run();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && p.connection != null && !p.isFakePlayer()
                && completed(RoaStory.read(p), RoaStudy.read(p))
                && DemonWorlds.phase(p.serverLevel()) == Phase.LEGACY) WAITING.put(p.connection, 0);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) WAITING.remove(p.connection);
    }

    private static boolean free(ServerPlayer p) {
        var level = p.serverLevel();
        if (p.tickCount < 40 || level != level.getServer().overworld() || !RoaStory.eligible(p)
                || level.getServer().getPlayerList().getPlayer(p.getUUID()) != p
                || !p.connection.isAcceptingMessages() || p.hasDisconnected() || p.isChangingDimension()
                || !level.isPositionEntityTicking(p.blockPosition())
                || !p.hasData(ModAttachments.NAMING) || !p.getData(ModAttachments.NAMING).settled()
                || p.isSleeping() || p.isPassenger() || p.isUsingItem() || p.containerMenu != p.inventoryMenu
                || RoaStory.read(p).ride().isPresent() || NpcDialogues.reading(p) || RoaEvent.attending(p)
                || PaulDuel.forPlayer(p) != null || GraduationExcursion.viewStage(p) != null) return false;
        var eris = RoaEstate.actor(level, true);
        return eris == null || !RoaLessons.busy(eris);
    }

    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.tickCount % 10 != 0 || p.connection == null) return;
        Integer idle = WAITING.get(p.connection);
        if (idle == null) return;
        if (!free(p)) {
            if (idle != 0) WAITING.put(p.connection, 0);
            return;
        }
        if (idle < 2) {
            WAITING.put(p.connection, idle + 1);
            return;
        }
        WAITING.remove(p.connection);
        if (DemonWorlds.phase(p.serverLevel()) == Phase.LEGACY)
            finish(p, Component.translatable("item.jobless_reincarnation.diary"));
    }
}
