package dev.joblessreincarnation.client.aura;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.joblessreincarnation.client.PunchyFirstPerson;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.training.AuraVisual;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;

/** The aura carried onto the sword (the author: 通到剑上). The game draws the item into a collector here; the collected shape is pushed out and drawn from the inside, the same way as the body's shells. */
public final class AuraBlade {
    private static final float[] THICKNESS = {0.012F, 0.028F, 0.05F};
    private static final float[] WEIGHTS = {1.0F, 0.7F, 0.4F};
    private static final Method RENDER_ARM = renderArm();
    private static final Map<TextureAtlasSprite, byte[]> RINGS = new WeakHashMap<>();

    /** For each transparent pixel, how far it is from the sprite's opaque shape: 1 or 2; 0 for the shape itself and anything further out. */
    private static byte[] rings(TextureAtlasSprite sprite) {
        int width = sprite.contents().width(), height = sprite.contents().height();
        byte[] rings = new byte[width * height];
        boolean[] solid = new boolean[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) solid[y * width + x] = !sprite.contents().isTransparent(0, x, y);
        for (int ring = 1; ring <= 2; ring++) {
            byte[] previous = rings.clone();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if (solid[y * width + x] || previous[y * width + x] != 0) continue;
                    boolean near = false;
                    for (int dy = -1; dy <= 1 && !near; dy++) {
                        for (int dx = -1; dx <= 1 && !near; dx++) {
                            int nx = x + dx, ny = y + dy;
                            if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                            near = ring == 1 ? solid[ny * width + nx] : previous[ny * width + nx] == ring - 1;
                        }
                    }
                    if (near) rings[y * width + x] = (byte) ring;
                }
            }
        }
        return rings;
    }

    private static Method renderArm() {
        try {
            Method method = ItemInHandRenderer.class.getDeclaredMethod("renderArmWithItem", AbstractClientPlayer.class, float.class, float.class, InteractionHand.class, float.class, ItemStack.class, float.class, com.mojang.blaze3d.vertex.PoseStack.class, MultiBufferSource.class, int.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException failure) {
            return null;
        }
    }

    /** How bright the sword is for this signal; zero when it carries nothing. */
    static float level(AuraVisual cue, long gameTime, float partialTick) {
        return switch (cue.phase()) {
            case READY -> 0.55F;
            case GUARD -> 0.55F + cue.flash(gameTime, partialTick) * 1.1F;
            case GATHER -> 1.2F;
            default -> 0.0F;
        };
    }

    public static void onRenderHand(RenderHandEvent event) {
        if (ShaderPacks.shadowPass()) return;
        // The practice model collects its outline at the animated joint, not at the idle vanilla hand.
        if (PunchyFirstPerson.practiceModelActive() && event.getItemStack().is(ModContent.PRACTICE_WOODEN_SWORD.get())) return;
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (RENDER_ARM == null || player == null || event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND) return;
        AuraVisual cue = AuraVisual.of(player);
        float level = level(cue, player.level().getGameTime(), event.getPartialTick());
        if (cue.phase() == AuraVisual.Phase.GATHER) level += 0.2F * AuraCues.gatherTier(player) + 0.9F * AuraCues.tierFlash(player, event.getPartialTick());
        if (level <= 0.0F) return;
        var renderer = minecraft.getEntityRenderDispatcher().getItemInHandRenderer();
        var pose = event.getPoseStack();
        // Gathering lifts the sword overhead on the body, which this view never shows: lift the hand toward it and draw it here.
        // The outline stays off while it is lifted: drawn on the tilted model it spread into a sheet behind the blade. The screen glow
        // and the tier chimes still carry the gathering in this view.
        float raise = cue.phase() == AuraVisual.Phase.GATHER ? raise(player.level().getGameTime() - cue.startedAt() + event.getPartialTick()) : 0.0F;
        if (raise > 0.0F) {
            pose.pushPose();
            pose.translate(0.0F, 0.2F * raise, 0.04F * raise);
            pose.mulPose(Axis.XP.rotationDegrees(26.0F * raise));
            try {
                RENDER_ARM.invoke(renderer, player, event.getPartialTick(), event.getInterpolatedPitch(), event.getHand(), event.getSwingProgress(),
                        event.getItemStack(), event.getEquipProgress(), pose, event.getMultiBufferSource(), event.getPackedLight());
                PracticeSwordArm.drawRaised(event, raise);
                event.setCanceled(true);
            } catch (ReflectiveOperationException failure) {
                // Leave the hand to the game if the lift cannot be drawn.
            } finally {
                pose.popPose();
            }
            return;
        }
        if (FirstPersonHand.repeated()) return;
        Shape shape = Shape.start();
        try {
            RENDER_ARM.invoke(renderer, player, event.getPartialTick(), event.getInterpolatedPitch(), event.getHand(), event.getSwingProgress(),
                    event.getItemStack(), event.getEquipProgress(), pose, shape.collector(), event.getPackedLight());
        } catch (ReflectiveOperationException failure) {
            return;
        }
        shape.draw(event.getMultiBufferSource(), event.getItemStack(), player.tickCount + event.getPartialTick(), level);
    }

    /** Eased over the first eight ticks of the gathering, about as long as the body takes to get the sword up. */
    private static float raise(float age) {
        float t = Mth.clamp(age / 8.0F, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    /** One item's surface as the renderer sent it, already in camera space. */
    static final class Shape implements VertexConsumer {
        /** Per vertex: x, y, z, u, v and the normal. */
        private static final int STRIDE = 8;
        private static final Map<RenderType, Boolean> GLINTS = new WeakHashMap<>();
        private static @Nullable Shape spare;
        private float[] vertices = new float[256 * STRIDE];
        private int count;
        /** Where the vertex being written starts. */
        private int current;
        // For each vertex its corner, and for each corner its place and direction. The table finds a corner by its place.
        private int[] corners = {}, table = {};
        private long[] places = {};
        private float[] directions = {};
        private static final VertexConsumer NOTHING = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        /** An empty shape, for one {@link #draw}. The last one is used again unless it is still being filled. */
        static Shape start() {
            Shape shape = spare == null ? new Shape() : spare;
            spare = null;
            shape.count = shape.current = 0;
            return shape;
        }

        /** The enchantment glint is the same surface again and would double every vertex. */
        MultiBufferSource collector() {
            return type -> GLINTS.computeIfAbsent(type, any -> any.toString().contains("glint")) ? NOTHING : this;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            current = count++ * STRIDE;
            if (current == vertices.length) vertices = Arrays.copyOf(vertices, current * 2);
            vertices[current] = x;
            vertices[current + 1] = y;
            vertices[current + 2] = z;
            Arrays.fill(vertices, current + 3, current + STRIDE, 0.0F);
            return this;
        }
        @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) { return this; }
        @Override public VertexConsumer setUv(float u, float v) {
            vertices[current + 3] = u;
            vertices[current + 4] = v;
            return this;
        }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) {
            vertices[current + 5] = x;
            vertices[current + 6] = y;
            vertices[current + 7] = z;
            return this;
        }

        void draw(MultiBufferSource buffers, ItemStack stack, float time, float level) {
            if (count > 0 && !flat(buffers, stack, time, level)) solid(buffers, time, level);
            spare = this;
        }

        private void solid(MultiBufferSource buffers, float time, float level) {
            join();
            for (int shell = 0; shell < THICKNESS.length; shell++) {
                VertexConsumer out = buffers.getBuffer(AuraLayer.bladeType(shell));
                int colour = AuraLayer.colour(Math.min(1.0F, level * WEIGHTS[shell]));
                float u = (time * 0.0013F + shell * 0.31F) % 1.0F, v = (time * (0.018F + 0.006F * shell) + shell * 0.17F) % 1.0F;
                // Each face the other way round, to be seen from the inside like the body's shells. Its first and third
                // corner stay in place, so it is still split along the same diagonal.
                for (int vertex = 0, end = count / 4 * 4; vertex < end; vertex++) {
                    push(out, switch (vertex % 4) {
                        case 1 -> vertex + 2;
                        case 3 -> vertex - 2;
                        default -> vertex;
                    }, THICKNESS[shell], time, colour, u, v);
                }
            }
        }

        private void push(VertexConsumer out, int vertex, float thickness, float time, int colour, float u, float v) {
            int at = vertex * STRIDE, direction = corners[vertex] * 3;
            float x = vertices[at], y = vertices[at + 1], z = vertices[at + 2];
            float waver = 1.0F + 0.3F * (float) Math.sin(time * 0.37F + (x + y * 1.7F + z) * 23.0F);
            float push = thickness * waver;
            AuraLayer.vertex(out, x + directions[direction] * push, y + directions[direction + 1] * push, z + directions[direction + 2] * push,
                    colour, vertices[at + 3] * 16.0F + u, vertices[at + 4] * 16.0F + v);
        }

        /** Faces meeting at a corner share one direction, so the pushed-out shape stays closed. */
        private void join() {
            int slots = Integer.highestOneBit(count) * 4, found = 0;
            if (table.length < slots) table = new int[slots];
            else Arrays.fill(table, 0, slots, 0);
            if (corners.length < count) {
                corners = new int[slots];
                places = new long[slots];
                directions = new float[slots * 3];
            }
            for (int vertex = 0; vertex < count; vertex++) {
                int at = vertex * STRIDE;
                long place = place(at);
                int slot = (int) (place * 0x9E3779B97F4A7C15L >>> 32) & slots - 1;
                // The table holds each corner's number plus one; zero is a free slot.
                while (table[slot] != 0 && places[table[slot] - 1] != place) slot = slot + 1 & slots - 1;
                if (table[slot] == 0) {
                    places[found] = place;
                    Arrays.fill(directions, found * 3, found * 3 + 3, 0.0F);
                    table[slot] = ++found;
                }
                int corner = table[slot] - 1;
                corners[vertex] = corner;
                for (int axis = 0; axis < 3; axis++) directions[corner * 3 + axis] += vertices[at + 5 + axis];
            }
            for (int at = 0; at < found * 3; at += 3) {
                float x = directions[at], y = directions[at + 1], z = directions[at + 2];
                float length = (float) Math.sqrt(x * x + y * y + z * z);
                if (length < 1.0E-4F) continue;
                directions[at] = x / length;
                directions[at + 1] = y / length;
                directions[at + 2] = z / length;
            }
        }

        /** A generated item model is one see-through square each way, and the sword is only in its alpha. So the glow is the transparent pixels just around the opaque ones. */
        private boolean flat(MultiBufferSource buffers, ItemStack stack, float time, float level) {
            int face = largestFace();
            if (face < 0) return false;
            // Keep the established sprite lookup for generated items, including third-party models.
            @SuppressWarnings("deprecation")
            TextureAtlasSprite sprite = Minecraft.getInstance().getItemRenderer().getModel(stack, null, null, 0).getParticleIcon();
            byte[] rings = RINGS.computeIfAbsent(sprite, AuraBlade::rings);
            int width = sprite.contents().width(), height = sprite.contents().height();
            int origin = -1, across = -1, down = -1;
            for (int corner = face; corner < face + 4 * STRIDE; corner += STRIDE) {
                float s = (vertices[corner + 3] - sprite.getU0()) / (sprite.getU1() - sprite.getU0()), t = (vertices[corner + 4] - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
                if (s < 0.5F && t < 0.5F) origin = corner;
                else if (s >= 0.5F && t < 0.5F) across = corner;
                else if (s < 0.5F) down = corner;
            }
            if (origin < 0 || across < 0 || down < 0) return false;
            VertexConsumer out = buffers.getBuffer(AuraLayer.ribbonType());
            float u = (time * 0.0013F) % 1.0F, v = (time * 0.02F) % 1.0F;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int ring = rings[y * width + x];
                    if (ring == 0) continue;
                    float flicker = 0.75F + 0.25F * (float) Math.sin(time * 0.43F + (x * 7 + y * 13));
                    float strength = Math.min(1.0F, level * flicker * (ring == 1 ? 0.8F : 0.35F));
                    pixel(out, origin, across, down, (float) x / width, (float) y / height, 1.0F / width, 1.0F / height, AuraLayer.colour(strength), u, v);
                }
            }
            return true;
        }

        /** Where the one huge face among thin side strips starts, which only a flat item has; or -1. */
        private int largestFace() {
            float largest = 0.0F, smallest = Float.MAX_VALUE;
            int best = -1;
            for (int face = 0; face + 4 * STRIDE <= count * STRIDE; face += 4 * STRIDE) {
                float one = distance(face, face + STRIDE), two = distance(face, face + 3 * STRIDE), size = Math.min(one, two);
                if (size > largest) {
                    largest = size;
                    best = face;
                }
                if (size > 1.0E-5F) smallest = Math.min(smallest, size);
            }
            return best >= 0 && largest > smallest * 6.0F ? best : -1;
        }

        private float distance(int a, int b) {
            float x = vertices[a] - vertices[b], y = vertices[a + 1] - vertices[b + 1], z = vertices[a + 2] - vertices[b + 2];
            return (float) Math.sqrt(x * x + y * y + z * z);
        }

        private void pixel(VertexConsumer out, int origin, int across, int down, float s, float t, float ds, float dt, int colour, float u, float v) {
            for (int corner = 0; corner < 4; corner++) {
                float cs = s + (corner == 1 || corner == 2 ? ds : 0.0F), ct = t + (corner >= 2 ? dt : 0.0F);
                float x = vertices[origin] + (vertices[across] - vertices[origin]) * cs + (vertices[down] - vertices[origin]) * ct;
                float y = vertices[origin + 1] + (vertices[across + 1] - vertices[origin + 1]) * cs + (vertices[down + 1] - vertices[origin + 1]) * ct;
                float z = vertices[origin + 2] + (vertices[across + 2] - vertices[origin + 2]) * cs + (vertices[down + 2] - vertices[origin + 2]) * ct;
                AuraLayer.vertex(out, x, y, z, colour, cs + u, ct + v);
            }
        }

        private long place(int at) {
            long x = Math.round(vertices[at] * 4000.0F) & 0x1FFFFF;
            long y = Math.round(vertices[at + 1] * 4000.0F) & 0x1FFFFF;
            long z = Math.round(vertices[at + 2] * 4000.0F) & 0x1FFFFF;
            return x << 42 | y << 21 | z;
        }
    }

    private AuraBlade() {}
}
