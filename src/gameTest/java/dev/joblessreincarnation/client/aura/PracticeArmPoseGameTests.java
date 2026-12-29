package dev.joblessreincarnation.client.aura;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** No Minecraft client, player renderer, EF patch or Punchy implementation is initialized by these checks. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PracticeArmPoseGameTests {
    private static boolean near(float x, float y) {
        return Math.abs(x - y) < .0001F;
    }

    @GameTest(template = "empty")
    public static void practiceArmNeedsTheLiveMainStackAndSingleOwner(GameTestHelper h) {
        var rendered = new ItemStack(ModContent.PRACTICE_WOODEN_SWORD.get());
        var damaged = rendered.copy();
        damaged.setDamageValue(1);
        h.assertTrue(damaged != rendered && damaged.getDamageValue() == 1 && rendered.getDamageValue() == 0,
                "Expected a separate stack after the first hit");
        h.assertTrue(PracticeArmPose.matches(true, rendered, rendered), "Current practice sword");
        h.assertTrue(PracticeArmPose.matches(true, rendered, damaged), "Damage sync before renderer refresh");
        var renamed = damaged.copy();
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("Training"));
        h.assertTrue(PracticeArmPose.matches(true, damaged, renamed), "Renaming must keep the grip");
        h.assertFalse(PracticeArmPose.matches(false, rendered, damaged), "Off-hand event, including dual wield");
        var other = new ItemStack(Items.WOODEN_SWORD);
        h.assertFalse(PracticeArmPose.matches(true, other, damaged), "Old vanilla sword still lowering");
        h.assertFalse(PracticeArmPose.matches(true, rendered, other), "Switched away from the practice sword");
        h.assertFalse(PracticeArmPose.matches(true, other, other), "Vanilla wooden sword");
        h.assertFalse(PracticeArmPose.matches(true, ItemStack.EMPTY, damaged)
                || PracticeArmPose.matches(true, rendered, ItemStack.EMPTY), "Empty hand or broken sword");
        var frame = new PracticeArmPose.Frame();
        frame.reset();
        h.assertTrue(frame.enter(), "Eligible first pass");
        h.assertFalse(frame.enter(), "Recursive draw");
        h.assertFalse(frame.claim(false), "Owner not vanilla");
        frame.leave();
        h.assertTrue(frame.enter() && frame.claim(true), "Vanilla owner");
        frame.leave();
        h.assertFalse(frame.enter(), "A second main-hand pass must not draw again");
        frame.reset();
        h.assertTrue(frame.enter() && frame.claim(true), "New frame");
        frame.leave();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void practiceArmFollowsTheSwordThroughEquipSwingAndGather(GameTestHelper h) {
        var idle = PracticeArmPose.sample(true, 0, 0, 0);
        h.assertTrue(near(idle.x(), .675F) && near(idle.y(), -.360F) && near(idle.z(), -.697F)
                && near(idle.roll(), 9F) && near(idle.pitch(), -52F) && near(idle.length(), .59F),
                "Preserve the accepted right-hand rest pose");
        var quarter = PracticeArmPose.sample(true, 0, .25F, 0);
        h.assertTrue(Math.abs(quarter.x() - .146F) < .002F && Math.abs(quarter.y() + .426F) < .002F
                && Math.abs(quarter.z() + 1.035F) < .002F, "Thrust pivot and rotation order");
        for (int i = 0; i <= 100; i++) {
            float t = i / 100F;
            var r = PracticeArmPose.sample(true, 0, t, 0);
            var l = PracticeArmPose.sample(false, 0, t, 0);
            var lowered = PracticeArmPose.sample(true, 1, t, 0);
            var raised = PracticeArmPose.sample(true, 0, t, 1);
            h.assertTrue(near(r.x(), -l.x()) && near(r.y(), l.y()) && near(r.z(), l.z())
                    && near(r.roll(), -l.roll()) && near(r.pitch(), l.pitch()), "Mirror " + i);
            h.assertTrue(near(r.y() - lowered.y(), .6F) && near(r.x(), lowered.x()) && near(r.z(), lowered.z()),
                    "Item equip must lower the arm exactly once " + i);
            h.assertTrue(near(r.x(), raised.x()) && near(r.y(), raised.y()) && near(r.z(), raised.z())
                    && raised.length() >= .59F && raised.length() <= 1.70F,
                    "Gather is already in the caller's transform " + i);
        }
        h.assertTrue(PracticeArmPose.sample(false, 0, Float.NaN, 0) == null
                && PracticeArmPose.sample(true, Float.POSITIVE_INFINITY, 0, 0) == null, "No invalid pose");
        h.succeed();
    }
}
