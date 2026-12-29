package dev.joblessreincarnation.client.shader;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.client.shader.EffectGlow.Blend;
import dev.joblessreincarnation.client.shader.ShaderPacks.Detector;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import dev.joblessreincarnation.client.shader.ShaderPacks.Source;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.LoadingModList;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The shader base without a window: run {@link #main} on a plain JVM with the gameTest runtime classpath. It loads client
 * classes, so it is not a game test and must never carry that annotation. What a pack makes of the types needs a real client.
 */
public final class ShaderBaseChecks {
    private static final ResourceLocation TEXTURE = ResourceLocation.withDefaultNamespace("textures/misc/shadow.png");

    public static void main(String[] args) throws Exception {
        startGameClasses();
        detection();
        detectionFailures();
        noPackChangesNothing();
        glowTypes();
        glowTypesAreKept();
        boost();
        vertices();
        buffers();
        skyHook();
        System.out.println("Shader base checks passed");
    }

    /** What the client classes need before they load outside the game. */
    public static void startGameClasses() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RenderSystem.initRenderThread();
    }

    // --- Which pack ---

    /** Answers as told; {@code failure} is thrown by whichever question {@code failing} names. */
    private static final class Fake implements Source {
        boolean on, shadow;
        String name = "";
        String failing = "";
        Throwable failure = new NoSuchMethodException("fake");
        int asked, askedName, askedShadow;

        private void fail(String question) throws ReflectiveOperationException {
            if (!failing.equals(question)) return;
            if (failure instanceof ReflectiveOperationException checked) throw checked;
            if (failure instanceof RuntimeException unchecked) throw unchecked;
            throw (Error) failure;
        }

        @Override public boolean packInUse() throws ReflectiveOperationException {
            asked++;
            fail("on");
            return on;
        }

        @Override public String packName() throws ReflectiveOperationException {
            askedName++;
            fail("name");
            return name;
        }

        @Override public boolean shadowPass() throws ReflectiveOperationException {
            askedShadow++;
            fail("shadow");
            return shadow;
        }
    }

    private static Profile next(Detector detector) {
        ShaderPacks.use(detector);
        detector.frame();
        return ShaderPacks.profile();
    }

    private static void detection() {
        List<Throwable> warnings = new ArrayList<>();
        ShaderPacks.use(null);
        require(ShaderPacks.profile() == Profile.NONE && !ShaderPacks.active() && !ShaderPacks.shadowPass(), "Before the first frame");
        require(next(new Detector(null, warnings::add)) == Profile.NONE && !ShaderPacks.active() && !ShaderPacks.shadowPass(), "Without Iris");

        var iris = new Fake();
        var detector = new Detector(iris, warnings::add);
        iris.name = "ComplementaryReimagined_r5.10.1.zip";
        require(next(detector) == Profile.NONE && iris.askedName == 0, "Installed with no pack on");
        iris.on = true;
        require(ShaderPacks.profile() == Profile.NONE, "The answer holds for the whole frame");
        for (String name : List.of("ComplementaryReimagined_r5.10.1.zip", "ComplementaryUnbound_r5.10.1 + EuphoriaPatches_1.8.6", "complementary", "My COMPLEMENTARY edit")) {
            iris.name = name;
            require(next(detector) == Profile.COMPLEMENTARY && ShaderPacks.active(), name);
        }
        for (String name : Arrays.asList("MakeUp-UltraFast-9.6b.zip", "BSL_v10.1.10.zip", "(internal)", "", null)) {
            iris.name = name;
            require(next(detector) == Profile.OTHER && ShaderPacks.active(), "Other pack: " + name);
        }
        require(!ShaderPacks.shadowPass(), "Main pass");
        iris.shadow = true;
        require(ShaderPacks.shadowPass(), "The shadow pass is asked for at the moment itself");
        iris.on = false;
        iris.shadow = false;
        require(next(detector) == Profile.NONE && !ShaderPacks.shadowPass(), "Pack turned off again");
        require(warnings.isEmpty(), "Nothing to report");
    }

    private static void detectionFailures() {
        for (Throwable failure : List.of(new NoSuchMethodException(), new IllegalStateException(), new NoClassDefFoundError())) {
            List<Throwable> warnings = new ArrayList<>();
            var iris = new Fake();
            iris.on = true;
            iris.name = "Complementary";
            iris.failure = failure;
            var detector = new Detector(iris, warnings::add);

            iris.failing = "name";
            for (int i = 0; i < 5; i++) require(next(detector) == Profile.OTHER, "A pack without a readable name");
            require(iris.askedName == 1 && warnings.size() == 1, "The name is given up after one report");
            iris.failing = "on";
            int asked = iris.asked;
            for (int i = 0; i < 5; i++) require(next(detector) == Profile.NONE && !ShaderPacks.shadowPass(), "No answer means no pack");
            require(iris.asked == asked + 1 && iris.askedShadow == 0 && warnings.size() == 1, "Asked once more, reported no more");

            warnings.clear();
            iris.failing = "shadow";
            detector = new Detector(iris, warnings::add);
            require(next(detector) == Profile.COMPLEMENTARY, "Still the pack");
            for (int i = 0; i < 5; i++) require(!ShaderPacks.shadowPass(), "An unknown pass counts as the main one");
            require(next(detector) == Profile.NONE && warnings.size() == 1 && warnings.getFirst() == failure, "Reported once, then off");
        }
        ShaderPacks.use(null);
    }

    // --- What is drawn with ---

    private static RenderType vanilla(VertexFormat.Mode mode, boolean sort) {
        return new RenderType("check", DefaultVertexFormat.POSITION_COLOR, mode, 256, false, sort, () -> {}, () -> {}) {};
    }

    private static void noPackChangesNothing() {
        ShaderPacks.use(null);
        var vanilla = vanilla(VertexFormat.Mode.QUADS, true);
        for (boolean depth : new boolean[] {true, false}) {
            for (boolean additive : new boolean[] {true, false}) {
                require(EffectGlow.type(vanilla, TEXTURE, depth, additive, 3.0F) == vanilla, "The vanilla type itself");
            }
            for (var blend : Blend.values()) {
                require(EffectGlow.type(vanilla, null, depth, blend, true, 1.0F) == vanilla, "The vanilla type itself, one-sided");
                require(EffectGlow.type(vanilla, TEXTURE, depth, blend, false, true, 1.0F) == vanilla, "The vanilla type itself, smooth");
            }
        }
    }

    private static void glowTypes() throws Exception {
        // The programs exist only with a window; tell the getters apart by stand-ins.
        var particle = programStandIn("particleShader");
        var eyes = programStandIn("rendertypeEyesShader");
        for (Profile profile : List.of(Profile.COMPLEMENTARY, Profile.OTHER)) {
            boolean complementary = profile == Profile.COMPLEMENTARY;
            for (var mode : List.of(VertexFormat.Mode.QUADS, VertexFormat.Mode.TRIANGLES)) {
                for (var blend : Blend.values()) {
                    for (int bits = 0; bits < 8; bits++) {
                        boolean depth = (bits & 1) != 0, cull = (bits & 2) != 0, sort = (bits & 4) != 0;
                        var type = EffectGlow.type(profile, vanilla(mode, sort), TEXTURE, depth, blend, cull, false, 1.0F);
                        String what = profile + " " + mode + " " + blend + " depth=" + depth + " cull=" + cull + " sort=" + sort;
                        require(type.format() == (complementary ? DefaultVertexFormat.NEW_ENTITY : DefaultVertexFormat.PARTICLE), what + ": format");
                        require(type.mode() == mode, what + ": mode");
                        require(type.sortOnUpload() == (sort && blend == Blend.COVER), what + ": only covering types sort");
                        require(!type.affectsCrumbling() && type.outline().isEmpty() && type.canConsolidateConsecutiveGeometry(), what + ": plain batch");

                        var states = states(type);
                        require(program(states) == (complementary ? eyes : particle), what + ": program");
                        require(has(states, switch (blend) {
                            case COVER -> RenderStateShard.TRANSLUCENT_TRANSPARENCY;
                            case GLOW -> RenderStateShard.LIGHTNING_TRANSPARENCY;
                            case ADD -> RenderStateShard.ADDITIVE_TRANSPARENCY;
                        }), what + ": blend");
                        require(has(states, RenderStateShard.COLOR_WRITE), what + ": never writes depth");
                        require(has(states, cull ? RenderStateShard.CULL : RenderStateShard.NO_CULL), what + ": faces");
                        require(has(states, complementary ? RenderStateShard.NO_LIGHTMAP : RenderStateShard.LIGHTMAP), what + ": light map");
                        require(has(states, RenderStateShard.LEQUAL_DEPTH_TEST) == depth, what + ": depth test");
                        require(!has(states, RenderStateShard.NO_DEPTH_TEST), what + ": vanilla's shard would leave a depth test on");
                        require(states.stream().anyMatch(state -> state.toString().contains(TEXTURE.toString())), what + ": texture");
                        // Iris makes the eyes program add by alpha; any other blend has to draw for itself to undo that.
                        require((type.getClass().getMethod("draw", MeshData.class).getDeclaringClass() != RenderType.class) == (complementary && blend != Blend.GLOW), what + ": own draw");
                    }
                }
            }
            require(EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, false), TEXTURE, true, Blend.GLOW, false, false, 1.0F)
                    == publicType(profile, true), profile + ": additive adds by alpha");
            require(EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, false), TEXTURE, true, Blend.COVER, false, false, 1.0F)
                    == publicType(profile, false), profile + ": otherwise it covers");
            var smooth = EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, false), TEXTURE, true, Blend.COVER, false, true, 1.0F);
            require(smooth != publicType(profile, false) && smooth.toString().contains("blur=true") && !publicType(profile, false).toString().contains("blur=true"), profile + ": a smooth texture has a type of its own");
            during(profile);
            require(smooth == EffectGlow.type(vanilla(VertexFormat.Mode.QUADS, false), TEXTURE, true, Blend.COVER, false, true, 1.0F), profile + ": and is there for the asking");
            ShaderPacks.use(null);
            var plain = states(EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, false), null, true, Blend.GLOW, false, false, 1.0F));
            require(plain.stream().anyMatch(state -> state.toString().contains("minecraft:textures/misc/white.png")), profile + ": white where there is no texture");
        }
        require(ShaderBaseChecks.class.getResource("/assets/minecraft/textures/misc/white.png") != null, "The white texture exists");
    }

    private static RenderType publicType(Profile profile, boolean additive) {
        during(profile);
        var type = EffectGlow.type(vanilla(VertexFormat.Mode.QUADS, false), TEXTURE, true, additive, 1.0F);
        ShaderPacks.use(null);
        return type;
    }

    /** From here on this frame is drawn by such a pack. */
    public static void during(Profile profile) {
        during(profile, false);
    }

    /** The same, while it draws either its shadows or the picture itself. */
    public static void during(Profile profile, boolean shadowPass) {
        var iris = new Fake();
        iris.on = profile != Profile.NONE;
        iris.shadow = shadowPass;
        iris.name = profile == Profile.COMPLEMENTARY ? "ComplementaryReimagined_r5.10.1.zip" : "MakeUp-UltraFast-9.6b.zip";
        require(next(new Detector(iris, failure -> { throw new AssertionError(failure); })) == profile, "Stand-in for " + profile);
    }

    private static void glowTypesAreKept() {
        for (Profile profile : List.of(Profile.COMPLEMENTARY, Profile.OTHER)) {
            var vanilla = vanilla(VertexFormat.Mode.QUADS, true);
            var first = EffectGlow.type(profile, vanilla, TEXTURE, true, Blend.GLOW, false, false, 2.0F);
            require(first == EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, true), ResourceLocation.parse(TEXTURE.toString()), true, Blend.GLOW, false, false, 2.0F), "Same request, same type");
            Set<RenderType> pulsing = new HashSet<>();
            for (int i = 0; i < 100_000; i++) pulsing.add(EffectGlow.type(profile, vanilla, TEXTURE, true, Blend.GLOW, false, false, i * 1.0E-4F));
            require(pulsing.size() == (profile == Profile.COMPLEMENTARY ? 8 * 20 + 1 : 21), "An animated boost makes a fixed number of types, not " + pulsing.size());
        }
        require(EffectGlow.type(Profile.COMPLEMENTARY, vanilla(VertexFormat.Mode.QUADS, true), TEXTURE, true, Blend.GLOW, false, false, 1.0F)
                != EffectGlow.type(Profile.OTHER, vanilla(VertexFormat.Mode.QUADS, true), TEXTURE, true, Blend.GLOW, false, false, 1.0F), "Each kind of pack has its own");
    }

    private static void boost() throws Exception {
        require(colourWhileDrawing(Profile.COMPLEMENTARY, 1.0F) == 1.0F, "No boost");
        require(colourWhileDrawing(Profile.COMPLEMENTARY, 2.5F) == 2.5F, "Above white under Complementary");
        require(colourWhileDrawing(Profile.COMPLEMENTARY, 0.5F) == 0.5F, "Dimmer");
        require(colourWhileDrawing(Profile.COMPLEMENTARY, 99.0F) == 8.0F, "Bounded");
        require(colourWhileDrawing(Profile.COMPLEMENTARY, -1.0F) == 0.0F && colourWhileDrawing(Profile.COMPLEMENTARY, Float.NaN) == 0.0F, "Nonsense draws nothing");
        require(colourWhileDrawing(Profile.OTHER, 2.5F) == 1.0F, "Never above white elsewhere");
        require(colourWhileDrawing(Profile.OTHER, 0.25F) == 0.25F, "Dimmer elsewhere");
    }

    private static float colourWhileDrawing(Profile profile, float boost) throws Exception {
        var shard = states(EffectGlow.type(profile, vanilla(VertexFormat.Mode.QUADS, true), TEXTURE, true, Blend.GLOW, false, false, boost)).stream()
                .filter(RenderStateShard.TexturingStateShard.class::isInstance).findFirst().orElseThrow();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        shard.setupRenderState();
        float[] during = RenderSystem.getShaderColor().clone();
        shard.clearRenderState();
        require(during[0] == during[1] && during[1] == during[2] && during[3] == 1.0F, "Colour only, not alpha");
        require(Arrays.equals(RenderSystem.getShaderColor(), new float[] {1.0F, 1.0F, 1.0F, 1.0F}), "Put back afterwards");
        return during[0];
    }

    /** The vertex writers have to satisfy the vanilla formats and both pack formats, and change nothing where vanilla took less. */
    private static void vertices() {
        var pose = new Matrix4f().translation(1.0F, 2.0F, 3.0F);
        for (var profile : Profile.values()) {
            during(profile);
            for (var format : List.of(DefaultVertexFormat.POSITION_COLOR, DefaultVertexFormat.POSITION_TEX_COLOR, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                    DefaultVertexFormat.PARTICLE, DefaultVertexFormat.NEW_ENTITY)) {
                byte[] floats = bytes(format, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, 0.9F, 0.5F, 0.1F, 0.7F, 0.125F * i, 0.75F)));
                byte[] packed = bytes(format, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, 178 << 24 | 229 << 16 | 127 << 8 | 25, 0.125F * i, 0.75F)));
                require(floats.length == 4 * format.getVertexSize() && Arrays.equals(floats, packed), format + ": complete vertices, the same from both");
                byte[] glow = bytes(format, out -> quad(i -> EffectGlow.glow(out, pose, i, 0.5F, 0.25F, 0.9F, 0.5F, 0.1F, 0.7F, 0.125F * i, 0.75F)));
                byte[] packedGlow = bytes(format, out -> quad(i -> EffectGlow.glow(out, pose, i, 0.5F, 0.25F, 178 << 24 | 229 << 16 | 127 << 8 | 25, 0.125F * i, 0.75F)));
                byte[] weighted = profile != Profile.OTHER ? floats
                        : bytes(format, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, 0.9F * 0.7F, 0.5F * 0.7F, 0.1F * 0.7F, 1.0F, 0.125F * i, 0.75F)));
                require(Arrays.equals(glow, weighted), profile + " " + format + ": the alpha moves into the colour only for other packs");
                require(near(glow, packedGlow, 1), profile + " " + format + ": the same from a packed colour");
                int rgba = 178 << 24 | 229 << 16 | 127 << 8 | 25;
                require(Arrays.equals(bytes(format, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, 229, 127, 25, 178))),
                        bytes(format, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, rgba, 0.5F, 0.5F))))
                        && Arrays.equals(bytes(format, out -> quad(i -> EffectGlow.glow(out, pose, i, 0.5F, 0.25F, 229, 127, 25, 178))),
                        bytes(format, out -> quad(i -> EffectGlow.glow(out, pose, i, 0.5F, 0.25F, rgba, 0.5F, 0.5F)))), profile + " " + format + ": the same without a texture");
            }
        }
        ShaderPacks.use(null);
        for (int alpha = 0; alpha < 256; alpha++) {
            int colour = alpha << 24 | 200 << 16 | 100 << 8 | 50, opacity = alpha;
            require(Arrays.equals(bytes(DefaultVertexFormat.POSITION_COLOR, out -> quad(i -> out.addVertex(pose, i, 0.5F, 0.25F).setColor(200, 100, 50, opacity))),
                    bytes(DefaultVertexFormat.POSITION_COLOR, out -> quad(i -> EffectGlow.vertex(out, pose, i, 0.5F, 0.25F, colour, 0.5F, 0.5F)))), "The same bytes as a plain position and colour");
        }
        require(Arrays.equals(bytes(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, out -> quad(i -> out.addVertex(pose, i, 0.5F, 0.25F).setColor(1, 2, 3, 4).setUv(i, 0.5F).setLight(7 << 20 | 3 << 4))),
                bytes(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, out -> quad(i -> EffectGlow.lit(out, pose, i, 0.5F, 0.25F, 0x04010203, i, 0.5F, 7 << 20 | 3 << 4)))), "And in the light of its place");
    }

    private static void quad(java.util.function.IntConsumer corner) {
        for (int i = 0; i < 4; i++) corner.accept(i);
    }

    private static boolean near(byte[] a, byte[] b, int most) {
        for (int i = 0; i < a.length; i++) if (Math.abs((a[i] & 255) - (b[i] & 255)) > most) return false;
        return a.length == b.length;
    }

    private static byte[] bytes(VertexFormat format, java.util.function.Consumer<BufferBuilder> writer) {
        try (var storage = new ByteBufferBuilder(1024)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, format);
            writer.accept(builder);
            try (var mesh = builder.buildOrThrow()) {
                byte[] bytes = new byte[mesh.vertexBuffer().remaining()];
                mesh.vertexBuffer().get(bytes);
                return bytes;
            }
        }
    }

    private static void buffers() {
        List<String> drawn = new ArrayList<>();
        class Recorded extends RenderType {
            Recorded(String name) {
                super(name, DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 256, false, false, () -> {}, () -> {});
            }

            @Override public void draw(MeshData mesh) {
                drawn.add(name + mesh.drawState().vertexCount());
                mesh.close();
            }
        }
        var buffers = EffectBuffers.immediate();
        require(buffers == EffectBuffers.immediate(), "One buffer for all");
        var sky = new Recorded("sky");
        var glow = new Recorded("glow");
        var pose = new Matrix4f();
        for (int i = 0; i < 4; i++) EffectGlow.vertex(buffers.getBuffer(sky), pose, i, 0, 0, -1, 0, 0);
        require(drawn.isEmpty(), "Waits for the end of the batch");
        buffers.endBatch(sky);
        require(drawn.equals(List.of("sky4")), "Draws there and then");
        for (int i = 0; i < 8; i++) EffectGlow.vertex(buffers.getBuffer(glow), pose, i, 0, 0, -1, 0, 0);
        buffers.endBatch();
        buffers.endBatch();
        require(drawn.equals(List.of("sky4", "glow8")), "Nothing is left over or drawn twice");
    }

    // --- The omen's sky ---

    private static void skyHook() throws Exception {
        require(ClientLevel.class.getMethod("getSkyColor", Vec3.class, float.class).getReturnType() == Vec3.class, "The method the mixin hooks");
        try (var config = ShaderBaseChecks.class.getResourceAsStream("/jobless_reincarnation.omen.mixins.json")) {
            require(new String(config.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("\"OmenSkyColorMixin\""), "The mixin is listed");
        }
    }

    // --- Looking at what was drawn ---

    /** Keeps what is drawn into it: where each corner is, the normal written with it, and the lights used, as the light map takes them. */
    public static final class Drawn implements VertexConsumer {
        public final Set<Integer> lights = new HashSet<>();
        private final List<Vector3f> corners = new ArrayList<>(), normals = new ArrayList<>();

        /**
         * That each quad goes round the way its normals say. While a pack draws the world, Iris works the normal of every quad out
         * again as the cross product of its diagonals and drops the ones written: going round the other way, it is lit from behind.
         */
        public void facing(String what) {
            require(!corners.isEmpty() && corners.size() % 4 == 0 && normals.size() == corners.size(), what + ": drawn in quads, with normals");
            int seen = 0;
            for (int first = 0; first < corners.size(); first += 4) {
                var one = new Vector3f(corners.get(first + 2)).sub(corners.get(first));
                var other = new Vector3f(corners.get(first + 3)).sub(corners.get(first + 1));
                var normal = new Vector3f(one).cross(other);
                // Closed to a line or a point, it cannot be seen.
                if (normal.length() <= 1.0E-4F * one.length() * other.length()) continue;
                for (int corner = first; corner < first + 4; corner++) {
                    require(normal.dot(normals.get(corner)) > 0, what + ": quad " + first / 4 + " goes round to face " + normal + ", its normal says " + normals.get(corner));
                }
                seen++;
            }
            require(seen > 0, what + ": something to be seen");
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { corners.add(new Vector3f(x, y, z)); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int block, int sky) { lights.add(sky << 16 | block); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { normals.add(new Vector3f(x, y, z)); return this; }
    }

    // --- Looking inside ---

    @SuppressWarnings("unchecked")
    public static List<RenderStateShard> states(RenderType type) throws Exception {
        for (Class<?> owner = type.getClass(); owner != RenderType.class; owner = owner.getSuperclass()) {
            for (Field field : owner.getDeclaredFields()) {
                if (RenderType.class.isAssignableFrom(field.getType()) && field.getName().equals("type")) return states((RenderType) read(field, type));
                if (field.getType() == RenderType.CompositeState.class) return (List<RenderStateShard>) read(RenderType.CompositeState.class.getDeclaredField("states"), read(field, type));
            }
        }
        throw new AssertionError("Not a composite type: " + type);
    }

    private static boolean has(List<RenderStateShard> states, RenderStateShard wanted) {
        return states.stream().anyMatch(state -> state == wanted);
    }

    @SuppressWarnings("unchecked")
    private static ShaderInstance program(List<RenderStateShard> states) throws Exception {
        var shard = states.stream().filter(RenderStateShard.ShaderStateShard.class::isInstance).findFirst().orElseThrow();
        return ((Optional<Supplier<ShaderInstance>>) read(RenderStateShard.ShaderStateShard.class.getDeclaredField("shader"), shard)).orElseThrow().get();
    }

    private static ShaderInstance programStandIn(String field) throws Exception {
        var unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var program = (ShaderInstance) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(ShaderInstance.class);
        var target = GameRenderer.class.getDeclaredField(field);
        target.setAccessible(true);
        target.set(null, program);
        return program;
    }

    private static Object read(Field field, Object owner) throws Exception {
        field.setAccessible(true);
        return field.get(owner);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private ShaderBaseChecks() {}
}
