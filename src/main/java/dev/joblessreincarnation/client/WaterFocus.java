package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.magic.SpellSpriteOptions;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The water bolt's chant at the staff tip, in the caster's form: drops wind in and a ball of water grows there, then
 * swells while the caster keeps shaping it. The novice's will not hold together and spills; the practised one is a
 * smooth ball; the adept's is pressed tight and spun, bands of light turning in it. Looks only.
 *
 * <p>Shader and FPS hygiene: skips Iris shadow passes via {@link ShaderPacks#shadowPass()}, precomputes sphere latitude
 * and segment tables, shares adjacent grid vertices across quads, hoists camera-direction normalization outside the
 * loop, and eliminates per-vertex {@link Vec3} allocations while preserving novice ripples, shading, seam, and UVs.
 */
final class WaterFocus {
    private static final int ARMS = 3;

    /**
     * {@code dx, dy, dz} are the staff's direction times the shaping: up to 1 while the chant runs, then 1 plus the charge
     * while it is held. Returns the particle for the engine to keep.
     */
    static @Nullable Particle gather(ClientLevel level, int caster, double x, double y, double z, double dx, double dy, double dz, int stage) {
        var focus = SpellFocusEvents.water(level, caster);
        if (focus.released()) return null;
        Vec3 motion = new Vec3(dx, dy, dz);
        float shaping = Mth.clamp((float) motion.length(), 0.0F, 2.0F);
        Vec3 axis = shaping > 1.0E-4F ? motion.scale(1.0F / shaping) : new Vec3(0, 0, 1);
        float chant = Math.min(1.0F, shaping), charge = Math.max(0.0F, shaping - 1.0F);
        Vec3 centre = StaffTipView.focus(new Vec3(x, y, z), caster);
        float smooth = chant * chant * (3 - 2 * chant);
        // The caster's camera is about a block from the staff tip: everything here would look three times as big and fill the view.
        float near = Mth.clamp((float) Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(centre) / 2.2F, 0.45F, 1.0F);
        RandomSource random = level.random;
        if (chant < 1.0F && Minecraft.getInstance().options.particles().get() != ParticleStatus.MINIMAL) {
            float phase = ClockAngle.ofWorld(level, 0.0F, stage == 2 ? 1.1 : 0.7);
            for (int arm = 0; arm < ARMS; arm++) {
                float angle = phase + arm * Mth.TWO_PI / ARMS;
                float radius = (0.48F - 0.12F * smooth + random.nextFloat() * (stage == 0 ? 0.12F : 0.05F)) * near;
                SpellSpriteParticle.spiral(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_DROP, (0.035F + random.nextFloat() * 0.03F) * near, 8 + random.nextInt(3)),
                        centre, axis, radius, 0.14F + random.nextFloat() * 0.12F, angle, stage == 2 ? 8.4F : 6.0F);
            }
        }
        // The novice cannot keep it all: drops slip off and fall.
        if (Minecraft.getInstance().options.particles().get() != ParticleStatus.MINIMAL && stage == 0 && smooth > 0.3F && random.nextInt(2) == 0) {
            Minecraft.getInstance().particleEngine.createParticle(new SpellSpriteOptions(SpellSpriteOptions.DROPLET, (0.05F + random.nextFloat() * 0.04F) * near, 10 + random.nextInt(6)),
                    centre.x + (random.nextDouble() - 0.5) * 0.12 * near, centre.y - 0.04 * near, centre.z + (random.nextDouble() - 0.5) * 0.12 * near,
                    (random.nextDouble() - 0.5) * 0.03, 0.01, (random.nextDouble() - 0.5) * 0.03);
        }
        float size = (0.025F + 0.06F * smooth + 0.05F * charge) * Mth.sqrt(near);
        return new Core(level, focus, centre.x, centre.y, centre.z, axis, size, stage);
    }

    /** The ball itself: a faceted sphere of water from the block atlas, tinted like a clear river. */
    private static final class Core extends Particle {
        private static final ResourceLocation WATER = ResourceLocation.withDefaultNamespace("block/water_still");
        private static final int SEGMENTS = 10, BANDS = 6;
        private static final int RING_COUNT = BANDS + 1;
        private static final int COL_COUNT = SEGMENTS + 1;
        private static final int GRID_COUNT = RING_COUNT * COL_COUNT;

        // Static precomputed latitude, longitude, UV fractions, and adept rifling bands.
        private static final float[] LAT = new float[RING_COUNT];
        private static final float[] SIN_LAT = new float[RING_COUNT];
        private static final float[] COS_LAT = new float[RING_COUNT];
        private static final float[] V_FRAC = new float[RING_COUNT];
        private static final float[] LON_OFFSET = new float[COL_COUNT];
        private static final float[] U_FRAC = new float[COL_COUNT];
        private static final float[] FACE_SIN_LAT = new float[BANDS];
        private static final float[] FACE_COS_LAT = new float[BANDS];
        private static final float[] FACE_MID_LON = new float[SEGMENTS];
        private static final boolean[] ADEPT_BRIGHT = new boolean[BANDS * SEGMENTS];

        static {
            for (int b = 0; b < RING_COUNT; b++) {
                float lat = -Mth.HALF_PI + b * Mth.PI / BANDS;
                LAT[b] = lat;
                SIN_LAT[b] = Mth.sin(lat);
                COS_LAT[b] = Mth.cos(lat);
                V_FRAC[b] = b / (float) BANDS;
            }
            for (int s = 0; s < COL_COUNT; s++) {
                LON_OFFSET[s] = s * Mth.TWO_PI / SEGMENTS;
                U_FRAC[s] = s / (float) SEGMENTS;
            }
            for (int b = 0; b < BANDS; b++) {
                float midLat = (LAT[b] + LAT[b + 1]) * 0.5F;
                FACE_SIN_LAT[b] = Mth.sin(midLat);
                FACE_COS_LAT[b] = Mth.cos(midLat);
                for (int s = 0; s < SEGMENTS; s++) {
                    float midLon = (LON_OFFSET[s] + LON_OFFSET[s + 1]) * 0.5F;
                    if (b == 0) FACE_MID_LON[s] = midLon;
                    ADEPT_BRIGHT[b * SEGMENTS + s] = Mth.sin(3.0F * (midLon + midLat * 2.2F)) > 0.6F;
                }
            }
        }

        // Render-thread reusable scratch arrays (zero per-frame allocations).
        private static final float[] SCRATCH_U = new float[COL_COUNT];
        private static final float[] SCRATCH_V = new float[RING_COUNT];
        private static final float[] SCRATCH_COS_LON = new float[COL_COUNT];
        private static final float[] SCRATCH_SIN_LON = new float[COL_COUNT];
        private static final float[] SCRATCH_MID_COS = new float[SEGMENTS];
        private static final float[] SCRATCH_MID_SIN = new float[SEGMENTS];
        private static final float[] SCRATCH_X = new float[GRID_COUNT];
        private static final float[] SCRATCH_Y = new float[GRID_COUNT];
        private static final float[] SCRATCH_Z = new float[GRID_COUNT];

        private final double axisX, axisY, axisZ;
        private final double sideX, sideY, sideZ;
        private final double upX, upY, upZ;
        private final float size;
        private final int stage;
        private final CastVisibility.Focus focus;

        Core(ClientLevel level, CastVisibility.Focus focus, double x, double y, double z, Vec3 axis, float size, int stage) {
            super(level, x, y, z);
            this.focus = focus;
            lifetime = 2;
            hasPhysics = false;
            axisX = axis.x;
            axisY = axis.y;
            axisZ = axis.z;
            Vec3 across = axis.cross(new Vec3(0, 1, 0));
            Vec3 side = across.lengthSqr() > 1.0E-4 ? across.normalize() : new Vec3(1, 0, 0);
            Vec3 up = axis.cross(side).normalize();
            sideX = side.x;
            sideY = side.y;
            sideZ = side.z;
            upX = up.x;
            upY = up.y;
            upZ = up.z;
            this.size = size;
            this.stage = stage;
        }

        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.TERRAIN_SHEET; }
        @Override public void tick() {
            xo = x; yo = y; zo = z;
            if (focus.released() || age++ >= lifetime) remove();
        }

        @Override public void render(VertexConsumer buffer, Camera camera, float partialTick) {
            if (focus.released() || ShaderPacks.shadowPass() || size <= 0.002F) return;
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WATER);
            Vec3 eye = camera.getPosition();
            double cx = x - eye.x;
            double cy = y - eye.y;
            double cz = z - eye.z;
            double dist = Math.sqrt(cx * cx + cy * cy + cz * cz);
            double invDist = dist < 1.0E-4 ? 0.0 : 1.0 / dist;
            double viewDirX = cx * invDist;
            double viewDirY = cy * invDist;
            double viewDirZ = cz * invDist;

            float spin = ClockAngle.ofWorld(level, partialTick, stage == 2 ? 0.9 : 0.25);
            int light = getLightColor(partialTick);
            // The adept's is pressed long along the staff's line; the others are round.
            float along = stage == 2 ? 1.25F : 1.0F;
            float girth = stage == 2 ? 0.88F : 1.0F;
            boolean novice = stage == 0;
            boolean adept = stage == 2;
            float rippleA = ClockAngle.ofWorld(level, partialTick, 0.8);
            float rippleB = ClockAngle.ofWorld(level, partialTick, 0.6);

            for (int b = 0; b < RING_COUNT; b++) {
                SCRATCH_V[b] = sprite.getV(V_FRAC[b]);
            }
            for (int s = 0; s < COL_COUNT; s++) {
                float lon = spin + LON_OFFSET[s];
                SCRATCH_U[s] = sprite.getU(U_FRAC[s]);
                SCRATCH_COS_LON[s] = Mth.cos(lon);
                SCRATCH_SIN_LON[s] = Mth.sin(lon);
            }
            for (int s = 0; s < SEGMENTS; s++) {
                float midLon = spin + FACE_MID_LON[s];
                SCRATCH_MID_COS[s] = Mth.cos(midLon);
                SCRATCH_MID_SIN[s] = Mth.sin(midLon);
            }

            // Compute shared (BANDS+1) x (SEGMENTS+1) vertex positions once (77 vs 240 evaluations).
            for (int b = 0; b < RING_COUNT; b++) {
                float lat = LAT[b];
                float sinLat = SIN_LAT[b];
                float cosLat = COS_LAT[b];
                int rowBase = b * COL_COUNT;
                if (novice) {
                    float twoLat = 2.0F * lat + rippleA;
                    float negThreeLat = -3.0F * lat + rippleB;
                    for (int s = 0; s < COL_COUNT; s++) {
                        float lon = spin + LON_OFFSET[s];
                        float swell = 1.0F + 0.2F * Mth.sin(3.0F * lon + twoLat) * Mth.cos(2.0F * lon + negThreeLat);
                        float radius = size * swell;
                        float onAxis = sinLat * radius * along;
                        float across = cosLat * radius * girth;
                        float onSide = SCRATCH_COS_LON[s] * across;
                        float onUp = SCRATCH_SIN_LON[s] * across;
                        int idx = rowBase + s;
                        SCRATCH_X[idx] = (float) (cx + axisX * onAxis + sideX * onSide + upX * onUp);
                        SCRATCH_Y[idx] = (float) (cy + axisY * onAxis + sideY * onSide + upY * onUp);
                        SCRATCH_Z[idx] = (float) (cz + axisZ * onAxis + sideZ * onSide + upZ * onUp);
                    }
                } else {
                    float onAxis = sinLat * size * along;
                    float across = cosLat * size * girth;
                    double baseX = cx + axisX * onAxis;
                    double baseY = cy + axisY * onAxis;
                    double baseZ = cz + axisZ * onAxis;
                    for (int s = 0; s < COL_COUNT; s++) {
                        float onSide = SCRATCH_COS_LON[s] * across;
                        float onUp = SCRATCH_SIN_LON[s] * across;
                        int idx = rowBase + s;
                        SCRATCH_X[idx] = (float) (baseX + sideX * onSide + upX * onUp);
                        SCRATCH_Y[idx] = (float) (baseY + sideY * onSide + upY * onUp);
                        SCRATCH_Z[idx] = (float) (baseZ + sideZ * onSide + upZ * onUp);
                    }
                }
            }

            float deep = adept ? 0.72F : 1.0F;
            float baseAlpha = novice ? 0.68F : stage == 1 ? 0.8F : 0.86F;

            for (int band = 0; band < BANDS; band++) {
                int row0 = band * COL_COUNT;
                int row1 = row0 + COL_COUNT;
                float v0 = SCRATCH_V[band];
                float v1 = SCRATCH_V[band + 1];
                float sinMid = FACE_SIN_LAT[band];
                float cosMid = FACE_COS_LAT[band];
                double normAxisX = axisX * sinMid;
                double normAxisY = axisY * sinMid;
                double normAxisZ = axisZ * sinMid;
                int faceRow = band * SEGMENTS;

                for (int segment = 0; segment < SEGMENTS; segment++) {
                    double cosLon = cosMid * SCRATCH_MID_COS[segment];
                    double sinLon = cosMid * SCRATCH_MID_SIN[segment];
                    double nx = normAxisX + sideX * cosLon + upX * sinLon;
                    double ny = normAxisY + sideY * cosLon + upY * sinLon;
                    double nz = normAxisZ + sideZ * cosLon + upZ * sinLon;

                    // Lighter toward the sky, with a shine where the skin faces both the sky and the viewer. The adept's ball is
                    // deeper blue under pressure, its light in narrow bands wound around it like rifling, as on the slug it becomes.
                    float shade = 0.7F + 0.3F * Math.max(0.0F, (float) ny);
                    boolean bright = adept
                            ? ADEPT_BRIGHT[faceRow + segment]
                            : (ny > 0.55 && -(nx * viewDirX + ny * viewDirY + nz * viewDirZ) > 0.35);
                    float u0 = SCRATCH_U[segment];
                    float u1 = SCRATCH_U[segment + 1];
                    float r = bright ? 0.78F : 0.32F * shade * deep;
                    float g = bright ? 0.94F : 0.58F * shade * deep;
                    float bl = bright ? 1.0F : 1.0F * shade;
                    float alpha = bright ? 0.92F : baseAlpha;

                    int ia = row0 + segment;
                    int id = ia + 1;
                    int ib = row1 + segment;
                    int ic = ib + 1;
                    // Counter-clockwise seen from outside: (side, up, axis) turns the other way from the bolt's own mesh.
                    buffer.addVertex(SCRATCH_X[ia], SCRATCH_Y[ia], SCRATCH_Z[ia]).setUv(u0, v0).setColor(r, g, bl, alpha).setLight(light);
                    buffer.addVertex(SCRATCH_X[id], SCRATCH_Y[id], SCRATCH_Z[id]).setUv(u1, v0).setColor(r, g, bl, alpha).setLight(light);
                    buffer.addVertex(SCRATCH_X[ic], SCRATCH_Y[ic], SCRATCH_Z[ic]).setUv(u1, v1).setColor(r, g, bl, alpha).setLight(light);
                    buffer.addVertex(SCRATCH_X[ib], SCRATCH_Y[ib], SCRATCH_Z[ib]).setUv(u0, v1).setColor(r, g, bl, alpha).setLight(light);
                }
            }
        }
    }

    private WaterFocus() {}
}
