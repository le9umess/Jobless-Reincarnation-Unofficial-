package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.naming.Naming;
import dev.joblessreincarnation.npc.FireTutorGuidance;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.TutorGuidance;
import dev.joblessreincarnation.roa.FirstFireScript.Action;
import dev.joblessreincarnation.roa.FirstFireScript.Speaker;
import dev.joblessreincarnation.roa.FirstFireScript.Text;
import dev.joblessreincarnation.roa.FirstFireScript.Turn;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/** An exclusive, connection-bound conversation. Closing a turn never implies accepting an answer. */
final class FireConversation {
    final ServerPlayer owner;
    final FirstFireParty cast;
    final ServerGamePacketListenerImpl connection;
    final RoaGuidance marker;
    private final BooleanSupplier available = this::validTurn;
    private final boolean studied;
    private final boolean witnessed;
    private boolean known;
    private FirstFireProgress receipt;
    private List<Turn> turns = List.of();
    private int index;
    private long due;
    private long expires;
    private boolean pending;
    private boolean departing;
    private boolean awakening;
    private long revision;
    private @Nullable NpcDialogues.PersonalTurn personal;
    private @Nullable FireEscort road;

    FireConversation(ServerPlayer p, FirstFireParty party, FirstFireProgress progress) {
        owner = p;
        connection = p.connection;
        cast = party;
        marker = RoaGuidance.forPlayer(p, party.centre);
        receipt = progress;
        studied = TutorGuidance.snapshot(p).claimed()
                || FireTutorGuidance.snapshot(p).stage() == FireTutorGuidance.Stage.COMPLETE
                || IcicleLesson.progress(p).complete();
        witnessed = FirstFire.witnessed(p);
        known = FirstFireScript.knowsRuijerd(progress.step());
    }

    private long now() { return cast.level.getGameTime(); }

    boolean present() {
        return FirstFire.current(this) && owner.serverLevel() == cast.level && cast.live()
                && connection == owner.connection && connection.player == owner && !owner.hasDisconnected()
                && connection.isAcceptingMessages() && !owner.isRemoved() && owner.isAlive() && !owner.isSpectator()
                && !owner.isPassenger() && !owner.isVehicle() && !owner.isSleeping() && !owner.isChangingDimension()
                && !owner.wonGame && owner.getCamera() == owner && !owner.isFakePlayer()
                && cast.level.getServer().getPlayerList().getPlayer(owner.getUUID()) == owner
                && cast.level.getEntity(owner.getUUID()) == owner && !VoyageService.hasTrip(owner)
                && cast.memory.world().equals(receipt.world()) && cast.memory.batch().equals(receipt.batch())
                && !CampCompanion.teaching(cast.level);
    }

    private boolean validTurn() {
        return present() && road == null && !departing && now() < expires && cast.atCamp()
                && owner.hurtTime == 0 && !owner.isOnFire() && !owner.isUsingItem()
                && owner.containerMenu == owner.inventoryMenu && owner.inventoryMenu.getCarried().isEmpty()
                && cast.centre.closerToCenterThan(owner.position(), 10);
    }

    private boolean reading() {
        return personal != null ? personal.open() : NpcDialogues.readingScene(owner, available);
    }

    void begin() throws IOException {
        if (receipt.step().compareTo(Step.TRAVELLING) >= 0) {
            // Only an explicit click may restart an interrupted escort.
            depart();
            return;
        }
        enroll();
    }

    private void enroll() throws IOException {
        var step = receipt.step();
        if (step == Step.FRIENDS) {
            // Both characters have already introduced themselves. Only one invitation to leave.
            advance(Step.READY);
            step = Step.READY;
        }
        var before = cast.isAwake();
        turns = FirstFireScript.turns(step, studied, witnessed, before);
        index = 0;
        // The owner may have answered the guard from the other side of the fire.
        // The shared waking milestone belongs to the visible action, not the earlier menu.
        awakening = !before && (step == Step.WAKE_FIRST || step == Step.CALM_AFTER_ASK
                || step == Step.NAME_AFTER_WAKE || step == Step.READY);
        queue();
    }

    private void queue() {
        revision++;
        pending = false;
        personal = null;
        due = now() + 1;
        expires = now() + 600;
    }

    private void display() {
        if (!validTurn() || NpcDialogues.reading(owner)) { cancel(); return; }
        var turn = turns.get(index);
        var actor = switch (turn.speaker()) {
            case PERSONAL -> owner;
            case RUIJERD -> cast.guard();
            case ERIS -> cast.eris();
        };
        if (actor != owner && !NpcDialogues.validSpeaker(owner, actor)) {
            // No remote clicks. Let the reader walk close to the next real speaker.
            if (now() % 40 == 0) owner.displayClientMessage(
                    Component.translatable(FirstFire.MSG + "approach_companions"), true);
            return;
        }
        if (turn.speaker() == Speaker.PERSONAL && receipt.step() == Step.NEW
                && (!owner.hasLineOfSight(cast.guard()) || !owner.hasLineOfSight(cast.eris()) || cast.changing())) {
            if (now() % 40 == 0) owner.displayClientMessage(Component.translatable(FirstFire.MSG + "approach_companions"), true);
            return;
        }
        boolean lit = cast.lit();
        var pages = turn.pages().stream().map(t -> translate(owner, t, lit, Component.empty())).toList();
        var options = new NpcDialogues.Option[turn.choices().size()];
        final long offered = revision;
        for (int i = 0; i < options.length; i++) {
            var choice = turn.choices().get(i);
            options[i] = new NpcDialogues.Option(translate(owner, choice.label(), lit, Component.empty()),
                    () -> accept(turn, choice.action(), offered));
        }
        if (turn.speaker() == Speaker.PERSONAL) {
            personal = NpcDialogues.personal(owner, Component.translatable("diary.jobless_reincarnation.camp_ruijerd.title"),
                    pages.getFirst(), options);
            pending = personal != null;
        } else {
            pending = NpcDialogues.namedScene(owner, actor, Component.translatable(turn.speakerKey(known)), available,
                    pages, options);
        }
        expires = now() + 6000;
        if (!pending) cancel();
    }

    private void accept(Turn turn, Action action, long offered) {
        if (!pending || offered != revision || !validTurn() || !reading() || turns.get(index) != turn) return;
        if (action == Action.LATER) { FirstFire.release(this); return; }
        try {
            if (!FirstFireProgress.visiting(owner) || !receipt.equals(FirstFireProgress.read(owner))) {
                cancel();
                return;
            }
            known |= turn.introducesRuijerd();
            if (action == Action.CONTINUE) {
                if (index + 1 >= turns.size()) { cancel(); return; }
                index++;
                queue();
            } else if (action == Action.DEPART) {
                if (receipt.step() != Step.READY) { cancel(); return; }
                depart();
            } else {
                advance(action.next());
                enroll();
            }
        } catch (IOException | RuntimeException problem) {
            FirstFire.release(this);
            FirstFire.problem(owner, problem);
        }
    }

    FirstFireProgress progress() { return receipt; }

    void advance(Step step) throws IOException {
        if (!present() || !receipt.step().canAdvanceTo(step)) throw new IOException("Stale camp session");
        receipt = receipt.advance(owner, step);
        FirstFire.remember(owner, receipt);
    }

    boolean guiding() { return receipt.step() != Step.VILLAGE && (departing || road != null); }

    private void depart() throws IOException {
        if (!cast.isAwake() || !cast.rise()) { cancel(); return; }
        queue();
        departing = true;
        expires = now() + 200;
    }

    void tick() throws IOException {
        if (!present()) { cancel(); return; }
        if (road != null) {
            road.tick();
            return;
        }
        boolean reconnecting = departing && receipt.step().compareTo(Step.TRAVELLING) >= 0;
        if (now() >= expires || owner.hurtTime > 0 || owner.isOnFire()
                || (reconnecting ? owner.distanceToSqr(cast.guard()) > 100
                : !cast.atCamp() || !cast.centre.closerToCenterThan(owner.position(), 10))) { cancel(); return; }
        if (pending) {
            if (!reading()) FirstFire.release(this);
            return;
        }
        if (now() < due || cast.changing()) return;
        if (!departing) {
            if (awakening) {
                if (!NpcDialogues.validSpeaker(owner, cast.eris())) {
                    if (now() % 40 == 0) owner.displayClientMessage(
                            Component.translatable(FirstFire.MSG + "approach_companions"), true);
                    return;
                }
                if (!validTurn() || NpcDialogues.reading(owner)) { cancel(); return; }
                if (!FirstFireParty.clear(cast.level, cast.eris(), cast.eris().blockPosition(), false)) {
                    if (now() % 40 == 0) owner.displayClientMessage(Component.translatable(FirstFire.MSG + "approach_companions"), true);
                    return;
                }
                if (!FirstFireProgress.visiting(owner) || !receipt.equals(FirstFireProgress.read(owner))
                        || !cast.awaken()) { cancel(); return; }
                awakening = false;
                return;
            }
            display();
            return;
        }
        if (!cast.route.isDone()) return;
        if (!FirstFireProgress.visiting(owner) || NpcDialogues.reading(owner)) { cancel(); return; }
        var plan = cast.route.getNow(null);
        if (plan == null || plan.path().isEmpty() || !FireEscort.validDestination(cast.level, plan)) {
            dev.joblessreincarnation.worldgen.demon.site.IslandChart.noRoute(owner);
            owner.sendSystemMessage(Component.translatable(FirstFire.MSG + "village_unavailable"));
            FirstFire.release(this);
            return;
        }
        road = new FireEscort(this, plan);
        road.start();
    }

    void contact(Entity hit) {
        if (road != null) road.contact(hit);
        else if (cast.owns(hit) && !pending && !departing && !cast.changing()) due = now();
    }

    void finish() {
        revision++;
        try {
            marker.hide();
            if (personal != null) personal.dismiss();
        } finally {
            if (road != null) road.close();
            cast.stopMoving();
            cast.touch();
        }
    }

    void cancel() {
        if (receipt.step() != Step.VILLAGE && FirstFire.current(this) && connection == owner.connection && !owner.hasDisconnected()
                && owner.serverLevel() == cast.level && owner.isAlive())
            owner.displayClientMessage(Component.translatable(FirstFire.MSG
                    + (road == null ? "approach_companions" : "regather_hint")), true);
        FirstFire.release(this);
    }

    static String localKey(String key, boolean lit) {
        if (lit) return key;
        String prefix = FirstFire.LINE;
        if (key.equals(prefix + "entry.opening") || key.equals(prefix + "entry.opening_sleeping"))
            return key + "_no_hearth";
        if (key.equals(prefix + "r_campfire_idle")) return prefix + "r_camp_idle_no_hearth";
        if (key.equals(prefix + "choice.talk_ruijerd")) return prefix + "choice.check_fire_entry";
        if (key.equals(prefix + "wake_eris_first.bridge") || key.equals(prefix + "wake_eris_first.turn_to_ruijerd"))
            return FirstFire.MSG + "approach_companions";
        return key;
    }

    static Component translate(ServerPlayer p, Text text, boolean lit, Component direction) {
        var args = text.arguments().stream().map(arg -> switch (arg) {
            case PLAYER -> Naming.shortName(p);
            case DIRECTION, WAYPOINT -> direction;
        }).toArray();
        return Component.translatable(localKey(text.key(), lit), args);
    }
}
