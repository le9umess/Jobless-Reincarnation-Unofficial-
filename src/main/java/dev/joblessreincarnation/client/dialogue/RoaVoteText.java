package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Vote progress is meaningful only until a later ballot, its outcome or the chapter cue. */
final class RoaVoteText {
    private static final String NOTICE = "message.jobless_reincarnation.roa_timeskip.";
    private static final String QUESTION = "dialogue.jobless_reincarnation.roa_timeskip.";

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
            case NARRATION -> line.npcId() == -1 && text.startsWith(NOTICE);
            case TALK -> text.equals(QUESTION + "vote") || text.equals(QUESTION + "confirm")
                    || text.equals(QUESTION + "force_confirm") || text.equals(NOTICE + "waiting");
            case CLOSE -> false;
        };
    }

    private RoaVoteText() {}
}
