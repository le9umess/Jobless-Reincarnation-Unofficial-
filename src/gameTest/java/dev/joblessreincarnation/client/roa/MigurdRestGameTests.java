package dev.joblessreincarnation.client.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload.Mode;
import java.util.ArrayList;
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
public final class MigurdRestGameTests {
    private static final String KEY = "message.jobless_reincarnation.migurd.sleep_narration";
    private static final String CAMP_KEY = "message.jobless_reincarnation.journey.camp_sleep_narration";
    private static final UUID NONE = new UUID(0, 0);

    @GameTest(template = "empty")
    public static void overnightGoesToPrivateChatOnceAndNeverToTheStrip(GameTestHelper h) {
        var line = Component.translatable(KEY);
        var packet = notice(UUID.randomUUID(), Component.empty(), List.of(line));
        var notices = new MigurdRest.Notices();
        var chat = new ArrayList<Component>();
        h.assertTrue(notices.route(packet, chat::add), "Handle the private travel notice");
        var replay = notice(packet.sessionId(), Component.literal(""), List.of(Component.translatable(KEY)));
        h.assertTrue(notices.route(replay, chat::add), "A repeated packet cannot escape to the HUD strip");
        h.assertTrue(chat.size() == 1 && chat.getFirst() == line, "Exactly one original localizable page");
        var campLine = Component.translatable(CAMP_KEY);
        var campPacket = notice(UUID.randomUUID(), Component.empty(), List.of(campLine));
        h.assertTrue(notices.route(campPacket, chat::add) && notices.route(campPacket, chat::add),
                "Camp overnight shares the same private black-cut route and deduplication");
        h.assertTrue(chat.size() == 2 && chat.get(1) == campLine, "Camp overnight delivered once");
        h.assertTrue(new MigurdRest.Notices().route(packet, chat::add) && chat.size() == 3,
                "A separate owner does not inherit another player's deduplication state");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void otherMessagesKeepTheirExistingRoutes(GameTestHelper h) {
        var page = Component.translatable(KEY);
        var pages = List.<Component>of(page);
        var none = Component.empty();
        var id = UUID.randomUUID();
        var dimension = Level.OVERWORLD.location();
        var notices = new MigurdRest.Notices();
        var chat = new ArrayList<Component>();
        for (var other : List.of(
                notice(id, Component.literal("Speaker"), pages),
                notice(id, none, List.of(page, page)),
                notice(id, none, List.of(Component.literal(KEY))),
                notice(id, none, List.of(Component.translatable(KEY + "_again"))),
                notice(id, none, List.of(page.copy().append(" extra"))),
                new NpcDialoguePayload(Mode.TALK, id, 0, dimension, -1, NONE, none, pages, List.of()),
                new NpcDialoguePayload(Mode.NARRATION, id, 0, dimension, 3, UUID.randomUUID(), none, pages, List.of()),
                new NpcDialoguePayload(Mode.NARRATION, id, 1, dimension, -1, NONE, none, pages, List.of()),
                new NpcDialoguePayload(Mode.NARRATION, id, 0, Level.NETHER.location(), -1, NONE, none, pages, List.of()))) {
            h.assertFalse(notices.route(other, chat::add), "Not the exact private overnight cue");
        }
        h.assertTrue(chat.isEmpty() && notices.route(notice(id, none, pages), chat::add) && chat.size() == 1,
                "Unrelated messages neither start the cut nor reserve its id");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void overnightDefersOnlyForTheClosingAnswerAndExpires(GameTestHelper h) {
        var fade = new MigurdRest.Fade(1000, true);
        h.assertTrue(fade.alpha(1170, true) == 0 && fade.alpha(1200, false) == 0, "No black over the answer");
        boolean smooth = true;
        int previous = 0;
        for (int t = 1; t < 1600; t++) {
            int alpha = fade.alpha(1200 + t, false);
            smooth &= alpha >= 0 && alpha <= 255
                    && (t < 400 ? alpha >= previous : t <= 1100 ? alpha == 255 : alpha <= previous);
            previous = alpha;
        }
        h.assertTrue(smooth, "Smooth rise, 700ms hold and retreat");
        h.assertTrue(previous == 0 && fade.alpha(2800, false) < 0, "No lingering shade");
        h.assertTrue(new MigurdRest.Fade(1, true).alpha(1201, false) < 0, "Never play a stale cue later");
        h.assertTrue(new MigurdRest.Fade(1, false).alpha(300, true) < 0, "A new screen terminates the cut");
        h.assertTrue(new MigurdRest.Fade(55, false).alpha(54, false) < 0, "Clock reversal cannot hold a cut");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void narrationWaitsForFullBlackAndFlushesOnInterrupt(GameTestHelper h) {
        var line = Component.translatable(KEY);

        // Normal cut: held through waiting and fade-in, delivered once at full black.
        var chat = new ArrayList<Component>();
        var cut = new MigurdRest.Cut(new MigurdRest.Fade(1000, true), line);
        h.assertTrue(cut.step(1150, true, true, chat::add) == 0 && chat.isEmpty(), "Held while answer screen closes");
        h.assertTrue(cut.step(1200, false, true, chat::add) == 0 && chat.isEmpty(), "Held at fade start");
        boolean seenBlack = false;
        for (int t = 1; t < 1600; t++) {
            int alpha = cut.step(1200 + t, false, true, chat::add);
            if (!seenBlack && alpha == 255) seenBlack = true;
            if (!seenBlack) {
                h.assertTrue(chat.isEmpty(), "Not shown before full black");
            } else {
                h.assertTrue(chat.size() == 1 && chat.getFirst() == line, "Delivered exactly once at full black");
            }
        }
        h.assertTrue(seenBlack && cut.step(2800, false, true, chat::add) < 0 && chat.size() == 1,
                "Terminal step never duplicates narration");

        // Lag spike skipping [400, 1100] still delivers once past peak.
        var lagged = new ArrayList<Component>();
        var lagCut = new MigurdRest.Cut(new MigurdRest.Fade(1000, false), line);
        h.assertTrue(lagCut.step(1300, false, true, lagged::add) < 255 && lagged.isEmpty(), "Held before peak");
        h.assertTrue(lagCut.step(2180, false, true, lagged::add) > 0 && lagged.size() == 1,
                "Delivered after frame spike skips peak hold");

        // Mid-fade interruption (e.g. hideGui, new screen, ineligible) flushes immediately once.
        var aborted = new ArrayList<Component>();
        var abortCut = new MigurdRest.Cut(new MigurdRest.Fade(1000, false), line);
        h.assertTrue(abortCut.step(1150, false, true, aborted::add) > 0 && aborted.isEmpty(), "Held mid-rise");
        h.assertTrue(abortCut.step(1200, false, false, aborted::add) < 0 && aborted.size() == 1,
                "Flushed immediately when cut is interrupted");
        abortCut.flush(aborted::add);
        h.assertTrue(aborted.size() == 1, "Repeat flush never duplicates");

        // Waiting timeout, new screen during fade, or clock reversal also flush immediately.
        var timedOut = new ArrayList<Component>();
        var timeoutCut = new MigurdRest.Cut(new MigurdRest.Fade(1, true), line);
        h.assertTrue(timeoutCut.step(1201, true, true, timedOut::add) < 0 && timedOut.size() == 1,
                "Flushed on waiting timeout");

        var covered = new ArrayList<Component>();
        var coverCut = new MigurdRest.Cut(new MigurdRest.Fade(1, false), line);
        h.assertTrue(coverCut.step(200, true, true, covered::add) < 0 && covered.size() == 1,
                "Flushed when a screen interrupts fade");

        var reversed = new ArrayList<Component>();
        var reverseCut = new MigurdRest.Cut(new MigurdRest.Fade(55, false), line);
        h.assertTrue(reverseCut.step(54, false, true, reversed::add) < 0 && reversed.size() == 1,
                "Flushed on clock reversal");

        h.succeed();
    }

    private static NpcDialoguePayload notice(UUID id, Component name, List<Component> pages) {
        return new NpcDialoguePayload(Mode.NARRATION, id, 0, Level.OVERWORLD.location(), -1, NONE, name, pages, List.of());
    }

    private MigurdRestGameTests() {}
}
