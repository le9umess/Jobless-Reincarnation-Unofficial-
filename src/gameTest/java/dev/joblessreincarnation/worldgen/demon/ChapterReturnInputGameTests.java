package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterReturnInputGameTests {
    private static final Spot WATER = new Spot(Level.END, new Vec3(15.25, 68.375, -8.25), -85, 10);
    private static final Spot DRY = new Spot(Level.END, new Vec3(16.5, 69, -8.5), -85, 10);
    private static final Spot FIELD = new Spot(Level.OVERWORLD, new Vec3(11.5, 81, -542.5), 90, 0);

    private static ChapterOrigin reservation() {
        return new ChapterOrigin(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Stage.PREPARED, WATER, DRY, FIELD, null, null);
    }

    @GameTest(template = "empty", batch = "returnAudit04")
    public static void chapterReturnLookDoesNotInvalidatePlan(GameTestHelper h) {
        var origin = reservation().changed(Stage.GATHERED, null, null);
        var nextTick = new Spot(FIELD.dimension(), FIELD.feet(), -77, 52);
        var intent = origin.changed(Stage.RETURNING, nextTick, DRY);
        h.assertFalse(intent.equals(origin.changed(Stage.RETURNING, FIELD, DRY)), "Must exercise the old angle mismatch");
        h.assertTrue(ChapterReturnService.sameIntent(origin, intent, FIELD, DRY), "Stationary free look refused");
        var moved = new Spot(FIELD.dimension(), FIELD.feet().add(0.02, 0, 0), 90, 0);
        h.assertFalse(ChapterReturnService.sameIntent(origin, intent, moved, DRY), "Movement ignored");
        var foreign = new Spot(Level.NETHER, FIELD.feet(), 90, 0);
        h.assertFalse(ChapterReturnService.sameIntent(origin, intent, foreign, DRY), "Wrong source dimension");
        h.assertFalse(ChapterReturnService.sameIntent(reservation(), intent, FIELD, DRY), "Wrong world or participant");
        var otherTarget = new Spot(Level.OVERWORLD, DRY.feet(), DRY.yaw(), DRY.pitch());
        h.assertFalse(ChapterReturnService.sameIntent(origin, intent, FIELD, otherTarget), "Wrong destination dimension");
        h.succeed();
    }

    private static boolean unmoved(ChapterOrigin r, Spot actual) {
        return ChapterReturnService.unmoved(r, actual.dimension(), actual.feet());
    }

    @GameTest(template = "empty", batch = "returnAudit04")
    public static void chapterOriginRetainsLegalBackup(GameTestHelper h) {
        var level = h.getLevel();
        var top = level.getMaxBuildHeight();
        var feet = h.absolutePos(new net.minecraft.core.BlockPos(2, 2, 2)).getBottomCenter();
        var outside = new Spot(level.dimension(), new Vec3(feet.x, top, feet.z), 10, 0);
        var backup = new Spot(level.dimension(), outside.feet().add(1, -3, 0), 10, 0);
        var r = new ChapterOrigin(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Stage.PREPARED, outside, backup, FIELD, null, null);
        h.assertTrue(ChapterLanding.originalCentre(level, r).equals(net.minecraft.core.BlockPos.containing(backup.feet())),
                "A changed build limit skipped the original dimension entirely");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "returnAudit04")
    public static void chapterReturnUnmovedRequiresActualOriginalPosition(GameTestHelper h) {
        var r = reservation();
        var changedLook = new Spot(WATER.dimension(), WATER.feet(), 178, -30);
        h.assertTrue(unmoved(r, changedLook), "Unmoved preparation was not recognized");
        h.assertFalse(unmoved(r, DRY), "Dry backup is not the original spot");
        h.assertFalse(unmoved(r, FIELD), "Gathering may already have moved this player");
        h.assertFalse(unmoved(r, new Spot(Level.OVERWORLD, WATER.feet(), 0, 0)), "Wrong level");
        h.assertFalse(unmoved(r.changed(Stage.GATHERED, null, null), WATER), "Already gathered");
        h.assertFalse(unmoved(r.changed(Stage.RETURNING, FIELD, DRY), WATER), "Return pending");
        h.succeed();
    }
}
