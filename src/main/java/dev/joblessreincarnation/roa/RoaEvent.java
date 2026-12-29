package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/** One pair of residents per city, one live reservation. Only completed scenes enter saved data. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public abstract class RoaEvent {
    private static final Map<ServerLevel, RoaEvent> ACTIVE = new IdentityHashMap<>();
    final ServerLevel world;
    final ServerPlayer player;
    final BlockPos city;
    final RoaActor eris, guide;
    private final RoaStudy before;
    private SceneSite destination;
    final RoaGuidance guidance;
    private long since, waitUntil, progressAt;
    private boolean departed, waitingAtSite, waitingBelow;
    private final Arrival arrival = new Arrival();
    private final JourneyNotice travelSpeech;
    private double bestDistance;
    private int revision;
    private boolean speaking;
    private java.util.function.BooleanSupplier exchange;
    private Runnable next;

    RoaEvent(ServerPlayer owner, BlockPos city, RoaActor eris, RoaActor guide) {
        this.player = owner;
        this.world = owner.serverLevel();
        this.city = city;
        this.eris = eris;
        this.guide = guide;
        before = RoaStudy.read(owner);
        guidance = RoaGuidance.forPlayer(owner, city);
        travelSpeech = JourneyNotice.of(owner);
        since = world.getGameTime();
    }

    static Component say(String key, Object... args) {
        return Component.translatable("dialogue.jobless_reincarnation.roa_" + key, args);
    }
    static Component msg(String key, Object... args) {
        return Component.translatable("message.jobless_reincarnation.roa_" + key, args);
    }
    static Option option(String key, Runnable action) { return new Option(say(key), action); }
    final Option leave() { return option("event.leave", () -> end(true)); }

    public static boolean reserved(ServerLevel world) { return ACTIVE.containsKey(world); }
    public static boolean busy(RoaActor actor) {
        return actor.level() instanceof ServerLevel w && reserved(w) && !actor.inCoach();
    }
    /** Only the performer spends these three seconds raising a prop instead of using an item. */
    public static boolean presentingWand(ServerPlayer owner) {
        return ACTIVE.get(owner.serverLevel()) instanceof OmenScene trial && trial.player == owner && trial.raising();
    }

    static boolean attending(ServerPlayer player) {
        RoaEvent active = ACTIVE.get(player.serverLevel());
        return active != null && active.player == player;
    }

    static boolean interact(ServerPlayer p, RoaActor a) {
        RoaEvent active = ACTIVE.get(p.serverLevel());
        if (active == null) return false;
        if (active.player != p) NpcDialogues.say(p, a, msg("sunday.busy"));
        else if (!active.speaking && active.destination != null) {
            active.dialogue(a, List.of(msg("event.walk_choice")),
                    option("event.stay", () -> {}), option("event.cancel_walk", () -> active.end(true)));
        }
        return true;
    }

    public static @Nullable Option invitation(ServerPlayer p, RoaActor actor) {
        var study = RoaStudy.read(p);
        var history = RoaStory.read(p);
        if (!study.usable(history) || !history.tutor()) return null;
        if (!RoaEra.consistent(p))
            return new Option(msg("timeskip.unavailable"), () -> {});
        return switch (study.checkpoint()) {
            case NONE -> (history.courses() & RoaStudy.COURSES) != RoaStudy.COURSES ? null
                    : option("sunday.offer.choice", () -> reserve(p, actor, study, Sunday::new));
            case LEDGER -> option("banquet.offer.choice", () -> reserve(p, actor, study, Banquet::new));
            case DANCE -> study.bothGiven()
                    ? option("timeskip.offer.choice", () -> RoaVote.offer(p, actor))
                    : option("wands.offer.choice", () -> GiftWands.offer(p, actor));
            case TWO_YEARS -> option("bday10.offer.choice", () -> reserve(p, actor, study, Birthday::new));
            case BIRTHDAY -> study.claimed()
                    ? option("omen.offer.choice", () -> reserve(p, actor, study, OmenScene::new))
                    : actor.isEris() ? option("bday10.claim.choice", () -> Birthday.collect(p, actor)) : null;
            case OMEN -> VoyageVote.invitation(p, actor);
        };
    }

    @FunctionalInterface
    interface Factory {
        RoaEvent create(ServerPlayer p, BlockPos city, RoaActor eris, RoaActor guide);
    }

    static void reserve(ServerPlayer p, RoaActor speaker, RoaStudy expected, Factory factory) {
        var w = p.serverLevel();
        var env = RoaStory.world(w);
        if (env == null || !RoaEra.available(w.getServer()) || RoaEra.after(w.getServer()) != expected.afterJump()
                || !eligible(p) || !NpcDialogues.validSpeaker(p, speaker)
                || !expected.equals(RoaStudy.read(p)) || !expected.usable(RoaStory.read(p))) return;
        var eris = RoaEstate.actor(w, true);
        var guide = RoaEstate.actor(w, false);
        if (eris == null || guide == null || speaker != eris && speaker != guide
                || reserved(w) || RoaEstate.leading(w) || RoaLessons.busy(eris) || RoaLessons.busy(guide)) {
            NpcDialogues.say(p, speaker, msg("sunday.busy"));
            return;
        }
        RoaEvent event = factory.create(p, env.landmarks().at("city_origin"), eris, guide);
        ACTIVE.put(w, event);
        event.travelSpeech.dismiss(p);
        event.open(speaker);
    }

    private static boolean eligible(ServerPlayer p) {
        var state = RoaStory.read(p);
        return RoaStory.eligible(p) && state.tutor() && state.ride().isEmpty() && !p.isPassenger()
                && !p.isSleeping() && PaulDuel.forPlayer(p) == null && GraduationExcursion.viewStage(p) == null;
    }

    abstract void open(RoaActor speaker);
    void release() {}

    final boolean live() {
        return ACTIVE.get(world) == this && player.serverLevel() == world && eligible(player)
                && before.equals(RoaStudy.read(player)) && before.usable(RoaStory.read(player))
                && RoaStory.world(world) != null && RoaEstate.actor(world, true) == eris
                && RoaEstate.actor(world, false) == guide;
    }

    final void end(boolean interrupted) { finishEvent(interrupted, null); }

    final void blockedBy(Component reason) { finishEvent(true, reason); }

    private void finishEvent(boolean interrupted, @Nullable Component reason) {
        if (!ACTIVE.remove(world, this)) return;
        revision++;
        guidance.hide();
        release();
        for (var actor : List.of(eris, guide)) {
            if (actor.isRemoved()) continue;
            actor.getNavigation().stop();
            if (actor.blockPosition().closerThan(city.offset(62,4,56), 7)
                    && actor.getZ() < city.getZ() + 61 && actor.getZ() >= city.getZ() + 49
                    && actor.getX() < city.getX() + 67 && actor.getX() >= city.getX() + 51) continue;
            var spot = SceneSite.safeSpot(world, actor, SceneSite.STUDY.mark(city, actor.isEris()), 2);
            if (spot != null) {
                SceneSite.place(actor, spot);
            } else if (!SceneSite.STUDY.near(city, actor.position(), 13)) {
                // These actors are transient. The original stable UUID will be reclaimed at the estate.
                actor.discard();
            }
        }
        if (interrupted && departed && player.serverLevel() == world && player.isAlive()
                && !player.isRemoved() && !player.hasDisconnected()) {
            var returned = msg("event.returned");
            travelSpeech.replace(player, null, reason == null ? returned : reason.copy().append(" ").append(returned));
        }
    }

    final void travelling(RoaActor actor, Component speech) {
        travelSpeech.replace(player, actor, speech);
    }

    final void notice(Component message) {
        NpcDialogues.travelNotice(player, eris.getName(), message);
    }

    final void dialogue(RoaActor preferred, List<Component> pages, Option... options) {
        guidance.hide();
        if (!live()) { end(true); return; }
        if (!NpcDialogues.validSpeaker(player, preferred)) { end(true); return; }
        final int expected = ++revision;
        speaking = true;
        since = world.getGameTime();
        var safe = java.util.Arrays.stream(options).map(option -> new Option(option.label(), () -> {
            if (!live() || !speaking || revision != expected) return;
            speaking = false;
            revision++;
            option.select().run();
        })).toArray(Option[]::new);
        exchange = () -> live() && speaking && revision == expected;
        NpcDialogues.scene(player, preferred, exchange, pages, safe);
    }

    final void waitFor(int ticks, Runnable action) {
        next = action;
        since = world.getGameTime();
        waitUntil = since + ticks;
    }

    final void go(SceneSite site, Runnable arrived) {
        destination = site;
        next = arrived;
        since = progressAt = world.getGameTime();
        bestDistance = Double.POSITIVE_INFINITY;
        departed = true;
        waitingAtSite = waitingBelow = false;
        arrival.reset();
        direction(since);
    }

    private void direction(long now) {
        // Suppress the route as soon as the player arrives, even if a companion is still catching up.
        // A little hysteresis keeps the marker from flickering while stepping onto the threshold.
        if (destination.near(city, player.position(), 3) && player.onGround()) waitingAtSite = true;
        if (!destination.near(city, player.position(), 3.35)) waitingAtSite = false;
        if (waitingAtSite) guidance.hide();
        else guidance.show(destination, now);
    }

    private boolean accompany(RoaActor actor, long now) {
        var target = destination.mark(city, actor.isEris());
        var partner = actor == eris ? guide : eris;
        boolean overlap = actor.getBoundingBox().intersects(partner.getBoundingBox());
        if (!overlap && destination.near(city, actor.position(), 4.5) && actor.onGround()
                && NpcDialogues.validSpeaker(player, actor) && player.canInteractWithEntity(actor, -.2)) {
            actor.getNavigation().stop();
            actor.getLookControl().setLookAt(player, 35, 30);
            return true;
        }
        if (!overlap && now % 10 != 0) return false;
        if (!overlap && now - progressAt < 80 && actor.distanceToSqr(player) < 20 * 20) {
            if (world.isPositionEntityTicking(target))
                actor.getNavigation().moveTo(target.getX() + .5, target.getY(), target.getZ() + .5, 1.12);
            return false;
        }
        if (!destination.near(city, player.position(), 3.0)) return false;
        if (overlap && actor == eris) {
            // A single mover avoids both companions choosing the same newly vacant spot.
            actor.getNavigation().stop();
            return false;
        }
        // A nominal arrival five blocks away may be outside the player's real talk reach. Search
        // from the authored mark, without moving the player or touching anything they have built.
        for (var spot : BlockPos.withinManhattan(target, 4, 0, 4)) {
            Vec3 feet = Vec3.atBottomCenterOf(spot);
            if (!destination.near(city, feet, 4.5) || !inRange(player.position(), feet, player.entityInteractionRange())
                    || !SceneSite.clear(world, actor, spot)) continue;
            Vec3 eye = feet.add(0, actor.getEyeHeight(), 0);
            var ray = new net.minecraft.world.level.ClipContext(player.getEyePosition(), eye,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, player);
            if (world.clip(ray).getType() != net.minecraft.world.phys.HitResult.Type.MISS) continue;
            SceneSite.place(actor, spot);
            break;
        }
        return false;
    }

    static boolean inRange(Vec3 player, Vec3 feet, double reach) {
        double horizontal = player.subtract(feet).horizontalDistanceSqr();
        return horizontal >= .85 * .85 && horizontal <= Math.pow(Math.min(2.7, reach - .1), 2)
                && reach > .95 && Math.abs(feet.y - player.y) < .9;
    }

    /** Wait for all three positions to settle before starting an automatic exchange. */
    static final class Arrival {
        private static final int SETTLE = 6;
        private static final double PLAYER_DRIFT = .05, ACTOR_DRIFT = .12;
        private long lastTick = Long.MIN_VALUE;
        private Vec3 owner, first, second;
        private int stable;

        void reset() {
            stable = 0;
            lastTick = Long.MIN_VALUE;
        }

        boolean ready(long tick, Vec3 player, Vec3 eris, Vec3 guide) {
            if (lastTick == tick) return false;
            // ServerPlayer positions reflect the accepted movement packets. The reported
            // velocity need not describe a player walking past a newly opened dialogue.
            if (stable == 0 || tick != lastTick + 1 || player.distanceToSqr(owner) > PLAYER_DRIFT * PLAYER_DRIFT
                    || eris.distanceToSqr(first) > ACTOR_DRIFT * ACTOR_DRIFT
                    || guide.distanceToSqr(second) > ACTOR_DRIFT * ACTOR_DRIFT) {
                stable = 0;
                owner = player;
                first = eris;
                second = guide;
            }
            lastTick = tick;
            return ++stable >= SETTLE;
        }
    }

    // Pause before both the overlap correction and the far companion catch-up. A search
    // centred on the player upstairs could otherwise also select a neighbouring shop roof.
    final void walk(long now, @Nullable RoaRampart wall) {
        if (wall != null && (wall.blocks(player.getBoundingBox()) || waitingBelow
                && (!player.onGround() || Math.abs(player.getY() - city.getY() - 4) > .5))) {
            waitingBelow = true;
            for (var actor : List.of(eris, guide)) {
                actor.stopInPlace();
                var control = actor.getMoveControl();
                if (control.hasWanted()) control.setWantedPosition(actor.getX(), actor.getY(), actor.getZ(), 0);
            }
            direction(now);
            return;
        }
        if (waitingBelow) {
            waitingBelow = false;
            arrival.reset();
            bestDistance = Double.POSITIVE_INFINITY;
            // Keep the original destination, callback and overall deadline.
            progressAt = now;
        }
        var mark = destination.destination(city);
        double distance = player.position().distanceTo(Vec3.atBottomCenterOf(mark));
        if (distance < bestDistance - .6) {
            bestDistance = distance;
            progressAt = now;
        }
        direction(now);
        if (distance > 6) {
            if (eris.getBoundingBox().intersects(guide.getBoundingBox()) && now % 6 == 0) {
                var side = SceneSite.safeSpot(world, guide, eris.blockPosition().east(), 1, wall);
                if (side != null) {
                    SceneSite.place(guide, side);
                    if (wall != null) return; // Do not also move the same guide again this tick.
                }
            }
            if (now % 12 == 0) {
                for (var actor : List.of(eris, guide)) {
                    double gap = actor.distanceToSqr(player);
                    if (gap > 18 * 18 || wall != null && wall.blocks(actor.getBoundingBox())) {
                        var safe = SceneSite.safeSpot(world, actor,
                                player.blockPosition().offset(actor.isEris() ? -1 : 1, 0, 1), 2, wall);
                        if (safe != null) {
                            SceneSite.place(actor, safe);
                        }
                    } else if (gap > 3.2 * 3.2) {
                        var tail = player.position().subtract(actor.position()).multiply(1, 0, 1).normalize();
                        double side = actor.isEris() ? 1.05 : -1.05;
                        Vec3 flank = player.position().add(-tail.z * side, 0, tail.x * side);
                        var nav = actor.getNavigation();
                        if (wall != null) {
                            var path = nav.createPath(flank.x, flank.y, flank.z, 1);
                            if (path == null || path.isDone()) path = nav.createPath(player, 1);
                            nav.moveTo(path, 1.12);
                        } else if (!nav.moveTo(flank.x, flank.y, flank.z, 1.12)) {
                            nav.moveTo(player, 1.12);
                        }
                    }
                    else actor.getNavigation().stop();
                }
            }
            return;
        }
        boolean first = accompany(eris, now);
        boolean second = accompany(guide, now);
        if (!destination.near(city, player.position(), 3.0) || !player.onGround()) return;
        if (!first || !second) {
            if (now - progressAt > 220) blockedBy(msg("event.blocked"));
            return;
        }
        // Revalidate on every tick above. A gap in readiness restarts the hold.
        if (!arrival.ready(now, player.position(), eris.position(), guide.position())) return;
        travelSpeech.dismiss(player);
        destination = null;
        resume();
    }

    private void resume() {
        var action = next;
        next = null;
        action.run();
    }

    void perform(long now) {}

    private void tick() {
        if (!live()) { end(true); return; }
        var now = world.getGameTime();
        if (now < since || now - since >= 3600 || !player.blockPosition().closerThan(city.offset(85,4,72), 155)) {
            end(true);
            return;
        }
        if (speaking) {
            if (!NpcDialogues.readingScene(player, exchange)) end(true);
            return;
        }
        if (NpcDialogues.reading(player)) {
            guidance.hide();
            return;
        }
        if (destination != null) walk(now, RoaRampart.active(world));
        else if (next != null && now >= waitUntil) resume();
        else perform(now);
    }

    static void cancel(ServerLevel level) {
        var event = ACTIVE.get(level);
        if (event != null) event.end(false);
    }

    @SubscribeEvent public static void tickEvents(ServerTickEvent.Post tick) {
        for (var event : List.copyOf(ACTIVE.values()))
            if (event.world.getServer() == tick.getServer()) event.tick();
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && attending(p)) cancel(p.serverLevel());
    }

    @SubscribeEvent public static void shutdown(ServerStoppedEvent event) {
        ACTIVE.keySet().removeIf(w -> w.getServer() == event.getServer());
    }
}
