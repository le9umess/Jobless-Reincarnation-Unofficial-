package dev.joblessreincarnation.client.boss;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.boss.BossBarView.Stage;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Runs only on common data types. No Minecraft client, audio engine or rendering classes are loaded. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PracticeMusicGameTests {
    private static final Vec3 CENTRE = new Vec3(-55.5, 72, 229.5);
    private static final String PAUL = "hud/boss/emblem_paul";
    private static final String ERIS = "dialogue/emblem_eris";
    private static final String LEARNER = "dialogue/emblem_common";

    private static BossBarView view(int id, String icon, boolean owner, ResourceKey<Level> world,
                                    Vec3 centre, Stage stage, int phase, float score, int radius) {
        int phases = PAUL.equals(icon) ? 2 : 1;
        return new BossBarView(new UUID(0, id), world, centre, owner, Component.empty(), Component.empty(),
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, icon), phases, phase,
                score, new int[phases], phases == 2, phases == 2 && phase == 0, stage, 0, phase, null, 0, 0, radius);
    }

    private static BossBarView paul(Stage stage, int phase, int radius, boolean owner) {
        return view(1, PAUL, owner, Level.OVERWORLD, CENTRE, stage, phase, .3F, radius);
    }

    private static BossBarView meter(int id, String icon, float score) {
        return view(id, icon, true, Level.OVERWORLD, CENTRE, Stage.ACTIVE, 0, score, 0);
    }

    @GameTest(template = "empty")
    public static void onlyOwnActivePaulBarsOfferGuardFallback(GameTestHelper h) {
        for (Stage stage : Stage.values()) {
            for (int phase = 0; phase < 2; phase++) {
                BossBarView owner = paul(stage, phase, 8, true);
                h.assertTrue(owner.activePaulRound(Level.OVERWORLD) == (stage == Stage.ACTIVE),
                        "Only the active part of each round permits offhand guard");
                h.assertFalse(owner.activePaulRound(Level.NETHER), "Discard a different dimension");
            }
        }
        h.assertFalse(paul(Stage.ACTIVE, 0, 8, false).activePaulRound(Level.OVERWORLD), "Not watching Paul");
        h.assertFalse(paul(Stage.ACTIVE, 0, 0, true).activePaulRound(Level.OVERWORLD), "Not a preview");
        h.assertFalse(meter(2, ERIS, 1).activePaulRound(Level.OVERWORLD), "Court lessons still use their input");
        h.succeed();
    }

    private static boolean active(BossBarView... bars) {
        return PracticeMusic.active(Level.OVERWORLD, List.of(bars), v -> v);
    }

    @GameTest(template = "empty")
    public static void paulOwnsOneContinuousPracticeUntilResult(GameTestHelper h) {
        var observer = paul(Stage.ACTIVE, 0, 8, false);
        var demo = paul(Stage.ACTIVE, 0, 0, true);
        var owner = paul(Stage.ACTIVE, 0, 8, true);
        h.assertFalse(active(observer, demo), "A nearby bout and the local preview are both silent");
        h.assertTrue(active(paul(Stage.INTRO, 0, 6, true)) && active(owner)
                && active(paul(Stage.INTERMISSION, 1, 8, true)) && active(paul(Stage.ACTIVE, 1, 8, true)),
                "Intro, both rounds and their intermission have no music gap");
        h.assertFalse(active(paul(Stage.RESULT, 1, 8, true)), "The result exits even while still drawn");
        h.assertFalse(active(), "Removing all bars exits immediately");
        h.assertFalse(PracticeMusic.active(Level.NETHER, List.of(owner), v -> v), "Old dimension is silent");
        h.assertTrue(PracticeMusic.inHudRange(owner, CENTRE.add(16, 8, 0)), "Display limits are inclusive");
        Vec3 far = CENTRE.add(16, 0, 1);
        h.assertFalse(PracticeMusic.inHudRange(owner, far) || PracticeMusic.inHudRange(owner, CENTRE.add(0, -8.01, 0)),
                "Owner outside the cylinder keeps the score without the HUD or ring");
        h.assertTrue(PracticeMusic.inHudRange(observer, far) && PracticeMusic.inHudRange(demo, far)
                && PracticeMusic.inHudRange(meter(3, ERIS, 1), far), "Other bars retain their original display rules");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyPairedPersonalMetersAboveHalfCount(GameTestHelper h) {
        var eris = meter(2, ERIS, .6F);
        var learner = meter(3, LEARNER, .9F);
        h.assertTrue(active(eris, learner) && active(learner, eris), "Receive order is immaterial");
        h.assertFalse(active(eris) || active(learner), "One missing or withdrawn meter is silent");
        h.assertFalse(active(meter(2, ERIS, .5F), learner) || active(eris, meter(3, LEARNER, .5F)),
                "Either first half-value update exits before the verdict");
        h.assertFalse(active(eris, meter(2, LEARNER, 1)) || active(eris, meter(3, ERIS, 1))
                || active(eris, learner, meter(4, ERIS, .5F)), "Distinct IDs and one unambiguous pair required");
        h.assertFalse(active(eris, view(3, LEARNER, true, Level.OVERWORLD, CENTRE.add(0, 1, 0), Stage.ACTIVE, 0, 1, 0))
                || active(eris, view(3, LEARNER, true, Level.NETHER, CENTRE, Stage.ACTIVE, 0, 1, 0))
                || active(eris, view(3, LEARNER, false, Level.OVERWORLD, CENTRE, Stage.ACTIVE, 0, 1, 0))
                || active(eris, view(3, LEARNER, true, Level.OVERWORLD, CENTRE, Stage.RESULT, 0, 1, 0)),
                "Another centre, dimension, observer or result cannot complete the pair");
        h.succeed();
    }
}
