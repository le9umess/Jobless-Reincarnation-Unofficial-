package dev.joblessreincarnation.client.diary;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.VillageAbsenceBanner;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.worldgen.buena.VillageAbsence;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The diary opened from the item, in the brass series: the dialogue box's frame, nameplate and close button around two
 * parchment pages with a brass spine, the newest page on the right. Round brass buttons turn one page at a time and a
 * row of small diamonds shows which pages are open; narrow windows show one page. It reads the same snapshot as the
 * journal's diary tab.
 */
public final class DiaryBookScreen extends Screen {
    private static final String KEY = "screen.jobless_reincarnation.diary.";
    private static final int SPREAD_WIDTH = 360, PAGE_HEIGHT = 152;
    /** The frame around the pages: 13 above, then the gap, the turn buttons and the lower edge. */
    private static final int CHROME = 38;
    private static final int BUTTON = 11, PIP = 5, PIP_STEP = 8;
    private static final int GOLD = 0xD2A459, LIT = 0xF2E7CD, PALE = 0xC9C0A9, FAINT = 0x5D5443;
    private static final ResourceLocation PANEL = sprite("dialogue/panel"), NOTCH = sprite("dialogue/panel_notch"),
            NAMEPLATE = sprite("dialogue/nameplate"), CLOSE = sprite("dialogue/button_close"),
            CLOSE_HOVER = sprite("dialogue/button_close_hover"), EMBLEM = sprite("diary/emblem"),
            PARCHMENT = sprite("diary/page"), SPINE = sprite("diary/spine"),
            BACK = sprite("diary/page_prev"), BACK_HOVER = sprite("diary/page_prev_hover"),
            BACK_OFF = sprite("diary/page_prev_disabled"), FORWARD = sprite("diary/page_next"),
            FORWARD_HOVER = sprite("diary/page_next_hover"), FORWARD_OFF = sprite("diary/page_next_disabled"),
            PIP_ON = sprite("diary/pip_on"), PIP_OFF = sprite("diary/pip");
    private final LocalPlayer owner;
    private final ClientLevel world;
    private @Nullable Component absenceText;
    private @Nullable VillageAbsenceBanner absenceBanner;
    private final DiaryPageView leftPage = new DiaryPageView(DiaryPageView.Style.BOOK),
            rightPage = new DiaryPageView(DiaryPageView.Style.BOOK);
    private long revision = -1;
    /** The shown page, or the right-hand one of a spread. */
    private int index = -1;
    private String indexPage;
    private boolean spread, followNewest = true;
    private int left, top, bookWidth, pageTop, pageWidth, pageHeight, noticeSpace, leftX, rightX, barY;
    private Button previous, next;

    public DiaryBookScreen() {
        super(Component.translatable(KEY + "title"));
        owner = Minecraft.getInstance().player;
        world = Minecraft.getInstance().level;
    }

    @Override
    protected void init() {
        bookWidth = Math.min(400, width - 16);
        int pageArea = Math.clamp(height - CHROME - 16, 80, PAGE_HEIGHT);
        absenceText = owner == null ? null : VillageAbsence.banner(owner);
        absenceBanner = VillageAbsenceBanner.measure(font, absenceText, bookWidth - 20, pageArea - 3, 60);
        noticeSpace = absenceBanner == null ? 0 : absenceBanner.height() + 3;
        pageHeight = pageArea - noticeSpace;
        spread = bookWidth >= SPREAD_WIDTH;
        left = (width - bookWidth) / 2;
        // The nameplate stands 7 above the frame.
        top = Math.max(8, Math.floorDiv(height - pageArea - CHROME, 2) - 4);
        if (absenceBanner != null) absenceBanner.addAction(this, left + 10, top + 13, bookWidth - 20, this::addRenderableWidget);
        pageTop = top + 13 + noticeSpace;
        pageWidth = spread ? (bookWidth - 26) / 2 : bookWidth - 20;
        leftX = left + 10;
        rightX = spread ? leftX + pageWidth + 6 : leftX;
        barY = pageTop + pageHeight + 5;
        previous = addRenderableWidget(new TurnButton(left + 12, barY, true, text("previous"), button -> turn(-1)));
        next = addRenderableWidget(new TurnButton(left + bookWidth - 12, barY, false, text("next"), button -> turn(1)));
        addRenderableWidget(new CloseButton(left + bookWidth - 19, top - 3, button -> onClose()));
        refresh();
    }

    /** A fresh right-click while reading turns back to the newest page. */
    void showNewest() {
        followNewest = true;
        refresh();
    }

    private int first(int pages) {
        return pages == 0 ? -1 : spread ? Math.min(1, pages - 1) : 0;
    }

    private void turn(int by) {
        var pages = DiaryClientData.latest().pages();
        if (pages.isEmpty()) return;
        index = Math.clamp(index + by, first(pages.size()), pages.size() - 1);
        indexPage = pages.get(index).id();
        followNewest = index == pages.size() - 1;
        lay(DiaryClientData.latest());
    }

    /** Re-reads the snapshot: the newest page stays in view if it was, otherwise the same page does. */
    private void refresh() {
        DiarySnapshotPayload snapshot = DiaryClientData.latest();
        revision = snapshot.revision();
        var pages = snapshot.pages();
        if (pages.isEmpty()) {
            index = -1;
        } else {
            int kept = -1;
            for (int i = 0; i < pages.size(); i++) if (pages.get(i).id().equals(indexPage)) kept = i;
            index = followNewest || kept < 0 ? pages.size() - 1 : kept;
            index = Math.clamp(index, first(pages.size()), pages.size() - 1);
            indexPage = pages.get(index).id();
        }
        lay(snapshot);
    }

    private void lay(DiarySnapshotPayload snapshot) {
        if (spread) leftPage.layout(font, leftX, pageTop, pageWidth, pageHeight, snapshot, index - 1);
        else leftPage.layout(font, 0, 0, 1, 1, snapshot, -1);
        rightPage.layout(font, rightX, pageTop, pageWidth, pageHeight, snapshot, index);
        // Facing pages share the taller header, so a title moved under its page number keeps both memories level.
        int headerLines = Math.max(leftPage.headerLines(), rightPage.headerLines());
        if (leftPage.headerLines() > 0 && leftPage.headerLines() < headerLines)
            leftPage.layout(font, leftX, pageTop, pageWidth, pageHeight, snapshot, index - 1, headerLines);
        if (rightPage.headerLines() > 0 && rightPage.headerLines() < headerLines)
            rightPage.layout(font, rightX, pageTop, pageWidth, pageHeight, snapshot, index, headerLines);
        int count = snapshot.pages().size();
        previous.active = count > 0 && index > first(count);
        next.active = count > 0 && index < count - 1;
    }

    @Override
    public void tick() {
        if (minecraft == null || owner == null || minecraft.player != owner || minecraft.level != world
                || !owner.isAlive() || owner.isSpectator()) {
            onClose();
            return;
        }
        if (!Objects.equals(absenceText, VillageAbsence.banner(owner))
                || (absenceBanner != null && absenceBanner.actionAvailabilityChanged())) {
            rebuildWidgets();
            return;
        }
        if (DiaryClientData.latest().revision() != revision) refresh();
    }

    @Override
    public Component getNarrationMessage() {
        Component narration = super.getNarrationMessage();
        return absenceText == null ? narration : narration.copy().append("\n").append(absenceText);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x850B1018);
        RenderSystem.enableBlend();
        graphics.blitSprite(PANEL, left, top, bookWidth, pageHeight + noticeSpace + CHROME);
        graphics.blitSprite(NOTCH, left + bookWidth / 2 - 2, top, 4, 6);
        graphics.blitSprite(NAMEPLATE, left + 8, top - 7, font.width(title) + 21, 14);
        graphics.blitSprite(EMBLEM, left + 13, top - 4, 7, 9);
        graphics.drawString(font, title, left + 23, top - 4, GOLD, true);
        graphics.blitSprite(PARCHMENT, leftX, pageTop, pageWidth, pageHeight);
        if (spread) {
            graphics.blitSprite(SPINE, leftX + pageWidth, pageTop, 6, pageHeight);
            graphics.blitSprite(PARCHMENT, rightX, pageTop, pageWidth, pageHeight);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (absenceBanner != null) absenceBanner.render(graphics, font, left + 10, top + 13, bookWidth - 20);
        leftPage.render(graphics, font);
        rightPage.render(graphics, font);
        var snapshot = DiaryClientData.latest();
        int count = snapshot.pages().size();
        if (count > 0) {
            renderPlace(graphics, count);
            return;
        }
        Component note = text(snapshot.revision() == 0 ? "loading" : "empty");
        int room = pageWidth - 18, y = pageTop + pageHeight / 2 - 4;
        if (font.width(note) <= room)
            graphics.drawString(font, note, rightX + (pageWidth - font.width(note)) / 2, y, DiaryPageView.MUTED, false);
        else graphics.drawWordWrap(font, note, rightX + 9, y, room, DiaryPageView.MUTED);
    }

    /** A diamond for each page, the open ones lit; when they no longer fit, the open page numbers instead. */
    private void renderPlace(GuiGraphics graphics, int count) {
        int from = previous.getX() + previous.getWidth() + 6, to = next.getX() - 6;
        int row = count * PIP_STEP - (PIP_STEP - PIP), start = left + (bookWidth - row) / 2;
        if (start >= from && start + row <= to) {
            RenderSystem.enableBlend();
            for (int i = 0; i < count; i++) {
                boolean open = i == index || spread && i == index - 1;
                graphics.blitSprite(open ? PIP_ON : PIP_OFF, start + i * PIP_STEP, barY + 3, PIP, PIP);
            }
            return;
        }
        String open = (spread && index > 0 ? index + "–" : "") + (index + 1);
        String place = open + " / " + count;
        graphics.drawString(font, place, (from + to - font.width(place)) / 2, barY + 2, PALE, true);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int pixels = (int) Math.round(-scrollY * 22);
        if (leftPage.contains(mouseX, mouseY) && leftPage.scroll(pixels)) return true;
        if (rightPage.contains(mouseX, mouseY) && rightPage.scroll(pixels)) return true;
        if (scrollY != 0) turn(scrollY > 0 ? -1 : 1);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
            turn(-1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
            turn(1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_HOME || keyCode == GLFW.GLFW_KEY_END) {
            turn(keyCode == GLFW.GLFW_KEY_HOME ? -DiarySnapshotPayload.MAX_PAGES : DiarySnapshotPayload.MAX_PAGES);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static Component text(String key) { return Component.translatable(KEY + key); }

    private static ResourceLocation sprite(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    /** A round brass button with its word beside it; the pair is one target. */
    private static final class TurnButton extends Button {
        private final boolean back;

        /** edge is the left end of the back button, or the right end of the forward one. */
        TurnButton(int edge, int y, boolean back, Component label, OnPress press) {
            super(back ? edge : edge - widthFor(label), y, widthFor(label), BUTTON, label, press, DEFAULT_NARRATION);
            this.back = back;
        }

        private static int widthFor(Component label) {
            return Minecraft.getInstance().font.width(label) + BUTTON + 4;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean lit = active && isHoveredOrFocused();
            var icon = back ? !active ? BACK_OFF : lit ? BACK_HOVER : BACK
                    : !active ? FORWARD_OFF : lit ? FORWARD_HOVER : FORWARD;
            RenderSystem.enableBlend();
            graphics.blitSprite(icon, back ? getX() : getX() + getWidth() - BUTTON, getY(), BUTTON, BUTTON);
            graphics.drawString(Minecraft.getInstance().font, getMessage(), back ? getX() + BUTTON + 4 : getX(),
                    getY() + 2, !active ? FAINT : lit ? LIT : PALE, true);
        }
    }

    /** The dialogue box's close button. */
    private static final class CloseButton extends Button {
        CloseButton(int x, int y, OnPress press) {
            super(x, y, BUTTON, BUTTON, CommonComponents.GUI_DONE, press, DEFAULT_NARRATION);
            setTooltip(Tooltip.create(CommonComponents.GUI_DONE));
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            RenderSystem.enableBlend();
            graphics.blitSprite(isHoveredOrFocused() ? CLOSE_HOVER : CLOSE, getX(), getY(), BUTTON, BUTTON);
        }
    }
}
