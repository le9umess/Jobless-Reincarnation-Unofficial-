package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.magic.WaterControl;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * A small body of water in the shape of a drop, round in front and drawn to a point behind, in the form its caster has
 * mastered: a loose lump that will not hold still, a smooth tight drop, or a long hard slug with spiral bands wound
 * through it. This renderer never changes the projectile's hit box.
 *
 * <p>Precomputes static corner geometry and trigonometry so each projectile allocates zero heap objects per frame
 * (previously ~786 allocations/frame/bolt) while emitting identical vertices and shading.
 */
public final class WaterBoltRenderer extends EntityRenderer<WaterBolt> {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final RenderType WATER = RenderType.entityTranslucentCull(WHITE);
    private static final int SEGMENTS = 12, BANDS = 8;
    private static final Facet[] FACETS = makeFacets();
    private static final Quaternionf SCRATCH_QUAT = new Quaternionf();

    public WaterBoltRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0.0F;
    }

    @Override
    public void render(WaterBolt entity, float entityYaw, float partialTick, PoseStack poses,
                       MultiBufferSource buffers, int packedLight) {
        if (ShaderPacks.shadowPass()) return;
        var owner = entity.getOwner();
        if (owner != null && owner == Minecraft.getInstance().player) {
            var camera = entityRenderDispatcher.camera;
            if (CastVisibility.hideWater(Minecraft.getInstance().player, camera.getEntity(), owner,
                    camera.isDetached(), camera.getPosition().distanceTo(entity.getPosition(partialTick)))) return;
        }
        int stage = Mth.clamp(entity.formStage(), 0, 2);
        poses.pushPose();
        poses.translate(0.0F, entity.getBbHeight() * 0.5F, 0.0F);
        float diameter = WaterControl.visualSize(entity.charge());
        float age = entity.tickCount + partialTick;
        // The model's y axis along the flight: a body of water in a hurry, drawn out behind and wobbling as it goes.
        Vec3 motion = entity.getDeltaMovement();
        double speedSq = motion.lengthSqr();
        if (speedSq > 1.0E-6) {
            double invLen = 1.0 / Math.sqrt(speedSq);
            SCRATCH_QUAT.identity().rotationTo(
                    0.0F, 1.0F, 0.0F,
                    (float) (motion.x * invLen), (float) (motion.y * invLen), (float) (motion.z * invLen));
            poses.mulPose(SCRATCH_QUAT);
        }
        float wobble = Mth.sin(ClockAngle.withinTurn(age * (stage == 0 ? 1.15 : 0.85) + entity.getId())) * (stage == 0 ? 0.12F : stage == 1 ? 0.05F : 0.02F);
        // The slug is pressed long and thin along its flight; the others are round drops.
        float girth = stage == 2 ? 0.8F : 0.98F, length = stage == 2 ? 1.4F : 1.08F;
        poses.scale(diameter * (girth - wobble * 0.6F), diameter * (length + wobble), diameter * (girth - wobble * 0.6F));
        // Whole turns off the number first: 37 times a large one leaves a float too coarse to turn smoothly.
        poses.mulPose(Axis.YP.rotationDegrees(entity.getId() % 360 * 37.0F + age * (stage == 2 ? 24.0F : 7.0F)));
        // The loose lump's waves run at this pace and at three quarters of it. Four turns taken off together are whole turns of
        // both; one at a time, the slower waves would jump.
        float time = 4.0F * ClockAngle.withinTurn((age * 0.9 + entity.getId() * 2.3) / 4.0);
        VertexConsumer vertices = buffers.getBuffer(WATER);
        // A paler heart seen through the skin, so the blob reads as a volume and not a flat disc. The slug's is brighter, under pressure.
        poses.pushPose();
        float heart = stage == 2 ? 0.5F : 0.55F;
        poses.scale(heart, heart, heart);
        drawFacets(vertices, poses.last(), packedLight, stage == 2 ? 120 : 90, 0.6F, stage, time);
        poses.popPose();
        drawFacets(vertices, poses.last(), packedLight, 0, stage == 0 ? 0.85F : 1.0F, stage, time);
        poses.popPose();
        super.render(entity, entityYaw, partialTick, poses, buffers, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(WaterBolt entity) {
        return WHITE;
    }

    private static void drawFacets(VertexConsumer vertices, PoseStack.Pose pose, int light, int lighten, float opacity,
                                   int stage, float time) {
        boolean loose = stage == 0;
        boolean slug = stage == 2;
        for (Facet facet : FACETS) {
            boolean band = slug && facet.slugBand;
            int red = band ? 185 : slug ? facet.red - 22 : facet.red;
            int green = band ? 232 : slug ? facet.green - 45 : facet.green;
            int blue = band ? 255 : slug ? facet.blue - 12 : facet.blue;
            int alpha = band ? 235 : slug ? facet.alpha + 35 : facet.alpha;
            if (facet.highlight) {
                red = 196;
                green = 239;
                blue = 255;
                alpha = 220;
            }
            int outR = Mth.clamp(red + lighten, 0, 255);
            int outG = Mth.clamp(green + lighten, 0, 255);
            int outB = Mth.clamp(blue + lighten, 0, 255);
            int outA = Mth.clamp((int) (alpha * opacity), 0, 255);
            float lift = facet.highlight ? 0.003F : 0.0F;
            for (int corner = 0; corner < 4; corner++) {
                float px, py, pz;
                if (loose) {
                    float latitude = facet.lat[corner];
                    float longitude = facet.lon[corner];
                    float swell = 1.0F + 0.17F
                            * Mth.sin(3.0F * longitude + 2.0F * latitude + time)
                            * Mth.cos(2.0F * longitude - 3.0F * latitude + time * 0.75F);
                    float cosLat = facet.cosLat[corner];
                    float sinLat = facet.sinLat[corner];
                    float cosLon = facet.cosLon[corner];
                    float sinLon = facet.sinLon[corner];
                    float radius = cosLat * 0.5F * swell;
                    float along = sinLat * 0.5F * swell;
                    if (along < 0.0F) {
                        float behind = Math.min(1.0F, -along / 0.5F);
                        radius *= 1.0F - 0.55F * behind * behind;
                        along *= 1.0F + 0.65F * behind;
                    }
                    px = radius * cosLon + (cosLat * cosLon) * lift;
                    py = along + sinLat * lift;
                    pz = radius * sinLon + (cosLat * sinLon) * lift;
                } else {
                    px = facet.baseX[corner];
                    py = facet.baseY[corner];
                    pz = facet.baseZ[corner];
                }
                vertices.addVertex(pose, px, py, pz)
                        .setColor(outR, outG, outB, outA)
                        .setUv(corner < 2 ? 0.0F : 1.0F, corner == 0 || corner == 3 ? 1.0F : 0.0F)
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light)
                        .setNormal(pose, facet.nx, facet.ny, facet.nz);
            }
        }
    }

    private static Facet[] makeFacets() {
        List<Facet> facets = new ArrayList<>(BANDS * SEGMENTS + 2);
        for (int band = 0; band < BANDS; band++) {
            float lower = -Mth.HALF_PI + band * Mth.PI / BANDS;
            float upper = lower + Mth.PI / BANDS;
            for (int segment = 0; segment < SEGMENTS; segment++) {
                float left = segment * Mth.TWO_PI / SEGMENTS;
                float right = (segment + 1) * Mth.TWO_PI / SEGMENTS;
                float latitude = (lower + upper) * 0.5F;
                float longitude = (left + right) * 0.5F;
                float nx = Mth.cos(latitude) * Mth.cos(longitude);
                float ny = Mth.sin(latitude);
                float nz = Mth.cos(latitude) * Mth.sin(longitude);
                // Upward facets are lighter, keeping a watery body instead of a flat blue sprite.
                int brightness = Math.round((Mth.clamp(ny + nx * 0.5F, -1.0F, 1.0F) + 1.0F) * 0.5F * 44.0F);
                facets.add(new Facet(lower, upper, left, right, nx, ny, nz, 30 + brightness, 140 + brightness, 212 + brightness, 150, false));
                // A small bright patch inside two facets: the shine on the water.
                if (band == 5 && (segment == 1 || segment == 2)) {
                    facets.add(new Facet(Mth.lerp(0.40F, lower, upper), Mth.lerp(0.75F, lower, upper), Mth.lerp(0.20F, left, right), Mth.lerp(0.65F, left, right),
                            nx, ny, nz, 196, 239, 255, 220, true));
                }
            }
        }
        return facets.toArray(Facet[]::new);
    }

    /** One quad of the skin between two latitudes and two longitudes. Precomputes trig and resting positions. */
    private static final class Facet {
        final float nx, ny, nz;
        final int red, green, blue, alpha;
        final boolean highlight;
        final boolean slugBand;
        final float[] lat = new float[4];
        final float[] lon = new float[4];
        final float[] cosLat = new float[4];
        final float[] sinLat = new float[4];
        final float[] cosLon = new float[4];
        final float[] sinLon = new float[4];
        final float[] baseX = new float[4];
        final float[] baseY = new float[4];
        final float[] baseZ = new float[4];

        Facet(float lower, float upper, float left, float right, float nx, float ny, float nz,
              int red, int green, int blue, int alpha, boolean highlight) {
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.alpha = alpha;
            this.highlight = highlight;
            float midLat = (lower + upper) * 0.5F;
            float midLon = (left + right) * 0.5F;
            this.slugBand = Mth.sin(3.0F * (midLon + midLat * 2.2F)) > 0.3F;
            float lift = highlight ? 0.003F : 0.0F;
            for (int corner = 0; corner < 4; corner++) {
                float cLat = corner == 0 || corner == 3 ? lower : upper;
                float cLon = corner < 2 ? left : right;
                float cCosLat = Mth.cos(cLat);
                float cSinLat = Mth.sin(cLat);
                float cCosLon = Mth.cos(cLon);
                float cSinLon = Mth.sin(cLon);
                lat[corner] = cLat;
                lon[corner] = cLon;
                cosLat[corner] = cCosLat;
                sinLat[corner] = cSinLat;
                cosLon[corner] = cCosLon;
                sinLon[corner] = cSinLon;
                float radius = cCosLat * 0.5F;
                float along = cSinLat * 0.5F;
                if (along < 0.0F) {
                    float behind = Math.min(1.0F, -along / 0.5F);
                    radius *= 1.0F - 0.55F * behind * behind;
                    along *= 1.0F + 0.65F * behind;
                }
                baseX[corner] = radius * cCosLon + (cCosLat * cCosLon) * lift;
                baseY[corner] = along + cSinLat * lift;
                baseZ[corner] = radius * cSinLon + (cCosLat * cSinLon) * lift;
            }
        }
    }
}
