package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.registry.ModContent;
import java.util.Collections;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.EventHooks;

/** Same flat-server site as JourneyTreantGameTests, but participation belongs to the director. */
public final class JourneyDirectorTree {
    private JourneyDirectorTree() {}

    public static StoneTreantEntity add(ServerLevel w, BlockPos root, Predicate<ServerPlayer> member) {
        var tree = Objects.requireNonNull(ModContent.STONE_TREANT.get().create(w));
        var site = new JourneyTreant(w, root, Collections.nCopies(9, Blocks.STONE.defaultBlockState()), member);
        tree.moveTo(root.getBottomCenter());
        tree.setOnGround(true);
        tree.setNoGravity(true);
        tree.journey = site;
        boolean ready = false;
        try {
            if (!EventHooks.checkSpawnPosition(tree, w, MobSpawnType.EVENT))
                throw new AssertionError("Event tree rejected on the test floor");
            EventHooks.finalizeMobSpawn(tree, w, w.getCurrentDifficultyAt(root), MobSpawnType.EVENT, null);
            ready = !tree.isSpawnCancelled() && tree.getSpawnType() == MobSpawnType.EVENT
                    && !tree.shouldBeSaved() && w.addFreshEntity(tree) && site.clear(w, root, tree);
            if (!ready) throw new AssertionError("The physical encounter was not admitted");
            return tree;
        } finally {
            if (!ready) tree.discard();
        }
    }
}
