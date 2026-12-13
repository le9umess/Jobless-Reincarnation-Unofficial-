package dev.joblessreincarnation.client.roa.coach;

import com.google.gson.Gson;
import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.Mth;

/** Native model parts baked on resource reload. All pivots use 16 units per block, +Y up, +Z ahead. */
final class RoaCoachModel {
    private static final ResourceLocation MESH = ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "models/entity/roa_coach/coach.mesh");
    private static final Set<Direction> FACES = EnumSet.allOf(Direction.class);

    final ModelPart body;
    final ModelPart lanterns;
    private final ModelPart rear, front, head, tail, driver, frontLeft, frontRight, backLeft, backRight;

    private RoaCoachModel(Spec spec) {
        Map<String, ModelPart> bones = new LinkedHashMap<>();
        spec.bones.forEach((name, bone) -> bones.put(name, bone.bake(spec)));
        lanterns = Objects.requireNonNull(bones.remove("lanterns"));
        body = new ModelPart(List.of(), bones);
        rear = body.getChild("wheel_rear");
        front = body.getChild("wheel_front");
        head = body.getChild("head");
        tail = body.getChild("tail");
        driver = body.getChild("driver");
        frontLeft = body.getChild("front_l");
        frontRight = body.getChild("front_r");
        backLeft = body.getChild("back_l");
        backRight = body.getChild("back_r");
    }

    static RoaCoachModel read(ResourceProvider resources) {
        try (var reader = resources.openAsReader(MESH)) {
            return new RoaCoachModel(new Gson().fromJson(reader, Spec.class));
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Unable to load " + MESH, exception);
        }
    }

    void pose(float blocks, float stride) {
        rear.xRot = blocks * 16.0F / 10.5F;
        front.xRot = blocks * 16.0F / 8.5F;
        float phase = blocks * Mth.TWO_PI / 2.25F;
        // Diagonal pairs, each stance foot rolls through the support phase then rises on the return.
        float swing = Mth.sin(phase) * 0.38F * stride;
        float lift = Mth.cos(phase);
        moveLeg(frontRight, swing, lift, stride);
        moveLeg(backLeft, swing, lift, stride);
        moveLeg(frontLeft, -swing, -lift, stride);
        moveLeg(backRight, -swing, -lift, stride);
        head.xRot = 0.017F * stride * Mth.sin(2 * phase);
        tail.zRot = 0.08F * stride * Mth.sin(phase);
        driver.xRot = 0.022F * stride * Mth.cos(2 * phase);
    }

    private static void moveLeg(ModelPart leg, float swing, float lift, float stride) {
        leg.xRot = swing;
        // Keep the lowest corner of the sloped horseshoe on the road during stance.
        float sin = Mth.sin(swing);
        leg.y = 0.04F + 15.96F * Mth.cos(swing) + 2.3F * Math.abs(sin) + 0.42F * sin
                + 2.1F * stride * Math.max(0, -lift);
    }

    private record Spec(int pixels, int textureWidth, int textureHeight, Map<String, Bone> bones) {}

    private record Bone(float[] pivot, List<Box> cubes) {
        ModelPart bake(Spec spec) {
            List<ModelPart.Cube> fixed = new ArrayList<>();
            Map<String, ModelPart> children = new LinkedHashMap<>();
            float scale = spec.pixels;
            for (Box box : cubes) {
                float x = box.center[0] - pivot[0];
                float y = box.center[1] - pivot[1];
                float z = box.center[2] - pivot[2];
                int[] tex = box.texels;
                float[] size = box.size;
                float[] rot = box.rotation;
                if (rot[0] == 0 && rot[1] == 0 && rot[2] == 0 &&
                        size[0] * scale == tex[0] && size[1] * scale == tex[1] && size[2] * scale == tex[2]) {
                    fixed.add(box.cube(spec, x * scale, y * scale, z * scale));
                } else {
                    // Native box UV uses its dimensions as texel lengths. Retain whole UV islands
                    // on thin straps and rotated members by resizing their nodes after baking.
                    ModelPart part = new ModelPart(List.of(box.cube(spec, 0, 0, 0)), Map.of());
                    part.setPos(x * scale, y * scale, z * scale);
                    part.setRotation(rot[0] * Mth.DEG_TO_RAD, rot[1] * Mth.DEG_TO_RAD, rot[2] * Mth.DEG_TO_RAD);
                    part.xScale = size[0] * scale / tex[0];
                    part.yScale = size[1] * scale / tex[1];
                    part.zScale = size[2] * scale / tex[2];
                    children.put(Integer.toString(children.size()), part);
                }
            }
            ModelPart group = new ModelPart(fixed, children);
            group.setPos(pivot[0], pivot[1], pivot[2]);
            group.xScale = group.yScale = group.zScale = 1.0F / scale;
            return group;
        }
    }

    private record Box(float[] center, float[] size, float[] rotation, int[] uv, int[] texels) {
        ModelPart.Cube cube(Spec spec, float x, float y, float z) {
            return new ModelPart.Cube(uv[0], uv[1],
                    x - texels[0] * 0.5F, y - texels[1] * 0.5F, z - texels[2] * 0.5F,
                    texels[0], texels[1], texels[2], 0, 0, 0, false,
                    spec.textureWidth, spec.textureHeight, FACES);
        }
    }
}
