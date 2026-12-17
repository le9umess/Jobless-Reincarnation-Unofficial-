package dev.joblessreincarnation.client.roa;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.omen.RoaYearsClient;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Private Roa destination routes, hall starting marks, and dance steps.
 * Renders pure-geometry beams via {@link RenderType#debugQuads()} (unaffected by particle settings, zero remote
 * chunk reads) and a fixed top-center brass destination bar for {@link RoaWaypointPayload.Kind#ROUTE} so bottom
 * dialogue narration and vanilla action-bar dance cues never collide.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class RoaWaypointClient {
    /** Server refreshes every 40 ticks; 400 ticks (~20s) prevents flicker during server lag while staying bounded. */
    private static final int KEEPALIVE_TIMEOUT_TICKS = 400;
    private static final int MAX_RETIRED = 128;
    private static final int BEAM_SIDES = 8;
    private static final int RING_SEGMENTS = 64;

    private static final int BRONZE = 0xFF2C2218;
    private static final int BRASS = 0xFFA3845A;
    private static final int LIT = 0xFFDCC48F;
    private static final int DIM = 0xFF7C6341;
    private static final int SHINE = 0xFFFFF0C4;
    private static final int PLATE_TOP = 0xE2131A28;
    private static final int PLATE_BOTTOM = 0xE21A2233;
    private static final int IVORY = 0xFFF2E7CD;
    private static final int DISTANCE_GOLD = 0xFFD2A459;

    private static final LinkedHashMap<UUID, Long> RETIRED = new LinkedHashMap<>();

    @Nullable private static LocalPlayer owner;
    @Nullable private static ClientLevel world;
    @Nullable private static Connection activeConnection;
    @Nullable private static Active active;
    private static long lastWorldTick = Long.MIN_VALUE;
    private static int vanillaBossBottom;

    private static final class Active {
        final UUID sessionId;
        long revision;
        ResourceLocation dimension;
        BlockPos target;
        Component label;
        RoaWaypointPayload.Kind kind;
        final long bornMillis;
        int idleTicks;

        Active(UUID sessionId, long revision, ResourceLocation dimension, BlockPos target,
               Component label, RoaWaypointPayload.Kind kind, long bornMillis) {
            this.sessionId = sessionId;
            this.revision = revision;
            this.dimension = dimension;
            this.target = target.immutable();
            this.label = label;
            this.kind = kind;
            this.bornMillis = bornMillis;
        }
    }

    @EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void register(RegisterGuiLayersEvent event) {
            event.registerAboveAll(
                    ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_waypoint"),
                    RoaWaypointClient::renderHud);
        }

        private Layers() {}
    }

    public static void receive(@Nullable Connection connection, @Nullable RoaWaypointPayload payload) {
        if (payload == null) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || player.level() != level) return;
        Connection currentConn = player.connection.getConnection();
        if (connection != null && (connection != currentConn || !connection.isConnected())) return;

        if (owner != player || world != level || (activeConnection != null && activeConnection != currentConn)) {
            clear();
            owner = player;
            world = level;
            activeConnection = currentConn;
            lastWorldTick = level.getGameTime();
        }

        UUID sessionId = payload.sessionId();
        long revision = payload.revision();
        Long retiredRev = RETIRED.get(sessionId);

        if (!level.dimension().location().equals(payload.dimension())) return;
        if (payload.clear()) {
            retire(sessionId, retiredRev == null ? revision : Math.max(retiredRev, revision));
            if (active != null && active.sessionId.equals(sessionId) && revision >= active.revision) {
                active = null;
            }
            return;
        }

        if (retiredRev != null && revision <= retiredRev) return;

        RoaWaypointPayload.Kind kind = payload.kind();
        Component label = payload.label();

        if (active != null && active.sessionId.equals(sessionId)) {
            if (revision < active.revision) return;
            active.revision = revision;
            active.dimension = payload.dimension();
            active.target = payload.target().immutable();
            active.label = label;
            active.kind = kind;
            active.idleTicks = 0;
            lastWorldTick = level.getGameTime();
            return;
        }

        // A new outing owns the HUD now, including when the previous clear was never received.
        if (active != null) retire(active.sessionId, Long.MAX_VALUE);
        active = new Active(sessionId, revision, payload.dimension(), payload.target(), label, kind, Util.getMillis());
        lastWorldTick = level.getGameTime();
    }

    private static void retire(UUID sessionId, long revision) {
        RETIRED.remove(sessionId);
        RETIRED.put(sessionId, revision);
        if (RETIRED.size() > MAX_RETIRED) {
            RETIRED.pollFirstEntry();
        }
    }

    public static void clear() {
        active = null;
        owner = null;
        world = null;
        activeConnection = null;
        lastWorldTick = Long.MIN_VALUE;
        RETIRED.clear();
    }

    private static boolean validActive(Minecraft mc, @Nullable Active current) {
        if (current == null || mc.player == null || mc.level == null) return false;
        if (mc.player != owner || mc.level != world || mc.player.level() != world) return false;
        if (mc.player.isRemoved() || !mc.player.isAlive()) return false;
        if (!mc.player.connection.getConnection().isConnected()) return false;
        return world.dimension().location().equals(current.dimension);
    }

    @SubscribeEvent
    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (active == null) return;
        if (!validActive(mc, active)) {
            clear();
            return;
        }
        long nowTick = world.getGameTime();
        if (lastWorldTick != Long.MIN_VALUE && nowTick != lastWorldTick) {
            active.idleTicks++;
        }
        lastWorldTick = nowTick;
        if (active.idleTicks >= KEEPALIVE_TIMEOUT_TICKS) {
            active = null;
        }
    }

    @SubscribeEvent
    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (activeConnection == null || event.getConnection() == null || event.getConnection() == activeConnection) {
            clear();
        }
    }

    @SubscribeEvent
    private static void onClone(ClientPlayerNetworkEvent.Clone event) {
        clear();
    }

    @SubscribeEvent
    private static void onWorldUnload(LevelEvent.Unload event) {
        if (world != null && event.getLevel() == world) {
            clear();
        }
    }

    @SubscribeEvent
    private static void beforeGui(RenderGuiEvent.Pre event) {
        vanillaBossBottom = 0;
    }

    @SubscribeEvent
    private static void afterVanillaBoss(CustomizeGuiOverlayEvent.BossEventProgress event) {
        if (!event.isCanceled()) {
            vanillaBossBottom = Math.max(vanillaBossBottom, event.getY() + 6);
        }
    }

    @SubscribeEvent
    private static void renderWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        Active current = active;
        if (!validActive(mc, current) || mc.options.hideGui || mc.player.isSpectator()
                || mc.screen != null || mc.getOverlay() != null || RoaYearsClient.active()) return;

        Vec3 camera = event.getCamera().getPosition();
        Vec3 playerPos = mc.player.position();
        double cx = current.target.getX() + 0.5;
        double cy = current.target.getY();
        double cz = current.target.getZ() + 0.5;
        double playerHoriz = Math.hypot(playerPos.x - cx, playerPos.z - cz);
        double camHoriz = Math.hypot(camera.x - cx, camera.z - cz);

        float time = (Util.getMillis() % 1_000_000L) / 1000.0F;
        float appear = Mth.clamp((Util.getMillis() - current.bornMillis) / 220.0F, 0.0F, 1.0F);
        PoseStack pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer quads = buffers.getBuffer(RenderType.debugQuads());

        pose.pushPose();
        try {
            // Translate relative to the waypoint center so float vertices stay precise far from the origin.
            pose.translate(cx - camera.x, cy + 0.03 - camera.y, cz - camera.z);
            Matrix4f m = pose.last().pose();
            switch (current.kind) {
                case ROUTE -> renderRouteBeam(m, quads, playerHoriz, camHoriz, time, appear);
                case START -> renderStartBeam(m, quads, playerHoriz, camHoriz, time, appear);
                case STEP -> renderStepBeam(m, quads, playerHoriz, camHoriz, time, appear);
            }
        } finally {
            pose.popPose();
        }
        buffers.endBatch(RenderType.debugQuads());
    }

    private static void renderRouteBeam(Matrix4f m, VertexConsumer out, double playerHoriz, double camHoriz,
                                        float time, float appear) {
        float pulse = 0.5F + 0.5F * Mth.sin(time * 2.4F);
        float playerFade = Mth.clamp((float) ((playerHoriz - 1.35) / 2.15), 0.0F, 1.0F);
        float camFade = Mth.clamp((float) ((camHoriz - 0.75) / 0.75), 0.0F, 1.0F);
        float shaftAlpha = appear * playerFade * camFade;

        // Crisp dark-rimmed double brass ground rings remain visible when standing close.
        band(m, out, -0.002F, 0.52F, 0.98F, 36, 28, 20, Math.round(108 * appear));
        band(m, out, 0.0F, 0.56F, 0.65F, 248, 218, 140, Math.round((155 + 45 * pulse) * appear));
        band(m, out, 0.0F, 0.86F, 0.94F, 232, 188, 102, Math.round((125 + 40 * pulse) * appear));
        for (int k = 0; k < 4; k++) {
            float angle = Mth.HALF_PI * k + time * 0.35F;
            tick(m, out, 0.76F, 0.22F, 0.045F, angle, 255, 238, 184, Math.round((165 + 45 * pulse) * appear));
        }

        if (shaftAlpha <= 0.01F) return;

        // Sky-piercing +128-block golden pillar: lower bright column + gradual fade over the upper 28 blocks.
        float rotInner = time * 0.55F;
        float rotOuter = -time * 0.30F;
        // Core ivory-gold shaft
        segmentedShaft(m, out, 0.02F, 128.0F, 28.0F, 0.15F, rotInner,
                255, 246, 208, Math.round((168 + 26 * pulse) * shaftAlpha));
        // Middle warm amber-brass mantle
        segmentedShaft(m, out, 0.02F, 128.0F, 28.0F, 0.33F, rotOuter,
                238, 194, 102, Math.round((86 + 18 * pulse) * shaftAlpha));
        // Soft wide golden halo so distant rooftops never hide the destination
        segmentedShaft(m, out, 0.02F, 120.0F, 32.0F, 0.58F, rotInner * 0.5F,
                216, 166, 78, Math.round((34 + 10 * pulse) * shaftAlpha));

        // Gently rising bright wave ring along the lower 36 blocks.
        float waveBase = (time * 8.5F) % 36.0F;
        float waveAlpha = Mth.sin((waveBase / 36.0F) * Mth.PI) * 95.0F * shaftAlpha;
        if (waveAlpha > 4.0F) {
            cylinder(m, out, waveBase, waveBase + 3.2F, 0.23F, rotInner,
                    255, 250, 224, Math.round(waveAlpha), 0);
        }
    }

    private static void renderStartBeam(Matrix4f m, VertexConsumer out, double playerHoriz, double camHoriz,
                                        float time, float appear) {
        float pulse = 0.5F + 0.5F * Mth.sin(time * 2.8F);
        // Retracts cleanly before the player steps inside so it never encloses the player or flickers on the lens.
        float playerFade = Mth.clamp((float) ((playerHoriz - 0.95) / 1.15), 0.0F, 1.0F);
        float camFade = Mth.clamp((float) ((camHoriz - 0.65) / 0.55), 0.0F, 1.0F);
        float shaftAlpha = appear * playerFade * camFade;

        // Sharp dark-backed double floor ring readable on both bright marble and timber hall floors.
        band(m, out, -0.002F, 0.44F, 0.80F, 34, 26, 18, Math.round(118 * appear));
        band(m, out, 0.0F, 0.48F, 0.56F, 255, 232, 166, Math.round((170 + 45 * pulse) * appear));
        band(m, out, 0.0F, 0.70F, 0.77F, 236, 192, 108, Math.round((135 + 38 * pulse) * appear));
        for (int k = 0; k < 4; k++) {
            float angle = Mth.HALF_PI * k + Mth.PI / 4.0F;
            tick(m, out, 0.63F, 0.16F, 0.04F, angle, 255, 242, 196, Math.round((175 + 40 * pulse) * appear));
        }

        if (shaftAlpha <= 0.01F) return;

        float rot = time * 0.65F;
        // Tall 32-block champagne-gold pillar (depth-tested so ceilings cleanly cap it indoors).
        segmentedShaft(m, out, 0.02F, 32.0F, 8.0F, 0.13F, rot,
                255, 244, 200, Math.round((172 + 24 * pulse) * shaftAlpha));
        segmentedShaft(m, out, 0.02F, 32.0F, 8.0F, 0.28F, -rot * 0.6F,
                242, 198, 108, Math.round((82 + 18 * pulse) * shaftAlpha));
        segmentedShaft(m, out, 0.02F, 28.0F, 8.0F, 0.44F, rot * 0.35F,
                220, 174, 84, Math.round((32 + 10 * pulse) * shaftAlpha));
    }

    private static void renderStepBeam(Matrix4f m, VertexConsumer out, double playerHoriz, double camHoriz,
                                       float time, float appear) {
        float pulse = 0.5F + 0.5F * Mth.sin(time * 4.2F);
        // Full strength at >= 1.4 blocks, retracts cleanly as the player steps onto the tile (<= 0.72 blocks).
        float playerFade = Mth.clamp((float) ((playerHoriz - 0.72) / 0.68), 0.0F, 1.0F);
        float camFade = Mth.clamp((float) ((camHoriz - 0.55) / 0.55), 0.0F, 1.0F);
        float shaftAlpha = appear * playerFade * camFade;

        // Crisp foot-tile ring that complements the existing floor marker and arrow without clutter.
        band(m, out, -0.002F, 0.38F, 0.54F, 32, 24, 18, Math.round(120 * appear));
        band(m, out, 0.0F, 0.42F, 0.50F, 255, 236, 172, Math.round((178 + 46 * pulse) * appear));

        if (shaftAlpha <= 0.01F) return;

        float rot = time * 1.1F;
        // Distinct slender 4.2-block short beacon pillar: unmistakable across the dance floor or courtyard.
        segmentedShaft(m, out, 0.02F, 4.2F, 1.4F, 0.085F, rot,
                255, 248, 214, Math.round((186 + 26 * pulse) * shaftAlpha));
        segmentedShaft(m, out, 0.02F, 4.2F, 1.5F, 0.19F, -rot * 0.7F,
                244, 202, 110, Math.round((92 + 22 * pulse) * shaftAlpha));
        segmentedShaft(m, out, 0.02F, 3.6F, 1.4F, 0.30F, rot * 0.4F,
                224, 178, 86, Math.round((38 + 12 * pulse) * shaftAlpha));

        // Rising compact light pulse so the active step immediately draws the eye.
        float waveY = (time * 3.2F) % 3.2F;
        float waveA = Mth.sin((waveY / 3.2F) * Mth.PI) * 125.0F * shaftAlpha;
        if (waveA > 4.0F) {
            cylinder(m, out, waveY, waveY + 0.55F, 0.145F, rot,
                    255, 252, 232, Math.round(waveA), 0);
        }
    }

    private static void segmentedShaft(Matrix4f m, VertexConsumer out, float y0, float height, float topFade,
                                       float radius, float rot, int r, int g, int b, int baseAlpha) {
        if (baseAlpha <= 1) return;
        float yTop = y0 + height;
        float yFadeStart = Math.max(y0, yTop - topFade);
        if (yFadeStart > y0) {
            cylinder(m, out, y0, yFadeStart, radius, rot, r, g, b, baseAlpha, baseAlpha);
        }
        cylinder(m, out, yFadeStart, yTop, radius, rot, r, g, b, baseAlpha, 0);
    }

    private static void cylinder(Matrix4f m, VertexConsumer out, float y0, float y1, float radius, float rot,
                                 int r, int g, int b, int a0, int a1) {
        for (int i = 0; i < BEAM_SIDES; i++) {
            float ang0 = rot + Mth.TWO_PI * i / BEAM_SIDES;
            float ang1 = rot + Mth.TWO_PI * (i + 1) / BEAM_SIDES;
            float x0 = Mth.cos(ang0) * radius;
            float z0 = Mth.sin(ang0) * radius;
            float x1 = Mth.cos(ang1) * radius;
            float z1 = Mth.sin(ang1) * radius;
            vertex(m, out, x0, y0, z0, r, g, b, a0);
            vertex(m, out, x1, y0, z1, r, g, b, a0);
            vertex(m, out, x1, y1, z1, r, g, b, a1);
            vertex(m, out, x0, y1, z0, r, g, b, a1);
        }
    }

    private static void band(Matrix4f m, VertexConsumer out, float y, float inner, float outer,
                             int r, int g, int b, int a) {
        if (a <= 1) return;
        for (int i = 0; i < RING_SEGMENTS; i++) {
            float a0 = Mth.TWO_PI * i / RING_SEGMENTS;
            float a1 = Mth.TWO_PI * (i + 1) / RING_SEGMENTS;
            float c0 = Mth.cos(a0), s0 = Mth.sin(a0);
            float c1 = Mth.cos(a1), s1 = Mth.sin(a1);
            vertex(m, out, c0 * inner, y, s0 * inner, r, g, b, a);
            vertex(m, out, c0 * outer, y, s0 * outer, r, g, b, a);
            vertex(m, out, c1 * outer, y, s1 * outer, r, g, b, a);
            vertex(m, out, c1 * inner, y, s1 * inner, r, g, b, a);
        }
    }

    private static void tick(Matrix4f m, VertexConsumer out, float radius, float halfLen, float halfWidth,
                             float angle, int r, int g, int b, int a) {
        if (a <= 1) return;
        float x = Mth.cos(angle), z = Mth.sin(angle);
        float px = -z * halfWidth, pz = x * halfWidth;
        float inner = radius - halfLen, outer = radius + halfLen, y = 0.002F;
        vertex(m, out, x * inner - px, y, z * inner - pz, r, g, b, a);
        vertex(m, out, x * outer - px, y, z * outer - pz, r, g, b, a);
        vertex(m, out, x * outer + px, y, z * outer + pz, r, g, b, a);
        vertex(m, out, x * inner + px, y, z * inner + pz, r, g, b, a);
    }

    private static void vertex(Matrix4f m, VertexConsumer out, float x, float y, float z,
                               int r, int g, int b, int a) {
        out.addVertex(m, x, y, z).setColor(r, g, b, Mth.clamp(a, 0, 255));
    }

    private static void renderHud(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Active current = active;
        if (!validActive(mc, current)) return;
        if (current.kind != RoaWaypointPayload.Kind.ROUTE) return;
        if (mc.options.hideGui || mc.screen != null || mc.getOverlay() != null
                || mc.player.isSpectator() || RoaYearsClient.active()) return;
        if (current.label.getString().isEmpty()) return;

        Font font = mc.font;
        int guiW = g.guiWidth();
        double dist = Math.hypot(
                mc.player.getX() - (current.target.getX() + 0.5),
                mc.player.getZ() - (current.target.getZ() + 0.5));
        String distText = dist >= 3.0 ? " · " + Math.round(dist) + "m" : "";
        int distW = distText.isEmpty() ? 0 : font.width(distText);

        int maxPlateW = Math.min(290, Math.max(120, guiW - 24));
        int chromeW = 28 + distW; // left beacon jewel + padding + optional distance suffix
        int maxLabelW = Math.max(40, maxPlateW - chromeW);
        FormattedCharSequence labelSeq = fitSingleLine(font, current.label, maxLabelW);
        int labelW = font.width(labelSeq);
        int plateW = Math.min(maxPlateW, Math.max(112, labelW + chromeW));
        int plateH = 18;
        int x = (guiW - plateW) / 2;
        int y = vanillaBossBottom > 0 ? vanillaBossBottom + 5 : 6;

        long now = Util.getMillis();
        float pulse = 0.5F + 0.5F * Mth.sin((now % 1_000_000L) / 360.0F);
        int jewelCore = mix(LIT, SHINE, pulse);

        // Soft outer shadow + chamfered dark-vellum plate framed in aged brass.
        g.fill(x - 1, y, x + plateW + 1, y + plateH + 1, 0x55090D16);
        g.fillGradient(x + 2, y + 1, x + plateW - 2, y + plateH - 1, PLATE_TOP, PLATE_BOTTOM);
        g.fill(x + 1, y + 2, x + 2, y + plateH - 2, PLATE_TOP);
        g.fill(x + plateW - 2, y + 2, x + plateW - 1, y + plateH - 2, PLATE_TOP);

        // Outer bronze & inner lit/dim brass rules.
        g.fill(x + 2, y, x + plateW - 2, y + 1, BRONZE);
        g.fill(x + 2, y + plateH - 1, x + plateW - 2, y + plateH, BRONZE);
        g.fill(x, y + 2, x + 1, y + plateH - 2, BRONZE);
        g.fill(x + plateW - 1, y + 2, x + plateW, y + plateH - 2, BRONZE);
        g.fill(x + 3, y + 1, x + plateW - 3, y + 2, LIT);
        g.fill(x + 3, y + plateH - 2, x + plateW - 3, y + plateH - 1, DIM);

        // Left & right brass end-rivets.
        g.fill(x + 2, y + plateH / 2 - 1, x + 3, y + plateH / 2 + 1, BRASS);
        g.fill(x + plateW - 3, y + plateH / 2 - 1, x + plateW - 2, y + plateH / 2 + 1, BRASS);

        // Pulsing diamond waypoint jewel on the left of the text.
        int contentW = 10 + labelW + distW;
        int startX = x + Math.max(8, (plateW - contentW) / 2);
        int jx = startX + 3;
        int jy = y + plateH / 2;
        g.fill(jx - 2, jy, jx + 3, jy + 1, BRASS);
        g.fill(jx, jy - 2, jx + 1, jy + 3, BRASS);
        g.fill(jx - 1, jy - 1, jx + 2, jy + 2, LIT);
        g.fill(jx, jy, jx + 1, jy + 1, jewelCore);

        int textX = startX + 10;
        int textY = y + 5;
        g.drawString(font, labelSeq, textX, textY, IVORY, true);
        if (!distText.isEmpty()) {
            g.drawString(font, distText, textX + labelW, textY, DISTANCE_GOLD, true);
        }
    }

    private static FormattedCharSequence fitSingleLine(Font font, Component text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return Language.getInstance().getVisualOrder(text);
        }
        int ellipsis = font.width("…");
        FormattedText clipped = font.substrByWidth(text, Math.max(1, maxWidth - ellipsis));
        return Language.getInstance().getVisualOrder(FormattedText.composite(clipped, FormattedText.of("…")));
    }

    private static int mix(int from, int to, float t) {
        int r = Math.round(Mth.lerp(t, (from >> 16) & 255, (to >> 16) & 255));
        int gr = Math.round(Mth.lerp(t, (from >> 8) & 255, (to >> 8) & 255));
        int b = Math.round(Mth.lerp(t, from & 255, to & 255));
        return 0xFF000000 | (r << 16) | (gr << 8) | b;
    }

    private RoaWaypointClient() {}
}
