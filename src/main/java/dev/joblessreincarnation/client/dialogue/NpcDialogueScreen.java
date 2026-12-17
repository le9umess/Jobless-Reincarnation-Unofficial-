package dev.joblessreincarnation.client.dialogue;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.client.HudConfig;
import dev.joblessreincarnation.client.dialogue.DialogueVisuals.Control;
import dev.joblessreincarnation.client.dialogue.DialogueVisuals.OptionRange;
import dev.joblessreincarnation.client.dialogue.DialogueVisuals.Panel;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** A conversation over the live world. All story actions belong to the currently displayed server revision. */
public final class NpcDialogueScreen extends Screen {
    private final DialogueReader reader = new DialogueReader();
    private final DialoguePortraits portraits = new DialoguePortraits();
    private NpcDialoguePayload message;
    private DialogueLayout layout;
    private Language language;
    private int page, answer = -1, pressedRow = -1, hudBottom;
    private Control pressedButton, focusedButton;
    private boolean automatic, log;
    private List<FormattedCharSequence> logLines = List.of();
    private int logFirst;
    private long openedAt, lastUpdate, voiceChangedAt;
    private float previousVoice;

    NpcDialogueScreen(NpcDialoguePayload message) {
        super(message.speaker());
        this.message = message;
    }

    @Override
    protected void init() {
        if (layout == null) {
            openedAt = Util.getMillis();
            long window = minecraft.getWindow().getWindow();
            for (int key = GLFW.GLFW_KEY_SPACE; key <= GLFW.GLFW_KEY_LAST; key++) {
                if (handles(key) && InputConstants.isKeyDown(window, key)) reader.press(key);
            }
        }
        hudBottom = DialogueVisuals.bottom(height);
        reflow();
    }

    void replace(NpcDialoguePayload next) {
        previousVoice = voice(Util.getMillis());
        voiceChangedAt = Util.getMillis();
        message = next;
        answer = -1;
        focusedButton = null;
        layout = null;
        if (font != null) reflow();
    }

    /** Rewrap at the new GUI scale without replaying a completed source line or a previous turn. */
    private void reflow() {
        int source = 0, offset = 0;
        boolean finishedSource = false;
        int selected = layout == null ? 0 : layout.menu.selected();
        if (layout != null) {
            source = current().source();
            finishedSource = reader.complete() && lastPieceOfSource();
            if (language == Language.getInstance()) {
                offset = reader.visible();
                for (int i = page - 1; i >= 0 && layout.pages.get(i).source() == source; i--)
                    offset += layout.pages.get(i).glyphs();
            }
        }
        language = Language.getInstance();
        layout = new DialogueLayout(font, DialogueVisuals.panelWidth(width), message);
        layout.menu.select(selected);
        page = 0;
        while (!lastPage() && current().source() < source) page++;
        while (!lastPieceOfSource() && (finishedSource || offset > current().glyphs())) {
            offset -= current().glyphs();
            page++;
        }
        reader.page(current().glyphs(), finishedSource ? current().glyphs() : offset);
        lastUpdate = Util.getMillis();
        clearPress();
        if (log) rebuildLog();
    }

    private DialogueLayout.Page current() { return layout.pages.get(page); }
    private boolean lastPage() { return page + 1 == layout.pages.size(); }
    private boolean lastPieceOfSource() { return lastPage() || layout.pages.get(page + 1).source() != current().source(); }
    private boolean hasMenu() { return lastPage() && !layout.choices.isEmpty() && answer < 0; }
    private boolean menuReady() { return !log && hasMenu() && reader.acceptsAdvance(); }

    /** True when the currently displayed page is pure narration rather than spoken character dialogue. */
    private boolean currentPagePlain() {
        if (layout == null || log || answer >= 0) return false;
        int source = current().source();
        if (source < 0 || source >= message.pages().size()) return false;
        return NarrationPages.isNarration(message, message.pages().get(source));
    }

    private void update(long now) {
        if (language != Language.getInstance()) reflow();
        long elapsed = Math.max(0, now - lastUpdate);
        lastUpdate = now;
        if (log || minecraft.options.hideGui || !minecraft.isWindowActive() || answer >= 0) return;
        reader.elapse(elapsed, HudConfig.DIALOGUE_CHARACTERS_PER_SECOND.get());
        rememberReadSource();
    }

    private void rememberReadSource() {
        if (reader.complete() && lastPieceOfSource()) NpcDialogueClient.remember(message, current().source());
    }

    @Override
    public void tick() {
        update(Util.getMillis());
        if (automatic && !log && !minecraft.options.hideGui && minecraft.isWindowActive()
                && answer < 0 && !lastPage() && reader.readyForAuto()) nextPage();
    }

    private void nextPage() {
        page++;
        reader.page(current().glyphs(), 0);
        clearPress();
    }

    private void readOrAdvance(boolean confirmMenu) {
        if (answer >= 0) return;
        if (reader.reveal()) {
            rememberReadSource();
        } else if (!lastPage()) {
            nextPage();
        } else if (!hasMenu()) {
            onClose();
        } else if (confirmMenu) {
            choose(layout.menu.selected());
        }
    }

    private void choose(int index) {
        if (!menuReady() || index < 0 || index >= layout.choices.size()) return;
        layout.menu.select(index);
        previousVoice = voice(Util.getMillis());
        voiceChangedAt = Util.getMillis();
        answer = index;
        NpcDialogueClient.choose(message, index);
    }

    private float voice(long now) {
        float fraction = Mth.clamp((now - voiceChangedAt) / 200f, 0, 1);
        return Mth.lerp(fraction, previousVoice, answer < 0 ? 0 : 1);
    }

    private float opacity(long now) { return Mth.clamp((now - openedAt) / 150f, 0, 1); }

    private int logCapacity() { return Math.clamp((hudBottom - 34) / DialogueLayout.LINE, 1, 8); }
    private int maxLogFirst() { return Math.max(0, logLines.size() - logCapacity()); }

    private void rebuildLog() {
        int textWidth = DialogueVisuals.panelWidth(width) - 2 * DialogueLayout.MARGIN - 6;
        logLines = NpcDialogueClient.history().stream().flatMap(line -> DialogueLayout.wrap(font, line, textWidth).stream()).toList();
        logFirst = maxLogFirst();
    }

    private Panel panel(long now) {
        int w = DialogueVisuals.panelWidth(width);
        int h = DialogueLayout.BASE_HEIGHT;
        if (log) {
            h = Math.max(h, 24 + Math.min(logCapacity(), logLines.size()) * DialogueLayout.LINE);
        } else if (hasMenu()) {
            h = layout.menu.panelHeight(current().lines().size());
        }
        int slide = Math.round(7 * (1 - opacity(now)));
        return new Panel((width - w) / 2, Math.max(8, hudBottom - h) + slide, w, h);
    }

    // The portrait layer precedes the crosshair, hotbar, health and offhand slots even when the window narrows.
    void renderPortraits(GuiGraphics graphics) {
        if (layout == null || log || minecraft.options.hideGui || currentPagePlain()) return;
        long now = Util.getMillis();
        var actor = NpcDialogueClient.speakerEntity(message);
        var speaker = DialogueSpeaker.resolve(actor, message);
        portraits.draw(graphics, actor, speaker, panel(now), voice(now), opacity(now));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        hudBottom = DialogueVisuals.bottom(height);
        long now = Util.getMillis();
        update(now);
        if (minecraft.options.hideGui) return;
        Panel p = panel(now);
        boolean plain = currentPagePlain();
        var speaker = DialogueSpeaker.resolve(NpcDialogueClient.speakerEntity(message), message);
        Component name = log ? Control.LOG.label : answer >= 0 && minecraft.player != null
                ? minecraft.player.getDisplayName() : plain ? Component.empty() : message.speaker();
        OptionRange optionRange = !log && hasMenu() && reader.complete()
                ? OptionRange.of(layout.menu.first(), layout.menu.end(), layout.choices.size(), DialogueMenu.VISIBLE)
                : null;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.setColor(1, 1, 1, opacity(now));
        // During the short slide-in, the bottom of the plate enters from behind the status rows.
        g.enableScissor(0, 0, width, Math.max(hudBottom, 8 + p.height()));
        try {
            DialogueVisuals.plate(g, font, p, name, !log && answer < 0 && !plain ? speaker : null, optionRange);
            int x = p.x() + DialogueLayout.MARGIN, y = p.y() + DialogueLayout.BODY_TOP;
            if (log) {
                drawLog(g, p, x, y);
            } else if (answer >= 0) {
                DialogueVisuals.choiceText(g, font, layout.choices.get(answer), x, y, DialogueVisuals.IVORY);
            } else {
                int available = reader.visible();
                for (var line : current().lines()) {
                    if (available > 0) g.drawString(font, line.first(available), x, y, DialogueVisuals.IVORY, true);
                    available -= line.glyphs();
                    y += DialogueLayout.LINE;
                }
                if (hasMenu() && reader.complete()) drawMenu(g, p, x, y, plain ? null : speaker);
                else if (reader.complete() && !hasMenu()) DialogueVisuals.arrow(g, p, lastPage(), now);
                reader.drawn();
            }
            Control hover = focusedButton != null ? focusedButton : p.controlAt(mouseX, mouseY);
            DialogueVisuals.buttons(g, font, p, hover, pressedButton, automatic, log);
        } finally {
            g.flush();
            g.setColor(1, 1, 1, 1);
            g.disableScissor();
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawMenu(GuiGraphics g, Panel p, int x, int y, @Nullable DialogueSpeaker speaker) {
        var menu = layout.menu;
        DialogueVisuals.scrollBar(g, p.right() - DialogueLayout.MARGIN - 3, y, menu.height,
                menu.first(), menu.end() - menu.first(), layout.choices.size());
        for (int i = menu.first(); i < menu.end(); i++) {
            var choice = layout.choices.get(i);
            DialogueVisuals.option(g, font, x, y, layout.rowWidth, choice, speaker, i, i == menu.selected(), i == pressedRow);
            y += choice.height() + DialogueMenu.GAP;
        }
    }

    private void drawLog(GuiGraphics g, Panel p, int x, int y) {
        int cap = logCapacity();
        logFirst = Math.min(logFirst, maxLogFirst());
        DialogueVisuals.scrollBar(g, p.right() - DialogueLayout.MARGIN - 3, y, cap * DialogueLayout.LINE,
                logFirst, cap, logLines.size());
        for (int i = logFirst; i < Math.min(logFirst + cap, logLines.size()); i++) {
            g.drawString(font, logLines.get(i), x, y, DialogueVisuals.IVORY, true);
            y += DialogueLayout.LINE;
        }
    }

    private int rowAt(Panel p, double x, double y) {
        int left = p.x() + DialogueLayout.MARGIN;
        if (!menuReady() || x < left || x >= left + layout.rowWidth) return -1;
        return layout.menu.rowAt(y - p.y() - DialogueLayout.BODY_TOP - current().lines().size() * DialogueLayout.LINE);
    }

    private void activate(Control button) {
        switch (button) {
            case CLOSE -> onClose();
            case AUTO -> { automatic = !automatic; reader.restartReadingTime(); }
            case LOG -> {
                log = !log;
                reader.hidden();
                if (log) rebuildLog();
                else reader.restartReadingTime();
            }
        }
    }

    private void clearPress() { pressedRow = -1; pressedButton = null; }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(x, y, button);
        clearPress();
        focusedButton = null;
        if (minecraft.options.hideGui || NpcDialogueClient.repeatsOpenClick(message, x, y)) return true;
        long now = Util.getMillis();
        update(now);
        Panel p = panel(now);
        pressedButton = p.controlAt(x, y);
        if (pressedButton != null || log) return true;
        pressedRow = rowAt(p, x, y);
        if (pressedRow >= 0) layout.menu.select(pressedRow);
        else readOrAdvance(false);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseReleased(x, y, button);
        var control = pressedButton;
        int row = pressedRow;
        clearPress();
        if (minecraft.options.hideGui) return true;
        Panel p = panel(Util.getMillis());
        if (control != null && control == p.controlAt(x, y)) activate(control);
        else if (row >= 0 && row == rowAt(p, x, y)) choose(row);
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        focusedButton = null;
        if (!minecraft.options.hideGui) {
            int row = rowAt(panel(Util.getMillis()), x, y);
            if (row >= 0) layout.menu.select(row);
        }
    }

    private void move(int step) {
        focusedButton = null;
        if (log) logFirst = Math.clamp(logFirst + step, 0, maxLogFirst());
        else if (menuReady()) layout.menu.select(layout.menu.selected() + step);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (!minecraft.options.hideGui && scrollY != 0) move(scrollY > 0 ? -1 : 1);
        return true;
    }

    private static int digit(int key) {
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_4) return key - GLFW.GLFW_KEY_1;
        if (key >= GLFW.GLFW_KEY_KP_1 && key <= GLFW.GLFW_KEY_KP_4) return key - GLFW.GLFW_KEY_KP_1;
        return -1;
    }

    private static boolean handles(int key) {
        return switch (key) {
            case GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_F1, GLFW.GLFW_KEY_TAB,
                 GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_SPACE,
                 GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_PAGE_DOWN -> true;
            default -> digit(key) >= 0;
        };
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (!handles(key)) return super.keyPressed(key, scanCode, modifiers);
        if (!reader.press(key)) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
        if (key == GLFW.GLFW_KEY_F1) {
            minecraft.options.hideGui = !minecraft.options.hideGui;
            reader.hidden();
            clearPress();
            lastUpdate = Util.getMillis();
            return true;
        }
        if (minecraft.options.hideGui) return true;
        update(Util.getMillis());
        if (key == GLFW.GLFW_KEY_TAB) {
            var controls = Control.values();
            int focus = focusedButton == null ? 0 : focusedButton.ordinal() + 1;
            int next = Math.floorMod(focus + (hasShiftDown() ? -1 : 1), controls.length + 1);
            focusedButton = next == 0 ? null : controls[next - 1];
        } else if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            move(key == GLFW.GLFW_KEY_UP ? -1 : 1);
        } else if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            move((key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1) * (log ? logCapacity() : DialogueMenu.VISIBLE));
        } else if (digit(key) >= 0) {
            if (!log && hasMenu() && digit(key) < layout.choices.size()) {
                focusedButton = null;
                if (reader.reveal()) rememberReadSource();
                else choose(digit(key));
            }
        } else if (focusedButton != null) {
            activate(focusedButton);
        } else if (!log) {
            // Space reads successive lines. Enter confirms the highlighted answer.
            readOrAdvance(key != GLFW.GLFW_KEY_SPACE);
        }
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        reader.release(key);
        return handles(key) || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {}

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { NpcDialogueClient.closeFromScreen(message); }

    @Override
    public void removed() {
        NpcDialogueClient.removed(this);
        logLines = List.of();
        super.removed();
    }
}
