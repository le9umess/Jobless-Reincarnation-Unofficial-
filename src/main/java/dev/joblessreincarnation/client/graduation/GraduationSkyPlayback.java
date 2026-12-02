package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.network.GraduationSkyPayload.SkyPhase;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Shared sky clock populated by either audience tier; never plays a one-shot effect. */
final class GraduationSkyPlayback {
    private @Nullable GraduationSkyPayload last;
    private long receivedAt;
    private boolean fromDistantChannel;

    boolean accept(GraduationSkyPayload next, long now, boolean distantChannel) {
        if (now - next.sentAt() >= GraduationScenePayload.LEASE_TICKS) return false;
        if (last != null) {
            boolean same = next.session().equals(last.session());
            if (next.sentAt() < last.sentAt() || same && next.revision() < last.revision()) return false;
            if (next.sentAt() == last.sentAt() && same && next.revision() == last.revision()
                    && (last.phase() == SkyPhase.END || next.phase() != SkyPhase.END)) return false;
            if (same && next.revision() == last.revision() && last.phase() != SkyPhase.END
                    && next.phase() != SkyPhase.END && (last.phase() != next.phase()
                            || last.phaseStart() != next.phaseStart() || !last.centre().equals(next.centre()))) return false;
            if (!same && next.phase() == SkyPhase.END) return false;
        }
        last = next;
        receivedAt = now;
        fromDistantChannel = distantChannel;
        return true;
    }

    @Nullable GraduationSkyPayload distant(long now, Vec3 eye, boolean detailedSceneVisible) {
        if (last == null || last.phase() == SkyPhase.END || detailedSceneVisible
                || now - last.sentAt() >= GraduationScenePayload.LEASE_TICKS
                || now - receivedAt >= GraduationScenePayload.LEASE_TICKS) return null;
        if (last.phase() == SkyPhase.CLEARING && Math.max(now, last.sentAt()) - last.phaseStart()
                >= last.clearingTicks()) return null;
        double distance = eye.distanceToSqr(last.centre());
        if (distance > GraduationSkyPayload.VIEW_DISTANCE * GraduationSkyPayload.VIEW_DISTANCE
                || !fromDistantChannel && distance <= GraduationScenePayload.VIEW_DISTANCE * GraduationScenePayload.VIEW_DISTANCE)
            return null;
        return last;
    }

    void clear() { last = null; }
}
