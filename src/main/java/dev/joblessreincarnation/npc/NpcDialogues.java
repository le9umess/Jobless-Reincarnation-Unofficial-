package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Private, live conversations. The calendar and the course attachments remain the gameplay authorities. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class NpcDialogues {
    private static final Map<ServerPlayer, Session> OPEN = new IdentityHashMap<>();
    private static final int READ_TICKS = 6000;

    public record Option(Component label, Runnable select) {}
    public enum Invitation { PAUL_DUEL, WATER_LESSON }

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final Entity speaker;
        @Nullable Component name;
        @Nullable Invitation invitation;
        @Nullable BooleanSupplier available;
        List<Option> options = List.of();
        long revision, expires;
        boolean personal;

        Session(Entity speaker) { this.speaker = speaker; }
    }

    static void begin(ServerPlayer player, Entity speaker) {
        close(player);
        OPEN.put(player, new Session(speaker));
    }

    public static boolean hasReader(Mob speaker) {
        return OPEN.values().stream().anyMatch(s -> s.speaker == speaker && s.revision > 0);
    }

    static @Nullable ServerPlayer reader(Mob speaker, @Nullable UUID preferred) {
        ServerPlayer nearest = null;
        for (var entry : OPEN.entrySet()) {
            var s = entry.getValue();
            var p = entry.getKey();
            if (s.speaker != speaker || s.revision == 0 || !valid(p, s)) continue;
            if (p.getUUID().equals(preferred)) return p;
            if (nearest == null || speaker.distanceToSqr(p) < speaker.distanceToSqr(nearest)) nearest = p;
        }
        return nearest;
    }

    public static @Nullable ServerPlayer invitee(Mob speaker, Invitation invitation) {
        for (var entry : OPEN.entrySet()) {
            var s = entry.getValue();
            if (s.speaker == speaker && s.invitation == invitation && valid(entry.getKey(), s)) return entry.getKey();
        }
        return null;
    }

    public static void say(ServerPlayer p, Entity speaker, Component line, Option... options) {
        show(p, speaker, List.of(line), options);
    }

    public static void show(ServerPlayer p, Entity speaker, List<Component> pages, Option... choices) {
        present(p, speaker, null, null, pages, choices);
    }

    public static void invite(ServerPlayer p, Mob speaker, Invitation invitation, BooleanSupplier available, Component line, Option... choices) {
        present(p, speaker, invitation, available, List.of(line), choices);
    }

    /** A scripted exchange can expire before the normal conversation timer. */
    public static void scene(ServerPlayer player, Entity speaker, BooleanSupplier available,
                             List<Component> pages, Option... choices) {
        if (available.getAsBoolean()) present(player, speaker, null, available, pages, choices);
    }

    private static void present(ServerPlayer p, Entity speaker, @Nullable Invitation invitation, @Nullable BooleanSupplier available,
                                List<Component> pages, Option... choices) {
        if (!validSpeaker(p, speaker)) return;
        Session s = OPEN.get(p);
        if (s == null || s.personal || s.speaker != speaker) {
            begin(p, speaker);
            s = OPEN.get(p);
        }
        s.invitation = invitation;
        s.available = available;
        s.options = List.of(choices);
        s.expires = p.serverLevel().getGameTime() + READ_TICKS;
        packet(p, s, Mode.TALK, pages, s.options.stream().map(Option::label).toList());
    }

    /** Keep the real actor and its reach checks while choosing a name known only to this listener. */
    public static boolean namedScene(ServerPlayer p, Entity speaker, Component name, BooleanSupplier available,
                                     List<Component> pages, Option... options) {
        if (!available.getAsBoolean() || !validSpeaker(p, speaker) || reading(p)) return false;
        begin(p, speaker);
        var session = OPEN.get(p);
        session.name = name;
        present(p, speaker, null, available, pages, options);
        return OPEN.get(p) == session && session.revision > 0;
    }

    /** A personal question never takes an active turn from another interaction. */
    public static @Nullable PersonalTurn personal(ServerPlayer p, Component name, Component question, Option... options) {
        if (!canAnswerSelf(p) || reading(p)) return null;
        begin(p, p);
        Session s = OPEN.get(p);
        s.personal = true;
        s.name = name;
        s.options = List.of(options);
        s.expires = p.serverLevel().getGameTime() + READ_TICKS;
        packet(p, s, Mode.TALK, List.of(question), s.options.stream().map(Option::label).toList());
        return new PersonalTurn(p, s.id);
    }

    public record PersonalTurn(ServerPlayer owner, UUID id) {
        private boolean ownsTurn() {
            Session s = OPEN.get(owner);
            return s != null && s.personal && s.id.equals(id);
        }
        public boolean open() { return ownsTurn() && reading(owner); }
        public void dismiss() { if (ownsTurn()) close(owner); }
    }

    private static boolean canAnswerSelf(ServerPlayer p) {
        return p.serverLevel().getServer().isSameThread() && !p.isFakePlayer() && p.isAlive() && !p.isRemoved()
                && p.serverLevel().getEntity(p.getUUID()) == p && !p.hasDisconnected();
    }

    /** A roadside stop has no speaking entity. Keep its position and permission test on the server. */
    public static void atStop(ServerPlayer p, BooleanSupplier available, Component line, Option... options) {
        if (!available.getAsBoolean() || !validSpeaker(p, p)) return;
        begin(p, p);
        OPEN.get(p).name = Component.translatable("entity.jobless_reincarnation.carriage_driver");
        present(p, p, null, available, List.of(line), options);
    }

    /** Notices that must outlive a departing vehicle use the source-free narration strip. */
    public static void travelNotice(ServerPlayer p, Component name, Component... pages) {
        PacketDistributor.sendToPlayer(p, new NpcDialoguePayload(Mode.NARRATION, UUID.randomUUID(), 0,
                p.level().dimension().location(), -1, new UUID(0,0), name, List.of(pages), List.of()));
    }

    /** A new page may reuse the same NPC session. Only its original scene owns this turn. */
    public static boolean readingScene(ServerPlayer p, BooleanSupplier scene) {
        Session s = OPEN.get(p);
        return s != null && s.available == scene && s.revision > 0 && valid(p, s);
    }

    public static boolean reading(ServerPlayer p) {
        Session s = OPEN.get(p);
        return s != null && s.revision > 0 && valid(p, s);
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
        return p.serverLevel().getGameTime() < s.expires
                && (s.personal ? s.speaker == p && canAnswerSelf(p) : validSpeaker(p, s.speaker))
                && (s.available == null || s.available.getAsBoolean());
    }

    private static void packet(ServerPlayer p, Session s, Mode mode, List<Component> pages, List<Component> choices) {
        Entity speaker = s.speaker;
        PacketDistributor.sendToPlayer(p, new NpcDialoguePayload(mode, s.id, ++s.revision,
                speaker.level().dimension().location(), speaker.getId(), speaker.getUUID(),
                s.name != null ? s.name : speaker instanceof dev.joblessreincarnation.roa.coach.RoaCoachEntity
                        ? Component.translatable("entity.jobless_reincarnation.carriage_driver") : speaker.getName(), pages, choices));
    }

    private static void close(ServerPlayer p) {
        Session s = OPEN.remove(p);
        if (s != null && s.revision > 0) packet(p, s, Mode.CLOSE, List.of(), List.of());
    }

    public static boolean validSpeaker(ServerPlayer p, Entity npc) {
        return npc.level() instanceof ServerLevel level && level.getServer().isSameThread()
                && npc.isAlive() && !npc.isRemoved() && level.getEntity(npc.getUUID()) == npc
                && p.level() == level && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && level.getEntity(p.getUUID()) == p && p.canInteractWithEntity(npc, 0.0) && p.hasLineOfSight(npc);
    }

    public static void narrate(ServerPlayer p, Entity speaker, List<Component> pages) {
        PacketDistributor.sendToPlayer(p, new NpcDialoguePayload(Mode.NARRATION, UUID.randomUUID(), 0,
                p.level().dimension().location(), speaker.getId(), speaker.getUUID(), speaker.getName(), pages, List.of()));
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

    private NpcDialogues() {}
}
