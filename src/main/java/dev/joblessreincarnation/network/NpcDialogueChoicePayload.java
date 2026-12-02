package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** The server maps the index back to the choices it offered this player at this revision. */
public record NpcDialogueChoicePayload(UUID sessionId, long revision, int choice) implements CustomPacketPayload {
    public static final int CLOSE = -1;
    public static final Type<NpcDialogueChoicePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc_dialogue_choice"));
    public static final StreamCodec<FriendlyByteBuf, NpcDialogueChoicePayload> STREAM_CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeUUID(value.sessionId);
                buf.writeVarLong(value.revision);
                buf.writeVarInt(value.choice);
            },
            buf -> new NpcDialogueChoicePayload(buf.readUUID(), buf.readVarLong(), buf.readVarInt()));

    @Override public Type<NpcDialogueChoicePayload> type() { return TYPE; }
}
