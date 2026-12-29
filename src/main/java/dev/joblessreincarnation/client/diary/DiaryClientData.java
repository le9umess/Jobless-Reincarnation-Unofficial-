package dev.joblessreincarnation.client.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import org.jetbrains.annotations.Nullable;

/** Shared by the book and the journal tab. All reads and deliveries are on the client thread. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class DiaryClientData {
    private static @Nullable Connection connection;
    private static DiarySnapshotPayload latest = DiarySnapshotPayload.EMPTY;
    private static boolean bookRequested;
    private static boolean announcement;

    public static DiarySnapshotPayload latest() { return latest; }

    public static void requestChart() {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection.getConnection().isConnected() && latest.chart().visible())
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    dev.joblessreincarnation.network.RequestSeaChartPayload.INSTANCE);
    }

    public static boolean takeBookRequest() {
        boolean requested = bookRequested;
        bookRequested = false;
        return requested;
    }

    public static boolean takeAnnouncement() {
        boolean pending = announcement;
        announcement = false;
        return pending;
    }

    public static void receive(Connection source, DiarySnapshotPayload next) {
        var active = Minecraft.getInstance().getConnection();
        if (!source.isConnected() || active == null || active.getConnection() != source) return;
        select(source);
        if (next.revision() <= latest.revision()) return;
        latest = next;
        bookRequested |= next.openBook();
        announcement |= next.announce();
    }

    @SubscribeEvent private static void login(ClientPlayerNetworkEvent.LoggingIn event) { select(event.getConnection()); }
    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (event.getConnection() == null || connection == event.getConnection()) select(null);
    }

    private static void select(@Nullable Connection next) {
        if (connection == next) return;
        connection = next;
        latest = DiarySnapshotPayload.EMPTY;
        bookRequested = false;
        announcement = false;
    }

    private DiaryClientData() {}
}
