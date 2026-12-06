package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class PlayerDiary {
    private static final class Session {
        long revision;
        DiaryNodes table;
        DiaryNodes.View last;
    }
    // Respawn keeps the play connection. A reconnect, even with the same UUID, establishes a quiet baseline.
    private static final Map<ServerGamePacketListenerImpl, Session> SESSIONS = Collections.synchronizedMap(new WeakHashMap<>());

    private static boolean reader(ServerPlayer player) {
        return player.connection != null && !player.isFakePlayer() && player.isAlive() && !player.isRemoved();
    }

    private static DiaryHistory history(ServerPlayer player) {
        return player.hasData(ModAttachments.DIARY) ? player.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
    }

    /** The existing journal request calls this before opening the menu. */
    public static void sync(ServerPlayer player) { refresh(player, false, true, false); }

    static void openBook(ServerPlayer player) { refresh(player, false, true, true); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player, true, true, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player, true, true, false);
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) SESSIONS.remove(player.connection);
    }

    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !reader(player)) return;
        if (!player.isSpectator()) tryIssue(player);
        if ((player.tickCount + player.getId()) % 20 == 0) refresh(player, false, false, false);
    }

    static void tryIssue(ServerPlayer player) {
        var history = history(player);
        if (history.issued() || !DiaryFacts.named(player)) return;
        var inventory = player.getInventory();
        // A full creative inventory can report success for an item it discarded. Reserve a real slot first.
        int slot = inventory.getFreeSlot();
        if (slot < 0) return;
        inventory.setItem(slot, ModContent.DIARY.get().getDefaultInstance());
        player.setData(ModAttachments.DIARY, new DiaryHistory(history.memoryIds(), true));
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
    }

    private static void refresh(ServerPlayer player, boolean quiet, boolean requested, boolean openBook) {
        if (!reader(player)) return;
        var session = SESSIONS.computeIfAbsent(player.connection, unused -> new Session());
        var table = DiaryNodes.current(player.serverLevel().getServer().getResourceManager());
        var now = DiaryFacts.read(player);
        var previous = history(player);
        var remembered = table.remember(previous, now);
        if (remembered != previous) player.setData(ModAttachments.DIARY, remembered);
        var view = table.view(remembered, now);
        boolean baseline = session.table != table || session.last == null;
        if (!baseline && !requested && view.equals(session.last)) return;
        boolean announce = !quiet && !baseline && !session.last.pages().isEmpty() && remembered != previous
                && now.earned().stream().anyMatch(fact -> fact != DiaryFacts.Fact.BIRTH
                        && !previous.memoryIds().contains(fact.getSerializedName())
                        && remembered.memoryIds().contains(fact.getSerializedName()));
        session.table = table;
        session.last = view;
        PacketDistributor.sendToPlayer(player, new DiarySnapshotPayload(++session.revision, view.pages(), view.advice(), announce, openBook));
    }

    private PlayerDiary() {}
}
