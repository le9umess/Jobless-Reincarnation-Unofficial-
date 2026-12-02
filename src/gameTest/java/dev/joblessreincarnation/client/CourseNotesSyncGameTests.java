package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.CourseNotesSync.Poll;
import dev.joblessreincarnation.network.CourseRecordsResponsePayload;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.npc.GraduationView.Stage;
import dev.joblessreincarnation.training.CourseRecordSnapshot;
import dev.joblessreincarnation.training.CourseRecordSnapshot.Course;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CourseNotesSyncGameTests {
    private static CourseRecordSnapshot blank(Course course) {
        return new CourseRecordSnapshot(course, 0, 0, 1, 0, 1, false, false);
    }

    private static CourseRecordsResponsePayload page(int nonce, Stage stage) {
        return new CourseRecordsResponsePayload(nonce, blank(Course.WATER_BOLT), blank(Course.FIRE_BALL),
                blank(Course.SWORD), blank(Course.ICICLE_FIELD), new GraduationView(stage, nonce, 51_000, 50_999));
    }

    @GameTest(template = "empty")
    public static void lateJournalReplySurvivesTimeoutButSupersededReplyCannotReplaceIt(GameTestHelper h) {
        var sync = new CourseNotesSync();
        var confirmed = page(11, Stage.BOOKED);
        sync.request(11, false);
        h.assertTrue(sync.receive(confirmed), "The initial matching journal response is accepted");
        sync.request(12, true);
        for (int tick = 1; tick <= 100; tick++) {
            h.assertTrue(sync.tick() == Poll.WAIT, "Wait for the outstanding response through tick 100");
        }
        h.assertTrue(sync.tick() == Poll.RETRY && sync.nonce() == 12 && sync.overdue() && sync.latest() == confirmed,
                "Timeout requests a retry under the same nonce while retaining the last confirmed page");
        h.assertFalse(sync.beginAction(10_000), "Stale information remains readable but cannot authorize an action");
        for (int tick = 0; tick < 3; tick++) {
            h.assertTrue(sync.tick() == Poll.WAIT, "Timeout cannot cause a new network request every tick");
        }
        var late = page(12, Stage.AT_GATE);
        h.assertTrue(sync.receive(late) && !sync.overdue() && sync.latest() == late && sync.nonce() == 0,
                "A delayed reply remains valid even after a retry has been requested");
        h.assertFalse(sync.receive(page(12, Stage.BOOKED)), "A duplicate reply after completion is ignored");
        sync.request(13, true);
        sync.request(14, false);
        h.assertTrue(sync.latest() == null && !sync.receive(page(13, Stage.TEACHER_LATE)) && sync.nonce() == 14,
                "An obsolete request cannot repopulate a newly opened page");
        h.assertTrue(sync.receive(page(14, Stage.MET)) && sync.latest().graduation().stage() == Stage.MET,
                "Only the current read supplies a new confirmed page");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journalPollsActiveAppointmentsOnEveryCoursePage(GameTestHelper h) {
        var sync = new CourseNotesSync();
        int id = 0;
        for (Stage stage : new Stage[]{Stage.BOOKED, Stage.WAIT_DAWN, Stage.AT_HOME, Stage.EN_ROUTE, Stage.DELAYED,
                Stage.AT_GATE, Stage.MET, Stage.EXCURSION, Stage.READY_TO_DEMO, Stage.DEMONSTRATING, Stage.RETURNING, Stage.RETURNING_BOOKED, Stage.RETURNING_REBOOK}) {
            sync.request(++id, true);
            sync.receive(page(id, stage));
            for (int tick = 1; tick < 20; tick++) {
                h.assertTrue(sync.tick() == Poll.WAIT, "Active appointment polling is bounded for " + stage);
            }
            h.assertTrue(sync.tick() == Poll.REFRESH, "A change to the navigation row is requested after twenty ticks for " + stage);
        }
        for (Stage stage : new Stage[]{Stage.READY, Stage.POSTPONED, Stage.MET_REBOOK, Stage.DEMONSTRATION_SEEN}) {
            sync.request(++id, true);
            sync.receive(page(id, stage));
            for (int tick = 1; tick < 200; tick++) {
                h.assertTrue(sync.tick() == Poll.WAIT, "A stable course state uses the slower polling interval");
            }
            h.assertTrue(sync.tick() == Poll.REFRESH, "Even a stable page eventually refreshes");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void returningNoticePreservesPersonalStageAndDawnFlag(GameTestHelper h) {
        for (Stage stage : new Stage[] {Stage.INVITED, Stage.POSTPONED, Stage.BOOKED, Stage.DEMONSTRATION_SEEN}) {
            for (boolean dawn : new boolean[] {false, true}) {
                for (boolean returning : new boolean[] {false, true}) {
                    var expected = new GraduationView(stage, 8, 3, 2, dawn, returning);
                    var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
                    try {
                        GraduationView.STREAM_CODEC.encode(buffer, expected);
                        h.assertTrue(expected.equals(GraduationView.STREAM_CODEC.decode(buffer))
                                        && buffer.readableBytes() == 0,
                                "Return notice, booked date, invitation choice and dawn remain independent");
                    } finally {
                        buffer.release();
                    }
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void acceptDoubleClickCannotImmediatelyCancelTheNewBooking(GameTestHelper h) {
        var sync = new CourseNotesSync();
        h.assertFalse(sync.beginAction(1_000), "A journal without a confirmed page cannot send an action");
        sync.request(1, false);
        sync.receive(page(1, Stage.POSTPONED));
        h.assertTrue(sync.beginAction(1_000), "The available offer can be accepted");
        sync.request(2, false);
        sync.receive(page(2, Stage.BOOKED));
        h.assertFalse(sync.beginAction(1_500), "The second click of a 500 ms double-click cannot cancel the new booking");
        h.assertTrue(sync.beginAction(1_600), "The same owner can deliberately cancel after the guard interval");
        sync.guardAfterAction(4_000); // The invitation was answered and returned to its journal.
        sync.request(3, false);
        h.assertTrue(sync.receive(page(3, Stage.POSTPONED)), "The journal has confirmed the answer");
        h.assertTrue(sync.guardingDoubleClick(4_500) && !sync.beginAction(4_500),
                "The second click on Another Time cannot become Accept at the same position in the journal");
        h.assertTrue(sync.beginAction(4_600), "A later deliberate journal action is available");
        h.succeed();
    }
}
