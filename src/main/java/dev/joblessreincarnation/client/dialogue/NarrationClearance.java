package dev.joblessreincarnation.client.dialogue;

/** Pixel positions in GUI units. The speaker medallion protrudes two units above the strip. */
final class NarrationClearance {
    private static final int ITEM_GAP = 17;
    private static final int HINT_GAP = ITEM_GAP + 14;

    static int lift(int stripHeightFromBottom, int statusHeight, boolean creative, boolean hint) {
        if (stripHeightFromBottom <= 0) return 0;
        // NeoForge Gui.renderSelectedItemName and Gui.renderOverlayMessage already move with
        // armor, breath and vehicle hearts. Offset their actual line tops only as far as needed.
        int nativeTop = hint ? Math.max(statusHeight + 9, 68) + 4
                : Math.max(statusHeight, 59) - (creative ? 14 : 0);
        return Math.max(0, stripHeightFromBottom + (hint ? HINT_GAP : ITEM_GAP) - nativeTop);
    }

    private NarrationClearance() {}
}
