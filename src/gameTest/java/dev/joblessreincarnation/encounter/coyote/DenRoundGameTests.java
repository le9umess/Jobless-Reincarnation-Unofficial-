package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.coyote.DenRound.Failure;
import dev.joblessreincarnation.encounter.coyote.DenRound.Phase;
import dev.joblessreincarnation.encounter.coyote.DenRound.PlayerState;
import dev.joblessreincarnation.encounter.coyote.DenRound.WolfState;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenRoundGameTests {
    private static final long OPEN = 1000;
    private static final UUID A = player(1), B = player(2), C = player(3), D = player(4), E = player(5), F = player(6);
    private static final UUID STRANGER = player(7), FOREIGN_WOLF = new UUID(2, 7);
    private static final List<UUID> WOLVES = List.of(new UUID(2, 1), new UUID(2, 2), new UUID(2, 3),
            new UUID(2, 4), new UUID(2, 5), new UUID(2, 6));

    @GameTest(template = "empty")
    public static void denGatheringLocksOnlyExplicitConfirmation(GameTestHelper h) {
        checkGathering();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denRequiresCompleteFixedWolfRoster(GameTestHelper h) {
        checkRoster();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denExitGraceAndCurrentAttackEligibility(GameTestHelper h) {
        checkOutside();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denRewardsUseFreshEligibilityAfterConfirmedDeaths(GameTestHelper h) {
        checkSettlement();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denFallenParticipantsKeepCreditWithinGrace(GameTestHelper h) {
        checkDeathBoundary();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denAbortsWithoutLivingPartyOrRegisteredWolves(GameTestHelper h) {
        checkFailures();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denUnreachableWarningAndFailureAreContinuous(GameTestHelper h) {
        checkContact();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denEachStrandedWolfReturnsOnItsOwnTimer(GameTestHelper h) {
        checkWolfReturn();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denAbortAndClockResetCannotSettleOldRound(GameTestHelper h) {
        checkInterruption();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denGatherRangeCountsBystandersWithoutEnrollingThem(GameTestHelper h) {
        checkRange();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denFallenOrIneligibleMembersCannotFightOrRejoin(GameTestHelper h) {
        checkRevocation();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denSettlementRechecksTheLastTickWithoutExtendingTimeouts(GameTestHelper h) {
        checkLastTick();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void denMusicTracksTheLiveRoundInsteadOfTheScoringRoster(GameTestHelper h) {
        var round = new DenRound(A, OPEN, true);
        for (var id : List.of(A,B,C,D,E,F))
            require(round.confirm(id, OPEN, PlayerState.INSIDE), "Confirm the participant");
        long start = round.deadline();
        require(!round.fighting(A, OPEN) && !round.fighting(A, start), "No combat during gathering");
        round.tick(start, inside(A,B,C,D,E), Map.of(), false);
        require(round.phase() == Phase.READY && !round.fighting(A, start), "Locked is not started");
        require(round.start(WOLVES) && round.fighting(A, start) && round.fighting(B, start)
                && !round.fighting(A, start - 1) && !round.fighting(F, start)
                && !round.fighting(STRANGER, start), "Only a registered, current fighter");
        require(round.credit(B, WOLVES.getFirst(), start, PlayerState.INSIDE)
                && round.playerDied(B, start) && round.withdraw(C), "Death and explicit withdrawal");
        require(round.participants().containsAll(List.of(B,C)) && !round.fighting(B, start)
                && !round.fighting(C, start), "Neither frozen roster entry can keep the music");
        long outside = start + 1;
        round.tick(outside, Map.of(A, PlayerState.OUTSIDE, B, PlayerState.INSIDE,
                D, PlayerState.INSIDE, E, PlayerState.UNAVAILABLE), visible(round), true);
        require(!round.fighting(B, outside) && !round.fighting(E, outside)
                && round.fighting(A, outside + 159) && !round.canFight(A, outside + 159, PlayerState.OUTSIDE)
                && !round.fighting(A, outside + 160), "Grace preserves music only, not attack eligibility");
        round.tick(outside + 160, inside(A,B,C,D,E), visible(round), true);
        require(!round.fighting(A, outside + 160) && round.fighting(D, outside + 160),
                "A late return cannot resume the cue");
        killAll(round);
        round.tick(outside + 161, inside(A,B,C,D,E), Map.of(), false);
        require(round.phase() == Phase.WON && round.winners().equals(List.of(B))
                && !round.fighting(D, outside + 161), "Victory silences survivors without changing fallen credit");
        var abort = fighting(A);
        require(abort.abort() && !abort.fighting(A, abort.deadline()), "Aborted combat must clear");
        var partial = ready(A);
        require(!partial.start(WOLVES.subList(0, 3)) && !partial.fighting(A, partial.deadline()),
                "No cue for partial registration");
        h.succeed();
    }

    static void checkRange() {
        require(DenRound.withinGatherRange(0) && DenRound.withinGatherRange(32 * 32)
                && !DenRound.withinGatherRange(Math.nextUp(32.0 * 32))
                && !DenRound.withinGatherRange(Double.POSITIVE_INFINITY)
                && !DenRound.withinGatherRange(Double.NaN) && !DenRound.withinGatherRange(-1),
                "Other players count through 32 blocks from the post, using squared distance");
        var group = new DenRound(A, OPEN, DenRound.withinGatherRange(32 * 32));
        require(group.deadline() == OPEN + 200 && group.confirm(A, OPEN, PlayerState.INSIDE),
                "Other players at exactly 32 blocks give the ten-second window");
        group.tick(OPEN + 60, inside(A), Map.of(), false);
        require(group.phase() == Phase.GATHERING, "Others leaving do not shorten an advertised deadline");
        group.tick(OPEN + 200, inside(A, B), Map.of(), false);
        require(group.participants().equals(List.of(A)) && group.wolfCount() == 4,
                "A nearby observer is neither enrolled nor counted in the wolf budget");

        var alone = new DenRound(A, OPEN, DenRound.withinGatherRange(Math.nextUp(32.0 * 32)));
        require(alone.deadline() == OPEN + 60 && alone.confirm(A, OPEN, PlayerState.INSIDE)
                && alone.confirm(B, OPEN + 59, PlayerState.INSIDE), "Just beyond the post radius, use the three-second window");
        alone.tick(OPEN + 60, inside(A, B), Map.of(), false);
        require(alone.participants().equals(List.of(A, B)) && alone.wolfCount() == 5,
                "A late but timely confirmation changes the roster, not the announced cutoff");
    }

    static void checkGathering() {
        var vacant = new DenRound(A, OPEN, false);
        require(vacant.deadline() == OPEN + 60 && vacant.participants().isEmpty(), "Opening alone is not consent");
        require(!vacant.confirm(A, OPEN, PlayerState.OUTSIDE)
                && !vacant.confirm(A, OPEN, PlayerState.DEAD)
                && !vacant.confirm(A, OPEN, PlayerState.UNAVAILABLE), "Confirmation requires a live eligible player inside");
        vacant.tick(OPEN + 60, inside(A, B), Map.of(), false);
        require(vacant.phase() == Phase.CANCELLED && vacant.wolfCount() == 0 && vacant.winners().isEmpty(),
                "Nearby unconfirmed players do not start a fight");

        var solo = new DenRound(A, OPEN, false);
        require(solo.confirm(A, OPEN, PlayerState.INSIDE) && !solo.confirm(A, OPEN, PlayerState.INSIDE),
                "Only one confirmation per UUID");
        solo.tick(OPEN + 59, inside(A, B), Map.of(), false);
        require(solo.phase() == Phase.GATHERING && !solo.start(WOLVES.subList(0, 4)), "Solo cutoff is 60 ticks");
        require(!solo.confirm(B, OPEN + 60, PlayerState.INSIDE), "A confirmation at deadline cannot race the lock");
        solo.tick(OPEN + 60, inside(A, B), Map.of(), false);
        require(solo.phase() == Phase.READY && solo.participants().equals(List.of(A)) && solo.wolfCount() == 4,
                "Solo locks four wolves and one confirmed UUID");

        var duo = new DenRound(A, OPEN, true);
        require(duo.confirm(B, OPEN, PlayerState.INSIDE) && duo.confirm(A, OPEN, PlayerState.INSIDE)
                && duo.confirm(C, OPEN, PlayerState.INSIDE) && duo.withdraw(C), "A gathering member can withdraw their consent");
        require(!duo.cancel(B) && duo.deadline() == OPEN + 200, "Nearby players offer the full ten-second gathering");
        duo.tick(OPEN + 199, inside(A, B, D), Map.of(), false);
        require(duo.phase() == Phase.GATHERING, "Group stays open on tick 199");
        duo.tick(OPEN + 200, inside(A, B, D), Map.of(), false);
        require(duo.participants().equals(List.of(B, A)) && duo.wolfCount() == 5 && !duo.cancel(A),
                "Lock preserves confirmation order and disallows post-lock cancellation");

        var group = ready(A, B, C, D);
        require(group.wolfCount() == 6 && group.participants().equals(List.of(A, B, C, D)),
                "Three or more fighters lock exactly six wolves");
        var remaining = new DenRound(A, OPEN, true);
        require(remaining.confirm(A, OPEN, PlayerState.INSIDE) && remaining.confirm(B, OPEN, PlayerState.INSIDE),
                "Confirm two fighters");
        remaining.tick(remaining.deadline(), inside(B), Map.of(), false);
        require(remaining.participants().equals(List.of(B)) && remaining.wolfCount() == 4,
                "A disappeared invitee cannot scale the roster for the others");

        var cancelled = new DenRound(A, OPEN, true);
        require(cancelled.cancel(A) && !cancelled.cancel(A) && cancelled.phase() == Phase.CANCELLED
                && cancelled.failure() == Failure.NONE && !cancelled.confirm(B, OPEN, PlayerState.INSIDE),
                "Organizer cancellation during gathering is terminal and has no fight outcome");
    }

    static void checkRoster() {
        var shortWave = ready(A, B);
        require(!shortWave.start(WOLVES.subList(0, 4)) && shortWave.failure() == Failure.UNREGISTERED_WOLF
                && shortWave.wolves().isEmpty(), "A short wave fails before registering anything");
        var duplicate = ready(A);
        require(!duplicate.start(List.of(WOLVES.get(0), WOLVES.get(0), WOLVES.get(1), WOLVES.get(2)))
                && duplicate.failure() == Failure.UNREGISTERED_WOLF, "Duplicates cannot fill a slot");

        var absent = ready(A);
        absent.tick(absent.deadline() + 1, inside(A), Map.of(), true);
        require(absent.phase() == Phase.FAILED && absent.failure() == Failure.UNREGISTERED_WOLF,
                "The locked roster must be registered on the opening tick");
        var fight = fighting(A, B);
        require(fight.phase() == Phase.FIGHTING && fight.wolves().equals(WOLVES.subList(0, 5))
                && !fight.confirm(C, fight.deadline() + 1, PlayerState.INSIDE)
                && !fight.start(WOLVES.subList(1, 6)), "Fighting has no replacement wolves or late entries");
    }

    static void checkOutside() {
        var fight = fighting(A, B, C);
        long first = fight.deadline() + 1;
        UUID wolf = WOLVES.getFirst();
        var edge = Map.of(A, PlayerState.OUTSIDE, B, PlayerState.INSIDE, C, PlayerState.UNAVAILABLE);
        require(!fight.allowsHit(STRANGER, wolf, first, PlayerState.INSIDE)
                && !fight.allowsHit(A, wolf, first, PlayerState.OUTSIDE)
                && !fight.allowsHit(B, FOREIGN_WOLF, first, PlayerState.INSIDE)
                && !fight.allowsHit(B, wolf, first, PlayerState.UNAVAILABLE)
                && fight.allowsHit(B, wolf, first, PlayerState.INSIDE), "Use current presence and both frozen rosters");
        var initial = fight.tick(first, edge, visible(fight), true);
        require(initial.warnOutside().equals(List.of(A)) && initial.exited().equals(List.of(C)),
                "Warn once for crossing and drop an unavailable UUID immediately");
        require(fight.tick(first + 158, edge, visible(fight), true).warnOutside().isEmpty(),
                "Do not spam a continuous excursion");
        require(fight.canFight(A, first + 159, PlayerState.INSIDE),
                "A return one tick before expiry restores combat eligibility");
        fight.tick(first + 159, inside(A, B, C), visible(fight), true);
        long again = first + 160;
        require(fight.tick(again, edge, visible(fight), true).warnOutside().equals(List.of(A)),
                "A genuine return resets the departure interval");
        require(fight.canFight(A, again + 159, PlayerState.INSIDE)
                && !fight.canFight(A, again + 160, PlayerState.INSIDE), "Exactly 160 ticks is past the grace");
        require(fight.tick(again + 160, inside(A, B, C), visible(fight), true).exited().equals(List.of(A))
                && !fight.credit(A, wolf, again + 160, PlayerState.INSIDE)
                && !fight.canFight(C, again + 160, PlayerState.INSIDE), "Expired and unavailable members cannot return to this fight");
    }

    static void checkRevocation() {
        var fight = fighting(A, B, C, D);
        long now = fight.deadline() + 1;
        UUID wolf = WOLVES.getFirst();
        require(fight.credit(A, wolf, now, PlayerState.INSIDE) && fight.credit(B, wolf, now, PlayerState.INSIDE)
                && fight.credit(C, wolf, now, PlayerState.INSIDE), "Three verified contributors");
        fight.tick(now, Map.of(A, PlayerState.DEAD, B, PlayerState.DEAD, C, PlayerState.INSIDE, D, PlayerState.INSIDE),
                visible(fight), true);
        require(!fight.canFight(A, now + 1, PlayerState.INSIDE)
                && !fight.credit(B, wolf, now + 1, PlayerState.INSIDE), "Snapshot death also permanently closes combat");
        require(fight.withdraw(A) && !fight.withdraw(A), "Disconnect after death removes credit once");
        fight.tick(now + 1, Map.of(A, PlayerState.INSIDE, B, PlayerState.INSIDE, C, PlayerState.UNAVAILABLE,
                D, PlayerState.INSIDE), visible(fight), true);
        require(!fight.allowsHit(C, wolf, now + 2, PlayerState.INSIDE), "A lost mode or dimension cannot be reclaimed");
        killAll(fight);
        fight.tick(now + 2, inside(A, B, C, D), Map.of(), false);
        require(fight.phase() == Phase.WON && fight.winners().equals(List.of(B)),
                "Only the continuously online fallen contributor is entitled");
    }

    static void checkSettlement() {
        var fight = fighting(A, B, C, D, E, F);
        long first = fight.deadline() + 1;
        fight.tick(first, inside(A, B, C, D, E, F), visible(fight), true);
        for (UUID id : List.of(A, B, C, D, E)) {
            require(fight.credit(id, WOLVES.getFirst(), first, PlayerState.INSIDE), "Accept an applied hit or control");
        }
        require(!fight.credit(STRANGER, WOLVES.getFirst(), first, PlayerState.INSIDE), "An onlooker cannot earn credit");
        require(fight.playerDied(A, first + 1) && fight.withdraw(D), "Latch a death and a connection loss");
        require(!fight.credit(A, WOLVES.getFirst(), first + 1, PlayerState.INSIDE)
                && !fight.canFight(D, first + 1, PlayerState.INSIDE), "Respawn or fast rejoin does not restore combat");
        fight.tick(first + 1, Map.of(A, PlayerState.DEAD, B, PlayerState.INSIDE, C, PlayerState.INSIDE,
                D, PlayerState.INSIDE, E, PlayerState.OUTSIDE, F, PlayerState.INSIDE), visible(fight), true);

        require(fight.wolfDied(WOLVES.getFirst()) && !fight.wolfDied(WOLVES.getFirst()), "A true death counts once regardless of damage source");
        require(!fight.credit(B, WOLVES.getFirst(), first + 1, PlayerState.INSIDE), "A dead wolf cannot grant control credit");
        for (UUID wolf : fight.wolves().subList(1, fight.wolfCount())) require(fight.wolfDied(wolf), "Record a confirmed environmental death");
        require(fight.phase() == Phase.FIGHTING && fight.winners().isEmpty(), "Last death defers settlement until a fresh snapshot");
        fight.tick(first + 2, Map.of(A, PlayerState.OUTSIDE, B, PlayerState.INSIDE,
                D, PlayerState.INSIDE, E, PlayerState.OUTSIDE, F, PlayerState.INSIDE), Map.of(), false);
        require(fight.phase() == Phase.WON && fight.winners().equals(List.of(A, B, E)),
                "Online fallen and valid grace qualify; no credit, disconnect, or withdrawal cannot qualify");
        fight.tick(first + 3, inside(C, D, F), Map.of(), true);
        require(fight.winners().equals(List.of(A, B, E)) && !fight.abort(), "Settlement is final");
    }

    static void checkDeathBoundary() {
        var fight = fighting(A, B, C);
        long outside = fight.deadline() + 1;
        require(fight.credit(A, WOLVES.getFirst(), outside, PlayerState.INSIDE)
                && fight.credit(C, WOLVES.getFirst(), outside, PlayerState.INSIDE), "Both players contributed while eligible");
        fight.tick(outside, Map.of(A, PlayerState.OUTSIDE, B, PlayerState.INSIDE, C, PlayerState.OUTSIDE), visible(fight), true);
        require(fight.playerDied(A, outside + 159) && !fight.playerDied(C, outside + 160),
                "Death inside grace retires combat; death at expiry cannot rescue credit");
        killAll(fight);
        fight.tick(outside + 160, Map.of(A, PlayerState.OUTSIDE, B, PlayerState.INSIDE, C, PlayerState.DEAD), Map.of(), false);
        require(fight.phase() == Phase.WON && fight.winners().equals(List.of(A)),
                "Fallen player may respawn far away, while an expired and a noncontributor receive nothing");
    }

    static void checkFailures() {
        var empty = fighting(A);
        long now = empty.deadline() + 1;
        killAll(empty);
        empty.tick(now, Map.of(A, PlayerState.DEAD), Map.of(), false);
        require(empty.failure() == Failure.NO_LIVING_PLAYERS && empty.winners().isEmpty(),
                "Same-tick wipe takes precedence over all wolf deaths");

        var outside = fighting(A);
        require(outside.credit(A,WOLVES.getFirst(),now,PlayerState.INSIDE),"Contributor inside before knockback");
        outside.tick(now, Map.of(A, PlayerState.OUTSIDE), visible(outside),false);
        killAll(outside);
        outside.tick(now+159, Map.of(A, PlayerState.OUTSIDE), Map.of(), false);
        require(outside.phase()==Phase.WON && outside.winners().equals(List.of(A)),
                "A burning wolf died while the sole fighter still had one tick to return");

        var tooLate = fighting(A);
        tooLate.tick(now,Map.of(A,PlayerState.OUTSIDE),visible(tooLate),false);
        killAll(tooLate);
        tooLate.tick(now+160,Map.of(A,PlayerState.OUTSIDE),Map.of(),false);
        require(tooLate.failure()==Failure.NO_LIVING_PLAYERS && tooLate.winners().isEmpty(),
                "Full grace interval elapsed before the last wolf died");

        var lost = fighting(A, B);
        lost.tick(lost.deadline() + 1, Map.of(), visible(lost), false);
        require(lost.failure() == Failure.NO_LIVING_PLAYERS && !lost.wolfDied(WOLVES.getFirst()) && lost.winners().isEmpty(),
                "An entirely offline party cannot be revived by later callbacks");

        var missing = fighting(A);
        var incomplete = visible(missing);
        incomplete.remove(WOLVES.getFirst());
        missing.tick(now, inside(A), incomplete, true);
        require(missing.failure() == Failure.MISSING_WOLF, "Vanishing is a failure, never a death");

        var unknown = fighting(A);
        var foreign = visible(unknown);
        foreign.put(FOREIGN_WOLF, WolfState.CLEAR);
        unknown.tick(now, inside(A), foreign, true);
        require(unknown.failure() == Failure.UNREGISTERED_WOLF, "An unexpected wolf tagged to this round invalidates the roster");
        var unknownDeath = fighting(A);
        require(!unknownDeath.wolfDied(FOREIGN_WOLF) && unknownDeath.failure() == Failure.UNREGISTERED_WOLF,
                "A death reported for a tagged but unregistered wolf has no credit or victory");

        var naturalOnly = fighting(A);
        killAll(naturalOnly);
        naturalOnly.tick(now, inside(A), Map.of(), false);
        require(naturalOnly.phase() == Phase.WON && naturalOnly.winners().isEmpty(),
                "Environmental kills resolve the encounter without creating individual combat credit");
    }

    static void checkContact() {
        var fight = fighting(A);
        long first = fight.deadline() + 1;
        var players = inside(A);
        var wolves = visible(fight);
        require(!fight.tick(first, players, wolves, false).warnUnreachable()
                && !fight.tick(first + 159, players, wolves, false).warnUnreachable(), "Do not warn before 160 ticks");
        require(fight.tick(first + 160, players, wolves, false).warnUnreachable()
                && !fight.tick(first + 160, players, wolves, false).warnUnreachable()
                && !fight.tick(first + 161, players, wolves, false).warnUnreachable(), "One warning per uninterrupted interval");
        fight.tick(first + 200, players, wolves, true);
        long again = first + 201;
        fight.tick(again, players, wolves, false);
        require(fight.tick(again + 160, players, wolves, false).warnUnreachable(), "Real contact resets the warning");
        fight.tick(again + 399, players, wolves, false);
        require(fight.phase() == Phase.FIGHTING, "Keep the full 400-tick contact window");
        fight.tick(again + 400, players, wolves, false);
        require(fight.failure() == Failure.UNREACHABLE && fight.winners().isEmpty(), "No contact for 400 ticks ends the fight");
    }

    static void checkLastTick() {
        var early = fighting(A);
        long first = early.deadline() + 1;
        early.tick(first, inside(A), visible(early), false);
        killAll(early);
        early.tick(first + 399, inside(A), Map.of(), false);
        require(early.phase() == Phase.WON, "A confirmed final death before the deadline resolves the fight");

        var late = fighting(A);
        late.tick(first, inside(A), visible(late), false);
        require(late.credit(A, WOLVES.getFirst(), first + 1, PlayerState.INSIDE), "Prepare a credited fighter");
        killAll(late);
        late.tick(first + 400, inside(A), Map.of(), false);
        require(late.failure() == Failure.UNREACHABLE && late.winners().isEmpty(),
                "A last death at the guard deadline cannot beat disengagement");

        var returned = fighting(A);
        returned.tick(first, inside(A), visible(returned), false);
        returned.tick(first + 400, inside(A), visible(returned), true);
        require(returned.failure() == Failure.UNREACHABLE, "An established 400-tick interval cannot be erased on its deadline");
    }

    static void checkWolfReturn() {
        var fight = fighting(A);
        var players = inside(A);
        long first = fight.deadline() + 1;
        var wolves = visible(fight);
        UUID one = WOLVES.get(0), two = WOLVES.get(1);
        wolves.put(one, WolfState.STRANDED);
        fight.tick(first, players, wolves, true);
        wolves.put(two, WolfState.STRANDED);
        fight.tick(first + 20, players, wolves, true);
        require(fight.tick(first + 159, players, wolves, true).returnWolves().isEmpty(), "Do not pull a wolf back early");
        require(fight.tick(first + 160, players, wolves, true).returnWolves().equals(List.of(one))
                && fight.tick(first + 160, players, wolves, true).returnWolves().isEmpty(), "Return one wolf once at its deadline");
        require(fight.tick(first + 180, players, wolves, true).returnWolves().equals(List.of(two)), "Wolf timers are independent");
        wolves.put(two, WolfState.CLEAR);
        fight.tick(first + 181, players, wolves, true);
        wolves.put(two, WolfState.STRANDED);
        fight.tick(first + 183, players, wolves, true);
        require(fight.tick(first + 320, players, wolves, true).returnWolves().equals(List.of(one)),
                "A still stranded wolf retries after a full interval and a recovered wolf resets");
        require(fight.tick(first + 343, players, wolves, true).returnWolves().equals(List.of(two)),
                "The recovered wolf gets its own full new interval");
        require(fight.wolves().equals(WOLVES.subList(0, 4)) && fight.phase() == Phase.FIGHTING,
                "Return orders keep the existing roster and do not count as death");
    }

    static void checkInterruption() {
        var fight = fighting(A);
        long now = fight.deadline() + 1;
        require(fight.credit(A, WOLVES.getFirst(), now, PlayerState.INSIDE), "Prepare a credited fighter");
        killAll(fight);
        require(fight.abort() && fight.phase() == Phase.FAILED && fight.failure() == Failure.ABORTED, "Shutdown aborts even during settlement");
        fight.tick(now, inside(A), Map.of(), true);
        require(fight.winners().isEmpty(), "A later tick or replay cannot settle an aborted round");
        var reset = fighting(A);
        reset.tick(now, inside(A), visible(reset), true);
        reset.tick(now - 1, inside(A), visible(reset), true);
        require(reset.failure() == Failure.CLOCK_REVERSED && reset.winners().isEmpty(), "A rewound game clock cannot pick up an old fight");
    }

    private static DenRound ready(UUID... players) {
        var round = new DenRound(A, OPEN, players.length > 1);
        for (UUID player : players) require(round.confirm(player, OPEN, PlayerState.INSIDE), "Confirm eligible player");
        round.tick(round.deadline(), inside(players), Map.of(), false);
        require(round.phase() == Phase.READY, "Lock the gathering");
        return round;
    }

    private static DenRound fighting(UUID... players) {
        var round = ready(players);
        require(round.start(WOLVES.subList(0, round.wolfCount())), "Register the full wolf roster");
        return round;
    }

    private static Map<UUID, PlayerState> inside(UUID... players) {
        var state = new LinkedHashMap<UUID, PlayerState>();
        for (UUID player : players) state.put(player, PlayerState.INSIDE);
        return state;
    }

    private static Map<UUID, WolfState> visible(DenRound round) {
        var state = new LinkedHashMap<UUID, WolfState>();
        for (UUID wolf : round.wolves()) if (round.liveWolf(wolf)) state.put(wolf, WolfState.CLEAR);
        return state;
    }

    private static void killAll(DenRound round) {
        for (UUID wolf : round.wolves()) require(round.wolfDied(wolf), "Record a confirmed roster death");
    }

    private static UUID player(long number) { return new UUID(1, number); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
