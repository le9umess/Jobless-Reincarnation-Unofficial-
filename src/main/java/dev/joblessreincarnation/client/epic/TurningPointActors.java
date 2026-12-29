package dev.joblessreincarnation.client.epic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.turn.TurningPointClient;
import dev.joblessreincarnation.network.TurningPointPayload;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.gameasset.Armatures;

/** Isolated body pass for the outside cue. No live actor, animator, clock or camera ownership. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class TurningPointActors {
    private static final String GUARD = "ghislaine_roa_epic";
    private static final String VISITOR = "arumanfi_epic";
    private static final String COMPANION = "eris_roa_12_epic";
    private static Cast cast;
    private static UUID unavailable;

    private TurningPointActors() {}

    /** One world-space contact shared with the optional spark, not a hit or a sound event. */
    public static Vec3 clashPoint(TurningPointPayload cue) {
        return Vec3.atBottomCenterOf(cue.guard()).lerp(Vec3.atBottomCenterOf(cue.performer()), .5).add(0, 1.38, 0);
    }

    @SubscribeEvent
    private static void draw(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var frame = TurningPointClient.frame(event.getPartialTick().getGameTimeDeltaPartialTick(false));
        if (frame == null || frame.cue().stage() != TurningPointPayload.Stage.OUTSIDE ||
                mc.level == null || mc.player == null || mc.player.level() != mc.level ||
                !mc.player.isAlive() || frame.age() < 0 ||
                frame.age() >= frame.cue().duration()) {
            release();
            return;
        }
        if (event.getCamera().getEntity() != mc.player) return;
        var cue = frame.cue();
        if (cue.session().equals(unavailable)) return;
        unavailable = null; // A new server-issued scene can retry after a provisional mesh failed.
        try {
            if (cast == null) {
                cast = new Cast();
                cast.load(mc);
            }
            // A provisional mesh may pass JSON loading but fail when EF first skins it.
            cast.draw(mc, event.getPoseStack(), event.getCamera().getPosition(), cue, frame.age());
        } catch (IOException | RuntimeException ex) {
            release();
            unavailable = cue.session();
            LogUtils.getLogger().warn("Outside cast unavailable for this scene", ex);
        }
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) { release(); }

    @EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
    static final class Reload {
        @SubscribeEvent
        private static void listen(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> release());
        }
    }

    private static void release() {
        Cast old = cast;
        cast = null;
        unavailable = null;
        if (old != null) old.close();
    }

    private record Body(SkinnedMesh mesh, Armature rig, RenderType skin, float scale) {
        private void draw(PoseStack poses, MultiBufferSource buffers, int light) {
            mesh.initialize();
            mesh.draw(poses, buffers, skin, light, 1, 1, 1, 1, OverlayTexture.NO_OVERLAY, rig, rig.getPoseMatrices());
        }

        /** Same hand-space conversion as NpcHeldPropPose. Source points are in the EF bind pose. */
        private Vec3 hand(float x, float y, float z) {
            var hand = rig.searchJointByName("Hand_R");
            var local = OpenMatrix4f.transform3v(hand.getToOrigin(), new Vec3f(x, y, z), null);
            var point = OpenMatrix4f.transform3v(rig.getPoseMatrices()[hand.getId()], local, null);
            return new Vec3(point.x, point.y, point.z);
        }
    }

    private static final class Cast implements AutoCloseable {
        private final List<SkinnedMesh> owned = new ArrayList<>(4);
        private final ByteBufferBuilder storage = new ByteBufferBuilder(256 * 1024);
        private final MultiBufferSource.BufferSource buffers = MultiBufferSource.immediate(storage);
        private Body eris, guard, visitor, blade;
        private Vec3 contactLocal;

        private static ResourceLocation file(String name) {
            return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "animmodels/entity/" + name + ".json");
        }

        private JsonObject read(Minecraft mc, String name) throws IOException {
            var resources = mc.getResourceManager();
            if (resources.getResource(NpcEyes.openSkin(name)).isEmpty()) throw new IOException("Missing skin " + name);
            try (var stream = resources.openAsReader(file(name))) {
                var data = JsonParser.parseReader(stream).getAsJsonObject();
                if (data.has("parent")) throw new IOException("Expected a standalone cast mesh " + name);
                return data;
            }
        }

        // MeshAccessor.create writes to EF's global name table. Load our own copies instead.
        private Body part(String name, JsonObject json, float scale) {
            var mesh = new JsonAssetLoader(json, file(name)).loadSkinnedMesh(SkinnedMesh::new);
            owned.add(mesh);
            var rig = Armatures.BIPED.get().deepCopy();
            rig.setPose(new Pose());
            return new Body(mesh, rig, RenderType.entityCutoutNoCull(NpcEyes.openSkin(name)), scale);
        }

        private void load(Minecraft mc) throws IOException {
            // Look up the optional-in-development visitor first. Never initialise partial stand-ins.
            var guest = read(mc, VISITOR);
            if (!guest.getAsJsonObject("vertices").getAsJsonObject("parts").has("dagger"))
                throw new IOException("Visitor mesh has no right-hand dagger");
            var body = read(mc, GUARD);
            // The two authored groups are normally belted to Torso. Separate them in *our* decoded copy only.
            var weapon = body.deepCopy();
            var groups = body.getAsJsonObject("vertices").getAsJsonObject("parts");
            var onlySword = new JsonObject();
            for (String key : List.of("sword", "swordHilt")) {
                if (!groups.has(key)) throw new IOException("Missing guard group " + key);
                onlySword.add(key, groups.remove(key));
            }
            weapon.getAsJsonObject("vertices").add("parts", onlySword);
            guard = part(GUARD, body, 1.05f);
            blade = part(GUARD, weapon, guard.scale);
            eris = part(COMPANION, read(mc, COMPANION), .796875f);
            visitor = part(VISITOR, guest, 1.003125f);
            // A fixed contact pose, evaluated even when the first visible frame is mid-scene.
            visitor.rig.setPose(TurningPointBlocking.visitorPose(TurningPointBlocking.CLASH));
            // 07's blade axis at 8.3 px from the grip, inside the main edge. JSON (X,Y,Z) -> EF (X,Z,-Y).
            float d = 8.3f;
            contactLocal = visitor.hand((4.91f + d*.4183022254f)/16,
                    (13.14f - d*.4539904997f)/16, -d*.7867120658f/16).scale(visitor.scale);
        }

        private void draw(Minecraft mc, PoseStack stack, Vec3 eye, TurningPointPayload cue, float age) {
            var scene = new TurningPointBlocking(cue, age, contactLocal);
            try {
                drawBody(mc, stack, eye, eris, scene.companion(), scene);
                drawBody(mc, stack, eye, guard, scene.guard(), scene);
                if (scene.visitorVisible()) drawBody(mc, stack, eye, visitor, scene.visitor(), scene);
            } finally {
                buffers.endBatch();
            }
        }

        private void drawBody(Minecraft mc, PoseStack stack, Vec3 eye, Body actor,
                              TurningPointBlocking.Placement where, TurningPointBlocking scene) {
            Vec3 feet = where.feet();
            var sample = BlockPos.containing(feet.x, feet.y + 1, feet.z);
            if (mc.level.getChunkSource().getChunkNow(sample.getX() >> 4, sample.getZ() >> 4) == null) return;
            int light = LevelRenderer.getLightColor(mc.level, sample);
            stack.pushPose();
            try {
                stack.translate(feet.x - eye.x, feet.y - eye.y, feet.z - eye.z);
                stack.mulPose(Axis.YP.rotation(where.yaw()));
                stack.scale(actor.scale, actor.scale, actor.scale);
                actor.rig.setPose(where.pose());
                actor.draw(stack, buffers, light);
                if (actor == guard) {
                    Vec3 grip = actor.hand(4.68f/16, 13.35f/16, 0);
                    Vector3f axis = scene.bladeDirection(where, grip.scale(actor.scale)).toVector3f();
                    stack.translate(grip.x, grip.y, grip.z);
                    // Centre of the existing hilt and the hilt-to-tip unit vector, in EF coordinates.
                    stack.mulPose(new Quaternionf().rotationTo(new Vector3f(-.079826f, -.819152f, .567995f), axis));
                    stack.translate(.260767, -.839415, -.336951);
                    blade.draw(stack, buffers, light);
                }
            } finally {
                stack.popPose();
            }
        }

        @Override public void close() {
            for (var mesh : owned) {
                try {
                    mesh.destroy();
                } catch (RuntimeException ex) {
                    LogUtils.getLogger().warn("Failed to release an outside cast mesh", ex);
                }
            }
            owned.clear();
            storage.close();
        }
    }
}
