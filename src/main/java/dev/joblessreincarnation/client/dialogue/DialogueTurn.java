package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.network.chat.Component;

/** One private conversation's read pages, offered answers and local history. */
final class DialogueTurn {
    private final List<Component> history = new ArrayList<>();
    private final BitSet readPages = new BitSet();
    private NpcDialoguePayload message;
    private boolean answered;

    DialogueTurn(NpcDialoguePayload first) { message = first; }
    NpcDialoguePayload message() { return message; }
    boolean answered() { return answered; }
    List<Component> history() { return List.copyOf(history); }

    static boolean sameSpeaker(NpcDialoguePayload a, NpcDialoguePayload b) {
        return a.npcId() == b.npcId() && a.npcUuid().equals(b.npcUuid()) && a.dimension().equals(b.dimension());
    }

    boolean advance(NpcDialoguePayload next) {
        if (next.mode() != NpcDialoguePayload.Mode.TALK || !next.sessionId().equals(message.sessionId())
                || next.revision() <= message.revision() || !sameSpeaker(next, message)) return false;
        message = next;
        answered = false;
        readPages.clear();
        return true;
    }

    void remember(NpcDialoguePayload displayed, int page) {
        if (message != displayed || page < 0 || page >= message.pages().size() || readPages.get(page)) return;
        readPages.set(page);
        Component line = message.pages().get(page);
        if (NarrationPages.isNarration(message, line)) {
            history.add(line);
        } else {
            add(message.speaker(), line);
        }
    }

    boolean choose(NpcDialoguePayload displayed, int choice, Component player) {
        if (message != displayed || answered || choice < 0 || choice >= message.choices().size()) return false;
        answered = true;
        add(player, message.choices().get(choice));
        return true;
    }

    private void add(Component speaker, Component line) {
        history.add(Component.translatable("dialogue.jobless_reincarnation.roxy.chat", speaker, line));
    }
}
