package dev.joblessreincarnation.client.graduation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.shader.EffectBuffers;
import dev.joblessreincarnation.client.shader.EffectGlow;
import dev.joblessreincarnation.client.shader.EffectGlow.Blend;
import dev.joblessreincarnation.client.shader.ShaderPacks;
import dev.joblessreincarnation.client.shader.ShaderPacks.Profile;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.StudentField;
import dev.joblessreincarnation.network.StudentField.ShelterForm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.EnumMap;
import java.util.Map;

/**
 * The examination ground's own sights for everyone nearby: the tutor's earthen dome, drawn from the snapshot
 * without placing any blocks, with the soil and dust it raises, and the ground a fireball left hot.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class GraduationFieldRenderer {
    private static final ResourceLocation DOME_SHEET = texture("effect/graduation/earth_fortress");
    /** The dome's soil and dust at full particle settings; fewer settings spawn them in proportion. */
    private static final int RISE_CHIPS = 12, RISE_DUST = 8, FALL_CHIPS = 16, FALL_DUST = 12, FALL_SPAWN_TICKS = 12;
    private static final int GRAINS_PER_PUFF = 3;
    private static long lastTick = Long.MIN_VALUE;
    /** The ground around the hot spot as it was this tick. */
    private static @Nullable Columns columns;

    /** Runs ahead of the storm, so the ground marks lie under its rain. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    private static void render(RenderLevelStageEvent event) {
        var stage = event.getStage();
        boolean dome = stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES;
        boolean fabulous = Minecraft.useShaderTransparency();
        boolean ground = stage == (fabulous ? RenderLevelStageEvent.Stage.AFTER_PARTICLES
                : RenderLevelStageEvent.Stage.AFTER_WEATHER);
        if (!dome && !ground) return;
        var client = Minecraft.getInstance();
        var scene = nearbyScene(client);
        if (scene == null) return;
        var field = scene.studentField();
        if (field == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if (dome) dome(event, client, field.shelter(), partial);
        else if (field.hotspot() != null) hotspot(event, client, field.hotspot(), partial, fabulous);
    }

    private static @Nullable GraduationScenePayload nearbyScene(Minecraft client) {
        if (client.level == null) return null;
        var scene = GraduationSceneClient.current();
        return scene == null || !GraduationSceneClient.nearby(scene, client) ? null : scene;
    }

    private static Vec3 anchor(StudentField.Shelter shelter) {
        BlockPos ground = shelter.ground();
        return new Vec3(ground.getX() + .5, ground.getY() + 1, ground.getZ() + .5);
    }

    private static void dome(RenderLevelStageEvent event, Minecraft client, StudentField.Shelter shelter,
            float partial) {
        if (shelter.form() == ShelterForm.NONE) return;
        ClientLevel level = client.level;
        Vec3 anchor = anchor(shelter), eye = event.getCamera().getPosition();
        if (!event.getFrustum().isVisible(new AABB(anchor.x - 4.5, anchor.y - 2, anchor.z - 4.5,
                anchor.x + 4.5, anchor.y + 5, anchor.z + 4.5))) return;
        float age = level.getGameTime() - shelter.since() + partial;
        // The open sky over the dome lights it; inside it is only paint.
        int light = LevelRenderer.getLightColor(level, BlockPos.containing(anchor.x, anchor.y + 3.4, anchor.z));
        var buffers = EffectBuffers.immediate();
        var type = RenderType.entityCutoutNoCull(DOME_SHEET);
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(anchor.x - eye.x, anchor.y - eye.y, anchor.z - eye.z);
            var matrix = pose.last();
            VertexConsumer out = buffers.getBuffer(type);
            GraduationFortressMesh.Sink sink = (x, y, z, u, v, nx, ny, nz, shade) -> {
                int grey = (int) (255 * shade);
                out.addVertex(matrix, x, y, z)
                        .setColor(grey, grey, grey, 255)
                        .setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light)
                        .setNormal(matrix, nx, ny, nz);
            };
            switch (shelter.form()) {
                case RISING -> GraduationFortressMesh.rising(age / GraduationFortressMesh.RISE_TICKS, sink);
                case UP -> GraduationFortressMesh.standing(sink);
                case COLLAPSING -> GraduationFortressMesh.collapsing(age / GraduationFortressMesh.COLLAPSE_TICKS, sink);
                case NONE -> { }
            }
            buffers.endBatch(type);
        } finally {
            pose.popPose();
        }
    }

    private static void hotspot(RenderLevelStageEvent event, Minecraft client, StudentField.Hotspot hot,
            float partial, boolean fabulous) {
        ClientLevel level = client.level;
        float remaining = hot.expiresAt() - level.getGameTime() - partial;
        if (remaining <= 0) return;
        BlockPos block = hot.ground();
        if (!level.hasChunkAt(block)) return;
        double surface = surfaceOf(level, block);
        Vec3 centre = new Vec3(block.getX() + .5, surface, block.getZ() + .5), eye = event.getCamera().getPosition();
        float reach = GraduationHotspotShape.RING_HALF;
        if (!event.getFrustum().isVisible(new AABB(centre.x - reach, centre.y - 2.5, centre.z - reach,
                centre.x + reach, centre.y + 3.5, centre.z + reach))) return;
        float strength = GraduationHotspotShape.strength(GraduationStormCasting.HOT_TICKS - remaining, remaining);
        if (columns == null || !columns.centre.equals(centre)) columns = new Columns(level, centre);
        var tops = columns;
        var buffers = EffectBuffers.immediate();
        var types = HotTypes.current();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(centre.x - eye.x, centre.y - eye.y, centre.z - eye.z);
            var matrix = pose.last().pose();
            int burnLight = LevelRenderer.getLightColor(level, block.above());
            // As in the previews: the dull light, its brighter heart, the ring at three blocks, then the burn.
            tops.cover(buffers.getBuffer(types.glow), matrix, GraduationHotspotShape.GLOW_HALF, .014f,
                    0xB04812, .75f * strength, LightTexture.FULL_BRIGHT, false);
            tops.cover(buffers.getBuffer(types.heart), matrix, GraduationHotspotShape.GLOW_HALF, .016f,
                    0x601E00, .5f * strength, LightTexture.FULL_BRIGHT, true);
            tops.cover(buffers.getBuffer(types.ring), matrix, GraduationHotspotShape.RING_HALF, .018f,
                    0xD6681E, .55f * strength, LightTexture.FULL_BRIGHT, false);
            tops.cover(buffers.getBuffer(types.scorch), matrix, GraduationHotspotShape.SCORCH_HALF, .02f,
                    0xFFFFFF, .72f * strength, burnLight, false);
            buffers.endBatch(types.glow);
            buffers.endBatch(types.heart);
            buffers.endBatch(types.ring);
            buffers.endBatch(types.scorch);
            if (client.options.particles().get() != ParticleStatus.MINIMAL) {
                VertexConsumer haze = buffers.getBuffer(types.haze);
                GraduationHotspotShape.drawWisps(GraduationHotspotShape.wisps(block.asLong() ^ hot.expiresAt()),
                        level.getGameTime() + partial, strength, eye.x - centre.x, eye.z - centre.z,
                        (x, y, z, red, green, blue, alpha) -> EffectGlow.vertex(haze, matrix, x, y, z,
                                red, green, blue, (int) (255 * alpha)));
                buffers.endBatch(types.haze);
            }
        } finally {
            pose.popPose();
            // The Fast/Fancy weather pass runs with depth writes off; leave it so for what follows.
            if (!fabulous) RenderSystem.depthMask(false);
        }
    }

    private static double surfaceOf(ClientLevel level, BlockPos block) {
        var shape = level.getBlockState(block).getCollisionShape(level, block);
        return block.getY() + (shape.isEmpty() ? 1 : shape.max(Direction.Axis.Y));
    }

    /** The tops of the ground columns around the hot spot, so its marks step with the terrain. */
    private static final class Columns {
        private static final int SPAN = 8;
        private final double[] tops = new double[SPAN * SPAN];
        private final int firstX, firstZ;
        private final Vec3 centre;

        Columns(ClientLevel level, Vec3 centre) {
            this.centre = centre;
            firstX = Mth.floor(centre.x - GraduationHotspotShape.RING_HALF);
            firstZ = Mth.floor(centre.z - GraduationHotspotShape.RING_HALF);
            var pos = new BlockPos.MutableBlockPos();
            for (int i = 0; i < SPAN; i++) {
                for (int j = 0; j < SPAN; j++) tops[i * SPAN + j] = top(level, pos, firstX + i, firstZ + j, centre.y);
            }
        }

        /** The ground within a block or so above and two below the hot surface, or NaN. */
        private static double top(ClientLevel level, BlockPos.MutableBlockPos pos, int x, int z, double near) {
            for (int y = Mth.floor(near + .5); y >= Mth.floor(near - 2); y--) {
                pos.set(x, y, z);
                var state = level.getBlockState(pos);
                if (!state.getFluidState().isEmpty()) return Double.NaN;
                var shape = state.getCollisionShape(level, pos);
                if (shape.isEmpty()) continue;
                double top = y + shape.max(Direction.Axis.Y);
                return top <= near + 1.05 ? top : Double.NaN;
            }
            return Double.NaN;
        }

        /** One flat texture of this half-width, cut into a piece on top of each column it covers. */
        void cover(VertexConsumer out, org.joml.Matrix4f matrix, float half, float lift, int tint, float alpha,
                int light, boolean adds) {
            double left = centre.x - half, north = centre.z - half, size = 2 * half;
            for (int i = 0; i < SPAN; i++) {
                double x0 = Math.max(firstX + i, left), x1 = Math.min(firstX + i + 1, left + size);
                if (x1 <= x0) continue;
                for (int j = 0; j < SPAN; j++) {
                    double z0 = Math.max(firstZ + j, north), z1 = Math.min(firstZ + j + 1, north + size);
                    double top = tops[i * SPAN + j];
                    if (z1 <= z0 || Double.isNaN(top)) continue;
                    float y = (float) (top - centre.y) + lift;
                    corner(out, matrix, x0, y, z0, (x0 - left) / size, (z0 - north) / size, tint, alpha, light, adds);
                    corner(out, matrix, x0, y, z1, (x0 - left) / size, (z1 - north) / size, tint, alpha, light, adds);
                    corner(out, matrix, x1, y, z1, (x1 - left) / size, (z1 - north) / size, tint, alpha, light, adds);
                    corner(out, matrix, x1, y, z0, (x1 - left) / size, (z0 - north) / size, tint, alpha, light, adds);
                }
            }
        }

        private void corner(VertexConsumer out, org.joml.Matrix4f matrix, double x, float y, double z, double u,
                double v, int tint, float alpha, int light, boolean adds) {
            float dx = (float) (x - centre.x), dz = (float) (z - centre.z);
            int colour = (int) (255 * alpha) << 24 | tint;
            if (adds) EffectGlow.glow(out, matrix, dx, y, dz, colour, (float) u, (float) v);
            else EffectGlow.lit(out, matrix, dx, y, dz, colour, (float) u, (float) v, light);
        }
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        columns = null;
        var client = Minecraft.getInstance();
        if (client.isPaused()) return;
        var scene = nearbyScene(client);
        var field = scene == null ? null : scene.studentField();
        if (field == null) return;
        long now = client.level.getGameTime();
        if (now == lastTick) return;
        lastTick = now;
        domeDebris(client, field.shelter(), now);
    }

    /** The soil and dust the dome raises as it rises and falls. */
    private static void domeDebris(Minecraft client, StudentField.Shelter shelter, long now) {
        boolean rising = shelter.form() == ShelterForm.RISING;
        if (!rising && shelter.form() != ShelterForm.COLLAPSING) return;
        long age = now - shelter.since();
        Vec3 anchor = anchor(shelter);
        int span = rising ? GraduationFortressMesh.RISE_TICKS : FALL_SPAWN_TICKS;
        if (age < 0 || age >= span
                || client.gameRenderer.getMainCamera().getPosition().distanceToSqr(anchor) > 48 * 48) return;
        var setting = client.options.particles().get();
        int chips = share(scaled(rising ? RISE_CHIPS : FALL_CHIPS, setting), (int) age, span);
        int dust = share(scaled(rising ? RISE_DUST : FALL_DUST, setting), (int) age, span);
        ClientLevel level = client.level;
        RandomSource random = level.random;
        ParticleOptions soil = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COARSE_DIRT.defaultBlockState());
        ParticleOptions haze = new DustParticleOptions(new Vector3f(.56f, .45f, .32f), 2.6f);
        // While rising, soil jumps off the growing lip; collapsing, it all lands at the foot.
        float lip = rising ? GraduationFortressMesh.rimHeight((float) age / GraduationFortressMesh.RISE_TICKS) : .3f;
        float lipRadius = rising
                ? (float) Math.sqrt(Math.max(.25, GraduationFortressMesh.OUTER * GraduationFortressMesh.OUTER - lip * lip))
                : GraduationFortressMesh.OUTER + .15f;
        for (int i = 0; i < chips; i++) {
            double around = random.nextDouble() * Math.PI * 2, cos = Math.cos(around), sin = Math.sin(around);
            double radius = lipRadius + random.nextDouble() * .25;
            level.addParticle(soil, true, anchor.x + cos * radius, anchor.y + lip + random.nextDouble() * .2,
                    anchor.z + sin * radius, cos * .6, rising ? 1.2 : .4, sin * .6);
        }
        for (int i = 0; i < dust; i++) {
            double around = random.nextDouble() * Math.PI * 2, cos = Math.cos(around), sin = Math.sin(around);
            double radius = GraduationFortressMesh.OUTER + .1 + random.nextDouble() * .45;
            for (int grain = 0; grain < GRAINS_PER_PUFF; grain++) {
                level.addParticle(haze, true, anchor.x + cos * radius + (random.nextDouble() - .5) * .5,
                        anchor.y + .1 + random.nextDouble() * (rising ? .3 : .7),
                        anchor.z + sin * radius + (random.nextDouble() - .5) * .5, cos * .4, .2, sin * .4);
            }
        }
    }

    /** Fewer particle settings get a proportional share: half when decreased, a quarter at minimal. */
    static int scaled(int full, ParticleStatus setting) {
        return switch (setting) {
            case ALL -> full;
            case DECREASED -> full / 2;
            case MINIMAL -> full / 4;
        };
    }

    /** This tick's part of a total spread evenly over a number of ticks. */
    static int share(int total, int tick, int ticks) {
        return total * (tick + 1) / ticks - total * tick / ticks;
    }

    private static ResourceLocation texture(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "textures/" + path + ".png");
    }

    /** Translucent marks on the ground, kept apart from the storm's own layers. */
    static final class HotTypes extends RenderType {
        private static final ResourceLocation GLOW_SHEET = texture("particle/spell/glow"),
                RING_SHEET = texture("particle/spell/ring"), SCORCH_SHEET = texture("effect/graduation/scorch");
        private static final Marks VANILLA = new Marks(mark("glow", GLOW_SHEET, TRANSLUCENT_TRANSPARENCY, false),
                mark("heart", GLOW_SHEET, LIGHTNING_TRANSPARENCY, false),
                mark("ring", RING_SHEET, TRANSLUCENT_TRANSPARENCY, false),
                mark("scorch", SCORCH_SHEET, TRANSLUCENT_TRANSPARENCY, true),
                create("jobless_hotspot_haze", DefaultVertexFormat.POSITION_COLOR,
                        VertexFormat.Mode.QUADS, 4096, false, false, CompositeState.builder()
                                .setShaderState(POSITION_COLOR_SHADER)
                                .setCullState(NO_CULL)
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                                .setDepthTestState(LEQUAL_DEPTH_TEST)
                                .setWriteMaskState(COLOR_WRITE)
                                .setOutputState(PARTICLES_TARGET)
                                .createCompositeState(false)));
        private static final Map<Profile, Marks> IN_PACK = new EnumMap<>(Profile.class);

        /** What to draw with this frame. */
        static Marks current() {
            var profile = ShaderPacks.profile();
            return profile == Profile.NONE ? VANILLA : IN_PACK.computeIfAbsent(profile, HotTypes::inPack);
        }

        /** The storm's rules: Complementary shows these colours darker, and the burn keeps its lit type there. */
        private static Marks inPack(Profile profile) {
            boolean complementary = profile == Profile.COMPLEMENTARY;
            return new Marks(EffectGlow.type(VANILLA.glow, GLOW_SHEET, true, Blend.COVER, false, 1),
                    EffectGlow.type(VANILLA.heart, GLOW_SHEET, true, Blend.GLOW, false, 1),
                    EffectGlow.type(VANILLA.ring, RING_SHEET, true, Blend.COVER, false, 1.1f),
                    complementary ? VANILLA.scorch
                            : EffectGlow.type(VANILLA.scorch, SCORCH_SHEET, true, Blend.COVER, false, 1),
                    EffectGlow.type(VANILLA.haze, null, true, Blend.COVER, false, complementary ? .9f : 1));
        }

        private static RenderType mark(String name, ResourceLocation sheet, TransparencyStateShard blend, boolean lit) {
            var state = CompositeState.builder()
                    .setTextureState(new TextureStateShard(sheet, false, false))
                    .setShaderState(lit ? RENDERTYPE_TEXT_SHADER : RENDERTYPE_EYES_SHADER)
                    .setCullState(NO_CULL)
                    .setTransparencyState(blend)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(COLOR_WRITE)
                    .setOutputState(PARTICLES_TARGET);
            if (lit) state.setLightmapState(LIGHTMAP);
            return create("jobless_hotspot_" + name, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                    VertexFormat.Mode.QUADS, 4096, false, false, state.createCompositeState(false));
        }

        private HotTypes() {
            super("jobless_hotspot", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 256, false, false,
                    () -> {}, () -> {});
        }
    }

    record Marks(RenderType glow, RenderType heart, RenderType ring, RenderType scorch, RenderType haze) {}

    private GraduationFieldRenderer() {}
}
