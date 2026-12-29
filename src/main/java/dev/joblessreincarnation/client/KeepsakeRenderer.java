package dev.joblessreincarnation.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.KeepsakeEntity;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Placed keepsakes only. Static models own the frame, the lamp and all inventory views. */
public final class KeepsakeRenderer implements BlockEntityRenderer<KeepsakeEntity> {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final int LIMIT = 128;
    private static final int SIZE = 24;
    private static final int STRIDE = SIZE + 2;
    private static final float FACE = 14.25f, WATER = 14.50f, DEPTH = WATER - FACE, STANDOFF = 1f / 32;
    private static final int DARK = 0x603C35, MINT = 0xB6E5D4, TEAL = 0x6CA9A9, GOLD = 0xCDA265;
    private final Int2ObjectLinkedOpenHashMap<Geometry> cache = new Int2ObjectLinkedOpenHashMap<>(LIMIT);

    public KeepsakeRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(KeepsakeEntity entity, float partialTick, PoseStack stack, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        int mark = entity.mark();
        if (!CoastMark.valid(mark)) return;
        var state = entity.getBlockState();
        boolean lamp = state.is(Keepsakes.lamp());
        if ((!lamp && !state.is(Keepsakes.relief())) || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return;
        Geometry geometry = cache.getAndMoveToLast(mark);
        if (geometry == null) {
            geometry = bake(mark);
            if (cache.size() >= LIMIT) cache.removeFirst();
            cache.put(mark, geometry);
        }

        int turns = switch (state.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
        // Floor, wall and ceiling models share a base at y=3..4. Only the horizontal facing rotates.
        stack.pushPose();
        try {
            if (turns != 0) {
                stack.translate(.5f, 0, .5f);
                stack.mulPose(Axis.YN.rotationDegrees(90f * turns));
                stack.translate(-.5f, 0, -.5f);
            }
            stack.scale(1f / 16, 1f / 16, 1f / 16);
            var pose = stack.last();
            var out = buffers.getBuffer(RenderType.entitySolid(WHITE));
            var vertex = new Vector3f();
            var normal = new Vector3f();
            for (Quad quad : lamp ? geometry.lamp : geometry.relief) {
                quad.draw(pose, out, packedLight, packedOverlay, vertex, normal);
            }
        } finally {
            stack.popPose();
        }
    }

    private record Geometry(Quad[] relief, Quad[] lamp) {}

    private static Geometry bake(int mark) {
        int[] ridge = new int[5];
        for (int k = 0; k < ridge.length; k++) ridge[k] = CoastMark.ridge(mark, k);
        int[] distance = coastDistances(mark);
        List<Quad> relief = new ArrayList<>();
        for (int j = 0; j < SIZE; j++) {
            int first = 0, previous = 0;
            float top = 14 - .5f * j;
            float z = FACE;
            for (int i = 0; i <= SIZE; i++) {
                int p = (j + 1) * STRIDE + i + 1;
                // The empty last column only flushes the current horizontal run.
                int color = i == SIZE ? 0 : tile(relief, distance, p, i, j);
                float plane = distance[p] == 0 ? WATER : FACE;
                if (color == previous && z == plane) continue;
                // Viewed from the north, map east (screen right) is the negative world X axis.
                if (previous != 0) relief.add(new Quad(14 - .5f * first, top, z,
                        0, -.5f, 0, -.5f * (i - first), 0, 0, previous));
                first = i;
                previous = color;
                z = plane;
            }
        }

        List<Quad> lamp = new ArrayList<>(40);
        for (int i = 0; i < 10; i++) {
            boolean left = (i & 1) == 0;
            int color = switch (ridge[i / 2]) {
                case 0 -> left ? MINT : TEAL;
                case 1 -> left ? GOLD : TEAL;
                default -> left ? 0x724231 : GOLD;
            };
            lamp.add(new Quad(13 - i, 4, 3 - STANDOFF, 0, -1, 0, -1, 0, 0, color));
            lamp.add(new Quad(13 + STANDOFF, 4, 13 - i, 0, -1, 0, 0, 0, -1, color));
            lamp.add(new Quad(3 + i, 4, 13 + STANDOFF, 0, -1, 0, 1, 0, 0, color));
            lamp.add(new Quad(3 - STANDOFF, 4, 3 + i, 0, -1, 0, 0, 0, 1, color));
        }
        return new Geometry(relief.toArray(Quad[]::new), lamp.toArray(Quad[]::new));
    }

    /** Four-neighbour distance to open water. The one-cell border stays zero in both passes. */
    private static int[] coastDistances(int mark) {
        int[] d = new int[STRIDE * STRIDE];
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                int p = (j + 1) * STRIDE + i + 1;
                if (CoastMark.inside(mark, i, j)) d[p] = 1 + Math.min(d[p - 1], d[p - STRIDE]);
            }
        }
        for (int j = SIZE; j > 0; j--) {
            for (int i = SIZE; i > 0; i--) {
                int p = j * STRIDE + i;
                d[p] = Math.min(d[p], 1 + Math.min(d[p + 1], d[p + STRIDE]));
            }
        }
        return d;
    }

    /** Return the face colour and close exposed land edges down to the shallow-water plane. */
    private static int tile(List<Quad> relief, int[] d, int p, int i, int j) {
        boolean north = d[p - STRIDE] > 0, west = d[p - 1] > 0;
        boolean south = d[p + STRIDE] > 0, east = d[p + 1] > 0;
        if (d[p] == 0) {
            if (south) return 0x6CA9A9;
            return north || west || east ? 0x3E6B6E : 0;
        }
        float x = 14 - .5f * i, top = 14 - .5f * j;
        if (!north) relief.add(new Quad(x, top, FACE, -.5f, 0, 0, 0, 0, DEPTH, DARK));
        if (!south) relief.add(new Quad(x, top - .5f, FACE, 0, 0, DEPTH, -.5f, 0, 0, DARK));
        if (!west) relief.add(new Quad(x, top, FACE, 0, 0, DEPTH, 0, -.5f, 0, DARK));
        if (!east) relief.add(new Quad(x - .5f, top, FACE, 0, -.5f, 0, 0, 0, DEPTH, DARK));
        if (!north || !west) return 0xF6E6BC;
        if (!south || !east) return 0x915840;
        boolean nw = 10 * i + 12 * j < 253;
        return switch (d[p]) {
            case 2, 3 -> 0xCE9564;
            case 4 -> nw ? 0xEFCB93 : 0xA96C46;
            case 5, 6 -> 0xD8A26C;
            case 7 -> nw ? 0xF6E6BC : 0xA96C46;
            default -> 0xE5B780;
        };
    }

    /** Origin and two axis-aligned edges, in 0..16 model units. Winding determines the outward normal. */
    private record Quad(float x, float y, float z, float ax, float ay, float az,
                        float bx, float by, float bz, int rgb, float nx, float ny, float nz) {
        Quad(float x, float y, float z, float ax, float ay, float az, float bx, float by, float bz, int rgb) {
            this(x, y, z, ax, ay, az, bx, by, bz, rgb, Math.signum(ay * bz - az * by),
                    Math.signum(az * bx - ax * bz), Math.signum(ax * by - ay * bx));
        }

        void draw(PoseStack.Pose pose, VertexConsumer out, int light, int overlay, Vector3f v, Vector3f normal) {
            pose.transformNormal(nx, ny, nz, normal);
            Matrix4f m = pose.pose();
            put(out, m.transformPosition(x, y, z, v), normal, light, overlay);
            put(out, m.transformPosition(x + ax, y + ay, z + az, v), normal, light, overlay);
            put(out, m.transformPosition(x + ax + bx, y + ay + by, z + az + bz, v), normal, light, overlay);
            put(out, m.transformPosition(x + bx, y + by, z + bz, v), normal, light, overlay);
        }

        private void put(VertexConsumer out, Vector3f v, Vector3f n, int light, int overlay) {
            out.addVertex(v.x, v.y, v.z, 0xFF000000 | rgb, .5f, .5f, overlay, light, n.x, n.y, n.z);
        }
    }
}
