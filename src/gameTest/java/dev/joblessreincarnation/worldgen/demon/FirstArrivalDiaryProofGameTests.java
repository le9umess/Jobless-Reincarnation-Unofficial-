package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstArrivalDiaryProofGameTests {
    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void firstArrivalDiaryProofNeedsTheSameWorldDepartureAndReader(GameTestHelper test) {
        long seed = 945601272413284209L;
        var atlas = new DemonAtlas(seed);
        var camp = atlas.marks().getFirst();
        var position = new BlockPos(camp.x(), 75, camp.z());
        var world = UUID.randomUUID();
        var reader = UUID.randomUUID();
        var guest = UUID.randomUUID();
        var batch = UUID.randomUUID();
        var identity = identity(world, seed);
        var departure = new DemonLedger.Departure(batch, reader, false, List.of(reader, guest), position);
        var opened = new DemonLedger.Snapshot(identity, atlas, departure);
        for (var stage : FirstArrival.Stage.values()) {
            var proof = new FirstArrival(world, batch, reader, stage);
            test.assertTrue(proof.arrivedFor(opened, reader) == (stage == FirstArrival.Stage.ARRIVED),
                    "Only a finished first trip gives the personal diary fact");
        }

        var arrived = new FirstArrival(world, batch, reader, FirstArrival.Stage.ARRIVED);
        var sealed = new DemonLedger.Snapshot(identity, atlas, null);
        var sameSeedOtherWorld = new DemonLedger.Snapshot(identity(UUID.randomUUID(), seed), atlas, departure);
        var anotherDeparture = new DemonLedger.Departure(UUID.randomUUID(), reader, false, departure.roster(), position);
        var otherBatch = new DemonLedger.Snapshot(identity, atlas, anotherDeparture);

        test.assertFalse(arrived.arrivedFor(opened, guest), "Even a member of this roster cannot use the reader's receipt");
        test.assertFalse(arrived.arrivedFor(sameSeedOtherWorld, reader), "The same seed is not the same save");
        test.assertFalse(arrived.arrivedFor(otherBatch, reader), "A receipt for another departure stays invisible");
        test.assertFalse(arrived.arrivedFor(sealed, reader), "A sealed save cannot show the arrival");
        test.assertFalse(arrived.arrivedFor(null, reader), "A legacy or invalid world cannot show the arrival");
        test.succeed();
    }

    private static DemonLedger.Identity identity(UUID world, long seed) {
        return new DemonLedger.Identity(world, seed, new UUID(1, 2), 1, 33L,
                new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
    }
}
