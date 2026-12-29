package dev.joblessreincarnation.encounter.coyote;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One transient den challenge on the server thread. The caller supplies verified observations. */
public final class DenRound {
    public enum Phase { GATHERING, READY, FIGHTING, WON, FAILED, CANCELLED }

    /** UNAVAILABLE includes disconnect, a disallowed game mode and leaving the dimension. */
    public enum PlayerState { INSIDE, OUTSIDE, DEAD, UNAVAILABLE }
    public enum WolfState { CLEAR, STRANDED }
    public enum Failure { NONE, NO_LIVING_PLAYERS, UNREGISTERED_WOLF, MISSING_WOLF,
        UNREACHABLE, CLOCK_REVERSED, ABORTED }

    public record Actions(List<UUID> warnOutside, List<UUID> exited, boolean warnUnreachable, List<UUID> returnWolves) {
        private static final Actions NONE = new Actions(List.of(), List.of(), false, List.of());

        public Actions {
            warnOutside = List.copyOf(warnOutside);
            exited = List.copyOf(exited);
            returnWolves = List.copyOf(returnWolves);
        }
    }

    public static final int GATHER_RADIUS = 32;
    private static final int SOLO_GATHER_TICKS = 60;
    private static final int GROUP_GATHER_TICKS = 200;
    private static final int OUTSIDE_TICKS = 160;
    private static final int WOLF_RETURN_TICKS = 160;
    private static final int UNREACHABLE_WARNING_TICKS = 160;
    private static final int UNREACHABLE_FAILURE_TICKS = 400;
    private static final long INACTIVE = -1;

    private final UUID initiator;
    private final long openedAt;
    private final long deadline;
    private final Map<UUID, Participant> players = new LinkedHashMap<>();
    private final Map<UUID, Wolf> wolves = new LinkedHashMap<>();

    private Phase phase = Phase.GATHERING;
    private Failure failure = Failure.NONE;
    private long lastTick;
    private int wolfCount;
    private long unreachableSince = INACTIVE;
    private boolean warnedUnreachable;
    private List<UUID> winners = List.of();

    /** Use the distance to the sentry tile, not the distance between players or the arena radius. */
    public static boolean withinGatherRange(double distanceSquared) {
        return distanceSquared >= 0 && distanceSquared <= GATHER_RADIUS * GATHER_RADIUS;
    }

    /** Sample other players once at opening; the initiator is excluded and still needs to confirm. */
    public DenRound(UUID initiator, long now, boolean othersNearby) {
        this.initiator = Objects.requireNonNull(initiator);
        if (now < 0) throw new IllegalArgumentException("Expected a nonnegative game tick");
        openedAt = now;
        lastTick = now - 1;
        deadline = Math.addExact(now, othersNearby ? GROUP_GATHER_TICKS : SOLO_GATHER_TICKS);
    }

    public Phase phase() { return phase; }
    public Failure failure() { return failure; }
    public long deadline() { return deadline; }
    /** After locking this stays the full roster, including fallen and exited members. */
    public List<UUID> participants() { return List.copyOf(players.keySet()); }
    public int wolfCount() { return wolfCount; }
    public List<UUID> wolves() { return List.copyOf(wolves.keySet()); }
    /** Personal credit is frozen only at victory. Consume it once on the transition to WON. */
    public List<UUID> winners() { return winners; }

    public boolean confirm(UUID player, long now, PlayerState state) {
        return phase == Phase.GATHERING && player != null && state == PlayerState.INSIDE
                && now >= openedAt && now >= lastTick && now < deadline
                && players.putIfAbsent(player, new Participant()) == null;
    }

    /** Call immediately on lost eligibility, including a disconnect and reconnect within one tick. */
    public boolean withdraw(UUID player) {
        if (phase == Phase.GATHERING) return players.remove(player) != null;
        var member = players.get(player);
        if ((phase != Phase.READY && phase != Phase.FIGHTING) || member == null || member.exited) return false;
        member.exited = true;
        return true;
    }

    public boolean cancel(UUID requester) {
        if (phase != Phase.GATHERING || !initiator.equals(requester)) return false;
        phase = Phase.CANCELLED;
        return true;
    }

    public boolean abort() {
        if (terminal()) return false;
        if (phase == Phase.GATHERING) phase = Phase.CANCELLED;
        else fail(Failure.ABORTED);
        return true;
    }

    /** Register the complete spawned roster in the tick that locked enrollment. */
    public boolean start(List<UUID> roster) {
        if (phase != Phase.READY) return false;
        if (roster == null || roster.size() != wolfCount
                || roster.stream().anyMatch(id -> id == null || players.containsKey(id))
                || new HashSet<>(roster).size() != wolfCount) {
            fail(Failure.UNREGISTERED_WOLF);
            return false;
        }
        for (UUID wolf : roster) wolves.put(wolf, new Wolf());
        phase = Phase.FIGHTING;
        return true;
    }

    /** A living member stays in the round during the outside grace period. Not an attack permit. */
    public boolean fighting(UUID player, long now) {
        var member = players.get(player);
        return phase == Phase.FIGHTING && now >= lastTick
                && member != null && !member.exited && !member.fallen && !expired(member, now);
    }

    /** For both targeting and outgoing effects, use the player's current verified state. */
    public boolean canFight(UUID player, long now, PlayerState state) {
        return state == PlayerState.INSIDE && fighting(player, now);
    }

    public boolean liveWolf(UUID wolf) {
        var member = wolves.get(wolf);
        return phase == Phase.FIGHTING && member != null && !member.dead;
    }

    public boolean allowsHit(UUID player, UUID wolf, long now, PlayerState state) {
        return liveWolf(wolf) && canFight(player, now, state);
    }

    /** Record positive damage or control that actually applied, before recording a lethal hit's death. */
    public boolean credit(UUID player, UUID wolf, long now, PlayerState state) {
        if (!allowsHit(player, wolf, now, state)) return false;
        players.get(player).contributed = true;
        return true;
    }

    /** Latch death even if the player respawns between world observations. */
    public boolean playerDied(UUID player, long now) {
        if (now < openedAt || now < lastTick) return false;
        if (phase == Phase.GATHERING) return withdraw(player);
        var member = players.get(player);
        if ((phase != Phase.READY && phase != Phase.FIGHTING) || member == null || member.exited || member.fallen) return false;
        if (expired(member, now)) {
            member.exited = true;
            return false;
        }
        member.fallen = true;
        member.outsideSince = INACTIVE;
        return true;
    }

    /** Route confirmed deaths tagged to this challenge only. Environmental deaths count, wild wolves do not. */
    public boolean wolfDied(UUID wolf) {
        if (phase == Phase.READY) {
            fail(Failure.UNREGISTERED_WOLF);
            return false;
        }
        if (phase != Phase.FIGHTING) return false;
        var member = wolves.get(wolf);
        if (member == null) {
            fail(Failure.UNREGISTERED_WOLF);
            return false;
        }
        if (member.dead) return false;
        member.dead = true;
        return true;
    }

    /**
     * Sample once per game tick. The wolf map contains only this encounter's live entities, and
     * an absent living roster member fails the round. Include online fallen members in states.
     * Reachable means a live wolf can reach at least one eligible living fighter inside the arena.
     * Feed death and eligibility events before sampling so the last death gets a fresh eligibility check.
     */
    public Actions tick(long now, Map<UUID, PlayerState> states, Map<UUID, WolfState> observedWolves, boolean reachable) {
        if (terminal()) return Actions.NONE;
        if (now < openedAt || now < lastTick) return fail(Failure.CLOCK_REVERSED);
        if (now == lastTick) return Actions.NONE;
        lastTick = now;

        if (phase == Phase.GATHERING) {
            if (now >= deadline) lock(states);
            return Actions.NONE;
        }
        if (phase == Phase.READY) return fail(Failure.UNREGISTERED_WOLF);
        return fight(now, states, observedWolves, reachable);
    }

    private void lock(Map<UUID, PlayerState> states) {
        players.keySet().removeIf(player -> states.get(player) != PlayerState.INSIDE);
        if (players.isEmpty()) {
            phase = Phase.CANCELLED;
            return;
        }
        wolfCount = Math.min(players.size(), 3) + 3;
        phase = Phase.READY;
    }

    private Actions fight(long now, Map<UUID, PlayerState> states, Map<UUID, WolfState> observedWolves, boolean reachable) {
        var warnOutside = new ArrayList<UUID>();
        var exited = new ArrayList<UUID>();
        boolean living = false;
        boolean inside = false;
        for (var entry : players.entrySet()) {
            UUID player = entry.getKey();
            var member = entry.getValue();
            if (member.exited) continue;
            var state = states.getOrDefault(player, PlayerState.UNAVAILABLE);
            if (state == null || state == PlayerState.UNAVAILABLE || expired(member, now)) {
                member.exited = true;
                exited.add(player);
                continue;
            }
            if (state == PlayerState.DEAD) member.fallen = true;
            if (member.fallen || state == PlayerState.INSIDE) member.outsideSince = INACTIVE;
            if (member.fallen) continue;
            living = true;
            if (state == PlayerState.INSIDE) inside = true;
            else if (member.outsideSince == INACTIVE) {
                member.outsideSince = now;
                warnOutside.add(player);
            }
        }

        if (!living) return fail(Failure.NO_LIVING_PLAYERS);
        if (!wolves.keySet().containsAll(observedWolves.keySet())) return fail(Failure.UNREGISTERED_WOLF);

        var returnWolves = new ArrayList<UUID>();
        boolean wolvesAlive = false;
        for (var entry : wolves.entrySet()) {
            var wolf = entry.getValue();
            if (wolf.dead) continue;
            wolvesAlive = true;
            UUID id = entry.getKey();
            var state = observedWolves.get(id);
            if (state == null) return fail(Failure.MISSING_WOLF);
            if (state == WolfState.CLEAR) wolf.strandedSince = INACTIVE;
            else if (wolf.strandedSince == INACTIVE) wolf.strandedSince = now;
            else if (now - wolf.strandedSince >= WOLF_RETURN_TICKS) {
                // If the move fails, wait another full interval before asking again.
                wolf.strandedSince = now;
                returnWolves.add(id);
            }
        }

        // The entire grace interval has already elapsed even if contact or the last kill arrives now.
        if (unreachableSince != INACTIVE && now - unreachableSince >= UNREACHABLE_FAILURE_TICKS) {
            return fail(Failure.UNREACHABLE);
        }
        if (inside && wolvesAlive && reachable) {
            unreachableSince = INACTIVE;
            warnedUnreachable = false;
        } else if (unreachableSince == INACTIVE) {
            unreachableSince = now;
        }

        if (!wolvesAlive) {
            // A living player knocked out of bounds still belongs to the team during grace.
            // expired() above has already removed anyone absent for a full eight seconds.
            winners = players.entrySet().stream()
                    .filter(e -> !e.getValue().exited && e.getValue().contributed)
                    .map(Map.Entry::getKey).toList();
            phase = Phase.WON;
            return Actions.NONE;
        }

        boolean warnUnreachable = !warnedUnreachable && unreachableSince != INACTIVE
                && now - unreachableSince >= UNREACHABLE_WARNING_TICKS;
        warnedUnreachable |= warnUnreachable;
        if (warnOutside.isEmpty() && exited.isEmpty() && !warnUnreachable && returnWolves.isEmpty()) return Actions.NONE;
        return new Actions(warnOutside, exited, warnUnreachable, returnWolves);
    }

    private boolean terminal() {
        return phase == Phase.WON || phase == Phase.FAILED || phase == Phase.CANCELLED;
    }

    private Actions fail(Failure reason) {
        phase = Phase.FAILED;
        failure = reason;
        return Actions.NONE;
    }

    private static boolean expired(Participant member, long now) {
        return member.outsideSince != INACTIVE && now - member.outsideSince >= OUTSIDE_TICKS;
    }

    private static final class Participant {
        private boolean fallen;
        private boolean exited;
        private boolean contributed;
        private long outsideSince = INACTIVE;
    }

    private static final class Wolf {
        private boolean dead;
        private long strandedSince = INACTIVE;
    }
}
