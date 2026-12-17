package dev.joblessreincarnation.client.omen;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.JournalText;
import dev.joblessreincarnation.roa.RoaActor;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Private 5.5-second brass-and-vellum chapter interlude for the confirmed "Two Years Later" milestone.
 * Never opens a screen, hijacks the camera, mutates world state, or obscures the grown actor or crosshair.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class RoaYearsClient {
    private static final Component TITLE = Component.translatable("message.jobless_reincarnation.roa_timeskip.narration_1");
    private static final Component BODY = Component.translatable("message.jobless_reincarnation.roa_timeskip.narration_2");
    private static final int TOTAL_TICKS = 110; // 5.5 seconds at 20 TPS
    private static final float FADE_IN_TICKS = 14.0F;
    private static final float FADE_OUT_TICKS = 18.0F;
    private static final float MIN_TEXT_ALPHA = 0.025F; // Vanilla Font treats alpha byte < 4 as opaque.
    private static final double CLOSE_ERIS_RANGE = 2.5;
    private static final int MIN_LOWER_BAND = 46;

    private static @Nullable Card card;

    private static final class Card {
        final LocalPlayer player;
        final ClientLevel world;
        final int born;
        final boolean lowBand;
        @Nullable Language language;
        @Nullable Font font;
        int width;
        List<FormattedCharSequence> lines = List.of();

        Card(LocalPlayer player, ClientLevel world, boolean lowBand) {
            this.player = player;
            this.world = world;
            this.born = player.tickCount;
            this.lowBand = lowBand;
        }

        boolean valid(Minecraft game) {
            int ticks = player.tickCount - born;
            return player == game.player && game.level == world && player.level() == world
                    && !player.isRemoved() && player.isAlive()
                    && ticks >= 0 && ticks < TOTAL_TICKS
                    && game.getConnection() == player.connection
                    && player.connection.getConnection().isConnected();
        }

        void layout(Font current, int room) {
            Language activeLang = Language.getInstance();
            if (width == room && language == activeLang && current == font) return;
            language = activeLang;
            width = room;
            font = current;
            lines = JournalText.split(font.getSplitter(), BODY, width);
        }
    }

    public static void start() {
        Minecraft game = Minecraft.getInstance();
        if (game.level != null && game.player != null && game.level == game.player.level()
                && game.player.isAlive() && !game.player.isRemoved()) {
            card = new Card(game.player, game.level, closeToEris(game, game.player, game.level));
        }
    }

    public static void clear() {
        card = null;
    }

    /** True while a valid transition card is active, allowing ordinary HUD narration to pause cleanly. */
    public static boolean active() {
        Card c = card;
        if (c == null) return false;
        if (!c.valid(Minecraft.getInstance())) {
            clear();
            return false;
        }
        return true;
    }

    /** Shift below the crosshair only when Eris is right in front of the camera so her face stays clear. */
    private static boolean closeToEris(Minecraft game, LocalPlayer player, ClientLevel level) {
        if (game.hitResult instanceof EntityHitResult hit
                && hit.getEntity() instanceof RoaActor actor && actor.isEris() && actor.isAlive()) {
            return true;
        }
        Camera camera = game.gameRenderer.getMainCamera();
        Vec3 camPos = camera.isInitialized() ? camera.getPosition() : player.getEyePosition();
        Vec3 look = camera.isInitialized()
                ? new Vec3(camera.getLookVector().x(), camera.getLookVector().y(), camera.getLookVector().z())
                : player.getLookAngle();
        if (look.lengthSqr() < 1.0e-6) return false;
        look = look.normalize();
        double limitSq = CLOSE_ERIS_RANGE * CLOSE_ERIS_RANGE;
        AABB search = new AABB(camPos, camPos).inflate(CLOSE_ERIS_RANGE + 1.5);
        for (RoaActor actor : level.getEntitiesOfClass(RoaActor.class, search,
                a -> a.isEris() && a.isAlive() && !a.isRemoved())) {
            Vec3 face = actor.getEyePosition();
            if (camPos.distanceToSqr(face) > limitSq && camPos.distanceToSqr(actor.position()) > limitSq) continue;
            Vec3 toFace = face.subtract(camPos);
            if (toFace.lengthSqr() < 1.0e-6 || toFace.normalize().dot(look) > 0.35) return true;
        }
        return false;
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        if (card != null && !card.valid(Minecraft.getInstance())) clear();
    }

    @SubscribeEvent
    private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (card != null && card.player.connection.getConnection() == event.getConnection()) clear();
    }

    @SubscribeEvent
    private static void clonePlayer(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    @SubscribeEvent
    private static void unloadWorld(LevelEvent.Unload event) {
        if (card != null && event.getLevel() == card.world) clear();
    }

    private static float ease(float t) {
        t = Mth.clamp(t, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private static int ink(int rgb, float opacity) {
        int a = Mth.clamp(Math.round(255.0F * opacity), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private static void jewel(GuiGraphics g, int x, int y, int outer, int inner) {
        g.fill(x - 1, y - 1, x + 2, y + 2, outer);
        g.fill(x - 2, y, x + 3, y + 1, outer);
        g.fill(x, y - 2, x + 1, y + 3, outer);
        g.fill(x, y, x + 1, y + 1, inner);
    }

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Card c = card;
        Minecraft game = Minecraft.getInstance();
        if (c == null || !c.valid(game) || game.options.hideGui || game.screen != null) return;

        float age = c.player.tickCount - c.born + delta.getGameTimeDeltaPartialTick(false);
        if (age < 0.0F || age >= TOTAL_TICKS) return;

        float alpha = Math.min(ease(age / FADE_IN_TICKS), ease((TOTAL_TICKS - age) / FADE_OUT_TICKS));
        if (alpha < MIN_TEXT_ALPHA) return;

        Font font = game.font;
        int guiW = g.guiWidth();
        int guiH = g.guiHeight();
        int w = Math.min(320, Math.max(132, guiW - 28));
        c.layout(font, w - 24);

        int bodyLines = Math.max(1, c.lines.size());
        int height = 34 + 10 * bodyLines;

        // Place in the lower band (between crosshair and hotbar) when close to Eris and GUI height permits.
        int lowerTop = guiH / 2 + 10;
        // NeoForge accumulates both HUD stacks in ten-pixel rows, including an unused next row.
        // Keep the shadow clear of armor, extra hearts, breath and mounted health.
        int lowerBottom = guiH - Math.max(46, Math.max(game.gui.leftHeight, game.gui.rightHeight) - 7);
        int lowerRoom = lowerBottom - lowerTop;
        boolean placeLow = c.lowBand && lowerRoom >= MIN_LOWER_BAND;

        float scale;
        int drawY;
        int drift = Math.round(3.0F * (1.0F - ease(age / 14.0F)));
        if (placeLow) {
            scale = Math.min(1.0F, Math.min((float) lowerRoom / height, (guiW - 12.0F) / w));
            if (scale <= 0.0F) return;
            int scaledH = Math.round(height * scale);
            int targetY = lowerTop + Math.max(0, (lowerRoom - scaledH) / 2);
            drawY = Math.min(lowerBottom - scaledH, targetY + drift);
        } else {
            scale = Math.min(1.0F, Math.min((guiH - 56.0F) / height, (guiW - 12.0F) / w));
            if (scale <= 0.0F) return;
            int scaledH = Math.round(height * scale);
            int maxTop = Math.max(8, Math.min(guiH - scaledH - 56, Math.round(guiH * 0.36F) - scaledH));
            int targetY = Mth.clamp(Math.round(guiH * 0.055F), 10, Math.max(10, Math.min(26, maxTop)));
            drawY = Math.max(8, targetY - drift);
        }

        int half = w / 2;
        float shimmer = 0.88F + 0.12F * Mth.sin(age * 0.14F);
        int brass = ink(0xC89852, alpha);
        int bright = ink(0xF9D792, alpha * shimmer);
        int trim = ink(0x755736, alpha * 0.92F);
        int goldTitle = ink(0xF3CA7D, alpha);

        g.pose().pushPose();
        try {
            g.pose().translate(guiW / 2.0F, drawY, 0.0F);
            g.pose().scale(scale, scale, 1.0F);

            // Soft outer shadow veil for crisp daylight contrast.
            g.fill(-half - 2, -1, half + 2, height + 2, ink(0x090D16, 0.38F * alpha));

            // Chamfered dark-vellum chapter plaque with subtle vertical gradient.
            g.fillGradient(-half + 2, 0, half - 2, height,
                    ink(0x131A28, 0.91F * alpha), ink(0x1A2233, 0.91F * alpha));
            g.fill(-half, 2, -half + 2, height - 2, ink(0x151D2C, 0.91F * alpha));
            g.fill(half - 2, 2, half, height - 2, ink(0x151D2C, 0.91F * alpha));

            // Subtle top warm parchment-gold sheen.
            g.fillGradient(-half + 3, 2, half - 3, 16,
                    ink(0xC89852, 0.09F * alpha), ink(0xC89852, 0.0F));

            // Gentle page-turn light sweep across the plaque (ticks 4..26) evoking two years turning.
            if (age >= 4.0F && age <= 26.0F) {
                float sweep = ease((age - 4.0F) / 22.0F);
                int bandW = Math.max(18, w / 5);
                int cx = Math.round(Mth.lerp(sweep, -half - bandW * 0.5F, half + bandW * 0.5F));
                int x0 = Math.max(-half + 3, cx - bandW / 2);
                int x1 = Math.min(half - 3, cx + bandW / 2);
                float sweepAlpha = Mth.sin(sweep * Mth.PI) * 0.14F * alpha;
                if (x1 > x0 && sweepAlpha > 0.005F) {
                    g.fill(x0, 2, x1, height - 2, ink(0xF7D794, sweepAlpha));
                }
            }

            // Inner double hairline trim.
            g.fill(-half + 4, 3, half - 4, 4, trim);
            g.fill(-half + 4, height - 4, half - 4, height - 3, trim);
            g.fill(-half + 3, 4, -half + 4, height - 4, trim);
            g.fill(half - 4, 4, half - 3, height - 4, trim);

            // Unfurling top and bottom brass rules with center & corner rivets.
            int run = Math.round((half - 4) * ease(age / 15.0F));
            for (int edge : new int[]{1, height - 2}) {
                g.fill(-run, edge, run + 1, edge + 1, brass);
                jewel(g, 0, edge, brass, bright);
                if (run >= half - 6) {
                    for (int side : new int[]{-1, 1}) {
                        jewel(g, side * (half - 3), edge, brass, bright);
                    }
                }
            }

            // Title row with flanking unfolded rules.
            int rawTitleW = Math.max(1, font.width(TITLE));
            float titleScale = Math.min(1.22F, (w - 56.0F) / rawTitleW);
            int halfTitle = Math.round(rawTitleW * titleScale / 2.0F) + 9;
            int flankEnd = Math.max(halfTitle, run - 14);
            if (flankEnd > halfTitle) {
                g.fill(-flankEnd, 12, -halfTitle, 13, trim);
                g.fill(halfTitle, 12, flankEnd, 13, trim);
                jewel(g, -halfTitle, 12, brass, bright);
                jewel(g, halfTitle, 12, brass, bright);
            }

            boolean shadow = alpha >= 0.25F;
            g.pose().pushPose();
            g.pose().translate(0.0F, 7.0F, 0.0F);
            g.pose().scale(titleScale, titleScale, 1.0F);
            g.drawString(font, TITLE, -rawTitleW / 2, 0, goldTitle, shadow);
            g.pose().popPose();

            // Delicate divider between chapter heading and narration body.
            float divProg = ease((age - 4.0F) / 12.0F);
            int divHalf = Math.round((half - 18) * divProg);
            if (divHalf > 4) {
                g.fill(-divHalf, 21, divHalf + 1, 22, ink(0x8A693F, 0.72F * alpha));
                g.fill(-1, 21, 2, 22, bright);
            }

            // Narration body (fade in smoothly slightly after the heading).
            float bodyAlpha = alpha * ease((age - 7.0F) / 10.0F);
            if (bodyAlpha >= MIN_TEXT_ALPHA) {
                int bodyColor = ink(0xF2E7CD, bodyAlpha);
                boolean bodyShadow = bodyAlpha >= 0.25F;
                int baseline = 26;
                for (FormattedCharSequence line : c.lines) {
                    g.drawString(font, line, -font.width(line) / 2, baseline, bodyColor, bodyShadow);
                    baseline += 10;
                }
            }
        } finally {
            g.pose().popPose();
        }
    }

    private RoaYearsClient() {}
}
