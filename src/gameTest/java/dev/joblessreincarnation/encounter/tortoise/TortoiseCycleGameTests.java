package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.tortoise.TortoiseCycle.Motion;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TortoiseCycleGameTests {
    @GameTest(template = "empty")
    public static void tortoiseUsesTheParentsFacingAndAnExposedHead(GameTestHelper h) {
        checkFacing();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseDefendsForTenAndOneHundredTicksThenPeeksForForty(GameTestHelper h) {
        checkPhases();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseIgnoresRejectedHitsAndWalksAwayOnce(GameTestHelper h) {
        checkRecovery();
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseRejectsDuplicateAreaAndRetractedHeadCallbacks(GameTestHelper h) {
        checkPart();
        h.succeed();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void checkFacing() {
        var cycle = new TortoiseCycle();
        require(TortoiseCycle.maxHealth(false) == 40 && TortoiseCycle.maxHealth(true) == 80
                && TortoiseCycle.KNOCKBACK_RESISTANCE == 1, "Size variants and resistance");
        require(cycle.motion() == Motion.ROAM && cycle.headExposed(), "Roaming with head out");
        require(cycle.damage(12, false, false, 0, 0, 1) == 12, "South is yaw zero");
        require(cycle.damage(12, false, false, 90, -1, 0) == 12, "West is positive yaw");
        require(cycle.damage(12, false, false, -90, -1, 0) == 3, "West is behind an east-facing body");
        for (int yaw : new int[]{-721, -179, -90, 0, 45, 90, 179, 540}) {
            for (double offset : new double[]{-180, -60.001, -60, -59, 0, 59, 60, 60.001, 180}) {
                double a = Math.toRadians(yaw + offset);
                double dx = -7 * Math.sin(a), dz = 7 * Math.cos(a);
                float expected = Math.abs(offset) <= 60 ? 12 : 3;
                require(cycle.damage(12, false, false, yaw, dx, dz) == expected, "Body angle " + yaw + "/" + offset);
                require(cycle.damage(12, true, false, yaw, dx, dz) == 12, "Exposed head at any angle");
            }
        }
        require(cycle.damage(12, false, false, 0, 0, 0) == 3, "No horizontal bearing");
        require(cycle.damage(12, true, false, 0, Double.NaN, Double.NaN) == 3, "No source even on the head");
        require(cycle.damage(12, false, false, 0, 0, Double.POSITIVE_INFINITY) == 3, "Invalid source");
        require(cycle.damage(12, false, false, Float.NaN, 0, 1) == 3, "Invalid facing");
        require(cycle.motion() == Motion.ROAM, "Damage queries alone never cause withdrawal");
    }

    static void checkPhases() {
        var cycle = new TortoiseCycle();
        long origin = Integer.MAX_VALUE - 60L;
        cycle.hurt(origin);
        for (int t = 0; t < 300; t++) {
            long now = origin + t;
            require(!cycle.tick(now), "No premature escape");
            int phaseTick = t % 150;
            Motion expected = phaseTick < 10 ? Motion.RETRACT : phaseTick < 110 ? Motion.CLOSED : Motion.PEEK;
            long start = now - phaseTick + (phaseTick < 10 ? 0 : phaseTick < 110 ? 10 : 110);
            require(cycle.motion() == expected && cycle.start() == start, "Phase boundary at " + t);
            boolean out = phaseTick >= 121;
            require(cycle.headExposed() == out, "Head selection at " + t);
            require(cycle.damage(8, false, false, 0, 0, 1) == (out ? 8 : 2), "Frontal damage at " + t);
            require(cycle.damage(8, true, false, 0, 0, -1) == (out ? 8 : 0), "Part damage at " + t);
            if (t == 9 || t == 15 || t == 109 || out) cycle.hurt(now);
            require(!cycle.tick(now) && cycle.motion() == expected && cycle.start() == start, "No timer restart");
        }
        cycle.tick(origin + 300);
        require(cycle.motion() == Motion.RETRACT, "A hit on the last peek tick must not delay t150");
    }

    static void checkRecovery() {
        var cycle = new TortoiseCycle();
        cycle.hurt(5);
        cycle.tick(154);
        require(cycle.motion() == Motion.PEEK && cycle.start() == 115, "Skipped ticks preserve phase origin");
        cycle.hurt(154);
        cycle.tick(155);
        require(cycle.motion() == Motion.RETRACT, "Close only after forty peek ticks");
        cycle.tick(353);
        cycle.damage(8, false, false, 0, 0, -1); // Simulate a cancelled hit, do not commit it.
        require(!cycle.tick(353) && cycle.motion() == Motion.CLOSED, "Quiet tick 199");
        require(cycle.tick(354) && cycle.motion() == Motion.LEAVE && cycle.headExposed(), "Quiet tick 200");
        require(!cycle.tick(354) && !cycle.tick(355), "One path request");
        cycle.finishLeave(356);
        require(cycle.motion() == Motion.ROAM && !cycle.tick(500), "Path ends normally");
        cycle.hurt(500);
        require(cycle.tick(10000), "Long gap emits only one departure");
        cycle.hurt(10000);
        cycle.finishLeave(10001);
        require(cycle.motion() == Motion.RETRACT && cycle.start() == 10000, "Old path cannot end a new defence");
    }

    static void checkPart() {
        var cycle = new TortoiseCycle();
        require(cycle.damage(8, true, true, 0, 0, 1) == 0, "No second lightning or explosion hit on the part");
        require(cycle.damage(8, false, true, 0, 0, 1) == 8, "Front area hit follows body rule");
        require(cycle.damage(8, false, true, 0, 0, -1) == 2, "Rear area hit follows body rule");
        require(cycle.damage(8, false, true, 0, Double.NaN, Double.NaN) == 2, "Originless area hit");
        for (float amount : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY})
            require(cycle.damage(amount, true, false, 0, 0, 1) == 0, "Invalid damage");
        cycle.hurt(0);
        for (int tick : new int[]{0, 9, 10, 109}) {
            cycle.tick(tick);
            require(cycle.damage(8, true, false, 0, 0, 1) == 0, "Stale head request");
            require(cycle.damage(8, false, true, 0, 0, 1) == 2, "Closed shell blocks frontal area hit");
        }
        for (int tick = 110; tick <= 120; tick++) {
            cycle.tick(tick);
            require(cycle.motion() == Motion.PEEK && !cycle.headExposed(), "Still behind the lip");
            require(cycle.damage(8, true, false, 0, 0, 1) == 0
                    && cycle.damage(8, false, false, 0, 0, 1) == 2, "No early peek damage");
            cycle.hurt(tick);
        }
        cycle.tick(121);
        require(cycle.headExposed(), "PEEK T11");
        require(cycle.damage(8, true, true, 0, 0, 1) == 0, "Peeking still excludes duplicate area hits");
        require(cycle.damage(8, true, false, 0, 0, -1) == 8, "Peeking exposes the head");
    }
}
