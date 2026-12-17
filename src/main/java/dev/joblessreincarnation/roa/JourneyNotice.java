package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** A single replaceable aside for one traveller. Does not own or answer an interactive NPC turn. */
final class JourneyNotice {
    private static final Map<ServerPlayer, JourneyNotice> ACTIVE = new WeakHashMap<>();
    private static final UUID NONE = new UUID(0, 0);
    private final UUID id;
    private long revision;
    private boolean visible;

    static JourneyNotice of(ServerPlayer player) {
        return ACTIVE.computeIfAbsent(player, key -> new JourneyNotice(key.getUUID()));
    }

    private JourneyNotice(UUID traveller) {
        // v3, disjoint from NpcDialogues.Session's random v4 identifiers.
        id = UUID.nameUUIDFromBytes(("jobless_reincarnation:roa_travel/" + traveller + "/" + UUID.randomUUID())
                .getBytes(StandardCharsets.UTF_8));
    }

    void replace(ServerPlayer owner, @Nullable RoaActor actor, Component line) {
        visible = true;
        PacketDistributor.sendToPlayer(owner, new NpcDialoguePayload(Mode.NARRATION, id, ++revision,
                owner.level().dimension().location(), actor == null ? -1 : actor.getId(),
                actor == null ? NONE : actor.getUUID(), actor == null ? Component.empty() : actor.getName(),
                List.of(line), List.of()));
    }

    void dismiss(ServerPlayer owner) {
        if (!visible) return;
        visible = false;
        if (owner.hasDisconnected()) return;
        PacketDistributor.sendToPlayer(owner, new NpcDialoguePayload(Mode.CLOSE, id, ++revision,
                owner.level().dimension().location(), -1, NONE, Component.empty(), List.of(), List.of()));
    }
}
