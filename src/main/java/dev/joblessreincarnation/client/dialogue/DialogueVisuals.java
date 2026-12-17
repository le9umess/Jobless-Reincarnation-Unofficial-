package dev.joblessreincarnation.client.dialogue;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/** Shared brass plates, text and HUD anchors, in Minecraft GUI pixels. */
public final class DialogueVisuals {
    static final int IVORY = 0xFFF2E7CD, BODY = 0xFFC9C0A9, GOLD = 0xFFD2A459;
    private static final int BRASS = 0xFFA3845A, SELECT = 0xFFE8C27A;
    private static final int NARRATION_WIDTH = 240, NARRATION_TEXT_X = 35, NARRATION_PLAIN_PAD_X = 12;
    private static final int TOP_BAR_GAP = 4, PILL_PAD_X = 6, MIN_NAME_TEXT_WIDTH = 28;
    static final String OPTION_COUNT_KEY = "ui.jobless_reincarnation.dialogue.option_count";
    static final ResourceLocation ARC = sprite("portrait_arc");
    private static final ResourceLocation PANEL = sprite("panel"), NOTCH = sprite("panel_notch"), SIGIL = sprite("panel_sigil");
    private static final ResourceLocation NAME = sprite("nameplate");
    private static final ResourceLocation OPTION = sprite("option"), SELECTED = sprite("option_selected"), PRESSED = sprite("option_pressed");
    private static final ResourceLocation TRACK = sprite("scroll_track"), THUMB = sprite("scroll_thumb");
    private static final ResourceLocation NEXT = sprite("arrow_next"), END = sprite("arrow_end");
    private static final ResourceLocation NARRATION = sprite("narration"), MEDALLION = sprite("medallion_back"), RING = sprite("medallion_ring");

    enum Control {
        AUTO("auto"), LOG("log"), CLOSE("close");
        final ResourceLocation normal, hover, on;
        final Component label;
        Control(String suffix) {
            normal = sprite("button_" + suffix);
            hover = sprite("button_" + suffix + "_hover");
            on = sprite("button_" + suffix + "_on");
            label = Component.translatable("gui.jobless_reincarnation.dialogue." + suffix);
        }
    }

    record Panel(int x, int y, int width, int height) {
        int right() { return x + width; }
        int bottom() { return y + height; }
        int buttonX(Control control) { return right() - 45 + control.ordinal() * 13; }
        Control controlAt(double mx, double my) {
            if (my < y - 3 || my >= y + 8) return null;
            for (var control : Control.values()) {
                int bx = buttonX(control);
                if (mx >= bx && mx < bx + 11) return control;
            }
            return null;
        }
    }

    /** Visible 1-based option window when the choice list spans more than one page. */
    record OptionRange(int from, int to, int total) {
        static @Nullable OptionRange of(int first, int end, int total, int pageSize) {
            if (total <= pageSize || first < 0 || end <= first || end > total) return null;
            return new OptionRange(first + 1, end, total);
        }

        Component label() {
            return Component.translatable(OPTION_COUNT_KEY, from, to, total);
        }
    }

    /** Computed top-bar geometry keeping the speaker nameplate, option-count badge and control buttons separated. */
    record TopBarLayout(int nameMaxTextWidth, boolean showBadge, int badgeX, int badgeWidth) {
        int badgeMaxTextWidth() { return Math.max(1, badgeWidth - PILL_PAD_X * 2); }
    }

    static TopBarLayout layoutTopBar(Panel p, int textOffset, int titleWidth, int badgeTextWidth) {
        int nameX = p.x + 8;
        int defaultNameMax = Math.max(1, p.buttonX(Control.AUTO) - nameX - textOffset - 9);
        if (badgeTextWidth <= 0) {
            return new TopBarLayout(defaultNameMax, false, 0, 0);
        }
        int badgeRight = p.buttonX(Control.AUTO) - TOP_BAR_GAP;
        int available = badgeRight - nameX;
        int desiredNamePill = titleWidth > 0 ? textOffset + titleWidth + PILL_PAD_X : 0;
        int minNamePill = titleWidth > 0 ? Math.min(desiredNamePill, textOffset + MIN_NAME_TEXT_WIDTH + PILL_PAD_X) : 0;
        int badgePill = Math.max(16, badgeTextWidth + PILL_PAD_X * 2);
        int maxBadgePill = titleWidth > 0 ? available - minNamePill - TOP_BAR_GAP : available;
        if (maxBadgePill >= badgePill) {
            int badgeX = badgeRight - badgePill;
            int nameMax = Math.max(1, badgeX - TOP_BAR_GAP - nameX - textOffset - PILL_PAD_X);
            return new TopBarLayout(nameMax, true, badgeX, badgePill);
        }
        return new TopBarLayout(defaultNameMax, false, 0, 0);
    }

    static int panelWidth(int screenWidth) { return screenWidth < 340 ? screenWidth - 12 : 300; }

    static int bottom(int guiHeight) {
        var gui = Minecraft.getInstance().gui;
        return Math.min(guiHeight - 2, guiHeight - Math.max(gui.leftHeight, gui.rightHeight) + 8);
    }

    static void plate(GuiGraphics g, Font font, Panel p, @Nullable Component title, @Nullable DialogueSpeaker speaker) {
        plate(g, font, p, title, speaker, null);
    }

    static void plate(GuiGraphics g, Font font, Panel p, @Nullable Component title, @Nullable DialogueSpeaker speaker,
                      @Nullable OptionRange optionRange) {
        g.blitSprite(PANEL, p.x, p.y, p.width, p.height);
        g.enableScissor(p.x + 6, p.y + 6, p.right() - 6, p.bottom() - 6);
        try {
            g.blitSprite(SIGIL, p.right() - 102, p.y + (p.height - 96) / 2, 96, 96);
        } finally {
            g.disableScissor();
        }
        g.blitSprite(NOTCH, p.x + p.width / 2 - 2, p.y, 4, 6);
        boolean showName = title != null && !title.getString().isEmpty();
        int nameX = p.x + 8, textOffset = showName && speaker != null ? 15 : 6;
        Component badgeLabel = optionRange != null ? optionRange.label() : null;
        var topBar = layoutTopBar(p, textOffset, showName ? font.width(title) : 0,
                badgeLabel != null ? font.width(badgeLabel) : 0);
        if (showName) {
            var name = fitted(font, title, topBar.nameMaxTextWidth());
            g.blitSprite(NAME, nameX, p.y - 7, textOffset + font.width(name) + PILL_PAD_X, 14);
            if (speaker != null) g.blitSprite(speaker.emblem(), nameX + 5, p.y - 4, 7, 9);
            g.drawString(font, name, nameX + textOffset, p.y - 4, GOLD, true);
        }
        if (topBar.showBadge() && badgeLabel != null) {
            var fittedBadge = fitted(font, badgeLabel, topBar.badgeMaxTextWidth());
            RenderSystem.enableBlend();
            g.blitSprite(NAME, topBar.badgeX(), p.y - 7, topBar.badgeWidth(), 14);
            int badgeTextX = topBar.badgeX() + (topBar.badgeWidth() - font.width(fittedBadge)) / 2;
            g.drawString(font, fittedBadge, badgeTextX, p.y - 4, SELECT, true);
        }
    }

    static void buttons(GuiGraphics g, Font font, Panel p, Control hovered, Control pressed, boolean auto, boolean log) {
        RenderSystem.enableBlend();
        for (var control : Control.values()) {
            boolean on = control == pressed || control == Control.AUTO && auto || control == Control.LOG && log;
            g.blitSprite(on ? control.on : control == hovered ? control.hover : control.normal, p.buttonX(control), p.y - 3, 11, 11);
        }
        if (hovered != null) {
            var hint = fitted(font, hovered.label, p.width - 12);
            int width = font.width(hint) + 12;
            int x = Mth.clamp(p.buttonX(hovered) + 6 - width / 2, p.x, p.right() - width);
            g.blitSprite(NAME, x, p.y - 20, width, 14);
            g.drawString(font, hint, x + 6, p.y - 17, IVORY, true);
        }
    }

    static void arrow(GuiGraphics g, Panel p, boolean last, long now) {
        RenderSystem.enableBlend();
        if (last) g.blitSprite(END, p.right() - 18, p.bottom() - 16, 7, 7);
        else g.blitSprite(NEXT, p.right() - 20, p.bottom() - 15 + (int) Math.round(Math.sin(now / 230d)), 9, 6);
    }

    static void option(GuiGraphics g, Font font, int x, int y, int width, DialogueLayout.Choice choice,
                       @Nullable DialogueSpeaker speaker, int index, boolean selected, boolean pressed) {
        RenderSystem.enableBlend();
        g.blitSprite(pressed ? PRESSED : selected ? SELECTED : OPTION, x, y, width, choice.height());
        if (speaker != null) g.blitSprite(selected ? speaker.optionMarkLit() : speaker.optionMark(), x + 5, y + 5, 5, 7);
        g.drawString(font, Integer.toString(index + 1), x + 13, y + 5, selected ? SELECT : BRASS, true);
        choiceText(g, font, choice, x + 26, y + 5, selected ? IVORY : BODY);
    }

    static void choiceText(GuiGraphics g, Font font, DialogueLayout.Choice choice, int x, int y, int color) {
        g.pose().pushPose();
        try {
            float scale = choice.scale();
            g.pose().translate(x, y, 0);
            g.pose().scale(scale, scale, 1);
            int lineY = 0;
            for (var line : choice.lines()) {
                g.drawString(font, line, 0, lineY, color, true);
                lineY += 11;
            }
        } finally {
            g.pose().popPose();
        }
    }

    static void scrollBar(GuiGraphics g, int x, int y, int height, int first, int visible, int total) {
        if (total <= visible) return;
        RenderSystem.enableBlend();
        int thumb = Math.max(8, Math.round(height * (float) visible / total));
        int offset = Math.round((height - thumb) * (float) first / (total - visible));
        g.blitSprite(TRACK, x, y, 3, height);
        g.blitSprite(THUMB, x, y + offset, 3, thumb);
    }

    private static FormattedCharSequence fitted(Font font, Component text, int width) {
        return Language.getInstance().getVisualOrder(font.substrByWidth(text, Math.max(1, width)));
    }

    public static List<List<FormattedCharSequence>> narrationPages(Font font, Component page) {
        return narrationPages(font, page, false);
    }

    static List<List<FormattedCharSequence>> narrationPages(Font font, Component page, boolean plain) {
        int wrapWidth = plain ? NARRATION_WIDTH - NARRATION_PLAIN_PAD_X * 2 : NARRATION_WIDTH - NARRATION_TEXT_X - 8;
        var lines = DialogueLayout.wrap(font, page, wrapWidth);
        List<List<FormattedCharSequence>> pages = new ArrayList<>((lines.size() + 1) / 2);
        for (int i = 0; i < lines.size(); i += 2) pages.add(List.copyOf(lines.subList(i, Math.min(lines.size(), i + 2))));
        return pages;
    }

    public static int narrationTop(GuiGraphics g, int lineCount) {
        return narrationTop(g, lineCount, false);
    }

    static int narrationTop(GuiGraphics g, int lineCount, boolean plain) {
        int height = plain ? (lineCount > 1 ? 35 : 24) : (lineCount > 1 ? 41 : 30);
        return bottom(g.guiHeight()) - height;
    }

    public static void renderNarration(GuiGraphics g, NpcDialoguePayload payload, List<FormattedCharSequence> lines, float opacity) {
        renderNarration(g, payload, lines, opacity, payload.speaker().getString().isEmpty());
    }

    static void renderNarration(GuiGraphics g, NpcDialoguePayload payload, List<FormattedCharSequence> lines,
                                float opacity, boolean plain) {
        if (opacity <= 0 || lines.isEmpty()) return;
        Font font = Minecraft.getInstance().font;
        int x = (g.guiWidth() - NARRATION_WIDTH) / 2, y = narrationTop(g, lines.size(), plain);
        if (plain) {
            int height = lines.size() > 1 ? 35 : 24;
            int textY = lines.size() > 1 ? y + 7 : y + 8;
            g.pose().pushPose();
            try {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                g.setColor(1, 1, 1, opacity);
                g.blitSprite(NARRATION, x, y, NARRATION_WIDTH, height);
                for (int i = 0; i < lines.size(); i++) {
                    g.drawString(font, lines.get(i), x + NARRATION_PLAIN_PAD_X, textY + 11 * i, IVORY, true);
                }
            } finally {
                g.flush();
                g.setColor(1, 1, 1, 1);
                g.pose().popPose();
            }
            return;
        }
        int mx = x - 4, my = y - 2;
        var actor = NpcDialogueClient.speakerEntity(payload);
        var speaker = DialogueSpeaker.resolve(actor, payload);
        g.pose().pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.setColor(1, 1, 1, opacity);
            g.blitSprite(NARRATION, x, y, NARRATION_WIDTH, lines.size() > 1 ? 41 : 30);
            g.blitSprite(MEDALLION, mx, my, 34, 34);
            if (actor != null && speaker != null && speaker.matches(actor)) DialoguePortraits.head(g, actor, speaker, mx + 6, my + 6, opacity);
            else if (speaker != null) g.blitSprite(speaker.emblem(), mx + 12, my + 9, 10, 15);
            g.pose().translate(0, 0, 160);
            g.blitSprite(RING, mx, my, 34, 34);
            if (speaker != null) g.blitSprite(speaker.emblem(), x + NARRATION_TEXT_X, y + 4, 7, 9);
            int nameX = speaker != null ? x + 45 : x + NARRATION_TEXT_X;
            g.drawString(font, fitted(font, payload.speaker(), x + NARRATION_WIDTH - nameX - 8), nameX, y + 5, GOLD, true);
            for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), x + NARRATION_TEXT_X, y + 16 + 11 * i, IVORY, true);
        } finally {
            g.flush();
            g.setColor(1, 1, 1, 1);
            g.pose().popPose();
        }
    }

    private static ResourceLocation sprite(String name) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dialogue/" + name);
    }

    private DialogueVisuals() {}
}
