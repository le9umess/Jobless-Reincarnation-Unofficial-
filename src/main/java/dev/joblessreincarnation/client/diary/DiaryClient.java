package dev.joblessreincarnation.client.diary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.HudConfig;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Acts once on each book request and new-page notice the diary data hands over. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class DiaryClient {
    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.player == null) return;
        if (DiaryClientData.takeBookRequest()) openBook(client);
        if (DiaryClientData.takeAnnouncement() && (!HudConfig.SPEC.isLoaded() || HudConfig.DIARY_PAGE_HINT.get()))
            DiaryToast.show(client);
    }

    /** Preserve the existing position wherever the page reminder does not cover the route plate. */
    public static int routeTop(Minecraft client, int guiWidth, int right, int y, int height) {
        return DiaryToast.avoid(client, guiWidth, right, y, height);
    }

    /** Occupied top-right box ({left, top, right, bottom}, right/bottom exclusive) of the diary toast, or null. */
    public static int[] toastBox(Minecraft client, int guiWidth) {
        return DiaryToast.occupied(client, guiWidth);
    }

    /** The server answered a right-click with the book. Another open screen keeps its place. */
    private static void openBook(Minecraft client) {
        if (client.screen instanceof DiaryBookScreen book) book.showNewest();
        else if (client.screen == null && client.player.isAlive() && !client.player.isSpectator())
            client.setScreen(new DiaryBookScreen());
    }

    private DiaryClient() {}
}
