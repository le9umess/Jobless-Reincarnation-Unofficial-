package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.CastingData;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.registry.ModAttachments;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/** Read-only view of the student's real key assignments, shared by input and server validation. */
public final class GraduationRecallSlots {
    public static final ResourceLocation TRIAL_SPELL =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "cumulonimbus");

    public static int trialSlot(Player player) {
        if (!player.hasData(ModAttachments.CASTING)) return -1;
        CastingData data = player.getData(ModAttachments.CASTING);
        for (int slot = 0; slot < CastingData.SLOT_COUNT; slot++) {
            if (data.spellAt(player, slot) == SpellCatalog.ICICLE_FIELD) return slot;
        }
        return -1;
    }

    /** A negative trial slot asks for the ordinary bar. An out-of-date binding never exposes a second ice spell. */
    public static @Nullable ResourceLocation spellAt(Player player, int trialSlot, int slot) {
        if (!player.hasData(ModAttachments.CASTING)) return null;
        SpellCatalog bound = player.getData(ModAttachments.CASTING).spellAt(player, slot);
        if (bound == null) return null;
        if (trialSlot >= 0 && bound == SpellCatalog.ICICLE_FIELD)
            return slot == trialSlot ? TRIAL_SPELL : null;
        if (trialSlot >= 0 && bound == SpellCatalog.CUMULONIMBUS) return null;
        return bound.id();
    }

    /** First G tap with no usable history follows the ordinary catalog order, including after an ice-slot remap. */
    public static @Nullable ResourceLocation previousOrNext(Player player, int trialSlot, ResourceLocation selected,
                                                           @Nullable ResourceLocation previous) {
        if (previous != null && !previous.equals(selected) && bound(player, trialSlot, previous)) return previous;
        SpellCatalog current = trialSlot >= 0 && TRIAL_SPELL.equals(selected) ? SpellCatalog.ICICLE_FIELD : SpellCatalog.byId(selected);
        SpellCatalog[] catalog = SpellCatalog.values();
        int first = current == null ? 0 : current.ordinal() + 1;
        for (int i = 0; i < catalog.length; i++) {
            SpellCatalog candidate = catalog[(first + i) % catalog.length];
            if (trialSlot >= 0 && candidate == SpellCatalog.CUMULONIMBUS) continue;
            ResourceLocation id = trialSlot >= 0 && candidate == SpellCatalog.ICICLE_FIELD ? TRIAL_SPELL : candidate.id();
            if (!id.equals(selected) && bound(player, trialSlot, id)) return id;
        }
        return null;
    }

    private static boolean bound(Player player, int trialSlot, ResourceLocation id) {
        for (int slot = 0; slot < CastingData.SLOT_COUNT; slot++) {
            if (id.equals(spellAt(player, trialSlot, slot))) return true;
        }
        return false;
    }

    private GraduationRecallSlots() {}
}
