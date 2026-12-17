package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import org.jetbrains.annotations.Nullable;

/** Personal receipts only. The world's calendar cannot give credit for a class, a dance or a gift. */
public record RoaStudy(int advancedCourses, Checkpoint checkpoint, boolean givenEris, boolean givenGhislaine,
                       boolean claimed, @Nullable Checkpoint missedAt, @Nullable Tag unreadable) {
    public enum Checkpoint { NONE, LEDGER, DANCE, TWO_YEARS, BIRTHDAY, OMEN }
    public static final int COURSES = 31;
    public static final RoaStudy EMPTY = new RoaStudy(0, Checkpoint.NONE, false, false, false, null, null);

    public static RoaStudy read(ServerPlayer player) {
        return player.hasData(ModAttachments.ROA_STUDY) ? player.getData(ModAttachments.ROA_STUDY) : EMPTY;
    }

    public boolean afterJump() { return checkpoint.compareTo(Checkpoint.TWO_YEARS) >= 0; }
    public boolean bothGiven() { return givenEris && givenGhislaine; }
    public boolean wroteLedger() { return missedAt == null ? checkpoint != Checkpoint.NONE : missedAt != Checkpoint.NONE; }
    public boolean attendedDance() {
        return missedAt == null ? checkpoint.compareTo(Checkpoint.DANCE) >= 0 : missedAt == Checkpoint.DANCE;
    }
    public boolean readyToVote() { return checkpoint == Checkpoint.DANCE && bothGiven(); }

    public boolean usable(RoaProgress history) {
        if (unreadable != null || (advancedCourses & ~history.courses()) != 0) return false;
        if (!history.tutor() && (advancedCourses != 0 || wroteLedger()
                || checkpoint == Checkpoint.BIRTHDAY || checkpoint == Checkpoint.OMEN)) return false;
        return !wroteLedger() || (history.courses() & COURSES) == COURSES;
    }

    public RoaStudy study(RoaProgress history, int bit) {
        if (!usable(history) || !history.tutor() || history.ride().isPresent() || Integer.bitCount(bit) != 1
                || (history.courses() & bit & COURSES) == 0 || (advancedCourses & bit) != 0) return this;
        return new RoaStudy(advancedCourses | bit, checkpoint, givenEris, givenGhislaine, claimed, missedAt, null);
    }

    public RoaStudy ledger(RoaProgress history) {
        if (!usable(history) || !history.tutor() || history.ride().isPresent()
                || (history.courses() & COURSES) != COURSES || checkpoint != Checkpoint.NONE) return this;
        return advance(Checkpoint.LEDGER);
    }

    public RoaStudy dance() { return checkpoint == Checkpoint.LEDGER ? advance(Checkpoint.DANCE) : this; }

    public RoaStudy give(boolean eris) {
        if (checkpoint != Checkpoint.DANCE || (eris ? givenEris : givenGhislaine)) return this;
        return new RoaStudy(advancedCourses, checkpoint, givenEris || eris, givenGhislaine || !eris, false, null, null);
    }

    /** Preserve the last real receipt for missed scenes, even after the player's own birthday. */
    public RoaStudy align() {
        if (unreadable != null || afterJump()) return this;
        return new RoaStudy(advancedCourses, Checkpoint.TWO_YEARS, givenEris, givenGhislaine, false,
                readyToVote() ? null : checkpoint, null);
    }

    public RoaStudy birthday() { return checkpoint == Checkpoint.TWO_YEARS ? advance(Checkpoint.BIRTHDAY) : this; }

    public RoaStudy claim() {
        if (checkpoint != Checkpoint.BIRTHDAY || claimed) return this;
        return new RoaStudy(advancedCourses, checkpoint, givenEris, givenGhislaine, true, missedAt, null);
    }

    public RoaStudy omen() { return checkpoint == Checkpoint.BIRTHDAY && claimed ? advance(Checkpoint.OMEN) : this; }

    private RoaStudy advance(Checkpoint next) {
        return new RoaStudy(advancedCourses, next, givenEris, givenGhislaine, claimed, missedAt, null);
    }

    private boolean consistent() {
        if ((advancedCourses & ~COURSES) != 0) return false;
        if (missedAt != null && (!afterJump() || missedAt.compareTo(Checkpoint.DANCE) > 0)) return false;
        if ((givenEris || givenGhislaine) && !attendedDance()) return false;
        if (afterJump() && (missedAt == null) != bothGiven()) return false;
        if (claimed && checkpoint.compareTo(Checkpoint.BIRTHDAY) < 0) return false;
        return checkpoint != Checkpoint.OMEN || claimed;
    }

    // Use a Tag serializer rather than a lossy fallback codec. Unknown records must survive saving,
    // cloning on death, and re-opening in a newer version without turning into a second staff.
    public static final IAttachmentSerializer<Tag, RoaStudy> SERIALIZER = new IAttachmentSerializer<>() {
        @Override public RoaStudy read(IAttachmentHolder holder, Tag raw, HolderLookup.Provider provider) {
            if (raw instanceof CompoundTag tag && tag.contains("version", Tag.TAG_INT) && tag.getInt("version") == 1
                    && tag.contains("advanced_courses", Tag.TAG_INT) && tag.contains("checkpoint", Tag.TAG_STRING)
                    && flag(tag, "wand_given_eris") && flag(tag, "wand_given_ghislaine")
                    && flag(tag, "aqua_heartia_claimed") && tag.size() == (tag.contains("missed_at") ? 7 : 6)) {
                try {
                    var saved = new RoaStudy(tag.getInt("advanced_courses"), Checkpoint.valueOf(tag.getString("checkpoint")),
                            tag.getBoolean("wand_given_eris"), tag.getBoolean("wand_given_ghislaine"),
                            tag.getBoolean("aqua_heartia_claimed"),
                            tag.contains("missed_at") ? Checkpoint.valueOf(tag.getString("missed_at")) : null, null);
                    if (saved.consistent()) return saved;
                } catch (IllegalArgumentException unknownStage) {
                    // Keep the original record below.
                }
            }
            return new RoaStudy(0, Checkpoint.NONE, false, false, false, null, raw.copy());
        }

        private boolean flag(CompoundTag tag, String key) {
            return tag.contains(key, Tag.TAG_BYTE) && (tag.getByte(key) == 0 || tag.getByte(key) == 1);
        }

        @Override public Tag write(RoaStudy study, HolderLookup.Provider provider) {
            if (study.unreadable != null) return study.unreadable.copy();
            CompoundTag tag = new CompoundTag();
            tag.putInt("version", 1);
            tag.putInt("advanced_courses", study.advancedCourses);
            tag.putString("checkpoint", study.checkpoint.name());
            tag.putBoolean("wand_given_eris", study.givenEris);
            tag.putBoolean("wand_given_ghislaine", study.givenGhislaine);
            tag.putBoolean("aqua_heartia_claimed", study.claimed);
            if (study.missedAt != null) tag.putString("missed_at", study.missedAt.name());
            return tag;
        }
    };
}
