package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.SpiralCarabidEntity.Motion;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CarabidCycleGameTests {
    private static final class Pad implements CarabidCycle.Site {
        int attempts, shells, steps;
        boolean clear = true, accept = true, escape;
        public boolean leave() { return escape; }
        public boolean step() { return ++steps < 4; }
        public boolean canShed() { return clear; }
        public boolean shed() {
            attempts++;
            if (accept) shells++;
            return accept;
        }
    }

    private static void calm(CarabidCycle clock, Pad pad, long first, long last) {
        for (long t = first; t <= last; t++) clock.tick(t, true, false, pad);
    }

    @GameTest(template = "empty")
    public static void actualQuietTicksAndExactlyOneShellAtTwentyFour(GameTestHelper h) {
        var pad = new Pad();
        var cycle = new CarabidCycle(2400 - 24);
        calm(cycle, pad, 1, 2375);
        h.assertTrue(cycle.motion() == Motion.IDLE && cycle.remaining() == 1 && pad.attempts == 0, "No observer or instant gift");
        calm(cycle, pad, 2376, 2399);
        h.assertTrue(cycle.motion() == Motion.MOLT && cycle.start() == 2376 && pad.shells == 0, "T23");
        cycle.tick(2400, true, false, pad);
        cycle.tick(2400, true, false, pad);
        h.assertTrue(cycle.motion() == Motion.MOLT && cycle.remaining() == 12000
                && pad.shells == 1 && pad.attempts == 1, "A single T24 handover");
        calm(cycle, pad, 2401, 2407);
        h.assertTrue(cycle.motion() == Motion.MOLT, "Shell pose through T31");
        cycle.tick(2408, true, false, pad);
        h.assertTrue(cycle.motion() == Motion.IDLE && pad.shells == 1, "Exit at T32");
        pad.clear = false;
        calm(cycle, pad, 2409, 14408);
        h.assertTrue(cycle.motion() == Motion.IDLE && pad.attempts == 1 && cycle.remaining() == 200, "Unclaimed shell delays another");
        pad.clear = true;
        calm(cycle, pad, 14409, 14632);
        h.assertTrue(pad.shells == 2, "Only a fresh, uninterrupted cycle can shed again");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void interruptionAndFailedInsertionDoNotLeaveAPendingDrop(GameTestHelper h) {
        for (int fault = 0; fault < 7; fault++) {
            var pad = new Pad();
            var cycle = new CarabidCycle(1);
            calm(cycle, pad, 0, 23);
            if (fault == 0) cycle.hurt(24);
            if (fault == 1) cycle.die(24);
            if (fault == 2) pad.clear = false;
            if (fault == 3) pad.accept = false;
            if (fault != 4) cycle.tick(24, fault != 5, fault == 6, pad);
            calm(cycle, pad, 25, 64);
            h.assertTrue(pad.shells == 0 && pad.attempts == (fault == 3 ? 1 : 0)
                    && cycle.motion() != Motion.MOLT && cycle.remaining() > 0, "No delayed handover " + fault);
        }
        var cycle = new CarabidCycle(1);
        var pad = new Pad();
        calm(cycle, pad, 0, 24);
        cycle.hurt(25);
        calm(cycle, pad, 25, 30);
        h.assertTrue(cycle.motion() == Motion.HURT && pad.shells == 1 && cycle.remaining() == 12000, "Keep the one T24 shell");
        cycle.die(31);
        calm(cycle, pad, 31, 99);
        h.assertTrue(cycle.motion() == Motion.DEATH && pad.attempts == 1, "Death never pays the shell again");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unloadAndSavePreserveRemainingTicksButNeverHalfAnAnimation(GameTestHelper h) {
        var pad = new Pad();
        var cycle = new CarabidCycle(3550);
        calm(cycle, pad, 10, 109);
        cycle.tick(110, false, false, pad);
        cycle.tick(50000, true, false, pad);
        h.assertTrue(cycle.remaining() == 3450, "No elapsed-wall-clock work");
        var loaded = new CarabidCycle(cycle.remaining());
        calm(loaded, pad, 80000, 83449);
        h.assertTrue(loaded.motion() == Motion.MOLT && loaded.start() == 83449, "Resume the remaining interval only");
        loaded.restore(loaded.remaining());
        calm(loaded, pad, 95000, 95040);
        h.assertTrue(loaded.motion() == Motion.IDLE && pad.shells == 0, "No replay on reopen");
        loaded.restore(-1);
        h.assertTrue(loaded.remaining() == 12000, "Damaged timer cannot mint a shell");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void alarmCancelsMoltingAndSettlesEvenWhenThereIsNoEscape(GameTestHelper h) {
        for (boolean route : new boolean[]{false, true}) {
            var pad = new Pad();
            pad.escape = route;
            var cycle = new CarabidCycle(1);
            calm(cycle, pad, 0, 9);
            cycle.tick(10, true, true, pad);
            h.assertTrue(cycle.motion() == (route ? Motion.SCURRY : Motion.IDLE), "Leave MOLT immediately");
            calm(cycle, pad, 11, 34);
            h.assertTrue(cycle.motion() == Motion.IDLE && pad.shells == 0 && pad.steps == (route ? 4 : 0), "Stop on safe ground");
        }
        h.succeed();
    }

    private CarabidCycleGameTests() {}
}
