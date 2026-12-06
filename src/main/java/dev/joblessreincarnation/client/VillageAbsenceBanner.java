package dev.joblessreincarnation.client;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

/** Fixed, wrapped notice above the scrolling page contents. */
public final class VillageAbsenceBanner {
    private static final int LINE_HEIGHT = 11;
    private static final int PADDING = 4;
    private static final int BUTTON_HEIGHT = 20;
    private final List<FormattedCharSequence> lines;
    private final float scale;
    private final int textHeight;
    private final int actionWidth;
    private final boolean sideBySide;

    private VillageAbsenceBanner(List<FormattedCharSequence> lines, float scale, int actionWidth, boolean sideBySide) {
        this.lines = lines;
        this.scale = scale;
        this.textHeight = PADDING * 2 + (int) Math.ceil(lines.size() * LINE_HEIGHT * scale);
        this.actionWidth = actionWidth;
        this.sideBySide = sideBySide;
    }

    public static @Nullable VillageAbsenceBanner measure(Font font, @Nullable Component text, int width,
                                                         int availableHeight, int minimumBodyHeight) {
        if (text == null) return null;
        int action = FittoaWorldShortcut.available() ? Math.min(width, font.width(FittoaWorldShortcut.LABEL) + 14) : 0;
        boolean side = action > 0 && width - action >= 172;
        int column = side ? width - action - PADDING : width;
        VillageAbsenceBanner result = null;
        for (float scale : new float[] {1.0F, 0.9F, 0.8F}) {
            int textWidth = Math.max(1, (int) ((column - PADDING * 2) / scale));
            result = new VillageAbsenceBanner(font.split(text, textWidth), scale, action, side);
            if (availableHeight - result.height() >= minimumBodyHeight) break;
        }
        return result;
    }

    public boolean actionAvailabilityChanged() {
        return (actionWidth > 0) != FittoaWorldShortcut.available();
    }

    public int height() {
        if (actionWidth == 0) return textHeight;
        return sideBySide ? Math.max(textHeight, BUTTON_HEIGHT) : textHeight + PADDING + BUTTON_HEIGHT;
    }

    public void addAction(Screen screen, int x, int y, int width, Consumer<Button> add) {
        if (actionWidth == 0) return;
        int buttonX = sideBySide ? x + width - actionWidth : x;
        int buttonY = sideBySide ? y + (height() - BUTTON_HEIGHT) / 2 : y + textHeight + PADDING;
        add.accept(FittoaWorldShortcut.button(screen, buttonX, buttonY, actionWidth));
    }

    public void render(GuiGraphics graphics, Font font, int x, int y, int width) {
        int column = sideBySide ? width - actionWidth - PADDING : width;
        graphics.fill(x, y, x + column, y + textHeight, 0xFFE8D3AC);
        graphics.fill(x, y, x + 2, y + textHeight, 0xFF9A652E);
        graphics.pose().pushPose();
        graphics.pose().translate(x + PADDING, y + PADDING, 0);
        graphics.pose().scale(scale, scale, 1.0F);
        for (int i = 0; i < lines.size(); i++)
            graphics.drawString(font, lines.get(i), 0, i * LINE_HEIGHT, 0xFF653C20, false);
        graphics.pose().popPose();
    }
}
