package dev.joblessreincarnation.client.graduation;

/**
 * Where the chant plate goes. The demonstration keeps its place. The examinee's plate takes one of three layouts,
 * the roomiest that fits between the crosshair and the dialogue strip: two lines below (the keep-holding line only
 * fades in and out), one line below with a short note beside the plate, or the plate alone with the seconds inside.
 * Within a layout it moves only with the screen, the status rows or the strip. It eases down over four ticks when
 * the strip gives room back and moves out of the strip's way at once.
 */
final class GraduationPlateLayout {
    /** The plate's own height, and where the lines below it start. */
    static final int PLATE_HEIGHT = 15, LINE_Y = 18, REMINDER_Y = 31;
    /** The least room above the dialogue strip, and from the middle of the screen down to the examinee's plate. */
    static final int STRIP_GAP = 2, CROSSHAIR_GAP = 9;
    /** From the plate to the short note beside it, and from that note to the edge of the screen. */
    private static final int NOTE_GAP = 4, SCREEN_EDGE = 2;
    private static final double SLIDE_TICKS = 4;
    /** A readout not drawn for longer than this starts again where it belongs. */
    private static final double STALE_TICKS = 5;

    /** The usual place above the status rows. */
    static int usual(int guiHeight, int statusHeight) {
        return guiHeight - Math.max(104, statusHeight + 54);
    }

    /**
     * The demonstration's plate while the strip shows: a two-line strip lifts it by the difference from a one-line
     * one, and if the line would still not end two pixels above the strip, it rises by the rest.
     */
    static int demonstration(int usual, int stripTop, int oneLineStripTop, int depth) {
        int y = usual - Math.max(0, oneLineStripTop - stripTop);
        y -= Math.max(0, y + depth - (stripTop - STRIP_GAP));
        return Math.max(5, y);
    }

    /** The examinee's layouts, roomiest first. */
    enum Tier {
        TWO_LINES, COMPACT, PLATE_ONLY;

        /** From the top of the plate to the bottom of the lowest thing under it. */
        int depth(int lineHeight) {
            return switch (this) {
                case TWO_LINES -> REMINDER_Y + lineHeight + 1;
                case COMPACT -> LINE_Y + lineHeight + 1;
                case PLATE_ONLY -> PLATE_HEIGHT;
            };
        }
    }

    /** The examinee's plate in its layout; a frame may draw it anywhere from highest down to lowest. */
    record Place(int y, Tier tier, int highest, int lowest) {}

    /**
     * stripTop is negative while no strip shows. The plate never comes closer than nine pixels below the middle of
     * the screen; if not even the plate alone can then clear the strip, the crosshair keeps its room.
     */
    static Place examinee(int guiHeight, int usual, int stripTop, int oneLineStripTop, int lineHeight) {
        int highest = guiHeight / 2 + CROSSHAIR_GAP;
        if (stripTop < 0) return new Place(Math.max(highest, usual), Tier.TWO_LINES, highest, Integer.MAX_VALUE);
        int preferred = usual - Math.max(0, oneLineStripTop - stripTop);
        for (Tier tier : Tier.values()) {
            // The lowest the plate may sit with this much under it and still end two pixels above the strip.
            int lowest = stripTop - STRIP_GAP - tier.depth(lineHeight);
            if (lowest >= highest) return new Place(Math.clamp(preferred, highest, lowest), tier, highest, lowest);
        }
        return new Place(highest, Tier.PLATE_ONLY, highest, highest);
    }

    /** Where the text of the note beside the plate starts, or -1 if the note would not fit on the screen. */
    static int noteX(int plateRight, int textWidth, int guiWidth) {
        // The note's backing reaches three pixels either side of its text.
        int x = plateRight + NOTE_GAP + 3;
        return x + textWidth + 3 <= guiWidth - SCREEN_EDGE ? x : -1;
    }

    /**
     * The examinee's plate from frame to frame. When a change of strip gives it room it eases down over four
     * ticks; when the strip pushes in it moves at once, and every other change jumps too.
     */
    static final class Slide {
        private double start, seen = Double.NEGATIVE_INFINITY;
        private float from;
        private int target, strip;

        int y(Place place, int stripTop, double now) {
            int next = place.y();
            if (Math.abs(now - seen) > STALE_TICKS) {
                from = target = next;
                start = now - SLIDE_TICKS;
            } else if (next != target) {
                float shown = at(now);
                boolean easing = stripTop != strip && next > shown;
                from = easing ? shown : next;
                start = easing ? now : now - SLIDE_TICKS;
                target = next;
            }
            strip = stripTop;
            seen = now;
            // Whatever the easing, no frame goes into the strip or the crosshair's room.
            return Math.clamp(Math.round(at(now)), place.highest(), place.lowest());
        }

        private float at(double now) {
            float t = (float) Math.clamp((now - start) / SLIDE_TICKS, 0, 1);
            return from + (target - from) * t * t * (3 - 2 * t);
        }
    }

    private GraduationPlateLayout() {}
}
