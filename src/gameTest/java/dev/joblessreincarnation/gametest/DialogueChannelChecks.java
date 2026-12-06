package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.List;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;

/** Count the original line, including a speaker-attributed chat copy. */
public final class DialogueChannelChecks {
    public static boolean contains(Component message, String key) {
        if (message.getContents() instanceof TranslatableContents translation) {
            if (translation.getKey().equals(key)) return true;
            for (Object arg : translation.getArgs()) {
                if (arg instanceof Component body && contains(body, key)) return true;
            }
        }
        return message.getSiblings().stream().anyMatch(sibling -> contains(sibling, key));
    }

    public static long chatCount(List<ClientboundSystemChatPacket> messages, String key) {
        return messages.stream().filter(packet -> contains(packet.content(), key)).count();
    }

    public static boolean hasPage(NpcDialoguePayload message, String key) {
        return message.pages().stream().anyMatch(page -> contains(page, key));
    }

    static NpcDialoguePayload talk(Packet<?> packet) {
        return packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload turn
                && turn.mode()==NpcDialoguePayload.Mode.TALK ? turn : null;
    }
    static void choose(ServerPlayer player, NpcDialoguePayload turn, int index) {
        NpcDialogues.answer(player,new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), index));
    }

    private DialogueChannelChecks() {}
}
