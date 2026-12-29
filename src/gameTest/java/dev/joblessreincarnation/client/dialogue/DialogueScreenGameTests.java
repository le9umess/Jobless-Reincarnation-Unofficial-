package dev.joblessreincarnation.client.dialogue;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DialogueScreenGameTests {
    private static NpcDialoguePayload voteText(NpcDialoguePayload.Mode mode, int source, Component... lines) {
        return new NpcDialoguePayload(mode, UUID.randomUUID(), 1, Level.OVERWORLD.location(), source, UUID.randomUUID(),
                Component.literal("Roa"), List.of(lines), List.of());
    }

    @GameTest(template = "empty", batch = "roaVoteUi")
    public static void onlyInterimVoteNoticesExpireWhenAResultArrives(GameTestHelper h) {
        var notice = NpcDialoguePayload.Mode.NARRATION;
        var talk = NpcDialoguePayload.Mode.TALK;
        String base = "message.jobless_reincarnation.roa_timeskip.";
        var count = Component.translatable(base + "voted", 1, 2);
        var wait = Component.translatable(base + "waiting", 1);
        h.assertTrue(RoaVoteText.waiting(voteText(notice, -1, count))
                && RoaVoteText.waiting(voteText(notice, -1, wait)), "Recognize both interim tallies");
        for (String result : List.of("forced", "cancelled", "expired", "write_failed", "roster_changed", "aligned")) {
            var update = voteText(notice, -1, Component.translatable(base + result));
            h.assertTrue(RoaVoteText.supersedesWaiting(update) && !RoaVoteText.waiting(update),
                    "Keep the actual vote outcome, discard only older counts: " + result);
        }
        var other = Component.translatable("message.jobless_reincarnation.roa_event.returned");
        h.assertFalse(RoaVoteText.waiting(voteText(notice, 20, count))
                        || RoaVoteText.waiting(voteText(talk, -1, wait))
                        || RoaVoteText.waiting(voteText(notice, -1, count, other))
                        || RoaVoteText.supersedesWaiting(voteText(notice, -1, other))
                        || RoaVoteText.waiting(voteText(notice, -1, Component.literal(base + "voted"))),
                "Actor speech, live prompts, unrelated pages and literal text survive");
        h.assertTrue(RoaVoteText.supersedesWaiting(voteText(talk, 101,
                        Component.translatable("dialogue.jobless_reincarnation.roa_timeskip.vote"))),
                "A later vote replaces the previous waiting status");
        for (String key : List.of("busy", "nobody_ready", "already", "vote_cancelled")) {
            var message = voteText(notice, -1, Component.translatable("message.jobless_reincarnation.voyage_open." + key));
            h.assertFalse(RoaVoteText.waiting(message) || RoaVoteText.supersedesWaiting(message),
                    "Voyage status does not replace an era tally: " + key);
        }
        h.succeed();
    }

    private static NpcDialoguePayload self(UUID viewer, String title, String question, String yes, String no) {
        return new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                44, viewer, Component.translatable(title), List.of(Component.translatable(question)),
                List.of(Component.translatable(yes), Component.translatable(no)));
    }

    @GameTest(template = "empty", batch = "roaVoteUi")
    public static void spectatorsReceiveOnlyTheirBallotAndOwnChapterRecovery(GameTestHelper h) {
        UUID id = UUID.randomUUID();
        String ui = "screen.jobless_reincarnation.tp1.";
        String vote = "dialogue.jobless_reincarnation.tp1.vote.";
        String trip = "message.jobless_reincarnation.voyage.";
        String diary = "item.jobless_reincarnation.diary";
        String title = ui + "title";
        var question = self(id, title, vote + "prompt_body", vote + "agree", vote + "disagree");
        String era = "dialogue.jobless_reincarnation.roa_timeskip.";
        var eraVote = self(id, diary, era + "vote", era + "agree", era + "decline");
        for (var valid : List.of(eraVote, question,
                self(id, title, "message.jobless_reincarnation.tp1.resume", ui + "single.confirm", ui + "single.cancel"),
                self(id, diary, trip + "depart_offer", trip + "depart", trip + "later"),
                self(id, diary, trip + "return_offer", trip + "return", trip + "later"),
                self(id, diary, trip + "recovery", trip + "return", trip + "later"))) {
            h.assertTrue(RoaVoteText.spectatorPrompt(44, id, valid), "Addressed first-passage question");
            h.assertFalse(RoaVoteText.spectatorPrompt(45, id, valid)
                    || RoaVoteText.spectatorPrompt(44, UUID.randomUUID(), valid), "Wrong entity ID or reconnected player");
        }
        for (var invalid : List.of(
                self(id, diary, "dialogue.jobless_reincarnation.voyage_open.choice", trip + "depart", trip + "later"),
                self(id, diary, "dialogue.jobless_reincarnation.voyage_open.return_choice", trip + "return", trip + "later"),
                self(id, title, vote + "prompt_body", vote + "disagree", vote + "agree"),
                self(id, title, vote + "prompt_body", vote + "agree", vote + "agree"),
                self(id, diary, vote + "prompt_body", vote + "agree", vote + "disagree"),
                self(id, title, ui + "single.body", ui + "single.confirm", ui + "single.cancel"),
                self(id, title, "dialogue.jobless_reincarnation.tp1.force.confirm_body", vote + "agree", vote + "disagree"),
                self(id, diary, trip + "return_offer", trip + "lesson", trip + "later"),
                self(id, diary, trip + "return_offer", trip + "staff_collect", trip + "later"),
                self(id, diary, trip + "depart_offer", trip + "return", trip + "later"),
                new NpcDialoguePayload(NpcDialoguePayload.Mode.NARRATION, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                        44, id, question.speaker(), question.pages(), List.of()),
                new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, UUID.randomUUID(), 1, Level.OVERWORLD.location(),
                        44, id, question.speaker(), List.of(Component.literal(vote + "prompt_body")), question.choices())))
            h.assertFalse(RoaVoteText.spectatorPrompt(44, id, invalid), "Wrong question, speaker or options");
        h.succeed();
    }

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

    @GameTest(template = "empty")
    public static void dialogueOptionCountRangeAndTopBarLayout(GameTestHelper h) {
        h.assertTrue(DialogueVisuals.OptionRange.of(0, 0, 0, DialogueMenu.VISIBLE) == null, "No badge without options");
        h.assertTrue(DialogueVisuals.OptionRange.of(0, 1, 1, DialogueMenu.VISIBLE) == null, "Single option fits one page");
        h.assertTrue(DialogueVisuals.OptionRange.of(0, 2, 2, DialogueMenu.VISIBLE) == null, "Two options fit one page");

        var four = new DialogueMenu(18, 18, 18, 18);
        var r1 = DialogueVisuals.OptionRange.of(four.first(), four.end(), 4, DialogueMenu.VISIBLE);
        h.assertTrue(r1 != null && r1.from() == 1 && r1.to() == 2 && r1.total() == 4, "Four options open on 1–2 / 4");
        four.select(2);
        var r2 = DialogueVisuals.OptionRange.of(four.first(), four.end(), 4, DialogueMenu.VISIBLE);
        h.assertTrue(r2 != null && r2.from() == 3 && r2.to() == 4 && r2.total() == 4, "Paging syncs to 3–4 / 4");

        var three = new DialogueMenu(18, 29, 18);
        var t1 = DialogueVisuals.OptionRange.of(three.first(), three.end(), 3, DialogueMenu.VISIBLE);
        h.assertTrue(t1 != null && t1.from() == 1 && t1.to() == 2 && t1.total() == 3, "Three options open on 1–2 / 3");
        three.select(2);
        var t2 = DialogueVisuals.OptionRange.of(three.first(), three.end(), 3, DialogueMenu.VISIBLE);
        h.assertTrue(t2 != null && t2.from() == 2 && t2.to() == 3 && t2.total() == 3, "Scrolling three options syncs to 2–3 / 3");

        // Standard 300px panel: compact "1–2 / 4" sits cleanly right of the notch with a 4px gap before AUTO.
        var standard = new DialogueVisuals.Panel(64, 120, 300, 96);
        var noBadge = DialogueVisuals.layoutTopBar(standard, 15, 27, 0);
        h.assertFalse(noBadge.showBadge(), "Zero-width badge stays hidden");
        h.assertTrue(noBadge.nameMaxTextWidth() == standard.buttonX(DialogueVisuals.Control.AUTO) - (standard.x() + 8) - 15 - 9,
                "Hidden badge preserves exact 0.5.0 nameplate budget");

        var standardBadge = DialogueVisuals.layoutTopBar(standard, 15, 48, 38);
        h.assertTrue(standardBadge.showBadge(), "Option count renders on standard 300px panel");
        h.assertTrue(standardBadge.badgeX() >= standard.x() + standard.width() / 2 + 2, "Badge stays right of center notch on 300px panel");
        h.assertTrue(standardBadge.badgeX() + standardBadge.badgeWidth() == standard.buttonX(DialogueVisuals.Control.AUTO) - 4,
                "Badge leaves a 4px gap before the AUTO button");
        h.assertTrue((standard.x() + 8) + 15 + standardBadge.nameMaxTextWidth() + 6 <= standardBadge.badgeX() - 4,
                "Nameplate budget leaves at least a 4px gap before the badge");

        // Narrow window (202px panel, e.g. 854x480 GUI scale 4): badge fits cleanly without colliding with speaker name or buttons.
        var narrow = new DialogueVisuals.Panel(6, 80, 202, 96);
        var narrowBadge = DialogueVisuals.layoutTopBar(narrow, 15, 48, 38);
        h.assertTrue(narrowBadge.showBadge(), "Option count stays visible on 202px narrow panel");
        h.assertTrue(narrowBadge.badgeX() >= narrow.x() + narrow.width() / 2 + 2, "Narrow badge clears center notch");
        h.assertTrue(narrowBadge.badgeX() + narrowBadge.badgeWidth() == narrow.buttonX(DialogueVisuals.Control.AUTO) - 4,
                "Narrow badge stays clear of buttons");
        h.assertTrue((narrow.x() + 8) + 15 + narrowBadge.nameMaxTextWidth() + 6 <= narrowBadge.badgeX() - 4,
                "Narrow badge stays clear of nameplate");

        // Extreme tiny window: hide rather than drawing a misleading truncated count or colliding with the nameplate.
        var tiny = new DialogueVisuals.Panel(6, 80, 140, 96);
        var tinyBadge = DialogueVisuals.layoutTopBar(tiny, 15, 48, 38);
        h.assertFalse(tinyBadge.showBadge(), "Extreme tiny window hides badge instead of truncating the total");
        h.succeed();
    }
}
