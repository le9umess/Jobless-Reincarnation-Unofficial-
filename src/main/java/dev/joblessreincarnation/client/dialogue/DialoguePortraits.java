package dev.joblessreincarnation.client.dialogue;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.epic.V02NpcRenderer;
import dev.joblessreincarnation.client.npc.RoxyRendering;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.RikarisuGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.jetbrains.annotations.Nullable;

/** Orthographic portraits have their own models and poses. The world camera and both live actors stay under gameplay control. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DialoguePortraits {
    private EntityRenderer<?> lastPlayerRenderer;
    private PlayerModel<AbstractClientPlayer> playerModel;
    private boolean slim;
    private LivingEntity lastAnchor;
    private DialogueSpeaker lastRole;
    private LivingEntity localSpeaker;
    private long lookupTick;

    @SubscribeEvent
    public static void register(RegisterGuiLayersEvent event) {
        event.registerBelow(VanillaGuiLayers.CROSSHAIR, ResourceLocation.fromNamespaceAndPath(
                JoblessReincarnation.MOD_ID, "dialogue_portraits"), (graphics, delta) -> {
            if (Minecraft.getInstance().screen instanceof NpcDialogueScreen screen) screen.renderPortraits(graphics);
        });
    }

    /** Scope relayed portraits to this screen and at most one loaded-actor query per game tick. */
    private @Nullable LivingEntity portrait(@Nullable LivingEntity anchor, @Nullable DialogueSpeaker role) {
        if (anchor == null || role == null) return null;
        if (role.matches(anchor)) return anchor;
        if (!role.relaysFrom(anchor)) return null;
        long tick = anchor.level().getGameTime();
        if (lastAnchor != anchor || lastRole != role || lookupTick != tick) {
            lastAnchor = anchor;
            lastRole = role;
            lookupTick = tick;
            localSpeaker = role.portraitActor(anchor);
        }
        return localSpeaker != null && localSpeaker.isAlive() && !localSpeaker.isRemoved()
                && localSpeaker.level() == anchor.level() && role.matches(localSpeaker) ? localSpeaker : null;
    }

    void draw(GuiGraphics g, @Nullable LivingEntity anchor, @Nullable DialogueSpeaker speaker, DialogueVisuals.Panel panel,
              float playerVoice, float opacity) {
        int width = g.guiWidth();
        if (speaker == DialogueSpeaker.COMMON || width < 340 || opacity <= 0) return;
        LivingEntity actor = portrait(anchor, speaker);
        boolean hasActor = actor != null && speaker != null;
        int npcX = Math.max(panel.x() - 45, 40);
        int playerX = Math.min(panel.right() + 45, width - 40);
        int arcTop = panel.bottom() - DialogueLayout.BASE_HEIGHT - 45;
        float npcEmphasis = 1 - playerVoice;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (hasActor) arc(g, npcX, arcTop, npcEmphasis, opacity);
        if (width >= 400) arc(g, playerX, arcTop, playerVoice, opacity);

        // Crop below the thighs, tuned per character mesh height (Sylphie framed for child height).
        if (hasActor) {
            float npcScale = speaker.talkScale() * Mth.lerp(npcEmphasis, .85f, 1);
            int centre = npcX + speaker.talkXOffset();
            if (speaker == DialogueSpeaker.ERIS || speaker == DialogueSpeaker.ERIS_12 || speaker == DialogueSpeaker.PHILIP)
                centre -= Mth.clamp(23 - (panel.x() - centre), 0, 8);
            begin(g, centre, g.guiHeight() + speaker.talkFeetOffset() * npcScale,
                    npcScale, 22, .5f + .5f * npcEmphasis, opacity);
            try {
                drawActor(g, actor, true);
            } finally {
                end(g, opacity);
            }
        }
        var player = Minecraft.getInstance().player;
        if (width >= 400 && player != null) {
            float scale = 96 * Mth.lerp(playerVoice, .85f, 1);
            begin(g, playerX, g.guiHeight() + 7 * scale / 16, scale, -22, .5f + .5f * playerVoice, opacity);
            try {
                drawPlayer(g, player);
            } finally {
                end(g, opacity);
            }
        }
        g.setColor(1, 1, 1, 1);
    }

    private static void arc(GuiGraphics g, int x, int y, float emphasis, float opacity) {
        g.setColor(1, 1, 1, opacity * Mth.lerp(emphasis, .6f, 1));
        g.blitSprite(DialogueVisuals.ARC, x - 45, y, 90, 70);
    }

    static void head(GuiGraphics g, LivingEntity actor, DialogueSpeaker speaker, int x, int y, float opacity) {
        float scale = speaker.medallionScale();
        float feet = speaker == DialogueSpeaker.ROXY
                ? y + 23 + 17 * scale / 16
                : y + 11.5f + speaker.medallionFaceMid() * scale;
        g.enableScissor(x, y, x + 23, y + 23);
        try {
            begin(g, x + 11.5f, feet, scale, 12, 1, opacity);
            try {
                drawActor(g, actor, false);
            } finally {
                end(g, opacity);
            }
        } finally {
            g.disableScissor();
        }
    }

    private static void drawActor(GuiGraphics g, LivingEntity actor, boolean heldProp) {
        if (actor instanceof MigurdActor villager) {
            V02NpcRenderer.drawMigurdPortrait(villager, g.pose(), g.bufferSource());
        } else if (actor instanceof RikarisuGuard guard) {
            V02NpcRenderer.drawGuardPortrait(guard, g.pose(), g.bufferSource());
        } else if (actor instanceof RoxyTutorEntity tutor) {
            RoxyRendering.drawPortrait(tutor, g.pose(), g.bufferSource(), heldProp);
        } else if (actor instanceof FamilyResidentEntity resident) {
            V02NpcRenderer.drawFamilyPortrait(resident, g.pose(), g.bufferSource(), heldProp);
        } else if (actor instanceof dev.joblessreincarnation.roa.RoaActor cast) {
            V02NpcRenderer.drawRoaPortrait(cast, g.pose(), g.bufferSource());
        } else if (actor instanceof dev.joblessreincarnation.roa.RuijerdActor traveler) {
            V02NpcRenderer.drawRuijerdPortrait(traveler, g.pose(), g.bufferSource());
        } else if (actor instanceof dev.joblessreincarnation.roa.BoreasHost host) {
            V02NpcRenderer.drawHostPortrait(host, g.pose(), g.bufferSource());
        } else if (actor instanceof SylphietteEntity child) {
            V02NpcRenderer.drawSylphiePortrait(child, g.pose(), g.bufferSource());
        }
    }

    private static void begin(GuiGraphics g, float x, float feet, float scale, int yaw, float shade, float opacity) {
        g.flush();
        var poses = g.pose();
        poses.pushPose();
        poses.translate(x, feet, 80);
        poses.scale(scale, scale, -scale);
        poses.mulPose(Axis.ZP.rotationDegrees(180));
        poses.mulPose(Axis.YP.rotationDegrees(yaw));
        Lighting.setupForEntityInInventory();
        g.setColor(shade, shade, shade, opacity);
    }

    private static void end(GuiGraphics g, float opacity) {
        try {
            g.flush();
        } finally {
            g.pose().popPose();
            Lighting.setupFor3DItems();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.setColor(1, 1, 1, opacity);
        }
    }

    private void drawPlayer(GuiGraphics g, AbstractClientPlayer player) {
        Minecraft client = Minecraft.getInstance();
        var skin = player.getSkin();
        boolean narrowArms = skin.model() == PlayerSkin.Model.SLIM;
        var renderer = client.getEntityRenderDispatcher().getRenderer(player);
        // A resource reload replaces the registered renderer and its baked layers.
        if (renderer != lastPlayerRenderer || slim != narrowArms) {
            slim = narrowArms;
            lastPlayerRenderer = renderer;
            playerModel = new PlayerModel<>(client.getEntityModels().bakeLayer(slim ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER), slim);
            playerModel.young = false;
            playerModel.leftArm.zRot = -.055f;
            playerModel.rightArm.zRot = .055f;
            playerModel.leftSleeve.copyFrom(playerModel.leftArm);
            playerModel.rightSleeve.copyFrom(playerModel.rightArm);
        }
        playerModel.hat.visible = player.isModelPartShown(PlayerModelPart.HAT);
        playerModel.jacket.visible = player.isModelPartShown(PlayerModelPart.JACKET);
        playerModel.leftSleeve.visible = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        playerModel.rightSleeve.visible = player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
        playerModel.leftPants.visible = player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG);
        playerModel.rightPants.visible = player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG);
        g.pose().scale(-1, -1, 1);
        g.pose().translate(0, -1.5f, 0);
        playerModel.renderToBuffer(g.pose(), g.bufferSource().getBuffer(playerModel.renderType(skin.texture())),
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
    }
}
