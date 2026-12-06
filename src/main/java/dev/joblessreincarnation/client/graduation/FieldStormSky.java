package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * One field storm's sky: the exam's cloud, rain, ground shadow and lightning at the storm's own size and height. It
 * keeps its own ground samples and rain sites, so several can show at once, and the storm's id turns its billows,
 * seeds its rain and places its lightning, the same on every client. Drawing only; when things happen comes from the
 * caller. It touches no world weather.
 */
public final class FieldStormSky {
    /** The cloud floor above the caster's feet. */
    public static final float BASE = 20;
    /** The crown against the exam's: a field cloud towers less for its width. */
    private static final float CROWN = .55f;
    private static final int CLOUD_LEAD = 6;
    private static final float FLASH_LASTS = 14;

    /**
     * One moment of the storm. formation runs 0 to 1 while the cloud gathers, spin is the mature mesh clock, clock
     * moves the rain textures, and clearing runs 0 to 1 while holes open and it fades. flickerAge is the age of a
     * quiet flash inside the cloud, or -1; flicker picks where.
     */
    public record Look(float formation, float spin, float opacity, float curtain, float rain, float clock,
            float tighten, float loosen, float clearing, float flickerAge, int flicker) {}

    /** A strike the server resolved: where it hit, in the world, how old it is in ticks, and its tick. */
    public record Strike(Vec3 point, float age, long tick) {}

    private final Vec3 centre;
    private final int radius;
    private final long seed;
    private final float width, pattern;
    private final StormRain rain;
    private final GraduationStormGround ground;
    private final float footprint;
    private ClientLevel sampled;

    public FieldStormSky(UUID id, Vec3 centre, int radius) {
        this.centre = centre;
        this.radius = radius;
        seed = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 17);
        // The exam's cloud rim lies a little beyond its 40-block rain; keep that for any radius.
        width = radius / 40f;
        pattern = (seed >>> 8 & 1023) * (Mth.TWO_PI / 1024);
        rain = new StormRain(radius, BASE, 0, seed);
        footprint = radius * 1.25f;
        ground = new GraduationStormGround(Mth.ceil(footprint) + 2, footprint, BASE);
        ground.clear();
    }

    /** Samples a little more of the ground, once a tick, while the area is loaded. */
    public void tick(ClientLevel level) {
        ground.sample(level, centre);
        rain.sample(level);
        sampled = level;
    }

    /** Whether the point is under the cloud's rain, below its floor. */
    public boolean covers(Vec3 point) {
        return rain.covers(point.x - centre.x, point.z - centre.z) && point.y < centre.y + BASE;
    }

    /** Draws this storm in its weather stage. full adds the ground shadow and rain streaks; calm quiets the flashes. */
    public void render(RenderLevelStageEvent event, Look look, List<Strike> strikes, boolean full, boolean calm) {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null || look.opacity() <= 0 && look.rain() <= 0 && strikes.isEmpty()) return;
        double reach = Math.max(radius * 1.5, 50 * width + 4);
        var bounds = new AABB(centre.x - reach, level.getMinBuildHeight(), centre.z - reach,
                centre.x + reach, centre.y + BASE + 30, centre.z + reach);
        if (!event.getFrustum().isVisible(bounds)) return;
        Vec3 eye = event.getCamera().getPosition();
        boolean fabulous = Minecraft.useShaderTransparency();
        var buffers = client.renderBuffers().bufferSource();
        var types = fabulous ? GraduationStormRenderer.StormTypes.FABULOUS_TYPES : GraduationStormRenderer.StormTypes.TYPES;
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(centre.x - eye.x, centre.y - eye.y, centre.z - eye.z);
            Function<GraduationStormRenderer.Layer, VertexConsumer> layers =
                    layer -> buffers.getBuffer(types[layer.ordinal()]);
            var left = event.getCamera().getLeftVector();
            draw(pose.last().pose(), layers, look, strikes, full && sampled == level, calm, eye,
                    client.options.particles().get(), left.x(), left.z());
            for (var type : types) buffers.endBatch(type);
        } finally {
            pose.popPose();
            // Restore the Fast/Fancy weather pass's incoming mask for the world border.
            if (!fabulous) RenderSystem.depthMask(false);
        }
    }

    private void draw(Matrix4f matrix, Function<GraduationStormRenderer.Layer, VertexConsumer> layers, Look look,
            List<Strike> strikes, boolean detailed, boolean calm, Vec3 eye, ParticleStatus particles, float leftX,
            float leftZ) {
        float holes = look.clearing() > 0 ? GraduationCloudDissolve.threshold(look.clearing()) : 0;
        if (detailed) {
            float front = Mth.lerp(smooth((look.formation() - .075f) / .83f), -(footprint + CLOUD_LEAD),
                    footprint + CLOUD_LEAD);
            // As holes open, daylight comes back to the ground before the last patches go.
            float opened = Mth.clamp((holes - .15f) / .45f, 0, 1);
            if (look.formation() > .075f)
                ground.shadowAt(matrix, layers.apply(GraduationStormRenderer.Layer.SHADOW), centre, front,
                        look.opacity() * (1 - .75f * opened));
        }
        boolean distant = centre.distanceToSqr(eye) > 48 * 48;
        // The exam's mesh is drawn about a floor of 24; the field cloud sits lower.
        Matrix4f lifted = new Matrix4f(matrix).translate(0, BASE - GraduationCloudShape.BASE_HEIGHT, 0);
        GraduationCloudShape.drawOnClock(lifted, layers.apply(GraduationStormRenderer.Layer.CLOUD), look.formation(),
                look.spin(), look.opacity(), distant,
                new GraduationCloudShape.Shape(width, CROWN, look.tighten(), look.loosen(), holes), pattern);
        double eyeHeight = eye.y - centre.y;
        boolean fromBelow = eyeHeight < BASE - 2;
        if (!calm && fromBelow) {
            if (look.flickerAge() >= 0 && look.flickerAge() < FLASH_LASTS)
                flash(matrix, layers, mix(seed, look.flicker()), look.flickerAge(), .55f * look.opacity(), null);
            for (Strike strike : strikes)
                if (strike.age() < FLASH_LASTS)
                    flash(matrix, layers, mix(seed, strike.tick()), strike.age(), look.opacity(),
                            strike.point().subtract(centre));
        }
        if (look.curtain() > 0)
            rain.curtain(matrix, layers.apply(GraduationStormRenderer.Layer.VEIL), detailed ? rain.level() : null,
                    centre, eye, look.clock(), look.curtain(), distant);
        if (detailed && look.rain() > 0)
            rain.streaks(matrix, layers.apply(GraduationStormRenderer.Layer.RAIN), centre, look.clock(), look.rain(), 1,
                    particles, leftX, leftZ, eye, distant);
        for (Strike strike : strikes) {
            if (strike.age() < 0 || strike.age() >= GraduationPlayback.FLASH_TICKS) continue;
            Vec3 hit = strike.point().subtract(centre);
            if (detailed && !calm)
                ground.strikeLight(matrix, layers.apply(GraduationStormRenderer.Layer.SHADOW), centre, hit, strike.age());
            GraduationStormRenderer.bolt(matrix, layers.apply(GraduationStormRenderer.Layer.BOLT),
                    above(hit, mix(seed, strike.tick())), hit, eye.subtract(centre), leftX, leftZ, strike.age(),
                    calm ? .5f : 1);
        }
    }

    /** Where a bolt leaves the cloud floor: roughly above its hit, drawn a little toward the middle. */
    private Vec3 above(Vec3 hit, long pick) {
        double x = hit.x * .75 + ((pick & 255) / 255.0 - .5) * 5, z = hit.z * .75 + ((pick >>> 8 & 255) / 255.0 - .5) * 5;
        double out = Math.hypot(x, z), limit = radius * .7;
        if (out > limit) {
            x *= limit / out;
            z *= limit / out;
        }
        return new Vec3(x, BASE - .2, z);
    }

    /** One patch of the cloud floor lighting from inside, over a strike's bolt or at a spot of its own. */
    private void flash(Matrix4f matrix, Function<GraduationStormRenderer.Layer, VertexConsumer> layers, long pick,
            float age, float strength, Vec3 hit) {
        float x, z;
        if (hit != null) {
            Vec3 top = above(hit, pick);
            x = (float) top.x;
            z = (float) top.z;
        } else {
            float angle = (pick & 1023) * (Mth.TWO_PI / 1024), out = radius * (.2f + (pick >>> 10 & 255) / 255f * .45f);
            x = Mth.cos(angle) * out;
            z = Mth.sin(angle) * out;
        }
        // The glow reaches about 1.9 times its half-width out; keep it inside the cloud, whose rim is past the rain.
        float half = 2.5f + width * 5, limit = radius * 1.08f - half * 1.9f, out = Mth.sqrt(x * x + z * z);
        if (out > limit) {
            x *= limit / out;
            z *= limit / out;
        }
        float envelope = Mth.sin(Mth.clamp(age / FLASH_LASTS, 0, 1) * Mth.PI);
        GraduationStormRenderer.cloudFlash(matrix, layers, x, BASE - 1.3f, z, half,
                (pick >>> 20 & 1023) * (Mth.TWO_PI / 1024), envelope * strength * .9f);
    }

    private static long mix(long a, long b) {
        long x = (a ^ b * 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
        return x ^ x >>> 31;
    }

    private static float smooth(float value) {
        float t = Mth.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
