package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DialogueTurnGameTests {
    @GameTest(template = "empty")
    public static void dialogueRepliesBelongToTheDisplayedTurn(GameTestHelper h) {
        var session = UUID.randomUUID();
        var npc = UUID.randomUUID();
        var first = page(session, 1, npc);
        var next = page(session, 2, npc);
        var turn = new DialogueTurn(first);
        var player = Component.literal("Student");
        turn.remember(first, 0);
        turn.remember(first, 0);
        h.assertTrue(turn.history().size() == 1, "Wrapping or resizing must not repeat a read page");
        h.assertFalse(turn.choose(first, -1, player), "Closing a dialogue is not an answer");
        h.assertTrue(turn.choose(first, 0, player), "A displayed choice can be sent");
        h.assertFalse(turn.choose(first, 1, player), "Another click cannot send a second answer");
        h.assertFalse(turn.advance(first), "A repeated packet cannot rearm a selected answer");
        h.assertFalse(turn.advance(page(session, 2, UUID.randomUUID())), "A reused entity ID cannot switch speakers");
        h.assertFalse(turn.advance(page(UUID.randomUUID(), 2, npc)), "A new conversation cannot inherit this history");
        h.assertTrue(turn.advance(next), "The same speaker can deliver the next turn");
        turn.remember(first, 0);
        turn.remember(next, 0);
        h.assertTrue(turn.history().size() == 3, "The new turn appends its page to the existing question and answer");
        h.assertFalse(turn.choose(first, 1, player), "A delayed click cannot select a new turn's answer");
        h.assertTrue(turn.choose(next, 1, player), "The new turn accepts its own fresh choice");
        h.succeed();
    }

    private static NpcDialoguePayload page(UUID session, long revision, UUID npc) {
        return new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, session, revision, Level.OVERWORLD.location(),
                7, npc, Component.literal("Roxy"), List.of(Component.literal("A question")),
                List.of(Component.literal("Yes"), Component.literal("Later")));
    }
}
