package dev.joblessreincarnation.client;

import dev.joblessreincarnation.network.CourseRecordsResponsePayload;

/** A course screen's last confirmed snapshot and its outstanding read, independent of window layout. */
final class CourseNotesSync {
    enum Poll { WAIT, REFRESH, RETRY }

    private CourseRecordsResponsePayload latest;
    private int nonce, age;
    private long nextActionAt;

    CourseRecordsResponsePayload latest() { return latest; }
    int nonce() { return nonce; }
    boolean overdue() { return nonce != 0 && age > 100; }

    void request(int id, boolean keepVisible) {
        nonce = id;
        age = 0;
        if (!keepVisible) latest = null;
    }

    boolean receive(CourseRecordsResponsePayload payload) {
        if (nonce == 0 || nonce != payload.nonce()) return false;
        latest = payload;
        nonce = age = 0;
        return true;
    }

    Poll tick() {
        age++;
        if (nonce != 0) {
            if (age > 200) age = 101;
            return age == 101 ? Poll.RETRY : Poll.WAIT;
        }
        // Daybreak, arrival and expiry can change the navigation row even while reading another course.
        int interval = latest == null ? 40 : switch (latest.graduation().stage()) {
            case BOOKED, WAIT_DAWN, AT_HOME, EN_ROUTE, DELAYED, AT_GATE, MET, EXCURSION, READY_TO_DEMO, DEMONSTRATING,
                    RETURNING, RETURNING_BOOKED, RETURNING_REBOOK -> 20;
            default -> latest.graduation().teacherReturning() ? 20 : 200;
        };
        return age >= interval ? Poll.REFRESH : Poll.WAIT;
    }

    boolean beginAction(long now) {
        if (overdue() || latest == null || guardingDoubleClick(now)) return false;
        guardAfterAction(now);
        return true;
    }

    boolean guardingDoubleClick(long now) { return now < nextActionAt; }

    void guardAfterAction(long now) {
        // A Windows double-click can span 500 ms, including across the journal and its invitation.
        nextActionAt = now + 600;
    }
}
