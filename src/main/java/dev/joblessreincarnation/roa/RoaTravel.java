package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.PaulDuel;
import dev.joblessreincarnation.naming.Naming;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcDialogues.Option;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.npc.TownsfolkEntity;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress.Line;
import dev.joblessreincarnation.roa.RoaProgress.Ride;
import dev.joblessreincarnation.roa.RoaProgress.Stage;
import dev.joblessreincarnation.roa.coach.RoaCoachEntity;
import dev.joblessreincarnation.roa.market.RoaCoins;
import dev.joblessreincarnation.roa.market.RoaMarket;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One durable ticket per player. Only the onboard conversation can authorize the short route. */
public final class RoaTravel {
    private static final TicketType<UUID> BOARDING = TicketType.create("jr_coach_board", UUID::compareTo, 60);
    private static final int FARE = 5;
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.";
    private static final String MESSAGE = "message.jobless_reincarnation.";
    private static final String ESCORT = DIALOGUE + "roa_escort.";
    private static final String TICKET = DIALOGUE + "roa.coach.";
    private static final String BOOK = "book.jobless_reincarnation.pauls_letter.";
    private static final Component DRIVER = tr("entity.jobless_reincarnation.carriage_driver");
    private static final Component GUIDE = tr("entity.jobless_reincarnation.ghislaine_dedoldia");
    private static final Map<ServerPlayer, Timing> TIMINGS = new WeakHashMap<>();
    private static final class Timing {
        int nextUse, missingTicks, pausedTicks, entrance, failed;
        boolean seated, readingLetter;
    }

    private static Component tr(String key, Object... args) { return Component.translatable(key, args); }
    private static Component dest(boolean village) { return tr(MESSAGE + "carriage.dest." + (village ? "buena" : "roa")); }
    private static Option choice(String key, Runnable action) { return new Option(tr(key), action); }

    static boolean publicFare(RoaProgress state, boolean departed) {
        return state.canTravel() || departed && state.visited() && state.ride().isEmpty();
    }

    /** Once the estate is empty an unfinished escort must neither lock a visitor in town nor
     * become a free fare. Use the ordinary ticket calculation, retaining the real story fields. */
    static RoaProgress boarding(RoaProgress state, Ride ticket, boolean departed) {
        if (!departed) return state.board(ticket);
        if (ticket.line() == Line.ESCORT || !publicFare(state, true)) return state;
        if (!state.escorting()) return state.board(ticket);
        // Reuse the canonical fee bits from a temporary quote. Never save the quote as player progress.
        var fare = RoaProgress.EMPTY.visit().board(ticket);
        return new RoaProgress(state.stage(), state.visited(), state.letter(), state.courses(),
                fare.ride(), fare.interrupted(), state.paidRoutes() | fare.paidRoutes());
    }

    static void tickets(ServerPlayer p, @Nullable TownsfolkEntity host) {
        var env = RoaStory.world(p.serverLevel());
        if (env == null || p.isPassenger() || RoaEvent.attending(p)) return;
        boolean village = host != null;
        BlockPos post = RoaRoutes.villageSign(env);
        var state = RoaStory.read(p);
        boolean departed = VoyageEstate.departed(p.serverLevel());
        boolean escort = !departed && host != null && state.canResumeAtRoa();
        boolean unlocked = escort || publicFare(state, departed);
        Line line = village ? Line.TO_BUENA : Line.TO_ROA;
        boolean paid = state.prepaid(line);
        var greeting = tr(DIALOGUE + "roa.coach_01");
        var text = escort ? tr(TICKET + "resume_escort") : !unlocked ? tr(TICKET + "locked")
                : paid ? tr(TICKET + "resume") : tr(TICKET + "offer", dest(village), FARE);
        Option[] choices = !unlocked ? new Option[0] : new Option[] {
                choice(TICKET + (escort || paid ? "board" : "ride"), () -> {
                    if (!RoaStory.eligible(p) || RoaEvent.attending(p) || p.isSleeping()
                            || p.isPassenger() || p.isVehicle() || PaulDuel.forPlayer(p) != null
                            || GraduationExcursion.viewStage(p) != null || RoaStory.world(p.serverLevel()) != env) return;
                    if (host == null ? !RoaInteractions.atSign(p, post)
                            : !RoaMarket.ownsSlot(p, host) || !host.slot().endsWith("/coach_01")) return;
                    var current = RoaStory.read(p);
                    if (departed != VoyageEstate.departed(p.serverLevel())) return;
                    if (escort) {
                        if (current.canResumeAtRoa() && !resumeEscort(p, env)) notice(p, "blocked");
                        return;
                    }
                    if (!publicFare(current, departed) || paid != current.prepaid(line)) return;
                    var quote = paid ? RoaCoins.Result.PAID : RoaCoins.quote(p, FARE);
                    if (quote != RoaCoins.Result.PAID) {
                        denied(p, quote);
                        return;
                    }
                    var ticket = new Ride(UUID.randomUUID(), line);
                    if (!board(p, env, ticket)) notice(p, "blocked");
                }), choice(TICKET + "back", () -> {})
        };
        if (host != null) NpcDialogues.show(p, host, List.of(greeting, text), choices);
        else NpcDialogues.atStop(p, () -> RoaInteractions.atSign(p, post), text, choices);
    }

    private static void denied(ServerPlayer p, RoaCoins.Result result) {
        NpcDialogues.travelNotice(p, DRIVER, result == RoaCoins.Result.POOR
                ? tr(TICKET + "poor", FARE) : tr(DIALOGUE + "roa.shop.full"));
    }
    private static void notice(ServerPlayer p, String key) {
        NpcDialogues.travelNotice(p, DRIVER, tr(MESSAGE + "carriage." + key));
    }

    static void boardEscort(ServerPlayer p, RoaEnvironment env) {
        var state = RoaStory.read(p);
        if (VoyageEstate.departed(p.serverLevel())) return;
        if (!state.awaitingEscort() || p.isPassenger() || p.isSleeping() || p.isVehicle() || NpcDialogues.reading(p)) return;
        var at = RoaRoutes.villageSign(env).south(4);
        var level = p.serverLevel();
        if (level.getWorldBorder().isWithinBounds(at)) {
            var chunk = new ChunkPos(at);
            level.getChunkSource().addRegionTicket(BOARDING, chunk, 3, p.getUUID(), false);
            if (level.isPositionEntityTicking(at) && NpcLoadedChunks.ready(level, new AABB(at).inflate(6))
                    && board(p, env, new Ride(UUID.randomUUID(), Line.ESCORT))) return;
            var timing = TIMINGS.computeIfAbsent(p, ignored -> new Timing());
            if (++timing.failed < 30) return;
            level.getChunkSource().removeRegionTicket(BOARDING, chunk, 3, p.getUUID(), false);
        }
        // Persist the requirement for a new confirmation across logout and server restart.
        RoaStory.save(p, state.interruptBoarding());
        TIMINGS.remove(p);
        notice(p, "retry");
    }

    /** Called only on the confirmed city seller option. A rejected start keeps the interruption intact. */
    static boolean resumeEscort(ServerPlayer p, RoaEnvironment env) {
        return !VoyageEstate.departed(p.serverLevel()) && RoaStory.read(p).canResumeAtRoa()
                && board(p, env, new Ride(UUID.randomUUID(), Line.ESCORT));
    }

    private static boolean board(ServerPlayer p, RoaEnvironment env, Ride ticket) {
        var original = RoaStory.read(p);
        var next = boarding(original, ticket, VoyageEstate.departed(p.serverLevel()));
        if (next == original) return false;
        var world = p.serverLevel();
        boolean escort = ticket.line() == Line.ESCORT;
        boolean fromCity = escort && original.canResumeAtRoa();
        var path = fromCity ? RoaRoutes.resumeEscort(env) : RoaRoutes.build(env, ticket.line() == Line.TO_BUENA, escort);
        var coach = ModContent.ROA_COACH.get().create(world);
        if (coach == null) return false;
        var at = path.points().getFirst();
        if (fromCity && (!world.isPositionEntityTicking(BlockPos.containing(at))
                || !NpcLoadedChunks.ready(world, AABB.ofSize(at, 11, 1, 11)))) return false;
        RoaActor escortActor = null;
        if (escort) {
            escortActor = ModContent.ROA_GHISLAINE.get().create(world);
            if (escortActor == null) return false;
            escortActor.escort(ticket.id());
            escortActor.moveTo(at.x, at.y, at.z, 0, 0);
            if (!world.addFreshEntity(escortActor)) return false;
        }
        if (!coach.begin(p, ticket.id(), path, escortActor)) {
            if (escortActor != null) escortActor.discard();
            return false;
        }
        if (!escort && !original.prepaid(ticket.line())) {
            var payment = RoaCoins.pay(p, FARE);
            if (payment != RoaCoins.Result.PAID) {
                coach.cancel(p, ticket.id());
                denied(p, payment);
                return true;
            }
        }
        RoaStory.save(p, next);
        Timing clock = new Timing();
        clock.seated = true;
        if (fromCity) clock.entrance = 1;
        TIMINGS.put(p, clock);
        if (escort) {
            if (original.stage() == Stage.AWAKE) {
                NpcDialogues.travelNotice(p, DRIVER, tr(MESSAGE + "roa_escort.wake_1"),
                        tr(MESSAGE + "roa_escort.wake_2"), tr(MESSAGE + "roa_escort.read_hint"));
            } else if (!fromCity) {
                NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.skip_hint"));
            }
        } else {
            NpcDialogues.travelNotice(p, DRIVER, original.prepaid(ticket.line()) ? tr(TICKET + "board") : tr(TICKET + "paid", FARE),
                    tr(MESSAGE + "carriage.ride_hint", dest(ticket.line() == Line.TO_BUENA)));
        }
        return true;
    }

    private static @Nullable RoaActor companion(RoaCoachEntity coach, Ride ride) {
        for (var entity : coach.getPassengers()) {
            if (entity instanceof RoaActor actor && actor.isAlive() && actor.getUUID().equals(coach.companionId())
                    && actor.accompanying(ride.id())) return actor;
        }
        return null;
    }

    public static void passengerUse(ServerPlayer p, int coachId) {
        if (!RoaStory.eligible(p) || !(p.getVehicle() instanceof RoaCoachEntity coach)
                || coachId != coach.getId() || RoaStory.world(p.serverLevel()) == null || NpcDialogues.reading(p)) return;
        var state = RoaStory.read(p);
        var ride = state.ride().orElse(null);
        if (ride == null || !aboard(p, coach, ride)) return;
        var timing = TIMINGS.computeIfAbsent(p, ignored -> new Timing());
        if (p.tickCount < timing.nextUse) return;
        timing.nextUse = p.tickCount + 5;
        if (ride.line() == Line.ESCORT) {
            var guide = companion(coach, ride);
            if (guide == null) return;
            if (state.stage() == Stage.LETTER_READ && !state.letter() && p.getInventory().getFreeSlot() >= 0) giveLetter(p);
            if (state.stage() == Stage.AWAKE) letter(p, coach, guide, ride, 0);
            else if (coach.canSkip()) NpcDialogues.say(p, guide, tr(ESCORT + "ghislaine.ride_prompt"),
                    choice(ESCORT + "choice.nap", () -> {
                        if (aboard(p, coach, ride) && coach.requestSkip(p, ride.id()))
                            NpcDialogues.narrate(p, guide, List.of(tr(ESCORT + "ghislaine.nap_ack")));
                    }), choice(ESCORT + "choice.watch", () -> NpcDialogues.say(p, guide, tr(ESCORT + "ghislaine.watch_ack"))));
            else NpcDialogues.say(p, guide, tr(ESCORT + "ghislaine.almost"));
        } else if (coach.canSkip()) {
            String key = DIALOGUE + "carriage.";
            NpcDialogues.say(p, coach, tr(key + "driver.ride_prompt", dest(ride.line() == Line.TO_BUENA)),
                    choice(key + "choice.skip", () -> { if (aboard(p, coach, ride)) coach.requestSkip(p, ride.id()); }),
                    choice(key + "choice.stay", () -> {}));
        }
    }

    private static boolean aboard(ServerPlayer p, RoaCoachEntity coach, Ride ride) {
        return (ride.line() != Line.ESCORT || !VoyageEstate.departed(p.serverLevel()))
                && p.getVehicle() == coach && coach.matches(p, ride.id()) && RoaStory.read(p).matches(ride.id(), ride.line());
    }

    private static void letter(ServerPlayer p, RoaCoachEntity coach, RoaActor guide, Ride ride, int page) {
        if (!aboard(p, coach, ride) || companion(coach, ride) != guide || RoaStory.read(p).stage() != Stage.AWAKE) return;
        var timing = TIMINGS.computeIfAbsent(p, ignored -> new Timing());
        timing.readingLetter = page > 0;
        guide.offerLetter(!timing.readingLetter);
        var who = Naming.shortName(p);
        List<Component> pages = switch (page) {
            case 0 -> List.of(tr(ESCORT + "ghislaine.intro_1"), tr(ESCORT + "ghislaine.intro_2"),
                    tr(MESSAGE + "roa_escort.untie"), tr(ESCORT + "ghislaine.hand_letter"));
            case 1 -> List.of(tr(ESCORT + "letter.part1", who), tr(ESCORT + "ghislaine.react1"),
                    tr(ESCORT + "letter.joke"), tr(ESCORT + "ghislaine.sit1"));
            case 2 -> List.of(tr(ESCORT + "letter.part2"), tr(ESCORT + "ghislaine.react2"));
            default -> List.of(tr(ESCORT + "letter.part3"), tr(ESCORT + "letter.part4"), tr(ESCORT + "ghislaine.after_letter"));
        };
        String key = page == 0 ? "read_letter" : page == 3 ? "finish_letter" : "next";
        NpcDialogues.show(p, guide, pages, choice(ESCORT + "choice." + key, () -> {
            if (!aboard(p, coach, ride) || companion(coach, ride) != guide) return;
            if (page < 3) letter(p, coach, guide, ride, page + 1);
            else {
                var read = RoaStory.read(p).readLetter(ride.id());
                RoaStory.save(p, read);
                giveLetter(p);
                NpcDialogues.narrate(p, guide, List.of(tr(MESSAGE + "roa_escort.skip_hint")));
            }
        }));
    }

    static void giveLetter(ServerPlayer p) {
        if (VoyageEstate.departed(p.serverLevel())) return;
        var progress = RoaStory.read(p);
        if (progress.keepLetter() == progress) return;
        var book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(DataComponents.ITEM_NAME, tr(BOOK + "title"));
        book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough("Paul's Letter"),
                "Paul Greyrat", 0, List.of(Filterable.passThrough(tr(BOOK + "page1", Naming.shortName(p))),
                Filterable.passThrough(tr(BOOK + "page2"))), true));
        int slot = p.getInventory().getFreeSlot();
        if (slot >= 0) {
            p.getInventory().setItem(slot, book);
            p.getInventory().setChanged();
            RoaStory.save(p, progress.keepLetter());
            p.inventoryMenu.broadcastChanges();
        } else notice(p, "letter_full");
    }

    private static void interrupted(ServerPlayer p, RoaProgress state, Ride ticket) {
        var next = state.interrupt(ticket.id());
        RoaStory.save(p, next);
        TIMINGS.remove(p);
        // The older interruption hint refers everyone to Paul, including public passengers.
        if (VoyageEstate.departed(p.serverLevel())) NpcDialogues.travelNotice(p, DRIVER, tr(TICKET + "resume"));
        else notice(p, next.canResumeAtRoa() ? "escort_interrupted" : "interrupted");
    }

    /** End only the old private route. A public coach can carry a former escort passenger. */
    static void closeEscort(ServerPlayer p, RoaProgress state) {
        if (!VoyageEstate.departed(p.serverLevel())) return;
        var ride = state.ride().orElse(null);
        if (ride == null) {
            if (state.awaitingEscort() && TIMINGS.remove(p) != null) {
                var env = RoaStory.world(p.serverLevel());
                if (env != null) p.serverLevel().getChunkSource().removeRegionTicket(BOARDING,
                        new ChunkPos(RoaRoutes.villageSign(env).south(4)), 3, p.getUUID(), false);
            }
            return;
        }
        if (ride.line() != Line.ESCORT) return;
        var coach = RoaCoachEntity.find(p, ride.id());
        var timing = TIMINGS.computeIfAbsent(p, ignored -> new Timing());
        if (coach == null) {
            // Vanilla restores the saved root and its passengers separately. Never create a replacement.
            if (++timing.missingTicks < 120) return;
        } else {
            if (timing.nextUse > p.tickCount) return;
            timing.nextUse = p.tickCount + 10;
            if (!release(p, coach, ride)) return;
        }
        TIMINGS.remove(p);
        // No synthetic arrival, letter, refund or prompt to retry a journey which no longer exists.
        RoaStory.save(p, RoaStory.read(p).interrupt(ride.id()));
    }

    static boolean release(ServerPlayer p, RoaCoachEntity coach, Ride ride) {
        if (ride.line() != Line.ESCORT || !RoaStory.read(p).matches(ride.id(), Line.ESCORT)
                || !coach.matches(p, ride.id()) || coach.companionId() == null) return false;
        var guide = companion(coach, ride);
        if (guide != null && guide.getType() != ModContent.ROA_GHISLAINE.get()) return false;
        for (var rider : coach.getPassengers()) if (rider != p && rider != guide) return false;
        // The vehicle's own recovery exit verifies a loaded dry floor and both standing boxes.
        // During chunk restoration its fallback is the original seat. Wait instead of ejecting there.
        if (p.getVehicle() == coach && coach.getDismountLocationForPassenger(p).equals(p.position())) return false;
        if (!coach.cancel(p, ride.id()) || p.getVehicle() == coach) return false;
        if (guide != null && !guide.isRemoved() && !guide.isPassenger() && guide.accompanying(ride.id()))
            guide.discard();
        return true;
    }

    static void tick(ServerPlayer p, RoaProgress state, RoaEnvironment env) {
        Ride ticket = state.ride().orElseThrow();
        if (ticket.line() == Line.ESCORT && VoyageEstate.departed(p.serverLevel())) {
            closeEscort(p, state);
            return;
        }
        Timing clock = TIMINGS.computeIfAbsent(p, ignored -> new Timing());
        var coach = RoaCoachEntity.find(p, ticket.id());
        if (coach == null || (clock.seated && p.getVehicle() != coach) || !coach.resume(p, ticket.id())) {
            if (++clock.missingTicks >= 120) {
                if (coach != null && !coach.cancel(p, ticket.id())) return;
                // An interrupted ride gives no visit, estate clearance or free story progress.
                interrupted(p, state, ticket);
            }
            return;
        }
        clock.seated = true;
        clock.missingTicks = 0;
        boolean reading = NpcDialogues.reading(p);
        boolean awaitingLetter = ticket.line() == Line.ESCORT && state.stage() == Stage.AWAKE;
        if (awaitingLetter && !reading && ++clock.pausedTicks % 200 == 0)
            NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.read_hint"));
        var travelling = companion(coach, ticket);
        if (travelling != null) {
            if (!reading) clock.readingLetter = false;
            // The player sees the offer from the seat even before opening the dialogue.
            travelling.offerLetter(state.stage() == Stage.AWAKE && !clock.readingLetter);
        }
        var result = coach.drive(p, ticket.id(), !reading && !awaitingLetter);
        if ((result == RoaCoachEntity.Result.ARRIVED || result == RoaCoachEntity.Result.INTERRUPTED)
                && travelling != null && !travelling.isPassenger() && travelling.accompanying(ticket.id())) travelling.discard();
        if (result == RoaCoachEntity.Result.INTERRUPTED && !p.isPassenger()) {
            interrupted(p, state, ticket);
            return;
        }
        boolean village = ticket.line() == Line.TO_BUENA;
        boolean escort = ticket.line() == Line.ESCORT;
        if (result == RoaCoachEntity.Result.SKIPPED && escort)
            NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.nap_arrive"));
        if (result == RoaCoachEntity.Result.RESCUED) {
            var pos = coach.blockPosition();
            NpcDialogues.travelNotice(p, DRIVER, tr(MESSAGE + "carriage.stuck_teleport",
                    escort ? tr(MESSAGE + "carriage.dest.city") : dest(village), pos.getX(), pos.getY(), pos.getZ()));
        }
        if (escort && state.stage() == Stage.LETTER_READ && !coach.isRemoved()) {
            BlockPos c = env.landmarks().at("city_origin");
            double x = coach.getX() - c.getX();
            if (x > 12 && x < 168 && Math.abs(coach.getZ() - c.getZ() - 87) < 26) {
                if (clock.entrance == 0) {
                    clock.entrance++;
                    RoaStory.save(p, state.visit());
                    NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.gate_coach"));
                }
                if (clock.entrance == 1 && x >= 50) {
                    clock.entrance++;
                    NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.market_lanes"));
                }
            }
        }
        if (result == RoaCoachEntity.Result.ARRIVED) {
            RoaStory.save(p, RoaStory.read(p).arrive(ticket.id()));
            TIMINGS.remove(p);
            if (escort) NpcDialogues.travelNotice(p, GUIDE, tr(MESSAGE + "roa_escort.mansion_gate"));
            else NpcDialogues.travelNotice(p, DRIVER, tr(MESSAGE + "carriage.arrived", dest(village)));
        }
    }

    private RoaTravel() {}
}
