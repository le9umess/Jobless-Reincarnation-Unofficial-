package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.Nullable;

/** Pure checks on this viewer's HUD queue. No separate timer or state to outlive the speaker. */
final class NarrationRules {
    static boolean nearby(double distanceSquared) {
        return distanceSquared <= 64 * 64;
    }

    static boolean defersWarning(NpcDialoguePayload talk, @Nullable NpcDialoguePayload current,
                                 Stream<NpcDialoguePayload> queued) {
        if (talk.mode() != Mode.TALK || talk.npcId() < 0 || talk.pages().size() != 2
                || !matches(talk.pages().getFirst(), "message.jobless_reincarnation.roa_omen.ghislaine_eye")
                || !matches(talk.pages().getLast(), "dialogue.jobless_reincarnation.roa_omen.ghislaine_warn"))
            return false;
        return current != null && shock(current) || queued.anyMatch(NarrationRules::shock);
    }

    private static boolean shock(NpcDialoguePayload line) {
        return line.mode() == Mode.NARRATION && line.npcId() >= 0 && line.pages().size() == 1
                && matches(line.pages().getFirst(), "dialogue.jobless_reincarnation.roa_omen.eris_shock");
    }

    private static boolean matches(Component page, String key) {
        return page.getContents() instanceof TranslatableContents text && key.equals(text.getKey());
    }

    private NarrationRules() {}
}
