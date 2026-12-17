package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import dev.joblessreincarnation.roa.BoreasHost;
import dev.joblessreincarnation.roa.RoaActor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/** Visual identity and orthographic portrait framing for each speaking NPC. */
enum DialogueSpeaker {
    ROXY("roxy", 96f, 7f / 16f, 12, 40.5f, 1.348f),
    PAUL("paul", 86f, 0.62f, 8, 37.0f, 1.85f),
    ZENITH("zenith", 88f, 0.56f, 8, 37.0f, 1.70f),
    LILIA("lilia", 88f, 0.56f, 8, 37.0f, 1.70f),
    SYLPHIETTE("sylphiette", 122f, 0.28f, 8, 44.0f, 0.967f),
    ERIS("eris", 108f, .36f, 8, 42f, 1.21f),
    ERIS_12("eris", 94f, .51f, 8, 39f, 1.396f),
    GHISLAINE("ghislaine", 80f, .64f, 8, 36f, 1.79f),
    PHILIP("philip", 86f, .60f, 8, 37f, 1.71f),
    SAUROS("sauros", 83f, .62f, 8, 37f, 1.794f),
    COMMON("common", 0, 0, 0, 0, 0);

    private final ResourceLocation emblem;
    private final ResourceLocation optionMark;
    private final ResourceLocation optionMarkLit;
    private final float talkScale;
    private final float talkFeetOffset;
    private final int talkXOffset;
    private final float medallionScale;
    private final float medallionFaceMid;

    DialogueSpeaker(String key, float talkScale, float talkFeetOffset, int talkXOffset,
                    float medallionScale, float medallionFaceMid) {
        this.emblem = sprite("emblem_" + key);
        this.optionMark = sprite("option_mark_" + key);
        this.optionMarkLit = sprite("option_mark_" + key + "_lit");
        this.talkScale = talkScale;
        this.talkFeetOffset = talkFeetOffset;
        this.talkXOffset = talkXOffset;
        this.medallionScale = medallionScale;
        this.medallionFaceMid = medallionFaceMid;
    }

    ResourceLocation emblem() { return emblem; }
    ResourceLocation optionMark() { return optionMark; }
    ResourceLocation optionMarkLit() { return optionMarkLit; }
    float talkScale() { return talkScale; }
    float talkFeetOffset() { return talkFeetOffset; }
    int talkXOffset() { return talkXOffset; }
    float medallionScale() { return medallionScale; }
    float medallionFaceMid() { return medallionFaceMid; }

    boolean matches(@Nullable LivingEntity actor) {
        return switch (this) {
            case ROXY -> actor instanceof RoxyTutorEntity;
            case PAUL -> actor instanceof FamilyResidentEntity r && r.member() == FamilyResidentEntity.Member.PAUL;
            case ZENITH -> actor instanceof FamilyResidentEntity r && r.member() == FamilyResidentEntity.Member.ZENITH;
            case LILIA -> actor instanceof FamilyResidentEntity r && r.member() == FamilyResidentEntity.Member.LILIA;
            case SYLPHIETTE -> actor instanceof SylphietteEntity;
            case ERIS -> actor instanceof RoaActor a && a.isEris() && !a.olderEris();
            case ERIS_12 -> actor instanceof RoaActor a && a.isEris() && a.olderEris();
            case GHISLAINE -> actor instanceof RoaActor a && !a.isEris();
            case PHILIP -> actor instanceof BoreasHost host && host.philip();
            case SAUROS -> actor instanceof BoreasHost host && !host.philip();
            case COMMON -> false;
        };
    }

    static @Nullable DialogueSpeaker resolve(@Nullable LivingEntity actor, NpcDialoguePayload payload) {
        if (actor instanceof RoxyTutorEntity) return ROXY;
        if (actor instanceof FamilyResidentEntity resident) {
            return switch (resident.member()) {
                case PAUL -> PAUL;
                case ZENITH -> ZENITH;
                case LILIA -> LILIA;
            };
        }
        if (actor instanceof SylphietteEntity) return SYLPHIETTE;
        if (actor instanceof RoaActor a) {
            if (!a.isEris()) return GHISLAINE;
            return a.olderEris() ? ERIS_12 : ERIS;
        }
        if (actor instanceof BoreasHost host) return host.philip() ? PHILIP : SAUROS;
        if (actor instanceof dev.joblessreincarnation.npc.TownsfolkEntity) return COMMON;
        if (payload.speaker().getContents() instanceof TranslatableContents name) {
            if (name.getKey().equals("entity.jobless_reincarnation.carriage_driver")
                    || name.getKey().equals("entity.jobless_reincarnation.carriage")) return COMMON;
            if (name.getKey().equals("entity.jobless_reincarnation.philip_boreas")) return PHILIP;
            if (name.getKey().equals("entity.jobless_reincarnation.sauros_boreas")) return SAUROS;
            if (name.getKey().equals("entity.jobless_reincarnation.eris_boreas")) return ERIS;
            if (name.getKey().equals("entity.jobless_reincarnation.ghislaine_dedoldia")) return GHISLAINE;
        }
        if (payload.mode() == NpcDialoguePayload.Mode.TALK && payload.npcId() >= 0) return null;
        if (payload.speaker().getContents() instanceof TranslatableContents tc) {
            String key = tc.getKey();
            if (key.endsWith("roxy_tutor")) return ROXY;
            if (key.endsWith("paul_greyrat")) return PAUL;
            if (key.endsWith("zenith_greyrat")) return ZENITH;
            if (key.endsWith("lilia_greyrat")) return LILIA;
            if (key.endsWith("sylphiette")) return SYLPHIETTE;
        }
        return payload.npcId() < 0 ? ROXY : null;
    }

    private static ResourceLocation sprite(String name) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "dialogue/" + name);
    }
}
