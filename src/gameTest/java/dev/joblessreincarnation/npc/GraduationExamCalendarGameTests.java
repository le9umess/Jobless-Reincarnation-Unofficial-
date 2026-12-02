package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.GraduationExamData.Stage;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Explicit Overworld times exercise jumps and rollbacks without changing the shared GameTest clock. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationExamCalendarGameTests {
    private static GraduationExamData reload(GameTestHelper h, GraduationExamData calendar) {
        var registries = h.getLevel().registryAccess();
        return GraduationExamData.load(calendar.save(new CompoundTag(), registries), registries);
    }

    private static void book(GameTestHelper h, GraduationExamData calendar, UUID player, long now) {
        h.assertTrue(calendar.inviteOnce(player), "The qualified student receives the initial invitation");
        h.assertTrue(calendar.accept(player, calendar.entry(player).revision(), now), "The student reserves a morning");
    }

    @GameTest(template = "empty")
    public static void unansweredInviteCanReopenAfterDisconnect(GameTestHelper h) {
        var calendar = GraduationExamData.load(new CompoundTag(), h.getLevel().registryAccess());
        UUID student = UUID.randomUUID();
        h.assertTrue(calendar.entry(student).stage() == Stage.UNSEEN, "An old save starts unseen");
        h.assertFalse(calendar.reinvite(student, 0), "The journal cannot create the first invitation");
        h.assertFalse(calendar.accept(student, 0, 0), "A forged accept before the first invitation does nothing");
        h.assertTrue(calendar.inviteOnce(student), "First contact records the invitation");
        long first = calendar.entry(student).revision();
        calendar = reload(h, calendar);
        h.assertFalse(calendar.inviteOnce(student), "Rejoining does not automatically open a second invitation");
        h.assertTrue(calendar.entry(student).stage() == Stage.INVITED, "The unanswered invitation is recoverable");
        h.assertTrue(calendar.reinvite(student, first), "The journal can reopen that invitation");
        long second = calendar.entry(student).revision();
        h.assertFalse(calendar.postpone(student, first), "An old screen closing cannot dismiss the reopened screen");
        h.assertTrue(calendar.postpone(student, second), "The current screen can defer the decision");
        h.assertFalse(calendar.postpone(student, second), "Duplicate dismissal has no effect");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.entry(student).stage() == Stage.POSTPONED, "The deferred decision survives a save");
        h.assertFalse(calendar.inviteOnce(student), "Deferring does not reset the initial invitation");
        h.assertTrue(calendar.accept(student, calendar.entry(student).revision(), 0), "The journal can take up a deferred offer");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void sameTickReservationsCancellationAndStaleReceipts(GameTestHelper h) {
        var calendar = new GraduationExamData();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        long now = 23_999;
        book(h, calendar, a, now);
        long original = calendar.entry(a).revision();
        book(h, calendar, b, now);
        h.assertTrue(calendar.entry(a).day() == 1 && calendar.entry(b).day() == 2,
                "Two decisions on the same tick reserve different mornings, starting tomorrow");
        h.assertFalse(calendar.accept(a, original, now), "One student cannot hold two reservations");
        h.assertTrue(calendar.cancel(a, original, now), "The original booking can be cancelled");
        h.assertTrue(calendar.entry(b).day() == 2, "A cancellation leaves the other student's date fixed");
        book(h, calendar, c, now);
        h.assertTrue(calendar.entry(c).day() == 1, "The next student gets the freed morning");
        h.assertTrue(calendar.accept(a, calendar.entry(a).revision(), now), "The first student can rebook");
        h.assertTrue(calendar.entry(a).day() == 3, "The new booking follows the two occupied mornings");
        calendar = reload(h, calendar);
        h.assertFalse(calendar.cancel(a, original, now), "A delayed original cancellation cannot cancel the new date");
        h.assertTrue(c.equals(calendar.ownerInWindow(24_000)), "Only the new student owns the first morning");
        h.assertTrue(b.equals(calendar.ownerInWindow(48_000)), "The second student's date survives reconciliation");
        h.assertTrue(a.equals(calendar.ownerInWindow(72_000)), "The first student's later date survives reloading");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void meetRequiresOwnerInWindowAndTeacherAtGate(GameTestHelper h) {
        var calendar = new GraduationExamData();
        UUID student = UUID.randomUUID(), spectator = UUID.randomUUID();
        book(h, calendar, student, 100);
        h.assertTrue(calendar.ownerInWindow(23_999) == null, "There is no appointment before dawn");
        h.assertFalse(calendar.markTeacherArrived(student, 23_999), "Yesterday cannot certify arrival");
        h.assertFalse(calendar.meet(student, 23_999, true), "Being at the gate the previous day cannot complete the appointment");
        h.assertTrue(student.equals(calendar.ownerInWindow(24_000)), "Tick zero is in the new morning");
        h.assertFalse(calendar.markTeacherArrived(spectator, 24_000), "Another student's appointment cannot record arrival");
        h.assertFalse(calendar.meet(student, 24_000, false), "The scheduled player cannot meet an absent teacher");
        h.assertTrue(calendar.markTeacherArrived(student, 24_000), "Arrival is recorded for the owner's morning");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.entry(student).teacherArrived(), "The physical arrival survives saving and reloading");
        h.assertFalse(calendar.markTeacherArrived(student, 24_001), "Staying at the gate does not repeat arrival feedback");
        h.assertFalse(calendar.meet(spectator, 26_999, true), "A spectator cannot finish the owner's appointment");
        h.assertFalse(calendar.meet(student, 26_999, false), "The teacher must still be at the gate when clicked");
        h.assertTrue(calendar.meet(student, 26_999, true), "The owner's gate interaction succeeds at tick 2999");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.entry(student).stage() == Stage.MET && calendar.entry(student).day() == 1,
                "Completion and its exact date survive restarting");
        h.assertFalse(calendar.meet(student, 24_000, true), "Rolling back to the same morning cannot repeat the meeting");
        h.assertFalse(calendar.accept(student, calendar.entry(student).revision(), 0), "A completed student cannot rebook");
        book(h, calendar, spectator, 0);
        h.assertTrue(calendar.entry(spectator).day() == 2, "The one completed meeting still occupies its historical date");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void expiryRemembersLoadedAndUnloadedTeacher(GameTestHelper h) {
        var calendar = new GraduationExamData();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        book(h, calendar, a, 0);
        book(h, calendar, b, 0);
        book(h, calendar, c, 0);
        calendar.markTeacherArrived(a, 24_000);
        calendar = reload(h, calendar);
        h.assertFalse(calendar.meet(a, 27_000, true), "Tick 3000 is already outside the window");
        h.assertTrue(calendar.entry(a).stage() == Stage.LAPSED, "The teacher actually arrived before A's window ended");
        h.assertTrue(calendar.entry(b).stage() == Stage.BOOKED && calendar.entry(b).day() == 2,
                "A's expiry leaves B's future date unchanged");
        // No teacher entity ticks or online players while the clock advances several days.
        calendar.reconcile(7 * 24_000);
        h.assertTrue(calendar.entry(b).stage() == Stage.TEACHER_LATE && calendar.entry(c).stage() == Stage.TEACHER_LATE,
                "All skipped mornings with no physical arrival are recorded as teacher late");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.takeExpiryNotice(b) == Stage.TEACHER_LATE, "The missed teacher notice is kept for B's login");
        h.assertTrue(calendar.takeExpiryNotice(b) == null, "Reopening the journal does not repeat the notice");
        h.assertTrue(calendar.takeExpiryNotice(a) == Stage.LAPSED, "B did not consume A's distinct notice");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.takeExpiryNotice(a) == null && calendar.takeExpiryNotice(b) == null,
                "Delivered notices stay delivered across a restart");
        h.assertTrue(calendar.takeExpiryNotice(c) == Stage.TEACHER_LATE, "C's undelivered notice survives the same restart");
        h.assertTrue(calendar.ownerInWindow(48_000) == null && !calendar.meet(b, 48_000, true),
                "Rewinding to B's skipped morning cannot revive the expired appointment");
        h.assertTrue(calendar.accept(b, calendar.entry(b).revision(), 48_000), "A missed appointment permits a fresh booking");
        h.assertTrue(calendar.entry(b).day() == 3, "The new appointment uses the first free morning after the actual day");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void confirmedTeacherDepartureReleasesBookingsUntilHerReturn(GameTestHelper h) {
        var calendar = new GraduationExamData();
        var registries = h.getLevel().registryAccess();
        CompoundTag previousSave = calendar.save(new CompoundTag(), registries);
        previousSave.remove("teacher_missing");
        calendar = GraduationExamData.load(previousSave, registries);
        h.assertFalse(calendar.teacherMissing(), "An older calendar contains no confirmed teacher departure");
        UUID graduate = UUID.randomUUID(), due = UUID.randomUUID(), later = UUID.randomUUID();
        UUID invited = UUID.randomUUID(), newcomer = UUID.randomUUID();
        book(h, calendar, graduate, 0);
        book(h, calendar, due, 0);
        book(h, calendar, later, 0);
        h.assertTrue(calendar.meet(graduate, 24_000, true), "One student has already met the teacher");
        h.assertTrue(calendar.markTeacherArrived(due, 48_000), "The teacher reaches the gate on the second morning");
        calendar.inviteOnce(invited);
        var history = calendar.entry(graduate);
        var invitation = calendar.entry(invited);

        calendar.teacherLeft();
        h.assertTrue(calendar.teacherMissing() && calendar.ownerInWindow(48_000) == null,
                "Confirmed departure immediately releases the current morning");
        for (UUID owner : new UUID[]{due, later}) {
            h.assertTrue(calendar.entry(owner).stage() == Stage.TEACHER_LATE,
                    "The teacher leaving cancels each outstanding reservation, including future dates");
        }
        h.assertTrue(calendar.entry(graduate).equals(history) && calendar.entry(invited).equals(invitation),
                "Earlier completion and outstanding invitation history are preserved");
        h.assertFalse(calendar.inviteOnce(newcomer), "Missing teacher cannot consume a first invitation");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.teacherMissing(), "Restarting preserves the confirmed absence");
        h.assertFalse(calendar.accept(invited, invitation.revision(), 48_000), "A previously sent invitation cannot book the missing teacher");
        h.assertFalse(calendar.reinvite(invited, invitation.revision()), "The journal cannot reopen the absent teacher's invitation");
        h.assertTrue(calendar.takeExpiryNotice(due) == Stage.TEACHER_LATE, "The released owner's private notice survives a restart");
        long revision = calendar.entry(due).revision();
        calendar.teacherLeft();
        h.assertTrue(calendar.takeExpiryNotice(due) == null && calendar.entry(due).revision() == revision,
                "A duplicate removal cannot repeat a notice or change the revision");

        calendar.teacherReturned();
        calendar = reload(h, calendar);
        h.assertFalse(calendar.teacherMissing(), "The verified return remains known after restarting");
        h.assertTrue(calendar.takeExpiryNotice(later) == Stage.TEACHER_LATE, "Returning preserves an undelivered private notice");
        h.assertTrue(calendar.accept(due, revision, 48_000) && calendar.entry(due).day() == 3,
                "A released student may reserve the first free morning after the teacher returns");
        h.assertTrue(calendar.inviteOnce(newcomer), "A student first seen during the absence can still receive the first invitation");
        h.assertTrue(calendar.entry(graduate).equals(history) && calendar.entry(later).stage() == Stage.TEACHER_LATE,
                "A return does not reopen completed meetings or silently restore cancelled appointments");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void travelStartsBeforeDawnAndEndsAtTheCloseOfTheMetMorning(GameTestHelper h) {
        var calendar = new GraduationExamData();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        book(h, calendar, first, 100);
        book(h, calendar, second, 100);
        h.assertFalse(calendar.journeyShouldTravel(21_999), "The teacher stays home until tick 22000");
        h.assertTrue(calendar.journeyShouldTravel(22_000) && calendar.journeyShouldTravel(23_999),
                "The first student's reservation sends the teacher out during the final 2000 night ticks");
        h.assertTrue(calendar.ownerInWindow(23_999) == null && !calendar.markTeacherArrived(first, 23_999)
                        && !calendar.meet(first, 23_999, true),
                "Arriving before dawn cannot open or fulfill tomorrow's appointment");
        h.assertTrue(calendar.journeyShouldTravel(24_000) && first.equals(calendar.ownerInWindow(24_000)),
                "Dawn opens only the first student's meeting");
        h.assertTrue(calendar.meet(first, 24_000, true), "The owner can meet the teacher at dawn");
        calendar = reload(h, calendar);
        h.assertTrue(calendar.journeyShouldTravel(26_999) && calendar.ownerInWindow(26_999) == null,
                "After a restart the teacher stays through 2999, with no second meeting available");
        h.assertFalse(calendar.journeyShouldTravel(27_000), "At 3000 the teacher leaves even with another student booked for tomorrow");
        calendar = reload(h, calendar);
        h.assertFalse(calendar.journeyShouldTravel(24_001) || calendar.meet(first, 24_001, true),
                "Time rollback cannot revive the finished stay or meeting");
        h.assertTrue(calendar.entry(first).stage() == Stage.MET && calendar.entry(second).day() == 2,
                "The completion and the other student's date survive the clock changes");
        h.assertTrue(calendar.journeyShouldTravel(46_000), "The second student's appointment produces a separate departure");
        h.assertTrue(calendar.cancel(second, calendar.entry(second).revision(), 46_001), "The second student cancels after departure");
        h.assertFalse(calendar.journeyShouldTravel(46_002) || calendar.journeyShouldTravel(48_000),
                "Cancellation ends the journey and the teacher stays home the following morning");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void clockRewindNeedsAFreshPhysicalArrival(GameTestHelper h) {
        var calendar = new GraduationExamData();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        book(h, calendar, first, 0);
        book(h, calendar, second, 0);
        h.assertTrue(calendar.markTeacherArrived(first, 24_100), "The teacher was at the gate on the first timeline");
        calendar = reload(h, calendar);
        long revision = calendar.entry(first).revision();
        calendar.reconcile(23_999);
        calendar = reload(h, calendar);
        h.assertTrue(!calendar.entry(first).teacherArrived() && calendar.entry(first).revision() == revision,
                "Returning to the previous day durably clears the arrival without changing the appointment");
        h.assertFalse(calendar.journeyShouldTravel(27_000), "Skipping the entire replayed window ends the trip");
        h.assertTrue(calendar.takeExpiryNotice(first) == Stage.TEACHER_LATE,
                "An arrival from the discarded timeline cannot count against the absent student");
        h.assertTrue(calendar.markTeacherArrived(second, 48_500), "The second appointment has its own arrival");
        calendar.reconcile(46_000);
        h.assertTrue(calendar.journeyShouldTravel(46_000) && !calendar.entry(second).teacherArrived(),
                "Rewinding to the preceding night keeps the reservation and allows a fresh outward journey");
        h.assertTrue(calendar.markTeacherArrived(second, 50_999) && !calendar.markTeacherArrived(second, 50_999),
                "A real arrival on the replayed morning can announce once at tick 2999");
        h.assertFalse(calendar.meet(second, 51_000, true), "The second student's deadline is also exclusive");
        h.assertTrue(calendar.takeExpiryNotice(second) == Stage.LAPSED,
                "The new physical observation counts when the replayed window ends");
        h.assertTrue(calendar.ownerInWindow(48_000) == null && !calendar.journeyShouldTravel(46_000),
                "An expired booking cannot reappear in either the meeting or the travel window");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oldMeetingAndNewContinuationShareTheOneTeacherCalendar(GameTestHelper h) {
        UUID old = UUID.randomUUID(), next = UUID.randomUUID(), third = UUID.randomUUID();
        CompoundTag legacy = new CompoundTag(), met = new CompoundTag(), booked = new CompoundTag();
        legacy.putInt("format", 1);
        met.putUUID("player", old);
        met.putString("stage", "MET");
        met.putLong("day", 1);
        met.putLong("revision", 5);
        booked.putUUID("player", next);
        booked.putString("stage", "BOOKED");
        booked.putLong("day", 2);
        booked.putLong("revision", 3);
        ListTag players = new ListTag();
        players.add(met);
        players.add(booked);
        legacy.put("players", players);
        legacy.putLong("waiting_after_meeting_day", 1);
        var data = GraduationExamData.load(legacy, h.getLevel().registryAccess());
        h.assertTrue(data.readable() && !data.canDepart(old, 24_000), "A legacy waiting day cannot manufacture a departure permit");
        h.assertFalse(data.rebook(old, 4, 24_000), "A stale old journal cannot reserve another morning");
        h.assertTrue(data.rebook(old, 5, 24_000), "The older graduate may explicitly book a continuation");
        h.assertTrue(data.scheduledEntry(next).day() == 2 && data.scheduledEntry(old).day() == 3
                        && data.entry(old).stage() == Stage.MET && data.entry(old).day() == 1,
                "A continuation reserves the nearest free morning while preserving both original records");
        data = reload(h, data);
        h.assertFalse(data.consumeDeparture(old, 48_000) != 0 || data.meet(old, 48_000, true),
                "An old MET cannot use somebody else's morning even at the right gate");
        h.assertTrue(data.meet(next, 48_000, true) && data.meet(old, 72_000, true), "Each student receives their own meeting");
        data = reload(h, data);
        h.assertTrue(data.canDepart(old, 72_001) && !data.canDepart(next, 72_001), "Only the saved owner holds this morning's permit");
        h.assertTrue(data.entry(old).day() == 1, "The historical MET day survives a later meeting");
        data.reconcile(71_999);
        h.assertFalse(data.canDepart(old, 72_002), "Rewinding before the appointment and advancing again cannot revive the discarded permit");
        data.reconcile(75_000);
        book(h, data, third, 0);
        h.assertTrue(data.entry(third).day() == 4, "Rolling back cannot reuse any earlier completed morning, including the continuation");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void consumedDeparturesCannotReplayTheirFinalHealing(GameTestHelper h) {
        UUID owner = UUID.randomUUID(), spectator = UUID.randomUUID();
        var data = new GraduationExamData();
        book(h, data, owner, 0);
        h.assertTrue(data.meet(owner, 26_999, true), "The gate may record the first meeting at the last instant");
        h.assertTrue(data.consumeDeparture(owner, 27_000) == 0 && data.entry(owner).stage() == Stage.MET,
                "Missing the second click deadline preserves the first meeting without departure");
        h.assertTrue(data.rebook(owner, data.entry(owner).revision(), 27_000), "The student can book a later free morning");
        long bookedRevision = data.entry(owner).revision();
        h.assertTrue(data.cancel(owner, bookedRevision, 27_000) && data.rebook(owner, data.entry(owner).revision(), 27_000),
                "The renewed meeting can be cancelled and rebooked");
        h.assertFalse(data.cancel(owner, bookedRevision, 27_000), "An old CANCEL cannot release a replacement continuation");
        h.assertTrue(data.meet(owner, 48_000, true), "The later physical gate meeting issues a new permit");
        long firstToken = data.consumeDeparture(owner, 48_020);
        h.assertTrue(firstToken > 0 && data.consumeDeparture(owner, 48_021) == 0 && !data.journeyShouldTravel(48_021),
                "Accepting the handoff releases the gate goal and spends the permit exactly once");
        h.assertFalse(data.finishDemonstration(spectator, firstToken), "A spectator cannot complete the owner's attempt");
        data = reload(h, data);
        h.assertTrue(!data.canDepart(owner, 48_021) && !data.finishDemonstration(owner, firstToken)
                        && !data.demonstrationSeen(owner),
                "Restart during travel restores neither the consumed permit nor a final healing result");
        h.assertTrue(data.rebook(owner, data.entry(owner).revision(), 48_021) && data.meet(owner, 72_000, true),
                "A restarted interrupted trip may be scheduled again");
        long secondToken = data.consumeDeparture(owner, 72_020);
        data.endDeparture(owner, firstToken);
        h.assertTrue(secondToken > firstToken && !data.finishDemonstration(owner, firstToken),
                "A delayed completion from the previous trip cannot affect the current attempt");
        h.assertTrue(data.finishDemonstration(owner, secondToken) && !data.finishDemonstration(owner, secondToken),
                "The final healing commits the watched demonstration only once");
        data.endDeparture(owner, secondToken);
        data = reload(h, data);
        h.assertTrue(data.demonstrationSeen(owner) && !data.demonstrationSeen(spectator)
                        && !data.passed(owner) && !data.giftPending(owner) && data.entry(owner).day() == 1,
                "A reload after the demonstration preserves the first meeting and grants no graduation");
        h.assertTrue(data.rebook(owner, data.entry(owner).revision(), 72_021),
                "The returning student can book their own casting turn");
        data = reload(h, data);
        h.assertTrue(data.readable() && data.scheduledEntry(owner).day() == 4 && data.meet(owner, 96_000, true),
                "The saved follow-up meeting of a student who has seen the demonstration is valid");
        data = reload(h, data);
        long examToken = data.consumeDeparture(owner, 96_001);
        h.assertTrue(examToken > secondToken && data.demonstrationSeen(owner)
                        && !data.finishDemonstration(owner, examToken),
                "Their saved permit starts a fresh trip without recording a second demonstration");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unavailableTeacherKeepsAContinuationStudentsMeetingHistory(GameTestHelper h) {
        UUID owner = UUID.randomUUID(), later = UUID.randomUUID();
        var data = new GraduationExamData();
        book(h, data, owner, 0);
        data.meet(owner, 24_000, true);
        data.reconcile(27_000);
        h.assertTrue(data.rebook(owner, data.entry(owner).revision(), 27_000), "An existing graduate takes day two");
        book(h, data, later, 27_000);
        h.assertTrue(data.scheduledEntry(later).day() == 3, "Regular bookings share slots with a continuation");
        data.reconcile(51_000);
        data = reload(h, data);
        h.assertTrue(data.takeExpiryNotice(owner) == Stage.TEACHER_LATE && data.takeExpiryNotice(owner) == null
                        && data.entry(owner).stage() == Stage.MET && data.entry(owner).day() == 1,
                "Absence of the recovering teacher blames no graduate and produces one durable notice");
        h.assertTrue(data.scheduledEntry(later).stage() == Stage.BOOKED && data.scheduledEntry(later).day() == 3,
                "Another student's later booking survives the missed continuation unchanged");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void datesUseLongAndFloorDivision(GameTestHelper h) {
        var calendar = new GraduationExamData();
        long today = 3_000_000_000L;
        UUID student = UUID.randomUUID();
        book(h, calendar, student, today * 24_000 + 21_000);
        calendar = reload(h, calendar);
        h.assertTrue(calendar.entry(student).day() == 3_000_000_001L, "The saved date can exceed a signed int");
        h.assertTrue(student.equals(calendar.ownerInWindow(3_000_000_001L * 24_000)),
                "The day-to-owner index uses the original long date after loading");
        calendar = new GraduationExamData();
        book(h, calendar, student, -24_001);
        h.assertTrue(calendar.entry(student).day() == -1, "A negative partial day uses floor division");
        h.assertTrue(student.equals(calendar.ownerInWindow(-24_000)), "A negative day has a tick-zero window");
        h.assertTrue(calendar.ownerInWindow(-21_000) == null, "Floor modulus closes the window at tick 3000");
        h.succeed();
    }
}
