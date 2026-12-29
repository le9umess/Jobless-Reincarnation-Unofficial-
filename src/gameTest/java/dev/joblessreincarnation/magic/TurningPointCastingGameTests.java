package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.CampLessonProbe;
import dev.joblessreincarnation.roa.TurningPointGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointCastingGameTests {
    @GameTest(template = "empty", batch = "turnGuard04")
    public static void turningGuardDetectsSpellBeforeVanillaUse(GameTestHelper h) {
        var feet = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(3, 2, 3)));
        try (var p = new CampLessonProbe(h.getLevel(), feet)) {
            var staff = new ItemStack(ModContent.TRAINING_STAFF.get());
            p.setItemInHand(InteractionHand.MAIN_HAND, staff);
            var data = p.getData(ModAttachments.CASTING);
            data.begin(SpellCatalog.WATER_BOLT, p, staff);
            h.assertFalse(p.isUsingItem(), "This case precedes vanilla item use");
            h.assertFalse(TurningPointGuard.ready(p), "Cast start must win the same-tick race");
            h.assertTrue(data.matches(p, staff), "Preflight must not clear the cast");
            data.clearActive();
            h.assertTrue(TurningPointGuard.ready(p), "A held wand alone is not an active spell");
        }
        h.succeed();
    }
}
