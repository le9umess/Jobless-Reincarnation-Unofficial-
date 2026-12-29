package dev.joblessreincarnation.client.turn;

import com.mojang.blaze3d.platform.InputConstants;
import dev.joblessreincarnation.client.turn.TurningPointClient.Frame;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Personal subtitles and controls. The shared frame and script own the entire timeline.
 *
 * <p>Layout refinement (r2, following tp43mix1 live-frame review):
 * <ul>
 *   <li>{@link Stage#OUTSIDE}: moves control hints out of the bottom subtitle box into a compact top-right chip
 *       (clearing the top-left Mana ring and center action), fits the subtitle strip to text width with inline
 *       speaker + dialogue formatting, omits the subtitle box completely during silent action beats, and lowers
 *       the strip right above the survival HUD so hands, blades, and the tick-46 clash stay unobstructed.</li>
 *   <li>{@link Stage#DREAM}: retains the classic centered bottom subtitle + controls panel on the full-screen canvas.</li>
 *   <li>All keybindings, mouse interactions, conflict checks, and action dispatch remain unchanged.</li>
 * </ul>
 */
public final class TurningPointHud {
    private static final String HUD = "hud.jobless_reincarnation.tp1.";
    private static final KeyMapping SKIP = binding("skip", GLFW.GLFW_KEY_V);
    private static final KeyMapping ADVANCE = binding("advance", GLFW.GLFW_KEY_ENTER);
    private static final KeyMapping DIM = binding("dimmed", GLFW.GLFW_KEY_N);
    private static final List<KeyMapping> KEYS = List.of(SKIP, ADVANCE, DIM);
    private static final int GOLD = 0xFFE0A2, INK = 0xFDF8EC, HINT = 0xE3DDD3, MUTED = 0xA29E9A;
    private static final int OUTSIDE_MAX_WIDTH = 340;
    private static final int OUTSIDE_MIN_WIDTH = 88;
    private static final int TOP_LEFT_HUD_CLEARANCE = 52;

    /**
     * Set to {@code true} only if survival HUD layers (hotbar/health/food/armor/xp) are also suppressed during
     * {@link Stage#OUTSIDE}; when {@code false}, the compact subtitle strip automatically hugs just above them.
     */
    private static final boolean OUTSIDE_SURVIVAL_HIDDEN = false;

    private record Request(UUID session, long revision, String line) {}
    private static @Nullable Request requested;
    private static boolean closingScreen;

    private static KeyMapping binding(String name, int key) {
        return new KeyMapping("key.jobless_reincarnation.tp1." + name, KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, key, "key.categories.jobless_reincarnation");
    }

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> KEYS.forEach(event::register));
        var events = NeoForge.EVENT_BUS;
        events.addListener(TurningPointHud::key);
        events.addListener(EventPriority.HIGHEST, TurningPointHud::mouse);
        // A closing screen can expose the world during the very keyPress that confirmed a choice.
        events.addListener((ScreenEvent.Closing event) -> closingScreen = true);
        events.addListener((ClientTickEvent.Pre event) -> closingScreen = false);
        events.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> requested = null);
    }

    private static boolean inGame(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.isAlive()
                && mc.screen == null && mc.getOverlay() == null && mc.isWindowActive() && !mc.isPaused();
    }

    private static boolean showing(@Nullable Frame frame) {
        return frame != null && (frame.cue().stage() == Stage.OUTSIDE || frame.cue().stage() == Stage.DREAM)
                && frame.age() >= 0 && frame.age() < frame.cue().duration();
    }

    /** Leave an overlapping key to its original action; the player's remap takes effect immediately. */
    private static boolean available(Minecraft mc, KeyMapping key) {
        if (key.isUnbound() || key.matches(GLFW.GLFW_KEY_ESCAPE, -1) || key.matches(GLFW.GLFW_KEY_F1, -1)
                || key.matches(GLFW.GLFW_KEY_F3, -1) || key.matches(GLFW.GLFW_KEY_F4, -1)) return false;
        for (KeyMapping other : mc.options.keyMappings) {
            if (other != key && key.getKey().equals(other.getKey()) && key.same(other)) return false;
        }
        return true;
    }

    private static void key(InputEvent.Key event) {
        for (KeyMapping key : KEYS) {
            if (!key.matches(event.getKey(), event.getScanCode())) continue;
            // KeyboardHandler queues both PRESS and REPEAT. Drain only our mapping, including
            // while no scene is playing; never replay a chat/confirmation/held key next tick.
            boolean queued = false;
            while (key.consumeClick()) queued = true;
            if (!queued || event.getAction() != GLFW.GLFW_PRESS || closingScreen) continue;
            Minecraft mc = Minecraft.getInstance();
            if (!inGame(mc) || !key.isConflictContextAndModifierActive() || !available(mc, key)) continue;
            Frame frame = TurningPointClient.frame(0F);
            if (showing(frame)) act(key, frame);
        }
    }

    // The normal left click is a second way to advance only with the default binding. Once
    // remapped, respect the player's choice, including unbinding the action completely.
    private static boolean dreamClick(Minecraft mc) {
        if (!ADVANCE.isDefault() || mc.options.keyUse.matchesMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)) return false;
        for (KeyMapping other : mc.options.keyMappings) {
            if (other.matchesMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT) && !other.isDefault()) return false;
        }
        return true;
    }

    private static void mouse(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (!inGame(mc) || !mc.mouseHandler.isMouseGrabbed()) return;
        Frame frame = TurningPointClient.frame(0F);
        if (!showing(frame)) return;
        boolean dream = frame.cue().stage() == Stage.DREAM;
        if (dream && event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dreamClick(mc)) {
            // Cancel before MouseHandler sets/clicks attack, also during the line guard or
            // while awaiting a reply. Releases always reach vanilla so a button can't stick.
            event.setCanceled(true);
            if (!closingScreen) act(ADVANCE, frame);
            return;
        }
        for (KeyMapping key : KEYS) {
            if (!key.matchesMouse(event.getButton()) || (key == ADVANCE && !dream)
                    || !key.isConflictContextAndModifierActive() || !available(mc, key)) continue;
            event.setCanceled(true);
            if (!closingScreen) act(key, frame);
            return;
        }
    }

    private static boolean ready(Frame frame, String line) {
        return TurningPointScript.canAdvance((int) frame.age())
                && (requested == null || !requested.session().equals(frame.cue().session())
                    || requested.revision() != frame.cue().revision() || !requested.line().equals(line));
    }

    private static void act(KeyMapping key, Frame frame) {
        if (key == SKIP) TurningPointClient.skip();
        else if (key == DIM) TurningPointClient.toggleDimmed();
        else if (key == ADVANCE && frame.cue().stage() == Stage.DREAM) {
            String line = TurningPointScript.lineKey(Stage.DREAM, (int) frame.age());
            if (line == null || !ready(frame, line)) return;
            requested = new Request(frame.cue().session(), frame.cue().revision(), line);
            TurningPointClient.advance();
        }
    }

    /** Called after the backdrop. Wake-up text is delivered separately once control returns. */
    public static void render(GuiGraphics gui, @Nullable Frame frame) {
        Minecraft mc = Minecraft.getInstance();
        if (!showing(frame) || !inGame(mc) || mc.options.hideGui) return;
        Stage stage = frame.cue().stage();
        int age = (int) frame.age();
        String line = TurningPointScript.lineKey(stage, age);
        String speaker = TurningPointScript.speakerKey(stage, age);
        if (stage == Stage.DREAM) {
            renderDreamPanel(gui, mc, frame, line, speaker);
        } else {
            renderOutsideHud(gui, mc, frame, line, speaker);
        }
    }

    /** Full-screen white dream backdrop: centered subtitle and inline control bar at the bottom. */
    private static void renderDreamPanel(
            GuiGraphics gui, Minecraft mc, Frame frame, @Nullable String line, @Nullable String speaker) {
        Font font = mc.font;
        int width = Math.min(384, gui.guiWidth() - 16);
        if (width < 40) return;
        int centre = gui.guiWidth() / 2;
        int left = centre - width / 2, right = left + width, textWidth = width - 18;
        int leading = font.lineHeight + 3;
        var words = line == null ? List.<FormattedCharSequence>of()
                : font.split(Component.translatable(line), textWidth);
        var name = speaker == null ? List.<FormattedCharSequence>of()
                : font.split(Component.translatable(speaker), textWidth);
        var hints = controls(mc, frame, line == null ? "" : line, textWidth, "    ");
        if (line == null && hints.isEmpty()) return;
        int labelHeight = name.size() * leading;
        int hintHeight = hints.isEmpty() ? 0 : 7 + hints.size() * leading;
        int height = 9 + labelHeight + words.size() * leading + hintHeight;
        int margin = Math.max(12, gui.guiHeight() / 14);
        int top = Math.max(4, gui.guiHeight() - margin - height);
        gui.fillGradient(left, top, right, top + height, 0xE41D1822, 0xF3100F17);
        gui.fill(left + 1, top, right - 1, top + 1, 0xC59D8056);
        int y = top + 5;
        for (var label : name) {
            gui.drawCenteredString(font, label, centre, y, GOLD);
            y += leading;
        }
        for (var text : words) {
            gui.drawCenteredString(font, text, centre, y, INK);
            y += leading;
        }
        if (hints.isEmpty()) return;
        gui.fill(left + 9, y + 1, right - 9, y + 2, 0x665E5548);
        y += 7;
        for (var hint : hints) {
            gui.drawCenteredString(font, hint, centre, y, HINT);
            y += leading;
        }
    }

    /**
     * Outdoor live-action HUD: keeps the center action (hands, blades, clash, actors) open by placing
     * controls in a compact top-right chip and fitting the subtitle strip tightly above the survival bar.
     */
    private static void renderOutsideHud(
            GuiGraphics gui, Minecraft mc, Frame frame, @Nullable String line, @Nullable String speaker) {
        Font font = mc.font;
        int screenW = gui.guiWidth();
        int screenH = gui.guiHeight();
        if (screenW < 64 || screenH < 64) return;

        // 1. Compact top-right control chip: always discoverable (including on silent beats) without eating bottom height.
        int chipBottom = renderOutsideControlChip(gui, mc, font, frame, screenW);

        // 2. On silent movement beats (Eris step-back / wave shock), show no subtitle box at all.
        if (line == null) return;

        int maxWidth = Math.min(OUTSIDE_MAX_WIDTH, screenW - 12);
        if (maxWidth < 48) return;
        int maxTextWidth = maxWidth - 16;

        Component combined = buildOutsideLine(speaker, line);
        var wrapped = font.split(combined, maxTextWidth);
        if (wrapped.isEmpty()) return;

        int widestLine = 0;
        for (var seq : wrapped) {
            widestLine = Math.max(widestLine, font.width(seq));
        }
        int boxWidth = Math.clamp(widestLine + 16, Math.min(OUTSIDE_MIN_WIDTH, maxWidth), maxWidth);
        int lineStep = font.lineHeight + 2;
        int height = 6 + wrapped.size() * lineStep;

        // Place directly above survival hearts/hotbar (no 16-GUI-px dead gap), and never collide with the top chip.
        int bottomMargin = outsideBottomMargin(mc, screenH, height, chipBottom);
        int top = Math.max(chipBottom + 4, screenH - bottomMargin - height);
        int centre = screenW / 2;
        int left = centre - boxWidth / 2;
        int right = left + boxWidth;

        gui.fillGradient(left, top, right, top + height, 0xD218141D, 0xE60F0D15);
        gui.fill(left + 1, top, right - 1, top + 1, 0xB89D8056);

        int y = top + 4;
        for (var seq : wrapped) {
            gui.drawCenteredString(font, seq, centre, y, INK);
            y += lineStep;
        }
    }

    private static int renderOutsideControlChip(
            GuiGraphics gui, Minecraft mc, Font font, Frame frame, int screenW) {
        int leftClearance = screenW >= 190 ? TOP_LEFT_HUD_CLEARANCE : 6;
        int maxChipWidth = screenW - leftClearance - 6;
        if (maxChipWidth < 56) return 0;

        var rows = controls(mc, frame, "", maxChipWidth - 12, "   ");
        if (rows.isEmpty()) return 0;

        int widest = 0;
        for (var row : rows) {
            widest = Math.max(widest, font.width(row));
        }
        int chipW = Math.min(maxChipWidth, widest + 12);
        int lineStep = font.lineHeight + 2;
        int chipH = 5 + rows.size() * lineStep;
        int top = 6;
        int right = screenW - 6;
        int left = Math.max(leftClearance, right - chipW);

        gui.fillGradient(left, top, right, top + chipH, 0x9C16121C, 0xB50E0C14);
        gui.fill(left + 1, top, right - 1, top + 1, 0x809D8056);

        int y = top + 3;
        for (var row : rows) {
            int rowX = right - 6 - font.width(row);
            gui.drawString(font, row, Math.max(left + 6, rowX), y, HINT);
            y += lineStep;
        }
        return top + chipH;
    }

    private static Component buildOutsideLine(@Nullable String speaker, String line) {
        if (speaker == null) {
            return Component.translatable(line).withColor(INK);
        }
        return Component.empty()
                .append(Component.translatable(speaker).withColor(GOLD))
                .append(Component.literal(" \u00B7 ").withColor(MUTED))
                .append(Component.translatable(line).withColor(INK));
    }

    /**
     * Computes a tight bottom clearance for {@link Stage#OUTSIDE}.
     * In vanilla 1.21.1, {@code Gui.leftHeight}/{@code rightHeight} start at 39 and add 10 after each drawn row,
     * so subtracting 6 places the strip ~4 GUI px cleanly above the top of the highest survival row without the
     * previous {@code guiHeight / 4} dead space.
     */
    static int outsideBottomMargin(Minecraft mc, int screenH, int boxHeight, int topChipBottom) {
        int desired;
        if (OUTSIDE_SURVIVAL_HIDDEN) {
            desired = 10;
        } else if (mc.gameMode != null && !mc.gameMode.canHurtPlayer()) {
            desired = 27;
        } else {
            desired = Math.max(39, Math.max(mc.gui.leftHeight, mc.gui.rightHeight) - 6);
        }
        int maxAllowed = Math.max(6, screenH - boxHeight - topChipBottom - 4);
        return Math.min(desired, maxAllowed);
    }

    // Wrap a whole shortcut with its label. Only split inside one if the binding itself is very long.
    private static List<FormattedCharSequence> controls(
            Minecraft mc, Frame frame, String line, int width, String separator) {
        List<FormattedCharSequence> rows = new ArrayList<>();
        var row = Component.empty();
        for (KeyMapping key : KEYS) {
            boolean next = key == ADVANCE;
            if (next && frame.cue().stage() != Stage.DREAM) continue;
            boolean mapped = available(mc, key);
            boolean leftClick = next && dreamClick(mc);
            if (!mapped && !leftClick) continue;
            var inputs = Component.literal("[");
            if (mapped) inputs.append(key.getTranslatedKeyMessage());
            if (leftClick) {
                if (mapped) inputs.append(" / ");
                inputs.append(InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_LEFT).getDisplayName());
            }
            boolean active = !next || ready(frame, line);
            String label;
            if (key == SKIP) label = "skip.button";
            else if (key == DIM) label = frame.dimmed() ? "dimmed.button" : "dimmed.button_off";
            else label = TurningPointScript.nextDream((int) frame.age()) >= frame.cue().duration()
                    ? "dream_finish.button" : "dream_advance.button";
            var hint = Component.empty().append(inputs.append("] ").withColor(active ? GOLD : MUTED))
                    .append(Component.translatable(HUD + label).withColor(active ? HINT : MUTED));
            if (!row.getSiblings().isEmpty()) {
                if (mc.font.width(row) + mc.font.width(separator) + mc.font.width(hint) > width) {
                    rows.addAll(mc.font.split(row, width));
                    row = Component.empty();
                } else row.append(separator);
            }
            row.append(hint);
        }
        if (!row.getSiblings().isEmpty()) rows.addAll(mc.font.split(row, width));
        return rows;
    }

    private TurningPointHud() {}
}
