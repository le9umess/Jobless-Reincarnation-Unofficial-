package dev.joblessreincarnation.client.diary;

import dev.joblessreincarnation.client.JournalPage;
import dev.joblessreincarnation.diary.DiaryChapter;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Read-only recap of the shared chapter, with the reader's current book or journal as its return screen. */
final class DiaryChapterReviewScreen extends Screen implements JournalPage {
    private final Screen parent;
    private final LocalPlayer owner;
    private final ClientLevel world;

    private DiaryChapterReviewScreen(Screen parent, LocalPlayer owner, ClientLevel world) {
        super(label());
        this.parent = parent;
        this.owner = owner;
        this.world = world;
    }

    static Component label() {
        return Component.translatable(DiaryChapter.REVIEW_BUTTON);
    }

    static boolean offered(DiarySnapshotPayload snapshot, int index) {
        return index >= 0 && index < snapshot.pages().size() && DiaryChapter.offersReview(snapshot.pages().get(index));
    }

    private static boolean currentChapterOffersReview() {
        return DiaryClientData.latest().pages().stream().anyMatch(DiaryChapter::offersReview);
    }

    static Button button(Screen parent, int x, int y, int width) {
        return Button.builder(label(), ignored -> {
            var client = Minecraft.getInstance();
            if (client.screen == parent && client.player != null && client.level != null && currentChapterOffersReview()) {
                client.setScreen(new DiaryChapterReviewScreen(parent, client.player, client.level));
            }
        }).bounds(x, y, width, 16).build();
    }

    private boolean validReader() {
        return minecraft != null && minecraft.player == owner && minecraft.level == world
                && owner.isAlive() && !owner.isSpectator() && currentChapterOffersReview();
    }

    @Override
    protected void init() {
        int textWidth = Math.clamp(width - 40, 64, 356);
        int textHeight = Math.clamp(height - 92, 40, 120);
        int textTop = (height - textHeight - 30) / 2;
        int left = (width - textWidth) / 2;
        addRenderableWidget(new FittingMultiLineTextWidget(left, textTop, textWidth, textHeight,
                Component.translatable(DiaryChapter.REVIEW_BODY), font));
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, ignored -> onClose())
                .bounds(width / 2 - 45, textTop + textHeight + 10, 90, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int textHeight = Math.clamp(height - 92, 40, 120);
        graphics.drawCenteredString(font, title, width / 2, (height - textHeight - 30) / 2 - 18, 0xFFFFFF);
    }

    @Override
    public void tick() {
        if (!validReader()) onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null && minecraft.screen == this) minecraft.setScreen(validReader() ? parent : null);
    }
}
