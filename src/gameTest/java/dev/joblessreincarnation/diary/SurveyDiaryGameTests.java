package dev.joblessreincarnation.diary;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.DiaryFacts.Fact;
import dev.joblessreincarnation.diary.DiaryFacts.When;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.network.DiarySnapshotPayload.Page;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurveyDiaryGameTests {
    private static final ResourceLocation TABLE =
            ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "diary/nodes.json");
    private static final String SURVEY = "diary.jobless_reincarnation.survey.";
    private static final List<String> LEGACY_PAGES = List.of(
            "birth", "greyrat_home", "first_spell", "first_sword_lesson", "meet_sylphiette", "sylphiette_first_lesson",
            "paul_duel", "mire_slow", "water_shield_block", "water_course", "fire_course", "icicle_course",
            "exam_invitation", "exam_meeting", "exam_demonstration", "graduation", "roa_departure", "roa_arrival",
            "roa_tutor", "roa_first_lesson", "roa_sunday", "roa_banquet", "roa_aligned", "roa_birthday10",
            "roa_turning_point", "tp1", "camp_ruijerd", "migurd_village");
    // Choose a played order distinct from the defined order of all six types.
    private static final List<String> OBSERVATION_ORDER = List.of(
            "survey_wreck", "survey_ruins", "survey_bones", "survey_mine", "survey_hunters", "survey_salt_fall");
    private static final Set<When> CAMP_CONDITIONS = Set.of(When.SHARED_TP1, When.VOYAGE_READY);
    private static final String ROAD_ADVICE = "diary.jobless_reincarnation.camp_ruijerd.road_hint_plain";
    private static final String VOYAGE_ADVICE = "diary.jobless_reincarnation.hint.voyage_ready";

    @GameTest(template = "empty")
    public static void surveyDiaryStillReadsTheTwentyEightPageTableAndOldMemories(GameTestHelper h) throws IOException {
        checkLegacy(readTable(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyDiarySavedNamesCannotReplaceThisReadersServerFacts(GameTestHelper h) {
        checkPersonal(current(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyDiaryFollowsPersonalObservationOrderAfterStoryAndKeepsRouteAdvice(GameTestHelper h) {
        checkOrderAndAdvice(current(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyDiaryAllThirtyFourPagesCrossTheWireUsingOnlyStaticKeys(GameTestHelper h) throws IOException {
        checkAllPages(readTable(h), current(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyDiaryAcceptsFortyPagesAndDeniesOversizedCounts(GameTestHelper h) {
        checkLimit();
        h.succeed();
    }

    static void checkLegacy(JsonObject definitions) throws IOException {
        DiaryNodes legacy = legacyTable(definitions);
        var memories = new ArrayList<>(LEGACY_PAGES.stream().map(SurveyDiaryGameTests::legacyMemoryId).toList());
        memories.add("unknown_future_memory");
        var history = new DiaryHistory(memories, true);
        var encoded = DiaryHistory.CODEC.encodeStart(JsonOps.INSTANCE, history).getOrThrow();
        var restored = DiaryHistory.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        require(history.equals(restored), "Keep old memory ids, unrecognized memory, order, and issuance");
        var facts = new DiaryFacts(legacyFacts(), CAMP_CONDITIONS);
        require(legacy.remember(restored, facts) == restored, "Reading an already learned old table is idempotent");
        DiaryNodes.View view = legacy.view(restored, facts);
        require(pageIds(view).equals(LEGACY_PAGES), "Preserve the order of all 28 old pages");
        assertAdvice(view, VOYAGE_ADVICE);
    }

    static void checkPersonal(DiaryNodes table) {
        // Deliberately make no real players or save edits. Only each reader's trusted fact set differs.
        var base = EnumSet.of(Fact.BIRTH, Fact.CAMP_RUIJERD);
        var readerA = EnumSet.copyOf(base);
        readerA.add(survey("survey_wreck"));
        var readerB = EnumSet.copyOf(base);
        readerB.add(survey("survey_salt_fall"));

        var claimed = new ArrayList<>(List.of("birth", "camp_ruijerd", "migurd_village"));
        claimed.addAll(OBSERVATION_ORDER);
        claimed.add("survey_wreck");
        claimed.add("survey_unknown_future");
        var untrustedHistory = new DiaryHistory(claimed, true);

        var withoutSurvey = new DiaryFacts(base, CAMP_CONDITIONS);
        DiaryNodes.View noSurvey = table.view(untrustedHistory, withoutSurvey);
        require(pageIds(noSurvey).equals(List.of("birth", "tp1", "camp_ruijerd")),
                "Forged survey and village memory ids must confer no visible personal pages");

        var a = new DiaryFacts(readerA, CAMP_CONDITIONS);
        var b = new DiaryFacts(readerB, CAMP_CONDITIONS);
        List<String> aPages = List.of("birth", "tp1", "camp_ruijerd", "survey_wreck");
        List<String> bPages = List.of("birth", "tp1", "camp_ruijerd", "survey_salt_fall");
        require(pageIds(table.view(untrustedHistory, a)).equals(aPages), "Viewer A sees only the A observation once");
        require(pageIds(table.view(untrustedHistory, b)).equals(bPages), "Copied ids cannot give viewer B the A observation");

        var confirmed = table.remember(DiaryHistory.EMPTY, a);
        DiaryNodes.View first = table.view(confirmed, a);
        require(pageIds(first).equals(aPages), "A real new fact appends its own page");
        var repeat = table.remember(confirmed, a);
        require(repeat == confirmed && table.view(repeat, a).equals(first),
                "A repeated observation has neither a new memory nor a new projection to announce");
    }

    static void checkOrderAndAdvice(DiaryNodes table) {
        var fact = EnumSet.of(Fact.BIRTH, Fact.GREYRAT_HOME);
        var history = table.remember(DiaryHistory.EMPTY, new DiaryFacts(fact, CAMP_CONDITIONS));

        fact.add(survey(OBSERVATION_ORDER.getFirst()));
        history = table.remember(history, new DiaryFacts(fact, CAMP_CONDITIONS));
        fact.add(Fact.TP1_ARRIVAL);
        fact.add(Fact.CAMP_RUIJERD);
        history = table.remember(history, new DiaryFacts(fact, CAMP_CONDITIONS));
        for (String id : OBSERVATION_ORDER.subList(1, OBSERVATION_ORDER.size())) {
            fact.add(survey(id));
            history = table.remember(history, new DiaryFacts(fact, CAMP_CONDITIONS));
        }

        var camp = table.view(history, new DiaryFacts(fact, CAMP_CONDITIONS));
        require(pageIds(camp).equals(orderAfter(List.of("birth", "greyrat_home", "tp1", "camp_ruijerd"))),
                "Story stays ahead of surveys even when the first site was observed before meeting the companions");
        assertAdvice(camp, ROAD_ADVICE);
        var staff = table.view(history, new DiaryFacts(fact, Set.of(When.SHARED_TP1, When.VOYAGE_READY, When.VOYAGE_STAFF)));
        assertAdvice(staff, "diary.jobless_reincarnation.hint.voyage_staff");

        fact.add(Fact.MIGURD_VILLAGE);
        var atVillage = new DiaryFacts(fact, CAMP_CONDITIONS);
        history = table.remember(history, atVillage);
        var arrived = table.view(history, atVillage);
        require(pageIds(arrived).equals(orderAfter(List.of("birth", "greyrat_home", "tp1", "camp_ruijerd", "migurd_village"))),
                "Arrival remains after the camp and before surveys, in the reader's played order");
        assertAdvice(arrived, VOYAGE_ADVICE);
    }

    static void checkAllPages(JsonObject definitions, DiaryNodes table) throws IOException {
        DiaryNodes legacy = legacyTable(definitions);
        var oldFacts = legacyFacts();
        var oldState = new DiaryFacts(oldFacts, CAMP_CONDITIONS);
        var oldHistory = legacy.remember(DiaryHistory.EMPTY, oldState);
        var oldPages = legacy.view(oldHistory, oldState).pages();

        var history = oldHistory;
        var earned = EnumSet.copyOf(oldFacts);
        for (String id : OBSERVATION_ORDER) {
            earned.add(survey(id));
            history = table.remember(history, new DiaryFacts(earned, CAMP_CONDITIONS));
        }
        var fullState = new DiaryFacts(earned, CAMP_CONDITIONS);
        require(legacy.remember(history, fullState) == history && legacy.view(history, fullState).pages().equals(oldPages),
                "An old table hides the six unsupported pages without deleting their history");
        var all = table.view(history, fullState);
        require(oldPages.size() == 28 && all.pages().size() == 34 && all.pages().subList(0, 28).equals(oldPages),
                "The full diary is 28 unchanged legacy pages followed by six surveys");
        require(pageIds(all).equals(orderAfter(LEGACY_PAGES)), "Every survey type occurs once and in observation order");
        for (Page page : all.pages().subList(28, 34)) {
            String key = SURVEY + page.id().substring("survey_".length());
            require(page.titleKey().equals(key + ".title") && page.bodyKeys().equals(List.of(key + ".body")),
                    "Survey pages use the approved coordinate-free translation keys for " + page.id());
        }
        assertAdvice(all, VOYAGE_ADVICE);
        var snapshot = new DiarySnapshotPayload(0x1_0000_0103L, all.pages(), all.advice(), true, false);
        roundTrip(snapshot, true);
    }

    static void checkLimit() {
        var pages = new ArrayList<Page>();
        for (int i = 0; i < 40; i++) {
            pages.add(new Page("test_page_" + i, SURVEY + "bones.title", List.of(SURVEY + "bones.body")));
        }
        roundTrip(new DiarySnapshotPayload(1, pages, Optional.empty(), false, true), false);
        pages.add(new Page("test_page_overflow", SURVEY + "bones.title", List.of(SURVEY + "bones.body")));
        rejects(() -> new DiarySnapshotPayload(1, pages, Optional.empty(), false, false),
                "Constructor must refuse 41 pages");

        var invalid = new FriendlyByteBuf(Unpooled.buffer());
        try {
            invalid.writeVarLong(1);
            invalid.writeVarInt(41);
            // No row data follows. The decoder must refuse the count before touching individual pages.
            rejects(() -> DiarySnapshotPayload.STREAM_CODEC.decode(invalid), "Wire decoder must reject 41 at the count");
        } finally {
            invalid.release();
        }
    }

    private static void roundTrip(DiarySnapshotPayload snapshot, boolean assertStaticWire) {
        var encoded = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DiarySnapshotPayload.STREAM_CODEC.encode(encoded, snapshot);
            if (assertStaticWire) verifyStaticWire(snapshot, encoded);
            require(DiarySnapshotPayload.STREAM_CODEC.decode(encoded).equals(snapshot) && !encoded.isReadable(),
                    "The real diary codec preserves every page, order, advice and display flag");
        } finally {
            encoded.release();
        }
    }

    private static void verifyStaticWire(DiarySnapshotPayload snapshot, FriendlyByteBuf actual) {
        var keysOnly = new FriendlyByteBuf(Unpooled.buffer());
        try {
            keysOnly.writeVarLong(snapshot.revision());
            keysOnly.writeVarInt(snapshot.pages().size());
            for (Page page : snapshot.pages()) {
                keysOnly.writeUtf(page.id());
                keysOnly.writeUtf(page.titleKey());
                keysOnly.writeVarInt(page.bodyKeys().size());
                for (String bodyKey : page.bodyKeys()) keysOnly.writeUtf(bodyKey);
            }
            keysOnly.writeBoolean(snapshot.advice().isPresent());
            if (snapshot.advice().isPresent()) {
                var advice = snapshot.advice().get();
                keysOnly.writeUtf(advice.pageId());
                keysOnly.writeUtf(advice.textKey());
            }
            keysOnly.writeBoolean(snapshot.announce());
            keysOnly.writeBoolean(snapshot.openBook());
            keysOnly.writeBoolean(false); // No chart may be disclosed by a text-only snapshot.
            require(ByteBufUtil.equals(keysOnly, actual), "Diary wire must not include positions, UUIDs, or other extra fields");
        } finally {
            keysOnly.release();
        }
    }

    private static DiaryNodes current(GameTestHelper h) {
        return DiaryNodes.current(h.getLevel().getServer().getResourceManager());
    }

    private static JsonObject readTable(GameTestHelper h) throws IOException {
        try (var input = h.getLevel().getServer().getResourceManager().open(TABLE)) {
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static DiaryNodes legacyTable(JsonObject configured) throws IOException {
        var legacy = configured.deepCopy();
        var oldRows = new JsonArray();
        for (var node : configured.getAsJsonArray("nodes")) {
            if (LEGACY_PAGES.contains(node.getAsJsonObject().get("id").getAsString())) oldRows.add(node.deepCopy());
        }
        require(oldRows.size() == LEGACY_PAGES.size(), "Fixture requires the 28 shipped page ids");
        legacy.add("nodes", oldRows);
        return DiaryNodes.parse(new ByteArrayInputStream(legacy.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static EnumSet<Fact> legacyFacts() {
        var earned = EnumSet.noneOf(Fact.class);
        for (String id : LEGACY_PAGES) earned.add(Fact.valueOf(legacyMemoryId(id).toUpperCase(Locale.ROOT)));
        return earned;
    }

    private static String legacyMemoryId(String page) {
        return page.equals("tp1") ? "tp1_arrival" : page;
    }

    private static Fact survey(String id) {
        Fact found = Fact.valueOf(id.toUpperCase(Locale.ROOT));
        require(found.getSerializedName().equals(id), "Survey fact and node id must share their lowercase name");
        return found;
    }

    private static List<String> pageIds(DiaryNodes.View view) {
        return view.pages().stream().map(Page::id).toList();
    }

    private static List<String> orderAfter(List<String> story) {
        var expected = new ArrayList<>(story);
        expected.addAll(OBSERVATION_ORDER);
        return expected;
    }

    private static void assertAdvice(DiaryNodes.View view, String key) {
        var advice = view.advice().orElseThrow(() -> new AssertionError("Missing story advice: " + key));
        require(advice.textKey().equals(key) && advice.pageId().equals(view.pages().getLast().id()),
                "The appropriate story hint must remain available on the latest diary page");
    }

    private static void rejects(Runnable call, String message) {
        try {
            call.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private SurveyDiaryGameTests() {}
}
