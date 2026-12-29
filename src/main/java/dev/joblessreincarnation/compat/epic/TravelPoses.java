package dev.joblessreincarnation.compat.epic;

import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;

/** Biped model space, in blocks before the outer actor scale. +X right, +Y up, -Z forward.
 * Clients and headless checks use the same EF poses. Pose the private rig before sampling props. */
public final class TravelPoses {
    public static final float MIGURD_SCALE = .79F;
    private static final float RAD = Mth.DEG_TO_RAD;

    private TravelPoses() {}

    /** The lowest skinned vertex changes while rising. The caller samples its actual mesh. */
    public record Frame(Pose pose, float x, float floorWeight, float stand, float reach, float pickup) {
        public float lift(float bottom) {
            return Float.isFinite(bottom) ? -bottom * floorWeight : 0F;
        }
    }

    private static float ease(float age, float start, float end) {
        float v = Mth.clamp((age - start) / (end - start), 0, 1);
        return v * v * (3 - 2 * v);
    }

    // EF's quaternion conversion uses transposed rotations. Invert both the authored turn
    // and the change of basis, without altering the model-axis Y-Z-X ordering.
    private static void bend(Pose pose, Armature rig, String joint, float lift, float spread, float yaw) {
        var basis = rig.searchJointByName(joint).getToOrigin().toQuaternion().normalize();
        var turn = new Quaternionf().rotateY(yaw * RAD).rotateZ(spread * RAD).rotateX(lift * RAD).conjugate();
        var local = new Quaternionf(basis).conjugate().mul(turn).mul(basis);
        pose.putJointData(joint, JointTransform.rotation(local));
    }

    /** Add an authored X pitch to an existing clip, retaining its other transforms.
     * In EF a positive X quaternion sends the forward (-Z) vector down, not up. */
    public static void pitch(Pose body, String joint, float degrees) {
        if (body.hasTransform(joint) && degrees != 0)
            body.orElseEmpty(joint).frontResult(JointTransform.rotation(new Quaternionf().rotationX(-degrees * RAD)),
                    OpenMatrix4f::mul);
    }

    private static void limb(Pose pose, Armature rig, String side, boolean leg,
                             float lift, float spread, float flex, float open, float twist) {
        bend(pose, rig, (leg ? "Thigh_" : "Arm_") + side, lift, spread, 0);
        bend(pose, rig, (leg ? "Leg_" : "Hand_") + side, flex, open, twist);
        bend(pose, rig, (leg ? "Knee_" : "Elbow_") + side, flex / 2, open / 2, twist / 2);
    }

    /** Maintain the original animated shoulder and gait. Only the carrying forelimb has a fixed grip. */
    private static Pose carrying(Armature rig, Pose motion, float reach) {
        Pose body = new Pose();
        motion.forEachEnabledTransforms((joint, transform) -> body.putJointData(joint, transform.copy()));
        // Follow the existing vanilla swing clock. The palm still drives the only spear.
        limb(body, rig, "R", false, 7 + 57 * reach, 19 + 5 * reach, 13 - 8 * reach, 0, 0);
        return body;
    }

    private static Pose sitting(Armature rig, float reach) {
        Pose body = new Pose();
        bend(body, rig, "Torso", -6 - 3 * reach, -2 * reach, -2);
        bend(body, rig, "Chest", -5, 0, 1);
        bend(body, rig, "Head", 7, 0, 3);
        // Low hips and staggered knees. The review image's seat is not part of the world.
        limb(body, rig, "R", true, 106, 0, -24, 0, 0);
        limb(body, rig, "L", true, 119, 0, -45, 0, 0);
        bend(body, rig, "Thigh_R", 106, 0, -16);
        bend(body, rig, "Thigh_L", 119, 0, 20);
        limb(body, rig, "R", false, 15 - 6 * reach, 29 - 9 * reach, 46 - 40 * reach, 0, 0);
        limb(body, rig, "L", false, 15, -30, 54, 0, 0);
        return body;
    }

    private static Pose sleeping(Armature rig) {
        Pose body = new Pose();
        bend(body, rig, "Root", 0, 82, 0);
        bend(body, rig, "Torso", -8, 0, 0);
        bend(body, rig, "Chest", -4, 0, 0);
        // Rest facing down into the crook of the arm; the approved atlas has no shut-eye variant.
        bend(body, rig, "Head", 5, 0, 65);
        limb(body, rig, "R", true, 42, 0, -64, 0, 0);
        limb(body, rig, "L", true, 25, 0, -49, 0, 0);
        limb(body, rig, "R", false, 26, 5, 67, 0, 0);
        limb(body, rig, "L", false, 85, 0, 40, 0, 0);
        return body;
    }

    public static Frame wake(Armature rig, Pose standing, float t) {
        float roll = ease(t, 0, .45f);
        float rise = ease(t, .45f, 1);
        Pose body = t < .45f ? Pose.interpolatePose(sleeping(rig), sitting(rig, 0), roll)
                : Pose.interpolatePose(sitting(rig, 0), standing, rise);
        return new Frame(body, .34f * (1 - roll), 1 - ease(t, .9f, 1), rise, 0, 0);
    }

    /** t is the normalized rise clock (0 seated, 1 standing), attack the vanilla swing fraction. */
    public static Frame ruijerd(Armature rig, Pose motion, float t, float attack) {
        float stand = ease(t, .25f, 1);
        float reach = ease(attack, 0, .43f) * (1 - ease(attack, .51f, 1));
        Pose body = carrying(rig, motion, reach);
        if (stand < 1) {
            Pose low = sitting(rig, ease(t, 0, .25f));
            body = stand == 0 ? low : Pose.interpolatePose(low, body, stand);
        }
        return new Frame(body, 0, 1 - ease(t, .9f, 1), stand, reach, ease(t, .20f, .25f));
    }

    /** Add the reviewed arm or nod to a fresh motion pose. For portraits use a neutral base and raise=0. */
    public static Pose migurd(Armature rig, Pose base, boolean held, boolean blade, float raise, float nodDegrees) {
        if (held) {
            float lower = blade ? 42 : 31 + 6 * Mth.clamp(raise, 0F, 1F);
            bend(base, rig, "Arm_R", blade ? 21 : 10, 6, 0);
            bend(base, rig, "Hand_R", lower, 5, 0);
            bend(base, rig, "Elbow_R", lower / 2, 2.5F, 0);
        } else if (nodDegrees > 0) {
            // Keep the neck within one degree. The torso carries the scarf and collar.
            float pitch = Mth.clamp(nodDegrees, 0F, 6F);
            bend(base, rig, "Torso", -5F * pitch / 6F, 0, 0);
            bend(base, rig, "Head", -pitch / 6F, 0, 0);
        }
        return base;
    }

    public static Pose guard(Armature rig, boolean snake) {
        Pose pose = new Pose();
        if (snake) {
            bend(pose, rig, "Arm_R", 12, 1, 0);
            bend(pose, rig, "Hand_R", 20, 1, 0);
            bend(pose, rig, "Elbow_R", 10, .5F, 0);
        } else {
            bend(pose, rig, "Head", -7, 0, 0);
        }
        return pose;
    }

    /** Transform an authored model-space point using the currently posed joint. */
    public static Vec3f point(Armature rig, String joint, float x, float y, float z) {
        var bone = rig.searchJointByName(joint);
        var local = OpenMatrix4f.transform3v(bone.getToOrigin(), new Vec3f(x, y, z), null);
        return OpenMatrix4f.transform3v(rig.getPoseMatrices()[bone.getId()], local, null);
    }

    public static Vec3f migurdPalm(Armature rig) {
        return point(rig, "Hand_R", 5.19F / 16, 13.28F / 16, -.08F / 16);
    }

    public static Vec3f ruijerdPalm(Armature rig) {
        return point(rig, "Hand_R", 5.66F / 16, 11.65F / 16, -1.09F / 16);
    }

    /** Model-local transform for the skinned spear with neutral bones. */
    public static Matrix4f spear(Armature rig, Frame frame, float lift) {
        var palm = ruijerdPalm(rig);
        var grip = new org.joml.Vector3f(.571f, .082f, -.160f)
                .lerp(new org.joml.Vector3f(palm.x, palm.y + lift, palm.z), frame.pickup());
        float maximum = (float)Math.asin(Mth.clamp((grip.y - .044f) / (14.30f/16), 0, 1));
        float stand = frame.stand(), reach = frame.reach();
        float pitch = -90 * RAD + Math.min((50 * stand - 39 * reach) * RAD, maximum);
        return new Matrix4f().translation(grip).rotate(new Quaternionf()
                // The palm moves toward the centre on a thrust. Keep the butt alongside the ribs.
                .rotateY((-10 * stand + 10 * reach) * RAD).rotateZ(-RAD * stand)
                .rotateX(pitch).rotateY(38 * RAD * (1 - stand)));
    }

    /** Vanilla baked props are in [0,1] coordinates, including the model's half-block pivot. */
    public static Matrix4f held(Armature rig, boolean cane, boolean blade) {
        var palm = migurdPalm(rig);
        float grip = blade ? 0 : cane ? 1.72868332F : 1.41868332F;
        var matrix = new Matrix4f().translation(palm.x, palm.y, palm.z);
        if (blade) matrix.rotateY(-20 * RAD).rotateZ(78 * RAD).rotateY(180 * RAD);
        else matrix.rotateY((cane ? 53 : 23) * RAD);
        return matrix.scale(1 / MIGURD_SCALE).translate(-.5F, -.5F - grip / 16, -.5F);
    }

    public static Matrix4f scabbard(float scale) {
        return new Matrix4f().translation(6.55089249F / 16, 11.22013240F / 16, -3.31797049F / 16)
                .rotateX(130 * RAD).rotateY(76 * RAD).scale(1 / scale).translate(-.5F, -.5F, -.5F);
    }
}
