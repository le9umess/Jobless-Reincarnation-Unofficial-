package dev.joblessreincarnation.client.omen;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.TurningPointOmenPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the client's pure clock without loading any client-only Minecraft classes. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OmenTimelineGameTests {
    private static final TurningPointOmenPayload START = TurningPointOmenPayload.start(new BlockPos(265, 76, -579));
    private static final TurningPointOmenPayload STOP = TurningPointOmenPayload.stop();

    @GameTest(template = "empty")
    public static void privateOmenHasAStablePeakAndExpiresWithoutAStop(GameTestHelper h) {
        var clock = new OmenTimeline();
        var peer = new OmenTimeline();
        clock.accept(START);
        float last = 0;
        for (int t = 0; t < 275; ++t) {
            float current = clock.intensity(0);
            h.assertTrue(clock.active() && clock.age() == t && current >= 0 && current <= 1, "Bounded lifetime");
            h.assertTrue(t < 45 ? current >= last : t <= 225 ? current == 1 : current < last, "Fade, hold, restore");
            h.assertFalse(peer.active(), "An independent viewer stays idle");
            last = current;
            clock.tick();
        }
        h.assertTrue(!clock.active() && clock.intensity(0) == 0 && clock.age() == 0, "Auto-expiry clears the clock");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void privateOmenCancelAndRefreshPreserveIntensityAndDeadlines(GameTestHelper h) {
        for (int at : new int[]{0, 1, 12, 35, 45, 80, 224, 225, 253, 274}) {
            var clock = new OmenTimeline();
            clock.accept(START);
            for (int i = 0; i < at; ++i) clock.tick();
            float prior = clock.intensity(0);
            clock.accept(STOP);
            for (int i = 0; i < 50; ++i) {
                clock.accept(STOP);
                float strength = clock.intensity(0);
                h.assertTrue(strength <= prior && strength >= 0 && clock.intensity(.5f) <= strength, "Monotone stop");
                prior = strength;
                clock.tick();
                if (at + i >= 274) h.assertFalse(clock.active(), "Late stop cannot extend natural fade-out");
            }
            h.assertFalse(clock.active(), "A repeated stop never prolongs the effect");
            clock.accept(START);
            for (int i = 0; i < at; ++i) clock.tick();
            prior = clock.intensity(0);
            clock.accept(TurningPointOmenPayload.start(40, BlockPos.ZERO));
            h.assertTrue(clock.age() == at && Math.abs(clock.intensity(0) - prior) < 1e-6F, "Refresh has no jump");
            clock.tick();
            h.assertTrue(clock.intensity(0) >= prior, "Refresh rises smoothly");
            clock.accept(STOP);
            for (int i = 0; i < 10; ++i) clock.tick();
            prior = clock.intensity(0);
            clock.accept(START);
            h.assertTrue(Math.abs(clock.intensity(0) - prior) < 1e-6F, "Restart during cancellation is continuous");
            clock.clear();
            h.assertTrue(!clock.active() && clock.intensity(.75f) == 0, "A world change clears immediately");
        }
        h.succeed();
    }

    private OmenTimelineGameTests() {}
}
