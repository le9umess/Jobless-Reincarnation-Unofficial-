package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Private, live conversations. The calendar and the course attachments remain the gameplay authorities. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RoxyDialogues {
    static final String PREFIX = "dialogue.jobless_reincarnation.roxy.";
    private static final UUID NO_ENTITY = new UUID(0, 0);
    private static final Map<ServerPlayer, Session> OPEN = new IdentityHashMap<>();
    private static final int READ_TICKS = 6000;

    record Option(Component label, Runnable select) {}

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final RoxyTutorEntity tutor;
        List<Option> options = List.of();
        long revision, expires;

        Session(RoxyTutorEntity tutor) { this.tutor = tutor; }
    }

    static void begin(ServerPlayer player, RoxyTutorEntity tutor) {
        close(player);
        OPEN.put(player, new Session(tutor));
    }

    static Option option(String label, Runnable select) {
        return new Option(Component.translatable(PREFIX + "choice." + label), select);
    }

    static Option dismiss(String label) { return option(label, () -> {}); }

    /** Keep an idle tutor at her teaching spot while a nearby student reads the open conversation. */
    static boolean hasReader(RoxyTutorEntity tutor) {
        for (Session session : OPEN.values()) {
            if (session.tutor == tutor && session.revision > 0) return true;
        }
        return false;
    }

    static void say(ServerPlayer p, RoxyTutorEntity tutor, Component line, Option... options) {
        show(p, tutor, List.of(line), options);
    }

    static void show(ServerPlayer p, RoxyTutorEntity tutor, List<Component> pages, Option... choices) {
        Session s = OPEN.get(p);
        if (s == null || s.tutor != tutor) {
            if (!tutor.validConversationPlayer(p)) return;
            begin(p, tutor);
            s = OPEN.get(p);
        }
        s.options = List.of(choices);
        s.expires = p.serverLevel().getGameTime() + READ_TICKS;
        packet(p, s, Mode.TALK, pages, s.options.stream().map(Option::label).toList());
    }

    public static void answer(ServerPlayer p, NpcDialogueChoicePayload answer) {
        Session s = OPEN.get(p);
        if (s == null || !s.id.equals(answer.sessionId()) || s.revision != answer.revision()) return;
        if (answer.choice() == NpcDialogueChoicePayload.CLOSE || !valid(p, s)) {
            close(p);
            return;
        }
        if (answer.choice() < 0 || answer.choice() >= s.options.size()) return;
        Option selected = s.options.get(answer.choice());
        s.options = List.of();
        long revision = s.revision;
        selected.select().run();
        if (OPEN.get(p) == s && s.revision == revision) close(p);
    }

    private static boolean valid(ServerPlayer p, Session s) {
        return s.tutor.validConversationPlayer(p) && p.serverLevel().getGameTime() < s.expires;
    }

    private static void packet(ServerPlayer p, Session s, Mode mode, List<Component> pages, List<Component> choices) {
        RoxyTutorEntity tutor = s.tutor;
        PacketDistributor.sendToPlayer(p, new NpcDialoguePayload(mode, s.id, ++s.revision,
                tutor.level().dimension().location(), tutor.getId(), tutor.getUUID(), tutor.getName(), pages, choices));
    }

    private static void close(ServerPlayer p) {
        Session s = OPEN.remove(p);
        if (s != null && s.revision > 0) packet(p, s, Mode.CLOSE, List.of(), List.of());
    }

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

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (OPEN.isEmpty()) return;
        var it = OPEN.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            ServerPlayer p = entry.getKey();
            Session s = entry.getValue();
            if (p.getServer() == e.getServer() && !valid(p, s)) {
                it.remove();
                if (s.revision > 0) packet(p, s, Mode.CLOSE, List.of(), List.of());
            }
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { OPEN.remove(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) close(p);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) close(p);
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) {
        OPEN.keySet().removeIf(p -> p.getServer() == e.getServer());
    }

    private RoxyDialogues() {}
}
