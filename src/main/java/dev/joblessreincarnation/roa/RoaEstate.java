package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress.Stage;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.roa.market.RoaMarket;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A shared classroom, private admission and lesson receipts. No new terrain or catalogue of world actors. */
public final class RoaEstate {
    static final String GUARD_SLOT = "city/r2_c2/mansion_01";
    private static final String PREFIX = "dialogue.jobless_reincarnation.roa_tutor.";
    private static final String MSG = "message.jobless_reincarnation.roa_tutor.";
    private static final Component GUIDE = Component.translatable("entity.jobless_reincarnation.ghislaine_dedoldia");
    private static final Component STUDENT = Component.translatable("entity.jobless_reincarnation.eris_boreas");
    private static final List<BlockPos> WALK = List.of(new BlockPos(91,4,68),
            new BlockPos(81,4,64), new BlockPos(64,4,64), new BlockPos(63,4,56));
    private static final Map<ServerLevel, Walk> LEADING = new WeakHashMap<>();
    // A recovered guide no longer reserves the classroom. Only the displaced visitor needs the route.
    private static final Map<ServerPlayer, ClassroomRoute> RECOVERIES = new IdentityHashMap<>();

    private record ClassroomRoute(ServerLevel level, BlockPos city, RoaGuidance guidance, long since) {}

    static void guideAfterRecovery(ServerPlayer p, BlockPos city) {
        if (RECOVERIES.containsKey(p) || SceneSite.STUDY.near(city, p.position(), 3)) return;
        var route = new ClassroomRoute(p.serverLevel(), city.immutable(), RoaGuidance.forPlayer(p, city),
                p.serverLevel().getGameTime());
        RECOVERIES.put(p, route);
        NpcDialogues.travelNotice(p, Component.empty(), Component.translatable(MSG + "ghislaine.stuck_teleport"));
        updateRecovery(p);
    }

    static void updateRecovery(ServerPlayer p) {
        var route = RECOVERIES.get(p);
        if (route == null) return;
        long now = route.level.getGameTime();
        if (p.serverLevel() != route.level || VoyageEstate.departed(route.level) || !RoaStory.eligible(p) || p.hasDisconnected()
                || RoaStory.read(p).stage() != Stage.ADMITTED || p.isPassenger()
                || !p.blockPosition().closerThan(route.city.offset(78, 4, 62), 58)
                || now < route.since || now - route.since >= 3600
                || SceneSite.STUDY.near(route.city, p.position(), 3) && p.onGround()) {
            clearRecovery(p);
        } else if (NpcDialogues.reading(p)) {
            route.guidance.hide();
        } else {
            route.guidance.route(SceneSite.STUDY.destination(route.city),
                    Component.translatable("dialogue.jobless_reincarnation.roa.lesson.meet_study"), now);
        }
    }

    static void clearRecovery(ServerPlayer p) {
        var route = RECOVERIES.remove(p);
        if (route != null) route.guidance.hide();
    }

    static void forget(net.minecraft.server.MinecraftServer server) {
        RECOVERIES.values().removeIf(route -> route.level.getServer() == server);
        LEADING.keySet().removeIf(level -> level.getServer() == server);
    }

    private static final class Walk {
        final UUID player;
        int step;
        long lastProgress;
        double best = Double.MAX_VALUE;
        Walk(ServerPlayer p) { player = p.getUUID(); lastProgress = p.serverLevel().getGameTime(); }
    }

    private static Component text(String key) { return Component.translatable(PREFIX + key); }
    static UUID id(ServerLevel w, boolean eris) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:estate/" + w.getSeed() + "/" + (eris ? "student" : "guide"))
                .getBytes(StandardCharsets.UTF_8));
    }
    public static boolean leading(ServerLevel world) { return LEADING.containsKey(world); }

    static void stopLeading(ServerLevel world) { LEADING.remove(world); }

    static @Nullable RoaActor actor(ServerLevel w, boolean eris) {
        if (VoyageEstate.departed(w)) return null;
        return w.getEntity(id(w, eris)) instanceof RoaActor a && a.isAlive() && !a.inCoach() && a.isEris() == eris ? a : null;
    }

    private static @Nullable RoaActor ensure(ServerLevel w, boolean eris, BlockPos at) {
        if (VoyageEstate.departed(w)) return null;
        var found = actor(w, eris);
        if (found != null) return found;
        if (!w.isPositionEntityTicking(at)) return null;
        var a = (eris ? ModContent.ROA_ERIS : ModContent.ROA_GHISLAINE).get().create(w);
        if (a == null) return null;
        // A remodeled study may still fit the shorter child under an upper slab.
        if (eris && RoaEra.after(w.getServer())) a.grow();
        for (var candidate : BlockPos.withinManhattan(at, 2, 0, 2)) {
            if (!SceneSite.clear(w, a, candidate)) continue;
            a.setUUID(id(w, eris));
            a.moveTo(candidate.getX() + .5, candidate.getY(), candidate.getZ() + .5, eris ? -55 : 45, 0);
            return w.addFreshEntity(a) ? a : null;
        }
        return null;
    }

    /** Preserve the resident and UUID whenever a legal position is available. Never clear a player's ceiling. */
    static void growSafely(ServerLevel world, RoaActor actor) {
        if (VoyageEstate.departed(world) || !actor.isEris() || actor.olderEris()) return;
        actor.grow();
        var body = actor.getBoundingBox();
        if (NpcLoadedChunks.ready(world, body)
                && world.noCollision(actor, body) && !world.containsAnyLiquid(body)) return;
        var spot = SceneSite.safeSpot(world, actor, actor.blockPosition(), 3);
        if (spot == null) {
            // As with a canceled outing, the non-persistent estate actor can be reclaimed at a clear study.
            actor.discard();
            return;
        }
        SceneSite.place(actor, spot);
    }

    static boolean canAskDirections(RoaProgress progress) {
        return progress.ride().isEmpty() && switch (progress.stage()) {
            case ADMITTED, CHALLENGE, SHOWN -> true;
            default -> false;
        };
    }

    static Component roomDirections(BlockPos origin) {
        var room = origin.offset(60, 4, 56);
        return Component.translatable(MSG + "room", room.getX(), room.getY(), room.getZ());
    }

    static void gate(ServerPlayer p, TownsfolkEntity guard) {
        if (VoyageEstate.departed(p.serverLevel())) {
            // Both old mansion greetings promise residents who have left. Keep the watch on duty.
            if (RoaMarket.ownsSlot(p, guard) && GUARD_SLOT.equals(guard.slot()) && NpcDialogues.validSpeaker(p, guard))
                NpcDialogues.say(p, guard, Component.translatable("dialogue.jobless_reincarnation.roa.square_04"));
            return;
        }
        var progress = RoaStory.read(p);
        if (progress.stage() != Stage.AT_ESTATE) {
            if (!canAskDirections(progress) || p.isPassenger()) {
                RoaMarket.talk(p, guard, progress.tutor());
                return;
            }
            // The meeting point is stable even when another player has the guide or the room is unloaded.
            var estate = RoaStory.world(p.serverLevel());
            if (estate != null) NpcDialogues.say(p, guard, roomDirections(estate.landmarks().at("city_origin")));
            return;
        }
        NpcDialogues.say(p, guard, text("gate.welcome"), new Option(text("gate.choice.enter"), () -> {
            var world = p.serverLevel();
            var env = RoaStory.world(world);
            if (VoyageEstate.departed(world) || env == null || !RoaMarket.ownsSlot(p,guard) || !GUARD_SLOT.equals(guard.slot())) return;
            var old = RoaStory.read(p);
            var admitted = old.admit();
            if (admitted == old) return;
            RoaStory.save(p, admitted);
            BlockPos c = env.landmarks().at("city_origin");
            if (RoaEvent.reserved(world)) {
                NpcDialogues.travelNotice(p, GUIDE, roomDirections(c));
                return;
            }
            var guide = ensure(world, false, c.offset(92,4,71));
            if (guide != null && !RoaLessons.busy(guide) && !LEADING.containsKey(world)
                    && guide.distanceToSqr(p) < 100) {
                LEADING.put(world, new Walk(p));
                NpcDialogues.travelNotice(p, GUIDE, text("ghislaine.lead_1"), text("ghislaine.lead_2"),
                        Component.translatable(MSG + "ghislaine.leading"));
            } else {
                // A second player can still enter while the first group has the guide.
                NpcDialogues.travelNotice(p, GUIDE, text("ghislaine.lead_1"), roomDirections(c));
            }
        }));
    }

    static void tick(ServerPlayer p, BlockPos c) {
        var w = p.serverLevel();
        if (VoyageEstate.departed(w) || RoaEvent.reserved(w)) return;
        var walk = LEADING.get(w);
        if (walk != null) {
            var owner = w.getServer().getPlayerList().getPlayer(walk.player);
            if (owner == null || owner.level() != w || !owner.isAlive() || !owner.blockPosition().closerThan(c.offset(78,4,62), 58)
                    || w.getGameTime() - walk.lastProgress > 600) {
                LEADING.remove(w);
                walk = null;
            }
        }
        if (RoaStory.read(p).stage() == Stage.AT_ESTATE || !p.blockPosition().closerThan(c.offset(78,4,62), 53)) return;
        var eris = ensure(w, true, c.offset(60,4,56));
        if (eris != null && !eris.olderEris() && RoaEra.after(w.getServer())) growSafely(w, eris);
        var guide = ensure(w, false, c.offset(63,4,56));
        if (guide == null || eris == null || eris.isRemoved() || RoaLessons.busy(guide) || RoaLessons.busy(eris)) return;
        // The previous guide can have stopped at the gate if a different visitor left mid-walk.
        // Reunite the pair when a new arrival reaches the classroom. Never take an occupied actor.
        if (walk == null) {
            boolean split = guide.distanceToSqr(eris) > 100 || guide.getZ() >= c.getZ() + 71;
            if ((!RoaStory.read(p).tutor() || split) && p.blockPosition().closerThan(c.offset(61,4,56), 10)
                    && !NpcDialogues.hasReader(guide) && !NpcDialogues.hasReader(eris)) {
                gather(p, c.offset(60,4,56), eris);
                gather(p, c.offset(63,4,56), guide);
            }
            return;
        }
        if (!walk.player.equals(p.getUUID())) return;
        if (guide.distanceToSqr(p) > 144) { guide.getNavigation().stop(); return; }
        var point = c.offset(WALK.get(walk.step));
        var dest = Vec3.atBottomCenterOf(point);
        double d = guide.distanceToSqr(dest);
        if (d < 1.6) {
            walk.best = Double.MAX_VALUE;
            walk.lastProgress = w.getGameTime();
            if (++walk.step == WALK.size()) {
                LEADING.remove(w);
                guide.getNavigation().stop();
            }
            return;
        }
        if (d < walk.best - .2) {
            walk.best = d;
            walk.lastProgress = w.getGameTime();
        }
        if (w.getGameTime() - walk.lastProgress < 120) {
            if (w.isPositionEntityTicking(point)) guide.getNavigation().moveTo(dest.x, dest.y, dest.z, 1.05);
        } else {
            var room = c.offset(63,4,56);
            if (!SceneSite.clear(w, guide, room)) return;
            guide.getNavigation().stop();
            guide.moveTo(Vec3.atBottomCenterOf(room));
            guide.setDeltaMovement(Vec3.ZERO);
            guide.resetFallDistance();
            LEADING.remove(w);
            guideAfterRecovery(p, c);
        }
    }

    private static void gather(ServerPlayer p, BlockPos target, RoaActor a) {
        if (a.blockPosition().closerThan(target, 3)) return;
        var w = p.serverLevel();
        for (var pos : BlockPos.withinManhattan(target,2,0,2)) {
            if (!SceneSite.clear(w,a,pos)) continue;
            a.getNavigation().stop();
            a.moveTo(Vec3.atBottomCenterOf(pos));
            a.setDeltaMovement(Vec3.ZERO);
            a.resetFallDistance();
            return;
        }
    }

    private static boolean canMeet(ServerPlayer p, RoaActor a) {
        return RoaStory.eligible(p) && RoaStory.world(p.serverLevel()) != null
                && actor(p.serverLevel(), a.isEris()) == a && !p.isPassenger()
                && !RoaLessons.busy(a) && NpcDialogues.validSpeaker(p, a);
    }

    static void interact(ServerPlayer p, RoaActor a) {
        if (a.inCoach() || actor(p.serverLevel(), a.isEris()) != a || RoaStory.world(p.serverLevel()) == null) return;
        if (RoaEvent.interact(p, a)) return;
        var state = RoaStory.read(p);
        if (state.departed() && !state.letter() && !a.isEris()) RoaTravel.giveLetter(p);
        if (state.tutor()) {
            RoaLessons.talk(p, a);
            return;
        }
        if (!canMeet(p,a)) return;
        if (state.stage() == Stage.ADMITTED) {
            if (!a.isEris()) {
                NpcDialogues.say(p, a, text("ghislaine.lead_2"));
                return;
            }
            Runnable respond = () -> {
                if (!canMeet(p,a) || RoaStory.read(p).stage() != Stage.ADMITTED) return;
                var guide = actor(p.serverLevel(), false);
                if (guide == null || guide.distanceToSqr(a) > 100 || RoaLessons.busy(guide)) {
                    NpcDialogues.say(p, a, Component.translatable(DIALOGUE_BUSY));
                    return;
                }
                RoaStory.save(p, RoaStory.read(p).challenge());
                a.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                NpcDialogues.travelNotice(p, STUDENT, text("eris.slap"), Component.translatable(MSG + "eris.slap_hit"));
                NpcDialogues.travelNotice(p, GUIDE, text("ghislaine.step_in"));
                NpcDialogues.travelNotice(p, STUDENT, text("eris.challenge"), Component.translatable(MSG + "icebreak.prompt"));
            };
            NpcDialogues.say(p, a, text("eris.meet_1"), new Option(text("choice.reply_skill"), respond),
                    new Option(text("choice.reply_calm"), respond));
        } else if (state.stage() == Stage.CHALLENGE) {
            NpcDialogues.say(p, a, text(a.isEris() ? "eris.waiting_magic" : "ghislaine.waiting_magic"));
        } else if (state.stage() == Stage.SHOWN) {
            if (!a.isEris()) { NpcDialogues.say(p, a, text("ghislaine.ask_eris")); return; }
            NpcDialogues.say(p, a, text("eris.tsundere_accept"), new Option(text("choice.accept_job"), () -> {
                if (!canMeet(p,a) || RoaStory.read(p).stage() != Stage.SHOWN) return;
                RoaStory.save(p, RoaStory.read(p).appoint());
                NpcDialogues.travelNotice(p, GUIDE, text("ghislaine.hired"));
                NpcDialogues.say(p, a, text("eris.hired_end"));
            }));
        } else NpcDialogues.say(p, a, Component.translatable(MSG + "ask_guard"));
    }

    private static final String DIALOGUE_BUSY = "dialogue.jobless_reincarnation.roa.lesson.busy";

    /** Called only after a successful use of an already known spell, never on charge or cancellation. */
    public static void cast(ServerPlayer p) {
        if (RoaStory.read(p).stage() != Stage.CHALLENGE || !RoaStory.eligible(p) || RoaStory.world(p.serverLevel()) == null) return;
        var a = actor(p.serverLevel(), true);
        var b = actor(p.serverLevel(), false);
        if (a == null || b == null || p.distanceToSqr(a) > 100 || p.distanceToSqr(b) > 100
                || RoaLessons.busy(a) || RoaLessons.busy(b) || !p.hasLineOfSight(a) || !p.hasLineOfSight(b)) return;
        RoaStory.save(p, RoaStory.read(p).showMagic());
        NpcDialogues.travelNotice(p, STUDENT, text("eris.impressed"));
    }
    private RoaEstate() {}
}
