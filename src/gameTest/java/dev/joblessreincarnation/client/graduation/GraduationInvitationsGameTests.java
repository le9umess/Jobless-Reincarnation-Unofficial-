package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Drives the client invitation queue on a dedicated server without creating a screen or a Minecraft client. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationInvitationsGameTests {
    @GameTest(template = "empty")
    public static void invitationKeyboardNeedsAnExplicitCardAndAFreshPress(GameTestHelper h) {
        // GLFW key codes for Enter, numpad Enter and Space are the three vanilla button selection keys.
        for (int key : new int[] {257, 335, 32}) {
            var keys = new InvitationKeys();
            h.assertFalse(keys.press(key, false), "Carrying the opening key to the invitation cannot answer");
            for (int repeat = 0; repeat < 50; repeat++) {
                h.assertFalse(keys.press(key, true), "Autorepeat cannot answer even if Tab has since focused a card");
            }
            keys.release(key);
            h.assertFalse(keys.press(key, false), "A second tap before choosing either card still cannot answer");
            keys.release(key);
            h.assertTrue(keys.press(key, true), "Tab or an arrow followed by a fresh keypress can choose either card");
            h.assertFalse(keys.press(key, true), "One physical keypress cannot submit a second answer");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstInviteWaitsForFreeScreenAndRetriesAVeto(GameTestHelper h) {
        var queue = new GraduationInvitations();
        queue.bind(new Object(), new Object());
        queue.offer(1, 0, 0);
        queue.observe(1, true);
        h.assertTrue(queue.next(false, false, 0) == null, "A first invitation waits behind an inventory or chat screen");
        h.assertTrue(queue.next(true, true, 0) == null, "An overlay still owns the window");
        var first = queue.next(true, false, 0);
        h.assertTrue(first != null && first.revision() == 1 && first.requestId() == 0,
                "An invited journal snapshot preserves the pending first invitation");
        queue.attempted(first, false);
        queue.offer(1, 0, 0);
        h.assertTrue(queue.next(true, false, 0) == null, "A veto yields for at least one tick even if the packet repeats");
        GraduationInvitations.Open retry = null;
        for (int i = 0; i < 40 && retry == null; i++) retry = queue.next(true, false, 0);
        h.assertTrue(first.equals(retry), "The original invitation is offered again after the short cooldown");
        queue.attempted(retry, true);
        queue.offer(1, 0, 0);
        h.assertTrue(queue.next(true, false, 0) == null, "An invitation that was actually shown cannot reopen on duplicate delivery");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalOpenBelongsToTheRequestAcrossLayoutChanges(GameTestHelper h) {
        var queue = new GraduationInvitations();
        Object player = new Object(), world = new Object();
        queue.bind(player, world);
        int request = 47;
        queue.offer(8, request - 1, request);
        h.assertTrue(queue.next(false, false, request) == null, "A delayed reply to a different journal request is discarded");
        queue.offer(8, request, request);
        // A resize rebinds the same owner and world and the journal retains its request ID.
        queue.bind(player, world);
        h.assertTrue(queue.next(false, true, request) == null, "The current journal reply also waits for overlays");
        var matching = queue.next(false, false, request);
        h.assertTrue(matching != null && matching.requestId() == request && matching.revision() == 8,
                "The resize does not consume the open and the matching journal itself may host it");
        h.assertTrue(queue.next(true, false, 0) == null, "Leaving the requesting journal withdraws its pending open");
        queue.offer(8, 0, 0);
        h.assertTrue(queue.next(true, false, 0) == null, "A withdrawn revision cannot open again over the game");
        queue.offer(9, 0, 0);
        queue.observe(10, false);
        h.assertTrue(queue.next(true, false, 0) == null, "A newer confirmed answer supersedes a still-pending older invitation");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void replacedPlayerOrWorldDiscardsThePreviousInvite(GameTestHelper h) {
        var queue = new GraduationInvitations();
        UUID firstPlayer = new UUID(0, 1), replacementPlayer = new UUID(0, 1);
        UUID firstWorld = new UUID(0, 2), replacementWorld = new UUID(0, 2);
        queue.bind(firstPlayer, firstWorld);
        queue.offer(2, 0, 0);
        var stale = queue.next(true, false, 0);
        queue.bind(replacementPlayer, firstWorld);
        h.assertTrue(queue.next(true, false, 0) == null, "A new player object cannot inherit the previous player's pending screen");
        queue.offer(2, 0, 0);
        var current = queue.next(true, false, 0);
        queue.attempted(stale, true);
        h.assertTrue(current != null && current == queue.next(true, false, 0),
                "Late screen callbacks cannot consume the replacement's equal revision");
        queue.attempted(current, true);
        queue.bind(replacementPlayer, replacementWorld);
        queue.offer(1, 0, 0);
        var afterTravel = queue.next(true, false, 0);
        h.assertTrue(afterTravel != null && afterTravel.revision() == 1,
                "A distinct world object starts its own invitation history");
        h.succeed();
    }
}
