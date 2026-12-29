package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.coyote.CoyotePack.Kind;
import dev.joblessreincarnation.encounter.coyote.CoyotePack.Order;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyotePackGameTests {
    private static final List<UUID> ROSTER = List.of(
            new UUID(4, 1), new UUID(3, 1), new UUID(2, 1), new UUID(1, 1));
    private static final UUID A = new UUID(9, 2), B = new UUID(9, 3);
    private static final int ALL = 15;

    private static Order expect(GameTestHelper h, Order order, Kind kind, int slot, UUID target) {
        h.assertTrue(order != null && order.kind() == kind && order.slot() == slot
                && java.util.Objects.equals(order.target(), target), "Expected " + kind + "/" + slot + ", got " + order);
        return order;
    }

    private static void quiet(GameTestHelper h, CoyotePack group, long from, long through) {
        for (long t = from; t <= through; t++)
            h.assertTrue(group.tick(t, A, ALL, ALL, 4) == null, "Unexpected order at " + t);
    }

    private static Order launch(GameTestHelper h, CoyotePack group) {
        expect(h, group.tick(0, A, ALL, ALL, 4), Kind.WARN_HIGH, 0, A);
        quiet(h, group, 1, 13);
        return expect(h, group.tick(14, A, ALL, ALL, 4), Kind.HIGH, 0, A);
    }

    @GameTest(template = "empty")
    public static void twoDistinctApproachesWaitForLandingAndNeverIssueTwice(GameTestHelper h) {
        var pack = new CoyotePack(ROSTER, 0);
        var warning = expect(h, pack.tick(100, A, ALL, 10, 0), Kind.WARN_HIGH, 1, A);
        h.assertTrue(pack.firstSlot() == 1 && A.equals(pack.target()) && !pack.finish(warning, false),
                "The warning locks exactly one target and cannot count as a landing");
        quiet(h, pack, 101, 113);
        var high = expect(h, pack.tick(114, A, ALL, ALL, 4), Kind.HIGH, 1, A);
        h.assertTrue(high.token() > warning.token() && !pack.finish(warning, true), "A retired warning cannot cancel flight");
        quiet(h, pack, 114, 128);
        h.assertTrue(pack.finish(high, false) && !pack.finish(high, false), "Accept the real landing once");
        h.assertTrue(pack.tick(128, A, ALL, ALL, 4) == null, "No same-tick follow-up");
        var lowWarning = expect(h, pack.tick(129, A, ALL, ALL, 6), Kind.WARN_LOW, 2, A);
        quiet(h, pack, 130, 142);
        var low = expect(h, pack.tick(143, A, ALL, ALL, 4), Kind.LOW, 2, A);
        h.assertTrue(low.token() > lowWarning.token() && lowWarning.token() > high.token()
                && !pack.finish(high, true) && pack.finish(low, false) && !pack.finish(low, true), "Only the live leg finishes");
        h.assertTrue(pack.firstSlot() == -1 && pack.target() == null, "Low ends the entire round");
        quiet(h, pack, 143, 162);
        expect(h, pack.tick(163, B, ALL, 8, 0), Kind.WARN_HIGH, 3, B);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void interruptedWarningsAndStaggerNeverBecomeDelayedStrikes(GameTestHelper h) {
        var pack = new CoyotePack(ROSTER, 0);
        var warning = expect(h, pack.tick(1, A, ALL, ALL, 0), Kind.WARN_HIGH, 0, A);
        quiet(h, pack, 2, 14);
        h.assertTrue(pack.finish(warning, true) && !pack.finish(warning, true), "An interruption consumes the warning");
        quiet(h, pack, 14, 33);
        expect(h, pack.tick(34, A, ALL, ALL, 0), Kind.WARN_HIGH, 0, A);
        quiet(h, pack, 35, 47);
        expect(h, pack.tick(48, A, ALL, 14, 4), Kind.CANCEL, 0, A);
        h.assertTrue(pack.tick(48, A, ALL, ALL, 4) == null, "No replacement on lost line of sight");
        var second = new CoyotePack(ROSTER, 0);
        h.assertTrue(second.finish(launch(h, second), true), "Stagger ends high without a low bite");
        quiet(h, second, 15, 33);
        var third = new CoyotePack(ROSTER, 0);
        h.assertTrue(third.finish(launch(h, third), false), "Land");
        var low = expect(h, third.tick(15, A, ALL, ALL, 4), Kind.WARN_LOW, 2, A);
        h.assertTrue(!third.finish(low, false) && third.finish(low, true), "Cancel a low warning");
        quiet(h, third, 16, 34);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void lossOfTargetPresenceOrTimeCannotReplayAnExistingOrder(GameTestHelper h) {
        for (int fault = 0; fault < 5; fault++) {
            var pack = new CoyotePack(ROSTER, 0);
            var old = expect(h, pack.tick(0, A, ALL, ALL, 0), Kind.WARN_HIGH, 0, A);
            quiet(h, pack, 1, 13);
            long t = fault == 3 ? 15 : fault == 4 ? 3 : 14;
            UUID target = fault == 0 ? B : fault == 1 ? null : A;
            expect(h, pack.tick(t, target, fault == 2 ? 14 : ALL, ALL, 4), Kind.CANCEL, 0, A);
            h.assertTrue(pack.deadMask() == 0 && pack.leader() == 0 && pack.target() == null
                    && !pack.finish(old, true), "Cancellation neither kills nor retargets: " + fault);
            quiet(h, pack, t, t + 19);
            expect(h, pack.tick(t + 20, B, ALL, ALL, 4), Kind.WARN_HIGH, 0, B);
        }
        var flight = new CoyotePack(ROSTER, 0);
        var attack = launch(h, flight);
        quiet(h, flight, 15, 53);
        expect(h, flight.tick(54, A, ALL, ALL, 4), Kind.CANCEL, 0, A);
        h.assertTrue(!flight.finish(attack, false) && flight.target() == null, "A missing landing cannot release a bite");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyConfirmedDeathsTransferCommandAndAbsentChiefCannotHowl(GameTestHelper h) {
        var roster = new ArrayList<>(ROSTER);
        var pack = new CoyotePack(roster, 0);
        roster.clear();
        h.assertTrue(pack.tick(10, A, 14, 1, ALL) == null && pack.leader() == 0
                && !pack.died(B) && !pack.died(null), "No succession on unload or foreign death");
        expect(h, pack.tick(11, A, ALL, 8, 0), Kind.WARN_HIGH, 3, A);
        h.assertTrue(pack.died(ROSTER.get(1)) && pack.died(ROSTER.get(0)) && !pack.died(ROSTER.get(0))
                && pack.deadMask() == 3 && pack.leader() == 2, "Promote by original rank, skipping the dead");
        expect(h, pack.tick(12, A, 8, ALL, 0), Kind.CANCEL, 3, A);
        h.assertTrue(pack.tick(13, A, 8, ALL, 0) == null && pack.deadMask() == 3, "No absent howl");
        var howl = expect(h, pack.tick(14, A, 12, ALL, 0), Kind.HOWL, 2, null);
        h.assertTrue(!pack.finish(howl, true) && pack.tick(14, A, 12, ALL, 0) == null, "Howl once");
        quiet(h, pack, 15, 53);
        expect(h, pack.tick(54, A, 12, ALL, ALL), Kind.WARN_HIGH, 2, A);
        var restored = new CoyotePack(ROSTER, pack.deadMask());
        h.assertTrue(restored.leader() == 2 && restored.target() == null, "Reopen discards the old round");
        expect(h, restored.tick(1000, A, 12, ALL, ALL), Kind.WARN_HIGH, 2, A);
        h.assertTrue(restored.died(ROSTER.get(2)) && restored.died(ROSTER.get(3)) && restored.leader() == -1
                && restored.deadMask() == ALL, "The roster is exhausted");
        expect(h, restored.tick(1001, A, ALL, ALL, ALL), Kind.CANCEL, 2, A);
        quiet(h, restored, 1002, 1050);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void noSameSideBiteOrStaleFinishAcrossPacks(GameTestHelper h) {
        var pack = new CoyotePack(ROSTER, 0);
        var old = launch(h, pack);
        var resumed = new CoyotePack(ROSTER, pack.deadMask());
        var live = launch(h, resumed);
        h.assertTrue(!resumed.finish(old, false) && resumed.finish(live, false), "A prior incarnation has no authority");
        h.assertTrue(resumed.tick(15, A, ALL, ALL, 1) == null && resumed.target() == null,
                "The first wolf cannot fill both slots");
        var other = new CoyotePack(ROSTER, 0);
        h.assertTrue(other.finish(launch(h, other), false), "First wolf landed");
        expect(h, other.tick(15, A, ALL, ALL, 4), Kind.WARN_LOW, 2, A);
        expect(h, other.tick(16, A, ALL, ALL, 8), Kind.CANCEL, 2, A);
        h.assertTrue(other.target() == null, "Never swap in a different flanker during the warning");
        h.succeed();
    }

    private CoyotePackGameTests() {}
}
