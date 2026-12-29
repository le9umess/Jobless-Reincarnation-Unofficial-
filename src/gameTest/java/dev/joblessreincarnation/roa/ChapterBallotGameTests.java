package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.ChapterBallot.Cancellation;
import dev.joblessreincarnation.roa.ChapterBallot.Phase;
import dev.joblessreincarnation.roa.ChapterBallot.Vote;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterBallotGameTests {
    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID PEER = new UUID(0, 2);
    private static final UUID GUEST_A = new UUID(0, 3);
    private static final UUID GUEST_B = new UUID(0, 4);
    private static final UUID GUEST_C = new UUID(0, 5);

    @GameTest(template = "empty")
    public static void chapterPassNeedsTheInitiatorsOwnYes(GameTestHelper h) {
        requiresEveryYes();
        h.succeed();
    }

    static void requiresEveryYes() {
        long start = 2_500_000_000L;
        var b = ChapterBallot.normal(OWNER, List.of(PEER, OWNER, GUEST_A), start);
        equal(b.voters(), List.of(PEER, OWNER, GUEST_A), "Original roster order");
        equal(b.voteTicksLeft(), 1200, "Entire voting window");
        check(b.attendees().isEmpty(), "No attendance is authorized while there are outstanding votes");
        check(b.vote(PEER, Vote.YES, start), "Peer explicitly agrees");
        check(b.vote(GUEST_A, Vote.YES, start + 1), "Second peer agrees even without story readiness");
        check(!b.vote(GUEST_B, Vote.YES, start + 1), "An unrelated UUID has no vote");
        check(!b.vote(PEER, Vote.YES, start + 2), "Repeated yes cannot add authority");
        b.update(start + 1199, List.of(OWNER, GUEST_A, PEER), Set.of(), true);
        equal(b.phase(), Phase.VOTING, "Reordering is harmless and the initiator still must vote");
        equal(b.voteTicksLeft(), 1, "Last eligible vote tick");
        check(b.vote(OWNER, Vote.YES, start + 1199), "Initiator independently casts the final yes");
        equal(b.phase(), Phase.COUNTDOWN, "All yes starts the countdown");
        equal(b.agreedCount(), 3, "Each accepted yes counted once");
        equal(b.attendees(), b.voters(), "Approval alone fixes ordinary attendance rights");
        check(!b.vote(PEER, Vote.CLOSE, start + 1199), "Closed old dialogue cannot withdraw approved consent");

        update(b, start + 1498, List.of(OWNER, PEER, GUEST_A), Set.of(OWNER, PEER, GUEST_A));
        equal(b.countdownTicksLeft(OWNER), 1, "At elapsed 299 there is a full tick left");
        check(b.travellers().isEmpty(), "Cannot gather early");
        update(b, start + 1499, List.of(OWNER, PEER, GUEST_A), Set.of(OWNER, PEER, GUEST_A));
        equal(b.travellers(), List.of(PEER, OWNER, GUEST_A), "The gathering list preserves original order at elapsed 300");
        check(b.markCommitted() && !b.markCommitted(), "The published phase can be recorded exactly once");
        b.disconnected(OWNER, start + 1500);
        b.cancel();
        equal(b.phase(), Phase.COMMITTED, "A published result survives subsequent cancellation or departure");
    }

    @GameTest(template = "empty")
    public static void chapterVoteCancelsAtExpiryOrMembershipChange(GameTestHelper h) {
        cancelsUnapprovedBallots();
        h.succeed();
    }

    static void cancelsUnapprovedBallots() {
        var b = ChapterBallot.normal(OWNER, List.of(OWNER, PEER), 0);
        b.vote(PEER, Vote.YES, 1);
        check(!b.vote(OWNER, Vote.YES, 1200), "A vote exactly at the deadline is too late");
        cancelled(b, Cancellation.TIMED_OUT);

        var declined = ChapterBallot.normal(OWNER, List.of(OWNER, PEER), 0);
        declined.vote(PEER, Vote.NO, 1);
        cancelled(declined, Cancellation.DECLINED);

        var closed = ChapterBallot.normal(OWNER, List.of(OWNER, PEER), 0);
        closed.vote(OWNER, Vote.YES, 1);
        check(!closed.vote(OWNER, Vote.CLOSE, 2), "A stale close on an answered prompt changes nothing");
        closed.vote(PEER, Vote.CLOSE, 3);
        cancelled(closed, Cancellation.CLOSED);

        var joined = ChapterBallot.normal(OWNER, List.of(OWNER, PEER), 0);
        update(joined, 1, List.of(OWNER, PEER, GUEST_A), Set.of());
        cancelled(joined, Cancellation.ROSTER_CHANGED);

        var reconnected = ChapterBallot.normal(OWNER, List.of(OWNER, PEER), 0);
        reconnected.disconnected(PEER, 12);
        reconnected.connected(PEER, 12);
        cancelled(reconnected, Cancellation.ROSTER_CHANGED);
    }

    @GameTest(template = "empty")
    public static void chapterOrdinaryApprovalDoesNotForceNewOrReconnectedPlayers(GameTestHelper h) {
        keepsOrdinaryAttendanceBoundToApprovedConnections();
        h.succeed();
    }

    static void keepsOrdinaryAttendanceBoundToApprovedConnections() {
        var b = ordinary(PEER, GUEST_A, OWNER, GUEST_B);
        b.disconnected(GUEST_A, 50);
        b.connected(GUEST_A, 50);
        b.connected(GUEST_C, 51);
        update(b, 52, List.of(OWNER, GUEST_C, GUEST_A, PEER), Set.of());
        equal(b.phase(), Phase.COUNTDOWN, "Newcomers and absences do not revoke an approved vote");
        equal(b.attendees(), List.of(PEER, OWNER), "Offline and replacement connections are excluded");
        equal(b.lateArrivals(), List.of(GUEST_A, GUEST_C, GUEST_B), "Reconnect, login and absent voter have late rights");
        equal(b.countdownTicksLeft(GUEST_C), 0, "An ordinary late connection does not receive a gathering countdown");
        update(b, 300, List.of(OWNER, GUEST_C, GUEST_A, PEER), Set.of(OWNER, PEER));
        equal(b.travellers(), List.of(PEER, OWNER), "Only the still-present approved connections gather");
        b.disconnected(PEER, 301);
        b.connected(PEER, 301);
        equal(b.travellers(), List.of(OWNER), "The frozen gathering list can lose a departed connection, never gain it back");
    }

    @GameTest(template = "empty")
    public static void chapterNormalGatheringWaitsForRespawnOnlyWithinItsWindow(GameTestHelper h) {
        waitsForSafeOrdinaryGathering();
        h.succeed();
    }

    static void waitsForSafeOrdinaryGathering() {
        var b = ordinary(OWNER, PEER);
        update(b, 300, List.of(OWNER, PEER), Set.of(OWNER));
        equal(b.phase(), Phase.WAITING, "An online player waiting to respawn keeps their place");
        equal(b.safeWaitTicksLeft(), 600, "A full safety wait starts at countdown end");
        update(b, 899, List.of(OWNER, PEER), Set.of(OWNER));
        equal(b.safeWaitTicksLeft(), 1, "Ordinary gathering still waits at the penultimate tick");
        update(b, 900, List.of(PEER, OWNER), Set.of(OWNER, PEER));
        equal(b.travellers(), List.of(OWNER, PEER), "A safe respawn observed at the deadline still joins");

        var unsafe = ordinary(OWNER, PEER);
        update(unsafe, 900, List.of(OWNER, PEER), Set.of(OWNER));
        cancelled(unsafe, Cancellation.UNSAFE);

        var lateSample = ordinary(OWNER, PEER);
        update(lateSample, 901, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        cancelled(lateSample, Cancellation.UNSAFE);
    }

    @GameTest(template = "empty")
    public static void chapterForcedNewcomersGetCompleteNoticeWithoutExtendingTheDeadline(GameTestHelper h) {
        boundsForcedNoticeAt599600And601();
        h.succeed();
    }

    static void boundsForcedNoticeAt599600And601() {
        var b = ChapterBallot.forced(OWNER, List.of(OWNER, PEER), 0);
        equal(b.voters(), List.of(), "Authorized force does not open a ballot");
        equal(b.countdownTicksLeft(PEER), 300, "An existing online participant gets a full notice");
        update(b, 300, List.of(OWNER, PEER), Set.of(OWNER));

        b.connected(GUEST_A, 599);
        equal(b.countdownTicksLeft(GUEST_A), 300, "Joining on tick 599 can finish on tick 899");
        b.connected(GUEST_B, 600);
        equal(b.countdownTicksLeft(GUEST_A), 299, "The first notice keeps its own clock");
        equal(b.countdownTicksLeft(GUEST_B), 300, "Joining on tick 600 can finish exactly on tick 900");
        b.connected(GUEST_C, 601);
        equal(b.countdownTicksLeft(GUEST_C), 0, "Tick 601 cannot promise a full notice by the deadline");
        equal(b.lateArrivals(), List.of(GUEST_C), "The out-of-window newcomer is late immediately");

        var online = List.of(GUEST_C, GUEST_B, GUEST_A, PEER, OWNER);
        var safe = Set.of(OWNER, GUEST_A, GUEST_B, GUEST_C);
        update(b, 898, online, safe);
        equal(b.countdownTicksLeft(GUEST_A), 1, "Cannot pull at elapsed 299");
        update(b, 899, online, safe);
        equal(b.countdownTicksLeft(GUEST_B), 1, "The deadline guest still has a tick left");
        check(b.travellers().isEmpty(), "Wait for the last promised tick");
        update(b, 900, online, safe);
        equal(b.travellers(), List.of(OWNER, GUEST_A, GUEST_B), "Force takes only fully warned safe players in warning order");
        equal(b.lateArrivals(), List.of(GUEST_C, PEER), "An unsafe existing participant becomes late at the hard deadline");
    }

    @GameTest(template = "empty")
    public static void chapterForcedReconnectRestartsNoticeAndReadyListIsClosed(GameTestHelper h) {
        restartsForceNoticeOnAReplacementConnection();
        h.succeed();
    }

    static void restartsForceNoticeOnAReplacementConnection() {
        var b = ChapterBallot.forced(OWNER, List.of(OWNER, PEER), 0);
        update(b, 300, List.of(OWNER, PEER), Set.of(OWNER));
        b.disconnected(PEER, 580);
        b.connected(PEER, 580);
        equal(b.countdownTicksLeft(PEER), 300, "A new connection cannot inherit its earlier warning");
        update(b, 879, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        equal(b.phase(), Phase.WAITING, "Force still waits for an eligible replacement connection");
        update(b, 880, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        equal(b.travellers(), List.of(OWNER, PEER), "Gather once everyone is safe and notified");
        b.connected(GUEST_A, 881);
        equal(b.travellers(), List.of(OWNER, PEER), "A gathering batch already handed off never expands");
        equal(b.lateArrivals(), List.of(GUEST_A), "A login after gathering starts is late even under force");
    }

    @GameTest(template = "empty")
    public static void chapterNeverGathersOrCommitsWithoutItsInitiator(GameTestHelper h) {
        cancelsWhenTheInitiatorCannotLead();
        h.succeed();
    }

    static void cancelsWhenTheInitiatorCannotLead() {
        var unsafe = ChapterBallot.forced(OWNER, List.of(OWNER, PEER), 0);
        update(unsafe, 300, List.of(OWNER, PEER), Set.of(PEER));
        equal(unsafe.phase(), Phase.WAITING, "An unsafe initiator can recover within the safety window");
        update(unsafe, 900, List.of(OWNER, PEER), Set.of(PEER));
        cancelled(unsafe, Cancellation.UNSAFE);

        var lost = ordinary(OWNER, PEER);
        update(lost, 300, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        lost.update(301, List.of(OWNER, PEER), Set.of(OWNER, PEER), false);
        cancelled(lost, Cancellation.INITIATOR_UNAVAILABLE);

        var loggedOut = ChapterBallot.forced(OWNER, List.of(OWNER, PEER), 0);
        update(loggedOut, 300, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        loggedOut.disconnected(OWNER, 301);
        cancelled(loggedOut, Cancellation.INITIATOR_UNAVAILABLE);
    }

    @GameTest(template = "empty")
    public static void chapterBallotRejectsAReversedServerClock(GameTestHelper h) {
        rejectsAReversedClock();
        h.succeed();
    }

    static void rejectsAReversedClock() {
        var b = ChapterBallot.forced(OWNER, List.of(OWNER, PEER), 700);
        update(b, 800, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        update(b, 799, List.of(OWNER, PEER), Set.of(OWNER, PEER));
        cancelled(b, Cancellation.CLOCK_REVERSED);
    }

    private static ChapterBallot ordinary(UUID... ordered) {
        var b = ChapterBallot.normal(OWNER, List.of(ordered), 0);
        for (var voter : ordered) check(b.vote(voter, Vote.YES, 0), "Each fixture voter accepts independently");
        return b;
    }

    private static void update(ChapterBallot b, long tick, List<UUID> online, Set<UUID> ready) {
        b.update(tick, online, ready, true);
    }

    private static void cancelled(ChapterBallot b, Cancellation reason) {
        equal(b.phase(), Phase.CANCELLED, "The entire gathering is cancelled");
        equal(b.cancellation().orElseThrow(), reason, "Cancellation reason");
        check(b.travellers().isEmpty() && !b.markCommitted(), "A failed ballot cannot publish an opening");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object actual, Object expected, String message) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private ChapterBallotGameTests() {}
}
