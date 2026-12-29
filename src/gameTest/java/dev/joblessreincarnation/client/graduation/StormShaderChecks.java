package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.client.graduation.GraduationFieldRenderer.HotTypes;
import dev.joblessreincarnation.client.graduation.GraduationFieldRenderer.Marks;
import dev.joblessreincarnation.client.graduation.GraduationStormRenderer.Layer;
import dev.joblessreincarnation.client.graduation.GraduationStormRenderer.StormTypes;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.EffectGlow.Blend;
import dev.joblessreincarnation.client.shader.ShaderBaseChecks;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * What the storm and the hot ground are drawn with, with a shader pack and without, and which way the faces of the earthen dome
 * look. Like {@link ShaderBaseChecks} it runs by {@link #main} on a plain JVM and is not a game test.
 */
public final class StormShaderChecks {
    public static void main(String[] args) throws Exception {
        ShaderBaseChecks.startGameClasses();
        stormWithoutPack();
        stormInPacks();
        lights();
        hotGround();
        coverBoost();
        flashes();
        dome();
        ShaderBaseChecks.during(Profile.NONE);
        System.out.println("Storm shader checks passed");
    }

    /** The states these layers have always had in the game's own picture. */
    private static void stormWithoutPack() throws Exception {
        ShaderBaseChecks.during(Profile.NONE);
        require(StormTypes.current(false) == StormTypes.TYPES && StormTypes.current(true) == StormTypes.FABULOUS_TYPES, "The game's own types");
        for (boolean fabulous : new boolean[] {false, true}) {
            for (var layer : Layer.values()) {
                boolean plain = layer == Layer.SHADOW || layer == Layer.BEAM, depthCloud = fabulous && layer == Layer.CLOUD;
                boolean lit = layer == Layer.SCORCH || depthCloud;
                var type = StormTypes.current(fabulous)[layer.ordinal()];
                String what = layer + (fabulous ? " on Fabulous" : "");
                require(type.format() == (plain ? DefaultVertexFormat.POSITION_COLOR : DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP), what + ": format");
                require(type.mode() == VertexFormat.Mode.QUADS && type.sortOnUpload() == (layer == Layer.CLOUD), what + ": quads, and only the cloud is put in order");
                require(ShaderBaseChecks.states(type).containsAll(List.of(switch (layer) {
                            case FLASH, BOLT -> RenderStateShard.ADDITIVE_TRANSPARENCY;
                            case BEAM -> RenderStateShard.LIGHTNING_TRANSPARENCY;
                            default -> RenderStateShard.TRANSLUCENT_TRANSPARENCY;
                        }, plain ? RenderStateShard.POSITION_COLOR_SHADER : lit ? RenderStateShard.RENDERTYPE_TEXT_SHADER : RenderStateShard.RENDERTYPE_EYES_SHADER,
                        lit ? RenderStateShard.LIGHTMAP : RenderStateShard.NO_LIGHTMAP, depthCloud ? RenderStateShard.COLOR_DEPTH_WRITE : RenderStateShard.COLOR_WRITE,
                        RenderStateShard.NO_CULL, RenderStateShard.LEQUAL_DEPTH_TEST, RenderStateShard.PARTICLES_TARGET, RenderStateShard.DEFAULT_TEXTURING)), what + ": states");
            }
        }
    }

    private static void stormInPacks() {
        for (var profile : List.of(Profile.COMPLEMENTARY, Profile.OTHER)) {
            boolean complementary = profile == Profile.COMPLEMENTARY;
            ShaderBaseChecks.during(profile);
            require(StormTypes.current(false) == StormTypes.current(true), "Kept, and the same whatever the graphics setting");
            for (var layer : Layer.values()) {
                var vanilla = StormTypes.TYPES[layer.ordinal()];
                var type = StormTypes.current(false)[layer.ordinal()];
                String what = profile + " " + layer;
                if (complementary && layer == Layer.SCORCH) {
                    require(type == vanilla, what + ": a burn does not glow at night");
                    continue;
                }
                var blend = switch (layer) {
                    case FLASH, BOLT -> Blend.ADD;
                    case BEAM -> Blend.GLOW;
                    default -> Blend.COVER;
                };
                require(type != vanilla && type == EffectGlow.type(vanilla, layer.texture, true, blend, false, complementary ? layer.boost : 1), what);
                belowTheTurn(layer.boost, what);
            }
        }
    }

    /**
     * Packs other than Complementary light what they draw. For them the cloud, its curtain and the rain are written in the
     * open sky's light alone; everywhere else, and for all that shines, it is full brightness as it always was.
     */
    private static void lights() throws Exception {
        var pose = new Matrix4f();
        Vec3 centre = Vec3.ZERO, eye = new Vec3(9, 1.6, 9);
        var rain = new StormRain(40, GraduationCloudShape.BASE_HEIGHT, 0, 1);
        // In place of a level to sample: every streak falls beside the camera, all the way from the cloud.
        for (Object lane : (Object[]) field(rain, "columns").get(rain)) {
            field(lane, "siteX").setDouble(lane, eye.x);
            field(lane, "siteZ").setDouble(lane, eye.z);
            field(lane, "top").setDouble(lane, 20);
            field(lane, "visible").setBoolean(lane, true);
        }
        field(rain, "sampledLines").setInt(rain, StormRain.lines(ParticleStatus.ALL));
        var ground = new GraduationStormGround();
        for (var profile : Profile.values()) {
            ShaderBaseChecks.during(profile);
            int weather = profile == Profile.OTHER ? LightTexture.pack(0, 15) : LightTexture.FULL_BRIGHT;
            lit(profile + ": the cloud", weather, out -> GraduationCloudShape.draw(pose, out, centre, 300, 1, false));
            lit(profile + ": the curtain", weather, out -> rain.curtain(pose, out, null, centre, eye, 300, 1, false));
            lit(profile + ": the rain", weather, out -> rain.streaks(pose, out, centre, 10, 1, 1, ParticleStatus.ALL, 1, 0, eye, false));
            lit(profile + ": the shadow", LightTexture.FULL_BRIGHT, out -> ground.shadowAt(pose, out, centre, 38, 1));
            lit(profile + ": the strike on the ground", LightTexture.FULL_BRIGHT, out -> ground.strikeLight(pose, out, centre, Vec3.ZERO, 0));
            lit(profile + ": the flash", LightTexture.FULL_BRIGHT, out -> GraduationStormRenderer.cloudFlash(pose, layer -> out, 3, 20, 4, 5, .3F, 1));
            lit(profile + ": the bolt", LightTexture.FULL_BRIGHT, out -> GraduationStormRenderer.bolt(pose, out, new Vec3(0, 20, 0), new Vec3(1, 0, 2), eye, 1, 0, 0, 1));
        }
    }

    private static void lit(String what, int light, Consumer<VertexConsumer> draw) {
        var drawn = new ShaderBaseChecks.Drawn();
        draw.accept(drawn);
        require(drawn.lights.equals(Set.of(light)), what + " is written in " + drawn.lights + ", not in " + light);
    }

    private static void hotGround() throws Exception {
        ShaderBaseChecks.during(Profile.NONE);
        Marks vanilla = HotTypes.current();
        require(ShaderBaseChecks.states(vanilla.scorch()).containsAll(List.of(RenderStateShard.RENDERTYPE_TEXT_SHADER, RenderStateShard.LIGHTMAP))
                && ShaderBaseChecks.states(vanilla.heart()).contains(RenderStateShard.LIGHTNING_TRANSPARENCY)
                && ShaderBaseChecks.states(vanilla.glow()).containsAll(List.of(RenderStateShard.RENDERTYPE_EYES_SHADER, RenderStateShard.TRANSLUCENT_TRANSPARENCY)), "The game's own marks");
        var glow = ResourceLocation.fromNamespaceAndPath("jobless_reincarnation", "textures/particle/spell/glow.png");
        var ring = ResourceLocation.fromNamespaceAndPath("jobless_reincarnation", "textures/particle/spell/ring.png");
        for (var profile : List.of(Profile.COMPLEMENTARY, Profile.OTHER)) {
            boolean complementary = profile == Profile.COMPLEMENTARY;
            ShaderBaseChecks.during(profile);
            Marks marks = HotTypes.current();
            require(marks == HotTypes.current(), profile + ": kept");
            require((marks.scorch() == vanilla.scorch()) == complementary, profile + ": the burn is lit by its place where the pack can");
            require(marks.heart() == EffectGlow.type(vanilla.heart(), glow, true, Blend.GLOW, false, 1.0F), profile + ": the heart adds");
            for (var type : List.of(marks.glow(), marks.ring(), marks.haze())) {
                require(type != vanilla.glow() && type != vanilla.ring() && type != vanilla.haze() && type != marks.heart()
                        && ShaderBaseChecks.states(type).contains(RenderStateShard.TRANSLUCENT_TRANSPARENCY), profile + ": the others cover, " + type);
            }
            require(marks.glow() == EffectGlow.type(vanilla.glow(), glow, true, Blend.COVER, false, 1)
                    && marks.ring() == EffectGlow.type(vanilla.ring(), ring, true, Blend.COVER, false, complementary ? 1.1F : 1)
                    && marks.haze() == EffectGlow.type(vanilla.haze(), null, true, Blend.COVER, false, complementary ? .9F : 1), profile + ": how bright they are");
        }
        belowTheTurn(1.1F, "The hot ring");
    }

    /** What covers comes out of Complementary about as bright as it is without it, from a dark grey cloud to pale rain. */
    private static void coverBoost() {
        for (int grey = 100; grey <= 200; grey += 5) {
            double shown = shown(grey / 255.0 * EffectGlow.COVER_BOOST) * 255;
            require(Math.abs(shown / grey - 1) < .1, "Grey " + grey + " comes out as " + shown);
        }
        belowTheTurn(EffectGlow.COVER_BOOST, "What covers");
    }

    /** A grey from 0 to 1 as Complementary r5.10.1 shows it: its unlit program, then linear light, then its tone curve. */
    private static double shown(double grey) {
        double light = Math.pow(grey * grey * (2 - grey), 2.2 * 1.05), white = Math.pow(8, 1.05), middle = Math.pow(.25, 1.05);
        double toned = light * (white - middle) * .25 / (light * (white * .25 - middle) + white * middle * .75);
        return 1.055 * Math.pow(toned, 1 / 2.4) - .055;
    }

    /** Complementary takes x²(2 − x) of a colour, which turns back down past 4/3. White is the brightest there is. */
    private static void belowTheTurn(float boost, String what) {
        float x = Math.round(boost * 20) / 20.0F;
        require(x * x * (2 - x) > (x - .01F) * (x - .01F) * (2 - x + .01F), what + ": " + boost + " times white would come out darker again");
    }

    /** Other packs drop what is under a tenth of its alpha, and with it the end of every fade. */
    private static void flashes() {
        var plain = flash(Profile.NONE);
        var other = flash(Profile.OTHER);
        require(equal(plain, flash(Profile.COMPLEMENTARY)), "Complementary gets what the game gets");
        for (var layer : List.of(Layer.FLASH, Layer.BOLT, Layer.BEAM)) {
            byte[] before = plain.get(layer), after = other.get(layer);
            int stride = layer.format().getVertexSize();
            boolean faint = false;
            for (int at = 12; at < before.length; at += stride) {
                int alpha = before[at + 3] & 255;
                faint |= alpha > 0 && alpha < 26;
                require((after[at + 3] & 255) == 255, layer + ": nothing is dropped");
                for (int part = at; part < at + 3; part++) {
                    int colour = before[part] & 255;
                    require((after[part] & 255) == (layer == Layer.BEAM ? colour * alpha / 255 : colour), layer + ": as bright as before");
                }
            }
            require(before.length > 0 && faint, layer + ": the check has faint vertices to look at");
        }
    }

    private static boolean equal(Map<Layer, byte[]> a, Map<Layer, byte[]> b) {
        return a.keySet().equals(b.keySet()) && a.keySet().stream().allMatch(layer -> java.util.Arrays.equals(a.get(layer), b.get(layer)));
    }

    private static Map<Layer, byte[]> flash(Profile profile) {
        ShaderBaseChecks.during(profile);
        Map<Layer, BufferBuilder> builders = new EnumMap<>(Layer.class);
        java.util.function.Function<Layer, VertexConsumer> layers = layer -> builders.computeIfAbsent(layer,
                key -> new BufferBuilder(new ByteBufferBuilder(1 << 14), VertexFormat.Mode.QUADS, key.format()));
        var pose = new Matrix4f();
        for (float strength : new float[] {.05F, .4F, 1}) {
            GraduationStormRenderer.cloudFlash(pose, layers, 3, 20, 4, 5, .3F, strength);
            GraduationStormRenderer.bolt(pose, layers.apply(Layer.BOLT), new Vec3(0, 20, 0), new Vec3(1, 0, 2), new Vec3(9, 1.6, 9), 1, 0, 0, strength);
        }
        Map<Layer, byte[]> bytes = new EnumMap<>(Layer.class);
        builders.forEach((layer, builder) -> {
            try (var mesh = builder.buildOrThrow()) {
                byte[] written = new byte[mesh.vertexBuffer().remaining()];
                mesh.vertexBuffer().get(written);
                bytes.put(layer, written);
            }
        });
        return bytes;
    }

    /** At every step of its rise and its fall, the turned-over faces as well. */
    private static void dome() {
        for (int i = 1; i <= 40; i++) {
            float rise = i / 40.0F, fall = rise - 1 / 40.0F;
            facing("The dome at " + rise + " of its rise", sink -> GraduationFortressMesh.rising(rise, sink));
            facing("The dome at " + fall + " of its fall", sink -> GraduationFortressMesh.collapsing(fall, sink));
        }
    }

    private static void facing(String what, Consumer<GraduationFortressMesh.Sink> build) {
        var drawn = new ShaderBaseChecks.Drawn();
        build.accept((x, y, z, u, v, nx, ny, nz, shade) -> drawn.addVertex(x, y, z).setNormal(nx, ny, nz));
        drawn.facing(what);
    }

    private static Field field(Object owner, String name) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private StormShaderChecks() {}
}
