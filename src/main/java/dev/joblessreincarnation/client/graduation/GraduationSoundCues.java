package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.network.StudentField;
import dev.joblessreincarnation.network.StudentField.CloudForm;
import dev.joblessreincarnation.network.StudentField.ShelterForm;
import java.util.EnumSet;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * When the examination ground's one-off sounds start. Only a change this client watched happen sounds: whatever
 * the first snapshot shows after joining, changing dimension or coming close has already begun, and a resent or
 * renewed snapshot of the same state changes nothing.
 */
final class GraduationSoundCues {
    enum Cue { DOME_RISES, DOME_FALLS, HOTSPOT, THUNDER }

    /** A roll this much later than the flash it belongs to would no longer go with it. */
    private static final int THUNDER_LATE = 10;
    private static final long NONE = Long.MIN_VALUE;

    private @Nullable UUID session;
    /** Whether a first snapshot has set the starting point, for the ground and for the cloud. */
    private boolean watchingGround, watchingCloud;
    // The latest of each already begun, so that it is never heard twice.
    private long rose = NONE, fell = NONE, swelled = NONE;
    private @Nullable StudentField.Hotspot struck;
    /** The supercell whose first flash is still to come. */
    private long thunderFor = NONE;

    /** The nearby scene: the dome, the hot ground and the cloud. field is null while the exam shows none of them. */
    EnumSet<Cue> near(UUID next, @Nullable StudentField field, long now) {
        follow(next);
        var cues = EnumSet.noneOf(Cue.class);
        if (field != null) {
            var shelter = field.shelter();
            if (shelter.form() == ShelterForm.RISING && shelter.since() != rose) {
                rose = shelter.since();
                if (watchingGround) cues.add(Cue.DOME_RISES);
            }
            if (shelter.form() == ShelterForm.COLLAPSING && shelter.since() != fell) {
                fell = shelter.since();
                if (watchingGround) cues.add(Cue.DOME_FALLS);
            }
            // A new strike, even on the same block, is a new hot spot with its own end.
            var hot = field.hotspot();
            if (hot != null && !hot.equals(struck)) {
                struck = hot;
                if (watchingGround) cues.add(Cue.HOTSPOT);
            }
        }
        watchingGround = true;
        cloud(field == null ? CloudForm.NONE : field.cloud().form(),
                field == null ? NONE : field.cloud().phaseStart(), now, cues);
        return cues;
    }

    /** Only the sky, from beyond the nearby scene. Coming close again, the ground starts afresh. */
    EnumSet<Cue> far(UUID next, CloudForm form, long phaseStart, long now) {
        follow(next);
        watchingGround = false;
        var cues = EnumSet.noneOf(Cue.class);
        cloud(form, phaseStart, now, cues);
        return cues;
    }

    /** Nothing of the exam in sight: whatever shows next has already begun. */
    void forget() {
        session = null;
        watchingGround = watchingCloud = false;
        rose = fell = swelled = thunderFor = NONE;
        struck = null;
    }

    private void follow(UUID next) {
        if (!next.equals(session)) {
            forget();
            session = next;
        }
    }

    /** The cloud is followed through both views, so walking closer or away neither repeats nor drops its roll. */
    private void cloud(CloudForm form, long phaseStart, long now, EnumSet<Cue> cues) {
        if (form == CloudForm.SUPERCELL && phaseStart != swelled) {
            swelled = phaseStart;
            if (watchingCloud) thunderFor = phaseStart;
        }
        watchingCloud = true;
        if (thunderFor == NONE) return;
        long late = now - thunderFor - GraduationStormRenderer.SUPER_FLASH_TICKS[0];
        if (form != CloudForm.SUPERCELL || late >= THUNDER_LATE) {
            thunderFor = NONE;
        } else if (late >= 0) {
            thunderFor = NONE;
            cues.add(Cue.THUNDER);
        }
    }
}
