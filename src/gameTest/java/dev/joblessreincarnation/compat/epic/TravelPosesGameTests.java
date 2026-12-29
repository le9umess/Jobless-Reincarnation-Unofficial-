package dev.joblessreincarnation.compat.epic;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.gameasset.Armatures;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TravelPosesGameTests {
    private TravelPosesGameTests() {}

    private static Pose atZero(String path) {
        var clip = AnimationManager.<StaticAnimation>byKey(
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path));
        if (clip == null || clip.get() == null) throw new IllegalStateException("Missing EF clip: " + path);
        return clip.get().getRawPose(0);
    }

    private static Vector3f vector(Vec3f p) {
        return new Vector3f(p.x, p.y, p.z);
    }

    private static Vector3f point(Armature rig, String joint, float x, float y, float z) {
        return vector(TravelPoses.point(rig, joint, x / 16, y / 16, z / 16));
    }

    private static JsonObject asset(String path) throws IOException {
        String id = JoblessReincarnation.MOD_ID;
        var file = ModList.get().getModFileById(id).getFile().findResource("assets/" + id + "/" + path + ".json");
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private static JsonArray values(JsonObject mesh, String key) {
        return mesh.getAsJsonObject(key).getAsJsonArray("array");
    }

    /** Read the same indexed positions and weights without loading EF's client-only SkinnedMesh.
     * EF's skin matrices already contain inverse bind. The JSON positions are Z-up. */
    private static float bottom(Armature rig, Pose pose, JsonObject mesh) {
        var skin = rig.getPoseAsTransformMatrix(pose, true);
        var counts = values(mesh, "vcounts");
        var indices = values(mesh, "vindices");
        var weights = values(mesh, "weights");
        var positions = values(mesh, "positions");
        float low = Float.POSITIVE_INFINITY;
        int cursor = 0;
        for (int i = 0; i < counts.size(); i++) {
            var pos = new Vec3f(positions.get(i*3).getAsFloat(), positions.get(i*3+2).getAsFloat(),
                    -positions.get(i*3+1).getAsFloat());
            float y = 0;
            for (int j = 0; j < counts.get(i).getAsInt(); j++) {
                int bone = indices.get(cursor++).getAsInt();
                float weight = weights.get(indices.get(cursor++).getAsInt()).getAsFloat();
                y += weight * OpenMatrix4f.transform3v(skin[bone], pos, null).y;
            }
            low = Math.min(low, y);
        }
        return low;
    }

    @GameTest(template = "empty", batch = "travelPoses")
    public static void seatedBootStandingPalmAndThrustStayInFront(GameTestHelper h) throws IOException {
        Armature rig = Armatures.BIPED.get().deepCopy();
        Pose idle = atZero("v02/paul/idle");
        var seated = TravelPoses.ruijerd(rig, idle, 0, 0);
        rig.setPose(seated.pose());
        var boot = point(rig,"Leg_R",2,0,0);
        h.assertTrue(boot.z < -.60F && boot.z > -.82F, "Seated right sole in front: " + boot);
        float low = bottom(rig, seated.pose(), asset("animmodels/entity/ruijerd_epic").getAsJsonObject("vertices"));
        float lift = seated.lift(low);
        h.assertTrue(low > .1F && Math.abs(low + lift) < .0001F, "Seated mesh grounded: " + low);
        var laid = TravelPoses.spear(rig,seated,lift).transformPosition(new Vector3f());
        h.assertTrue(laid.y > 0 && laid.y < .15F && laid.z < 0, "Spear alongside seated actor");
        var standing = TravelPoses.ruijerd(rig, idle, 1, 0);
        rig.setPose(standing.pose());
        var palm = vector(TravelPoses.ruijerdPalm(rig));
        h.assertTrue(palm.z < -.08F && standing.floorWeight() == 0, "Standing grip in front: " + palm);
        var thrust = TravelPoses.ruijerd(rig, idle, 1, .47F);
        rig.setPose(thrust.pose());
        var out = vector(TravelPoses.ruijerdPalm(rig));
        var grip = TravelPoses.spear(rig, thrust, 0).transformPosition(new Vector3f());
        h.assertTrue(out.z < palm.z - .25F && out.distance(grip) < .0001F, "Spear thrust follows hand: " + out);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "travelPoses")
    public static void erisRollsFromHerSideToSeatedThenStanding(GameTestHelper h) throws IOException {
        Armature rig = Armatures.BIPED.get().deepCopy();
        Pose standing = atZero("roa/v002/eris/roa_first_meeting");
        var inner = asset("animmodels/entity/eris_travel_inner_epic").getAsJsonObject("vertices");
        float last = Float.NEGATIVE_INFINITY;
        for (float t : new float[] {0, .45F, 16F / 24, 1}) {
            var frame = TravelPoses.wake(rig, standing, t);
            rig.setPose(frame.pose());
            float low = bottom(rig, frame.pose(), inner);
            float lift = frame.lift(low);
            var head = point(rig, "Head", 0, 28, 0).add(frame.x(), lift, 0);
            var foot = point(rig, "Leg_R", 2, 0, 0).add(frame.x(), lift, 0);
            h.assertTrue(Float.isFinite(low) && (t == 1 ? lift == 0 : Math.abs(low + lift) < .0001F),
                    "Wake support at " + t + ": " + low);
            if (t == 0) {
                h.assertTrue(frame.x() == .34F && head.x < -.25F && foot.x > .25F,
                        "Lying on correct side: " + head + " / " + foot);
            } else {
                h.assertTrue(frame.x() == 0 && head.y > foot.y && head.y > last, "Rise height at " + t + ": " + head);
                if (t == .45F) h.assertTrue(foot.z < -.60F, "Eris seated boot faces forward");
            }
            last = head.y;
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "travelPoses")
    public static void villageGripAndPortraitUseTheSameBipedAnchors(GameTestHelper h) {
        Armature rig = Armatures.BIPED.get().deepCopy();
        for (boolean cane : new boolean[]{false,true}) {
            rig.setPose(TravelPoses.migurd(rig,new Pose(),true,false,0,0));
            var hand = vector(TravelPoses.migurdPalm(rig));
            var grip = new Vector3f(.5F,.5F + (cane ? 1.72868332F : 1.41868332F) / 16,.5F);
            var prop = TravelPoses.held(rig,cane,false).transformPosition(grip);
            h.assertTrue(hand.distance(6.33610F / 16,14.36542F / 16,-3.67398F / 16) < .003F
                    && hand.distance(prop) < .0001F, "R1 hand and R2 grip in world and portrait: " + hand);
            rig.setPose(TravelPoses.migurd(rig,new Pose(),true,false,1,0));
            var raised = vector(TravelPoses.migurdPalm(rig));
            h.assertTrue(raised.y > hand.y && raised.z < hand.z, "Walking grip lifted forward");
        }
        rig.setPose(TravelPoses.migurd(rig,new Pose(),true,true,0,0));
        var blade = TravelPoses.held(rig,false,true).transformPosition(new Vector3f(.5F));
        h.assertTrue(blade.distance(6.13359F / 16,15.88295F / 16,-5.54306F / 16) < .003F
                && blade.distance(vector(TravelPoses.migurdPalm(rig))) < .0001F, "Offered knife: " + blade);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "travelPoses")
    public static void foreheadDropsForwardButSkyLookGoesUp(GameTestHelper h) {
        Armature rig = Armatures.BIPED.get().deepCopy();
        rig.setPose(TravelPoses.migurd(rig,new Pose(),false,false,0,0));
        var neutral = point(rig,"Head",0,30,-3);
        for (float pitch : new float[]{1,3,6}) {
            rig.setPose(TravelPoses.migurd(rig,new Pose(),false,false,0,pitch));
            var nod = point(rig,"Head",0,30,-3);
            h.assertTrue(nod.y < neutral.y && nod.z < neutral.z, "Girl nod " + pitch + ": " + nod);
        }
        rig.setPose(TravelPoses.guard(rig,false));
        var boar = point(rig,"Head",0,30,-3);
        h.assertTrue(boar.y < neutral.y && boar.z < neutral.z, "Boar looks down: " + boar);
        for (float pitch : new float[]{21,-15}) {
            var body = new Pose();
            body.putJointData("Head",JointTransform.rotation(new Quaternionf()));
            TravelPoses.pitch(body,"Head",pitch);
            rig.setPose(body);
            var look = point(rig,"Head",0,30,-3);
            h.assertTrue((look.y-neutral.y)*pitch > 0 && (look.z-neutral.z)*pitch > 0,
                    "Look up at the sky then duck: " + pitch + " / " + look);
        }
        h.succeed();
    }

    /** R3 glove bottom rectangle in the authored bind mesh, not the wrist joint origin.
     * Compare each cap/knob corner to its nearest point on the finite, posed glove face. */
    @GameTest(template = "empty", batch = "travelPoses")
    public static void serpentGloveTouchesTheFixedHilt(GameTestHelper h) throws IOException {
        Armature rig = Armatures.BIPED.get().deepCopy();
        rig.setPose(TravelPoses.guard(rig,true));
        var palm = point(rig,"Hand_R",6.24F,12.12F,0);
        h.assertTrue(palm.z < -.16F && palm.z > -.26F, "Serpent palm on front side: " + palm);
        var corner = point(rig,"Hand_R",4.165F,12.12F,-2.16F);
        var width = point(rig,"Hand_R",7.755F,12.12F,-2.16F).sub(corner);
        var depth = point(rig,"Hand_R",4.165F,12.12F,1.78F).sub(corner);
        float scale = 1.015F;
        Matrix4f sheath = TravelPoses.scabbard(scale);
        var elements = asset("models/npc/pass_scabbard").getAsJsonArray("elements");
        float nearest = Float.POSITIVE_INFINITY;
        for (int i = 0; i < 2; i++) {
            var piece = elements.get(i).getAsJsonObject();
            h.assertTrue(piece.get("name").getAsString().equals(i == 0 ? "cap_0" : "knob_1"), "R3 hilt");
            for (int bits = 0; bits < 8; bits++) {
                var vertex = new Vector3f();
                for (int axis = 0; axis < 3; axis++) {
                    JsonArray bound = piece.getAsJsonArray((bits & 1 << axis) == 0 ? "from" : "to");
                    vertex.setComponent(axis, bound.get(axis).getAsFloat() / 16);
                }
                sheath.transformPosition(vertex);
                var delta = new Vector3f(vertex).sub(corner);
                var glove = new Vector3f(corner)
                        .fma(Math.clamp(delta.dot(width) / width.lengthSquared(), 0F, 1F), width)
                        .fma(Math.clamp(delta.dot(depth) / depth.lengthSquared(), 0F, 1F), depth);
                nearest = Math.min(nearest, vertex.distance(glove) * scale);
            }
        }
        h.assertTrue(nearest < .05F, "R3 glove to scabbard, in blocks: " + nearest);
        h.succeed();
    }

    /** Use all authored tracks even when a dedicated server prunes non-combat animation channels. */
    @GameTest(template = "empty", batch = "travelPoses")
    public static void thrustTailClearsThePosedTorsoAtPeak(GameTestHelper h) throws Exception {
        String path = "v02/paul/idle";
        String file = "animmodels/animations/" + path;
        var clip = AnimationManager.<StaticAnimation>byKey(
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path));
        var reader = new JsonAssetLoader(asset(file),
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, file + ".json"));
        var full = reader.loadAllJointsClipForAnimation(clip.get());
        h.assertTrue(full.getJointTransforms().size() == 20, "Full idle skeleton");
        full.bakeKeyframes();
        Armature rig = Armatures.BIPED.get().deepCopy();
        float scale = 1.059375F;
        var frame = TravelPoses.ruijerd(rig, full.getPoseInTime(0F), 1, .47F);
        rig.setPose(frame.pose());
        var prop = new Matrix4f().scaling(scale).mul(TravelPoses.spear(rig,frame,0));
        var grip = prop.transformPosition(new Vector3f());
        var palm = vector(TravelPoses.ruijerdPalm(rig)).mul(scale);
        h.assertTrue(grip.distance(palm) < .0001F && frame.reach() == 1, "Peak grip stays attached to Hand_R");

        var body = asset("animmodels/entity/ruijerd_epic").getAsJsonObject("vertices");
        var indexed = skinVertices(rig,frame.pose(),body);
        var torso = values(body.getAsJsonObject("parts"),"torso");
        float torsoRight = Float.NEGATIVE_INFINITY;
        for (int j = 0; j < torso.size(); j += 3)
            torsoRight = Math.max(torsoRight,indexed[torso.get(j).getAsInt()].x * scale);

        // Measure the actual butt face (07 distance.py), not a fixed point guessed from the shaft length.
        var spear = asset("animmodels/entity/ruijerd_spear_epic").getAsJsonObject("vertices");
        var vertices = skinVertices(Armatures.BIPED.get().deepCopy(),new Pose(),spear);
        float low = Float.POSITIVE_INFINITY;
        for (var vertex : vertices) low = Math.min(low,vertex.y);
        int ends = 0;
        var tail = new Vector3f();
        for (var vertex : vertices) {
            if (vertex.y >= low + .00001F) continue;
            tail.add(prop.transformPosition(vertex));
            ends++;
        }
        h.assertTrue(ends == 4 && Float.isFinite(torsoRight), "Real spear end face and torso");
        tail.div((float)ends);
        h.assertTrue(tail.x >= .32F, "Butt centre must clear X=.32 in actor-relative blocks: " + tail);
        // A strict separating plane bounds every point of the tail-to-grip segment and all torso triangles.
        h.assertTrue(Math.min(grip.x,tail.x) > torsoRight && grip.z < tail.z,
                "Forward shaft clear of torso: tail=" + tail + ", grip=" + grip + ", chest X=" + torsoRight);
        h.succeed();
    }

    private static Vector3f[] skinVertices(Armature rig, Pose pose, JsonObject mesh) {
        var skin = rig.getPoseAsTransformMatrix(pose,true);
        var counts = values(mesh,"vcounts");
        var indices = values(mesh,"vindices");
        var weights = values(mesh,"weights");
        var positions = values(mesh,"positions");
        var result = new Vector3f[counts.size()];
        int cursor = 0;
        for (int i = 0; i < counts.size(); i++) {
            int k = 3 * i;
            var p = new Vec3f(positions.get(k).getAsFloat(), positions.get(k+2).getAsFloat(),
                    -positions.get(k+1).getAsFloat());
            var vertex = new Vector3f();
            for (int j = 0; j < counts.get(i).getAsInt(); j++) {
                int joint = indices.get(cursor++).getAsInt();
                float weight = weights.get(indices.get(cursor++).getAsInt()).getAsFloat();
                vertex.fma(weight,vector(OpenMatrix4f.transform3v(skin[joint],p,null)));
            }
            result[i] = vertex;
        }
        return result;
    }
}
