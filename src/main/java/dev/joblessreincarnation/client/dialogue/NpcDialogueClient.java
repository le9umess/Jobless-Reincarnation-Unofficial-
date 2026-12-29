package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.client.CourseRecordsScreen;
import dev.joblessreincarnation.client.graduation.GraduationInviteScreen;
import dev.joblessreincarnation.client.roa.MigurdRest;
import dev.joblessreincarnation.network.GraduationAnswerPayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import dev.joblessreincarnation.npc.GraduationView;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Owns private dialogue on the client main thread. A journal invitation uses its original calendar protocol. */
public final class NpcDialogueClient {
    private static final int READ_TICKS = 6000;
    private static final String ROXY = "dialogue.jobless_reincarnation.roxy.";
    private static final UUID NO_ENTITY = new UUID(0, 0);
    private static final LinkedHashSet<UUID> closed = new LinkedHashSet<>();
    private static final DialogueNarration narration = new DialogueNarration();
    private static final GraduationTreeNotice treeNotice = new GraduationTreeNotice();
    @Nullable private static LocalPlayer owner;
    @Nullable private static ClientLevel world;
    @Nullable private static Conversation active;
    @Nullable private static NpcDialoguePayload pending;
    private static long pendingUntil, retryAt;
    private static int approachTicks;

    private static final class Conversation {
        final DialogueTurn turn;
        final NpcDialogueScreen screen;
        final boolean remote;
        @Nullable final CourseRecordsScreen journal;
        final int requestId;
        long expires;

        Conversation(NpcDialoguePayload message, boolean remote, @Nullable CourseRecordsScreen journal,
                int requestId, long expires) {
            turn = new DialogueTurn(message);
            this.remote = remote;
            this.journal = journal;
            this.requestId = requestId;
            this.expires = expires;
            screen = new NpcDialogueScreen(message);
        }
    }

    public static void receive(NpcDialoguePayload message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.isSpectator() && message.mode() != Mode.CLOSE && !personalPrompt(mc, message)) return;
        if (!bind(mc, message) || !world.dimension().location().equals(message.dimension())) return;
        long now = world.getGameTime();
        if (treeNotice.receive(message, world.getDayTime(), now)) CourseRecordsScreen.treeNoticeChanged();
        switch (message.mode()) {
            case NARRATION -> {
                boolean closingAnswer = active != null && !active.remote && mc.screen == active.screen && active.turn.answered();
                if (!MigurdRest.receive(message, closingAnswer)) narration.offer(mc, message, now);
            }
            case CLOSE -> receivedClose(message);
            case TALK -> {
                if (closed.contains(message.sessionId())) { decline(message); return; }
                if (RoaVoteText.supersedesWaiting(message)) narration.finishVote();
                if (active != null && !active.remote && message.sessionId().equals(active.turn.message().sessionId())) {
                    if (!withinReach(active.turn.message())) {
                        decline(message);
                        finish(false, false);
                        return;
                    }
                    if (active.turn.advance(message)) {
                        active.expires = now + READ_TICKS;
                        active.screen.replace(message);
                    }
                    return;
                }
                boolean reachable = withinReach(message);
                if (!reachable && !followingActor(message)) {
                    if (pending != null && message.sessionId().equals(pending.sessionId())) pending = null;
                    decline(message);
                    retire(message.sessionId());
                    return;
                }
                if (pending != null) {
                    if (pending.sessionId().equals(message.sessionId())) {
                        if (message.revision() <= pending.revision() || !DialogueTurn.sameSpeaker(message, pending)) return;
                    } else retire(pending.sessionId());
                }
                approachTicks = reachable ? 0 : 10;
                pending = message;
                pendingUntil = now + READ_TICKS;
                retryAt = now;
            }
        }
    }

    /** Only wait for an already tracked, nearby estate actor to finish interpolating.
     * A missing passenger must still be declined immediately so the carriage cannot freeze.
     * The player cannot see or answer a turn until the original reach test actually passes. */
    private static boolean followingActor(NpcDialoguePayload message) {
        return owner != null && !owner.isPassenger() && !owner.isSpectator()
                && speakerEntity(message) instanceof dev.joblessreincarnation.roa.RoaActor actor
                && !actor.inCoach() && owner.distanceToSqr(actor) <= 36;
    }

    private static void decline(NpcDialoguePayload turn) {
        if (currentOwner()) PacketDistributor.sendToServer(new NpcDialogueChoicePayload(
                turn.sessionId(), turn.revision(), NpcDialogueChoicePayload.CLOSE));
    }

    private static void receivedClose(NpcDialoguePayload message) {
        if (message.npcId() == -1) {
            narration.withdraw(message);
            return;
        }
        UUID id = message.sessionId();
        if (active != null && !active.remote && id.equals(active.turn.message().sessionId())) {
            if (message.revision() >= active.turn.message().revision()) finish(false, false);
            return;
        }
        if (pending != null && id.equals(pending.sessionId())) {
            if (message.revision() < pending.revision()) return;
            pending = null;
        }
        retire(id);
    }

    @Nullable
    public static LivingEntity speakerEntity(NpcDialoguePayload message) {
        if (world == null || world != Minecraft.getInstance().level || message.npcId() < 0
                || !world.dimension().location().equals(message.dimension())) return null;
        var entity = world.getEntity(message.npcId());
        return entity instanceof LivingEntity speaker && speaker.getUUID().equals(message.npcUuid())
                && speaker.isAlive() && !speaker.isRemoved() ? speaker : null;
    }

    private static boolean personalPrompt(Minecraft mc, @Nullable NpcDialoguePayload message) {
        return mc.player != null && message != null && message.dimension().equals(mc.player.level().dimension().location())
                && RoaVoteText.spectatorPrompt(mc.player.getId(), mc.player.getUUID(), message);
    }

    private static boolean withinReach(NpcDialoguePayload message) {
        if (owner != null && owner.isSpectator()) return personalPrompt(Minecraft.getInstance(), message);
        // A ticketed passenger can also speak to a driver baked into the carriage model.
        if (owner != null && owner.getVehicle() instanceof dev.joblessreincarnation.roa.coach.RoaCoachEntity coach
                && coach.getId() == message.npcId() && coach.getUUID().equals(message.npcUuid())
                && coach.level() == world && coach.isAlive()) return true;
        var npc = speakerEntity(message);
        return npc != null && owner != null && owner.canInteractWithEntity(npc, 0);
    }

    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!bind(mc)) return;
        long now = world.getGameTime();
        if (treeNotice.tick(world.getDayTime(), now)) CourseRecordsScreen.treeNoticeChanged();
        if (active != null && mc.screen != active.screen) removed(active.screen);
        if (active != null && !active.remote && (now >= active.expires || !withinReach(active.turn.message()))) {
            finish(true, false);
        }
        if (pending != null) {
            boolean reachable = withinReach(pending);
            if (reachable) approachTicks = 0;
            if (closed.contains(pending.sessionId()) || now >= pendingUntil
                    || !reachable && (approachTicks == 0 || !followingActor(pending))) {
                decline(pending);
                retire(pending.sessionId());
                pending = null;
            } else if (!reachable) {
                approachTicks--;
            } else if (active == null && mc.screen == null && mc.getOverlay() == null && now >= retryAt
                    && !narration.defersWarning(pending)) {
                var offered = pending;
                boolean shown = show(new Conversation(offered, false, null, 0, pendingUntil));
                if (pending == offered) {
                    if (shown) pending = null;
                    else retryAt = now + 10;
                }
            }
        }
        narration.tick(mc, now);
    }

    public static boolean openInvitation(long revision, int requestId, @Nullable CourseRecordsScreen journal) {
        Minecraft mc = Minecraft.getInstance();
        if (!bind(mc) || owner.isSpectator() || active != null || mc.getOverlay() != null || mc.screen != journal
                || (journal == null ? requestId != 0 : journal.inviteRequestId() != requestId)) return false;
        // The journal has no local source entity. Only this entry point can open a TALK with no actor.
        var view = new NpcDialoguePayload(Mode.TALK, UUID.randomUUID(), revision, world.dimension().location(), -1, NO_ENTITY,
                Component.translatable("entity.jobless_reincarnation.roxy_tutor"),
                List.of(Component.translatable("message.jobless_reincarnation.graduation.invite")),
                List.of(Component.translatable(ROXY + "choice.accept"), Component.translatable(ROXY + "choice.postpone")));
        return show(new Conversation(view, true, journal, requestId, 0));
    }

    private static boolean show(Conversation next) {
        Minecraft mc = Minecraft.getInstance();
        active = next;
        mc.setScreen(next.screen);
        if (mc.screen == next.screen) return true;
        if (active == next) active = null;
        return false;
    }

    private static boolean ownsScreen(NpcDialoguePayload message) {
        return active != null && active.turn.message() == message && Minecraft.getInstance().screen == active.screen;
    }

    public static boolean repeatsOpenClick(NpcDialoguePayload message, double x, double y) {
        return ownsScreen(message) && active.journal != null && active.journal.repeatsOpenClick(x, y);
    }

    public static void choose(NpcDialoguePayload message, int choice) {
        if (!ownsScreen(message)) return;
        if (!currentOwner() || !active.remote && (world.getGameTime() >= active.expires || !withinReach(message))) {
            finish(false, false);
            return;
        }
        if (!active.turn.choose(message, choice, owner.getDisplayName())) return;
        if (active.remote) {
            var action = choice == 0 ? GraduationAnswerPayload.Action.ACCEPT : GraduationAnswerPayload.Action.POSTPONE;
            PacketDistributor.sendToServer(new GraduationAnswerPayload(action, message.revision(), active.requestId));
            finish(false, true);
        } else {
            PacketDistributor.sendToServer(new NpcDialogueChoicePayload(message.sessionId(), message.revision(), choice));
        }
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HARP.value(), 1.25F, 0.18F));
    }

    public static void remember(NpcDialoguePayload message, int pageIndex) {
        if (active != null) active.turn.remember(message, pageIndex);
    }

    public static List<Component> history() {
        return active == null ? List.of() : active.turn.history();
    }

    public static void closeFromScreen(NpcDialoguePayload message) {
        if (ownsScreen(message)) finish(true, true);
    }

    private static void finish(boolean notify, boolean returnToJournal) {
        Conversation previous = active;
        if (previous == null) return;
        active = null; // removed() can run synchronously inside setScreen().
        end(previous, notify);
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != previous.screen) return;
        var journal = returnToJournal && currentOwner() ? previous.journal : null;
        if (journal != null) journal.returningFromInvite();
        mc.setScreen(journal);
        if (mc.screen == previous.screen && journal != null) mc.setScreen(null);
    }

    public static void removed(NpcDialogueScreen screen) {
        if (active == null || active.screen != screen) return;
        Conversation previous = active;
        active = null;
        end(previous, true);
    }

    private static void end(Conversation previous, boolean notify) {
        if (previous.remote) return;
        var message = previous.turn.message();
        retire(message.sessionId());
        if (notify && !previous.turn.answered() && currentOwner(message)) {
            PacketDistributor.sendToServer(new NpcDialogueChoicePayload(message.sessionId(), message.revision(),
                    NpcDialogueChoicePayload.CLOSE));
        }
    }

    private static void retire(UUID id) {
        closed.add(id);
        if (closed.size() > 128) closed.removeFirst();
    }

    private static boolean available(Minecraft mc, @Nullable NpcDialoguePayload incoming) {
        return mc.level != null && mc.player != null && mc.player.level() == mc.level && mc.player.isAlive()
                && !mc.player.isRemoved() && mc.player.connection.getConnection().isConnected()
                && (!mc.player.isSpectator() || personalPrompt(mc, incoming) || personalPrompt(mc, pending)
                    || active != null && personalPrompt(mc, active.turn.message()));
    }

    private static boolean currentOwner() { return currentOwner(null); }

    private static boolean currentOwner(@Nullable NpcDialoguePayload message) {
        Minecraft mc = Minecraft.getInstance();
        return available(mc, message) && mc.player == owner && mc.level == world;
    }

    public static void observeGraduation(GraduationView view) {
        if (currentOwner()) treeNotice.observe(view, world.getDayTime(), world.getGameTime());
    }

    public static @Nullable BlockPos waitingTree(GraduationView view) {
        return currentOwner() ? treeNotice.position(view, world.getDayTime(), world.getGameTime()) : null;
    }

    private static boolean bind(Minecraft mc) { return bind(mc, null); }

    private static boolean bind(Minecraft mc, @Nullable NpcDialoguePayload incoming) {
        if (!available(mc, incoming)) {
            if (world != null) clear();
            return false;
        }
        if (owner != mc.player || world != mc.level) {
            if (world != null) clear();
            owner = mc.player;
            world = mc.level;
        }
        return true;
    }

    private static void clear() {
        var previous = active;
        active = null;
        owner = null;
        world = null;
        pending = null;
        approachTicks = 0;
        closed.clear();
        narration.clear();
        MigurdRest.clear();
        treeNotice.clear();
        GraduationInviteScreen.clear();
        var mc = Minecraft.getInstance();
        if (previous != null && mc.screen == previous.screen) mc.setScreen(null);
    }

    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }
    public static void clonePlayer(ClientPlayerNetworkEvent.Clone event) { clear(); }
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == world) clear();
    }

    public static void finishRoaVote() { narration.finishVote(); }

    public static void renderNarration(GuiGraphics graphics, DeltaTracker delta) {
        if (currentOwner()) narration.render(graphics, delta);
    }

    public static int chantLift(GuiGraphics graphics) { return currentOwner() ? narration.chantLift(graphics) : 0; }

    public static void reserveNarrationSpace(RegisterGuiLayersEvent layers) {
        layers.wrapLayer(VanillaGuiLayers.SELECTED_ITEM_NAME, layer -> clearStrip(layer, false));
        layers.wrapLayer(VanillaGuiLayers.OVERLAY_MESSAGE, layer -> clearStrip(layer, true));
    }

    private static LayeredDraw.Layer clearStrip(LayeredDraw.Layer original, boolean hint) {
        return (g, delta) -> {
            int reach = chantLift(g);
            var client = Minecraft.getInstance();
            if (reach == 0 || client.gameMode == null) {
                original.render(g, delta);
                return;
            }
            int height = Math.max(client.gui.leftHeight, client.gui.rightHeight);
            int lift = NarrationClearance.lift(reach, height, !client.gameMode.canHurtPlayer(), hint);
            g.pose().pushPose();
            try {
                g.pose().translate(0, -lift, 0);
                original.render(g, delta);
            } finally {
                g.pose().popPose();
            }
        };
    }

    private NpcDialogueClient() {}
}
