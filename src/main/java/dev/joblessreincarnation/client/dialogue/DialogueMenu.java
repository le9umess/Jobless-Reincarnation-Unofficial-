package dev.joblessreincarnation.client.dialogue;

/** Two complete adjacent rows share a fixed viewport, including when a translated answer wraps. */
final class DialogueMenu {
    static final int VISIBLE = 2, GAP = 2;
    private final int[] heights;
    final int height;
    private int selected, first;

    DialogueMenu(int... heights) {
        this.heights = heights;
        int tallest = 0;
        for (int i = 0; i < heights.length; i++) {
            int pair = heights[i] + (i == 0 ? 0 : heights[i - 1] + GAP);
            tallest = Math.max(tallest, pair);
        }
        height = tallest;
    }

    int selected() { return selected; }
    int panelHeight(int questionLines) {
        return Math.max(DialogueLayout.BASE_HEIGHT, 24 + questionLines * DialogueLayout.LINE + height);
    }
    int first() { return first; }
    int end() { return Math.min(first + VISIBLE, heights.length); }

    void select(int index) {
        if (heights.length == 0) return;
        selected = Math.clamp(index, 0, heights.length - 1);
        if (selected < first || selected >= end())
            first = Math.min(selected / VISIBLE * VISIBLE, Math.max(0, heights.length - VISIBLE));
    }

    int rowAt(double offsetY) {
        for (int i = first; i < end(); i++) {
            if (offsetY >= 0 && offsetY < heights[i]) return i;
            offsetY -= heights[i] + GAP;
        }
        return -1;
    }
}
