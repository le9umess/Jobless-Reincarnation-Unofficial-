package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.site.IslandSurveyBook.Award;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import org.jetbrains.annotations.Nullable;

/** The inventory and its receipts must be serialized in the same player snapshot.
 * This attachment is never synced. A borrowed souvenir does not tell us who collected it. */
public final class SurveyClaims {
    private static final String BONUS = "welcome", PAID = "received", NOTICES = "notified";
    public static final SurveyClaims EMPTY = new SurveyClaims(new CompoundTag());
    private final Tag saved;

    private SurveyClaims(Tag saved) { this.saved = saved; }

    public static final IAttachmentSerializer<Tag, SurveyClaims> SERIALIZER = new IAttachmentSerializer<>() {
        @Override public SurveyClaims read(IAttachmentHolder holder, Tag raw, HolderLookup.Provider provider) {
            return new SurveyClaims(raw.copy());
        }

        @Override public Tag write(SurveyClaims payload, HolderLookup.Provider provider) {
            return payload.saved.copy();
        }
    };

    static SurveyClaims read(ServerPlayer player) {
        return player.hasData(ModAttachments.SURVEY_CLAIMS) ? player.getData(ModAttachments.SURVEY_CLAIMS) : EMPTY;
    }

    private static String key(UUID world, UUID player) { return world + "/" + player; }

    private @Nullable CompoundTag ledger(UUID world, UUID owner) {
        if (!(saved instanceof CompoundTag root)) return null;
        String key = key(world, owner);
        if (!root.contains(key)) return new CompoundTag();
        if (!root.contains(key, Tag.TAG_COMPOUND)) return null;
        var row = root.getCompound(key);
        if (!row.contains(BONUS, Tag.TAG_BYTE) || (row.getByte(BONUS) & ~1) != 0
                || !row.contains(PAID, Tag.TAG_COMPOUND) || !row.contains(NOTICES, Tag.TAG_COMPOUND)) return null;
        return row;
    }

    enum Status { OPEN, NOTIFIED, PAID, INVALID }

    Status status(Award award) {
        var row = ledger(award.world(), award.player());
        if (row == null) return Status.INVALID;
        for (var state : new String[]{PAID, NOTICES}) {
            var ids = row.getCompound(state);
            if (!ids.contains(award.key())) continue;
            if (!ids.contains(award.key(), Tag.TAG_BYTE) || ids.getByte(award.key()) != 1) return Status.INVALID;
            return state.equals(PAID) ? Status.PAID : Status.NOTIFIED;
        }
        return Status.OPEN;
    }

    boolean firstGift(Award award) {
        var row = ledger(award.world(), award.player());
        return row != null && award.first() && !row.getBoolean(BONUS);
    }

    SurveyClaims record(Award award, boolean paid) {
        var current = status(award);
        if (current == Status.PAID || current == Status.INVALID || !paid && current == Status.NOTIFIED) return this;
        var root = ((CompoundTag) saved).copy();
        String who = key(award.world(), award.player());
        var row = root.getCompound(who);
        var issued = row.getCompound(PAID);
        var notices = row.getCompound(NOTICES);
        if (paid) {
            issued.putBoolean(award.key(), true);
            notices.remove(award.key());
        } else notices.putBoolean(award.key(), true);
        row.put(PAID, issued);
        row.put(NOTICES, notices);
        row.putBoolean(BONUS, row.getBoolean(BONUS) || paid && firstGift(award));
        root.put(who, row);
        return new SurveyClaims(root);
    }
}
