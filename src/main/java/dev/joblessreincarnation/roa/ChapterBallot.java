package dev.joblessreincarnation.roa;

import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Server-thread ballot and gathering rules. Times are monotone server ticks. */
public final class ChapterBallot {
    public static final int VOTE_TICKS = 1200;
    public static final int COUNTDOWN_TICKS = 300;
    public static final int SAFE_WAIT_TICKS = 600;
    private static final int GATHER_LIMIT = COUNTDOWN_TICKS + SAFE_WAIT_TICKS;

    public enum Mode { NORMAL, FORCED }
    public enum Phase { VOTING, COUNTDOWN, WAITING, READY, COMMITTED, CANCELLED }
    public enum Vote { YES, NO, CLOSE }
    public enum Cancellation { TIMED_OUT, DECLINED, CLOSED, ROSTER_CHANGED, INITIATOR_UNAVAILABLE, UNSAFE, CLOCK_REVERSED, ABORTED }

    private final Mode mode;
    private final UUID initiator;
    private final long startedAt;
    private final LinkedHashSet<UUID> electorate;
    private final Set<UUID> agreed = new HashSet<>();
    // While gathering, each eligible UUID has the tick when its current connection was warned.
    // Once ready, this map contains only the selected travellers.
    private final LinkedHashMap<UUID, Long> attendance = new LinkedHashMap<>();
    private final LinkedHashSet<UUID> late = new LinkedHashSet<>();
    private long now;
    private long approvedAt;
    private Phase phase = Phase.VOTING;
    private Cancellation cancellation;

    private ChapterBallot(Mode mode, UUID initiator, Collection<UUID> online, long tick) {
        this.mode = mode;
        this.initiator = Objects.requireNonNull(initiator);
        var roster = roster(online);
        if (tick < 0 || !roster.contains(initiator)) throw new IllegalArgumentException("Invalid ballot start");
        startedAt = now = tick;
        electorate = mode == Mode.NORMAL ? roster : new LinkedHashSet<>();
        if (mode == Mode.FORCED) beginCountdown(roster);
    }

    public static ChapterBallot normal(UUID initiator, Collection<UUID> online, long tick) {
        return new ChapterBallot(Mode.NORMAL, initiator, online, tick);
    }

    /** The caller has authenticated the authorizer and obtained the second confirmation. */
    public static ChapterBallot forced(UUID initiator, Collection<UUID> online, long tick) {
        return new ChapterBallot(Mode.FORCED, initiator, online, tick);
    }

    private static LinkedHashSet<UUID> roster(Collection<UUID> online) {
        var keys = List.copyOf(online);
        var ordered = new LinkedHashSet<>(keys);
        if (ordered.size() != keys.size()) throw new IllegalArgumentException("Duplicate online player");
        return ordered;
    }

    public Mode mode() { return mode; }
    public UUID initiator() { return initiator; }
    public Phase phase() { return phase; }
    public Optional<Cancellation> cancellation() { return Optional.ofNullable(cancellation); }
    public List<UUID> voters() { return List.copyOf(electorate); }
    public int agreedCount() { return agreed.size(); }
    public List<UUID> attendees() { return List.copyOf(attendance.keySet()); }
    public List<UUID> lateArrivals() { return List.copyOf(late); }

    public List<UUID> travellers() {
        return phase == Phase.READY || phase == Phase.COMMITTED ? attendees() : List.of();
    }

    public int voteTicksLeft() {
        return phase == Phase.VOTING ? (int) (VOTE_TICKS - (now - startedAt)) : 0;
    }

    public int countdownTicksLeft(UUID player) {
        if (phase != Phase.COUNTDOWN && phase != Phase.WAITING) return 0;
        Long warnedAt = attendance.get(player);
        return warnedAt == null ? 0 : (int) Math.max(0, COUNTDOWN_TICKS - (now - warnedAt));
    }

    public int safeWaitTicksLeft() {
        return phase == Phase.WAITING ? (int) (GATHER_LIMIT - (now - approvedAt)) : 0;
    }

    /** Call update with the current roster and initiator eligibility before accepting a dialogue response. */
    public boolean vote(UUID voter, Vote choice, long tick) {
        Objects.requireNonNull(choice);
        if (!advanceClock(tick) || phase != Phase.VOTING || !electorate.contains(voter) || agreed.contains(voter)) return false;
        switch (choice) {
            case NO -> cancel(Cancellation.DECLINED);
            case CLOSE -> cancel(Cancellation.CLOSED);
            case YES -> {
                agreed.add(voter);
                if (agreed.size() == electorate.size()) beginCountdown(electorate);
            }
        }
        return true;
    }

    private void beginCountdown(Collection<UUID> roster) {
        approvedAt = now;
        phase = Phase.COUNTDOWN;
        for (UUID player : roster) attendance.put(player, now);
    }

    /** Feed actual login events on the server thread, including a replacement connection with the same UUID. */
    public void connected(UUID player, long tick) {
        Objects.requireNonNull(player);
        if (!advanceClock(tick)) return;
        if (player.equals(initiator)) cancel(Cancellation.INITIATOR_UNAVAILABLE);
        else if (phase == Phase.VOTING) cancel(Cancellation.ROSTER_CHANGED);
        else {
            attendance.remove(player);
            onNewConnection(player);
        }
    }

    /** A logout event distinguishes a same-tick reconnect from the original connection. */
    public void disconnected(UUID player, long tick) {
        Objects.requireNonNull(player);
        if (!advanceClock(tick)) return;
        if (player.equals(initiator)) cancel(Cancellation.INITIATOR_UNAVAILABLE);
        else if (phase == Phase.VOTING) cancel(Cancellation.ROSTER_CHANGED);
        else removeAttendee(player);
    }

    /**
     * Feed the ordered online humans and the UUIDs safe to move each server tick.
     * Death awaiting respawn is a readiness failure. Losing the initiator's chapter or
     * authority qualification is an eligibility failure, including while the scene plays.
     */
    public void update(long tick, Collection<UUID> online, Set<UUID> ready, boolean initiatorEligible) {
        Objects.requireNonNull(ready);
        if (!advanceClock(tick)) return;
        var present = roster(online);
        if (!initiatorEligible || !present.contains(initiator)) {
            cancel(Cancellation.INITIATOR_UNAVAILABLE);
            return;
        }
        if (phase == Phase.VOTING) {
            if (!electorate.equals(present)) cancel(Cancellation.ROSTER_CHANGED);
            return;
        }

        for (var player : List.copyOf(attendance.keySet())) {
            if (!present.contains(player)) removeAttendee(player);
        }
        for (var player : present) {
            if (!attendance.containsKey(player)) onNewConnection(player);
        }
        if (phase == Phase.READY) return;

        long elapsed = now - approvedAt;
        if (elapsed < COUNTDOWN_TICKS) return;
        phase = Phase.WAITING;
        boolean allReady = attendance.keySet().stream().allMatch(player -> canGather(player, ready));
        if (allReady) {
            phase = Phase.READY;
        } else if (elapsed >= GATHER_LIMIT) {
            if (mode == Mode.NORMAL || !canGather(initiator, ready)) {
                cancel(Cancellation.UNSAFE);
                return;
            }
            Iterator<UUID> remaining = attendance.keySet().iterator();
            while (remaining.hasNext()) {
                UUID player = remaining.next();
                if (!canGather(player, ready)) {
                    remaining.remove();
                    late.add(player);
                }
            }
            phase = Phase.READY;
        }
    }

    private void removeAttendee(UUID player) {
        if (attendance.remove(player) != null && (mode == Mode.NORMAL || phase == Phase.READY)) late.add(player);
    }

    private void onNewConnection(UUID player) {
        if (late.contains(player)) return;
        if (mode == Mode.FORCED && phase != Phase.READY && now - approvedAt <= SAFE_WAIT_TICKS) {
            attendance.put(player, now);
        } else {
            late.add(player);
        }
    }

    private boolean canGather(UUID player, Set<UUID> ready) {
        return ready.contains(player) && now - attendance.get(player) >= COUNTDOWN_TICKS;
    }

    private boolean advanceClock(long tick) {
        if (phase == Phase.CANCELLED || phase == Phase.COMMITTED) return false;
        if (tick < now) {
            cancel(Cancellation.CLOCK_REVERSED);
            return false;
        }
        now = tick;
        if (phase == Phase.VOTING && now - startedAt >= VOTE_TICKS) {
            cancel(Cancellation.TIMED_OUT);
            return false;
        }
        // A skipped deadline has no authoritative readiness sample from within the window.
        if ((phase == Phase.COUNTDOWN || phase == Phase.WAITING) && now - approvedAt > GATHER_LIMIT) {
            cancel(Cancellation.UNSAFE);
            return false;
        }
        return true;
    }

    /** After the final update, the caller records durable OPEN and then marks it here. */
    public boolean markCommitted() {
        if (phase != Phase.READY) return false;
        phase = Phase.COMMITTED;
        return true;
    }

    public void cancel() { cancel(Cancellation.ABORTED); }

    private void cancel(Cancellation reason) {
        if (phase == Phase.CANCELLED || phase == Phase.COMMITTED) return;
        cancellation = reason;
        phase = Phase.CANCELLED;
        attendance.clear();
    }
}
