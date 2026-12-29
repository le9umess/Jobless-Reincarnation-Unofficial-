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
 * The stone cannon's chant at the staff tip: chips and dust wind in along a narrowing spiral, and a small stone grows and
 * spins at the centre, in the caster's form: a lumpy rock shedding grit, a tight cone with its point forward, or a twisted
 * drill point turning fast. Looks only. The shot is a separate entity.
 *
 * <p>Shader and FPS hygiene: skips Iris shadow passes via {@link ShaderPacks#shadowPass()}, hoists lump/ring constants
 * to static tables, and reuses render-thread primitive ring buffers with scalar face shading so each render allocates
 * zero heap objects while emitting identical geometry and lighting.
 */
final class StoneFocus {
    private static final int ARMS = 3;

    /** {@code dx, dy, dz} are the staff's direction times the chant's progress. Returns the particle for the engine to keep. */
    static @Nullable Particle gather(ClientLevel level, int caster, double x, double y, double z, double dx, double dy, double dz, int stage) {
        var focus = SpellFocusEvents.stone(level, caster);
        if (focus.released()) return null;
        Vec3 motion = new Vec3(dx, dy, dz);
        float progress = Mth.clamp((float) motion.length(), 0.0F, 1.0F);
        Vec3 axis = progress > 1.0E-4F ? motion.scale(1.0F / progress) : new Vec3(0, 0, 1);
        Vec3 centre = StaffTipView.focus(new Vec3(x, y, z), caster);
        x = centre.x;
        y = centre.y;
        z = centre.z;
        float smooth = progress * progress * (3 - 2 * progress);
        // The caster's camera is about a block from the staff tip: everything here would look three times as big and fill the view.
        float near = Mth.clamp((float) Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(centre) / 2.2F, 0.45F, 1.0F);
        RandomSource random = level.random;
        if (Minecraft.getInstance().options.particles().get() != ParticleStatus.MINIMAL) {
            float phase = ClockAngle.ofWorld(level, 0.0F, 0.7);
            for (int arm = 0; arm < ARMS; arm++) {
                float angle = phase + arm * Mth.TWO_PI / ARMS;
                float radius = (0.5F - 0.14F * smooth + random.nextFloat() * 0.06F) * near;
                float behind = 0.16F + random.nextFloat() * 0.14F;
                SpellSpriteParticle.spiral(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_CHIP, (0.028F + random.nextFloat() * 0.03F) * near, 8 + random.nextInt(3)),
                        centre, axis, radius, behind, angle, stage == 2 ? 9.6F : 7.2F);
                if (random.nextInt(3) == 0) {
                    SpellSpriteParticle.spiral(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_DUST, (0.09F + random.nextFloat() * 0.07F) * near, 9 + random.nextInt(3)),
                            centre, axis, radius + 0.08F * near, behind + 0.06F, angle + 0.5F, 6.4F);
                }
            }
        }
        // The novice's rock will not hold together: grit drops off it.
        if (Minecraft.getInstance().options.particles().get() != ParticleStatus.MINIMAL && stage == 0 && smooth > 0.25F && random.nextInt(3) == 0) {
            Minecraft.getInstance().particleEngine.createParticle(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_CHIP, (0.018F + random.nextFloat() * 0.016F) * near, 10 + random.nextInt(4)),
                    x + (random.nextDouble() - 0.5) * 0.1 * near, y - 0.03 * near, z + (random.nextDouble() - 0.5) * 0.1 * near, 0, -0.01, 0);
        }
        if (Minecraft.getInstance().options.particles().get() != ParticleStatus.MINIMAL && progress > 0.45F) {
            Minecraft.getInstance().particleEngine.createParticle(new SpellSpriteOptions(SpellSpriteOptions.FOCUS_PALE, (0.12F + 0.2F * smooth) * near, 3), x, y, z, 0, 0, 0);
        }
        return new Core(level, focus, x, y, z, axis, smooth * Mth.sqrt(near), stage);
    }

    /** The stone itself: six rough sides around the staff's line, pointed in front and blunt behind, drawn from the block atlas. */
    private static final class Core extends Particle {
        private static final ResourceLocation STONE = ResourceLocation.withDefaultNamespace("block/cobblestone");
        private static final int SIDES = 6;
        /** A rough outline, the same at every moment so the spin reads as the stone turning. The novice's is lumpier. */
        private static final float[] ROUGH = {1.0F, 0.84F, 1.1F, 0.9F, 1.06F, 0.82F};
        private static final float[] LUMPY = {1.18F, 0.72F, 1.22F, 0.8F, 1.12F, 0.7F};
        private static final float[] LUMP_ALONG = {-0.55F, 0.0F, 0.55F};
        private static final float[] LUMP_WIDTH = {0.8F, 1.0F, 0.78F};
        private static final float[] LUMP_TURN = {0.0F, 0.5F, 1.1F};
        private static final float[] RING_ANGLES = new float[SIDES];
        private static final float[] RING_U_FRAC = new float[SIDES + 1];

        static {
            for (int i = 0; i < SIDES; i++) {
                RING_ANGLES[i] = i * Mth.TWO_PI / SIDES;
                RING_U_FRAC[i] = i / (float) SIDES;
            }
            RING_U_FRAC[SIDES] = 1.0F;
        }

        // Render-thread reusable scratch rings (max 3 rings of 6 vertices; zero per-frame allocations).
        private static final double[][] RING_X = new double[3][SIDES];
        private static final double[][] RING_Y = new double[3][SIDES];
        private static final double[][] RING_Z = new double[3][SIDES];
        private static final float[] SCRATCH_U = new float[SIDES + 1];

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
            if (focus.released() || ShaderPacks.shadowPass()) return;
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(STONE);
            Vec3 eye = camera.getPosition();
            double cx = x - eye.x;
            double cy = y - eye.y;
            double cz = z - eye.z;
            float spin = ClockAngle.ofWorld(level, partialTick, stage == 0 ? 0.35 : stage == 1 ? 0.55 : 1.3);
            float radius = 0.03F + 0.085F * size;
            int light = getLightColor(partialTick);

            for (int i = 0; i <= SIDES; i++) {
                SCRATCH_U[i] = sprite.getU(RING_U_FRAC[i]);
            }

            if (stage == 0) {
                lump(buffer, sprite, cx, cy, cz, spin, radius * 1.1F, light);
                return;
            }

            float front = stage == 1 ? 0.05F + 0.25F * size : 0.06F + 0.34F * size;
            float back = 0.025F + 0.07F * size;
            double tipX = cx + axisX * front;
            double tipY = cy + axisY * front;
            double tipZ = cz + axisZ * front;
            double tailX = cx - axisX * back;
            double tailY = cy - axisY * back;
            double tailZ = cz - axisZ * back;

            fillRing(0, cx, cy, cz, spin, radius, ROUGH);
            float vRing = sprite.getV(0.5F);
            float vTip = sprite.getV(0.0F);
            float vTail = sprite.getV(1.0F);

            double[] rx0 = RING_X[0], ry0 = RING_Y[0], rz0 = RING_Z[0];
            for (int i = 0; i < SIDES; i++) {
                int next = (i + 1) % SIDES;
                float u0 = SCRATCH_U[i];
                float u1 = SCRATCH_U[i + 1];
                face(buffer, rx0[next], ry0[next], rz0[next], rx0[i], ry0[i], rz0[i], tailX, tailY, tailZ, u1, u0, vRing, vTail, 1.0F, light);
                if (stage != 2) {
                    face(buffer, rx0[i], ry0[i], rz0[i], rx0[next], ry0[next], rz0[next], tipX, tipY, tipZ, u0, u1, vRing, vTip, 1.0F, light);
                }
            }

            if (stage == 2) {
                // The drill point: a narrower ring part way forward, turned on from the first, so the sides twist; every other face
                // darker, so the twist reads as cut grooves.
                double waistScale = front * 0.42F;
                fillRing(1, cx + axisX * waistScale, cy + axisY * waistScale, cz + axisZ * waistScale, spin + 0.6F, radius * 0.6F, ROUGH);
                float vWaist = sprite.getV(0.25F);
                double[] rx1 = RING_X[1], ry1 = RING_Y[1], rz1 = RING_Z[1];
                for (int i = 0; i < SIDES; i++) {
                    int next = (i + 1) % SIDES;
                    float u0 = SCRATCH_U[i];
                    float u1 = SCRATCH_U[i + 1];
                    float groove = (i & 1) == 0 ? 1.0F : 0.62F;
                    face(buffer, rx0[i], ry0[i], rz0[i], rx0[next], ry0[next], rz0[next], rx1[next], ry1[next], rz1[next], u0, u1, vRing, vWaist, groove, light);
                    face(buffer, rx0[i], ry0[i], rz0[i], rx1[next], ry1[next], rz1[next], rx1[i], ry1[i], rz1[i], u0, u1, vRing, vWaist, groove, light);
                    face(buffer, rx1[i], ry1[i], rz1[i], rx1[next], ry1[next], rz1[next], tipX, tipY, tipZ, u0, u1, vWaist, vTip, groove, light);
                }
            }
        }

        /**
         * The novice's stone: no point at all, a lumpy ball. Three rings around the staff's line, the middle one widest and each
         * turned a little from the next, closed by a blunt cap at either end.
         */
        private void lump(VertexConsumer buffer, TextureAtlasSprite sprite, double cx, double cy, double cz, float spin, float radius, int light) {
            for (int k = 0; k < LUMP_ALONG.length; k++) {
                double offset = LUMP_ALONG[k] * radius;
                fillRing(k, cx + axisX * offset, cy + axisY * offset, cz + axisZ * offset, spin + LUMP_TURN[k], radius * LUMP_WIDTH[k], LUMPY);
            }
            double frontX = cx + axisX * (radius * 0.92F);
            double frontY = cy + axisY * (radius * 0.92F);
            double frontZ = cz + axisZ * (radius * 0.92F);
            double backX = cx - axisX * (radius * 0.95F);
            double backY = cy - axisY * (radius * 0.95F);
            double backZ = cz - axisZ * (radius * 0.95F);

            float v02 = sprite.getV(0.2F);
            float v05 = sprite.getV(0.5F);
            float v08 = sprite.getV(0.8F);
            float v00 = sprite.getV(0.0F);
            float v10 = sprite.getV(1.0F);

            double[] rx0 = RING_X[0], ry0 = RING_Y[0], rz0 = RING_Z[0];
            double[] rx1 = RING_X[1], ry1 = RING_Y[1], rz1 = RING_Z[1];
            double[] rx2 = RING_X[2], ry2 = RING_Y[2], rz2 = RING_Z[2];

            for (int i = 0; i < SIDES; i++) {
                int next = (i + 1) % SIDES;
                float u0 = SCRATCH_U[i];
                float u1 = SCRATCH_U[i + 1];
                face(buffer, rx0[i], ry0[i], rz0[i], rx0[next], ry0[next], rz0[next], rx1[next], ry1[next], rz1[next], u0, u1, v02, v05, 1.0F, light);
                face(buffer, rx0[i], ry0[i], rz0[i], rx1[next], ry1[next], rz1[next], rx1[i], ry1[i], rz1[i], u0, u1, v02, v05, 1.0F, light);
                face(buffer, rx1[i], ry1[i], rz1[i], rx1[next], ry1[next], rz1[next], rx2[next], ry2[next], rz2[next], u0, u1, v05, v08, 1.0F, light);
                face(buffer, rx1[i], ry1[i], rz1[i], rx2[next], ry2[next], rz2[next], rx2[i], ry2[i], rz2[i], u0, u1, v05, v08, 1.0F, light);
                face(buffer, rx2[i], ry2[i], rz2[i], rx2[next], ry2[next], rz2[next], frontX, frontY, frontZ, u0, u1, v08, v10, 1.0F, light);
                face(buffer, rx0[next], ry0[next], rz0[next], rx0[i], ry0[i], rz0[i], backX, backY, backZ, u1, u0, v02, v00, 1.0F, light);
            }
        }

        private void fillRing(int slot, double cx, double cy, double cz, float spin, float radius, float[] outline) {
            double[] rx = RING_X[slot];
            double[] ry = RING_Y[slot];
            double[] rz = RING_Z[slot];
            for (int i = 0; i < SIDES; i++) {
                float angle = spin + RING_ANGLES[i];
                float r = radius * outline[i];
                double cs = Mth.cos(angle) * r;
                double sn = Mth.sin(angle) * r;
                rx[i] = cx + sideX * cs + upX * sn;
                ry[i] = cy + sideY * cs + upY * sn;
                rz[i] = cz + sideZ * cs + upZ * sn;
            }
        }

        /** A triangle as a quad with one doubled corner, shaded by which way it faces, since the particle shader has no normals. */
        private static void face(
                VertexConsumer buffer,
                double ax, double ay, double az,
                double bx, double by, double bz,
                double px, double py, double pz,
                float ua, float ub, float vRing, float vApex, float dark, int light) {
            double e1x = bx - ax, e1y = by - ay, e1z = bz - az;
            double e2x = px - ax, e2y = py - ay, e2z = pz - az;
            double nx = e1y * e2z - e1z * e2y;
            double ny = e1z * e2x - e1x * e2z;
            double nz = e1x * e2y - e1y * e2x;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            float facing = length > 1.0E-6F ? (float) ((ny * 0.8 + nx * 0.35 + nz * 0.2) / length) : 0.0F;
            float shade = (0.68F + 0.32F * Math.max(0.0F, facing)) * dark;
            buffer.addVertex((float) ax, (float) ay, (float) az).setUv(ua, vRing).setColor(shade, shade, shade, 1.0F).setLight(light);
            buffer.addVertex((float) bx, (float) by, (float) bz).setUv(ub, vRing).setColor(shade, shade, shade, 1.0F).setLight(light);
            buffer.addVertex((float) px, (float) py, (float) pz).setUv(ub, vApex).setColor(shade, shade, shade, 1.0F).setLight(light);
            buffer.addVertex((float) px, (float) py, (float) pz).setUv(ua, vApex).setColor(shade, shade, shade, 1.0F).setLight(light);
        }
    }

    private StoneFocus() {}
}
