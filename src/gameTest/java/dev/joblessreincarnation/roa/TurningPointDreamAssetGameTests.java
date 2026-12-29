package dev.joblessreincarnation.roa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Validates the packaged dream rig and animation using the data contract only. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointDreamAssetGameTests {
    private static final String ROOT = "/assets/jobless_reincarnation/dream/turn_dream";
    private static final int VERTEX_STRIDE = 7;
    private static final float QUATERNION_EPSILON = 0.0001F;

    private record Transform(Vector3f translation, Quaternionf rotation) {}
    private record Bone(int parent, Transform bind) {}
    private record Key(float tick, Transform transform) {}
    private record Rig(List<Bone> bones, Map<String, Integer> names) {
        int index(String name) {
            Integer index = names.get(name);
            require(index != null, "Missing bone " + name);
            return index;
        }
    }

    @GameTest(template = "empty")
    public static void dreamShipsOneCoherentRigAndFiveAnimatedBeats(GameTestHelper h) throws IOException {
        var model = read(ROOT + ".json");
        var animation = read(ROOT + ".animation.json");
        String pose = model.get("pose").getAsString();
        require(("a".equals(pose) || "b".equals(pose)) && pose.equals(animation.get("pose").getAsString()),
                "The packaged model and animation must use the same supported pose");
        require(integer(model.get("version")) == 1 && integer(animation.get("version")) == 1
                && integer(model.get("unitsPerBlock")) == 16, "Dream rig version and units");
        int duration = integer(animation.get("duration"));
        require(duration == 420 && integer(animation.get("tps")) == 20, "The dream runs 420 ticks at 20 TPS");
        checkCuts(animation.getAsJsonArray("cuts"), duration);

        var rig = rig(model.getAsJsonArray("bones"));
        var tracks = tracks(animation.getAsJsonArray("tracks"), rig.bones().size(), duration);
        checkPerformance(rig, tracks);
        h.succeed();
    }

    private static JsonObject read(String path) throws IOException {
        try (var stream = TurningPointDreamAssetGameTests.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("Missing packaged dream resource " + path);
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(stream.readAllBytes()));
            return JsonParser.parseString(text.toString()).getAsJsonObject();
        }
    }

    private static void checkCuts(JsonArray cuts, int duration) {
        require(cuts.size() == 6 && duration == TurningPointScript.duration(Stage.DREAM),
                "Five beats and one final boundary must match the script");
        require(integer(cuts.get(0)) == 0 && integer(cuts.get(5)) == duration
                && TurningPointScript.dreamIndex(duration) == -1, "Cut table begins and ends with the dream");
        for (int beat = 0; beat < 5; beat++) {
            int start = integer(cuts.get(beat));
            int end = integer(cuts.get(beat + 1));
            require(start < end && start == TurningPointScript.dreamStart(beat)
                    && end == TurningPointScript.nextDream(start)
                    && TurningPointScript.dreamIndex(end - 1) == beat,
                    "Script and asset disagree at dream beat " + beat);
        }
    }

    private static Rig rig(JsonArray source) {
        require(source.size() > 0, "A dream rig needs a root");
        var bones = new ArrayList<Bone>();
        var names = new HashMap<String, Integer>();
        for (var entry : source) {
            var bone = entry.getAsJsonObject();
            int index = bones.size();
            String name = bone.get("name").getAsString();
            int parent = integer(bone.get("parent"));
            require(!name.isBlank() && names.putIfAbsent(name, index) == null, "Duplicate or empty bone name " + name);
            require(index == 0 ? "root".equals(name) && parent == -1 : parent >= 0 && parent < index,
                    "A parent must precede its child " + name);
            var vertices = bone.getAsJsonArray("vertices");
            var triangles = bone.getAsJsonArray("triangles");
            checkMesh(vertices, triangles, name);
            if ("head".equals(name) || "palm.R".equals(name) || "palm.L".equals(name)) {
                require(triangles.size() > 0, "Missing visible geometry for " + name);
            }
            bones.add(new Bone(parent, transform(bone.getAsJsonArray("bind"), 0)));
        }
        return new Rig(bones, names);
    }

    private static void checkMesh(JsonArray vertices, JsonArray triangles, String bone) {
        require(vertices.size() % VERTEX_STRIDE == 0 && triangles.size() % 3 == 0
                && (vertices.size() == 0) == (triangles.size() == 0), "Mesh array layout for " + bone);
        for (var value : vertices) number(value);
        int count = vertices.size() / VERTEX_STRIDE;
        for (int i = 0; i < triangles.size(); i += 3) {
            int a = integer(triangles.get(i));
            int b = integer(triangles.get(i + 1));
            int c = integer(triangles.get(i + 2));
            require(a >= 0 && a < count && b >= 0 && b < count && c >= 0 && c < count
                    && a != b && a != c && b != c, "Invalid triangle " + (i / 3) + " for " + bone);
        }
    }

    private static Map<Integer, List<Key>> tracks(JsonArray source, int boneCount, int duration) {
        var tracks = new HashMap<Integer, List<Key>>();
        for (var entry : source) {
            var track = entry.getAsJsonObject();
            int bone = integer(track.get("bone"));
            require(bone >= 0 && bone < boneCount && !tracks.containsKey(bone), "Invalid or duplicate track " + bone);
            var keys = new ArrayList<Key>();
            float previous = -1;
            for (var item : track.getAsJsonArray("keys")) {
                var key = item.getAsJsonArray();
                float tick = (float) number(key.get(0));
                require(tick >= 0 && tick <= duration && tick > previous, "Unordered key in track " + bone);
                keys.add(new Key(tick, transform(key, 1)));
                previous = tick;
            }
            require(keys.size() >= 2 && keys.getFirst().tick() == 0 && keys.getLast().tick() == duration,
                    "Track must cover both endpoints " + bone);
            tracks.put(bone, keys);
        }
        return tracks;
    }

    private static Transform transform(JsonArray data, int offset) {
        require(data.size() == offset + 7, "A transform needs XYZ and XYZW");
        var translation = new Vector3f((float) number(data.get(offset)), (float) number(data.get(offset + 1)),
                (float) number(data.get(offset + 2)));
        var rotation = new Quaternionf((float) number(data.get(offset + 3)), (float) number(data.get(offset + 4)),
                (float) number(data.get(offset + 5)), (float) number(data.get(offset + 6)));
        require(Math.abs(rotation.lengthSquared() - 1) <= QUATERNION_EPSILON, "Dream rotation is not a unit quaternion");
        return new Transform(translation, rotation.normalize());
    }

    private static void checkPerformance(Rig rig, Map<Integer, List<Key>> tracks) {
        int chest = rig.index("chest");
        int right = rig.index("palm.R");
        int left = rig.index("palm.L");
        int head = rig.index("head");
        require(tracks.containsKey(right) && tracks.containsKey(head), "The active palm and head need animation tracks");

        var rest = worldAt(rig, tracks, 0);
        var greet = worldAt(rig, tracks, midpoint(0));
        var offer = worldAt(rig, tracks, midpoint(1));
        var extend = worldAt(rig, tracks, midpoint(2));
        var bow = worldAt(rig, tracks, midpoint(3));
        var point = worldAt(rig, tracks, midpoint(4));

        var restHand = relative(rest, right, chest);
        require(restHand.z > 0 && relative(rest, left, chest).z > 0, "Both hands rest in front of the chest");
        float offerX = relative(offer, right, chest).x;
        require(offerX < restHand.x - 1 && relative(extend, right, chest).x < offerX - 1,
                "The second and third beats really open the right hand toward screen left");
        require(relative(point, right, chest).z > restHand.z + 1, "The last beat reaches toward the viewer");
        float raised = facingY(greet, head);
        require(raised > facingY(rest, head) + 0.02F && facingY(bow, head) < raised - 0.02F,
                "The greeting raises the head and the fourth beat bows it");
    }

    private static float midpoint(int beat) {
        int start = TurningPointScript.dreamStart(beat);
        return (start + TurningPointScript.nextDream(start)) * 0.5F;
    }

    private static Vector3f relative(List<Transform> pose, int bone, int reference) {
        return new Vector3f(pose.get(bone).translation()).sub(pose.get(reference).translation());
    }

    private static float facingY(List<Transform> pose, int bone) {
        return new Vector3f(0, 0, 1).rotate(pose.get(bone).rotation()).y;
    }

    private static List<Transform> worldAt(Rig rig, Map<Integer, List<Key>> tracks, float tick) {
        var pose = new ArrayList<Transform>();
        for (int i = 0; i < rig.bones().size(); i++) {
            var bone = rig.bones().get(i);
            var keys = tracks.get(i);
            Transform local = keys == null ? bone.bind() : interpolate(keys, tick);
            if (bone.parent() < 0) {
                pose.add(local);
            } else {
                var parent = pose.get(bone.parent());
                pose.add(new Transform(
                        new Vector3f(local.translation()).rotate(parent.rotation()).add(parent.translation()),
                        new Quaternionf(parent.rotation()).mul(local.rotation())));
            }
        }
        return pose;
    }

    private static Transform interpolate(List<Key> keys, float tick) {
        for (int i = 1; i < keys.size(); i++) {
            var end = keys.get(i);
            if (tick > end.tick()) continue;
            var start = keys.get(i - 1);
            float alpha = (tick - start.tick()) / (end.tick() - start.tick());
            return new Transform(
                    new Vector3f(start.transform().translation()).lerp(end.transform().translation(), alpha),
                    new Quaternionf(start.transform().rotation()).slerp(end.transform().rotation(), alpha));
        }
        throw new AssertionError("No dream key interval at tick " + tick);
    }

    private static int integer(JsonElement element) {
        double value = number(element);
        int result = (int) value;
        require(value == result, "Expected an integer in the dream data");
        return result;
    }

    private static double number(JsonElement element) {
        require(element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber(),
                "Expected a number in the dream data");
        double value = element.getAsDouble();
        require(Double.isFinite(value) && Math.abs(value) <= Float.MAX_VALUE, "Non-finite dream value");
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private TurningPointDreamAssetGameTests() {}
}
