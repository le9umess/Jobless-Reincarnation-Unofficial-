package dev.joblessreincarnation.client.diary;

import dev.joblessreincarnation.client.JournalPage;
import dev.joblessreincarnation.client.JournalTabs;
import dev.joblessreincarnation.client.VillageAbsenceBanner;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.worldgen.buena.VillageAbsence;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The journal's first tab: the reader's own diary, the same snapshot the book shows. Pages are listed newest first on
 * the left; the chosen one is read on the right. Once {@code snapshot.chart().visible()} is true, an "Islands" button
 * opens the shared Sea Chart view inside {@link DiaryBookScreen} and returns here when closed.
 */
public final class DiaryTabScreen extends Screen implements JournalPage {
    private static final String KEY = "screen.jobless_reincarnation.diary.";
    private static final int ROW_HEIGHT = 23, ROW_GAP = 3;
    private @Nullable Component absenceText;
    private @Nullable VillageAbsenceBanner absenceBanner;
    private final LocalPlayer owner;
    private final ClientLevel world;
    private final DiaryPageView view = new DiaryPageView(DiaryPageView.Style.JOURNAL);
    private final List<PageRow> rows = new ArrayList<>();
    private JournalTabs tabs;
    private Button review;
    private Button atlasButton;
    /** The snapshot the rows were built from; the next tick rebuilds when a newer one has arrived. */
    private DiarySnapshotPayload shown = DiarySnapshotPayload.EMPTY;
    private String selected;
    private boolean followNewest = true;
    private int left, top, panelWidth, panelHeight, bodyTop, bodyBottom, navX, navWidth, detailX, detailWidth;
    private int navScroll, maximumNavScroll;

    public DiaryTabScreen() {
        super(Component.translatable("screen.jobless_reincarnation.journal.tab.diary"));
        owner = Minecraft.getInstance().player;
        world = Minecraft.getInstance().level;
    }

    @Override
    protected void init() {
        // The spell tab's own measurements, so the panel does not jump between tabs.
        int spellRows = SpellCatalog.values().length - 1;
        panelWidth = Math.min(392, width - 16);
        panelHeight = Math.min(Math.max(220, 90 + spellRows * 23 + (spellRows - 1) * 3), height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        bodyBottom = top + panelHeight - 50;
        absenceText = validOwner() ? VillageAbsence.banner(owner) : null;
        absenceBanner = VillageAbsenceBanner.measure(font, absenceText, panelWidth - 30,
                bodyBottom - (top + 36), 32);
        bodyTop = absenceBanner == null ? top + 40 : top + 36 + absenceBanner.height();
        if (absenceBanner != null) absenceBanner.addAction(this, left + 15, top + 34, panelWidth - 30, this::addRenderableWidget);
        navX = left + 12;
        navWidth = Math.min(106, Math.max(80, panelWidth / 3 - 6));
        detailX = left + navWidth + 26;
        detailWidth = panelWidth - navWidth - 38;
        tabs = new JournalTabs(font, left, top, panelWidth, 72, JournalTabs.Tab.DIARY, this::addRenderableWidget);
        addRenderableWidget(Button.builder(Component.translatable("screen.jobless_reincarnation.journal.naming"), button -> {
                    if (validOwner()) dev.joblessreincarnation.client.naming.NamingClient.open(
                            dev.joblessreincarnation.client.naming.NamingClient.current());
                }).bounds(left + panelWidth - 84, top + 10, 72, 20)
                .tooltip(Tooltip.create(Component.translatable("screen.jobless_reincarnation.journal.naming_hint"))).build());
        atlasButton = addRenderableWidget(Button.builder(Component.translatable(KEY + "tab.atlas"), button -> {
                    if (validOwner() && shown.chart().visible() && minecraft != null) {
                        minecraft.setScreen(DiaryBookScreen.openAtlas(this));
                    }
                }).bounds(left + panelWidth - 142, top + panelHeight - 42, 60, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(left + panelWidth - 76, top + panelHeight - 42, 64, 20).build());
        int reviewWidth = Math.min(detailWidth, font.width(DiaryChapterReviewScreen.label()) + 12);
        review = addRenderableWidget(DiaryChapterReviewScreen.button(this, detailX, bodyBottom - 17, reviewWidth));
        rows.clear();
        shown = DiaryClientData.latest();
        atlasButton.visible = atlasButton.active = shown.chart().visible();
        var pages = shown.pages();
        if (!pages.isEmpty() && (followNewest || indexOf(pages, selected) < 0)) selected = pages.getLast().id();
        for (int position = 0; position < pages.size(); position++) {
            rows.add(addWidget(new PageRow(pages.size() - 1 - position, pages.get(pages.size() - 1 - position), position,
                    position == 0)));
        }
        maximumNavScroll = Math.max(0, rows.size() * (ROW_HEIGHT + ROW_GAP) - ROW_GAP - (bodyBottom - bodyTop));
        setNavScroll(navScroll);
        lay();
        int chosen = indexOf(pages, selected);
        if (chosen >= 0) ensureVisible(rows.get(pages.size() - 1 - chosen));
    }

    private static int indexOf(List<DiarySnapshotPayload.Page> pages, String id) {
        for (int i = 0; i < pages.size(); i++) if (pages.get(i).id().equals(id)) return i;
        return -1;
    }

    private void lay() {
        int index = indexOf(shown.pages(), selected);
        review.visible = review.active = DiaryChapterReviewScreen.offered(shown, index);
        int detailHeight = bodyBottom - bodyTop - (review.visible ? 20 : 0);
        view.layout(font, detailX, bodyTop, detailWidth, detailHeight, shown, index);
    }

    private void choose(int index) {
        var pages = shown.pages();
        if (index < 0 || index >= pages.size()) return;
        selected = pages.get(index).id();
        followNewest = index == pages.size() - 1;
        ensureVisible(rows.get(pages.size() - 1 - index));
        lay();
    }

    private boolean validOwner() {
        return minecraft != null && owner != null && minecraft.player == owner && minecraft.level == world
                && owner.isAlive() && !owner.isSpectator();
    }

    @Override
    public void tick() {
        if (!validOwner()) {
            onClose();
            return;
        }
        if (DiaryClientData.latest().revision() != shown.revision()
                || !Objects.equals(absenceText, VillageAbsence.banner(owner))
                || (absenceBanner != null && absenceBanner.actionAvailabilityChanged())) rebuildWidgets();
    }

    @Override
    public Component getNarrationMessage() {
        Component narration = super.getNarrationMessage();
        return absenceText == null ? narration : narration.copy().append("\n").append(absenceText);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        if (minecraft != null && minecraft.screen == this) minecraft.setScreen(null);
    }

    private void setNavScroll(int value) {
        navScroll = Math.clamp(value, 0, maximumNavScroll);
        for (PageRow row : rows) row.setY(bodyTop + row.position * (ROW_HEIGHT + ROW_GAP) - navScroll);
    }

    private void ensureVisible(PageRow row) {
        int rowTop = row.position * (ROW_HEIGHT + ROW_GAP), visible = bodyBottom - bodyTop;
        if (rowTop < navScroll) setNavScroll(rowTop);
        else if (rowTop + ROW_HEIGHT > navScroll + visible) setNavScroll(rowTop + ROW_HEIGHT - visible);
    }

    @Override
    public void setFocused(GuiEventListener listener) {
        super.setFocused(listener);
        if (listener instanceof PageRow row) ensureVisible(row);
    }

    private boolean inNavigation(double mouseX, double mouseY) {
        return mouseX >= navX && mouseX < navX + navWidth + 6 && mouseY >= bodyTop && mouseY < bodyBottom;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x850B1018);
        graphics.fill(left + 3, top + 3, left + panelWidth + 3, top + panelHeight + 3, 0x80000000);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xFF624735);
        graphics.fill(left + 3, top + 3, left + panelWidth - 3, top + panelHeight - 3, 0xFFA07950);
        graphics.fill(left + 7, top + 7, left + panelWidth - 7, top + panelHeight - 7, 0xFFE5D5B3);
        graphics.fill(left + 10, top + 10, left + panelWidth - 10, top + panelHeight - 10, 0xFFF3E7CA);
        graphics.fill(left + 15, top + 32, left + panelWidth - 15, top + 33, 0xFFBEA780);
        graphics.fill(detailX - 8, bodyTop, detailX - 7, bodyBottom, 0xFFCEBA95);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        tabs.renderName(graphics, font);
        if (absenceBanner != null) absenceBanner.render(graphics, font, left + 15, top + 34, panelWidth - 30);
        graphics.enableScissor(navX, bodyTop, navX + navWidth, bodyBottom);
        try {
            for (PageRow row : rows) row.render(graphics, mouseX, mouseY, partialTick);
        } finally {
            graphics.disableScissor();
        }
        if (maximumNavScroll > 0) {
            int track = bodyBottom - bodyTop;
            int thumb = Math.max(12, track * track / (track + maximumNavScroll));
            int thumbY = bodyTop + (track - thumb) * navScroll / maximumNavScroll;
            graphics.fill(navX + navWidth + 3, bodyTop, navX + navWidth + 5, bodyBottom, 0xFFCFBC99);
            graphics.fill(navX + navWidth + 3, thumbY, navX + navWidth + 5, thumbY + thumb, 0xFF8C7554);
        }
        view.render(graphics, font);
        if (shown.pages().isEmpty()) {
            Component note = Component.translatable(KEY + (shown.revision() == 0 ? "loading" : "empty"));
            int noteY = bodyTop + Math.min(20, Math.max(0, bodyBottom - bodyTop - font.lineHeight));
            graphics.enableScissor(detailX, bodyTop, detailX + detailWidth, bodyBottom);
            try {
                graphics.drawWordWrap(font, note, detailX, noteY, detailWidth - 10, DiaryPageView.MUTED);
            } finally {
                graphics.disableScissor();
            }
        }
        Component keep = Component.translatable(KEY + "keep");
        int keepY = top + panelHeight - 36;
        int rightReserve = atlasButton != null && atlasButton.visible ? 163 : 97;
        int keepLimit = left + panelWidth - (atlasButton != null && atlasButton.visible ? 148 : 82);
        if (font.width(keep) <= panelWidth - rightReserve)
            graphics.drawString(font, keep, left + 15, keepY, DiaryPageView.MUTED, false);
        else AbstractWidget.renderScrollingString(graphics, font, keep, left + 15, keepY - 1, keepLimit,
                keepY + 9, DiaryPageView.MUTED);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (inNavigation(mouseX, mouseY)) {
            setNavScroll(navScroll - (int) Math.round(scrollY * (ROW_HEIGHT + ROW_GAP)));
            return true;
        }
        if (view.contains(mouseX, mouseY) && view.scroll((int) Math.round(-scrollY * 22))) return true;
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        var pages = shown.pages();
        int chosen = indexOf(pages, selected);
        if ((keyCode == GLFW.GLFW_KEY_UP || keyCode == GLFW.GLFW_KEY_DOWN) && chosen >= 0) {
            // The list runs newest first, so down goes back in time.
            choose(Math.clamp(chosen + (keyCode == GLFW.GLFW_KEY_UP ? 1 : -1), 0, pages.size() - 1));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
            view.scroll(keyCode == GLFW.GLFW_KEY_PAGE_DOWN ? view.pageHeight() : -view.pageHeight());
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private final class PageRow extends Button {
        private final int index, position;
        private final boolean newest;
        private final Component number, preview;

        PageRow(int index, DiarySnapshotPayload.Page page, int position, boolean newest) {
            super(navX, bodyTop, navWidth, ROW_HEIGHT, Component.translatable(KEY + "page", index + 1)
                    .append(" ").append(Component.translatable(page.titleKey())), ignored -> choose(index), DEFAULT_NARRATION);
            this.index = index;
            this.position = position;
            this.newest = newest;
            number = Component.translatable(KEY + "page", index + 1);
            preview = Component.translatable(page.bodyKeys().getFirst());
            setTooltip(Tooltip.create(Component.translatable(page.titleKey())));
        }

        @Override
        protected boolean clicked(double mouseX, double mouseY) {
            return inNavigation(mouseX, mouseY) && super.clicked(mouseX, mouseY);
        }

        @Override
        public boolean isMouseOver(double mouseX, double mouseY) {
            return inNavigation(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            if (y >= bodyBottom || y + getHeight() <= bodyTop) return;
            boolean browsing = shown.pages().get(index).id().equals(selected);
            graphics.fill(x, y, x + getWidth(), y + getHeight(), isFocused() || browsing ? 0xFF36798D : 0xFFD3BD97);
            graphics.fill(x + 1, y + 1, x + getWidth() - 1, y + getHeight() - 1,
                    browsing ? 0xFFF9ECCF : isHovered() ? 0xFFF4E5C5 : 0xFFE9D9B7);
            graphics.drawString(font, number, x + 6, y + 3, DiaryPageView.INK, false);
            if (newest) {
                Component badge = Component.translatable(KEY + "new");
                int badgeX = x + getWidth() - font.width(badge) - 10;
                graphics.fill(badgeX, y + 2, x + getWidth() - 4, y + 12, 0xFF36798D);
                graphics.drawString(font, badge, badgeX + 3, y + 3, 0xFFF3E7CA, false);
            }
            String text = preview.getString();
            if (font.width(text) > getWidth() - 12)
                text = font.plainSubstrByWidth(text, getWidth() - 12 - font.width("\u2026")) + "\u2026";
            graphics.drawString(font, text, x + 6, y + 13, DiaryPageView.MUTED, false);
        }
    }
}
