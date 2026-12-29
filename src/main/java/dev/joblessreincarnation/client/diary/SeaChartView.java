package dev.joblessreincarnation.client.diary;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.JournalText;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.network.SeaChart.Island;
import dev.joblessreincarnation.network.SeaChart.Seal;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

/**
 * Renders and handles interaction for the Sea Chart (left/narrow page) and Selected Island Detail (right/narrow page)
 * inside {@link DiaryBookScreen}. Pure layout and formatting helpers are package-private for headless unit testing.
 */
final class SeaChartView {
    private static final String ATLAS = "screen.jobless_reincarnation.diary.atlas.";
    private static final String SITE = ATLAS + "site.";
    private static final String DIR = ATLAS + "dir.";
    private static final String TERRAIN = ATLAS + "terrain.";
    private static final String ISLAND_TIP = "tooltip.jobless_reincarnation.island.";

    private static final int INK = DiaryPageView.INK;
    private static final int MUTED = DiaryPageView.MUTED;
    private static final int ACCENT = DiaryPageView.ACCENT;
    private static final int RULE = 0xFFBEA780;
    private static final int SEA_BG = 0xFFE9DFC6;
    private static final int SEA_BORDER = 0xFFC8B591;
    private static final int SEA_INNER = 0xFFDFD2B4;
    private static final int FOOTER_BG = 0xFFEEE5CF;
    private static final int FOOTER_RULE = 0xFFD5C4A1;
    private static final int SEAL_BG = 0xFFECDFC3;
    private static final int SEAL_EMPTY_BG = 0xFFE5D7B8;
    private static final int SEAL_BORDER = 0xFFA98B5E;
    private static final int SEAL_EMPTY_BORDER = 0xFFC3B08B;
    private static final int SEAL_RECESS = 0xFFCCBB99;
    private static final int BRONZE = 0xFF8B673B;
    private static final int BRONZE_DARK = 0xFF5E4326;
    private static final int SLATE_BG = 0xFF333942;
    private static final int TEAL_DARK = 0xFF3E6B6E;
    private static final int STAR_GOLD = 0xFFD99B2B;
    private static final int STAR_OUTLINE = 0xFF6A4616;
    private static final int STAR_CORE = 0xFFFFECA8;
    private static final int EDGE_CHEVRON = 0xFFA89371;
    private static final int SCROLL_TRACK = 0xFFCFBC99;
    private static final int SCROLL_THUMB = 0xFF8C7554;
    private static final int PILL_BG = 0xFFDFCEAD;
    private static final int PILL_HOVER = 0xFFEAD9BA;
    private static final int LABEL_HALO = 0xF0F1E6CD;
    private static final int MEDALLION_BG = 0xF0F2E7CF;
    private static final int MEDALLION_BORDER = 0xFFB9A27A;

    private static final int INSET = 9;
    private static final int TOP_PAD = 7;
    private static final int LINE_HEAD = 10;
    private static final int LINE_BODY = 10;
    private static final int ENTRY_GAP = 4;
    private static final int BACK_PILL_W = 40;
    private static final int BACK_PILL_H = 11;

    private static final ResourceLocation HINT_MARK =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "diary/hint_mark");

    record PlacedIsland(int index, Island island, int cx, int cy, int halfSize) {
        boolean hit(double mouseX, double mouseY) {
            int pad = Math.max(2, halfSize + 2);
            return mouseX >= cx - pad && mouseX <= cx + pad
                    && mouseY >= cy - pad && mouseY <= cy + halfSize + 10;
        }
    }

    record ChartLayout(
            boolean centered,
            int iconSize,
            int cx0,
            int cy0,
            int cw,
            int ch,
            int seaHeight,
            List<PlacedIsland> placed,
            boolean offW,
            boolean offE,
            boolean offN,
            boolean offS) {}

    @FunctionalInterface
    interface LabelMeasurer {
        int width(PlacedIsland placed);
    }

    record LabelPlacement(PlacedIsland placed, int x, int y, int width, boolean selected, boolean needsHalo) {}

    private record TextLine(FormattedCharSequence text, int y, int color) {}

    private static final int LABEL_HEIGHT = 9;

    private @Nullable ChartLayout lastChart;
    private int detailX, detailY, detailW, detailH;
    private int backBtnX, backBtnY, backBtnW, backBtnH;
    private boolean hasBackBtn;
    private int bodyTop, bodyBottom, bodyScroll, bodyMaxScroll;
    private int lastDetailIslandKey = Integer.MIN_VALUE;
    private int lastDetailWidth = -1;
    private final List<TextLine> bodyLines = new ArrayList<>();

    void resetDetailScroll() {
        bodyScroll = 0;
        lastDetailIslandKey = Integer.MIN_VALUE;
    }

    /** Computes deterministic sea-chart placement: overview if icons >= 12px, else centered on selected island. */
    static ChartLayout computeLayout(SeaChart chart, int selectedIdx, int cx0, int cy0, int cw, int ch) {
        List<Island> islands = chart.islands();
        boolean hasNextBanner = chart.bearing() >= 0 && chart.bearing() < 16;
        int footerH = hasNextBanner ? 13 : 0;
        int seaH = Math.max(36, ch - footerH);
        if (islands.isEmpty()) {
            return new ChartLayout(false, 24, cx0, cy0, cw, ch, seaH, List.of(), false, false, false, false);
        }
        int safeSel = Math.clamp(selectedIdx, 0, islands.size() - 1);
        if (islands.size() == 1) {
            int ix = cx0 + cw / 2;
            int iy = cy0 + (seaH - 8) / 2;
            return new ChartLayout(
                    false, 24, cx0, cy0, cw, ch, seaH,
                    List.of(new PlacedIsland(0, islands.getFirst(), ix, iy, 12)),
                    false, false, false, false);
        }

        int padX = 20;
        int padTop = 16;
        int padBot = 24;
        double uw = Math.max(16.0, cw - 2.0 * padX);
        double uh = Math.max(16.0, seaH - padTop - padBot);

        int minC = Integer.MAX_VALUE, maxC = Integer.MIN_VALUE;
        int minR = Integer.MAX_VALUE, maxR = Integer.MIN_VALUE;
        for (Island isl : islands) {
            minC = Math.min(minC, isl.col());
            maxC = Math.max(maxC, isl.col());
            minR = Math.min(minR, isl.row());
            maxR = Math.max(maxR, isl.row());
        }
        int spanC = maxC - minC;
        int spanR = maxR - minR;

        double stepXMax = spanC > 0 ? (uw / spanC) : 40.0;
        double stepYMax = spanR > 0 ? (uh / spanR) : 40.0;
        double fitStep = Math.min(stepXMax, stepYMax);
        double fitIcon = Math.min(24.0, fitStep * 0.92);

        if (fitIcon >= 12.0) {
            int iconSize = Math.clamp((int) Math.floor(fitIcon), 12, 24);
            int half = iconSize / 2;
            double effStepX = spanC > 0 ? Math.min(30.0, stepXMax) : 0.0;
            double effStepY = spanR > 0 ? Math.min(24.0, stepYMax) : 0.0;
            if (spanC > 0 && spanR > 0) {
                double eff = Math.min(effStepX, effStepY);
                effStepX = Math.min(effStepX, eff * 1.25);
                effStepY = Math.min(effStepY, eff * 1.05);
            }
            double midC = (minC + maxC) * 0.5;
            double midR = (minR + maxR) * 0.5;
            double centerX = cx0 + padX + uw * 0.5;
            double centerY = cy0 + padTop + uh * 0.5;
            List<PlacedIsland> placed = new ArrayList<>(islands.size());
            for (int i = 0; i < islands.size(); i++) {
                Island isl = islands.get(i);
                int ix = (int) Math.round(centerX + (isl.col() - midC) * effStepX);
                int iy = (int) Math.round(centerY + (isl.row() - midR) * effStepY);
                placed.add(new PlacedIsland(i, isl, ix, iy, half));
            }
            return new ChartLayout(false, iconSize, cx0, cy0, cw, ch, seaH, placed, false, false, false, false);
        }

        // Too wide -> centered local viewport around selected island, keeping icons >= 12 px (18 px)
        int iconSize = 18;
        int half = iconSize / 2;
        double step = 19.0;
        Island focus = islands.get(safeSel);
        double centerX = cx0 + cw * 0.5;
        double centerY = cy0 + (seaH - 4.0) * 0.5;
        boolean offW = false, offE = false, offN = false, offS = false;
        List<PlacedIsland> placed = new ArrayList<>();
        for (int i = 0; i < islands.size(); i++) {
            Island isl = islands.get(i);
            int ix = (int) Math.round(centerX + (isl.col() - focus.col()) * step);
            int iy = (int) Math.round(centerY + (isl.row() - focus.row()) * step);
            boolean insideX = ix >= cx0 + half + 7 && ix <= cx0 + cw - half - 7;
            boolean insideY = iy >= cy0 + half + 11 && iy <= cy0 + seaH - half - 12;
            if (i == safeSel || (insideX && insideY)) {
                placed.add(new PlacedIsland(i, isl, ix, iy, half));
            } else {
                if (ix < cx0 + half + 7) offW = true;
                if (ix > cx0 + cw - half - 7) offE = true;
                if (iy < cy0 + half + 11) offN = true;
                if (iy > cy0 + seaH - half - 12) offS = true;
            }
        }
        return new ChartLayout(true, iconSize, cx0, cy0, cw, ch, seaH, placed, offW, offE, offN, offS);
    }

    static Component shortIslandName(int mark) {
        if (!CoastMark.valid(mark)) {
            return Component.empty();
        }
        if ((mark & (1 << 30)) != 0) {
            return Component.translatable(ISLAND_TIP + "main");
        }
        int a = (mark >>> 16) & 255;
        int b = (mark >>> 8) & 255;
        int c = mark & 255;
        return Component.translatable(
                ISLAND_TIP + "name",
                Component.translatable(ISLAND_TIP + "first_" + ((a ^ (b >>> 4) ^ c) & 15)),
                Component.translatable(ISLAND_TIP + "last_" + ((b ^ (c >>> 4) ^ (a >>> 4)) & 15)));
    }

    static Component siteLabel(String scene) {
        return Component.translatable(SITE + scene);
    }

    static Component siteBody(String scene) {
        return Component.translatable("diary.jobless_reincarnation.survey." + scene + ".body");
    }

    /** Formats an unvisited seal's bearing/terrain guidance with zero landmark names or distances. */
    static @Nullable Component unseenSealHint(Seal seal) {
        if (seal.seen()) {
            return null;
        }
        boolean hasTerrain = seal.terrain() != null && !seal.terrain().isEmpty();
        Component terrainComp = hasTerrain ? Component.translatable(TERRAIN + seal.terrain()) : null;
        int b = seal.bearing();
        if (b == -2) {
            Component nearby = Component.translatable(ATLAS + "hint_nearby");
            return terrainComp != null ? Component.translatable(ATLAS + "hint_format", nearby, terrainComp) : nearby;
        }
        if (b >= 0 && b < 16) {
            Component dir = Component.translatable(DIR + SeaChart.direction(b));
            return terrainComp != null ? Component.translatable(ATLAS + "hint_format", dir, terrainComp) : dir;
        }
        return terrainComp;
    }

    /** Returns true when this island page should show the optional Coyote Den row (independent of core seals). */
    static boolean hasDenRow(@Nullable Island island) {
        if (island == null) {
            return false;
        }
        int den = island.den();
        return den == -3 || den == -2 || (den >= 0 && den < 16);
    }

    /** Returns true when the local player has already achieved first win at this island's Coyote Den. */
    static boolean isDenCleared(@Nullable Island island) {
        return island != null && island.den() == -3;
    }

    /** Formats the Coyote Den status label: cleared checkmark text (-3), nearby (-2), or 8-way direction (0..15). */
    static @Nullable Component denStatusText(@Nullable Island island) {
        if (!hasDenRow(island)) {
            return null;
        }
        int den = island.den();
        if (den == -3) {
            return Component.translatable(ATLAS + "coyote_den_cleared");
        }
        if (den == -2) {
            return Component.translatable(ATLAS + "hint_nearby");
        }
        String dir = SeaChart.direction(den);
        return dir.isEmpty() ? null : Component.translatable(DIR + dir);
    }

    /** Unified reading order: visited core seals in seal-frame order first, then extras. */
    static List<String> orderedSeenScenes(Island island) {
        List<String> out = new ArrayList<>(island.seals().size() + island.extras().size());
        for (Seal seal : island.seals()) {
            if (seal.seen() && !seal.scene().isEmpty()) {
                out.add(seal.scene());
            }
        }
        for (String extra : island.extras()) {
            if (extra != null && !extra.isEmpty() && !out.contains(extra)) {
                out.add(extra);
            }
        }
        return out;
    }

    /**
     * Formats the single-line hover tooltip for a chart island: short island name plus current/next status
     * ("You are here" / "Next island") so corner markers are self-explanatory.
     */
    static Component islandHoverLine(Island island) {
        Component line = shortIslandName(island.mark());
        if (island.here()) {
            line = Component.translatable(ATLAS + "hint_format", line, Component.translatable(ATLAS + "hover_here"));
        }
        if (island.next()) {
            line = Component.translatable(ATLAS + "hint_format", line, Component.translatable(ATLAS + "hover_next"));
        }
        return line;
    }

    /**
     * Plans non-overlapping island labels in strict priority order: selected, current ({@code here}), main island,
     * next target, then remaining islands. Non-selected labels that would collide with an already-placed label or any
     * other island icon are omitted (the island remains readable via hover tooltip).
     */
    static List<LabelPlacement> planLabels(ChartLayout layout, int selectedIdx, LabelMeasurer measurer) {
        List<PlacedIsland> placed = layout.placed();
        if (placed.isEmpty()) {
            return List.of();
        }
        Set<Long> occupied = new HashSet<>();
        for (PlacedIsland p : placed) {
            occupied.add(packCell(p.island().col(), p.island().row()));
        }

        List<PlacedIsland> ordered = new ArrayList<>(placed);
        ordered.sort((a, b) -> {
            int pa = labelPriority(a, selectedIdx);
            int pb = labelPriority(b, selectedIdx);
            return pa != pb ? Integer.compare(pa, pb) : Integer.compare(a.index(), b.index());
        });

        int minX = layout.cx0() + 3;
        int maxX = layout.cx0() + layout.cw() - 3;
        int minY = layout.cy0() + 2;
        int maxY = layout.cy0() + layout.seaHeight() - 2;

        List<LabelPlacement> result = new ArrayList<>(ordered.size());
        List<int[]> reservedLabels = new ArrayList<>(ordered.size());

        for (PlacedIsland p : ordered) {
            boolean isSelected = p.index() == selectedIdx;
            int lw = Math.max(1, measurer.width(p));
            int tx = p.cx() - lw / 2;
            if (lw <= maxX - minX) {
                tx = Math.clamp(tx, minX, maxX - lw);
            } else {
                tx = minX;
            }
            boolean hasSouth = occupied.contains(packCell(p.island().col(), p.island().row() + 1));
            int tyAbove = p.cy() - p.halfSize() - 10;
            int tyBelow = p.cy() + p.halfSize() + 3;
            int firstY = hasSouth ? tyAbove : tyBelow;
            int secondY = hasSouth ? tyBelow : tyAbove;

            int chosenY = Integer.MIN_VALUE;
            boolean hitIcon = false;
            for (int candY : new int[]{firstY, secondY}) {
                boolean inBounds = candY >= minY && candY + LABEL_HEIGHT <= maxY;
                boolean collidesIcon = collidesOtherIcon(tx, candY, lw, LABEL_HEIGHT, p.index(), placed);
                boolean collidesLabel = collidesAnyRect(tx - 1, candY - 1, tx + lw + 1, candY + LABEL_HEIGHT, reservedLabels);
                if (inBounds && !collidesIcon && !collidesLabel) {
                    chosenY = candY;
                    break;
                }
            }
            if (chosenY == Integer.MIN_VALUE && isSelected) {
                // Selected island is always labeled (Pass 3 on top with parchment halo).
                boolean firstIn = firstY >= minY && firstY + LABEL_HEIGHT <= maxY;
                boolean secondIn = secondY >= minY && secondY + LABEL_HEIGHT <= maxY;
                if (firstIn && !collidesOtherIcon(tx, firstY, lw, LABEL_HEIGHT, p.index(), placed)) {
                    chosenY = firstY;
                } else if (secondIn && !collidesOtherIcon(tx, secondY, lw, LABEL_HEIGHT, p.index(), placed)) {
                    chosenY = secondY;
                } else if (firstIn) {
                    chosenY = firstY;
                    hitIcon = true;
                } else if (secondIn) {
                    chosenY = secondY;
                    hitIcon = true;
                } else {
                    chosenY = Math.clamp(firstY, minY, Math.max(minY, maxY - LABEL_HEIGHT));
                    hitIcon = true;
                }
            }
            if (chosenY != Integer.MIN_VALUE) {
                reservedLabels.add(new int[]{tx - 1, chosenY - 1, tx + lw + 1, chosenY + LABEL_HEIGHT});
                result.add(new LabelPlacement(p, tx, chosenY, lw, isSelected, isSelected && (layout.centered() || hitIcon)));
            }
        }
        return result;
    }

    private static int labelPriority(PlacedIsland p, int selectedIdx) {
        if (p.index() == selectedIdx) return 0;
        if (p.island().here()) return 1;
        if ((p.island().mark() & (1 << 30)) != 0) return 2;
        if (p.island().next()) return 3;
        return p.island().complete() ? 4 : 5;
    }

    private static boolean collidesOtherIcon(int x, int y, int w, int h, int selfIdx, List<PlacedIsland> placed) {
        int rx0 = x - 1;
        int ry0 = y - 1;
        int rx1 = x + w + 1;
        int ry1 = y + h;
        for (PlacedIsland other : placed) {
            if (other.index() == selfIdx) {
                continue;
            }
            int ix0 = other.cx() - other.halfSize() - 1;
            int iy0 = other.cy() - other.halfSize() - 1;
            int ix1 = other.cx() + other.halfSize() + 1;
            int iy1 = other.cy() + other.halfSize() + 1;
            if (rx0 < ix1 && rx1 > ix0 && ry0 < iy1 && ry1 > iy0) {
                return true;
            }
        }
        return false;
    }

    private static boolean collidesAnyRect(int x0, int y0, int x1, int y1, List<int[]> rects) {
        for (int[] r : rects) {
            if (x0 < r[2] && x1 > r[0] && y0 < r[3] && y1 > r[1]) {
                return true;
            }
        }
        return false;
    }

    /** Renders the left (or narrow single-page) Sea Chart. */
    void renderChart(
            GuiGraphics graphics,
            Font font,
            int pageX,
            int pageY,
            int pageW,
            int pageH,
            SeaChart chart,
            int selectedIdx,
            boolean narrow,
            int mouseX,
            int mouseY) {
        int lx = pageX + INSET;
        int pt = pageY + TOP_PAD;
        int tw = pageW - 2 * INSET;

        graphics.drawString(font, Component.translatable(ATLAS + "title"), lx, pt, INK, false);
        graphics.fill(lx, pt + 11, lx + tw, pt + 12, RULE);

        int cx0 = lx;
        int cy0 = pt + 15;
        int cw = tw;
        int ch = Math.max(48, pageH - 44);

        ChartLayout layout = computeLayout(chart, selectedIdx, cx0, cy0, cw, ch);
        lastChart = layout;

        Component rightHint = narrow
                ? Component.translatable(ATLAS + "narrow_pick")
                : Component.translatable(ATLAS + (layout.centered() ? "centered" : "pick"));
        graphics.drawString(
                font,
                rightHint,
                lx + tw - font.width(rightHint),
                pt + 1,
                layout.centered() ? ACCENT : MUTED,
                false);

        // Chart frame & inner parchment border
        graphics.fill(cx0, cy0, cx0 + cw, cy0 + ch, SEA_BORDER);
        graphics.fill(cx0 + 1, cy0 + 1, cx0 + cw - 1, cy0 + ch - 1, SEA_BG);
        graphics.fill(cx0 + 2, cy0 + 2, cx0 + cw - 2, cy0 + 3, SEA_INNER);
        graphics.fill(cx0 + 2, cy0 + layout.seaHeight() - 2, cx0 + cw - 2, cy0 + layout.seaHeight() - 1, SEA_INNER);
        graphics.fill(cx0 + 2, cy0 + 2, cx0 + 3, cy0 + layout.seaHeight() - 1, SEA_INNER);
        graphics.fill(cx0 + cw - 3, cy0 + 2, cx0 + cw - 2, cy0 + layout.seaHeight() - 1, SEA_INNER);

        boolean hasNext = chart.bearing() >= 0 && chart.bearing() < 16;
        if (hasNext) {
            int fy = cy0 + layout.seaHeight();
            graphics.fill(cx0 + 1, fy, cx0 + cw - 1, cy0 + ch - 1, FOOTER_BG);
            graphics.fill(cx0 + 2, fy, cx0 + cw - 2, fy + 1, FOOTER_RULE);
        }

        // Subtle off-viewport edge chevrons in centered mode
        if (layout.centered()) {
            int midX = cx0 + cw / 2;
            int midY = cy0 + layout.seaHeight() / 2;
            if (layout.offW()) drawEdgeChevron(graphics, cx0 + 4, midY, -1, 0);
            if (layout.offE()) drawEdgeChevron(graphics, cx0 + cw - 5, midY, 1, 0);
            if (layout.offN()) drawEdgeChevron(graphics, midX, cy0 + 4, 0, -1);
            if (layout.offS()) drawEdgeChevron(graphics, midX, cy0 + layout.seaHeight() - 5, 0, 1);
        }

        int hoveredIdx = hitTestChart(mouseX, mouseY, selectedIdx);
        List<LabelPlacement> labels = planLabels(layout, selectedIdx, p -> font.width(shortIslandName(p.island().mark())));
        PlacedIsland selectedPlaced = null;
        LabelPlacement selectedLabel = null;

        // Pass 1: Unselected icons
        RenderSystem.enableBlend();
        for (PlacedIsland p : layout.placed()) {
            if (p.index() == selectedIdx) {
                selectedPlaced = p;
                continue;
            }
            drawIslandIcon(graphics, p, false, p.index() == hoveredIdx);
        }

        // Pass 2: Non-overlapping unselected labels
        for (LabelPlacement lp : labels) {
            if (lp.selected()) {
                selectedLabel = lp;
                continue;
            }
            drawPlacedLabel(graphics, font, lp);
        }

        // Pass 3: Selected island icon + halo + brackets + label STRICTLY ON TOP
        if (selectedPlaced != null) {
            RenderSystem.enableBlend();
            drawIslandIcon(graphics, selectedPlaced, true, selectedPlaced.index() == hoveredIdx);
            if (selectedLabel != null) {
                drawPlacedLabel(graphics, font, selectedLabel);
            }
        }

        // Feature B: Next-island bearing medallion arrow on chart rim + bottom strip text
        if (hasNext) {
            int bearing = chart.bearing();
            double angleDeg = bearing * 22.5;
            double rad = Math.toRadians(angleDeg);
            double dx = Math.sin(rad);
            double dy = -Math.cos(rad);
            double scx = cx0 + cw * 0.5;
            double scy = cy0 + layout.seaHeight() * 0.5;
            double hw = Math.max(8.0, cw * 0.5 - 9.0);
            double hh = Math.max(8.0, layout.seaHeight() * 0.5 - 9.0);
            double tx = Math.abs(dx) > 1e-6 ? hw / Math.abs(dx) : 1e9;
            double ty = Math.abs(dy) > 1e-6 ? hh / Math.abs(dy) : 1e9;
            double tEdge = Math.min(tx, ty);
            int ax = (int) Math.round(scx + dx * tEdge);
            int ay = (int) Math.round(scy + dy * tEdge);
            drawMedallionArrow(graphics, ax, ay, angleDeg);

            int fy = cy0 + layout.seaHeight();
            Component dirComp = Component.translatable(DIR + SeaChart.direction(bearing));
            Component nextText = Component.translatable(ATLAS + "next_island", dirComp);
            int textW = font.width(nextText);
            int startX = cx0 + (cw - (textW + 10)) / 2;
            drawMiniBearingArrow(graphics, startX + 3, fy + 6, angleDeg);
            graphics.drawString(font, nextText, startX + 10, fy + 3, ACCENT, false);
        }

        // Single legend row below chart: [completed] [visited] [star main] ... [up north] (no coordinates note)
        int legY = cy0 + ch + 5;
        Component legComp = Component.translatable(ATLAS + "completed");
        Component legVis = Component.translatable(ATLAS + "visited");
        Component legMain = Component.translatable(ATLAS + "main");
        Component legNorth = Component.translatable(ATLAS + "north");

        int curX = lx;
        drawSwatch(graphics, curX, legY + 1, 0xFFD8A26C, TEAL_DARK);
        curX += 8;
        graphics.drawString(font, legComp, curX, legY, INK, false);
        curX += font.width(legComp) + 7;

        drawSwatch(graphics, curX, legY + 1, SEA_BG, 0xFF66523D);
        curX += 8;
        graphics.drawString(font, legVis, curX, legY, MUTED, false);
        curX += font.width(legVis) + 7;

        drawStar(graphics, curX + 2, legY + 3);
        curX += 7;
        graphics.drawString(font, legMain, curX, legY, MUTED, false);

        int northW = font.width(legNorth);
        int compX = lx + tw - northW - 8;
        drawNorthArrow(graphics, compX, legY + 3);
        graphics.drawString(font, legNorth, compX + 5, legY, ACCENT, false);
    }

    /** Renders the right (or narrow single-page) Selected Island Detail view. */
    void renderDetail(
            GuiGraphics graphics,
            Font font,
            int pageX,
            int pageY,
            int pageW,
            int pageH,
            SeaChart chart,
            int selectedIdx,
            boolean showBackPill,
            int mouseX,
            int mouseY) {
        detailX = pageX;
        detailY = pageY;
        detailW = pageW;
        detailH = pageH;

        int rx = pageX + INSET;
        int pt = pageY + TOP_PAD;
        int tw = pageW - 2 * INSET;

        hasBackBtn = showBackPill;
        if (showBackPill) {
            backBtnW = Math.max(BACK_PILL_W, font.width(Component.translatable(ATLAS + "back_chart")) + 8);
            backBtnH = BACK_PILL_H;
            backBtnX = rx + tw - backBtnW;
            backBtnY = pt - 1;
        }

        List<Island> islands = chart.islands();
        if (islands.isEmpty()) {
            if (showBackPill) {
                renderBackPill(graphics, font, mouseX, mouseY);
            }
            return;
        }
        int safeSel = Math.clamp(selectedIdx, 0, islands.size() - 1);
        Island island = islands.get(safeSel);

        // Header: island name on left (scrolling fallback if too wide); right shows back pill or completed badge
        int titleMaxX;
        if (showBackPill) {
            renderBackPill(graphics, font, mouseX, mouseY);
            titleMaxX = backBtnX - 4;
        } else if (island.complete()) {
            Component done = Component.translatable(ATLAS + "completed");
            int doneW = font.width(done);
            graphics.drawString(font, done, rx + tw - doneW, pt + 1, ACCENT, false);
            titleMaxX = rx + tw - doneW - 4;
        } else {
            titleMaxX = rx + tw;
        }
        drawFittedOrScrolling(graphics, font, CoastMark.label(island.mark()), rx, pt, titleMaxX, INK);
        graphics.fill(rx, pt + 11, rx + tw, pt + 12, RULE);

        // Top row: 52x52 rubbing (48x48 CoastMark inside 2px frame)
        int rfx = rx;
        int rfy = pt + 15;
        boolean fullColor = island.complete();
        graphics.fill(rfx, rfy, rfx + 52, rfy + 52, fullColor ? BRONZE_DARK : SEAL_BORDER);
        graphics.fill(rfx + 1, rfy + 1, rfx + 51, rfy + 51, fullColor ? SLATE_BG : SEA_BG);
        if (CoastMark.valid(island.mark())) {
            RenderSystem.enableBlend();
            SeaChartIcons.Entry rub = SeaChartIcons.get(island.mark(), 48, fullColor, false);
            graphics.blit(rub.id, rfx + 2, rfy + 2, 0.0F, 0.0F, 48, 48, rub.width, rub.height);
        }

        // Right of rubbing: 3 fixed stamp frames (when seals.size()==3) OR visited-landmark list (when seals empty)
        int sx0 = rfx + 57;
        int sw = Math.max(20, rx + tw - sx0);
        int sealTextMaxX = sx0 + sw - 3;
        if (island.seals().size() == 3) {
            for (int i = 0; i < 3; i++) {
                Seal seal = island.seals().get(i);
                int ry = rfy + 1 + i * 17;
                if (seal.seen()) {
                    graphics.fill(sx0, ry, sx0 + sw, ry + 15, SEAL_BORDER);
                    graphics.fill(sx0 + 1, ry + 1, sx0 + sw - 1, ry + 14, SEAL_BG);
                    drawMiniSealIcon(graphics, sx0 + 3, ry + 3, seal.scene());
                    drawFittedOrScrolling(graphics, font, siteLabel(seal.scene()), sx0 + 16, ry + 3, sealTextMaxX, INK);
                } else {
                    drawEmptySealFrame(graphics, sx0, ry, sw, 15);
                    Component hint = unseenSealHint(seal);
                    if (hint != null) {
                        drawFittedOrScrolling(graphics, font, hint, sx0 + 16, ry + 3, sealTextMaxX, MUTED);
                    }
                }
            }
        } else {
            graphics.drawString(font, Component.translatable(ATLAS + "seen_sites"), sx0, rfy + 2, MUTED, false);
            List<String> scenes = orderedSeenScenes(island);
            int ly = rfy + 15;
            for (int i = 0; i < Math.min(3, scenes.size()); i++) {
                Component row = Component.literal("\u00B7 ").append(siteLabel(scenes.get(i)));
                drawFittedOrScrolling(graphics, font, row, sx0, ly, sx0 + sw - 1, INK);
                ly += 12;
            }
        }

        // Optional Coyote Den guidance strip (shown only on current island when den != -1; separate from 3 core seals)
        boolean showDen = hasDenRow(island);
        int divY;
        if (showDen) {
            int denY = rfy + 55;
            drawDenBanner(graphics, font, rx, denY, tw, island);
            divY = denY + 18;
        } else {
            divY = rfy + 57;
        }
        graphics.fill(rx, divY, rx + tw, divY + 1, RULE);
        RenderSystem.enableBlend();
        graphics.blitSprite(HINT_MARK, rx + tw / 2 - 2, divY - 2, 5, 5);

        // Scrollable lower reading pane
        bodyTop = divY + 6;
        bodyBottom = pageY + pageH - 6;
        int textWidth = Math.max(24, tw - 7);
        int islandKey = ((island.col() * 31 + island.row()) * 31 + orderedSeenScenes(island).hashCode()) * 31
                + island.den();
        if (islandKey != lastDetailIslandKey || textWidth != lastDetailWidth) {
            rebuildBody(font, island, textWidth);
            lastDetailIslandKey = islandKey;
            lastDetailWidth = textWidth;
        }

        graphics.enableScissor(rx, bodyTop, rx + tw, bodyBottom);
        try {
            for (TextLine line : bodyLines) {
                int y = bodyTop + line.y() - bodyScroll;
                if (y + font.lineHeight > bodyTop && y < bodyBottom) {
                    graphics.drawString(font, line.text(), rx, y, line.color(), false);
                }
            }
        } finally {
            graphics.disableScissor();
        }

        if (bodyMaxScroll > 0) {
            int track = Math.max(12, bodyBottom - bodyTop);
            int thumb = Math.max(12, track * track / (track + bodyMaxScroll));
            int thumbY = bodyTop + (track - thumb) * bodyScroll / bodyMaxScroll;
            graphics.fill(rx + tw - 2, bodyTop, rx + tw, bodyBottom, SCROLL_TRACK);
            graphics.fill(rx + tw - 2, thumbY, rx + tw, thumbY + thumb, SCROLL_THUMB);
        }
    }

    private void rebuildBody(Font font, Island island, int textWidth) {
        bodyLines.clear();
        List<String> scenes = orderedSeenScenes(island);
        int y = 0;
        if (scenes.isEmpty()) {
            for (FormattedCharSequence line : JournalText.split(
                    font.getSplitter(), Component.translatable(ATLAS + "visited_empty"), textWidth)) {
                bodyLines.add(new TextLine(line, y, MUTED));
                y += LINE_BODY;
            }
        } else {
            for (int i = 0; i < scenes.size(); i++) {
                String scene = scenes.get(i);
                for (FormattedCharSequence head : JournalText.split(font.getSplitter(), siteLabel(scene), textWidth)) {
                    bodyLines.add(new TextLine(head, y, INK));
                    y += LINE_HEAD;
                }
                for (FormattedCharSequence line : JournalText.split(font.getSplitter(), siteBody(scene), textWidth)) {
                    bodyLines.add(new TextLine(line, y, MUTED));
                    y += LINE_BODY;
                }
                if (i < scenes.size() - 1) {
                    y += ENTRY_GAP;
                }
            }
        }
        int avail = Math.max(12, bodyBottom - bodyTop);
        bodyMaxScroll = Math.max(0, y - avail);
        bodyScroll = Math.clamp(bodyScroll, 0, bodyMaxScroll);
    }

    int hitTestChart(double mouseX, double mouseY, int selectedIdx) {
        ChartLayout layout = lastChart;
        if (layout == null || layout.placed().isEmpty()) {
            return -1;
        }
        // Pass 3 draws the selected island strictly on top, so test it first on overlapping clicks.
        for (PlacedIsland p : layout.placed()) {
            if (p.index() == selectedIdx && p.hit(mouseX, mouseY)) {
                return p.index();
            }
        }
        for (int i = layout.placed().size() - 1; i >= 0; i--) {
            PlacedIsland p = layout.placed().get(i);
            if (p.index() != selectedIdx && p.hit(mouseX, mouseY)) {
                return p.index();
            }
        }
        return -1;
    }

    boolean hitBackPill(double mouseX, double mouseY) {
        return hasBackBtn
                && mouseX >= backBtnX && mouseX < backBtnX + backBtnW
                && mouseY >= backBtnY && mouseY < backBtnY + backBtnH;
    }

    boolean containsDetail(double mouseX, double mouseY) {
        return mouseX >= detailX && mouseX < detailX + detailW
                && mouseY >= detailY && mouseY < detailY + detailH;
    }

    boolean scrollDetail(int pixels) {
        if (bodyMaxScroll <= 0) {
            return false;
        }
        int next = Math.clamp(bodyScroll + pixels, 0, bodyMaxScroll);
        if (next == bodyScroll) {
            return false;
        }
        bodyScroll = next;
        return true;
    }

    /** Renders the hover tooltip strictly after both spread pages so it is never obscured by the right page. */
    void renderChartTooltip(
            GuiGraphics graphics,
            Font font,
            SeaChart chart,
            int selectedIdx,
            int mouseX,
            int mouseY) {
        int hoveredIdx = hitTestChart(mouseX, mouseY, selectedIdx);
        if (hoveredIdx < 0 || hoveredIdx >= chart.islands().size()) {
            return;
        }
        graphics.renderTooltip(font, islandHoverLine(chart.islands().get(hoveredIdx)), mouseX, mouseY);
    }

    private static void drawFittedOrScrolling(
            GuiGraphics graphics,
            Font font,
            Component text,
            int x,
            int y,
            int maxX,
            int color) {
        int room = maxX - x;
        if (room <= 0) {
            return;
        }
        if (font.width(text) <= room) {
            graphics.drawString(font, text, x, y, color, false);
        } else {
            AbstractWidget.renderScrollingString(graphics, font, text, x, y - 1, maxX, y + 9, color);
        }
    }

    private void renderBackPill(GuiGraphics graphics, Font font, int mouseX, int mouseY) {
        boolean hover = hitBackPill(mouseX, mouseY);
        graphics.fill(backBtnX, backBtnY, backBtnX + backBtnW, backBtnY + backBtnH, BRONZE);
        graphics.fill(backBtnX + 1, backBtnY + 1, backBtnX + backBtnW - 1, backBtnY + backBtnH - 1,
                hover ? PILL_HOVER : PILL_BG);
        Component lbl = Component.translatable(ATLAS + "back_chart");
        graphics.drawString(font, lbl, backBtnX + (backBtnW - font.width(lbl)) / 2, backBtnY + 2, BRONZE_DARK, false);
    }

    private static void drawIslandIcon(GuiGraphics graphics, PlacedIsland p, boolean selected, boolean hovered) {
        Island isl = p.island();
        int size = p.halfSize() * 2;
        if (CoastMark.valid(isl.mark())) {
            SeaChartIcons.Entry tex = SeaChartIcons.get(isl.mark(), size, isl.complete(), selected);
            int dx = p.cx() - tex.width / 2;
            int dy = p.cy() - tex.height / 2;
            graphics.blit(tex.id, dx, dy, 0.0F, 0.0F, tex.width, tex.height, tex.width, tex.height);
        }
        boolean isMain = (isl.mark() & (1 << 30)) != 0;
        if (isMain) {
            drawStar(graphics, p.cx() + p.halfSize() - 2, p.cy() - p.halfSize() + 2);
        }
        if (isl.here()) {
            // Subtle bronze pinpoint on current island (bottom-left corner; does not conflict with top-right main star)
            int hx = p.cx() - p.halfSize() + 2;
            int hy = p.cy() + p.halfSize() - 2;
            graphics.fill(hx - 1, hy - 1, hx + 2, hy + 2, BRONZE_DARK);
            graphics.fill(hx, hy, hx + 1, hy + 1, STAR_CORE);
        }
        if (isl.next()) {
            int nx = p.cx() - p.halfSize() + 1;
            int ny = p.cy() - p.halfSize() + 1;
            graphics.fill(nx, ny, nx + 3, ny + 3, 0xFF000000 | ACCENT);
            graphics.fill(nx + 1, ny + 1, nx + 2, ny + 2, STAR_CORE);
        }
        if (selected || hovered) {
            int col = selected ? (0xFF000000 | ACCENT) : 0xB08B673B;
            int bx0 = p.cx() - p.halfSize() - 2;
            int by0 = p.cy() - p.halfSize() - 2;
            int bx1 = p.cx() + p.halfSize() + 2;
            int by1 = p.cy() + p.halfSize() + 2;
            int seg = size >= 18 ? 4 : 3;
            graphics.fill(bx0, by0, bx0 + seg, by0 + 1, col);
            graphics.fill(bx0, by0, bx0 + 1, by0 + seg, col);
            graphics.fill(bx1 - seg, by0, bx1, by0 + 1, col);
            graphics.fill(bx1 - 1, by0, bx1, by0 + seg, col);
            graphics.fill(bx0, by1 - 1, bx0 + seg, by1, col);
            graphics.fill(bx0, by1 - seg, bx0 + 1, by1, col);
            graphics.fill(bx1 - seg, by1 - 1, bx1, by1, col);
            graphics.fill(bx1 - 1, by1 - seg, bx1, by1, col);
        }
    }

    private static void drawPlacedLabel(GuiGraphics graphics, Font font, LabelPlacement lp) {
        Component lbl = shortIslandName(lp.placed().island().mark());
        int col = lp.selected() ? ACCENT : (lp.placed().island().complete() ? INK : MUTED);
        if (lp.needsHalo()) {
            graphics.fill(lp.x() - 2, lp.y() - 1, lp.x() + lp.width() + 2, lp.y() + font.lineHeight, LABEL_HALO);
        }
        graphics.drawString(font, lbl, lp.x(), lp.y(), col, false);
    }

    private static void drawSwatch(GuiGraphics graphics, int x, int y, int fill, int border) {
        graphics.fill(x, y, x + 6, y + 6, border);
        graphics.fill(x + 1, y + 1, x + 5, y + 5, fill);
    }

    private static void drawStar(GuiGraphics graphics, int cx, int cy) {
        graphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, STAR_OUTLINE);
        graphics.fill(cx, cy - 2, cx + 1, cy + 3, STAR_GOLD);
        graphics.fill(cx - 2, cy, cx + 3, cy + 1, STAR_GOLD);
        graphics.fill(cx, cy, cx + 1, cy + 1, STAR_CORE);
    }

    private static void drawNorthArrow(GuiGraphics graphics, int cx, int cy) {
        int col = 0xFF000000 | ACCENT;
        graphics.fill(cx, cy - 3, cx + 1, cy + 4, col);
        graphics.fill(cx - 1, cy - 2, cx + 2, cy - 1, col);
        graphics.fill(cx - 2, cy - 1, cx + 3, cy, col);
    }

    private static void drawEdgeChevron(GuiGraphics graphics, int cx, int cy, int dx, int dy) {
        if (dx != 0) {
            for (int k = 0; k < 3; k++) {
                int x = cx - dx * k;
                graphics.fill(x, cy - k, x + 1, cy + k + 1, EDGE_CHEVRON);
            }
        } else {
            for (int k = 0; k < 3; k++) {
                int y = cy - dy * k;
                graphics.fill(cx - k, y, cx + k + 1, y + 1, EDGE_CHEVRON);
            }
        }
    }

    private static void drawMedallionArrow(GuiGraphics graphics, int cx, int cy, double angleDeg) {
        // Soft octagon badge (13x13) on chart edge
        graphics.fill(cx - 4, cy - 6, cx + 5, cy + 7, MEDALLION_BORDER);
        graphics.fill(cx - 6, cy - 4, cx + 7, cy + 5, MEDALLION_BORDER);
        graphics.fill(cx - 5, cy - 5, cx + 6, cy + 6, MEDALLION_BORDER);
        graphics.fill(cx - 3, cy - 5, cx + 4, cy + 6, MEDALLION_BG);
        graphics.fill(cx - 5, cy - 3, cx + 6, cy + 4, MEDALLION_BG);
        graphics.fill(cx - 4, cy - 4, cx + 5, cy + 5, MEDALLION_BG);
        drawMiniBearingArrow(graphics, cx, cy, angleDeg);
    }

    private static void drawMiniBearingArrow(GuiGraphics graphics, int cx, int cy, double angleDeg) {
        int col = 0xFF000000 | ACCENT;
        double rad = Math.toRadians(angleDeg);
        double dx = Math.sin(rad);
        double dy = -Math.cos(rad);
        double px = -dy;
        double py = dx;
        for (int s = -3; s <= 3; s++) {
            int x = (int) Math.round(cx + dx * s);
            int y = (int) Math.round(cy + dy * s);
            graphics.fill(x, y, x + 1, y + 1, col);
        }
        int tipX = (int) Math.round(cx + dx * 3.5);
        int tipY = (int) Math.round(cy + dy * 3.5);
        graphics.fill(tipX, tipY, tipX + 1, tipY + 1, col);
        for (int side : new int[]{-1, 1}) {
            int wx = (int) Math.round(cx + dx * 1.2 + px * 2.0 * side);
            int wy = (int) Math.round(cy + dy * 1.2 + py * 2.0 * side);
            graphics.fill(wx, wy, wx + 1, wy + 1, col);
            int mx = (int) Math.round(cx + dx * 2.2 + px * 1.1 * side);
            int my = (int) Math.round(cy + dy * 2.2 + py * 1.1 * side);
            graphics.fill(mx, my, mx + 1, my + 1, col);
        }
    }

    private static void drawDenBanner(
            GuiGraphics graphics,
            Font font,
            int x,
            int y,
            int w,
            Island island) {
        boolean cleared = isDenCleared(island);
        int h = 15;
        graphics.fill(x, y, x + w, y + h, cleared ? SEAL_BORDER : BRONZE);
        graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, SEAL_BG);
        drawDenBadgeIcon(graphics, x + 3, y + 3, cleared);

        Component title = Component.translatable(ATLAS + "coyote_den");
        Component status = denStatusText(island);
        int textLeft = x + 16;
        int textRight = x + w - 4;
        if (status != null) {
            int statusW = font.width(status);
            int titleW = font.width(title);
            if (textLeft + titleW + 6 + statusW <= textRight) {
                graphics.drawString(font, title, textLeft, y + 3, INK, false);
                graphics.drawString(font, status, textRight - statusW, y + 3, cleared ? TEAL_DARK : ACCENT, false);
            } else {
                Component combined = Component.translatable(ATLAS + "hint_format", title, status);
                drawFittedOrScrolling(graphics, font, combined, textLeft, y + 3, textRight, cleared ? TEAL_DARK : INK);
            }
        } else {
            drawFittedOrScrolling(graphics, font, title, textLeft, y + 3, textRight, INK);
        }
    }

    private static void drawDenBadgeIcon(GuiGraphics graphics, int x, int y, boolean cleared) {
        graphics.fill(x, y, x + 9, y + 9, cleared ? TEAL_DARK : BRONZE);
        graphics.fill(x + 1, y + 1, x + 8, y + 8, SEAL_BG);
        graphics.fill(x, y, x + 1, y + 1, SEAL_BG);
        graphics.fill(x + 8, y, x + 9, y + 1, SEAL_BG);
        graphics.fill(x, y + 8, x + 1, y + 9, SEAL_BG);
        graphics.fill(x + 8, y + 8, x + 9, y + 9, SEAL_BG);
        if (cleared) {
            // Crisp 5x4 checkmark inside badge
            int c = TEAL_DARK;
            graphics.fill(x + 2, y + 4, x + 3, y + 6, c);
            graphics.fill(x + 3, y + 5, x + 4, y + 7, c);
            graphics.fill(x + 4, y + 4, x + 5, y + 6, c);
            graphics.fill(x + 5, y + 3, x + 6, y + 5, c);
            graphics.fill(x + 6, y + 2, x + 7, y + 4, c);
        } else {
            // Three diagonal claw marks in ochre-accent for active den
            int c = 0xFF000000 | ACCENT;
            graphics.fill(x + 2, y + 2, x + 3, y + 5, c);
            graphics.fill(x + 4, y + 2, x + 5, y + 6, c);
            graphics.fill(x + 6, y + 3, x + 7, y + 7, c);
            graphics.fill(x + 3, y + 5, x + 4, y + 6, c);
            graphics.fill(x + 5, y + 6, x + 6, y + 7, c);
        }
    }

    private static void drawEmptySealFrame(GuiGraphics graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + h, SEAL_EMPTY_BG);
        for (int px = x; px < x + w; px++) {
            if ((px - x) % 5 < 3) {
                graphics.fill(px, y, px + 1, y + 1, SEAL_EMPTY_BORDER);
                graphics.fill(px, y + h - 1, px + 1, y + h, SEAL_EMPTY_BORDER);
            }
        }
        for (int py = y; py < y + h; py++) {
            if ((py - y) % 5 < 3) {
                graphics.fill(x, py, x + 1, py + 1, SEAL_EMPTY_BORDER);
                graphics.fill(x + w - 1, py, x + w, py + 1, SEAL_EMPTY_BORDER);
            }
        }
        int sx = x + 3;
        int sy = y + (h - 9) / 2;
        graphics.fill(sx, sy, sx + 9, sy + 1, SEAL_RECESS);
        graphics.fill(sx, sy + 8, sx + 9, sy + 9, SEAL_RECESS);
        graphics.fill(sx, sy, sx + 1, sy + 9, SEAL_RECESS);
        graphics.fill(sx + 8, sy, sx + 9, sy + 9, SEAL_RECESS);
    }

    private static void drawMiniSealIcon(GuiGraphics graphics, int x, int y, String scene) {
        graphics.fill(x, y, x + 9, y + 9, BRONZE);
        graphics.fill(x + 1, y + 1, x + 8, y + 8, SEAL_BG);
        graphics.fill(x, y, x + 1, y + 1, SEAL_BG);
        graphics.fill(x + 8, y, x + 9, y + 1, SEAL_BG);
        graphics.fill(x, y + 8, x + 1, y + 9, SEAL_BG);
        graphics.fill(x + 8, y + 8, x + 9, y + 9, SEAL_BG);
        int c = 0xFF000000 | ACCENT;
        switch (scene) {
            case "bones" -> {
                graphics.fill(x + 2, y + 3, x + 3, y + 7, c);
                graphics.fill(x + 6, y + 3, x + 7, y + 7, c);
                graphics.fill(x + 3, y + 2, x + 6, y + 3, c);
                graphics.fill(x + 4, y + 4, x + 5, y + 5, c);
            }
            case "wreck" -> {
                graphics.fill(x + 2, y + 6, x + 7, y + 7, c);
                graphics.fill(x + 3, y + 5, x + 6, y + 6, c);
                graphics.fill(x + 4, y + 2, x + 5, y + 5, c);
                graphics.fill(x + 5, y + 3, x + 7, y + 4, c);
            }
            case "mine" -> {
                graphics.fill(x + 2, y + 2, x + 3, y + 7, c);
                graphics.fill(x + 6, y + 2, x + 7, y + 7, c);
                graphics.fill(x + 2, y + 2, x + 7, y + 3, c);
                graphics.fill(x + 3, y + 4, x + 6, y + 6, 0xFFC88F3A);
            }
            case "salt_fall" -> {
                graphics.fill(x + 2, y + 2, x + 7, y + 3, c);
                graphics.fill(x + 4, y + 2, x + 5, y + 7, c);
                graphics.fill(x + 2, y + 6, x + 7, y + 7, c);
            }
            case "hunters" -> {
                graphics.fill(x + 4, y + 2, x + 5, y + 3, c);
                graphics.fill(x + 3, y + 3, x + 4, y + 5, c);
                graphics.fill(x + 5, y + 3, x + 6, y + 5, c);
                graphics.fill(x + 2, y + 5, x + 3, y + 7, c);
                graphics.fill(x + 6, y + 5, x + 7, y + 7, c);
                graphics.fill(x + 4, y + 5, x + 5, y + 6, 0xFFC88F3A);
            }
            default -> {
                graphics.fill(x + 2, y + 2, x + 7, y + 3, c);
                graphics.fill(x + 2, y + 6, x + 7, y + 7, c);
                graphics.fill(x + 2, y + 2, x + 3, y + 7, c);
                graphics.fill(x + 6, y + 2, x + 7, y + 7, c);
                graphics.fill(x + 4, y + 4, x + 5, y + 5, c);
            }
        }
    }

    private static long packCell(int col, int row) {
        return (((long) col) << 32) | (row & 0xFFFFFFFFL);
    }
}
