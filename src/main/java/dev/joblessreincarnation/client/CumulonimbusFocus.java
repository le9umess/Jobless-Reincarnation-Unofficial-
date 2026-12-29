package dev.joblessreincarnation.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.graduation.GraduationChantHud;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.magic.FieldStorm;
import dev.joblessreincarnation.magic.SpellCasting;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.SpellSpriteOptions;
import dev.joblessreincarnation.magic.StaffSide;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * Local-only staff-tip focus while the caster chants standalone Cumulonimbus outdoors (80 ticks).
 * Condenses cool moisture into a miniature swirling storm core with subtle micro-lightning arcs at the tip.
 * Purely client cosmetic: zero packets, zero world weather changes, and silent during the graduation exam.
 *
 * <p>Shader hygiene: preserves the original untextured {@code POSITION_COLOR} arc path when no shader pack is active
 * (keeping vanilla unshaded alpha and zero fog unchanged), switches to textured {@code PARTICLE} format under active
 * Iris shader packs so filaments remain visible, and restores {@link RenderSystem#defaultBlendFunc()} immediately in
 * {@code AFTER_PARTICLES} so additive blending never leaks into subsequent vanilla weather rendering.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class CumulonimbusFocus {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static boolean usedAdditiveBlend;

    private static final ParticleRenderType ARC_LAYER = new ParticleRenderType() {
        @Override public BufferBuilder begin(Tesselator tesselator, TextureManager textures) {
            usedAdditiveBlend = true;
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            return tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        }
        @Override public String toString() { return "JOBLESS_STORM_FOCUS_ARC"; }
    };

    private static final ParticleRenderType ARC_LAYER_SHADED = new ParticleRenderType() {
        @Override public BufferBuilder begin(Tesselator tesselator, TextureManager textures) {
            usedAdditiveBlend = true;
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getParticleShader);
            RenderSystem.setShaderTexture(0, WHITE);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            return tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        }
        @Override public String toString() { return "JOBLESS_STORM_FOCUS_ARC_SHADED"; }
    };

    private static boolean readyCuePlayed;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private static void restoreBlendAfterParticles(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES && usedAdditiveBlend) {
            usedAdditiveBlend = false;
            RenderSystem.defaultBlendFunc();
        }
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        LocalPlayer player = client.player;
        if (level == null || player == null || client.isPaused()) return;
        if (!chantingOutdoorStorm(player)) {
            readyCuePlayed = false;
            return;
        }
        int used = player.getTicksUsingItem();
        int chant = FieldStorm.CHANT_TICKS;
        int completed = used + 1;
        boolean ready = completed >= chant;
        if (used % 2 != 0 && completed != chant) return;

        Vec3 worldTip = visibleWorldFocus(level, player);
        if (worldTip == null) return;
        Vec3 centre = StaffTipView.focus(worldTip, player.getId());
        Vec3 axis = player.getLookAngle().normalize();
        float progress = Mth.clamp((float) completed / Math.max(1, chant), 0.0F, 1.0F);
        float smooth = progress * progress * (3.0F - 2.0F * progress);
        float near = Mth.clamp((float) client.gameRenderer.getMainCamera().getPosition().distanceTo(centre) / 2.2F, 0.45F, 1.0F);
        boolean minimal = client.options.particles().get() == ParticleStatus.MINIMAL;
        boolean calm = client.options.hideLightningFlash().get();
        RandomSource random = level.random;

        float coreSize = (0.022F + 0.048F * smooth) * Mth.sqrt(near);
        client.particleEngine.add(new StormCore(level, centre.x, centre.y, centre.z, axis, coreSize, smooth, completed, ready, calm));

        if (!minimal) {
            windIn(level, centre, axis, progress < 0.35F ? 2 : 3, completed, smooth, near);
            if (used % 4 == 0) {
                level.addParticle(new SpellSpriteOptions(SpellSpriteOptions.MIST, (0.08F + 0.09F * smooth) * near, 9 + random.nextInt(5)),
                        centre.x + (random.nextDouble() - 0.5) * 0.08 * near,
                        centre.y + (random.nextDouble() - 0.5) * 0.06 * near,
                        centre.z + (random.nextDouble() - 0.5) * 0.08 * near,
                        (random.nextDouble() - 0.5) * 0.008, 0.008 + random.nextDouble() * 0.008, (random.nextDouble() - 0.5) * 0.008);
            }
        }

        // Micro-lightning filaments begin crackling once moisture condenses past 35% of the chant.
        if (progress >= 0.35F) {
            boolean spawnArc = calm ? (used % 6 == 0) : (ready || progress > 0.72F || used % 4 == 0);
            if (spawnArc) {
                int count = minimal || calm ? 1 : (ready ? 2 : 1);
                for (int i = 0; i < count; i++) {
                    client.particleEngine.add(new StormArc(level, centre, near, smooth, ready, calm, random));
                }
            }
        }

        if (ready && !readyCuePlayed) {
            readyCuePlayed = true;
            if (!minimal) {
                client.particleEngine.createParticle(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_PALE, 0.24F * near, 5),
                        centre.x, centre.y, centre.z, 0, 0, 0);
            }
            level.playLocalSound(centre.x, centre.y, centre.z, SoundEvents.LIGHTNING_BOLT_THUNDER,
                    SoundSource.PLAYERS, 0.12F, 1.65F, false);
            level.playLocalSound(centre.x, centre.y, centre.z, SoundEvents.AMETHYST_BLOCK_CHIME,
                    SoundSource.PLAYERS, 0.16F, 1.35F, false);
        }
    }

    /**
     * How far something has turned after {@code chanted} ticks when it starts at {@code slow} radians a tick and gains up to
     * {@code more} as the storm gathers: that speed, {@code slow + more * smooth}, added up over the chant. A changing speed times
     * the world's clock would throw every new batch to an angle of its own.
     */
    static float turned(double slow, double more, int chanted) {
        double chant = FieldStorm.CHANT_TICKS, p = Math.min(1.0, chanted / chant);
        double gained = chant * (p * p * p - p * p * p * p / 2.0) + Math.max(0.0, chanted - chant);
        return ClockAngle.withinTurn(slow * chanted + more * gained);
    }

    /** One drop on each of the {@code arms} that wind in to the core. */
    static void windIn(ClientLevel level, Vec3 centre, Vec3 axis, int arms, int chanted, float smooth, float near) {
        RandomSource random = level.random;
        float phase = turned(0.65, 0.45, chanted);
        for (int arm = 0; arm < arms; arm++) {
            float angle = phase + arm * Mth.TWO_PI / arms;
            float radius = (0.46F - 0.14F * smooth + random.nextFloat() * 0.06F) * near;
            SpellSpriteParticle.spiral(
                    new SpellSpriteOptions(SpellSpriteOptions.FOCUS_DROP, (0.028F + random.nextFloat() * 0.024F) * near, 8 + random.nextInt(3)),
                    centre, axis, radius, 0.14F + random.nextFloat() * 0.1F, angle, 6.2F + 2.4F * smooth);
        }
    }

    private static boolean chantingOutdoorStorm(LocalPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isShiftKeyDown()
                && player.containerMenu == player.inventoryMenu
                && player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && player.getUseItem() == player.getMainHandItem()
                && SpellCasting.canUseWand(player, player.getUseItem())
                && !player.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())
                && !GraduationChantHud.examSpellSelected()
                && SpellCatalog.active(player) == SpellCatalog.CUMULONIMBUS;
    }

    private static Vec3 visibleWorldFocus(ClientLevel level, LocalPlayer player) {
        double yaw = Math.toRadians(player.getYRot());
        double side = StaffSide.of(player);
        Vec3 eye = player.getEyePosition();
        Vec3 focus = eye.add(player.getLookAngle().scale(1.05))
                .add(-Math.cos(yaw) * 0.19 * side, -0.15, -Math.sin(yaw) * 0.19 * side);
        if (!Double.isFinite(eye.x) || !Double.isFinite(focus.x)) return null;
        BlockPos at = BlockPos.containing(focus);
        if (!level.hasChunkAt(at) || inWater(level, eye) || inWater(level, focus)) return null;
        HitResult hit = level.clip(new ClipContext(eye, focus, ClipContext.Block.COLLIDER, ClipContext.Fluid.WATER, player));
        return hit.getType() == HitResult.Type.MISS ? focus : null;
    }

    private static boolean inWater(ClientLevel level, Vec3 point) {
        BlockPos pos = BlockPos.containing(point);
        var fluid = level.getFluidState(pos);
        if (!fluid.is(FluidTags.WATER)) return false;
        Vec3 local = point.subtract(Vec3.atLowerCornerOf(pos));
        return fluid.getShape(level, pos).toAabbs().stream().anyMatch(box -> box.contains(local));
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) { readyCuePlayed = false; usedAdditiveBlend = false; }
    @SubscribeEvent private static void respawn(ClientPlayerNetworkEvent.Clone event) { readyCuePlayed = false; }
    @SubscribeEvent private static void unload(LevelEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        readyCuePlayed = false;
        usedAdditiveBlend = false;
    }

    /** Compact swirling thunderhead core at the staff tip, brightening with internal electric veins as it charges. */
    private static final class StormCore extends Particle {
        private static final ResourceLocation CLOUD_TEX = ResourceLocation.withDefaultNamespace("block/powder_snow");
        private static final int SEGMENTS = 10, BANDS = 6;
        private final Vec3 axis, side, up;
        private final float size, charge, start;
        private final boolean ready, calm;

        StormCore(ClientLevel level, double x, double y, double z, Vec3 axis, float size, float charge, int chanted, boolean ready, boolean calm) {
            super(level, x, y, z);
            lifetime = 2;
            hasPhysics = false;
            this.axis = axis;
            Vec3 across = axis.cross(new Vec3(0, 1, 0));
            side = across.lengthSqr() > 1.0E-4 ? across.normalize() : new Vec3(1, 0, 0);
            up = axis.cross(side).normalize();
            this.size = size;
            this.charge = charge;
            start = turned(0.35, 0.55, chanted);
            this.ready = ready;
            this.calm = calm;
        }

        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.TERRAIN_SHEET; }
        @Override public void tick() {
            xo = x; yo = y; zo = z;
            if (age++ >= lifetime) remove();
        }

        @Override public void render(VertexConsumer buffer, Camera camera, float partialTick) {
            if (ShaderPacks.shadowPass() || size <= 0.002F) return;
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(CLOUD_TEX);
            Vec3 eye = camera.getPosition();
            Vec3 centre = new Vec3(x - eye.x, y - eye.y, z - eye.z);
            // On from where it was made, at the speed of that moment: the next core takes over at the same angle.
            float spin = start + (0.35F + 0.55F * charge) * (age + partialTick);
            float pulse = calm ? 0.5F : 0.5F + 0.5F * Mth.sin(ClockAngle.ofWorld(level, partialTick, ready ? 0.9 : 0.45));
            float veins = ClockAngle.ofWorld(level, partialTick, 0.55);
            float billowA = ClockAngle.ofWorld(level, partialTick, 0.6), billowB = ClockAngle.ofWorld(level, partialTick, 0.4);
            int light = LightTexture.FULL_BRIGHT;
            for (int band = 0; band < BANDS; band++) {
                float lower = -Mth.HALF_PI + band * Mth.PI / BANDS, upper = lower + Mth.PI / BANDS;
                for (int segment = 0; segment < SEGMENTS; segment++) {
                    float left = spin + segment * Mth.TWO_PI / SEGMENTS, right = left + Mth.TWO_PI / SEGMENTS;
                    Vec3 a = point(centre, lower, left, billowA, billowB), b = point(centre, upper, left, billowA, billowB);
                    Vec3 c = point(centre, upper, right, billowA, billowB), d = point(centre, lower, right, billowA, billowB);
                    float latitude = (lower + upper) * 0.5F, longitude = (left + right) * 0.5F - spin;
                    float vein = Mth.sin(3.0F * longitude + 2.4F * latitude + veins);
                    boolean electric = charge > 0.35F && vein > (ready ? 0.45F : 0.65F);
                    float glow = electric ? (0.45F + 0.55F * pulse) * charge : 0.0F;
                    float shade = 0.55F + 0.35F * (0.5F + 0.5F * Mth.sin(latitude));
                    float r = Mth.lerp(glow, 0.24F * shade + 0.14F * charge, 0.80F);
                    float g = Mth.lerp(glow, 0.29F * shade + 0.18F * charge, 0.88F);
                    float bl = Mth.lerp(glow, 0.44F * shade + 0.28F * charge, 1.00F);
                    float alpha = Mth.lerp(glow, 0.72F + 0.14F * charge, 0.94F);
                    float u0 = sprite.getU(segment / (float) SEGMENTS), u1 = sprite.getU((segment + 1) / (float) SEGMENTS);
                    float v0 = sprite.getV(band / (float) BANDS), v1 = sprite.getV((band + 1) / (float) BANDS);
                    vertex(buffer, a, u0, v0, r, g, bl, alpha, light);
                    vertex(buffer, d, u1, v0, r, g, bl, alpha, light);
                    vertex(buffer, c, u1, v1, r, g, bl, alpha, light);
                    vertex(buffer, b, u0, v1, r, g, bl, alpha, light);
                }
            }
        }

        private Vec3 point(Vec3 centre, float latitude, float longitude, float billowA, float billowB) {
            float billow = 1.0F + 0.16F * Mth.sin(3.0F * longitude + billowA) * Mth.cos(2.0F * latitude - billowB);
            float r = size * billow;
            return centre.add(axis.scale(Mth.sin(latitude) * r * 0.92F))
                    .add(side.scale(Mth.cos(latitude) * Mth.cos(longitude) * r * 1.08F))
                    .add(up.scale(Mth.cos(latitude) * Mth.sin(longitude) * r));
        }

        private static void vertex(VertexConsumer buffer, Vec3 at, float u, float v, float r, float g, float b, float a, int light) {
            buffer.addVertex((float) at.x, (float) at.y, (float) at.z).setUv(u, v).setColor(r, g, b, a).setLight(light);
        }
    }

    /** Short jagged 3D micro-lightning filament crackling around the storm core at the staff tip. */
    private static final class StormArc extends Particle {
        private static final int JOINTS = 6;
        private final Vec3[] points = new Vec3[JOINTS];
        private final float width;
        private final float strength;
        private final boolean shadedMode;

        StormArc(ClientLevel level, Vec3 centre, float near, float charge, boolean ready, boolean calm, RandomSource random) {
            super(level, centre.x, centre.y, centre.z);
            lifetime = calm ? 5 : (ready ? 3 : 4);
            hasPhysics = false;
            width = (0.008F + 0.007F * charge) * near;
            strength = (calm ? 0.42F : 1.0F) * (0.65F + 0.35F * charge);
            // Lock particle render type at spawn so ParticleEngine's queue key stays consistent for this particle's life.
            shadedMode = ShaderPacks.active();

            Vec3 dir = randomUnit(random);
            Vec3 orthA = dir.cross(new Vec3(0, 1, 0));
            if (orthA.lengthSqr() < 1.0E-4) orthA = new Vec3(1, 0, 0);
            else orthA = orthA.normalize();
            Vec3 orthB = dir.cross(orthA).normalize();

            float reach = 0.11F + 0.11F * charge + random.nextFloat() * 0.05F;
            float arcSweep = (0.6F + random.nextFloat() * 0.9F) * (random.nextBoolean() ? 1.0F : -1.0F);
            for (int i = 0; i < JOINTS; i++) {
                float t = i / (float) (JOINTS - 1);
                float envelope = Mth.sin(t * Mth.PI);
                float angle = t * arcSweep;
                Vec3 radial = dir.scale(Mth.cos(angle)).add(orthA.scale(Mth.sin(angle)));
                float jitterA = (random.nextFloat() - 0.5F) * 0.085F * near * envelope;
                float jitterB = (random.nextFloat() - 0.5F) * 0.085F * near * envelope;
                // Anchor near the core surface, arch outward, then snap back toward the core or trailing tip.
                float dist = (0.03F + reach * (ready ? 0.55F + 0.45F * envelope : t * 0.85F + 0.25F * envelope)) * near;
                points[i] = centre.add(radial.scale(dist)).add(orthA.scale(jitterA)).add(orthB.scale(jitterB));
            }
        }

        @Override public ParticleRenderType getRenderType() { return shadedMode ? ARC_LAYER_SHADED : ARC_LAYER; }
        @Override public void tick() {
            xo = x; yo = y; zo = z;
            if (age++ >= lifetime) remove();
        }

        @Override public void render(VertexConsumer buffer, Camera camera, float partialTick) {
            if (ShaderPacks.shadowPass()) return;
            float t = Mth.clamp((age + partialTick) / lifetime, 0.0F, 1.0F);
            float env = Mth.sin(t * Mth.PI) * strength;
            if (env <= 0.01F) return;
            Vec3 eye = camera.getPosition();
            drawRibbon(buffer, eye, width * 2.4F, 0.52F, 0.62F, 1.00F, 0.42F * env);
            drawRibbon(buffer, eye, width, 0.92F, 0.97F, 1.00F, 0.95F * env);
        }

        private void drawRibbon(VertexConsumer buffer, Vec3 eye, float halfWidth, float r, float g, float b, float a) {
            // Under particle shaderpacks (alpha-test < 0.1), premultiply RGB by alpha and pass alpha=1 so soft additive glow never clips.
            float outR = shadedMode ? r * a : r;
            float outG = shadedMode ? g * a : g;
            float outB = shadedMode ? b * a : b;
            float outA = shadedMode ? 1.0F : a;
            for (int i = 0; i + 1 < JOINTS; i++) {
                Vec3 p0 = points[i].subtract(eye);
                Vec3 p1 = points[i + 1].subtract(eye);
                Vec3 seg = p1.subtract(p0);
                Vec3 mid = p0.add(p1).scale(0.5);
                Vec3 side = seg.cross(mid);
                if (side.lengthSqr() < 1.0E-8) continue;
                side = side.normalize().scale(halfWidth);
                Vec3 a0 = p0.subtract(side), b0 = p0.add(side);
                Vec3 a1 = p1.subtract(side), b1 = p1.add(side);
                // Emit both windings so camera orientation never culls a thin filament.
                quad(buffer, a0, b0, b1, a1, outR, outG, outB, outA);
                quad(buffer, a1, b1, b0, a0, outR, outG, outB, outA);
            }
        }

        private void quad(VertexConsumer buffer, Vec3 v0, Vec3 v1, Vec3 v2, Vec3 v3, float r, float g, float b, float a) {
            if (shadedMode) {
                buffer.addVertex((float) v0.x, (float) v0.y, (float) v0.z).setUv(0.5F, 0.5F).setColor(r, g, b, a).setLight(LightTexture.FULL_BRIGHT);
                buffer.addVertex((float) v1.x, (float) v1.y, (float) v1.z).setUv(0.5F, 0.5F).setColor(r, g, b, a).setLight(LightTexture.FULL_BRIGHT);
                buffer.addVertex((float) v2.x, (float) v2.y, (float) v2.z).setUv(0.5F, 0.5F).setColor(r, g, b, a).setLight(LightTexture.FULL_BRIGHT);
                buffer.addVertex((float) v3.x, (float) v3.y, (float) v3.z).setUv(0.5F, 0.5F).setColor(r, g, b, a).setLight(LightTexture.FULL_BRIGHT);
            } else {
                buffer.addVertex((float) v0.x, (float) v0.y, (float) v0.z).setColor(r, g, b, a);
                buffer.addVertex((float) v1.x, (float) v1.y, (float) v1.z).setColor(r, g, b, a);
                buffer.addVertex((float) v2.x, (float) v2.y, (float) v2.z).setColor(r, g, b, a);
                buffer.addVertex((float) v3.x, (float) v3.y, (float) v3.z).setColor(r, g, b, a);
            }
        }

        private static Vec3 randomUnit(RandomSource random) {
            double z = random.nextDouble() * 2.0 - 1.0;
            double theta = random.nextDouble() * Mth.TWO_PI;
            double r = Math.sqrt(Math.max(0.0, 1.0 - z * z));
            return new Vec3(Math.cos(theta) * r, z, Math.sin(theta) * r);
        }
    }

    private CumulonimbusFocus() {}
}
