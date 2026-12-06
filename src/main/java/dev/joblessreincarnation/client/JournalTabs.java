package dev.joblessreincarnation.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.diary.DiaryTabScreen;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * The journal's three paper tabs resting on its header rule: the diary first, then spells and course records. Each tab
 * is its own screen; all three add the same tabs, leaving room for the journal's name and any button on the right. The
 * open tab stands a little taller over a blue line.
 */
public final class JournalTabs {
    public enum Tab {
        DIARY("screen.jobless_reincarnation.journal.tab.diary"),
        SPELLS("screen.jobless_reincarnation.journal.tab.spells"),
        COURSES("screen.jobless_reincarnation.journal.courses");

        private final String key;

        Tab(String key) { this.key = key; }

        private Screen screen() {
            return switch (this) {
                case DIARY -> new DiaryTabScreen();
                case SPELLS -> new MagicJournalScreen();
                case COURSES -> new CourseRecordsScreen();
            };
        }
    }

    private static final int INK = 0x493D2F, MUTED = 0x77654E, ACCENT = 0x36798D;
    private static final int GAP = 2, PADDING = 14;
    private static final ResourceLocation OPEN = sprite("diary/tab_selected"), CLOSED = sprite("diary/tab");
    private final EnumMap<Tab, Button> buttons = new EnumMap<>(Tab.class);
    private final Component name = Component.translatable("screen.jobless_reincarnation.journal.title");
    private final int left, top;
    private final boolean named;

    /** reserved is the width of a button to the right of the tabs, or 0. */
    public JournalTabs(Font font, int left, int top, int panelWidth, int reserved, Tab current, Consumer<Button> add) {
        this.left = left;
        this.top = top;
        int[] widths = new int[Tab.values().length];
        int total = GAP * (widths.length - 1);
        for (Tab tab : Tab.values()) total += widths[tab.ordinal()] = font.width(Component.translatable(tab.key)) + PADDING;
        int end = left + panelWidth - 12 - (reserved > 0 ? reserved + 6 : 0);
        int x = left + 15 + font.width(name) + 10;
        named = x + total <= end;
        if (!named) x = left + 12;
        if (x + total > end) {
            // Narrow windows shrink the tabs together; long names scroll inside them.
            int each = (end - x - GAP * (widths.length - 1)) / widths.length;
            for (int i = 0; i < widths.length; i++) widths[i] = Math.max(16, each);
        }
        for (Tab tab : Tab.values()) {
            Button button = new TabButton(tab, tab == current, x, top, widths[tab.ordinal()]);
            buttons.put(tab, button);
            add.accept(button);
            x += widths[tab.ordinal()] + GAP;
        }
    }

    /** The journal's name, when it fits beside the tabs. */
    public void renderName(GuiGraphics graphics, Font font) {
        if (named) graphics.drawString(font, name, left + 15, top + 15, INK, false);
    }

    public Button button(Tab tab) { return buttons.get(tab); }

    private static ResourceLocation sprite(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static final class TabButton extends Button {
        private final boolean current;

        TabButton(Tab tab, boolean current, int x, int panelTop, int width) {
            super(x, panelTop + (current ? 13 : 15), width, current ? 20 : 18, Component.translatable(tab.key), pressed -> {
                if (!current) Minecraft.getInstance().setScreen(tab.screen());
            }, DEFAULT_NARRATION);
            this.current = current;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            RenderSystem.enableBlend();
            // Its bottom row lies along the header rule.
            graphics.blitSprite(current ? OPEN : CLOSED, x, y, getWidth(), getHeight());
            var font = Minecraft.getInstance().font;
            int colour = current ? INK : isHoveredOrFocused() ? ACCENT : MUTED;
            int textY = y + (current ? 6 : 5);
            if (font.width(getMessage()) <= getWidth() - 4)
                graphics.drawString(font, getMessage(), x + (getWidth() - font.width(getMessage())) / 2, textY, colour, false);
            else renderScrollingString(graphics, font, getMessage(), x + 2, textY - 1, x + getWidth() - 2, textY + 9, colour);
        }
    }
}
