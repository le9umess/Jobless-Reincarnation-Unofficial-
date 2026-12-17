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
public final class NarrationPageGameTests {
    @GameTest(template = "empty")
    public static void aGestureNeverTakesTheNextSpeakersPortraitOrLogPrefix(GameTestHelper h) {
        var action = Component.translatable("message.jobless_reincarnation.roa_wands.eris.bow");
        var spoken = Component.translatable("dialogue.jobless_reincarnation.roa_wands.eris.receive");
        var book = Component.translatable("book.jobless_reincarnation.roa.eris_ledger.1");
        var progress = Component.translatable("dialogue.jobless_reincarnation.roa.lesson.progress_header", 5, 2);
        var actor = Component.literal("Eris");
        for (var mode : List.of(NpcDialoguePayload.Mode.TALK, NpcDialoguePayload.Mode.NARRATION)) {
            var mixed = new NpcDialoguePayload(mode, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                    14, UUID.randomUUID(), actor, List.of(action, spoken, book, progress), List.of());
            var turn = new DialogueTurn(mixed);
            for (int i = 0; i < 4; ++i) {
                var page = mixed.pages().get(i);
                h.assertTrue(NarrationPages.isNarration(mixed, page) == (i != 1), "Decide on each original page");
                turn.remember(mixed, i);
                turn.remember(mixed, i);
            }
            h.assertValueEqual(turn.history(), List.of(action,
                    Component.translatable("dialogue.jobless_reincarnation.roxy.chat", actor, spoken), book, progress),
                    "One history entry per page, exactly one speaker");
            h.assertFalse(NarrationPages.isNarration(mixed, Component.translatable(
                    "dialogue.jobless_reincarnation.roa_sunday.market.prompt")), "The teacher actually asks this question");
            for (String entry : List.of("shop.books", "shop.supplies", "coach.board")) {
                h.assertTrue(NarrationPages.isNarration(mixed, Component.translatable(
                        "dialogue.jobless_reincarnation.roa." + entry)), "Menu titles have no speaker");
            }
            h.assertFalse(NarrationPages.isNarration(mixed,
                    action.copy().withStyle(style -> style.withInsertion("jr:speech"))), "Explicit spoken line wins");
            h.assertTrue(NarrationPages.isNarration(mixed,
                    spoken.copy().withStyle(style -> style.withInsertion("jr:narration"))), "Explicit prose wins");
            h.assertTrue(NarrationPages.isNarration(mixed, Component.empty().append(action)),
                    "Style wrapper must not restore a portrait");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void actionAndItemStayClearOfBothKindsOfStrip(GameTestHelper h) {
        for (int status : List.of(39, 49, 59, 69, 79)) {
            for (boolean creative : List.of(false, true)) {
                for (int strip : List.of(24, 30, 35, 41)) {
                    int reach = status - 8 + strip;
                    int overlay = Math.max(status + 9, 68) + 4
                            + NarrationClearance.lift(reach, status, creative, true);
                    int item = Math.max(status, 59) - (creative ? 14 : 0)
                            + NarrationClearance.lift(reach, status, creative, false);
                    h.assertTrue(overlay >= item + 13 && item >= reach + 16,
                            "Separate action hint, item label and visible speech or narration");
                }
                h.assertTrue(NarrationClearance.lift(0, status, creative, true) == 0
                        && NarrationClearance.lift(0, status, creative, false) == 0,
                        "No visible strip leaves the vanilla HUD alone");
            }
        }
        h.assertValueEqual(NarrationClearance.lift(82, 49, false, true), 41,
                "The observed 360-high footwork overlap moves from y=288 to y=247");
        h.succeed();
    }

    private NarrationPageGameTests() {}
}
