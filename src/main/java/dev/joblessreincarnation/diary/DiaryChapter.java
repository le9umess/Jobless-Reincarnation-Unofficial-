package dev.joblessreincarnation.diary;

import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;

/** Book and journal use the same chapter id and translation keys. */
public final class DiaryChapter {
    public static final String TURNING_POINT_PAGE = "tp1";
    private static final String TP1 = "diary.jobless_reincarnation.tp1.";
    public static final String SYNCED_NOTE = TP1 + "synced_note";
    public static final String PERSONAL_BODY = TP1 + "body";
    public static final String REVIEW_BUTTON = TP1 + "review_button";
    public static final String REVIEW_BODY = TP1 + "review_body";

    public static boolean offersReview(Page page) {
        return page.id().equals(TURNING_POINT_PAGE) && page.bodyKeys().contains(SYNCED_NOTE);
    }

    private DiaryChapter() {}
}
