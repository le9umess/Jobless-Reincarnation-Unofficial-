package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.npc.SylphietteEntity;
import dev.joblessreincarnation.roa.BoreasHost;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.RikarisuGuard;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RuijerdActor;
import net.minecraft.network.chat.Component;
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
    RUIJERD("common", 81f, .64f, 8, 36f, 1.766f),
    GHISLAINE("ghislaine", 80f, .64f, 8, 36f, 1.79f),
    PHILIP("philip", 86f, .60f, 8, 37f, 1.71f),
    SAUROS("sauros", 83f, .62f, 8, 37f, 1.794f),
    // GUI pixels per world unit. V02NpcRenderer already applies each actor's model scale.
    ROWIN("common", 96f, .44f, 8, 40f, 1.35f),
    ROKUS("common", 96f, .44f, 8, 40f, 1.35f),
    ROKARI("common", 96f, .44f, 8, 40f, 1.35f),
    MIGURD_GIRL("common", 96f, .44f, 8, 40f, 1.35f),
    SNAKE("common", 80f, .64f, 8, 31f, 1.85f),
    BOAR("common", 75f, .72f, 8, 28f, 1.87f),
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
            case RUIJERD -> actor instanceof RuijerdActor;
            case GHISLAINE -> actor instanceof RoaActor a && !a.isEris();
            case PHILIP -> actor instanceof BoreasHost host && host.philip();
            case SAUROS -> actor instanceof BoreasHost host && !host.philip();
            case ROWIN, ROKUS, ROKARI, MIGURD_GIRL -> actor instanceof MigurdActor m && villager(m) == this;
            case SNAKE -> actor instanceof RikarisuGuard guard && guard.snake();
            case BOAR -> actor instanceof RikarisuGuard guard && !guard.snake();
            case COMMON -> false;
        };
    }

    private static DialogueSpeaker villager(MigurdActor actor) {
        return switch (actor.person()) {
            case ROWIN -> ROWIN;
            case ROKUS -> ROKUS;
            case ROKARI -> ROKARI;
            case GIRL -> MIGURD_GIRL;
        };
    }

    boolean relaysFrom(@Nullable LivingEntity anchor) {
        if (anchor == null) return false;
        if (anchor instanceof MigurdActor) {
            return this == ROWIN || this == ROKUS || this == ROKARI || this == RUIJERD || this == ERIS_12;
        }
        if (anchor instanceof RuijerdActor) return this == ERIS_12;
        return anchor instanceof RoaActor a && a.campTraveller() && this == RUIJERD;
    }

    // This lookup is presentation-only. Never replace the network anchor used for reach,
    // UUID checks, answers or session lifetime. Missing and ambiguous speakers stay blank.
    @Nullable LivingEntity portraitActor(@Nullable LivingEntity anchor) {
        if (anchor == null || !anchor.isAlive() || anchor.isRemoved()) return null;
        if (matches(anchor)) return anchor;
        if (!anchor.isAddedToLevel() || !relaysFrom(anchor)) return null;
        double range = anchor instanceof MigurdActor ? 10 : 24;
        var nearby = anchor.level().getEntitiesOfClass(LivingEntity.class, anchor.getBoundingBox().inflate(range),
                e -> e.isAlive() && !e.isRemoved() && matches(e) && e.distanceToSqr(anchor) <= range * range
                        && (!(e instanceof RoaActor a) || a.campTraveller()));
        return nearby.size() == 1 ? nearby.getFirst() : null;
    }

    private static final String ENTITY = "entity." + JoblessReincarnation.MOD_ID + ".";
    private static final String MIGURD = "dialogue." + JoblessReincarnation.MOD_ID + ".migurd.";
    private static final String VILLAGE_NOTICE = "message." + JoblessReincarnation.MOD_ID + ".migurd.";

    private static final String JOURNEY = "dialogue." + JoblessReincarnation.MOD_ID + ".journey.";
    private static final String GATE = "dialogue." + JoblessReincarnation.MOD_ID + ".rikarisu.gate.";

    // An interaction anchor at the pass can be Eris even when the guide speaks from below.
    // Validate the whole turn, including the differently named combat asides. matches(actor)
    // then decides whether either portrait renderer may use the actual model.
    private static DialogueSpeaker journey(String name, NpcDialoguePayload payload) {
        var role = name.equals(ENTITY + "ruijerd_superdia") ? RUIJERD
                : name.equals(ENTITY + "eris_boreas") ? ERIS_12 : COMMON;
        if (role == COMMON) return COMMON;
        for (var page : payload.pages()) {
            var author = switch (key(page)) {
                case JOURNEY + "party.invite", JOURNEY + "party.manage" -> role;
                case JOURNEY + "treant.eris_eager", JOURNEY + "treant.after_player_first",
                        JOURNEY + "treant.eris_step_in", JOURNEY + "treant.eris_upset", JOURNEY + "treant.clear_eris",
                        JOURNEY + "camp.eris_meat", JOURNEY + "pass.eris_awestruck", JOURNEY + "pass.eris_hook" -> ERIS_12;
                case JOURNEY + "treant.ruijerd_spot", JOURNEY + "treant.ruijerd_wood_tip",
                        JOURNEY + "treant.after_eris_first", JOURNEY + "treant.ruijerd_soothe",
                        JOURNEY + "treant.ruijerd_soothe_wet", JOURNEY + "treant.ruijerd_soothe_no_wood",
                        JOURNEY + "treant.clear_ruijerd", JOURNEY + "treant.clear_ruijerd_wet",
                        JOURNEY + "treant.clear_ruijerd_no_wood", JOURNEY + "treant.peaceful_demo",
                        JOURNEY + "camp.arrive_tip", JOURNEY + "camp.ruijerd_give_meat", JOURNEY + "camp.ruijerd_meat_full",
                        JOURNEY + "camp.ruijerd_spear_1", JOURNEY + "camp.ruijerd_spear_2", JOURNEY + "camp.ruijerd_dawn",
                        JOURNEY + "pass.ruijerd_rikarisu", JOURNEY + "pass.ruijerd_wait" -> RUIJERD;
                default -> COMMON;
            };
            if (author != role) return COMMON;
        }
        return role;
    }

    private static String key(Component text) {
        return text.getContents() instanceof TranslatableContents translated ? translated.getKey() : "";
    }

    // Every page must agree with the named speaker. In particular a visitor's two
    // first-person replies remain common even if their display name resembles a resident.
    private static DialogueSpeaker villagePage(String page, DialogueSpeaker role) {
        return switch (page) {
            case MIGURD + "gate.rowin_halt", MIGURD + "gate.branch_a.rowin_shock",
                    MIGURD + "gate.branch_b.rowin_shock", MIGURD + "gate.kin.rowin_relief",
                    MIGURD + "farewell.kin.rowin_call", MIGURD + "farewell.kin.rowin_gift",
                    MIGURD + "farewell.vouch.rowin_call", MIGURD + "farewell.vouch.rowin_gift",
                    MIGURD + "farewell.blade_reclaim_prompt", MIGURD + "farewell.blade_full",
                    MIGURD + "farewell.blade_already_claimed", MIGURD + "revisit.rowin_ask",
                    MIGURD + "revisit.rowin_response" -> ROWIN;
            case MIGURD + "gate.rokus_ask", MIGURD + "gate.branch_a.rokus_amulet",
                    MIGURD + "gate.branch_c.rokus_allow", MIGURD + "gate.kin.rokus_welcome",
                    MIGURD + "hearth.rokus_plan", MIGURD + "hearth.rokus_purpose",
                    MIGURD + "hearth.rokus_rest_offer", MIGURD + "meal.give",
                    MIGURD + "meal.already", MIGURD + "meal.full" -> ROKUS;
            case MIGURD + "farewell.kin.rokari_greet", MIGURD + "farewell.kin.rokari_bye",
                    MIGURD + "farewell.vouch.rokari_greet", MIGURD + "revisit.rokari_response" -> ROKARI;
            case MIGURD + "gate.ruijerd_defend", MIGURD + "gate.branch_c.ruijerd_vouch",
                    MIGURD + "gate.ruijerd_explain_telepathy", MIGURD + "hearth.ruijerd_town_limit",
                    MIGURD + "hearth.ruijerd_past_1", MIGURD + "hearth.ruijerd_past_2",
                    MIGURD + "hearth.ruijerd_past_3", MIGURD + "hearth.ruijerd_accept" -> RUIJERD;
            case MIGURD + "hearth.eris_nod" -> ERIS_12;
            case MIGURD + "party.busy_prompt" -> role;
            case VILLAGE_NOTICE + "girl_silent_nod" -> MIGURD_GIRL;
            case GATE + "snake_halt", GATE + "snake_repeat" -> SNAKE;
            case GATE + "boar_warn", GATE + "boar_repeat" -> BOAR;
            default -> COMMON;
        };
    }

    private static @Nullable DialogueSpeaker village(@Nullable LivingEntity actor, NpcDialoguePayload payload) {
        String name = key(payload.speaker());
        if (payload.pages().isEmpty()) return null;
        String first = key(payload.pages().getFirst());
        if (first.startsWith(JOURNEY)) return journey(name, payload);
        var role = switch (name) {
            case ENTITY + "rowin_migurdia" -> ROWIN;
            case ENTITY + "rokus_migurdia" -> ROKUS;
            case ENTITY + "rokari_migurdia" -> ROKARI;
            case ENTITY + "migurd_villager_girl" -> MIGURD_GIRL;
            case ENTITY + "rikarisu_guard_snake" -> SNAKE;
            case ENTITY + "rikarisu_guard_boar" -> BOAR;
            case ENTITY + "ruijerd_superdia" -> RUIJERD;
            case ENTITY + "eris_boreas" -> ERIS_12;
            default -> COMMON;
        };
        if (!first.startsWith(MIGURD) && !first.startsWith(GATE) && !first.startsWith(VILLAGE_NOTICE)) {
            // The revisit menu is intentionally silent. Only Rowin owns this particular prompt.
            if (role == ROWIN && payload.pages().size() == 1 && payload.pages().getFirst().equals(Component.empty())
                    && !payload.choices().isEmpty()
                    && key(payload.choices().getFirst()).equals(MIGURD + "revisit.choice.about_teacher"))
                return ROWIN.matches(actor) ? ROWIN : COMMON;
            if (actor instanceof MigurdActor || actor instanceof RikarisuGuard
                    || role != COMMON && role != RUIJERD && role != ERIS_12) return COMMON;
            return null;
        }
        if (role == COMMON) return COMMON;
        for (var page : payload.pages()) if (villagePage(key(page), role) != role) return COMMON;
        if ((role == SNAKE || role == BOAR || role == MIGURD_GIRL || first.equals(MIGURD + "party.busy_prompt"))
                && !role.matches(actor)) return COMMON;
        return role;
    }

    static @Nullable DialogueSpeaker resolve(@Nullable LivingEntity actor, NpcDialoguePayload payload) {
        var named = village(actor, payload);
        if (named != null) return named;
        if (actor instanceof RoxyTutorEntity) return ROXY;
        if (actor instanceof FamilyResidentEntity resident) {
            return switch (resident.member()) {
                case PAUL -> PAUL;
                case ZENITH -> ZENITH;
                case LILIA -> LILIA;
            };
        }
        if (actor instanceof SylphietteEntity) return SYLPHIETTE;
        if (actor instanceof RuijerdActor) return RUIJERD;
        if (actor instanceof RoaActor a) {
            if (!a.isEris()) return GHISLAINE;
            return a.olderEris() ? ERIS_12 : ERIS;
        }
        if (actor instanceof BoreasHost host) return host.philip() ? PHILIP : SAUROS;
        if (actor instanceof dev.joblessreincarnation.npc.TownsfolkEntity) return COMMON;
        if (payload.speaker().getContents() instanceof TranslatableContents name) {
            String key = name.getKey();
            if (key.equals("entity.jobless_reincarnation.ruijerd_superdia")
                    || key.equals("speaker.jobless_reincarnation.camp_ruijerd.stranger")
                    || key.equals("speaker.jobless_reincarnation.camp_ruijerd.ruijerd")) return RUIJERD;
            if (key.equals("speaker.jobless_reincarnation.camp_ruijerd.eris")) return ERIS_12;
            if (key.equals("diary.jobless_reincarnation.camp_ruijerd.title")) return COMMON;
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
