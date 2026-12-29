package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** A private, one-time explanation. Its marker grants no story or travel rights. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class ChapterNotice {
    private static final String SEEN = "jobless_reincarnation:chapter_notice";

    public static void late(ServerPlayer p, boolean forced) {
        var level = p.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || !server.isDedicatedServer() && !server.isPublished()
                || p.isFakePlayer() || p.isRemoved() || p.connection == null || p.connection.player != p
                || p.hasDisconnected() || !p.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(p.getUUID()) != p
                || !p.hasData(ModAttachments.NAMING) || !p.getData(ModAttachments.NAMING).settled()) return;
        var d = DemonWorlds.snapshot(level);
        if (d == null || !d.open() || d.departure().roster().contains(p.getUUID())) return;
        var data = p.getPersistentData();
        var keep = data.getCompound(Player.PERSISTED_NBT_TAG);
        var chapter = d.departure().id();
        if (keep.hasUUID(SEEN) && chapter.equals(keep.getUUID(SEEN))) return;
        PlayerDiary.sync(p);
        p.sendSystemMessage(Component.translatable("message.jobless_reincarnation.tp1."
                + (forced ? "sync_late" : "sync_offline")));
        keep.putUUID(SEEN, chapter);
        data.put(Player.PERSISTED_NBT_TAG, keep);
    }

    @SubscribeEvent public static void tick(PlayerTickEvent.Post e) {
        if (e.getEntity() instanceof ServerPlayer p && p.tickCount >= 40 && p.tickCount % 100 == 40
                && DemonWorlds.phase(p.serverLevel()) == DemonWorlds.Phase.OPEN) late(p, false);
    }

    private ChapterNotice() {}
}
