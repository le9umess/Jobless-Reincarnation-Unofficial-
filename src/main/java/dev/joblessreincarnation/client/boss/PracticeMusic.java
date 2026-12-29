package dev.joblessreincarnation.client.boss;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import java.util.function.Function;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Pure rules for the received views. No playback state, animation timers or GUI dependencies. */
final class PracticeMusic {
    private static final ResourceLocation ERIS = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dialogue/emblem_eris");
    private static final ResourceLocation LEARNER = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dialogue/emblem_common");

    /** Paul alone keeps sending owner views outside the original display boundary during the grace period. */
    static boolean inHudRange(BossBarView view, Vec3 position) {
        if (!view.ownPaul()) return true;
        Vec3 offset = position.subtract(view.centre());
        return offset.horizontalDistanceSqr() <= PaulDuel.VIEW_RANGE * PaulDuel.VIEW_RANGE
                && Math.abs(offset.y) <= PaulDuel.VIEW_HEIGHT;
    }

    static <T> boolean active(ResourceKey<Level> dimension, Iterable<T> bars, Function<T, BossBarView> viewOf) {
        BossBarView eris = null, learner = null;
        boolean ambiguous = false;
        for (T bar : bars) {
            BossBarView view = viewOf.apply(bar);
            if (!view.participant() || !dimension.equals(view.dimension())) continue;
            if (view.ownPaul() && view.stage() != BossBarView.Stage.RESULT) return true;
            if (view.stage() != BossBarView.Stage.ACTIVE || view.arenaRadius() != 0 || view.phases() != 1) continue;
            if (ERIS.equals(view.emblem())) {
                if (eris != null) ambiguous = true;
                eris = view;
            } else if (LEARNER.equals(view.emblem())) {
                if (learner != null) ambiguous = true;
                learner = view;
            }
        }
        // A half-score update ends play before either meter is withdrawn for the verdict.
        return !ambiguous && eris != null && learner != null && !eris.id().equals(learner.id())
                && eris.centre().equals(learner.centre()) && eris.progress() > .5F && learner.progress() > .5F;
    }

    private PracticeMusic() {}
}
