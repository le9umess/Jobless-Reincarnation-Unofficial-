package dev.joblessreincarnation.client.diary;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.JournalText;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

/**
 * One diary page inside a rectangle: its number and title over a thin rule, then its memory. Only the newest page
 * carries the current suggestion, under a rule with a small diamond; older pages keep just their memory. A book page
 * keeps the suggestion at its foot and the journal right after the memory. Long pages scroll inside their rectangle.
 * A title too long for the room beside the page number gets its own line under it (wrapping if even that is too
 * narrow), so a title is never cut off or scrolled.
 */
final class DiaryPageView {
    enum Style { BOOK, JOURNAL }

    static final int INK = 0x493D2F, MUTED = 0x77654E, ACCENT = 0x36798D;
    private static final int LINE = 11;
    /** Book: the text inset from the parchment's edge, the header's top, and the room below the text. */
    private static final int INSET = 9, BOOK_TOP = 7, BOOK_FOOT = 8;
    /** Below the header's top: its rule, and the start of the memory. */
    private static final int HEADER_RULE = 11, HEADER = 16;
    /** A suggestion stays at the foot of a book page only while this much of the memory still shows above it. */
    private static final int MINIMUM_MEMORY = 3 * LINE;
    private static final int RULE = 0xFFBEA780;
    private static final ResourceLocation MARK =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "diary/hint_mark");
    private final Style style;
    /** Scrolled lines, placed from the top of the viewport; foot lines are placed on the page and stay put. */
    private final List<Line> memory = new ArrayList<>(), foot = new ArrayList<>();
    /** The title's own lines under the page number; empty while the title fits beside it. */
    private final List<FormattedCharSequence> titleBelow = new ArrayList<>();
    private Component number = Component.empty(), title = Component.empty(), latestMark = Component.empty();
    private boolean latest, shown;
    private int x, y, width, height, textX, textWidth, headerY, headerLines, viewTop, viewBottom, scroll, maximumScroll;
    /** The scrolled rule before the suggestion, and the fixed one at a book page's foot; -1 when absent. */
    private int rule, footRule;
    private String page;

    private record Line(FormattedCharSequence text, int x, int y, int colour) {}

    DiaryPageView(Style style) { this.style = style; }

    /** Lays out page index of the snapshot, or nothing when the index is outside it. */
    void layout(Font font, int x, int y, int width, int height, DiarySnapshotPayload snapshot, int index) {
        layout(font, x, y, width, height, snapshot, index, 1);
    }

    /**
     * As above, with a header at least minimumHeaderLines tall. Facing book pages pass the taller of their two
     * headers, so their memories start level; a title then sits under its page number even where it would fit beside.
     */
    void layout(Font font, int x, int y, int width, int height, DiarySnapshotPayload snapshot, int index, int minimumHeaderLines) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        memory.clear();
        foot.clear();
        titleBelow.clear();
        rule = footRule = -1;
        shown = index >= 0 && index < snapshot.pages().size();
        if (!shown) {
            page = null;
            scroll = maximumScroll = 0;
            headerLines = 0;
            return;
        }
        var content = snapshot.pages().get(index);
        if (!content.id().equals(page)) scroll = 0;
        page = content.id();
        number = Component.translatable("screen.jobless_reincarnation.diary.page", index + 1);
        title = Component.translatable(content.titleKey());
        latest = index == snapshot.pages().size() - 1;
        latestMark = latest ? Component.translatable("screen.jobless_reincarnation.diary.latest") : Component.empty();
        boolean book = style == Style.BOOK;
        textX = book ? x + INSET : x;
        textWidth = book ? width - 2 * INSET : width - 10;
        headerY = book ? y + BOOK_TOP : y;
        int besideNumber = textWidth - font.width(number) - 6 - (latest ? font.width(latestMark) + 6 : 0);
        if (minimumHeaderLines > 1 || font.width(title) > besideNumber) titleBelow.addAll(split(font, title, textWidth));
        headerLines = Math.max(minimumHeaderLines, 1 + titleBelow.size());
        viewTop = headerY + HEADER + (headerLines - 1) * LINE;
        viewBottom = y + height - (book ? BOOK_FOOT : 0);
        int at = 0;
        for (String key : content.bodyKeys()) {
            for (var line : split(font, Component.translatable(key), textWidth)) {
                memory.add(new Line(line, textX, at, INK));
                at += LINE;
            }
        }
        // The suggestion belongs to now, not to the memory, so an older page never shows one.
        var advice = snapshot.advice().filter(hint -> latest && hint.pageId().equals(content.id()));
        if (advice.isPresent()) at = addAdvice(font, Component.translatable(advice.get().textKey()), at);
        maximumScroll = Math.max(0, at - (viewBottom - viewTop));
        scroll = Math.clamp(scroll, 0, maximumScroll);
    }

    /**
     * Lays the suggestion under its own rule. A book page keeps it at its foot; where there is no room for that, and
     * always in the journal, it follows the memory and scrolls with it.
     */
    private int addAdvice(Font font, Component hint, int at) {
        var lines = split(font, hint, textWidth);
        if (style == Style.BOOK) {
            int first = y + height - BOOK_FOOT - lines.size() * LINE;
            if (first - 8 - viewTop >= MINIMUM_MEMORY) {
                footRule = first - 6;
                viewBottom = footRule - 2;
                for (int i = 0; i < lines.size(); i++) foot.add(new Line(lines.get(i), textX, first + i * LINE, ACCENT));
                return at;
            }
        }
        rule = at + (style == Style.BOOK ? 5 : 9);
        int next = rule + 6;
        for (var line : lines) {
            memory.add(new Line(line, textX, next, ACCENT));
            next += LINE;
        }
        return next;
    }

    private static List<FormattedCharSequence> split(Font font, Component text, int room) {
        return JournalText.split(font.getSplitter(), text, Math.max(20, room));
    }

    void render(GuiGraphics graphics, Font font) {
        if (!shown) return;
        renderHeader(graphics, font);
        graphics.enableScissor(x, viewTop, x + width, viewBottom);
        try {
            if (rule >= 0) renderDivider(graphics, viewTop + rule - scroll);
            for (Line line : memory) {
                int at = viewTop + line.y - scroll;
                if (at + font.lineHeight > viewTop && at < viewBottom)
                    graphics.drawString(font, line.text, line.x, at, line.colour, false);
            }
        } finally {
            graphics.disableScissor();
        }
        if (footRule >= 0) {
            renderDivider(graphics, footRule);
            for (Line line : foot) graphics.drawString(font, line.text, line.x, line.y, line.colour, false);
        }
        if (maximumScroll > 0) {
            int edge = x + width - (style == Style.BOOK ? 4 : 0);
            int track = viewBottom - viewTop;
            int thumb = Math.max(10, track * track / (track + maximumScroll));
            int thumbY = viewTop + (track - thumb) * scroll / maximumScroll;
            graphics.fill(edge - 2, viewTop, edge, viewBottom, 0xFFCFBC99);
            graphics.fill(edge - 2, thumbY, edge, thumbY + thumb, 0xFF8C7554);
        }
    }

    private void renderHeader(GuiGraphics graphics, Font font) {
        if (latest) graphics.drawString(font, latestMark, textX + textWidth - font.width(latestMark), headerY, ACCENT, false);
        graphics.drawString(font, number, textX, headerY, MUTED, false);
        if (titleBelow.isEmpty()) graphics.drawString(font, title, textX + font.width(number) + 6, headerY, INK, false);
        for (int i = 0; i < titleBelow.size(); i++)
            graphics.drawString(font, titleBelow.get(i), textX, headerY + (i + 1) * LINE, INK, false);
        int ruleY = headerY + HEADER_RULE + (headerLines - 1) * LINE;
        graphics.fill(textX, ruleY, textX + textWidth, ruleY + 1, RULE);
    }

    /** Lines in the header: 1 with the title beside the page number, more with it underneath. 0 for no page. */
    int headerLines() { return shown ? headerLines : 0; }

    /** A thin rule with a small diamond: it sets the suggestion apart without looking like a link. */
    private void renderDivider(GuiGraphics graphics, int at) {
        graphics.fill(textX, at, textX + textWidth, at + 1, RULE);
        RenderSystem.enableBlend();
        graphics.blitSprite(MARK, textX + textWidth / 2 - 2, at - 2, 5, 5);
    }

    boolean contains(double mouseX, double mouseY) {
        return shown && mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    /** Scrolls a page that is taller than its rectangle; false when there is nothing to scroll. */
    boolean scroll(int pixels) {
        if (!shown || maximumScroll == 0) return false;
        scroll = Math.clamp(scroll + pixels, 0, maximumScroll);
        return true;
    }

    int pageHeight() { return Math.max(LINE, viewBottom - viewTop - LINE); }
}
