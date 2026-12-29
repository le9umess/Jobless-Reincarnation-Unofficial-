package dev.joblessreincarnation.client.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Headless layout checks for {@link RoaWaypointHudLayout} across GUI sizes 320x180, 320x240, 427x240, 480x270,
 * 533x300, 534x300, 640x360 and 960x540, all 24 real ZH/EN ROUTE labels, two-line beside-panel wrapping, monotonic
 * spell-panel right-edge latching, open spell panel vs resting brass mana ring {@code [4, 4, 42, 42)}, diary toast,
 * vanilla boss bars, custom boss bars (including true outer medallion bottom {@code my + 13}), and crosshair keepout
 * ({@code guiH / 2 +/- 10 px}). Can run both as GameTests and standalone via {@link #main(String[])}.
 */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaWaypointHudGameTests {
    private static final int PLATE_H = RoaWaypointHudLayout.SINGLE_LINE_HEIGHT;
    private static final int TWO_LINE_H = RoaWaypointHudLayout.TWO_LINE_HEIGHT;
    private static final int[] IDLE_RING = {4, 4, 42, 42};
    private static final int[][] SCREEN_SIZES = {
            {320, 180}, {320, 240}, {427, 240}, {480, 270}, {533, 300}, {534, 300}, {640, 360}, {960, 540}
    };
    /** All 24 real ROUTE labels in zh_cn.json (excludes chapter_complete_070, which is system-chat only). */
    private static final String[] ALL_24_ZH_ROUTES = {
            "\u524D\u5F80\u5546\u4E1A\u5E7F\u573A\u7EFF\u767D\u68DA\u644A\u4F4D",
            "\u4ECE\u897F\u4FA7\u5C0F\u5DF7\u8D70\u8FDB\u5317\u4FA7\u4E66\u5E97\uFF0C\u524D\u5F80\u5317\u5899\u9648\u5217\u67DC\u524D",
            "\u8FD4\u56DE\u4F2F\u96F7\u4E9A\u65AF\u5B85\u90B8\u6388\u8BFE\u5BA4",
            "\u524D\u5F80\u5BB4\u4F1A\u957F\u5385\u5916\u7684\u94FA\u77F3\u5185\u9662",
            "\u63A8\u5F00\u5357\u95E8\uFF0C\u8FDB\u5165\u5317\u7FFC\u5BB4\u4F1A\u957F\u5385",
            "\u524D\u5F80\u7F57\u4E9A\u897F\u95E8\u5916\u7684\u5F00\u9614\u8349\u5730",
            "\u524D\u5F80\u5B85\u90B8\u6388\u8BFE\u5BA4",
            "\u5E26\u4E0A\u7EC3\u4E60\u6728\u5251\uFF0C\u524D\u5F80\u5B85\u90B8\u4E2D\u5EAD",
            "\u524D\u5F80\u7F57\u4E9A\u57CE\u5916\u8349\u5730\uFF0C\u53D1\u8D77\u6216\u7EE7\u7EED\u300C\u8F6C\u6298\u70B9\u4E00\u300D\u3002",
            "\u8DDF\u7740\u745E\u6770\u8DEF\u5FB7\u5F80\u5317\u8FB9\u8D70\uFF0C\u805A\u843D\u5728\u5149\u67F1\u90A3\u8FB9\u3002",
            "\u524D\u5F80\u7C73\u683C\u8DEF\u5FB7\u6751\u6751\u53E3\uFF0C\u4E0E\u5B88\u95E8\u7684\u5C11\u5E74\u4EA4\u8C08\u3002",
            "\u6751\u957F\u6B63\u4ECE\u5C4B\u91CC\u8D70\u6765\uFF0C\u7A0D\u7B49\u7247\u523B\u3002",
            "\u8FDB\u5165\u6751\u957F\u6D1B\u514B\u65AF\u7684\u5C4B\u5B50\uFF0C\u56F4\u7740\u5730\u7089\u5546\u8BAE\u5F80\u540E\u7684\u884C\u7A0B\u3002",
            "\u7B49\u961F\u91CC\u5176\u4ED6\u4EBA\u6B47\u597D\uFF0C\u518D\u4E00\u540C\u53BB\u6751\u53E3\u9053\u522B\u3002",
            "\u524D\u5F80\u6751\u53E3\u5411\u6D1B\u56E0\u4E0E\u6D1B\u5609\u8389\u9053\u522B\uFF0C\u52A8\u8EAB\u53BB\u5229\u5361\u91CC\u65AF\u3002",
            "\u884C\u56CA\u817E\u51FA\u4E00\u683C\u540E\uFF0C\u56DE\u6751\u53E3\u627E\u6D1B\u56E0\u9886\u53D6\u7559\u4E0B\u7684\u65E7\u5F2F\u5200\u3002",
            "\u6CBF\u88C2\u8C37\u968F\u540C\u4F34\u524D\u884C\uFF0C\u7559\u610F\u4F2A\u88C5\u6210\u5706\u77F3\u7684\u77F3\u9B54\u6728\u3002",
            "\u591C\u8425\u7F3A\u77F3\u7076\uFF1A\u8BF7\u653E\u7F6E\u8425\u5730\u77F3\u7076\u751F\u706B\u70E4\u8089\u3002",
            "\u524D\u5F80\u80CC\u98CE\u591C\u8425\uFF0C\u7528\u5E72\u67F4\u3001\u6728\u5934\u6216\u7164\u70B9\u706B\u70E4\u8089\u3002",
            "\u70E4\u8089\u597D\u4E86\uFF0C\u53F3\u952E\u8EAB\u8FB9\u4EFB\u4E00\u540C\u4F34\u7EE7\u7EED\u591C\u8425\u4EA4\u8C08\u3002",
            "\u542C\u5B8C\u827E\u8389\u4E1D\u7684\u8BDD\uFF0C\u53F3\u952E\u8EAB\u8FB9\u4EFB\u4E00\u540C\u4F34\u7EE7\u7EED\u56F4\u706B\u4EA4\u8C08\u3002",
            "\u524D\u5F80\u73AF\u5F62\u5C71\u53E3\uFF0C\u773A\u671B\u5229\u5361\u91CC\u65AF\u4E0E\u9ED1\u94C1\u57CE\u5821\u3002",
            "\u7B49\u961F\u91CC\u5176\u4ED6\u4EBA\u6B47\u597D\uFF0C\u518D\u4E00\u540C\u524D\u5F80\u73AF\u5F62\u5C71\u53E3\u3002",
            "\u5DF2\u7ECF\u770B\u8FC7\u5C71\u53E3\u4E86\uFF0C\u53F3\u952E\u8EAB\u8FB9\u4EFB\u4E00\u540C\u4F34\u5546\u8BAE\u4E0B\u4E00\u6B65\u3002"
    };
    /** All 24 real ROUTE labels in en_us.json. */
    private static final String[] ALL_24_EN_ROUTES = {
            "Head to the green-white market stall",
            "West alley to the bookshop display",
            "Return to the Boreas estate classroom",
            "Head to the courtyard outside the hall",
            "Enter the north-wing banquet hall",
            "Head to the field outside West Gate",
            "Head to the estate classroom",
            "Bring a wooden sword to the courtyard",
            "Meadow outside Roa: Turning Point 1",
            "Follow Ruijerd north to the settlement",
            "Migurd gate: talk to the gatekeeper",
            "The chief is coming. Wait a moment.",
            "Go to Chief Rocks's hearth to talk",
            "Wait for the party to finish resting",
            "Gate: bid Rowin and Rokari farewell",
            "Gate: free a slot for Rowin's blade",
            "Canyon ahead: watch for Stone Treant",
            "Place a Camp Stone Hearth, roast meat",
            "Night camp: light hearth, roast meat",
            "Meat is ready: talk to a companion",
            "Talk to a companion by the hearth",
            "Crater pass: look out toward Rikarisu",
            "Wait for the party to rest, then climb",
            "Crater pass: talk to a companion"
    };
    /** Longest real ROUTE labels used in the exhaustive obstacle matrix (no system-chat-only strings). */
    private static final String[] MATRIX_LABELS = {
            ALL_24_ZH_ROUTES[12], // chief_hearth (207px)
            ALL_24_ZH_ROUTES[15], // reclaim_blade (207px)
            ALL_24_ZH_ROUTES[20], // talk_spear (207px)
            ALL_24_ZH_ROUTES[21], // climb_pass (171px, frame 00240)
            ALL_24_EN_ROUTES[7],  // meet_court (200px)
            ALL_24_EN_ROUTES[2],  // study (199px)
            ALL_24_EN_ROUTES[16]  // treant_ahead (195px)
    };
    private static final String DIST_SUFFIX = " \u00B7 385m";

    public static void main(String[] args) {
        verifyCoreRules();
        verifyNarrowScreenCounterexamples();
        verifyTwoLineWrapAll24Routes();
        verifyChinesePunctuationSplits();
        verifyRightEdgeLatch();
        verifyExhaustiveMatrix();
        System.out.println("RoaWaypointHudGameTests: all assertions passed");
    }

    @GameTest(template = "empty")
    public static void waypointClearsSpellPanelToastAndBossBars(GameTestHelper h) {
        try {
            verifyCoreRules();
            verifyNarrowScreenCounterexamples();
            verifyTwoLineWrapAll24Routes();
            verifyChinesePunctuationSplits();
            verifyRightEdgeLatch();
            verifyExhaustiveMatrix();
        } catch (AssertionError failure) {
            h.fail(failure.getMessage());
            return;
        }
        h.succeed();
    }

    private static void verifyCoreRules() {
        // Exact 00240 screenshot case: 1600x900 @ GUI scale 3 (actual guiW = 534, plus 533 check), panel [10, 10, 175, 73], plateW = 233.
        int[] panel00240 = {10, 10, 175, 73};
        for (int w : new int[] {533, 534}) {
            var shifted = RoaWaypointHudLayout.place(w, 300, 233, PLATE_H, 0, panel00240, null, null, List.of());
            check(shifted.x() == 175 + 6 && shifted.y() == 6 && !shifted.wrapped(),
                    "00240 case (guiW=" + w + ") shifts right to panelRight + 6 at top: got " + shifted);

            // When spell panel closes, only idle ring [4, 4, 42, 42) remains; centered plate sits well right of 42 -> dead-center!
            var centered = RoaWaypointHudLayout.place(w, 300, 233, PLATE_H, 0, null, IDLE_RING, null, List.of());
            check(centered.x() == (w - 233) / 2 && centered.y() == 6 && !centered.wrapped(),
                    "Closed panel on normal screen returns to center (guiW=" + w + "): got " + centered);
        }

        // 1080p Auto (guiW = 480, guiH = 270) with wide spell panel [10, 10, 210, 85] and no 2-line fit (twoLinePlateW = 0):
        // falls back to drop-below centered at panelBottom + 3 = 88 (clear of crosshair [125..145)).
        int[] widePanel = {10, 10, 210, 85};
        var dropped = RoaWaypointHudLayout.place(480, 270, 290, PLATE_H, 0, widePanel, null, null, List.of());
        check(dropped.x() == (480 - 290) / 2 && dropped.y() == 85 + 3 && !dropped.wrapped(),
                "Overflow without 2-line fit drops below panel + 3 centered: got " + dropped);

        // Wide screen (guiW = 960): centered 290px plate sits at x = 335, completely clear of panel [10, 10, 210, 85].
        var wideCentered = RoaWaypointHudLayout.place(960, 540, 290, PLATE_H, 0, widePanel, null, null, List.of());
        check(wideCentered.x() == (960 - 290) / 2 && wideCentered.y() == 6 && !wideCentered.wrapped(),
                "Wide screen stays centered when panel does not collide: got " + wideCentered);

        // Single-line plateWidth preserves full 290px cap.
        check(RoaWaypointHudLayout.plateWidth(480, 280, 42) == 290, "plateWidth keeps full 290px cap at guiW=480");
        check(RoaWaypointHudLayout.plateWidth(320, 280, 42) == 290, "plateWidth keeps full 290px cap at guiW=320");
    }

    /** Dedicated regression tests for Codex 04:10's three narrow-screen counterexamples (drop-below fallback path). */
    private static void verifyNarrowScreenCounterexamples() {
        // 1. Medallion outer rim bottom (my + 13): 320x180, no open panel, two non-minimal untitled CourtSparring bars.
        //    Bar 2 medallion center is (60, 68), so actual drawn pixels reach Y = 80 (exclusive 81), NOT 74!
        List<int[]> twoMedallions = simulateCustomBossBars(320, 180, 0, null, 2);
        check(twoMedallions.size() == 2 && twoMedallions.get(1)[3] == 81,
                "Bar 2 outer drawn bottom must include medallion rim my+13=81, got " + (twoMedallions.size() == 2 ? twoMedallions.get(1)[3] : -1));
        var clearMedallion = RoaWaypointHudLayout.place(320, 180, 235, PLATE_H, 0, null, IDLE_RING, null, twoMedallions);
        check(!rectIntersects(clearMedallion.x(), clearMedallion.y(), clearMedallion.x() + 235, clearMedallion.y() + PLATE_H, twoMedallions.get(1)),
                "Waypoint must clear second medallion drawn bottom Y=81: got " + clearMedallion);
        check(!RoaWaypointHudLayout.hitsCrosshair(clearMedallion.x(), clearMedallion.y(), 235, PLATE_H, 160, 90),
                "Waypoint must also clear 320x180 crosshair Y=90+/-10: got " + clearMedallion);

        // 2. Crosshair avoidance when neither 1-line nor 2-line fits beside panel (twoLinePlateW = 0):
        int[] panel2Line = {10, 10, 175, 73};
        var dodge320 = RoaWaypointHudLayout.place(320, 180, 235, PLATE_H, 0, panel2Line, null, null, List.of());
        check(dodge320.y() == 100 && dodge320.x() == (320 - 235) / 2,
                "320x180 2-line panel must dodge crosshair to Y=100 centered: got " + dodge320);

        int[] panel4Line = {10, 10, 215, 95};
        var dodge427 = RoaWaypointHudLayout.place(427, 240, 290, PLATE_H, 0, panel4Line, null, null, List.of());
        check(dodge427.y() == 130 && dodge427.x() == (427 - 290) / 2,
                "427x240 4-line panel fallback must dodge crosshair to Y=130 centered: got " + dodge427);

        var upper427 = RoaWaypointHudLayout.place(427, 240, 290, PLATE_H, 0, panel2Line, null, null, List.of());
        check(upper427.y() == 76 && upper427.x() == (427 - 290) / 2,
                "427x240 2-line panel fallback keeps upper room above crosshair at Y=76: got " + upper427);

        var dodge320x240 = RoaWaypointHudLayout.place(320, 240, 290, PLATE_H, 0, panel4Line, null, null, List.of());
        check(dodge320x240.y() == 130 && dodge320x240.x() == 15,
                "320x240 4-line panel must dodge crosshair to Y=130 centered: got " + dodge320x240);
        check(dodge320x240.y() + PLATE_H + 1 <= 240 - 82,
                "320x240 dodged plate must clear worst-case bottom narration (top=158): got " + dodge320x240);

        // 3. Idle brass mana ring [4, 4, 42, 42) when not holding wand:
        var ring320Long = RoaWaypointHudLayout.place(320, 180, 290, PLATE_H, 0, null, IDLE_RING, null, List.of());
        check(ring320Long.y() == 45 && ring320Long.x() == 15,
                "320x180 290px route without 2-line fit drops below idle ring to Y=45: got " + ring320Long);

        var ring320Med = RoaWaypointHudLayout.place(320, 180, 235, PLATE_H, 0, null, IDLE_RING, null, List.of());
        check(ring320Med.x() == 48 && ring320Med.y() == 6,
                "320x180 235px route shifts right of idle ring to x=48 at top: got " + ring320Med);

        var ring427 = RoaWaypointHudLayout.place(427, 240, 290, PLATE_H, 0, null, IDLE_RING, null, List.of());
        check(ring427.x() == (427 - 290) / 2 && ring427.y() == 6,
                "427x240 without wand stays dead-center despite idle ring: got " + ring427);
    }

    /**
     * Verifies Claude 04:26's 2-line wrap rule across ALL 24 real ZH and ALL 24 real EN ROUTE labels:
     * on 427x240 (default window / 720p / 2K / 4K Auto) and 480x270 (1080p Auto), every single route fits at the top
     * beside the open spell panel (1-line when it fits, 2-line when 1-line overflows), never dropping over the crosshair
     * or Earth Wall preview. When 2 lines genuinely do not fit (e.g. 320 wide with wide panel), falls back below cleanly.
     */
    private static void verifyTwoLineWrapAll24Routes() {
        int distW = approxWidth(DIST_SUFFIX);
        // Realistic default-key ManaHud boxes:
        // ZH holding wand: [10, 10, 152, 73]; ZH casting Icicle Field / Earth Wall: [10, 10, 204, 95]
        // EN holding wand: [10, 10, 246, 73]; EN Earth Wall preview: [10, 10, 256, 95]
        int[][] zhCases = {{427, 240, 152, 73}, {427, 240, 204, 95}, {480, 270, 152, 73}, {480, 270, 204, 95}};
        for (int[] c : zhCases) {
            int guiW = c[0], guiH = c[1];
            int[] panel = {10, 10, c[2], c[3]};
            int rightRoom = RoaWaypointHudLayout.besideRoom(guiW, panel, null);
            for (String label : ALL_24_ZH_ROUTES) {
                int labelW = approxWidth(label);
                int singleW = RoaWaypointHudLayout.plateWidth(guiW, labelW, distW);
                int twoW = singleW > rightRoom ? simulateTwoLinePlateW(label, DIST_SUFFIX, distW, rightRoom) : 0;
                var pos = RoaWaypointHudLayout.place(guiW, guiH, singleW, PLATE_H, twoW, TWO_LINE_H, 0, panel, null, null, List.of());
                int expectedCenterX = (guiW - pos.plateW()) / 2;
                check(pos.y() == 6 && (pos.x() == panel[2] + 6 || (!pos.wrapped() && pos.x() == expectedCenterX)),
                        "ZH route must stay at top (centered or beside panel) on " + guiW + "x" + guiH + " (panelR=" + panel[2] + "): " + pos + " label=" + label);
                check(pos.x() + pos.plateW() <= guiW - 4,
                        "ZH beside-panel plate overflows right edge: " + pos);
                if (singleW > rightRoom) {
                    check(pos.wrapped() && pos.plateH() == TWO_LINE_H,
                            "Overflowing ZH route must wrap to 2 lines beside panel: " + pos);
                }
            }
        }

        int[][] enCases = {{427, 240, 246, 73}, {427, 240, 256, 95}, {480, 270, 246, 73}, {480, 270, 299, 95}};
        for (int[] c : enCases) {
            int guiW = c[0], guiH = c[1];
            int[] panel = {10, 10, c[2], c[3]};
            int rightRoom = RoaWaypointHudLayout.besideRoom(guiW, panel, null);
            for (String label : ALL_24_EN_ROUTES) {
                int labelW = approxWidth(label);
                int singleW = RoaWaypointHudLayout.plateWidth(guiW, labelW, distW);
                int twoW = singleW > rightRoom ? simulateTwoLinePlateW(label, DIST_SUFFIX, distW, rightRoom) : 0;
                var pos = RoaWaypointHudLayout.place(guiW, guiH, singleW, PLATE_H, twoW, TWO_LINE_H, 0, panel, null, null, List.of());
                int expectedCenterX = (guiW - pos.plateW()) / 2;
                check(pos.y() == 6 && (pos.x() == panel[2] + 6 || (!pos.wrapped() && pos.x() == expectedCenterX)),
                        "EN route must stay at top (centered or beside panel) on " + guiW + "x" + guiH + " (panelR=" + panel[2] + "): " + pos + " label=" + label);
                check(pos.x() + pos.plateW() <= guiW - 4,
                        "EN beside-panel plate overflows right edge: " + pos);
            }
        }

        // Also verify all 4 directional expansions of road_follow_dir (东边/南边/西边/北边 & east/south/west/north).
        String[] zhDirs = {"\u4E1C\u8FB9", "\u5357\u8FB9", "\u897F\u8FB9", "\u5317\u8FB9"};
        for (String dir : zhDirs) {
            String r = "\u8DDF\u7740\u745E\u6770\u8DEF\u5FB7\u5F80" + dir + "\u8D70\uFF0C\u805A\u843D\u5728\u5149\u67F1\u90A3\u8FB9\u3002";
            int sw = RoaWaypointHudLayout.plateWidth(427, approxWidth(r), distW);
            int twoW = simulateTwoLinePlateW(r, DIST_SUFFIX, distW, 213);
            var pos = RoaWaypointHudLayout.place(427, 240, sw, PLATE_H, twoW, TWO_LINE_H, 0, new int[] {10, 10, 204, 95}, null, null, List.of());
            check(pos.y() == 6 && pos.x() == 210 && pos.wrapped(), "ZH road_follow_dir(" + dir + ") must wrap cleanly at top: " + pos);
        }
        String[] enDirs = {"east", "south", "west", "north"};
        for (String dir : enDirs) {
            String r = "Follow Ruijerd " + dir + " to the settlement";
            int sw = RoaWaypointHudLayout.plateWidth(427, approxWidth(r), distW);
            int twoW = simulateTwoLinePlateW(r, DIST_SUFFIX, distW, 171);
            var pos = RoaWaypointHudLayout.place(427, 240, sw, PLATE_H, twoW, TWO_LINE_H, 0, new int[] {10, 10, 246, 73}, null, null, List.of());
            check(pos.y() == 6 && pos.x() == 252 && pos.wrapped(), "EN road_follow_dir(" + dir + ") must wrap cleanly at top: " + pos);
        }

        // Genuine 2-line overflow fallback: 320x240 with wide 215px panel (rightRoom = 95 < 112) -> falls back cleanly below!
        int[] narrowWidePanel = {10, 10, 215, 95};
        int narrowRoom = RoaWaypointHudLayout.besideRoom(320, narrowWidePanel, null);
        check(narrowRoom == 95, "Expected rightRoom=95 on 320 with panelR=215, got " + narrowRoom);
        int twoW = simulateTwoLinePlateW(ALL_24_ZH_ROUTES[12], DIST_SUFFIX, distW, narrowRoom);
        check(twoW == 0, "Tiny 95px slit must reject 2-line wrap so plate falls back cleanly below");
        var fallback = RoaWaypointHudLayout.place(320, 240, 271, PLATE_H, twoW, TWO_LINE_H, 0, narrowWidePanel, null, null, List.of());
        check(!fallback.wrapped() && fallback.y() == 130 && fallback.x() == (320 - 271) / 2,
                "320x240 slit fallback must drop below and clear crosshair: got " + fallback);
    }

    /**
     * Verifies Claude 04:40's direct punctuation split fix: all Chinese routes that wrap on 427x240 split cleanly at
     * their clause comma without chopping multi-character words (地炉, 洛因, 任一, 伪装, 利卡里斯) when line 2 is longer than line 1.
     */
    private static void verifyChinesePunctuationSplits() {
        int distW = approxWidth(DIST_SUFFIX);
        // 427x240 holding wand (panelR=152, rightRoom=265 -> maxTextW=239) and casting (panelR=204, rightRoom=213 -> maxTextW=187).
        int[] rooms = {265, 213};
        int[] checkIndices = {1, 8, 12, 14, 15, 16, 20, 23}; // bookshop, find, chief_hearth, farewell_gate, reclaim_blade, treant_ahead, talk_spear, talk_pass
        for (int room : rooms) {
            int maxTextW = room - RoaWaypointHudLayout.TWO_LINE_CHROME_W;
            for (int idx : checkIndices) {
                String label = ALL_24_ZH_ROUTES[idx];
                int split = RoaWaypointHudLayout.findPunctuationSplit(
                        label, distW, maxTextW, (s, e) -> approxWidth(label.substring(s, e)));
                check(split > 0, "Expected direct comma split for ZH route idx=" + idx + " in room=" + room + ": " + label);
                String l1 = label.substring(0, split);
                String l2 = label.substring(split).stripLeading();
                check(l1.endsWith("\uFF0C") || l1.endsWith("\uFF1A"),
                        "Line 1 must end cleanly at clause punctuation: l1=" + l1 + " l2=" + l2);
                check(approxWidth(l1) <= maxTextW && approxWidth(l2) + distW <= maxTextW,
                        "Punctuation-split lines must fit maxTextW=" + maxTextW + ": l1=" + l1 + " l2=" + l2);
            }
        }
        // Explicitly assert chief_hearth breaks at '进入村长洛克斯的屋子，' / '围着地炉商议往后的行程。' (never '围着地 / 炉')!
        String chief = ALL_24_ZH_ROUTES[12];
        int cs = RoaWaypointHudLayout.findPunctuationSplit(chief, distW, 239, (s, e) -> approxWidth(chief.substring(s, e)));
        check(chief.substring(0, cs).equals("\u8FDB\u5165\u6751\u957F\u6D1B\u514B\u65AF\u7684\u5C4B\u5B50\uFF0C")
                && chief.substring(cs).equals("\u56F4\u7740\u5730\u7089\u5546\u8BAE\u5F80\u540E\u7684\u884C\u7A0B\u3002"),
                "chief_hearth must split cleanly at comma without splitting 地炉: split=" + cs);
    }

    /** Verifies monotonic right-edge latching while staff panel stays open and immediate reset on close/resize. */
    private static void verifyRightEdgeLatch() {
        var latch = new RoaWaypointHudLayout.RightEdgeLatch();
        // Open panel at holding width 152
        int[] f1 = latch.apply(427, new int[] {10, 10, 152, 73});
        check(f1 != null && f1[2] == 152, "Initial panel right should be 152");
        // Cast spell: panel widens to 204
        int[] f2 = latch.apply(427, new int[] {10, 10, 204, 84});
        check(f2 != null && f2[2] == 204, "Widening cast should grow latched right to 204");
        // Finish cast: panel shrinks back to 152, latched right MUST stay 204 (zero jump!)
        int[] f3 = latch.apply(427, new int[] {10, 10, 152, 73});
        check(f3 != null && f3[2] == 204 && f3[3] == 73, "Shrinking while still open must hold right=204, got " + (f3 == null ? "null" : f3[2]));
        // Put staff away: panel closes -> immediate reset!
        int[] f4 = latch.apply(427, null);
        check(f4 == null, "Closing panel must return null immediately");
        // Re-equip staff: starts fresh at 152!
        int[] f5 = latch.apply(427, new int[] {10, 10, 152, 73});
        check(f5 != null && f5[2] == 152, "Re-opening after close must reset to 152, got " + (f5 == null ? "null" : f5[2]));
        // Window resize resets latch to new width's actual panel right
        latch.apply(427, new int[] {10, 10, 220, 73});
        int[] f6 = latch.apply(480, new int[] {10, 10, 152, 73});
        check(f6 != null && f6[2] == 152, "GUI resize must reset latch, got " + (f6 == null ? "null" : f6[2]));
    }

    private static void verifyExhaustiveMatrix() {
        int distW = approxWidth(DIST_SUFFIX);
        int checked = 0;
        for (int[] screen : SCREEN_SIZES) {
            int guiW = screen[0], guiH = screen[1];
            int cx = guiW / 2, cy = guiH / 2;
            int[][] panels = {
                    null,
                    {10, 10, 10 + Math.min(138, guiW - 20), 10 + 42},
                    {10, 10, 10 + Math.min(165, guiW - 20), 10 + 63},
                    {10, 10, 10 + Math.min(215, guiW - 20), 10 + 85}
            };
            int[][] toasts = {
                    null,
                    {guiW - 124, 0, guiW, 28},
                    {guiW - 148, 0, guiW, 28},
                    {guiW - 148, 32, guiW, 60}
            };
            int[] vanillaBottoms = {0, 18, 37};

            for (String label : MATRIX_LABELS) {
                int maxPlateW = Math.min(290, Math.max(120, guiW - 24));
                int maxLabelW = Math.max(40, maxPlateW - (28 + distW));
                int labelW = Math.min(approxWidth(label), maxLabelW);
                int singleW = RoaWaypointHudLayout.plateWidth(guiW, labelW, distW);

                for (int[] panel : panels) {
                    int[] idleRing = panel == null ? IDLE_RING : null;
                    int rightRoom = RoaWaypointHudLayout.besideRoom(guiW, panel, idleRing);
                    int twoW = (rightRoom > 0 && singleW > rightRoom)
                            ? simulateTwoLinePlateW(label, DIST_SUFFIX, distW, rightRoom) : 0;
                    for (int[] toast : toasts) {
                        for (int vb : vanillaBottoms) {
                            for (int bossMode = 0; bossMode <= 2; bossMode++) {
                                List<int[]> bosses = simulateCustomBossBars(guiW, guiH, vb, panel, bossMode);
                                var pos = RoaWaypointHudLayout.place(
                                        guiW, guiH, singleW, PLATE_H, twoW, TWO_LINE_H,
                                        vb, panel, idleRing, toast, bosses);
                                int x0 = pos.x(), y0 = pos.y();
                                int x1 = x0 + pos.plateW(), y1 = y0 + pos.plateH();
                                String ctx = "gui=" + guiW + "x" + guiH + " wrapped=" + pos.wrapped()
                                        + " size=" + pos.plateW() + "x" + pos.plateH()
                                        + " vb=" + vb + " bossMode=" + bossMode + " pos=(" + x0 + "," + y0 + ")";

                                check(x0 - 1 >= 0 && x1 + 1 <= guiW && y0 >= 0 && y1 + 1 <= guiH,
                                        "Offscreen: " + ctx);
                                if (vb > 0) check(y0 >= vb, "Overlaps vanilla boss bar: " + ctx);
                                if (panel != null) {
                                    check(!rectIntersects(x0, y0, x1, y1, panel), "Overlaps spell panel: " + ctx);
                                }
                                if (idleRing != null) {
                                    check(!rectIntersects(x0, y0, x1, y1, idleRing), "Overlaps idle mana ring: " + ctx);
                                }
                                if (toast != null) {
                                    check(!rectIntersects(x0, y0, x1, y1, toast), "Overlaps diary toast: " + ctx);
                                }
                                for (int[] boss : bosses) {
                                    check(!rectIntersects(x0, y0, x1, y1, boss), "Overlaps custom boss bar: " + ctx);
                                }
                                check(!RoaWaypointHudLayout.hitsCrosshair(x0, y0, pos.plateW(), pos.plateH(), cx, cy),
                                        "Overlaps crosshair: " + ctx);
                                if (guiH >= 240) {
                                    check(y1 + 1 <= guiH - 82, "Overlaps bottom narration on standard screen: " + ctx);
                                }
                                checked++;
                            }
                        }
                    }
                }
            }
        }
        check(checked == SCREEN_SIZES.length * MATRIX_LABELS.length * 4 * 4 * 3 * 3, "Unexpected matrix count: " + checked);
    }

    /** Headless mirror of RoaWaypointClient.fitTwoLines using exact findPunctuationSplit + candidateWrapWidths. */
    private static int simulateTwoLinePlateW(String label, String distText, int distW, int rightRoom) {
        if (rightRoom < 112) return 0;
        int maxTextW = rightRoom - RoaWaypointHudLayout.TWO_LINE_CHROME_W;
        if (maxTextW < RoaWaypointHudLayout.MIN_TWO_LINE_TEXT_W) return 0;
        int punctSplit = RoaWaypointHudLayout.findPunctuationSplit(
                label, distW, maxTextW, (s, e) -> approxWidth(label.substring(s, e)));
        if (punctSplit > 0) {
            int w1 = approxWidth(label.substring(0, punctSplit));
            int w2 = approxWidth(label.substring(punctSplit).stripLeading());
            if (w1 <= maxTextW && w2 + distW <= maxTextW) {
                int blockW = Math.max(w1, w2 + distW);
                return Math.min(rightRoom, Math.max(112, blockW + RoaWaypointHudLayout.TWO_LINE_CHROME_W));
            }
        }
        int fullLabelW = approxWidth(label);
        int[] candidates = RoaWaypointHudLayout.candidateWrapWidths(
                label, fullLabelW, distW, maxTextW, end -> approxWidth(label.substring(0, end)));
        int bestPlateW = 0;
        int bestScore = Integer.MAX_VALUE;
        for (int limit : candidates) {
            List<String> parts = splitLines(label, limit);
            if (parts.size() != 2) continue;
            String s1 = parts.get(0), s2 = parts.get(1);
            if (s1.isEmpty() || s2.isEmpty()) continue;
            int w1 = approxWidth(s1), w2 = approxWidth(s2);
            if (w1 > maxTextW || w2 + distW > maxTextW) continue;
            char first2 = s2.charAt(0);
            boolean badLead = "\u3002\uFF0C\u3001\uFF1A\uFF1B\uFF01\uFF1F.,:;!?".indexOf(first2) >= 0;
            char last1 = s1.charAt(s1.length() - 1);
            boolean goodBreak = "\uFF0C\uFF1A\uFF1B\u3001,:;".indexOf(last1) >= 0;
            int score = (badLead ? 100_000 : 0) + (w2 < 18 ? 10_000 : 0)
                    + (goodBreak && w1 * 3 >= fullLabelW ? -48 : 0) + Math.abs(w1 - (w2 + distW));
            if (score < bestScore) {
                bestScore = score;
                int blockW = Math.max(w1, w2 + distW);
                bestPlateW = Math.min(rightRoom, Math.max(112, blockW + RoaWaypointHudLayout.TWO_LINE_CHROME_W));
            }
        }
        if (bestPlateW > 0) return bestPlateW;
        if (fullLabelW <= maxTextW && distW <= maxTextW) {
            String trimmed = distText.stripLeading();
            int blockW = Math.max(fullLabelW, approxWidth(trimmed));
            return Math.min(rightRoom, Math.max(112, blockW + RoaWaypointHudLayout.TWO_LINE_CHROME_W));
        }
        return 0;
    }

    private static List<String> splitLines(String text, int maxW) {
        List<String> lines = new ArrayList<>(3);
        StringBuilder cur = new StringBuilder();
        int i = 0, n = text.length();
        while (i < n) {
            char ch = text.charAt(i);
            if (ch == ' ') {
                if (cur.length() > 0 && approxWidth(cur + " ") <= maxW) cur.append(' ');
                else if (cur.length() > 0) {
                    lines.add(cur.toString().stripTrailing());
                    cur.setLength(0);
                }
                i++;
                continue;
            }
            String tok;
            if (ch < 128) {
                int j = i;
                while (j < n && text.charAt(j) < 128 && text.charAt(j) != ' ') j++;
                tok = text.substring(i, j);
                i = j;
            } else {
                tok = String.valueOf(ch);
                i++;
            }
            if (cur.length() == 0) {
                if (approxWidth(tok) <= maxW) {
                    cur.append(tok);
                } else {
                    for (int k = 0; k < tok.length(); k++) {
                        char c = tok.charAt(k);
                        if (cur.length() > 0 && approxWidth(cur.toString() + c) > maxW) {
                            lines.add(cur.toString());
                            cur.setLength(0);
                        }
                        cur.append(c);
                    }
                }
            } else if (approxWidth(cur + tok) <= maxW) {
                cur.append(tok);
            } else {
                lines.add(cur.toString().stripTrailing());
                cur.setLength(0);
                cur.append(tok);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString().stripTrailing());
        return lines;
    }

    /**
     * Mirrors BossBarHud's top-region custom boss bar layout and true outer drawn bounds (including medallion rim my+13):
     * 0 = none, 1 = Paul duel, 2 = Court sparring (2 stacked untitled bars).
     */
    private static List<int[]> simulateCustomBossBars(int guiW, int guiH, int vanillaBottom, int[] panel, int mode) {
        if (mode == 0) return List.of();
        int top = vanillaBottom > 0 ? vanillaBottom + 3 : 4;
        int limit = guiH / 2 - 12;
        int besideTop = top;
        List<int[]> drawn = new ArrayList<>(2);
        int count = mode == 1 ? 1 : 2;
        for (int k = 0; k < count; k++) {
            int phases = mode == 1 ? 2 : 1;
            boolean sealable = mode == 1;
            boolean hasTitle = mode == 1;
            int nameW = mode == 1 ? 72 : 114;
            int[] at = null; // {left, top, right, layoutBottom, drawnBottom}
            for (int compact = 0; compact <= 4 && at == null; compact++) {
                int[] tried = bossLayout(guiW, top, compact, 0, guiW, phases, sealable, hasTitle, nameW);
                if (panel != null && boxHits(tried, panel)) {
                    tried = bossLayout(guiW, top, compact, panel[2] + 6, guiW - 4, phases, sealable, hasTitle, nameW);
                }
                if ((panel == null || !boxHits(tried, panel)) && tried[3] <= limit) at = tried;
            }
            for (int compact = 0; compact <= 4 && at == null && panel != null; compact++) {
                int[] tried = bossLayout(guiW, Math.max(top, panel[3] + 3), compact, 0, guiW, phases, sealable, hasTitle, nameW);
                if (tried[3] <= limit) at = tried;
            }
            if (at == null && panel != null) {
                int marks = 7 * phases + (sealable ? 9 : 0);
                int left = panel[2] + 4;
                int room = guiW - 4 - left;
                int fixed = 6 + 2 + 4 + marks;
                int fill = Math.max(40, Math.min(160, room - nameW - fixed));
                int w = nameW;
                if (w + fixed + fill > room) {
                    int keep = room - fixed - fill - 6;
                    if (keep >= 8) w = keep + 6;
                    else w = -1;
                }
                if (w >= 0 && besideTop + 9 <= limit) {
                    int bx = left + w + 6;
                    int tx = bx + fill + 2 + 4;
                    at = new int[] {left, besideTop, tx + 7 * phases + (sealable ? 9 : 0) + 1, besideTop + 9, besideTop + 9};
                }
            }
            if (at == null) break;
            drawn.add(new int[] {at[0], at[1], at[2], at[4]});
            int below = at[3] + 4;
            top = Math.max(top, below);
            if (panel == null || at[1] < panel[3]) besideTop = Math.max(besideTop, below);
        }
        return drawn;
    }

    /** Returns {left, top, right, layoutBottom, drawnOuterBottom}. */
    private static int[] bossLayout(int screenW, int top, int compact, int from, int to,
                                    int phases, boolean sealable, boolean hasTitle, int nameW) {
        int room = to - from;
        int longest = Math.min((int) (screenW * 0.7F), room - 8);
        if (compact == 4) {
            int marks = 7 * phases + (sealable ? 9 : 0);
            int fill = Math.max(40, Math.min(160, longest - nameW - 12 - marks));
            int total = nameW + 6 + fill + 2 + 4 + marks;
            int x0 = from + (room - total) / 2;
            int bx = x0 + nameW + 6;
            int tx = bx + fill + 2 + 4;
            return new int[] {x0, top, tx + 7 * phases + (sealable ? 9 : 0) + 1, top + 9, top + 9};
        }
        boolean titled = compact < 2 && hasTitle;
        int plateH = titled ? 23 : (hasTitle ? 13 : 15);
        int rightExtra = (sealable ? 28 : 14) + 11 * (phases - 1);
        int fill = Math.max(120, Math.min(264, longest - 29 - rightExtra));
        int group = fill + 29 + rightExtra;
        int cx = (from + to) / 2;
        int mx = from + (room - group) / 2 + 12;
        int my = top + plateH + 12;
        int bx = mx + 10;
        int by = my - 5;
        int bw = fill + 6;
        int tx = bx + bw;
        int sx = tx + 18 + 11 * (phases - 1);
        int pw = Math.max(nameW, titled ? 40 : 0) + 14;
        int px = cx - pw / 2;
        int lines = (hasTitle && compact < 3) ? (compact == 0 ? 2 : 1) : 0;
        int lineW = lines > 0 ? Math.min(240, Math.max(40, Math.min(300, room - 40))) : 0;
        int height = lines == 0 ? (by + 11 - top) : (by + 11 + 5 + 11 * lines - top);
        int left = Math.min(px - 6, mx - 12);
        int right = Math.max(px + pw + 6, sealable ? sx + 13 : tx + 15 + 11 * (phases - 1));
        if (lines > 0) {
            int w = lineW + 12;
            int lx0 = cx - w / 2;
            left = Math.min(left, lx0);
            right = Math.max(right, lx0 + w);
        }
        int layoutBottom = top + height;
        int drawnBottom = Math.max(layoutBottom, my + 13);
        return new int[] {left, top, right, layoutBottom, drawnBottom};
    }

    private static boolean boxHits(int[] rect, int[] box) {
        return box[0] - 2 < rect[2] && box[2] + 2 > rect[0] && box[1] - 2 < rect[3] && box[3] + 2 > rect[1];
    }

    private static boolean rectIntersects(int ax0, int ay0, int ax1, int ay1, int[] b) {
        return ax0 < b[2] && ax1 > b[0] && ay0 < b[3] && ay1 > b[1];
    }

    private static int approxWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 128) {
                if ("i!.,|:;'".indexOf(c) >= 0) w += 2;
                else if ("l`".indexOf(c) >= 0) w += 3;
                else if ("I[]t ".indexOf(c) >= 0) w += 4;
                else if ("fk(){}<>\"*".indexOf(c) >= 0) w += 5;
                else if (c == '@' || c == '~') w += 7;
                else w += 6;
            } else if (c == '\u00B7') {
                w += 2;
            } else if (c == '\u2014' || c == '\u2013' || c == '\u2026') {
                w += 6;
            } else {
                w += 9;
            }
        }
        return w;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private RoaWaypointHudGameTests() {}
}
