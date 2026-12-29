package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CarabidRecoveryGameTests {
    @GameTest(template = "empty", batch = "shelfRecovery")
    public static void carabidRestingDistanceAndClockAreIndependent(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var home = h.absolutePos(new BlockPos(4, 3, 4));
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(home.getBottomCenter());
            h.assertTrue(SpiralCarabidSpawns.tooClose(level,home.east(24)), "A visible shelf cannot immediately refill");
            h.assertFalse(SpiralCarabidSpawns.tooClose(level,home.east(25)), "Distant observer still blocked spawning");
            SpiralCarabidSpawns.died(level,home);
            h.assertTrue(SpiralCarabidSpawns.cooling(level,home)
                    && !SpiralCarabidSpawns.cooling(level,home.east(25)), "Mixed up separate shelves");
            h.assertTrue(SpiralCarabidSpawns.resting(12000,1)
                    && !SpiralCarabidSpawns.resting(12001,1)
                    && !SpiralCarabidSpawns.resting(0,1), "Recovery must take ten minutes of world time");
        }
        h.succeed();
    }
}
