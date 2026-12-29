package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.training.SchoolForm;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.LeftClickBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointGuardGameTests {
    @GameTest(template = "empty", batch = "turnGuard04")
    public static void turningGuardIdleAndRecovery(GameTestHelper h) {
        var feet = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(3, 2, 3)));
        try (var p = new CampLessonProbe(h.getLevel(), feet)) {
            h.assertTrue(TurningPointGuard.ready(p), "Supplemental check does not require a trip, site, or vote");
            var state = p.getData(ModAttachments.SCHOOL_COMBAT);
            state.start(p, SchoolForm.ARM_STRIKE, null);
            h.assertFalse(TurningPointGuard.ready(p), "An unresolved sword strike prevents entry");
            h.assertFalse(state.recovered(p), "Checking the gate must not consume recovery");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void turningGuardRejectBothHandsWithoutFallback(GameTestHelper h) {
        var at = h.absolutePos(new BlockPos(2, 1, 2));
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(at.south());
            for (var hand : InteractionHand.values()) {
                var item = new PlayerInteractEvent.RightClickItem(player, hand);
                var block = new PlayerInteractEvent.RightClickBlock(player, hand, at,
                        new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
                var exact = new PlayerInteractEvent.EntityInteractSpecific(player, hand, player, Vec3.ZERO);
                var entity = new PlayerInteractEvent.EntityInteract(player, hand, player);
                TurningPointGuard.intercept(item, false);
                h.assertFalse(item.isCanceled(), "An ordinary use was swallowed");
                TurningPointGuard.intercept(item, true);
                TurningPointGuard.intercept(block, true);
                TurningPointGuard.intercept(exact, true);
                TurningPointGuard.intercept(entity, true);
                h.assertTrue(item.isCanceled() && block.isCanceled() && exact.isCanceled() && entity.isCanceled(),
                        "All use paths must be guarded for " + hand);
                h.assertTrue(item.getCancellationResult() == InteractionResult.FAIL
                        && block.getCancellationResult() == InteractionResult.FAIL
                        && exact.getCancellationResult() == InteractionResult.FAIL
                        && entity.getCancellationResult() == InteractionResult.FAIL, "No PASS to another use path");
            }
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void turningGuardAllowsOnlyMiningAbort(GameTestHelper h) {
        var at = h.absolutePos(new BlockPos(2, 1, 2));
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(at.south());
            for (var action : LeftClickBlock.Action.values()) {
                var block = new LeftClickBlock(player, at, Direction.UP, action);
                TurningPointGuard.intercept(block, false);
                h.assertFalse(block.isCanceled(), "Idle mining was changed");
                TurningPointGuard.intercept(block, true);
                h.assertTrue(block.isCanceled() == (action != LeftClickBlock.Action.ABORT), "Mining " + action);
            }
        });
        h.succeed();
    }
}
