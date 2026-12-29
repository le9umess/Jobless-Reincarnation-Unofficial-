package dev.joblessreincarnation.client.aura;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.ShaderBaseChecks;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Vector3f;
import org.joml.Vector4f;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.MeshPartDefinition;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.mesh.HumanoidMesh;

/**
 * The aura's render types and what is written into them, against how it was first drawn: a texture offset for the scroll and
 * the near side of each face left out. Like {@link ShaderBaseChecks} it runs by {@link #main} on a plain JVM and is not a
 * game test. The flat item, the armour and the players themselves need a real client.
 */
public final class AuraShaderChecks {
    private static final ResourceLocation HULL = ResourceLocation.fromNamespaceAndPath("jobless_reincarnation", "textures/entity/aura_hull.png");
    private static final float[] TIMES = {0, 7.25F, 1234.5F, 86400.75F};

    public static void main(String[] args) throws Exception {
        ShaderBaseChecks.startGameClasses();
        ShaderBaseChecks.during(Profile.NONE);
        types();
        body();
        blade();
        hand();
        System.out.println("Aura shader checks passed");
    }

    // --- What it is drawn with ---

    private static List<RenderType> all() {
        List<RenderType> types = new ArrayList<>();
        for (int shell = 0; shell < 3; shell++) types.addAll(List.of(AuraLayer.bodyType(shell), AuraLayer.bladeType(shell)));
        types.add(AuraLayer.ribbonType());
        return types;
    }

    private static void types() throws Exception {
        var vanilla = all();
        require(new LinkedHashSet<>(vanilla).size() == 7, "Every shell keeps a batch of its own");
        require(vanilla.equals(all()), "The same types every frame");
        for (int i = 0; i < vanilla.size(); i++) {
            var type = vanilla.get(i);
            boolean flat = i == vanilla.size() - 1;
            var states = ShaderBaseChecks.states(type);
            require(states.containsAll(List.of(RenderStateShard.RENDERTYPE_ENERGY_SWIRL_SHADER, RenderStateShard.ADDITIVE_TRANSPARENCY,
                    RenderStateShard.COLOR_WRITE, RenderStateShard.DEFAULT_TEXTURING, RenderStateShard.LEQUAL_DEPTH_TEST)), "Adds up, writes no depth and moves nothing by itself: " + type);
            require(states.contains(RenderStateShard.NO_CULL) == flat, "Only what is flat is seen from both sides: " + type);
        }
        require(AuraLayer.bladeType(0).mode() == VertexFormat.Mode.QUADS && AuraLayer.bodyType(0).mode() == VertexFormat.Mode.TRIANGLES
                && AuraLayer.ribbonType().mode() == VertexFormat.Mode.QUADS, "Corners are sent as the types take them");
        for (var profile : List.of(Profile.COMPLEMENTARY, Profile.OTHER)) {
            ShaderBaseChecks.during(profile);
            var packed = all();
            for (int i = 0; i < packed.size(); i++) {
                boolean flat = i == packed.size() - 1;
                require(packed.get(i) == EffectGlow.type(vanilla.get(i), HULL, true, EffectGlow.Blend.GLOW, !flat, 1.3F), profile + ": a glow seen from the inside, a flat one from both sides");
            }
        }
        ShaderBaseChecks.during(Profile.NONE);
    }

    // --- What is written ---

    private record Vertex(float x, float y, float z, int colour, float u, float v, int overlay, int light, float normalY) {
        boolean at(Vertex other) {
            return x == other.x && y == other.y && z == other.z;
        }
    }

    private static final class Written implements VertexConsumer {
        final List<Vertex> vertices = new ArrayList<>();
        private float x, y, z, u, v;
        private int colour, overlay, light;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            colour = alpha << 24 | red << 16 | green << 8 | blue;
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) {
            overlay = u | v << 16;
            return this;
        }

        @Override public VertexConsumer setUv2(int u, int v) {
            light = u | v << 16;
            return this;
        }

        @Override public VertexConsumer setNormal(float x, float y, float z) {
            vertices.add(new Vertex(this.x, this.y, this.z, colour, u, v, overlay, light, y));
            return this;
        }
    }

    /** What went into each type, in the order they were asked for. */
    private static final class Batches implements MultiBufferSource {
        final Map<RenderType, Written> batches = new LinkedHashMap<>();

        @Override public VertexConsumer getBuffer(RenderType type) {
            return batches.computeIfAbsent(type, key -> new Written());
        }

        List<Vertex> of(RenderType type) {
            return batches.get(type).vertices;
        }

        List<List<Vertex>> all() {
            return batches.values().stream().map(written -> written.vertices).toList();
        }
    }

    /** Where the game's own scrolling texture state, which the aura used to make every frame, would put these coordinates. */
    private static void sameAsScrolled(Vertex written, float u, float v, float scrollU, float scrollV, String what) {
        RenderSystem.resetTextureMatrix();
        new RenderStateShard.OffsetTexturingStateShard(scrollU, scrollV).setupRenderState();
        var moved = RenderSystem.getTextureMatrix().transform(new Vector4f(u, v, 0, 1));
        RenderSystem.resetTextureMatrix();
        require(written.u == moved.x && written.v == moved.y, what + ": the pattern has moved as far as before");
    }

    private static void plain(Vertex vertex, float strength, String what) {
        int red = (int) (strength * 255.0F), green = (int) (0.82F * strength * 255.0F), blue = (int) (0.46F * strength * 255.0F);
        require(vertex.colour == (0xFF << 24 | red << 16 | green << 8 | blue), what + ": colour");
        require(vertex.light == LightTexture.FULL_BRIGHT && vertex.overlay == OverlayTexture.NO_OVERLAY && vertex.normalY == 1, what + ": fully lit, not tinted, facing up");
    }

    private static Vector3f facing(Vertex a, Vertex b, Vertex c) {
        return new Vector3f(b.x - a.x, b.y - a.y, b.z - a.z).cross(c.x - a.x, c.y - a.y, c.z - a.z);
    }

    // --- The body ---

    private record Part(String partName) implements MeshPartDefinition {
        @Override public Mesh.RenderProperties renderProperties() {
            return null;
        }

        @Override public Supplier<OpenMatrix4f> getModelPartAnimationProvider() {
            return () -> null;
        }
    }

    private static final String[] PARTS = {"head", "torso", "leftArm", "rightArm", "leftLeg", "rightLeg", "hat", "jacket", "leftSleeve", "rightSleeve", "leftPants", "rightPants"};
    /** A cube's corners and its faces, each wound to be seen from outside. */
    private static final float[][] CORNERS = {{0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {0, 1, 0}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}};
    private static final int[][] FACES = {{3, 2, 1, 0}, {4, 5, 6, 7}, {0, 1, 5, 4}, {2, 3, 7, 6}, {1, 2, 6, 5}, {3, 0, 4, 7}};
    private static final float[][] NORMALS = {{0, 0, -1}, {0, 0, 1}, {0, -1, 0}, {0, 1, 0}, {1, 0, 0}, {-1, 0, 0}};

    /** Every part is the same cube, with a pair of texture coordinates for every corner of every face. */
    private static HumanoidMesh cubes() {
        List<Number> positions = new ArrayList<>(), normals = new ArrayList<>(), uvs = new ArrayList<>(), weights = new ArrayList<>(), counts = new ArrayList<>(), joints = new ArrayList<>();
        List<VertexBuilder> vertices = new ArrayList<>();
        for (int face = 0; face < FACES.length; face++) {
            int first = face * 4;
            for (int corner = 0; corner < 4; corner++) {
                for (int axis = 0; axis < 3; axis++) {
                    positions.add(CORNERS[FACES[face][corner]][axis]);
                    normals.add(NORMALS[face][axis]);
                }
                uvs.add((first + corner) / 32.0F);
                uvs.add((first + corner) / 64.0F);
                joints.addAll(List.of(0, weights.size()));
                weights.add(1.0F);
                counts.add(1);
            }
            for (int corner : new int[] {0, 1, 2, 2, 3, 0}) vertices.add(new VertexBuilder(first + corner, first + corner, first + corner));
        }
        Map<String, Number[]> arrays = new HashMap<>();
        arrays.put("positions", positions.toArray(Number[]::new));
        arrays.put("normals", normals.toArray(Number[]::new));
        arrays.put("uvs", uvs.toArray(Number[]::new));
        arrays.put("weights", weights.toArray(Number[]::new));
        arrays.put("vcounts", counts.toArray(Number[]::new));
        arrays.put("vindices", joints.toArray(Number[]::new));
        Map<MeshPartDefinition, List<VertexBuilder>> parts = new LinkedHashMap<>();
        for (String name : PARTS) parts.put(new Part(name), vertices);
        return new HumanoidMesh(arrays, parts, null, null);
    }

    private static void body() {
        var mesh = cubes();
        float[] weights = {1.0F, 0.7F, 0.42F};
        for (float time : TIMES) {
            var batches = new Batches();
            AuraLayer.shells(mesh, null, new PoseStack(), batches, new OpenMatrix4f[] {new OpenMatrix4f()}, time, List.of(mesh.head, mesh.torso), 0.6F, 0.0F, false);
            require(List.copyOf(batches.batches.keySet()).equals(List.of(AuraLayer.bodyType(0), AuraLayer.bodyType(1), AuraLayer.bodyType(2))), "One batch for each shell, in order");
            for (int shell = 0; shell < 3; shell++) {
                String what = "Body, shell " + shell + " at " + time;
                var written = batches.of(AuraLayer.bodyType(shell));
                var corners = mesh.head.getVertices();
                require(written.size() == 2 * corners.size(), what + ": both parts");
                Map<Integer, Vertex> joined = new HashMap<>();
                for (int i = 0; i < written.size(); i++) {
                    // The second and third corner of every triangle change places.
                    int from = i % corners.size() / 3 * 3 + (3 - i % 3) % 3;
                    var corner = corners.get(from);
                    var vertex = written.get(i);
                    sameAsScrolled(vertex, mesh.uvs()[corner.uv * 2], mesh.uvs()[corner.uv * 2 + 1], (time * 0.0011F + shell * 0.37F) % 1.0F,
                            (time * (0.012F + 0.005F * shell) + shell * 0.21F) % 1.0F, what);
                    plain(vertex, 0.6F * weights[shell], what);
                    int place = FACES[corner.position / 4][corner.position % 4];
                    require(joined.computeIfAbsent(place, key -> vertex).at(vertex), what + ": the shell stays closed where faces meet");
                    float[] at = CORNERS[place];
                    require((vertex.x - at[0]) * (at[0] - 0.5F) > 0 && (vertex.y - at[1]) * (at[1] - 0.5F) > 0 && (vertex.z - at[2]) * (at[2] - 0.5F) > 0, what + ": pushed outward");
                }
                for (int i = 0; i < written.size(); i += 3) {
                    float[] outward = NORMALS[i % corners.size() / 6];
                    require(facing(written.get(i), written.get(i + 1), written.get(i + 2)).dot(outward[0], outward[1], outward[2]) < 0, what + ": seen from the inside");
                }
            }
        }
    }

    // --- The blade ---

    /** The cube as an item renderer sends it; its normals point outward and its coordinates tell the corners apart. */
    private static void item(VertexConsumer out, int faces) {
        for (int face = 0; face < faces; face++) {
            for (int corner = 0; corner < 4; corner++) {
                float[] at = CORNERS[FACES[face][corner]], normal = NORMALS[face];
                out.addVertex(at[0], at[1], at[2]).setColor(1, 2, 3, 4).setUv((face * 4 + corner) / 32.0F, (face * 4 + corner) / 64.0F)
                        .setOverlay(5).setLight(6).setNormal(normal[0], normal[1], normal[2]);
            }
        }
    }

    private static Batches drawn(AuraBlade.Shape shape, int faces, float time, float level) {
        var collector = shape.collector();
        item(collector.getBuffer(RenderType.cutout()), faces);
        item(collector.getBuffer(RenderType.glint()), faces);
        var batches = new Batches();
        shape.draw(batches, ItemStack.EMPTY, time, level);
        return batches;
    }

    private static Batches blade(int faces, float time, float level) {
        var shape = AuraBlade.Shape.start();
        require(AuraBlade.Shape.start() != shape, "One being filled is not handed out again");
        var batches = drawn(shape, faces, time, level);
        require(batches.all().equals(drawn(new AuraBlade.Shape(), faces, time, level).all()), "One used before draws just what a new one would");
        shape.draw(new Batches(), ItemStack.EMPTY, 0, 0);
        require(AuraBlade.Shape.start() == shape, "The last one drawn is handed out again");
        shape.draw(new Batches(), ItemStack.EMPTY, 0, 0);
        return batches;
    }

    private static void blade() {
        float[] weights = {1.0F, 0.7F, 0.4F};
        for (float time : TIMES) {
            // A small item after a large one must not bring the large one's corners along.
            for (int faces : new int[] {6, 1, 6}) {
                var batches = blade(faces, time, 0.9F);
                require(List.copyOf(batches.batches.keySet()).equals(List.of(AuraLayer.bladeType(0), AuraLayer.bladeType(1), AuraLayer.bladeType(2))), "One batch for each shell of the blade, in order");
                for (int shell = 0; shell < 3; shell++) {
                    String what = "Blade of " + faces + ", shell " + shell + " at " + time;
                    var written = batches.of(AuraLayer.bladeType(shell));
                    require(written.size() == faces * 4, what + ": the item once, without its glint");
                    Map<Integer, Vertex> joined = new HashMap<>();
                    for (int i = 0; i < written.size(); i++) {
                        // The second and fourth corner of every face change places.
                        int from = i / 4 * 4 + (4 - i % 4) % 4;
                        var vertex = written.get(i);
                        sameAsScrolled(vertex, from / 32.0F * 16.0F, from / 64.0F * 16.0F, (time * 0.0013F + shell * 0.31F) % 1.0F,
                                (time * (0.018F + 0.006F * shell) + shell * 0.17F) % 1.0F, what);
                        plain(vertex, 0.9F * weights[shell], what);
                        require(joined.computeIfAbsent(FACES[from / 4][from % 4], key -> vertex).at(vertex), what + ": the shell stays closed where faces meet");
                    }
                    for (int i = 0; i < written.size(); i += 4) {
                        float[] outward = NORMALS[i / 4];
                        var corner = written.get(i);
                        require(facing(corner, written.get(i + 1), written.get(i + 2)).dot(outward[0], outward[1], outward[2]) < 0, what + ": seen from the inside");
                        require((corner.x - 0.5F) * outward[0] + (corner.y - 0.5F) * outward[1] + (corner.z - 0.5F) * outward[2] > 0.5F, what + ": pushed outward");
                    }
                }
            }
        }
    }

    // --- The first-person hand ---

    private static void hand() {
        MultiBufferSource own = type -> null;
        MultiBufferSource shared = type -> null;
        for (var profile : Profile.values()) {
            ShaderBaseChecks.during(profile);
            for (boolean epicFight : new boolean[] {false, true}) {
                var bus = BusBuilder.builder().build();
                bus.register(FirstPersonHand.class);
                List<Boolean> repeated = new ArrayList<>();
                bus.addListener(RenderHandEvent.class, event -> {
                    if (event.getHand() == InteractionHand.MAIN_HAND) {
                        require(FirstPersonHand.draws(own) && !FirstPersonHand.draws(shared), "Only what goes into the hand's own buffer is the hand");
                        repeated.add(FirstPersonHand.repeated());
                    } else {
                        require(!FirstPersonHand.draws(own), "The off hand is not it");
                    }
                    if (epicFight) event.setCanceled(true);
                });
                for (int frame = 0; frame < 2; frame++) {
                    bus.post(new RenderFrameEvent.Pre(DeltaTracker.ZERO));
                    require(!FirstPersonHand.draws(own), "Nothing before the hand is asked for");
                    for (int pass = 0; pass < 2; pass++) {
                        for (var hand : InteractionHand.values()) {
                            bus.post(new RenderHandEvent(hand, new PoseStack(), own, 0, 0, 0, 0, 0, ItemStack.EMPTY));
                            require(!FirstPersonHand.draws(own), "Nor after it, even when Epic Fight has drawn and cancelled it");
                        }
                    }
                }
                boolean pack = profile != Profile.NONE;
                require(repeated.equals(List.of(false, pack, false, pack)), profile + ": a pack's second pass of a frame is not drawn again");
                // What cancels the hand before it is begun leaves nothing behind.
                var early = BusBuilder.builder().build();
                early.addListener(EventPriority.HIGHEST, RenderHandEvent.class, event -> event.setCanceled(true));
                early.register(FirstPersonHand.class);
                early.post(new RenderHandEvent(InteractionHand.MAIN_HAND, new PoseStack(), own, 0, 0, 0, 0, 0, ItemStack.EMPTY));
                require(!FirstPersonHand.draws(own), "Cancelled before it began");
            }
        }
        ShaderBaseChecks.during(Profile.NONE);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private AuraShaderChecks() {}
}
