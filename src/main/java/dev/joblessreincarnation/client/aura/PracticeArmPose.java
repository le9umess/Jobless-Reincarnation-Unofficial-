package dev.joblessreincarnation.client.aura;

import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;

/** Only the arm follows the grip. The item has already chosen its own vanilla transform. */
final class PracticeArmPose {
    private static final float RAD = (float) (Math.PI / 180.0);
    static final float WIDTH = .59F;

    record Pose(float x, float y, float z, float roll, float pitch, float length) {}

    private PracticeArmPose() {}

    static boolean matches(boolean main, ItemStack rendered, ItemStack held) {
        // The rendered stack can trail a durability or name update by a tick.
        if (!main || rendered.isEmpty() || held.isEmpty()) return false;
        var sword = ModContent.PRACTICE_WOODEN_SWORD.get();
        return rendered.is(sword) && held.is(sword);
    }

    static final class Frame {
        private boolean busy;
        private boolean drawn;

        void reset() { drawn = false; }

        boolean enter() {
            if (busy || drawn) return false;
            busy = true;
            return true;
        }

        boolean claim(boolean vanillaMain) {
            if (!busy || drawn || !vanillaMain) return false;
            drawn = true;
            return true;
        }

        void leave() { busy = false; }
    }

    static Pose sample(boolean right, float equip, float swing, float raise) {
        if (!Float.isFinite(equip) || !Float.isFinite(swing) || !Float.isFinite(raise)) return null;
        float side = right ? 1F : -1F;
        float t = Mth.clamp(swing, 0F, 1F);
        float root = Mth.sqrt(t) * (float) Math.PI;
        float wave = Mth.sin(root);
        float turn = Mth.sin(t * t * (float) Math.PI);

        // Delta from the vanilla item pivot (.56, -.52, -.72) to the approved idle grip.
        // Apply the attack rotation to this small offset in reverse matrix order.
        Vector3f wrist = new Vector3f(side * .115F, .160F, .023F)
                .rotateY(-45F * side * RAD)
                .rotateX(-80F * wave * RAD)
                .rotateZ(-20F * side * wave * RAD)
                .rotateY(side * (45F - 20F * turn) * RAD);
        wrist.add(side * (.56F - .4F * wave),
                -.52F - .6F * Mth.clamp(equip, 0F, 1F) + .2F * Mth.sin(root * 2F),
                -.72F - .2F * Mth.sin(t * (float) Math.PI));

        // Keep the elbow below the view while the blade turns at the wrist.
        // The caller already applied GATHER. Its lift is used here only for the reach estimate.
        float roll = side * (9F + 16F * wave);
        float pitch = -52F + 17F * wave;
        float lift = Mth.clamp(raise, 0F, 1F);
        float angle = 26F * lift * RAD;
        Vector3f hand = new Vector3f(wrist).rotateX(angle).add(0F, .2F * lift, .04F * lift);
        Vector3f shaft = new Vector3f(0F, -1F, 0F).rotateX(pitch * RAD).rotateZ(roll * RAD).rotateX(angle);
        // tan(70 degrees / 2) for the vanilla hand pass, plus clearance for the sleeve.
        float reach = (hand.y - .70F * hand.z + .16F) / (.70F * shaft.z - shaft.y);
        float length = Mth.clamp(reach * 16F / 11F, WIDTH, 1.70F);
        return new Pose(wrist.x, wrist.y, wrist.z, roll, pitch, length);
    }
}
