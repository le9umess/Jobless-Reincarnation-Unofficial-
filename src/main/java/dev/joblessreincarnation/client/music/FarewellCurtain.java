package dev.joblessreincarnation.client.music;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.roa.farewell.PaulFarewell;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/** The exchange flag ends on knockout. The private cut still covers the following blindness. */
final class FarewellCurtain {
    private @Nullable Player viewer;
    private long start;

    static boolean knockout(NpcDialoguePayload cue) {
        return cue.mode() == NpcDialoguePayload.Mode.NARRATION && cue.pages().size() == 1 && cue.npcId() >= 0
                && cue.pages().getFirst().getContents() instanceof TranslatableContents line
                && line.getKey().equals(PaulFarewell.KNOCKOUT_KEY);
    }

    void start(Player player, long now) {
        viewer = player;
        start = now;
    }

    boolean active(Player player, long now) {
        if (viewer == null) return false;
        if (viewer == player && now >= start && now - start < PaulFarewell.BLACKOUT_TICKS) return true;
        clear();
        return false;
    }

    void clear() { viewer = null; }
}
