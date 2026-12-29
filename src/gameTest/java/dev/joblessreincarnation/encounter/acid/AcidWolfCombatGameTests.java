package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Contact;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Effects;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Phase;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Point;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Shot;
import dev.joblessreincarnation.encounter.acid.AcidWolfCombat.Target;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure server decisions. Physical contacts and hot-surface checks are supplied by the entity. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AcidWolfCombatGameTests {
    private static final UUID A = new UUID(7, 1), B = new UUID(7, 2);
    private static final Point FIRST = new Point(-8, 71, 0), LAST = new Point(-6, 71, 2);
    private static final Target NEAR = new Target(A, 2, true, true, null);
    private static final Target FAR = new Target(A, 64, true, false, FIRST);
    private static final Predicate<Point> HOT = p -> true;

    private static void quiet(GameTestHelper h, Effects e) {
        h.assertTrue(e.bite() == null && e.spit() == null && e.pulses().isEmpty(), "Unexpected combat effect");
    }

    private static Shot fire(GameTestHelper h, AcidWolfCombat wolf) {
        for (int t = 0; t < 24; t++) quiet(h, wolf.tick(t, FAR, HOT));
        var shot = wolf.tick(24, FAR, HOT).spit();
        h.assertTrue(shot != null && shot.fired() == 24, "Expected a genuine release");
        return shot;
    }

    @GameTest(template = "empty")
    public static void biteRechecksTheOriginalContactAndRestsFortyTicks(GameTestHelper h) {
        h.assertTrue(AcidWolfCombat.HEALTH == 36 && AcidWolfCombat.BITE_DAMAGE == 6, "Approved base attributes");
        var wolf = new AcidWolfCombat();
        for (int t = 0; t < 12; t++) {
            quiet(h, wolf.tick(t, NEAR, HOT));
            h.assertTrue(wolf.phase() == Phase.BITE && wolf.since() == 0 && A.equals(wolf.target()), "Bite warning");
        }
        h.assertTrue(A.equals(wolf.tick(12, NEAR, HOT).bite()), "Contact once after twelve ticks");
        for (int t = 12; t < 52; t++) {
            quiet(h, wolf.tick(t, NEAR, HOT));
            h.assertTrue(wolf.phase() == Phase.REST && wolf.target() == null, "No chaining");
        }
        for (int t = 52; t < 64; t++) quiet(h, wolf.tick(t, NEAR, HOT));
        h.assertTrue(wolf.since() == 52 && wolf.phase() == Phase.BITE, "Second windup after rest");
        quiet(h, wolf.tick(64, new Target(A, 2, true, false, null), HOT));
        h.assertTrue(wolf.phase() == Phase.REST, "Side-step on contact tick escapes");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void pawTracksButOnlyTheLastThroatTickLocksGround(GameTestHelper h) {
        var wolf = new AcidWolfCombat();
        Predicate<Point> noEarlyRead = p -> { throw new AssertionError("Ground queried before release"); };
        for (int t = 0; t < 24; t++) {
            quiet(h, wolf.tick(t, FAR, noEarlyRead));
            h.assertTrue(wolf.phase() == (t < 12 ? Phase.PAW : Phase.THROAT)
                    && wolf.since() == (t < 12 ? 0 : 12), "Two complete warning phases");
            if (t < 12) h.assertTrue(!wolf.hurt(t), "A hit while pawing cannot interrupt the spit");
        }
        var shot = wolf.tick(24, new Target(A, 40, true, false, LAST), LAST::equals).spit();
        h.assertTrue(shot != null && shot.landing().equals(LAST) && !wolf.hurt(24), "Final aim only");
        quiet(h, wolf.tick(24, FAR, HOT));
        quiet(h, wolf.tick(25, FAR, HOT));
        h.assertTrue(wolf.impact(25, new Shot(LAST, 24), true, Contact.ELIGIBLE) == 0, "No copied ticket");
        h.assertTrue(wolf.impact(25, shot, true, Contact.OTHER) == 0 && wolf.pools().size() == 1
                && wolf.pools().getFirst().centre().equals(LAST), "Move after release evades direct hit");
        h.assertTrue(wolf.impact(25, shot, true, Contact.ELIGIBLE) == 0 && wolf.pools().size() == 1, "One impact");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void damageBreaksEveryThroatTickAndNoOneInheritsAWarning(GameTestHelper h) {
        for (int hit = 12; hit < 24; hit++) {
            var wolf = new AcidWolfCombat();
            for (int t = 0; t <= hit; t++) quiet(h, wolf.tick(t, FAR, HOT));
            h.assertTrue(wolf.hurt(hit) && !wolf.hurt(hit), "One interruption");
            for (int t = hit + 1; t < hit + 40; t++) quiet(h, wolf.tick(t, FAR, HOT));
            h.assertTrue(wolf.phase() == Phase.REST && wolf.pools().isEmpty(), "Interrupted without residue");
            quiet(h, wolf.tick(hit + 40, FAR, HOT));
            h.assertTrue(wolf.phase() == Phase.PAW, "Can retry with full warning");
        }
        var lastMoment = new AcidWolfCombat();
        for (int t = 0; t < 24; t++) quiet(h, lastMoment.tick(t, FAR, HOT));
        h.assertTrue(lastMoment.hurt(24), "Damage before the release turn still sees an inflated throat");
        quiet(h, lastMoment.tick(24, FAR, HOT));
        for (var loss : new Target[]{null, new Target(B, 64, true, false, FIRST),
                new Target(A, 64, false, false, FIRST), new Target(A, 145, true, false, FIRST), NEAR,
                new Target(A, 64, true, false, null), new Target(A, 64, true, false, new Point(0, Double.NaN, 0))}) {
            var wolf = new AcidWolfCombat();
            for (int t = 0; t < 24; t++) quiet(h, wolf.tick(t, FAR, HOT));
            quiet(h, wolf.tick(24, loss, HOT));
            h.assertTrue(wolf.phase() == Phase.REST && wolf.target() == null, "No stale or transferred shot");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coldOrSkippedTicksCannotDeliverAnOldAttack(GameTestHelper h) {
        var wolf = new AcidWolfCombat();
        for (int t = 0; t < 23; t++) quiet(h, wolf.tick(t, FAR, HOT));
        quiet(h, wolf.tick(24, FAR, HOT));
        quiet(h, wolf.tick(23, FAR, HOT));
        h.assertTrue(wolf.phase() == Phase.REST, "Skipped windup and stale tick");
        wolf = new AcidWolfCombat();
        for (int t = 0; t < 24; t++) quiet(h, wolf.tick(t, FAR, HOT));
        quiet(h, wolf.tick(24, FAR, p -> false));
        for (int scenario = 0; scenario < 3; scenario++) {
            wolf = new AcidWolfCombat();
            var shot = fire(h, wolf);
            long now = scenario == 0 ? 26 : 25;
            quiet(h, wolf.tick(now, null, scenario == 1 ? p -> false : HOT));
            if (scenario == 2) h.assertTrue(wolf.impact(now, shot, false, Contact.ELIGIBLE) == 0, "Obstruction");
            h.assertTrue(wolf.impact(now, shot, true, Contact.ELIGIBLE) == 0 && wolf.pools().isEmpty(),
                    "No replay after gap, cold path or obstruction");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fivePulsesUseRealFeetAndIgnoreKinAndObjects(GameTestHelper h) {
        var wolf = new AcidWolfCombat();
        var shot = fire(h, wolf);
        h.assertTrue(wolf.impact(24, shot, true, Contact.ELIGIBLE) == 4, "Direct damage");
        for (int age = 1; age <= 100; age++) {
            var due = wolf.tick(24 + age, null, HOT).pulses();
            h.assertTrue(due.size() == (age % 20 == 0 ? 1 : 0), "Pulse cadence at " + age);
            if (!due.isEmpty()) {
                var pool = due.getFirst();
                h.assertTrue(pool.damage(new Point(-6.5, 71, 0), Contact.ELIGIBLE) == 1
                        && pool.damage(new Point(-6.499, 71, 0), Contact.ELIGIBLE) == 0
                        && pool.damage(new Point(-7, 71, 1.2), Contact.ELIGIBLE) == 0
                        && pool.damage(new Point(-8, 73, 0), Contact.ELIGIBLE) == 0, "Radial boundary");
                h.assertTrue(pool.damage(FIRST, Contact.ACID_WOLF) == 0
                        && pool.damage(FIRST, Contact.OTHER) == 0, "No same-species or object damage");
            }
            quiet(h, wolf.tick(24 + age, null, HOT));
        }
        h.assertTrue(wolf.pools().isEmpty(), "Final tick consumes pool");
        wolf = new AcidWolfCombat();
        shot = fire(h, wolf);
        h.assertTrue(wolf.impact(24, shot, true, Contact.ACID_WOLF) == 0, "No direct damage to own kind");
        h.assertTrue(wolf.tick(84, null, HOT).pulses().size() == 1, "No catch-up backlog");
        quiet(h, wolf.tick(85, null, p -> false));
        quiet(h, wolf.tick(104, null, HOT));
        h.assertTrue(wolf.pools().isEmpty(), "Cold surface never resumes dealing damage");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void twoPoolsPerOwnerDoNotEvictOrRefreshTheFirst(GameTestHelper h) {
        var wolf = new AcidWolfCombat();
        var other = new AcidWolfCombat();
        var first = fire(h, wolf);
        var foreign = fire(h, other);
        h.assertTrue(wolf.impact(24, foreign, true, Contact.ELIGIBLE) == 0, "No cross-owner settlement");
        for (int t = 25; t <= 152; t++) {
            var e = wolf.tick(t, FAR, HOT);
            if (t == 60) h.assertTrue(wolf.impact(t, first, true, Contact.ELIGIBLE) == 4, "Delayed arrival");
            if (t == 88 || t == 152)
                h.assertTrue(e.spit() != null && wolf.impact(t, e.spit(), true, Contact.ELIGIBLE) == 4, "Real shot");
            else h.assertTrue(e.spit() == null, "No early re-fire");
            h.assertTrue(wolf.pools().size() <= 2, "Bounded residues");
        }
        h.assertTrue(wolf.pools().size() == 2 && wolf.pools().getFirst().born() == 60
                && wolf.pools().getLast().born() == 88 && other.pools().isEmpty(), "No refresh and no sharing");
        h.assertTrue(wolf.tick(160, null, HOT).pulses().size() == 1 && wolf.pools().size() == 1
                && wolf.pools().getFirst().born() == 88, "Oldest expires independently");
        h.succeed();
    }

    private AcidWolfCombatGameTests() {}
}
