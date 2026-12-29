package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.site.IslandChart;
import dev.joblessreincarnation.worldgen.demon.site.SurveyPrompt;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.FirstFire;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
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
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class PlayerDiary {
    private static final class Session {
        long revision;
        DiaryNodes table;
        DiaryNodes.View last;
        int chartAt = Integer.MIN_VALUE;
        ServerPlayer reader;
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        SeaChart chart = SeaChart.EMPTY;
        final WildNotes.Notice wild = new WildNotes.Notice();
        final MigurdDiary.Cache migurd = new MigurdDiary.Cache();
        final JourneyDiary.Cache journey = new JourneyDiary.Cache();
    }
    // Respawn keeps the play connection. A reconnect, even with the same UUID, establishes a quiet baseline.
    private static final Map<ServerGamePacketListenerImpl, Session> SESSIONS = Collections.synchronizedMap(new WeakHashMap<>());

    private static boolean reader(ServerPlayer player) {
        return player.connection != null && !player.isFakePlayer() && !player.isRemoved()
                && (player.isAlive() || DiaryFacts.showsSharedChapter(player));
    }

    private static DiaryHistory history(ServerPlayer player) {
        return player.hasData(ModAttachments.DIARY) ? player.getData(ModAttachments.DIARY) : DiaryHistory.EMPTY;
    }

    static void wildThreat(ServerPlayer player) {
        var session = SESSIONS.get(player.connection);
        if (session != null && session.reader == player) session.wild.threat(player.serverLevel().getGameTime());
    }

    static void wildEntry(ServerPlayer player) {
        var session = SESSIONS.get(player.connection);
        if (session != null && session.reader == player) session.wild.entry(player.serverLevel().getGameTime());
    }

    /** The existing journal request calls this before opening the menu. */
    public static void sync(ServerPlayer player) { refresh(player, false, true, false); }

    /** Only after a newly earned local clue or an authoritative win, never from a refresh packet. */
    public static void chartChanged(ServerPlayer player) {
        var session = SESSIONS.get(player.connection);
        if (session != null && session.reader == player) session.chartAt = Integer.MIN_VALUE;
        sync(player);
    }

    public static void requestChart(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        if (!server.isSameThread() || !reader(player) || !player.isAlive() || player.isSpectator()
                || player.connection.player != player || !player.connection.isAcceptingMessages()
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        var session = SESSIONS.get(player.connection);
        if (session == null || !session.chart.visible()) return;
        int tick = server.getTickCount();
        if (tick >= session.chartAt && (long)tick - session.chartAt < 5) return;
        refresh(player,false,true,false);
    }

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
        if (player.isAlive() && !player.isSpectator()) {
            tryIssue(player);
            SurveyPrompt.tick(player);
        }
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
        player.setData(ModAttachments.DIARY, new DiaryHistory(history.memoryIds(), true, history.wildNotes()));
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
    }

    /** Live commits may reveal or replace a page without adding another legacy memory ID.
     * Never announce a cache rebind, a map refresh, a reward receipt or a duplicate reply. */
    static boolean revealed(DiaryNodes.View before, DiaryNodes.View after,
                            @Nullable MigurdProgress village, @Nullable JourneyProgress journey) {
        if (village == null && journey == null) return false;
        for (var page : after.pages()) {
            boolean relevant = switch (page.id()) {
                case "migurd_village" -> village != null && village.step()==MigurdProgress.Step.TRAVEL;
                case "journey_camp" -> journey != null && journey.step()==JourneyProgress.Step.CLIMB;
                case "rikarisu_pass" -> journey != null && journey.step()==JourneyProgress.Step.COMPLETE;
                default -> false;
            };
            if (relevant && !before.pages().contains(page)) return true;
        }
        return false;
    }

    static void migurdChanged(ServerPlayer player, MigurdProgress updated) {
        refresh(player, false, false, false, updated, null);
    }

    static void journeyChanged(ServerPlayer player, JourneyProgress updated) {
        refresh(player, false, false, false, null, updated);
    }

    private static void refresh(ServerPlayer player, boolean quiet, boolean requested, boolean openBook) {
        refresh(player, quiet, requested, openBook, null, null);
    }

    private static void refresh(ServerPlayer player, boolean quiet, boolean requested, boolean openBook,
                                @Nullable MigurdProgress updated, @Nullable JourneyProgress journey) {
        if (!reader(player)) return;
        var session = SESSIONS.computeIfAbsent(player.connection, unused -> new Session());
        if (session.reader != player || session.dimension != player.serverLevel().dimension()) {
            session.wild.reset();
            if (session.reader != player) {
                session.migurd.reset();
                session.journey.reset();
            }
            session.reader = player;
            session.dimension = player.serverLevel().dimension();
            session.chart = SeaChart.EMPTY;
            session.chartAt = Integer.MIN_VALUE;
            FirstFire.restoreChartReader(player);
        }
        var table = DiaryNodes.current(player.serverLevel().getServer().getResourceManager());
        var fire = openBook ? FirstFire.forBook(player) : FirstFire.known(player);
        var now = DiaryFacts.read(player, VoyageService.firstArrivalForDiary(player), fire);
        var previous = history(player);
        var remembered = table.remember(previous, now);
        if (remembered != previous) player.setData(ModAttachments.DIARY, remembered);
        var view = session.migurd.view(player, table.view(remembered, now), fire, updated);
        boolean chartVisible = IslandChart.visible(player);
        if (chartVisible && IslandChart.needsAdvice(player)) view = table.surveyAdvice(view,now);
        view = session.journey.view(player, view, session.migurd.departure(), journey);
        view = DiaryNodes.campAdvice(player, view, openBook);
        boolean baseline = session.table != table || session.last == null;
        boolean wildlife = session.wild.take(player.serverLevel().getGameTime(),
                quiet || baseline || openBook || !player.isAlive() || player.isSpectator(), player.hurtTime > 0);
        if (!wildlife && !baseline && !requested && view.equals(session.last) && chartVisible == session.chart.visible()) return;
        boolean announce = wildlife || !quiet && !baseline && !session.last.pages().isEmpty()
                && (revealed(session.last, view, updated, journey) || remembered != previous
                && now.earned().stream().anyMatch(fact -> !fact.wild() && fact != DiaryFacts.Fact.BIRTH
                        && !previous.memoryIds().contains(fact.getSerializedName())
                        && remembered.memoryIds().contains(fact.getSerializedName())));
        session.table = table;
        session.last = view;
        if (!chartVisible) session.chart = SeaChart.EMPTY;
        else if (requested || baseline || !session.chart.visible()) {
            int tick = player.serverLevel().getServer().getTickCount();
            if (!session.chart.visible() || tick < session.chartAt || (long)tick - session.chartAt >= 5) {
                session.chart = IslandChart.snapshot(player);
                session.chartAt = tick;
            }
        }
        PacketDistributor.sendToPlayer(player, new DiarySnapshotPayload(++session.revision, view.pages(),
                view.advice(), announce, openBook, session.chart));
    }

    private PlayerDiary() {}
}
