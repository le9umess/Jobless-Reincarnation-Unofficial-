package dev.joblessreincarnation.client.roa;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;

/**
 * Pure integer layout for the top-center route guidance plate ({@link RoaWaypointClient}).
 * Kept free of Minecraft client classes so headless checks and dedicated GameTest servers can verify it directly.
 */
public final class RoaWaypointHudLayout {
    public static final int SINGLE_LINE_HEIGHT = 18;
    public static final int TWO_LINE_HEIGHT = 29;
    /** Horizontal chrome for a 2-line plate: 8 px left pad + 10 px diamond jewel + 8 px right pad. */
    public static final int TWO_LINE_CHROME_W = 26;
    public static final int MIN_TWO_LINE_TEXT_W = 60;
    /** Crosshair keepout half-extent around {@code (guiW / 2, guiH / 2)}. */
    static final int CROSSHAIR_MARGIN = 10;

    public record Placement(int x, int y, boolean wrapped, int plateW, int plateH) {
        public Placement(int x, int y) {
            this(x, y, false, 0, SINGLE_LINE_HEIGHT);
        }
    }

    /**
     * Monotonically latches the open spell panel's right edge while the panel stays open so casting spells
     * (whose hint/chant lines widen and narrow the panel) does not cause the route plate to jump back and forth.
     * Resets immediately on the exact frame the panel closes (staff put away), or when {@code guiW} changes.
     */
    public static final class RightEdgeLatch {
        private int lastGuiW = -1;
        private int latchedRight = 0;

        public int[] apply(int guiW, int[] panelBox) {
            if (panelBox == null) {
                latchedRight = 0;
                lastGuiW = guiW;
                return null;
            }
            if (guiW != lastGuiW) {
                latchedRight = panelBox[2];
                lastGuiW = guiW;
            } else {
                latchedRight = Math.max(latchedRight, panelBox[2]);
            }
            int effectiveRight = Math.min(latchedRight, Math.max(panelBox[2], guiW - 10));
            return new int[] {panelBox[0], panelBox[1], effectiveRight, panelBox[3]};
        }

        public void reset() {
            lastGuiW = -1;
            latchedRight = 0;
        }
    }

    /** Returns the bounding union of two exclusive {left, top, right, bottom} boxes (null-safe). */
    public static int[] unionBoxes(int[] a, int[] b) {
        if (a == null && b == null) return null;
        if (a == null) return b.clone();
        if (b == null) return a.clone();
        return new int[] {
                Math.min(a[0], b[0]), Math.min(a[1], b[1]),
                Math.max(a[2], b[2]), Math.max(a[3], b[3])
        };
    }

    /**
     * Computes the single-line route plate width from the screen width and measured text widths.
     * Matches {@code RoaWaypointClient.renderHud} so clearance placement never shortens the displayed text.
     */
    public static int plateWidth(int guiW, int labelW, int distW) {
        int maxPlateW = Math.min(290, Math.max(120, guiW - 24));
        int chromeW = 28 + distW;
        return Math.min(maxPlateW, Math.max(112, labelW + chromeW));
    }

    /**
     * Available horizontal room to the right of the primary top-left obstacle ({@code keepClear} or {@code idleCorner}),
     * leaving 6 px gap from the obstacle and 4 px margin from the right screen edge.
     */
    public static int besideRoom(int guiW, int[] keepClear, int[] idleCorner) {
        int[] primary = keepClear != null ? keepClear : idleCorner;
        if (primary == null) return 0;
        return Math.max(0, (guiW - 4) - (primary[2] + 6));
    }

    /**
     * Finds the best direct character split index (exclusive end of line 1, keeping clause punctuation at the end of
     * line 1) where line 1 and {@code (line 2 + distW)} independently fit within {@code maxTextW}. Avoiding symmetric
     * single-width {@code splitLines} prevents chopping CJK words when the second clause is longer than the first.
     * Major clause marks ({@code ，：；,:;}) take precedence over enumeration marks ({@code 、}). Returns {@code -1}
     * if no punctuation split fits.
     */
    public static int findPunctuationSplit(String rawLabel, int distW, int maxTextW, IntBinaryOperator rangeWidth) {
        if (rawLabel == null || rawLabel.length() < 2) return -1;
        int len = rawLabel.length();
        int bestIdx = -1;
        int bestTier = Integer.MAX_VALUE;
        int bestBalance = Integer.MAX_VALUE;
        for (int i = 0; i < len - 1; i++) {
            char ch = rawLabel.charAt(i);
            int tier;
            if (ch == '\uFF0C' || ch == '\uFF1A' || ch == '\uFF1B' || ch == ',' || ch == ':' || ch == ';') {
                tier = 0;
            } else if (ch == '\u3001') {
                tier = 1;
            } else {
                continue;
            }
            int l1End = i + 1;
            int l2Start = l1End;
            while (l2Start < len && rawLabel.charAt(l2Start) == ' ') l2Start++;
            if (l2Start >= len) continue;
            int w1 = rangeWidth.applyAsInt(0, l1End);
            int w2 = rangeWidth.applyAsInt(l2Start, len);
            if (w1 <= 0 || w2 <= 0 || w1 > maxTextW || w2 + distW > maxTextW) continue;
            int balance = Math.abs(w1 - (w2 + distW));
            if (tier < bestTier || (tier == bestTier && balance < bestBalance)) {
                bestTier = tier;
                bestBalance = balance;
                bestIdx = l1End;
            }
        }
        return bestIdx;
    }

    /**
     * Produces ordered candidate line-1 wrap widths for width-based fallback when {@link #findPunctuationSplit}
     * finds no direct punctuation split that fits within {@code maxTextW}.
     */
    public static int[] candidateWrapWidths(String rawLabel, int labelW, int distW, int maxTextW,
                                            IntUnaryOperator prefixWidth) {
        List<Integer> list = new ArrayList<>(8);
        if (rawLabel != null && !rawLabel.isEmpty()) {
            int len = rawLabel.length();
            for (int i = 0; i < len - 1; i++) {
                char ch = rawLabel.charAt(i);
                if (ch == '\uFF0C' || ch == '\uFF1A' || ch == '\uFF1B' || ch == '\u3001'
                        || ch == ',' || ch == ':' || ch == ';') {
                    int pw = prefixWidth.applyAsInt(i + 1);
                    if (pw >= 40 && pw <= maxTextW) {
                        addUnique(list, pw);
                    }
                }
            }
        }
        int ideal = Math.min(maxTextW, Math.max(48, (labelW + distW + 1) / 2 + 12));
        addUnique(list, ideal);
        addUnique(list, Math.min(maxTextW, ideal + 14));
        addUnique(list, Math.max(40, Math.min(maxTextW, ideal - 12)));
        addUnique(list, maxTextW);
        if (maxTextW - distW >= 40) {
            addUnique(list, maxTextW - distW);
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static void addUnique(List<Integer> list, int v) {
        if (v > 0 && !list.contains(v)) list.add(v);
    }

    /** Convenience overload when no two-line beside-panel candidate is available. */
    public static Placement place(int guiW, int guiH, int plateW, int plateH, int vanillaBossBottom,
                                  int[] keepClear, int[] idleCorner, int[] toastBox, List<int[]> customBossBoxes) {
        return place(guiW, guiH, plateW, plateH, 0, TWO_LINE_HEIGHT,
                vanillaBossBottom, keepClear, idleCorner, toastBox, customBossBoxes);
    }

    /**
     * Places the route plate without dropping characters.
     * <ol>
     *   <li>When centered placement clears top-left obstacles ({@code keepClear} or narrow-screen {@code idleCorner}),
     *       stays horizontally centered as a single line.</li>
     *   <li>When centered placement collides with the top-left obstacle, first tries shifting single-line right to
     *       {@code obstacle[2] + 6} inside {@code guiW - 4} above the obstacle's bottom.</li>
     *   <li>If single-line does not fit to the right, and a 2-line wrapped plate ({@code twoLinePlateW > 0}) fits in
     *       that top-right band above the obstacle's bottom and clear of the crosshair, keeps it at the top beside the
     *       panel so walking with a staff never blocks the center view.</li>
     *   <li>Only when neither 1-line nor 2-line fits beside the obstacle does it drop below {@code obstacle[3] + 3}
     *       centered as a single line.</li>
     * </ol>
     * All positions avoid vanilla boss bars, diary toast, custom boss bars (medallion rim included), and the crosshair
     * keepout ({@code guiH / 2 +/- 10 px}, 1 px outer shadow included).
     */
    public static Placement place(int guiW, int guiH, int plateW, int plateH, int twoLinePlateW, int twoLinePlateH,
                                  int vanillaBossBottom, int[] keepClear, int[] idleCorner,
                                  int[] toastBox, List<int[]> customBossBoxes) {
        int centerX = (guiW - plateW) / 2;
        int baseY = vanillaBossBottom > 0 ? vanillaBossBottom + 5 : 6;
        int rightLimit = guiW - 4;
        List<int[]> bosses = customBossBoxes == null ? List.of() : customBossBoxes;

        int[] primary = keepClear != null ? keepClear : idleCorner;
        int[] secondary = (keepClear != null && idleCorner != null) ? idleCorner : null;

        if (primary == null || !overlaps(centerX, baseY, plateW, plateH, primary, 2, 2, 2)) {
            int y = clearOthers(guiW, guiH, centerX, baseY, plateW, plateH, secondary, toastBox, bosses);
            if (primary != null && overlaps(centerX, y, plateW, plateH, primary, 2, 2, 2)) {
                Placement beside = tryBeside(guiW, guiH, baseY, rightLimit, plateW, plateH, twoLinePlateW, twoLinePlateH,
                        primary, secondary, toastBox, bosses);
                if (beside != null) return beside;
                y = clearOthers(guiW, guiH, centerX, Math.max(y, primary[3] + 3), plateW, plateH, secondary, toastBox, bosses);
            }
            return new Placement(centerX, y, false, plateW, plateH);
        }

        Placement beside = tryBeside(guiW, guiH, baseY, rightLimit, plateW, plateH, twoLinePlateW, twoLinePlateH,
                primary, secondary, toastBox, bosses);
        if (beside != null) return beside;

        int belowY = clearOthers(guiW, guiH, centerX, Math.max(baseY, primary[3] + 3), plateW, plateH, secondary, toastBox, bosses);
        return new Placement(centerX, belowY, false, plateW, plateH);
    }

    private static Placement tryBeside(int guiW, int guiH, int baseY, int rightLimit,
                                       int plateW, int plateH, int twoLinePlateW, int twoLinePlateH,
                                       int[] primary, int[] secondary, int[] toastBox, List<int[]> bosses) {
        int shiftedX = primary[2] + 6;
        if (shiftedX + plateW <= rightLimit) {
            int sy = clearOthers(guiW, guiH, shiftedX, baseY, plateW, plateH, secondary, toastBox, bosses);
            if (sy < primary[3] + 3 && !overlaps(shiftedX, sy, plateW, plateH, primary, 2, 2, 2)) {
                return new Placement(shiftedX, sy, false, plateW, plateH);
            }
        }
        if (twoLinePlateW > 0 && shiftedX + twoLinePlateW <= rightLimit) {
            int sy2 = clearOthers(guiW, guiH, shiftedX, baseY, twoLinePlateW, twoLinePlateH, secondary, toastBox, bosses);
            if (sy2 < primary[3] + 3 && !overlaps(shiftedX, sy2, twoLinePlateW, twoLinePlateH, primary, 2, 2, 2)) {
                return new Placement(shiftedX, sy2, true, twoLinePlateW, twoLinePlateH);
            }
        }
        return null;
    }

    private static int clearOthers(int guiW, int guiH, int x, int startY, int w, int h,
                                   int[] extraBox, int[] toastBox, List<int[]> customBossBoxes) {
        int y = startY;
        int cx = guiW / 2, cy = guiH / 2;
        for (int pass = 0; pass < 16; pass++) {
            boolean moved = false;
            if (extraBox != null && overlaps(x, y, w, h, extraBox, 2, 2, 2)) {
                y = Math.max(y, extraBox[3] + 3);
                moved = true;
            }
            if (toastBox != null && overlaps(x, y, w, h, toastBox, 2, 2, 4)) {
                y = Math.max(y, toastBox[3] + 4);
                moved = true;
            }
            for (int[] box : customBossBoxes) {
                if (box != null && overlaps(x, y, w, h, box, 2, 2, 3)) {
                    y = Math.max(y, box[3] + 3);
                    moved = true;
                }
            }
            if (hitsCrosshair(x, y, w, h, cx, cy)) {
                y = Math.max(y, cy + CROSSHAIR_MARGIN);
                moved = true;
            }
            if (!moved) break;
        }
        return y;
    }

    static boolean hitsCrosshair(int x, int y, int w, int h, int cx, int cy) {
        return x - 1 < cx + CROSSHAIR_MARGIN && x + w + 1 > cx - CROSSHAIR_MARGIN
                && y < cy + CROSSHAIR_MARGIN && y + h + 1 > cy - CROSSHAIR_MARGIN;
    }

    static boolean overlaps(int x, int y, int w, int h, int[] box, int padX, int padTop, int padBottom) {
        return x < box[2] + padX && x + w > box[0] - padX
                && y < box[3] + padBottom && y + h > box[1] - padTop;
    }

    private RoaWaypointHudLayout() {}
}
