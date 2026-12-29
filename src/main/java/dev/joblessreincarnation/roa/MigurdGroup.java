package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.worldgen.demon.MigurdProgress.Step;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Only one live pair. Joining changes the audience, never a member's personal checkpoint. */
final class MigurdGroup<T> {
    enum Station { GATE, HEARTH, FAREWELL }
    private final LinkedHashSet<T> members = new LinkedHashSet<>();
    private final LinkedHashSet<T> waiting = new LinkedHashSet<>();

    boolean contains(T owner) { return members.contains(owner); }
    boolean waiting(T owner) { return waiting.contains(owner); }
    @Nullable T first() { return members.isEmpty() ? null : members.getFirst(); }
    Set<T> members() { return Set.copyOf(members); }

    boolean join(T owner) {
        if (!members.add(owner)) return false;
        waiting.remove(owner);
        return true;
    }

    boolean waitForNext(T owner) {
        return !members.contains(owner) && waiting.add(owner);
    }

    void leave(T owner) {
        waiting.remove(owner);
        members.remove(owner);
    }

    boolean hasWaiter(Predicate<T> eligible) {
        return waiting.stream().anyMatch(eligible);
    }

    /** No pressure clock exists until a ready visitor has actually chosen to wait. */
    static final class Activity {
        private static final long IDLE = 2_400;
        private @Nullable Vec3 anchor;
        private long since;

        void reset() { anchor = null; }

        boolean expired(long tick, Vec3 feet, boolean contested, boolean reading) {
            if (!contested || reading) {
                reset();
                return false;
            }
            // Accumulate slow walking without counting tiny server corrections as steps.
            if (anchor == null || tick < since || anchor.distanceToSqr(feet) >= .25) {
                anchor = feet;
                since = tick;
            }
            return tick - since >= IDLE;
        }
    }

    /** Release every departing member before considering the next group. */
    @Nullable T promote() { return promote(owner -> true); }

    @Nullable T promote(Predicate<T> eligible) {
        if (!members.isEmpty()) return null;
        T next = waiting.stream().filter(eligible).findFirst().orElse(null);
        if (next != null) join(next);
        return next;
    }

    static @Nullable Station station(Step step) {
        return switch (step) {
            case GATE -> Station.GATE;
            case HEARTH -> Station.HEARTH;
            case OVERNIGHT, FAREWELL -> Station.FAREWELL;
            case TRAVEL -> null;
        };
    }

    /** At a shared stop nobody jumps a prerequisite. The director freezes the stage while anyone reads. */
    @Nullable Station destination(Function<T, Step> step) {
        Station next = null;
        for (T member : members) {
            var target = station(step.apply(member));
            if (target != null && (next == null || target.ordinal() < next.ordinal())) next = target;
        }
        return next;
    }
}
