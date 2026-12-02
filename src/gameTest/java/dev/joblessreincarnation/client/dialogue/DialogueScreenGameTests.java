package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DialogueScreenGameTests {
    @GameTest(template = "empty")
    public static void dialogueChoicesScrollAsWholeRows(GameTestHelper h) {
        var menu = new DialogueMenu(18, 18, 29, 29);
        h.assertTrue(menu.height == 60 && menu.panelHeight(2) == 108, "The tallest neighboring pair fixes the viewport height");
        h.assertTrue(menu.first() == 0 && menu.end() == 2, "Two initial answers");
        h.assertTrue(menu.rowAt(17) == 0 && menu.rowAt(18) == -1 && menu.rowAt(20) == 1,
                "The two-pixel gap cannot confirm either answer");
        h.assertTrue(menu.rowAt(38) == -1, "Extra space cannot reveal or activate part of a third answer");
        menu.select(2);
        h.assertTrue(menu.first() == 2 && menu.end() == 4 && menu.rowAt(59) == 3, "Answers three and four scroll in together");
        menu.select(0);
        h.assertTrue(menu.first() == 0 && menu.selected() == 0, "A number key also reaches an offscreen answer");
        var three = new DialogueMenu(18, 29, 18);
        three.select(2);
        h.assertTrue(three.first() == 1 && three.rowAt(31) == 2 && three.panelHeight(1) == 85,
                "A three-answer menu keeps two whole rows when the last is selected");
        var shortRows = new DialogueMenu(18, 18);
        h.assertTrue(shortRows.panelHeight(1) == 74 && shortRows.panelHeight(2) == 86, "Second-version panel sizes");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void dialogueRevealNeedsANewPressAfterDrawing(GameTestHelper h) {
        var reader = new DialogueReader();
        reader.page(12, 0);
        reader.elapse(119, 25);
        h.assertTrue(reader.visible() == 2, "Partial time is retained at the configured glyph rate");
        reader.elapse(1, 25);
        h.assertTrue(reader.visible() == 3, "One more millisecond reaches the third glyph");
        h.assertTrue(reader.press(32) && reader.reveal(), "A fresh press reveals the rest of this page");
        h.assertFalse(reader.acceptsAdvance(), "Queued input cannot activate an answer before it appears on screen");
        reader.drawn();
        h.assertFalse(reader.press(32), "A held reading key cannot confirm the newly displayed page");
        reader.release(32);
        h.assertTrue(reader.press(32) && !reader.reveal(), "A fresh press can advance a displayed page");
        reader.page(8, 0);
        h.assertFalse(reader.press(32), "Server turn changes and resizes must also retain held keys");
        reader.elapse(320, 25);
        h.assertFalse(reader.readyForAuto(), "Automatically typed text still needs to be displayed and read");
        reader.drawn();
        reader.elapse(1400, 25);
        h.assertTrue(reader.readyForAuto(), "Auto can advance only after the reading interval");
        reader.hidden();
        h.assertFalse(reader.acceptsAdvance(), "Returning from the log or F1 needs a visible frame again");
        h.succeed();
    }
}
