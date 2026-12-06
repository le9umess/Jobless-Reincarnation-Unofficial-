package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Roxy's dialogue copy and local or remote graduation notices. */
public final class RoxyDialogues {
    static final String PREFIX = "dialogue.jobless_reincarnation.roxy.";
    private static final UUID NO_ENTITY = new UUID(0, 0);

    static Option option(String label, Runnable select) {
        return new Option(Component.translatable(PREFIX + "choice." + label), select);
    }

    static Option dismiss(String label) { return option(label, () -> {}); }

    private static Component name(@Nullable RoxyTutorEntity tutor) {
        return tutor != null ? tutor.getName() : Component.translatable("entity.jobless_reincarnation.roxy_tutor");
    }

    static Component attributed(@Nullable RoxyTutorEntity tutor, Component line) {
        return Component.translatable(PREFIX + "chat", name(tutor), line);
    }

    static void narrate(ServerPlayer p, @Nullable RoxyTutorEntity tutor, Component line) {
        narrate(p, tutor, line, UUID.randomUUID());
    }

    static void narrate(ServerPlayer p, @Nullable RoxyTutorEntity tutor, Component line, UUID noticeId) {
        boolean local = tutor != null && tutor.level() == p.level() && tutor.isAlive() && !tutor.isRemoved();
        PacketDistributor.sendToPlayer(p, new NpcDialoguePayload(Mode.NARRATION, noticeId, 0,
                p.level().dimension().location(), local ? tutor.getId() : -1, local ? tutor.getUUID() : NO_ENTITY,
                name(tutor), List.of(line), List.of()));
    }

    /** Kept for integrations that dispatched the original Roxy choice packet directly. */
    public static void answer(ServerPlayer player, dev.joblessreincarnation.network.NpcDialogueChoicePayload choice) {
        NpcDialogues.answer(player, choice);
    }

    private RoxyDialogues() {}
}
