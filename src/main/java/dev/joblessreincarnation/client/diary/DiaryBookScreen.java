package dev.joblessreincarnation.client.diary;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.JournalPage;
import dev.joblessreincarnation.client.VillageAbsenceBanner;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.SeaChart;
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
 * The diary opened from the item (or from the journal's Islands button), in the brass series: two parchment pages
 * with a brass spine (narrow windows show one page). Once {@link SeaChart#visible()} is true, a second bookmark tab
 * ("Islands") opens the Sea Chart on the left and selected island details on the right (on narrow windows, shows the
 * Sea Chart first and opens the single-island detail on click).
 */
public final class DiaryBookScreen extends Screen implements JournalPage {
    private static final String KEY = "screen.jobless_reincarnation.diary.";
    private static final String ATLAS = KEY + "atlas.";
    private static final int SPREAD_WIDTH = 360, PAGE_HEIGHT = 152;
    /** The frame around the pages: 13 above, then the gap, the turn buttons and the lower edge. */
    private static final int CHROME = 38;
    private static final int BUTTON = 11, PIP = 5, PIP_STEP = 8;
    private static final int TAB_WIDTH = 42, TAB_GAP = 3;
    private static final int GOLD = 0xD2A459, LIT = 0xF2E7CD, PALE = 0xC9C0A9, FAINT = 0x5D5443;
    private static final ResourceLocation PANEL = sprite("dialogue/panel"), NOTCH = sprite("dialogue/panel_notch"),
            NAMEPLATE = sprite("dialogue/nameplate"), CLOSE = sprite("dialogue/button_close"),
            CLOSE_HOVER = sprite("dialogue/button_close_hover"), EMBLEM = sprite("diary/emblem"),
            PARCHMENT = sprite("diary/page"), SPINE = sprite("diary/spine"),
            BACK = sprite("diary/page_prev"), BACK_HOVER = sprite("diary/page_prev_hover"),
            BACK_OFF = sprite("diary/page_prev_disabled"), FORWARD = sprite("diary/page_next"),
            FORWARD_HOVER = sprite("diary/page_next_hover"), FORWARD_OFF = sprite("diary/page_next_disabled"),
            PIP_ON = sprite("diary/pip_on"), PIP_OFF = sprite("diary/pip"),
            TAB = sprite("diary/tab"), TAB_SELECTED = sprite("diary/tab_selected");

    private final @Nullable Screen parent;
    private final LocalPlayer owner;
    private final ClientLevel world;
    private @Nullable Component absenceText;
    private @Nullable VillageAbsenceBanner absenceBanner;
    private final DiaryPageView leftPage = new DiaryPageView(DiaryPageView.Style.BOOK),
            rightPage = new DiaryPageView(DiaryPageView.Style.BOOK);
    private final SeaChartView seaChart = new SeaChartView();
    private long revision = -1;
    /** The shown diary page, or the right-hand one of a spread. */
    private int index = -1;
    private String indexPage;
    private boolean spread, followNewest = true;
    private boolean atlasMode;
    private boolean narrowDetail;
    private int islandIndex = -1;
    private boolean userPickedIsland;
    private int left, top, bookWidth, pageTop, pageWidth, pageHeight, noticeSpace, leftX, rightX, barY;
    private int tabStartX;
    private TurnButton previous, next;
    private Button review;

    public DiaryBookScreen() {
        this(null, false);
    }

    private DiaryBookScreen(@Nullable Screen parent, boolean openAtlas) {
        super(Component.translatable(KEY + "title"));
        this.parent = parent;
        this.atlasMode = openAtlas;
        owner = Minecraft.getInstance().player;
        world = Minecraft.getInstance().level;
    }

    /** Opens the brass book directly on the Islands Sea Chart, returning to {@code parent} when closed. */
    static DiaryBookScreen openAtlas(Screen parent) {
        DiaryClientData.requestChart();
        return new DiaryBookScreen(parent, true);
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
        // The nameplate stands 7 above the frame; tabs stand 12 above the frame.
        top = Math.max(14, Math.floorDiv(height - pageArea - CHROME, 2) - 4);
        int desiredTabX = left + Math.max(56, font.width(title) + 33);
        int maxTabX = left + bookWidth - (2 * TAB_WIDTH + TAB_GAP) - 23;
        tabStartX = Math.max(left + 8, Math.min(desiredTabX, maxTabX));
        if (absenceBanner != null) {
            absenceBanner.addAction(this, left + 10, top + 13, bookWidth - 20, this::addRenderableWidget);
        }
        pageTop = top + 13 + noticeSpace;
        pageWidth = spread ? (bookWidth - 26) / 2 : bookWidth - 20;
        leftX = left + 10;
        rightX = spread ? leftX + pageWidth + 6 : leftX;
        barY = pageTop + pageHeight + 5;
        previous = addRenderableWidget(new TurnButton(left + 12, barY, true, prevLabel(), button -> step(-1)));
        next = addRenderableWidget(new TurnButton(left + bookWidth - 12, barY, false, nextLabel(), button -> step(1)));
        int reviewLeft = previous.getX() + previous.getWidth() + 6;
        int reviewSpace = Math.max(1, next.getX() - 6 - reviewLeft);
        int reviewWidth = Math.min(reviewSpace, font.width(DiaryChapterReviewScreen.label()) + 12);
        review = addRenderableWidget(DiaryChapterReviewScreen.button(this,
                reviewLeft + (reviewSpace - reviewWidth) / 2, barY - 2, reviewWidth));
        addRenderableWidget(new CloseButton(left + bookWidth - 19, top - 3, button -> onClose()));
        refresh();
    }

    private Component prevLabel() {
        return Component.translatable(atlasMode ? ATLAS + "prev" : KEY + "previous");
    }

    private Component nextLabel() {
        return Component.translatable(atlasMode ? ATLAS + "next" : KEY + "next");
    }

    /** A fresh right-click while reading turns back to the newest diary page. */
    void showNewest() {
        atlasMode = false;
        narrowDetail = false;
        followNewest = true;
        refresh();
    }

    private void switchTab(boolean toAtlas) {
        DiarySnapshotPayload snapshot = DiaryClientData.latest();
        if (toAtlas && !snapshot.chart().visible()) {
            return;
        }
        if (atlasMode == toAtlas) {
            return;
        }
        atlasMode = toAtlas;
        narrowDetail = false;
        if (toAtlas) {
            userPickedIsland = false;
            seaChart.resetDetailScroll();
            DiaryClientData.requestChart();
        }
        syncTurnLabels();
        lay(DiaryClientData.latest());
    }

    private void syncTurnLabels() {
        if (previous != null) previous.setLabel(prevLabel(), left + 12);
        if (next != null) next.setLabel(nextLabel(), left + bookWidth - 12);
    }

    private int first(int pages) {
        return pages == 0 ? -1 : spread ? Math.min(1, pages - 1) : 0;
    }

    private void step(int by) {
        if (atlasMode) {
            turnIsland(by);
        } else {
            turn(by);
        }
    }

    private void turn(int by) {
        var pages = DiaryClientData.latest().pages();
        if (pages.isEmpty()) return;
        index = Math.clamp(index + by, first(pages.size()), pages.size() - 1);
        indexPage = pages.get(index).id();
        followNewest = index == pages.size() - 1;
        lay(DiaryClientData.latest());
    }

    private void turnIsland(int by) {
        var islands = DiaryClientData.latest().chart().islands();
        if (islands.isEmpty()) return;
        int nextIdx = Math.clamp(islandIndex + by, 0, islands.size() - 1);
        if (nextIdx != islandIndex) {
            islandIndex = nextIdx;
            userPickedIsland = true;
            seaChart.resetDetailScroll();
            lay(DiaryClientData.latest());
        }
    }

    private void selectIsland(int target, boolean openDetailOnNarrow) {
        var islands = DiaryClientData.latest().chart().islands();
        if (target < 0 || target >= islands.size()) return;
        if (target != islandIndex) {
            islandIndex = target;
            seaChart.resetDetailScroll();
        }
        userPickedIsland = true;
        if (!spread && openDetailOnNarrow) {
            narrowDetail = true;
        }
        lay(DiaryClientData.latest());
    }

    /** Re-reads the snapshot once per revision change. Never issues network requests from render/tick. */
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

        SeaChart chart = snapshot.chart();
        if (!chart.visible()) {
            atlasMode = false;
            narrowDetail = false;
        }
        if (chart.islands().isEmpty()) {
            islandIndex = -1;
            narrowDetail = false;
        } else if (!userPickedIsland || islandIndex < 0 || islandIndex >= chart.islands().size()) {
            int serverSel = chart.selected();
            islandIndex = (serverSel >= 0 && serverSel < chart.islands().size()) ? serverSel : 0;
        }
        syncTurnLabels();
        lay(snapshot);
    }

    private void lay(DiarySnapshotPayload snapshot) {
        if (atlasMode) {
            int count = snapshot.chart().islands().size();
            previous.active = count > 1 && islandIndex > 0;
            next.active = count > 1 && islandIndex < count - 1;
            review.visible = review.active = false;
            return;
        }
        if (spread) leftPage.layout(font, leftX, pageTop, pageWidth, pageHeight, snapshot, index - 1);
        else leftPage.layout(font, 0, 0, 1, 1, snapshot, -1);
        rightPage.layout(font, rightX, pageTop, pageWidth, pageHeight, snapshot, index);
        int headerLines = Math.max(leftPage.headerLines(), rightPage.headerLines());
        if (leftPage.headerLines() > 0 && leftPage.headerLines() < headerLines)
            leftPage.layout(font, leftX, pageTop, pageWidth, pageHeight, snapshot, index - 1, headerLines);
        if (rightPage.headerLines() > 0 && rightPage.headerLines() < headerLines)
            rightPage.layout(font, rightX, pageTop, pageWidth, pageHeight, snapshot, index, headerLines);
        int count = snapshot.pages().size();
        previous.active = count > 0 && index > first(count);
        next.active = count > 0 && index < count - 1;
        review.visible = review.active = review.getWidth() >= 20
                && (DiaryChapterReviewScreen.offered(snapshot, index)
                    || spread && DiaryChapterReviewScreen.offered(snapshot, index - 1));
    }

    private boolean validReader() {
        return minecraft != null && owner != null && minecraft.player == owner && minecraft.level == world
                && owner.isAlive() && !owner.isSpectator();
    }

    @Override
    public void tick() {
        if (!validReader()) {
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
    public void onClose() {
        if (minecraft != null && minecraft.screen == this) {
            minecraft.setScreen(parent != null && validReader() ? parent : null);
        }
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
        boolean showTabs = DiaryClientData.latest().chart().visible();
        if (showTabs) {
            renderBookmarkTab(graphics, 0, false);
            renderBookmarkTab(graphics, 1, false);
        }
        graphics.blitSprite(PANEL, left, top, bookWidth, pageHeight + noticeSpace + CHROME);
        graphics.blitSprite(NOTCH, left + bookWidth / 2 - 2, top, 4, 6);
        if (showTabs) {
            renderBookmarkTab(graphics, atlasMode ? 1 : 0, true);
        }
        graphics.blitSprite(NAMEPLATE, left + 8, top - 7, font.width(title) + 21, 14);
        graphics.blitSprite(EMBLEM, left + 13, top - 4, 7, 9);
        graphics.drawString(font, title, left + 23, top - 4, GOLD, true);
        graphics.blitSprite(PARCHMENT, leftX, pageTop, pageWidth, pageHeight);
        if (spread) {
            graphics.blitSprite(SPINE, leftX + pageWidth, pageTop, 6, pageHeight);
            graphics.blitSprite(PARCHMENT, rightX, pageTop, pageWidth, pageHeight);
        }
    }

    private void renderBookmarkTab(GuiGraphics graphics, int tabIndex, boolean activePass) {
        boolean isActive = (tabIndex == 1) == atlasMode;
        if (isActive != activePass) {
            return;
        }
        int tx = tabStartX + tabIndex * (TAB_WIDTH + TAB_GAP);
        int ty = isActive ? top - 12 : top - 10;
        int th = isActive ? 15 : 13;
        graphics.blitSprite(isActive ? TAB_SELECTED : TAB, tx, ty, TAB_WIDTH, th);
        Component label = Component.translatable(tabIndex == 0 ? KEY + "tab.diary" : KEY + "tab.atlas");
        int lx = tx + (TAB_WIDTH - font.width(label)) / 2;
        graphics.drawString(font, label, lx, ty + (isActive ? 3 : 2),
                isActive ? DiaryPageView.INK : DiaryPageView.MUTED, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (absenceBanner != null) absenceBanner.render(graphics, font, left + 10, top + 13, bookWidth - 20);
        var snapshot = DiaryClientData.latest();
        if (atlasMode && snapshot.chart().visible()) {
            SeaChart chart = snapshot.chart();
            if (spread) {
                seaChart.renderChart(graphics, font, leftX, pageTop, pageWidth, pageHeight,
                        chart, islandIndex, false, mouseX, mouseY);
                seaChart.renderDetail(graphics, font, rightX, pageTop, pageWidth, pageHeight,
                        chart, islandIndex, false, mouseX, mouseY);
            } else if (narrowDetail) {
                seaChart.renderDetail(graphics, font, leftX, pageTop, pageWidth, pageHeight,
                        chart, islandIndex, true, mouseX, mouseY);
            } else {
                seaChart.renderChart(graphics, font, leftX, pageTop, pageWidth, pageHeight,
                        chart, islandIndex, true, mouseX, mouseY);
            }
            renderAtlasPlace(graphics, chart.islands().size());
            if (spread || !narrowDetail) {
                seaChart.renderChartTooltip(graphics, font, chart, islandIndex, mouseX, mouseY);
            }
            return;
        }

        leftPage.render(graphics, font);
        rightPage.render(graphics, font);
        int count = snapshot.pages().size();
        if (count > 0) {
            if (!review.visible) renderPlace(graphics, count);
            return;
        }
        Component note = text(snapshot.revision() == 0 ? "loading" : "empty");
        int room = pageWidth - 18, y = pageTop + pageHeight / 2 - 4;
        if (font.width(note) <= room)
            graphics.drawString(font, note, rightX + (pageWidth - font.width(note)) / 2, y, DiaryPageView.MUTED, false);
        else graphics.drawWordWrap(font, note, rightX + 9, y, room, DiaryPageView.MUTED);
    }

    private void renderAtlasPlace(GuiGraphics graphics, int count) {
        if (count <= 0) return;
        int from = previous.getX() + previous.getWidth() + 6;
        int to = next.getX() - 6;
        String place = (Math.clamp(islandIndex, 0, count - 1) + 1) + " / " + count;
        graphics.drawString(font, place, (from + to - font.width(place)) / 2, barY + 2, PALE, true);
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
        String open = (spread && index > 0 ? index + "\u2013" : "") + (index + 1);
        String place = open + " / " + count;
        graphics.drawString(font, place, (from + to - font.width(place)) / 2, barY + 2, PALE, true);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (DiaryClientData.latest().chart().visible()) {
                for (int tabIndex = 0; tabIndex < 2; tabIndex++) {
                    int tx = tabStartX + tabIndex * (TAB_WIDTH + TAB_GAP);
                    int ty = top - 12;
                    if (mouseX >= tx && mouseX < tx + TAB_WIDTH && mouseY >= ty && mouseY < top + 2) {
                        switchTab(tabIndex == 1);
                        return true;
                    }
                }
            }
            if (atlasMode) {
                if (!spread && narrowDetail && seaChart.hitBackPill(mouseX, mouseY)) {
                    narrowDetail = false;
                    return true;
                }
                if (spread || !narrowDetail) {
                    int hit = seaChart.hitTestChart(mouseX, mouseY, islandIndex);
                    if (hit >= 0) {
                        selectIsland(hit, true);
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int pixels = (int) Math.round(-scrollY * 22);
        if (atlasMode) {
            if ((spread || narrowDetail) && seaChart.containsDetail(mouseX, mouseY) && seaChart.scrollDetail(pixels)) {
                return true;
            }
            if (scrollY != 0) turnIsland(scrollY > 0 ? -1 : 1);
            return true;
        }
        if (leftPage.contains(mouseX, mouseY) && leftPage.scroll(pixels)) return true;
        if (rightPage.contains(mouseX, mouseY) && rightPage.scroll(pixels)) return true;
        if (scrollY != 0) turn(scrollY > 0 ? -1 : 1);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (atlasMode && !spread && narrowDetail && keyCode == GLFW.GLFW_KEY_BACKSPACE) {
            narrowDetail = false;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
            step(-1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
            step(1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_HOME || keyCode == GLFW.GLFW_KEY_END) {
            int delta = keyCode == GLFW.GLFW_KEY_HOME ? -1024 : 1024;
            step(delta);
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

        TurnButton(int edge, int y, boolean back, Component label, OnPress press) {
            super(back ? edge : edge - widthFor(label), y, widthFor(label), BUTTON, label, press, DEFAULT_NARRATION);
            this.back = back;
        }

        void setLabel(Component label, int edge) {
            int nextWidth = widthFor(label);
            setMessage(label);
            setWidth(nextWidth);
            setX(back ? edge : edge - nextWidth);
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
