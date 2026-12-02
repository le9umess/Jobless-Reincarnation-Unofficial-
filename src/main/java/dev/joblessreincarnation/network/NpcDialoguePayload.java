package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Private presentation of one server-authored turn. The recipient resolves text in their own language. */
public record NpcDialoguePayload(Mode mode, UUID sessionId, long revision, ResourceLocation dimension,
                                 int npcId, UUID npcUuid, Component speaker,
                                 List<Component> pages, List<Component> choices) implements CustomPacketPayload {
    public enum Mode { TALK, NARRATION, CLOSE }

    public static final int MAX_PAGES = 32;
    public static final int MAX_CHOICES = 4;
    public static final Type<NpcDialoguePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc_dialogue"));
    private static final StreamCodec<RegistryFriendlyByteBuf, List<Component>> PAGES =
            ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_PAGES));
    private static final StreamCodec<RegistryFriendlyByteBuf, List<Component>> CHOICES =
            ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CHOICES));

    public NpcDialoguePayload {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(npcUuid);
        Objects.requireNonNull(speaker);
        pages = List.copyOf(pages);
        choices = List.copyOf(choices);
        if (revision < 0 || npcId < -1 || pages.size() > MAX_PAGES || choices.size() > MAX_CHOICES)
            throw new IllegalArgumentException("Invalid NPC dialogue bounds");
        if ((mode == Mode.CLOSE) != pages.isEmpty() || mode != Mode.TALK && !choices.isEmpty())
            throw new IllegalArgumentException("Invalid contents for NPC dialogue mode " + mode);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, NpcDialoguePayload> STREAM_CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeEnum(value.mode);
                buf.writeUUID(value.sessionId);
                buf.writeVarLong(value.revision);
                buf.writeResourceLocation(value.dimension);
                buf.writeVarInt(value.npcId);
                buf.writeUUID(value.npcUuid);
                ComponentSerialization.STREAM_CODEC.encode(buf, value.speaker);
                PAGES.encode(buf, value.pages);
                CHOICES.encode(buf, value.choices);
            },
            buf -> new NpcDialoguePayload(buf.readEnum(Mode.class), buf.readUUID(), buf.readVarLong(),
                    buf.readResourceLocation(), buf.readVarInt(), buf.readUUID(),
                    ComponentSerialization.STREAM_CODEC.decode(buf),
                    PAGES.decode(buf), CHOICES.decode(buf)));

    public void applyClient() {
        dev.joblessreincarnation.client.dialogue.NpcDialogueClient.receive(this);
    }

    @Override public Type<NpcDialoguePayload> type() { return TYPE; }
}
