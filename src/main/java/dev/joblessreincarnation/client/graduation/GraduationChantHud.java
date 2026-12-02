package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.ManaHud;
import dev.joblessreincarnation.client.dialogue.DialogueVisuals;
import dev.joblessreincarnation.client.dialogue.NpcDialogueClient;
import dev.joblessreincarnation.network.GraduationRecallSlots;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Chant bars above the status rows: the demonstration's subtitles for the nearby audience, and the examinee's
 * private bar while chanting, channelling and holding on after letting go. The distant sky has neither.
 * {@link GraduationPlateLayout} decides where they sit.
 */
public final class GraduationChantHud {
    private static final ResourceLocation PLATE = ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "hud/plate");
    private static final String KEY = "message.jobless_reincarnation.graduation.trip.chant";
    private static final String EXAM_VERSE = "message.jobless_reincarnation.graduation.exam.chant";
    private static final String EXAM_HUD = "hud.jobless_reincarnation.graduation.exam.";
    private static final String MAX_COUNTDOWN = GraduationChant.secondsLeft(0) + "s";
    private static final String MAX_EXAM_COUNTDOWN =
            GraduationStudentReadout.chantSeconds(0, GraduationStudentPayload.CHANT_TICKS) + "s";
    private static final int GOLD = 0xFFD2A459, IVORY = 0xFFFFF1D1, WHITE = 0xFFFFFFFF;
    /** Water, water dimmed for the dark beat, and the amber the mana panel warns with. */
    private static final int WATER = 0xFF41C9EA, WATER_DIM = 0xFF1D5A69, AMBER = 0xFFF5AA38;
    private static final int BACKING = 0x8A0C131D;
    private static final int LINE_Y = GraduationPlateLayout.LINE_Y, REMINDER_Y = GraduationPlateLayout.REMINDER_Y;
    private static final GraduationPlateLayout.Slide EXAMINEE_SLIDE = new GraduationPlateLayout.Slide();
    private static Language lastLanguage;
    private static int lastAge = -1;
    private static String line = "", visible = "", countdown = "";

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft client = Minecraft.getInstance();
        if (client.options.hideGui) return;
        var turn = GraduationStudentClient.current();
        // The examinee's own turn comes first; READY shows nothing of its own.
        if (turn != null && turn.phase() != GraduationStudentPayload.Phase.READY)
            renderExaminee(client, g, delta.getGameTimeDeltaPartialTick(false), turn);
        else renderDemonstration(client, g, delta);
    }

    /** The exam spell is the examinee's confirmed choice, so the ordinary spell panel would name another spell. */
    public static boolean examSpellSelected() {
        var turn = GraduationStudentClient.current();
        return turn != null && GraduationRecallSlots.TRIAL_SPELL.equals(turn.selected());
    }

    private static void renderDemonstration(Minecraft client, GuiGraphics g, DeltaTracker delta) {
        var scene = GraduationSceneClient.current();
        if (scene == null || scene.phase() != GraduationScenePayload.Phase.CHANT
                || !GraduationSceneClient.nearby(scene, client)) return;
        float age = GraduationSceneClient.age(scene, delta.getGameTimeDeltaPartialTick(false));
        int tick = (int) age;
        int verse = GraduationChant.verse(tick);
        if (verse < 0) return;
        Language language = Language.getInstance();
        if (lastAge != tick || lastLanguage != language) {
            line = language.getOrDefault(KEY + (verse + 1));
            visible = GraduationChant.reveal(line, tick);
            countdown = GraduationChant.secondsLeft(tick) + "s";
            lastAge = tick;
            lastLanguage = language;
        }

        int width = Math.min(154, g.guiWidth() - 20);
        if (width < 32) return;
        var font = client.font;
        int centre = g.guiWidth() / 2, x = centre - width / 2;
        int y = demonstrationTop(client, g, LINE_Y + font.lineHeight + 1);
        g.blitSprite(PLATE, x, y, width, 15);
        float fill = Math.min(1f, age / (GraduationScenePayload.CHANT_TICKS - 1));
        ManaHud.bar(g, x + 5, y + 4, width - 10, fill, GOLD);
        countdown(g, font, centre, y, countdown, MAX_COUNTDOWN, IVORY);
        caption(g, font, centre, y + LINE_Y, line, visible, WHITE, BACKING);
    }

    /**
     * One frame of the examinee's readout. The seconds sit in the plate's middle while chanting, and in every
     * phase when the plate stands alone. A frameColor of 0 keeps the bar's own bronze rim.
     */
    private record Examinee(float progress, int barColor, int frameColor, String seconds, int secondsColor,
            boolean chanting, String line, String shown, int lineColor, float reminder) {}

    private static @Nullable Examinee examinee(GraduationStudentPayload turn, long gameTime, float partial) {
        long now = Math.max(gameTime, turn.sentAt());
        return switch (turn.phase()) {
            case CHANTING -> {
                int chant = GraduationStudentPayload.CHANT_TICKS;
                float age = Math.max(0, now - turn.phaseStart() + partial);
                String verse = Language.getInstance().getOrDefault(
                        EXAM_VERSE + (GraduationStudentReadout.verse((int) age, chant) + 1));
                yield new Examinee(Math.min(1f, age / (chant - 1)), GOLD, 0,
                        GraduationStudentReadout.chantSeconds((int) age, chant) + "s", IVORY, true,
                        verse, GraduationStudentReadout.reveal(verse, (int) age, chant), WHITE,
                        GraduationStudentReadout.chantReminder(age, chant));
            }
            case FEEDING -> {
                float infused = GraduationStudentReadout.infused(turn.heldTicks(),
                        gameTime - turn.sentAt() + partial, turn.goal());
                int seconds = GraduationStudentReadout.secondsLeft(turn.goal() - (int) infused);
                String text = status("sustain", seconds);
                yield new Examinee(infused / turn.goal(), WATER, 0, seconds + "s", IVORY, false, text, text, WHITE,
                        GraduationStudentReadout.channelReminder(infused));
            }
            case GRACE -> {
                // The count stays where it stopped. The rim turns amber on the bright beat; the water dims between.
                boolean bright = GraduationStudentReadout.graceBright(
                        now - (turn.graceUntil() - GraduationStudentPayload.GRACE_TICKS));
                int seconds = GraduationStudentReadout.secondsLeft(turn.graceUntil() - now);
                String text = status("grace", seconds);
                yield new Examinee((float) turn.heldTicks() / turn.goal(), bright ? WATER : WATER_DIM,
                        bright ? AMBER : 0, seconds + "s", AMBER, false, text, text, AMBER, 0);
            }
            default -> null;
        };
    }

    /** Only the examinee gets the private snapshot, so nobody else sees this bar; F1 hides it with the HUD. */
    private static void renderExaminee(Minecraft client, GuiGraphics g, float partial, GraduationStudentPayload turn) {
        int width = Math.min(154, g.guiWidth() - 20);
        if (width < 32 || client.level == null) return;
        var readout = examinee(turn, client.level.getGameTime(), partial);
        if (readout == null) return;
        var font = client.font;
        int centre = g.guiWidth() / 2, x = centre - width / 2;
        // Placed for the layout, not for the lines showing, so the reminder fades without moving the plate.
        int stripTop = stripTop(g);
        var place = GraduationPlateLayout.examinee(g.guiHeight(), usual(client, g), stripTop,
                stripTop < 0 ? -1 : DialogueVisuals.narrationTop(g, 1), font.lineHeight);
        int y = EXAMINEE_SLIDE.y(place, stripTop, client.level.getGameTime() + (double) partial);
        g.blitSprite(PLATE, x, y, width, GraduationPlateLayout.PLATE_HEIGHT);
        ManaHud.bar(g, x + 5, y + 4, width - 10, readout.progress(), readout.barColor());
        if (readout.frameColor() != 0) rim(g, x + 5, y + 4, width - 10, readout.frameColor());
        boolean alone = place.tier() == GraduationPlateLayout.Tier.PLATE_ONLY;
        if (readout.chanting() || alone)
            countdown(g, font, centre, y, readout.seconds(), readout.chanting() ? MAX_EXAM_COUNTDOWN
                    : GraduationStudentReadout.secondsLeft(turn.goal()) + "s", readout.secondsColor());
        // No room for anything under or beside the plate.
        if (alone) return;
        caption(g, font, centre, y + LINE_Y, readout.line(), readout.shown(), readout.lineColor(), BACKING);
        int reminder = Math.round(255 * readout.reminder());
        // The font draws an alpha below 4 as fully opaque, so the reminder leaves just before it fades out.
        if (reminder < 8) return;
        if (place.tier() == GraduationPlateLayout.Tier.COMPACT) note(g, font, x + width, y, reminder);
        else reminder(g, font, centre, y + REMINDER_Y, reminder);
    }

    private static int demonstrationTop(Minecraft client, GuiGraphics g, int depth) {
        int stripTop = stripTop(g);
        return stripTop < 0 ? Math.max(5, usual(client, g)) : GraduationPlateLayout.demonstration(
                usual(client, g), stripTop, DialogueVisuals.narrationTop(g, 1), depth);
    }

    private static int usual(Minecraft client, GuiGraphics g) {
        return GraduationPlateLayout.usual(g.guiHeight(), Math.max(client.gui.leftHeight, client.gui.rightHeight));
    }

    /** The top of the dialogue strip, or -1 while none shows. */
    private static int stripTop(GuiGraphics g) {
        int reach = NpcDialogueClient.chantLift(g);
        return reach == 0 ? -1 : g.guiHeight() - reach;
    }

    private static void countdown(GuiGraphics g, Font font, int centre, int y, String text, String widest,
            int color) {
        int labelHalfWidth = (font.width(widest) + 1) / 2 + 3;
        g.fill(centre - labelHalfWidth, y + 2, centre + labelHalfWidth, y + 13, 0xF3182028);
        g.drawCenteredString(font, text, centre, y + (16 - font.lineHeight) / 2, color);
    }

    /** Repaints the rim and end caps of ManaHud.bar in one colour, for the bright beat of a let-go cloud. */
    private static void rim(GuiGraphics g, int x, int y, int width, int color) {
        g.fill(x, y, x + width, y + 1, color);
        g.fill(x, y + 6, x + width, y + 7, color);
        g.fill(x, y + 1, x + 1, y + 6, color);
        g.fill(x + width - 1, y + 1, x + width, y + 6, color);
    }

    private static String status(String key, int seconds) {
        return Component.translatable(EXAM_HUD + key, seconds).getString();
    }

    private static void reminder(GuiGraphics g, Font font, int centre, int y, int alpha) {
        String text = Language.getInstance().getOrDefault(EXAM_HUD + "chant_hold");
        caption(g, font, centre, y, text, text, alpha << 24 | GOLD & 0xFFFFFF, faded(alpha));
    }

    /** The compact layout's short reminder: beside the plate, level with its countdown, if it fits on screen. */
    private static void note(GuiGraphics g, Font font, int plateRight, int y, int alpha) {
        Component text = Component.translatableWithFallback(EXAM_HUD + "chant_hold_short", "Keep holding");
        int textWidth = font.width(text);
        int x = GraduationPlateLayout.noteX(plateRight, textWidth, g.guiWidth());
        if (x < 0) return;
        int textY = y + (16 - font.lineHeight) / 2;
        g.fill(x - 3, textY - 2, x + textWidth + 3, textY + font.lineHeight + 1, faded(alpha));
        g.drawString(font, text, x, textY, alpha << 24 | GOLD & 0xFFFFFF, true);
    }

    private static int faded(int alpha) {
        return (BACKING >>> 24) * alpha / 255 << 24 | BACKING & 0xFFFFFF;
    }

    /** Anchored by the complete line, so revealed characters stay in place as they appear; narrow screens shrink it. */
    private static void caption(GuiGraphics g, Font font, int centre, int y, String full, String shown,
            int color, int backing) {
        int lineWidth = Math.max(1, font.width(full));
        float scale = Math.min(1f, (g.guiWidth() - 12f) / lineWidth);
        g.pose().pushPose();
        try {
            g.pose().translate(centre, y, 0);
            g.pose().scale(scale, scale, 1);
            int left = -lineWidth / 2;
            g.fill(left - 3, -2, left + lineWidth + 3, font.lineHeight + 1, backing);
            g.drawString(font, shown, left, 0, color, true);
        } finally {
            g.pose().popPose();
        }
    }

    private GraduationChantHud() {}
}
