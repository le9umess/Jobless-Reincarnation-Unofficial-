package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.Plan;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Walk the existing road. A marker, unloaded territory and an NPC catch-up are never arrival proofs. */
final class FireEscort {
    private static final int LEAD = 8;
    private static final int STRIDE = 18;
    private static final int STUCK = 140;
    private static final int WAIT_LIMIT = 2400;
    private static final int HANDOFF_LIMIT = 40;
    private static final TicketType<UUID> DESTINATION = TicketType.create("jr_first_fire_wait", UUID::compareTo, 160);
    private final FireConversation conversation;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final FirstFireParty pair;
    private final Plan route;
    private final List<BlockPos> path;
    private final UUID ticket = UUID.randomUUID();
    private @Nullable ChunkPos held;
    private long requestAt, lastProgress, waitSince;
    private final Signals signals = new Signals();
    private final RoadTalk smallTalk = new RoadTalk();
    private long talkSince = -1;
    private int reached, target;
    private double best = Double.POSITIVE_INFINITY;
    private boolean waiting;
    private @Nullable FireLookout lookout;
    private boolean arrived;
    private long handoffStarted, nextHandoff;
    private final Vec3 firstFoot;

    /** Per outing. The departure light waits for a real step, never tracking a companion. */
    static final class Signals {
        private long speechUntil;
        private @Nullable Vec3 pausedAt;
        private boolean notified;

        void cleared(long now, Vec3 feet) {
            speechUntil = now + 80;
            pausedAt = feet;
        }

        boolean speaking(long now) { return now < speechUntil; }
        boolean holdsMarker() { return pausedAt != null; }

        boolean resumed(long now, Vec3 feet, boolean walking, boolean waitingAtDestination) {
            if (speaking(now) || pausedAt == null) return false;
            if (!waitingAtDestination && (!walking || pausedAt.subtract(feet).horizontalDistanceSqr() < .04))
                return false;
            pausedAt = null;
            return true;
        }

        static boolean apart(double distanceSqr) { return distanceSqr > 12 * 12; }
        static boolean left(double distanceSqr) { return distanceSqr > 48 * 48; }

        boolean hint(double distanceSqr) {
            // Once per separation. Reset on a real reunion, not on a marker refresh or a talk.
            if (!apart(distanceSqr)) notified = false;
            else if (!notified && !left(distanceSqr)) { notified = true; return true; }
            return false;
        }
    }

    FireEscort(FireConversation conversation, Plan route) {
        this.conversation = conversation;
        this.route = route;
        player = conversation.owner;
        pair = conversation.cast;
        level = pair.level;
        path = route.path();
        firstFoot = pair.guard().position();
    }

    static boolean validDestination(ServerLevel level, Plan plan) {
        if (plan.path().isEmpty() || DemonWorlds.identity(level).isEmpty()
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return false;
        var surface = fixed.islands(level.getChunkSource().randomState());
        return surface != null && plan.path().getLast().equals(surface.settlement());
    }

    static int nextMark(Plan plan, int index, boolean cleared) {
        int goal = cleared ? plan.villageIndex() : plan.warningIndex();
        return Math.min(index + STRIDE, goal);
    }

    static String direction(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        return Math.abs(dx) >= Math.abs(dz) ? dx < 0 ? "west" : "east" : dz < 0 ? "north" : "south";
    }

    private long now() { return level.getGameTime(); }
    private Step step() { return conversation.progress().step(); }
    private int destination() { return step() == Step.CLEARED ? route.villageIndex() : route.warningIndex(); }
    private BlockPos point(int at) { return path.get(Math.clamp(at, 0, path.size() - 1)); }
    private Component bearing(int at) {
        return Component.translatable("direction.jobless_reincarnation." + direction(point(at), point(at + 10)));
    }

    void start() {
        // A previously interrupted traveller walks from camp again, retaining already confirmed milestones.
        boolean resume = step() != Step.READY;
        // Resume at the actual guide, clamped before the first unconfirmed milestone.
        if (resume) reached = Math.clamp(route.nearest(pair.guard().position()), 0, destination());
        target = nextMark(route, reached, step() == Step.CLEARED);
        lastProgress = waitSince = now();
        if (resume) player.displayClientMessage(Component.translatable(FirstFire.MSG + "regather_done"), true);
        lead();
    }

    private void say(Step stage) {
        for (var turn : FirstFireScript.turns(stage, false, false, true)) {
            var pages = turn.pages().stream().map(t -> FireConversation.translate(player, t, pair.lit(),
                    bearing(route.warningIndex()))).toArray(Component[]::new);
            NpcDialogues.travelNotice(player, Component.translatable(turn.speakerKey(true)), pages);
        }
    }

    private void lead() {
        // This also covers contact(), the normal reset and periodic refresh.
        if (signals.holdsMarker()) return;
        var label = Component.translatable(FirstFire.MSG + "road_follow_dir",
                Component.translatable("direction.jobless_reincarnation." + direction(point(reached), point(target))));
        conversation.marker.route(point(target), label, now());
    }

    /** Never manufacture a traversal or load a far chunk from a navigation query. */
    static boolean canStand(ServerLevel level, Mob mob, BlockPos at) {
        return level.isInWorldBounds(at) && level.getWorldBorder().isWithinBounds(at)
                && level.isPositionEntityTicking(at) && NpcLoadedChunks.ready(level, new AABB(at).inflate(1))
                && SceneSite.clear(level, mob, at) && level.getFluidState(at.below()).isEmpty();
    }

    private @Nullable BlockPos nearby(Mob mob, BlockPos centre, int radius, @Nullable BlockPos excluded) {
        for (var p : BlockPos.withinManhattan(centre, radius, 1, radius)) {
            if ((excluded == null || p.distSqr(excluded) >= 2.0) && canStand(level, mob, p)) return p.immutable();
        }
        return null;
    }

    private static void walk(Mob actor, BlockPos at, double speed) {
        actor.getNavigation().moveTo(at.getX() + .5, at.getY(), at.getZ() + .5, speed);
    }

    private void drive() {
        var man = pair.guard();
        var girl = pair.eris();
        int aim = Math.min(target, reached + LEAD);
        if (man.position().distanceToSqr(point(target).getBottomCenter()) > 1.1) {
            var at = nearby(man, point(aim), 2, null);
            if (at != null) {
                man.campPose(CampPose.WALK);
                walk(man, at, .89);
            }
        }
        int follower = Math.max(0, Math.min(reached - 2, target - 2));
        if (girl.distanceToSqr(man) > 10 || girl.distanceToSqr(player) > 25) {
            var foot = nearby(girl, point(follower), 2, man.blockPosition());
            if (foot != null) {
                girl.campPose(CampPose.WALK);
                walk(girl, foot, 1.05);
            }
        } else if (girl.getNavigation().isDone()) girl.campPose(CampPose.STAND);
    }

    static boolean within(Vec3 at, BlockPos mark, double distance) {
        var base = mark.getBottomCenter();
        return Math.abs(at.y - base.y) <= 2 && at.subtract(base).horizontalDistanceSqr() <= distance * distance;
    }

    private boolean together(BlockPos mark) {
        return player.onGround() && !player.isInWaterOrBubble() && !player.isUsingItem() && !NpcDialogues.reading(player)
                && within(player.position(), mark, 6) && within(pair.guard().position(), mark, 3)
                && within(pair.eris().position(), mark, 7) && pair.guard().onGround() && pair.eris().onGround()
                && level.isPositionEntityTicking(mark) && player.hasLineOfSight(pair.guard())
                && level.getWorldBorder().isWithinBounds(player.getBoundingBox());
    }

    private void reset(int passed) {
        reached = passed;
        target = nextMark(route, reached, step() == Step.CLEARED);
        best = Double.POSITIVE_INFINITY;
        waiting = false;
        lastProgress = waitSince = now();
        freeTicket();
        lead();
    }

    /** The guide is held until the owner arrives; he never pulls the player through an obstruction. */
    private void rendezvous() {
        var to = point(target);
        if (held == null) {
            if (!level.isInWorldBounds(to) || !level.getWorldBorder().isWithinBounds(to)) { unavailable(); return; }
            held = new ChunkPos(to);
            requestAt = now();
            level.getChunkSource().addRegionTicket(DESTINATION, held, 3, ticket, false);
        }
        if (now() - requestAt >= 120) { unavailable(); return; }
        var first = nearby(pair.guard(), to, 2, null);
        if (first == null) return;
        var second = nearby(pair.eris(), to, 3, first);
        if (second == null) return;
        pair.stopMoving();
        FirstFireParty.face(pair.guard(), first, pair.guard().getYRot());
        FirstFireParty.face(pair.eris(), second, pair.eris().getYRot());
        String key = target == route.villageIndex() ? "escort_stuck_village" : "escort_stuck_ahead";
        player.sendSystemMessage(Component.translatable(FirstFire.MSG + key, to.getX(), to.getY(), to.getZ()));
        waiting = true;
        waitSince = lastProgress = now();
        freeTicket();
    }

    private void freeTicket() {
        if (held == null) return;
        level.getChunkSource().removeRegionTicket(DESTINATION, held, 3, ticket, false);
        held = null;
    }

    private void unavailable() {
        player.sendSystemMessage(Component.translatable(FirstFire.MSG + "village_unavailable"));
        FirstFire.release(conversation);
    }

    private void warn() throws IOException {
        conversation.marker.hide();
        if (lookout == null) {
            pair.stopMoving();
            if (step() == Step.TRAVELLING) conversation.advance(Step.WARNED);
            if (step() != Step.WARNED) { conversation.cancel(); return; }
            lookout = new FireLookout(player, pair.eris(), pair.guard(), route);
            say(Step.WARNED);
            return;
        }
        if (lookout.blocked(now())) { conversation.cancel(); return; }
        if (!lookout.finished(now()) || !together(point(route.warningIndex()))) return;
        pair.stopMoving();
        conversation.advance(Step.CLEARED);
        say(Step.CLEARED);
        signals.cleared(now(), pair.guard().position());
        lookout = null;
        reset(route.warningIndex());
    }

    private void arrive() throws IOException {
        if (validDestination(level, route)) arriveAtGate();
    }

    /** The route ends inside the village, but the escort stops at the earlier gate marker. */
    private void arriveAtGate() throws IOException {
        if (step() != Step.CLEARED || target != route.villageIndex() || !conversation.present()
                || !hotParty() || !together(point(target))) return;
        pair.stopMoving();
        conversation.advance(Step.VILLAGE);
        conversation.marker.hide();
        arrived = true;
        handoffStarted = nextHandoff = now();
        say(Step.VILLAGE);
        player.displayClientMessage(Component.translatable(FirstFire.MSG + "village_arrived_stop"), true);
        handOff();
    }

    private boolean hotParty() {
        return level.isPositionEntityTicking(player.blockPosition())
                && level.isPositionEntityTicking(pair.guard().blockPosition())
                && level.isPositionEntityTicking(pair.eris().blockPosition())
                && NpcLoadedChunks.ready(level, pair.guard().getBoundingBox())
                && NpcLoadedChunks.ready(level, pair.eris().getBoundingBox());
    }

    private void handOff() {
        long time = now();
        var gate = point(route.villageIndex());
        // Retain the exclusive escort while a local plan is warming. Never replay the
        // checkpoint or arrival lines, and do not request a chunk ticket for this wait.
        if (!conversation.present() || !FirstFire.canVisitVillage(player)
                || time < handoffStarted || time - handoffStarted >= HANDOFF_LIMIT
                || !within(player.position(), gate, 6) || !within(pair.guard().position(), gate, 3)
                || !within(pair.eris().position(), gate, 7)) {
            FirstFire.release(conversation);
            return;
        }
        if (time < nextHandoff || !level.isPositionEntityTicking(gate) || !hotParty()) return;
        nextHandoff = time + 5;
        if (pair.handOff(player)) FirstFire.release(conversation);
    }

    void tick() throws IOException {
        if (arrived) { handOff(); return; }
        if (!conversation.present() || (talkSince < 0 && now() - waitSince > WAIT_LIMIT)) {
            conversation.cancel();
            return;
        }
        if (player.hurtTime > 0 || player.isOnFire() || player.isInLava()) {
            conversation.cancel();
            return;
        }
        var man = pair.guard();
        var girl = pair.eris();
        double distanceSqr = player.distanceToSqr(man);
        if (Signals.left(distanceSqr) || Signals.left(player.distanceToSqr(girl))) {
            conversation.cancel();
            return;
        }
        // Check safety even while reading. Don't let a page turn move the party,
        // consume the regroup timeout or count as a stalled path.
        if (talkSince >= 0) {
            if (NpcDialogues.reading(player) && (NpcDialogues.hasReader(man) || NpcDialogues.hasReader(girl))) {
                holdForTalk();
                if (now() % 20 == 0) lead();
                return;
            }
            waitSince += now() - talkSince;
            talkSince = -1;
            lastProgress = now();
        }
        if (signals.hint(distanceSqr))
            player.displayClientMessage(Component.translatable(FirstFire.MSG + "road_wait_player"), true);
        if (signals.speaking(now())) return;
        var mark = point(target);
        // A blocked guide can also be waiting at the fixed destination after a safe regroup.
        if (lookout == null && (signals.resumed(now(), man.position(), man.campPose() == CampPose.WALK,
                waiting && within(man.position(), mark, 3)) || now() % 20 == 0)) lead();
        if (held != null) { rendezvous(); return; }
        if (step() == Step.READY && man.position().distanceToSqr(firstFoot) > .25) {
            conversation.advance(Step.TRAVELLING);
            say(Step.TRAVELLING);
        }
        if (lookout != null) { warn(); return; }
        if (together(mark)) {
            if (target == route.villageIndex()) { arrive(); return; }
            if (target == route.warningIndex() && step() != Step.CLEARED) { warn(); return; }
            reset(target);
            return;
        }

        double d = man.position().distanceTo(mark.getBottomCenter());
        if (d + .45 < best) { best = d; lastProgress = now(); }
        if (waiting || Signals.apart(distanceSqr) || player.containerMenu != player.inventoryMenu
                || NpcDialogues.reading(player)) {
            pair.stopMoving();
            lastProgress = now();
            return;
        }
        if (now() - lastProgress >= STUCK) {
            // Waiting for a reader at a reached mark is not a pathfinding failure.
            if (within(man.position(), mark, 3) && within(girl.position(), mark, 7)) {
                waiting = true;
                pair.stopMoving();
            } else rendezvous();
            return;
        }
        if (now() % 6 != 0) return;
        int at = route.nearest(man.position());
        reached = Math.clamp(at, reached, target);
        drive();
    }

    private void holdForTalk() {
        pair.stopMoving();
        // Navigation.stop alone leaves the last MoveControl target and horizontal velocity.
        for (Mob actor : List.of(pair.guard(), pair.eris())) {
            if (actor.getMoveControl().hasWanted())
                actor.getMoveControl().setWantedPosition(actor.getX(), actor.getY(), actor.getZ(), 0);
            actor.setDeltaMovement(0, actor.getDeltaMovement().y, 0);
        }
    }

    void contact(Entity hit) {
        if (lookout != null || held != null || arrived || !(hit instanceof Mob speaker) || !pair.owns(hit)) return;
        lead();
        if (player.isShiftKeyDown() || signals.speaking(now())) return;
        // Only a scripted stop owns the approach. Intermediate route markers are ordinary road.
        var mark = point(target);
        if (target == destination() && within(player.position(), mark, 6)) {
            if (!together(mark))
                player.displayClientMessage(Component.translatable("message.jobless_reincarnation.migurd.still_walking"), true);
            return;
        }
        if (smallTalk.open(player, speaker, RoadTalk.Leg.VILLAGE,
                () -> conversation.present() && pair.owns(speaker) && !arrived && lookout == null && held == null
                        && player.hurtTime == 0 && !player.isOnFire() && !player.isInLava())) {
            if (talkSince < 0) talkSince = now();
            holdForTalk();
        }
    }

    void close() {
        freeTicket();
        pair.stopMoving();
    }
}
