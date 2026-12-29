package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Vote progress is meaningful only until a later ballot, its outcome or the chapter cue. */
final class RoaVoteText {
    private static final String NOTICE = "message.jobless_reincarnation.roa_timeskip.";
    private static final String QUESTION = "dialogue.jobless_reincarnation.roa_timeskip.";

    // Spectators do not normally open NPC conversations. A question addressed to the
    // receiving player may be a shared ballot or the continuation of their own first trip.
    // Authorization and receipt validation still live entirely on the server.
    static boolean spectatorPrompt(int id, UUID viewer, NpcDialoguePayload line) {
        if (line.mode() != NpcDialoguePayload.Mode.TALK || id < 0 || id != line.npcId()
                || !viewer.equals(line.npcUuid()) || line.pages().size() != 1) return false;
        String question = key(line.pages().getFirst());
        if (question.equals(QUESTION + "vote")) return true;
        if (line.choices().size() != 2) return false;
        String who = key(line.speaker());
        String first = key(line.choices().getFirst());
        String last = key(line.choices().getLast());
        if (who.equals("screen.jobless_reincarnation.tp1.title")) {
            String vote = "dialogue.jobless_reincarnation.tp1.vote.";
            String resume = "screen.jobless_reincarnation.tp1.single.";
            return question.equals(vote + "prompt_body") && first.equals(vote + "agree") && last.equals(vote + "disagree")
                    || question.equals("message.jobless_reincarnation.tp1.resume")
                        && first.equals(resume + "confirm") && last.equals(resume + "cancel");
        }
        String voyage = "message.jobless_reincarnation.voyage.";
        if (!who.equals("item.jobless_reincarnation.diary") || !last.equals(voyage + "later")) return false;
        return question.equals(voyage + "depart_offer") && first.equals(voyage + "depart")
                || (question.equals(voyage + "return_offer") || question.equals(voyage + "recovery"))
                    && first.equals(voyage + "return");
    }

    private static String key(Component page) {
        return page.getContents() instanceof TranslatableContents text ? text.getKey() : "";
    }

    static boolean waiting(NpcDialoguePayload line) {
        if (line.mode() != NpcDialoguePayload.Mode.NARRATION || line.npcId() != -1 || line.pages().size() != 1)
            return false;
        String text = key(line.pages().getFirst());
        return text.equals(NOTICE + "voted") || text.equals(NOTICE + "waiting");
    }

    static boolean supersedesWaiting(NpcDialoguePayload line) {
        if (line.pages().size() != 1) return false;
        String text = key(line.pages().getFirst());
        return switch (line.mode()) {
            case NARRATION -> line.npcId() == -1 && (text.startsWith(NOTICE)
                    || text.equals("message.jobless_reincarnation.sea_border.reopened_neutral"));
            case TALK -> text.equals(QUESTION + "vote") || text.equals(QUESTION + "confirm")
                    || text.equals(QUESTION + "force_confirm") || text.equals(NOTICE + "waiting");
            case CLOSE -> false;
        };
    }

    private RoaVoteText() {}
}
