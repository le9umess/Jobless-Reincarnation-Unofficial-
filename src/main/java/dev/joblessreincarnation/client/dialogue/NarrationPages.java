package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.List;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Per-page classifier distinguishing non-spoken narration, stage actions, system notices and rules
 * from character-spoken lines across both interactive {@code TALK} turns (including mixed multi-page turns),
 * bottom {@code NARRATION} strips, and conversation {@code LOG} history.
 *
 * <p>Server hook points (zero payload codec change):
 * <ul>
 *   <li>Wrap any individual narration page with {@code page.copy().withStyle(s -> s.withInsertion("jr:narration"))}
 *       (explicitly forces plain narration, even inside a mixed {@code TALK} turn).</li>
 *   <li>Wrap any spoken line with {@code page.copy().withStyle(s -> s.withInsertion("jr:speech"))}
 *       to explicitly keep portrait and nameplate regardless of key fallback.</li>
 *   <li>Or send {@code speaker = Component.empty()} for pure narration packets.</li>
 * </ul>
 */
final class NarrationPages {
    static final String NARRATION_MARKER = "jr:narration";
    static final String SPEECH_MARKER = "jr:speech";

    /** Prefixes where every audited key across the entire mod is non-spoken narration or system text. */
    private static final List<String> NARRATION_PREFIXES = List.of(
            "message.jobless_reincarnation.roa_timeskip.",
            "message.jobless_reincarnation.carriage.",
            "message.jobless_reincarnation.roa_event.",
            "message.jobless_reincarnation.roa_sunday.",
            "message.jobless_reincarnation.roa_banquet.",
            "message.jobless_reincarnation.roa_wands.",
            "message.jobless_reincarnation.roa_bday10.",
            "message.jobless_reincarnation.roa_omen.",
            "message.jobless_reincarnation.roa_farewell."
    );

    /** Audited non-spoken keys inside mixed namespaces (leaving every character-spoken line untouched). */
    private static final Set<String> NARRATION_KEYS = Set.of(
            // Escort narration & ride hints (gate_coach, market_lanes, mansion_gate stay spoken by Ghislaine)
            "message.jobless_reincarnation.roa_escort.wake_1",
            "message.jobless_reincarnation.roa_escort.wake_2",
            "message.jobless_reincarnation.roa_escort.untie",
            "message.jobless_reincarnation.roa_escort.nap_arrive",
            "message.jobless_reincarnation.roa_escort.read_hint",
            "message.jobless_reincarnation.roa_escort.skip_hint",

            // Tutor / estate actions & system notices (slap_hit vs spoken eris.slap; corrupt data notice)
            "message.jobless_reincarnation.roa_tutor.eris.slap_hit",
            "message.jobless_reincarnation.roa_tutor.ghislaine.leading",
            "message.jobless_reincarnation.roa_tutor.ghislaine.stuck_teleport",
            "message.jobless_reincarnation.roa_tutor.icebreak.prompt",
            "message.jobless_reincarnation.roa_tutor.ask_guard",
            "message.jobless_reincarnation.roa_study.corrupt",

            // Farewell & Paul duel non-spoken notices
            "roa.jobless_reincarnation.farewell.knockout",
            "roa.jobless_reincarnation.farewell.terrain",
            "duel.jobless_reincarnation.paul.already",
            "duel.jobless_reincarnation.paul.busy",
            "duel.jobless_reincarnation.paul.edge",
            "duel.jobless_reincarnation.paul.invite_hint",
            "duel.jobless_reincarnation.paul.wait",

            // Graduation non-spoken status lines
            "message.jobless_reincarnation.graduation.on_way",
            "message.jobless_reincarnation.graduation.exam.out_of_range",

            // Roa event, banquet, wands, omen, sunday & timeskip non-spoken TALK pages
            "dialogue.jobless_reincarnation.roa_event.reconfirm",
            "dialogue.jobless_reincarnation.roa_sunday.bookshop.notice",
            "dialogue.jobless_reincarnation.roa.shop.books",
            "dialogue.jobless_reincarnation.roa.shop.supplies",
            "dialogue.jobless_reincarnation.roa.coach.board",
            "dialogue.jobless_reincarnation.roa_banquet.prepare",
            "dialogue.jobless_reincarnation.roa_banquet.steps",
            "dialogue.jobless_reincarnation.roa_wands.need_wand",
            "dialogue.jobless_reincarnation.roa_wands.confirm",
            "dialogue.jobless_reincarnation.roa_wands.already_given",
            "dialogue.jobless_reincarnation.roa_omen.borrow_staff",
            "dialogue.jobless_reincarnation.roa_timeskip.confirm",
            "dialogue.jobless_reincarnation.roa_timeskip.vote",
            "dialogue.jobless_reincarnation.roa_timeskip.force_confirm",

            // In-dialogue flip-book pages (Eris's ledger & Six-Continent Languages notes)
            "book.jobless_reincarnation.roa.eris_ledger.title",
            "book.jobless_reincarnation.roa.eris_ledger.1",
            "book.jobless_reincarnation.roa.eris_ledger.2",
            "book.jobless_reincarnation.roa.languages.title",
            "book.jobless_reincarnation.roa.languages.1",
            "book.jobless_reincarnation.roa.languages.2",

            // Lesson progress header & basic lesson third-person quiz prompts & retry hints
            "dialogue.jobless_reincarnation.roa.lesson.progress_header",
            "dialogue.jobless_reincarnation.roa.lesson.read_question",
            "dialogue.jobless_reincarnation.roa.lesson.read_again",
            "dialogue.jobless_reincarnation.roa.lesson.count_question",
            "dialogue.jobless_reincarnation.roa.lesson.count_again",

            // Advanced reading narration & quiz feedback
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.start",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.flashback",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.question",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.wrong_place",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.wrong_price",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.done",
            "dialogue.jobless_reincarnation.roa.lesson.adv_reading.reviewed",

            // Advanced arithmetic narration & quiz feedback
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.start",
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.flashback",
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.question",
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.wrong_swap",
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.done",
            "dialogue.jobless_reincarnation.roa.lesson.adv_arithmetic.reviewed",

            // Advanced magic narration & quiz feedback
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.start",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.flashback",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.step1_question",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.step1_wrong",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.step2_question",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.step2_wrong",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.done",
            "dialogue.jobless_reincarnation.roa.lesson.adv_magic.reviewed",

            // Advanced footwork narration & third-person step instructions (cue_first/cue_switch/wrong_step/ghislaine/eris stay spoken)
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.start",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.flashback",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.align",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.right",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.left",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.settle",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.return",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.done",
            "dialogue.jobless_reincarnation.roa.lesson.adv_footwork.reviewed",

            // Advanced sparring narration, non-spoken prompts & combat cues (open/close/ghislaine/ghislaine_win/ghislaine_loss stay spoken)
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.start",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.flashback",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.approach",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.cue",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.learner",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.partner",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.done",
            "dialogue.jobless_reincarnation.roa.lesson.adv_sparring.reviewed"
    );

    static boolean isNarration(NpcDialoguePayload payload, Component page) {
        String marker = explicitMarker(page);
        if (NARRATION_MARKER.equals(marker)) return true;
        if (SPEECH_MARKER.equals(marker)) return false;
        if (payload.speaker().getString().isEmpty()) return true;
        String key = translationKey(page);
        if (key.isEmpty()) return false;
        if (NARRATION_KEYS.contains(key)) return true;
        for (String prefix : NARRATION_PREFIXES) {
            if (key.startsWith(prefix)) return true;
        }
        return false;
    }

    private static String explicitMarker(Component page) {
        String direct = page.getStyle().getInsertion();
        if (NARRATION_MARKER.equals(direct) || SPEECH_MARKER.equals(direct)) return direct;
        for (Component sibling : page.getSiblings()) {
            String nested = sibling.getStyle().getInsertion();
            if (NARRATION_MARKER.equals(nested) || SPEECH_MARKER.equals(nested)) return nested;
        }
        return "";
    }

    private static String translationKey(Component page) {
        if (page.getContents() instanceof TranslatableContents tc) return tc.getKey();
        for (Component sibling : page.getSiblings()) {
            if (sibling.getContents() instanceof TranslatableContents tc) return tc.getKey();
        }
        return "";
    }

    private NarrationPages() {}
}
