package dev.joblessreincarnation.client.epic;

import static dev.joblessreincarnation.compat.epic.TravelPoses.pitch;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.roa.TurningPointScript;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;

/** Seekable choreography. All samples, including steps and breathing, depend only on the cue and its age. */
final class TurningPointBlocking {
    // Shared cue clock, including the silent movement intervals. Defaults from v4 0e6a4afe.
    private static final int END = TurningPointScript.duration(TurningPointPayload.Stage.OUTSIDE);
    static final int CLASH = beat("1_1_who", 46);
    private static final int LAND = beat("1_2_arumanfi", 89), POINT = beat("1_3_threat", 154);
    private static final int SHOW = beat("1_5_hiramune", 224), OATH = beat("1_6_oath", 280);
    private static final int LOWER = beat("1_7_yield", 339), LOOK = beat("2_1_thought", 395);
    private static final int SPLIT = beat("2_2_rupture", 457), COVER = beat("2_4_shield_eris", 514);
    private static final int BACK = SHOW - 14, WAVE = SPLIT + 19, STUN = Math.min(SPLIT + 33, COVER);
    private static final int AMBUSH = CLASH - 30, ESCAPE = SPLIT + 3, FLASH_PEAK = ESCAPE + 4,
            ESCAPE_END = Math.min(COVER, SPLIT + 29);

    private static int beat(String suffix, int fallback) {
        String key = ".line." + suffix;
        for (int tick = 0; tick < END; tick++) {
            String line = TurningPointScript.lineKey(TurningPointPayload.Stage.OUTSIDE, tick);
            if (line != null && line.endsWith(key)) return tick;
        }
        return fallback;
    }
    private static final String READY = "roa/v002/ghislaine/roa_instructor_guard";
    private static final String MEET = "roa/v002/eris/roa_first_meeting";
    private static final String CUT = "v02/paul/duel_fast_cut";
    private static final String REST = "v02/paul/idle";
    private static final String GUARD = "v02/paul/duel_parry_stance";
    private static final List<String> EMPTY_ARM = List.of("Shoulder_L", "Arm_L", "Hand_L", "Elbow_L", "Tool_L");
    private static final List<String> LEGS = List.of("Thigh_R", "Leg_R", "Knee_R", "Thigh_L", "Leg_L", "Knee_L");
    private static final List<String> UPPER = List.of("Torso", "Chest", "Head",
            "Shoulder_R", "Arm_R", "Elbow_R", "Hand_R", "Tool_R",
            "Shoulder_L", "Arm_L", "Elbow_L", "Hand_L", "Tool_L");

    record Placement(Vec3 feet, float yaw, Pose pose) {}

    private final float t;
    private final Vec3 viewer, city, girl, sentry, guest, contact, dagger;
    private final Vec3 across;

    TurningPointBlocking(TurningPointPayload cue, float age, Vec3 contactLocal) {
        t = age;
        viewer = Vec3.atBottomCenterOf(cue.centre());
        city = Vec3.atBottomCenterOf(cue.focus());
        girl = Vec3.atBottomCenterOf(cue.companion());
        sentry = Vec3.atBottomCenterOf(cue.guard());
        guest = Vec3.atBottomCenterOf(cue.performer());
        contact = TurningPointActors.clashPoint(cue);
        dagger = contactLocal;
        across = direction(sentry, guest);
    }

    private static float ease(float t, float a, float b) {
        float f = Mth.clamp((t-a)/(b-a), 0f, 1f);
        return f*f*(3-2*f);
    }

    private static float pulse(float t, float a, float peak, float b) {
        return ease(t, a, peak) * (1-ease(t, peak, b));
    }

    private static Vec3 direction(Vec3 from, Vec3 to) {
        return new Vec3(to.x-from.x, 0, to.z-from.z).normalize();
    }

    // Same convention as RoxyEpicRenderer.unpatchedTransform: mesh front is local -Z.
    private static float face(Vec3 forward) {
        return (float)Math.atan2(-forward.x, -forward.z);
    }

    private static float turn(float a, float b, float amount) {
        return a + amount * (float)Math.atan2(Math.sin(b-a), Math.cos(b-a));
    }

    private static Pose sample(String name, float seconds) {
        var ref = AnimationManager.<StaticAnimation>byKey(ResourceLocation.fromNamespaceAndPath(
                JoblessReincarnation.MOD_ID, name));
        var clip = ref == null ? null : ref.get();
        if (clip == null || clip.getTotalTime() <= 0) return new Pose();
        return clip.getRawPose(Math.max(0, seconds) % clip.getTotalTime());
    }

    private static void mix(Pose body, String clip, float seconds, List<String> joints, float amount) {
        if (amount <= 0) return;
        Pose other = sample(clip, seconds);
        for (String joint : joints) {
            if (body.hasTransform(joint) && other.hasTransform(joint))
                body.putJointData(joint, JointTransform.interpolate(body.get(joint), other.get(joint), amount));
        }
    }

    private static void openSleeve(Pose pose, float weight) {
        if (weight <= 0 || !pose.hasTransform("Shoulder_R") || !pose.hasTransform("Arm_R")) return;
        // Open the upper arm away from the pin during the borrowed swing. Local post-rotations
        // keep bone lengths and the complete hand-to-dagger binding; never alter the shared clip.
        var shoulder = pose.get("Shoulder_R").copy();
        var arm = pose.get("Arm_R").copy();
        shoulder.rotation().rotateX(5 * Mth.DEG_TO_RAD * weight);
        arm.rotation().rotateZ(-35 * Mth.DEG_TO_RAD * weight);
        pose.putJointData("Shoulder_R", shoulder);
        pose.putJointData("Arm_R", arm);
    }

    static Pose visitorPose(float age) {
        // Visual samples only. No EF animator, combat controller, hit phase or attack event.
        float impact = ease(age, CLASH-15, CLASH);
        float recoil = ease(age, CLASH, CLASH+13);
        Pose body = sample(CUT, .29f + .1433f*impact + .055f*recoil);
        float settle = ease(age, CLASH+4, LAND);
        if (settle > 0) body = Pose.interpolatePose(body, sample("v02/paul/duel_guard", age/20), settle);
        float point = ease(age, POINT, POINT+15) * (1-ease(age, SHOW, SHOW+24));
        mix(body, CUT, .52f, UPPER, point);
        mix(body, REST, age/20, UPPER, ease(age, LOWER, LOOK));
        float sweep = ease(age, CLASH-14, CLASH-7) * (1-ease(age, CLASH+9, LAND-2));
        openSleeve(body, sweep + point);
        // The borrowed two-arm guard pulls the free hand through the tunic. Keep the animated chest
        // and the complete right-hand chain. The left side inherits the chest's motion naturally.
        Pose free = sample(REST, 0);
        for (String joint : EMPTY_ARM) {
            if (free.hasTransform(joint)) body.putJointData(joint, free.get(joint).copy());
        }
        pitch(body, "Head", 21*ease(age, LOOK-16, LOOK+18) + 9*point);
        return body;
    }

    boolean visitorVisible() { return t >= AMBUSH && t < FLASH_PEAK; }

    Placement visitor() {
        // Turn the right-hand blade onto the line of approach. Keep the actual dagger attached to Hand_R.
        float strike = face(across.reverse()) + (float)Math.atan2(dagger.x, -dagger.z);
        Vec3 hit = contact.subtract(dagger.yRot(strike));
        // Follow the same accelerating centre-to-city streak as TurningPointEffects.
        Vec3 towardsCity = direction(viewer, city);
        float approach = Mth.clamp((t - AMBUSH)/(CLASH - AMBUSH), 0f, 1f);
        float descent = 1 - approach * approach;
        Vec3 feet = hit.add(towardsCity.scale(15*descent)).add(0, 23*descent, 0);
        float land = ease(t, CLASH, LAND);
        feet = feet.lerp(guest, land).add(0, .23*pulse(t, CLASH, CLASH+8, LAND), 0);
        float yaw = turn(strike, face(direction(guest, sentry)), land);
        float threat = ease(t, POINT, POINT+14) * (1-ease(t, SHOW, SHOW+23));
        // After opening the sleeve the horizontal edge axis is 36 degrees off body-forward.
        yaw = turn(yaw, face(direction(guest, viewer)) + 36*Mth.DEG_TO_RAD, threat);
        yaw = turn(yaw, face(direction(guest, city)), ease(t, LOWER+9, LOOK+10));
        // Give the body to the golden streak at its initial flash peak. Only the streak continues.
        float leave = Mth.clamp((t-ESCAPE)/(ESCAPE_END-ESCAPE), 0f, 1f);
        Vec3 exit = new Vec3(-towardsCity.x*.55 - towardsCity.z*.35, 1.15,
                -towardsCity.z*.55 + towardsCity.x*.35).normalize();
        feet = feet.add(exit.scale(42*leave*leave));
        return new Placement(feet, yaw, visitorPose(t));
    }

    Placement guard() {
        float intercept = ease(t, CLASH-21, CLASH) * (1-ease(t, CLASH+3, LAND));
        float cover = ease(t, COVER, COVER+19);
        Vec3 hit = contact.add(across.scale(-.84));
        float present = ease(t, BACK, SHOW) * (1-ease(t, OATH+8, LOWER));
        Vec3 feet = sentry.lerp(new Vec3(hit.x, sentry.y, hit.z), intercept).add(across.scale(.24*present));
        double separation = sentry.distanceTo(girl);
        double advance = Math.clamp(separation - 1.05, 0, 1.18);
        feet = feet.add(direction(sentry, girl).scale(advance*cover));
        float yaw = face(across);
        yaw = turn(yaw, face(direction(sentry, city)), ease(t, LOOK-14, LOOK+26));
        yaw = turn(yaw, face(direction(sentry, girl)), ease(t, WAVE, COVER+7));
        Pose body = sample(READY, 0);
        float lunge = pulse(t, COVER, COVER+13, END);
        float step = pulse(t, CLASH-21, CLASH-11, CLASH) + pulse(t, CLASH+3, CLASH+14, LAND);
        float displayStep = pulse(t, BACK, BACK+7, SHOW) + pulse(t, OATH+8, OATH+20, LOWER);
        mix(body, "v02/paul/walk", (t+8)/20, LEGS, .52f*step + .75f*lunge + .32f*displayStep);
        mix(body, GUARD, 0, UPPER, .9f*ease(t, SHOW, SHOW+12)*(1-ease(t, OATH, OATH+20)));
        mix(body, REST, t/20, UPPER, .4f*ease(t, LOWER, LOOK) + .27f*cover);
        float question = pulse(t, CLASH+10, CLASH+18, LAND);
        float vow = pulse(t, OATH, OATH+11, OATH+29);
        pitch(body, "Chest", -8*pulse(t, CLASH, CLASH+3, CLASH+15) - 16*lunge - 3*question);
        pitch(body, "Head", 25*ease(t, LOOK-13, LOOK+15)*(1-ease(t, WAVE, COVER)) - 12*cover
                - 6*vow + 4*question);
        return new Placement(feet, yaw, body);
    }

    Vec3 bladeDirection(Placement guard, Vec3 palm) {
        // Directions in guard-local space. Pin the blade line to the actual crossing at contact.
        Vec3 target = contact.subtract(guard.feet).yRot(-guard.yaw).subtract(palm).normalize();
        Vec3 ready = new Vec3(-.22, .88, -.42);
        Vec3 axis = ready.lerp(target, ease(t, CLASH-13, CLASH)*(1-ease(t, CLASH+3, LAND)));
        axis = axis.lerp(new Vec3(-1, 0, -.12), ease(t, SHOW, SHOW+12)*(1-ease(t, OATH, OATH+24)));
        return axis.lerp(new Vec3(.35, -.68, -.64), ease(t, LOWER, LOOK)).normalize();
    }

    Placement companion() {
        float back = ease(t, BACK, SHOW);
        Vec3 feet = girl.add(direction(girl, guest).scale(.48*(1-back)));
        float yaw = turn(face(direction(girl, guest)), face(direction(girl, city)), ease(t, LOOK, LOOK+22));
        yaw = turn(yaw, face(direction(girl, sentry)), ease(t, COVER, COVER+14));
        Pose body = sample(MEET, 0);
        mix(body, "v02/zenith/walk", (SHOW-t)/20, LEGS, .58f*pulse(t, BACK, BACK+7, SHOW));
        // Motion stops when the light reaches her. No added line, speaking gesture or attack.
        float stunned = ease(t, WAVE, STUN);
        float protect = ease(t, COVER, COVER+17);
        pitch(body, "Chest", 4*stunned*(1-protect) - 14*protect);
        pitch(body, "Head", (20*ease(t, LOOK, LOOK+25) + 8*stunned)*(1-protect) - 15*protect);
        return new Placement(feet, yaw, body);
    }
}
