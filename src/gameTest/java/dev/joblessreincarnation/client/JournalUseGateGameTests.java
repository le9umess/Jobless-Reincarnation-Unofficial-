package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure transitions only. No game singleton, screen, input device or player is needed. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JournalUseGateGameTests {
    private static JournalUseGate opened() {
        var gate = new JournalUseGate();
        gate.beforeTick(true, false);
        gate.open();
        return gate;
    }

    // The context timing is also consulted by dismiss. Timing alone does not discharge the use latch.
    private static void expect(GameTestHelper h, JournalUseGate gate, boolean waiting, boolean eligible, String where) {
        h.assertTrue(gate.waitingForFreshUse() == waiting, where + " (use latch)");
        h.assertTrue(gate.acceptsFreshContextPress() == eligible, where + " (fresh press timing)");
    }

    @GameTest(template = "empty")
    public static void journalTabsNeverCountAsAnExit(GameTestHelper h) {
        var gate = opened();
        // All five tabs supply the same true page bit. No removal callback is needed to detect an exit.
        for (int tab = 0; tab < 5; tab++) {
            gate.beforeTick(true, true);
            gate.press(false);
            expect(h, gate, true, false, "Inside journal tab " + tab);
        }
        gate.beforeTick(true, false);
        expect(h, gate, true, false, "The guard starts after leaving the last tab");
        gate.beforeTick(true, false);
        gate.press(true);
        expect(h, gate, false, true, "Fresh press after the last tab");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalExitClickCannotAlsoCast(GameTestHelper h) {
        var gate = opened();
        gate.beforeTick(true, true);
        gate.press(true);
        expect(h, gate, true, false, "Closing input before the new screen was sampled");
        gate.beforeTick(true, false);
        gate.press(true);
        expect(h, gate, true, false, "Press in the first tick outside the journal");
        gate.beforeTick(true, false);
        expect(h, gate, true, true, "One full outside tick allows a new press");
        gate.press(true);
        expect(h, gate, false, true, "First deliberate press after the guard");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalHeldUseStillNeedsANewPress(GameTestHelper h) {
        var gate = opened();
        // Held use, a synthetic key-up and autorepeat deliver no new PRESS to the gate.
        for (int tick = 0; tick < 80; tick++) gate.beforeTick(true, false);
        expect(h, gate, true, true, "A held key has no new edge");
        gate.press(false);
        expect(h, gate, true, true, "Unfocused or paused input");
        gate.press(true);
        gate.beforeTick(true, false);
        expect(h, gate, false, true, "A gameplay press clears the lock and normal ticks leave it clear");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalReplacedByChatOrDeathScreen(GameTestHelper h) {
        var gate = opened();
        gate.beforeTick(true, true);
        // Both replacements retain the player and level and intercept input in the UI.
        gate.beforeTick(true, false);
        gate.press(false);
        expect(h, gate, true, false, "Replacement first observed");
        gate.beforeTick(true, false);
        gate.press(false);
        expect(h, gate, true, true, "The timer expires behind the replacement without consuming a menu press");
        gate.press(true);
        expect(h, gate, false, true, "First game press after the replacement closes");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalVetoAndSceneChangeGuardOneWholeTick(GameTestHelper h) {
        for (boolean veto : new boolean[]{true, false}) {
            var gate = new JournalUseGate();
            gate.beforeTick(true, false);
            if (veto) gate.open();
            // A veto calls closing immediately. A scene may signal a boundary without opening a page.
            gate.closing();
            gate.press(true);
            expect(h, gate, true, false, "Same tick as the explicit boundary");
            gate.beforeTick(true, false);
            gate.press(true);
            expect(h, gate, true, false, "The first complete guarded tick");
            gate.beforeTick(true, false);
            gate.press(true);
            expect(h, gate, false, true, "A cancelled opening cannot leave a permanent lock");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalReopenReplacesThePreviousDeadline(GameTestHelper h) {
        var gate = opened();
        gate.beforeTick(true, false);
        gate.open(); // K opens it again in the tick that observed the old page's disappearance.
        gate.beforeTick(true, true);
        gate.beforeTick(true, true);
        expect(h, gate, true, false, "Old deadline while a new page is visible");
        gate.beforeTick(true, false);
        gate.press(true);
        expect(h, gate, true, false, "The second exit has its own guard tick");
        gate.beforeTick(true, false);
        gate.press(true);
        expect(h, gate, false, true, "Fresh use after reopening");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalLogoutDiscardsPendingAndOpenLocks(GameTestHelper h) {
        for (boolean stillOnPage : new boolean[]{true, false}) {
            var gate = opened();
            gate.beforeTick(true, stillOnPage);
            gate.beforeTick(false, stillOnPage);
            expect(h, gate, false, true, "Missing player or level overrides any remaining page");
            gate.beforeTick(true, false);
            expect(h, gate, false, true, "New session starts usable without reopening the journal");
            gate.open();
            gate.beforeTick(true, true);
            expect(h, gate, true, false, "New session can acquire an independent lock");
        }
        h.succeed();
    }
}
