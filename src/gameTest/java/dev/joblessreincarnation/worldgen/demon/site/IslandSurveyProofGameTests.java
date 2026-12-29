package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandSurveyProofGameTests {
    private static final DemonAtlas ATLAS = new DemonAtlas(945601272413284209L);
    private static final Island MAIN = ATLAS.main();
    private static final Island WILD = ATLAS.wild(-1, 1).orElseThrow();
    private static final UUID WORLD = UUID.fromString("14000000-0000-4000-8000-000000000001");
    private static final UUID ELSEWHERE = UUID.fromString("14000000-0000-4000-8000-000000000002");
    private static final UUID READER = UUID.fromString("14000000-0000-4000-8000-000000000003");
    private static final UUID GUEST = UUID.fromString("14000000-0000-4000-8000-000000000004");
    private static final String FUTURE = "survey_proof_fixture_future";
    // Stress a large populated ledger without imposing a new gameplay limit on a server.
    private static final int CAPACITY_PROBES = 1024;

    @GameTest(template = "empty")
    public static void surveyProofRequiresThreeExactPersonalSites(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        var main = core(MAIN, true);
        var wild = core(WILD, true);
        var bones = main.get(0);
        var wreck = main.get(1);
        var mine = main.get(2);

        visit(h, data, WORLD, READER, bones);
        visit(h, data, WORLD, READER, wreck);
        visit(h, data, WORLD, GUEST, mine);
        visit(h, data, ELSEWHERE, READER, mine);
        visit(h, data, WORLD, READER, wild.get(2));
        var moved = new Site(mine.layoutVersion(), mine.main(), mine.islandColumn(), mine.islandRow(),
                mine.id(), mine.origin().east());
        visit(h, data, WORLD, READER, moved);

        reject(h, data, WORLD, READER, MAIN, main,
                "A third sighting at another origin, island, world or player cannot fill this slot");
        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck, wild.get(2)),
                "Even three actual sightings must belong to the requested island");
        h.assertValueEqual(data.selected(WORLD, READER), 0, "The missing original mine keeps the relief locked");

        visit(h, data, WORLD, READER, mine);
        var salt = site(MAIN, "salt_fall", 0, -20);
        visit(h, data, WORLD, READER, salt);
        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck), "Two core sites are insufficient");
        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck, mine, salt), "Four sites are not a core");
        reject(h, data, WORLD, READER, MAIN, List.of(bones, mine, moved),
                "Two observed origins of the same type cannot count twice");

        // Load synthetic complete tags to exercise the second validation boundary in recordSurvey.
        // The real investigation entry point only writes evidence after verifying the actual site.
        var offIsland = new Site(mine.layoutVersion(), mine.main(), mine.islandColumn(), mine.islandRow(),
                mine.id(), mine.origin().east(MAIN.reach() + 32));
        var wrongLayout = new Site(DemonAtlas.VERSION + 1, mine.main(), mine.islandColumn(), mine.islandRow(),
                mine.id(), mine.origin());
        var snapshot = save(h, data);
        var observed = snapshot.getCompound("survey_1");
        observed.putByte(key(WORLD, READER, offIsland), (byte) 3);
        observed.putByte(key(WORLD, READER, wrongLayout), (byte) 3);
        data = IslandDiscoveryData.load(snapshot, h.getLevel().registryAccess());

        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck, offIsland),
                "A saved row with the right island label but coordinates outside that island is invalid");
        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck, wrongLayout),
                "A saved row from another layout version is invalid");
        h.assertTrue(data.recordSurvey(WORLD, READER, MAIN, main), "Three exact personal current sites complete the island");
        h.assertValueEqual(data.selected(WORLD, READER), CoastMark.of(MAIN), "The owner selects the real main island mark");
        h.assertValueEqual(data.selected(WORLD, GUEST), 0, "The guest's one sighting stays independent");
        h.assertValueEqual(data.selected(ELSEWHERE, READER), 0, "The other world's one sighting stays independent");
        reject(h, data, WORLD, READER, MAIN, List.of(bones, wreck, offIsland),
                "Rechecking an unlocked island still requires a valid core");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyProofCountsOnlyTwoCurrentSealsAtTheSameRuin(GameTestHelper h) {
        var core = core(MAIN, false);
        var ruin = core.get(2);
        var old = save(h, new IslandDiscoveryData());
        old.getCompound("visits").putByte(key(WORLD, READER, ruin), (byte) 3);
        var data = IslandDiscoveryData.load(old, h.getLevel().registryAccess());
        visit(h, data, WORLD, READER, core.get(0));
        visit(h, data, WORLD, READER, core.get(1));
        h.assertTrue(data.completed(WORLD, READER, ruin), "The legacy dual-seal craft receipt still exists");
        reject(h, data, WORLD, READER, MAIN, core, "A legacy craft receipt cannot complete the survey");

        h.assertValueEqual(data.examine(WORLD, READER, ruin, Half.FIRST, Origin.CURRENT), Change.HALF,
                "The old receipt supplies no current survey half");
        data.examine(WORLD, READER, ruin, Half.SECOND, Origin.MIXED);
        reject(h, data, WORLD, READER, MAIN, core, "A current half plus a mixed-generation half remains incomplete");

        var otherRuin = new Site(ruin.layoutVersion(), ruin.main(), ruin.islandColumn(), ruin.islandRow(),
                ruin.id(), ruin.origin().north());
        h.assertValueEqual(data.examine(WORLD, READER, otherRuin, Half.SECOND, Origin.CURRENT), Change.HALF,
                "A second seal at a different origin remains another site's own half");
        data = reopen(h, data);
        reject(h, data, WORLD, READER, MAIN, core, "The remaining seal must be from the same ruin after reopen");

        h.assertValueEqual(data.examine(WORLD, READER, ruin, Half.SECOND, Origin.CURRENT), Change.COMPLETE,
                "The original two current seals now form a complete survey row");
        h.assertTrue(data.recordSurvey(WORLD, READER, MAIN, core), "The real no-structures trio is now eligible");
        h.assertTrue(data.completed(WORLD, READER, ruin), "The old craft remains available");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyProofReloadsSelectionsAndPreservesOpaqueFields(GameTestHelper h) {
        var original = save(h, new IslandDiscoveryData());
        var opaque = new CompoundTag();
        opaque.putString("unknown_text", "retain");
        opaque.putLongArray("unknown_data", new long[] {14, -14});
        original.put(FUTURE, opaque);
        var untouched = original.copy();
        var data = IslandDiscoveryData.load(original, h.getLevel().registryAccess());
        var main = core(MAIN, true);
        var wild = core(WILD, true);
        int mainMark = CoastMark.of(MAIN);
        int wildMark = CoastMark.of(WILD);
        h.assertValueEqual(mainMark, 0x41000000 | (MAIN.a() << 16) | (MAIN.b() << 8) | MAIN.c(),
                "The actual main island mark includes the story flag");
        h.assertValueEqual(wildMark, 0x01000000 | (WILD.a() << 16) | (WILD.b() << 8) | WILD.c(),
                "The actual wild island mark has the same version without the story flag");

        survey(h, data, WORLD, READER, MAIN, main);
        survey(h, data, WORLD, GUEST, WILD, wild);
        survey(h, data, ELSEWHERE, READER, WILD, wild);
        h.assertFalse(data.select(WORLD, READER, wildMark), "A guest's or another world's matching mark cannot be selected");
        h.assertFalse(data.select(WORLD, GUEST, mainMark), "The guest cannot select the reader's mark");
        h.assertFalse(data.select(ELSEWHERE, READER, mainMark), "The reader cannot carry an unlock to another world");
        h.assertFalse(data.select(WORLD, READER, 0), "An invalid mark cannot change the selection");
        h.assertValueEqual(data.selected(WORLD, READER), mainMark, "Rejected choices leave the owner's mark unchanged");

        survey(h, data, WORLD, READER, WILD, wild);
        h.assertTrue(data.select(WORLD, READER, mainMark), "The reader can reselect their first unlocked island");
        h.assertTrue(data.recordSurvey(WORLD, READER, WILD, wild), "A same-island recheck selects that island again");
        data = reopen(h, data);
        h.assertValueEqual(data.selected(WORLD, READER), wildMark, "Reopen retains the most recently selected island");
        h.assertTrue(data.select(WORLD, READER, mainMark), "The previously unlocked main island remains selectable after reopen");
        var saved = save(h, data);
        h.assertValueEqual(saved.getCompound(FUTURE), opaque, "Completion and selection preserve unknown tags");
        h.assertValueEqual(original, untouched, "Loading and updating never mutates the source compound");
        data = IslandDiscoveryData.load(saved, h.getLevel().registryAccess());
        h.assertValueEqual(data.selected(WORLD, READER), mainMark, "The reselected mark survives another reopen");
        h.assertValueEqual(data.selected(WORLD, GUEST), wildMark, "The guest keeps their selection");
        h.assertValueEqual(data.selected(ELSEWHERE, READER), wildMark, "The other world keeps its selection");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surveyProofManyIslandsKeepExistingOwnersAndIslands(GameTestHelper h) {
        var data = new IslandDiscoveryData();
        var main = core(MAIN, true);
        var wild = core(WILD, true);
        survey(h, data, WORLD, READER, MAIN, main);
        survey(h, data, WORLD, READER, WILD, wild);
        var selected = new HashMap<UUID, Integer>();
        selected.put(READER, CoastMark.of(WILD));
        var readerMarks = new HashSet<Integer>();
        readerMarks.add(CoastMark.of(MAIN));
        readerMarks.add(CoastMark.of(WILD));

        for (int i = 0; i < CAPACITY_PROBES; i++) {
            var newcomer = new UUID(0x1400000000004000L, i + 16L);
            survey(h, data, WORLD, newcomer, MAIN, main);
            selected.put(newcomer, CoastMark.of(MAIN));
            var candidate = ATLAS.wild(4 + i % 128, 4 + i / 128).orElse(null);
            if (candidate != null && readerMarks.add(CoastMark.of(candidate))) {
                survey(h, data, WORLD, READER, candidate, core(candidate, true));
                selected.put(READER, CoastMark.of(candidate));
            }
        }
        var reopened = reopen(h, data);
        for (var entry : selected.entrySet()) {
            h.assertValueEqual(reopened.selected(WORLD, entry.getKey()), entry.getValue(), "Keep every saved selection");
        }
        h.assertTrue(readerMarks.size() > 300 && reopened.recordSurvey(WORLD, READER, MAIN, main),
                "The owner can return to the first island after hundreds more");
        h.assertValueEqual(reopened.selected(WORLD, READER), CoastMark.of(MAIN), "The first island remains active");
        h.succeed();
    }

    private static List<Site> core(Island island, boolean structures) {
        var bones = site(island, "bones", -20, 0);
        var proposed = structures ? List.of(bones, site(island, "wreck", 0, 20), site(island, "mine", 20, -20))
                : List.of(bones, site(island, "salt_fall", 0, 20), site(island, "ruins", 20, -20));
        var selected = IslandSurveyPlan.choose(structures, proposed);
        if (selected.size() != 3) throw new AssertionError("Fixture lost a valid survey slot for " + island);
        return selected;
    }

    private static Site site(Island island, String id, int dx, int dz) {
        return new Site(DemonAtlas.VERSION, island.story(), island.col(), island.row(), id,
                new BlockPos(island.x() + dx, 80, island.z() + dz));
    }

    private static void survey(GameTestHelper h, IslandDiscoveryData data, UUID world, UUID owner,
                               Island island, List<Site> plan) {
        for (var site : plan) visit(h, data, world, owner, site);
        h.assertTrue(data.recordSurvey(world, owner, island, plan), "A complete survey registers for " + owner);
        h.assertValueEqual(data.selected(world, owner), CoastMark.of(island), "Complete survey selects its own island");
    }

    private static void visit(GameTestHelper h, IslandDiscoveryData data, UUID world, UUID owner, Site site) {
        h.assertValueEqual(data.visit(world, owner, site, Origin.CURRENT), Change.COMPLETE,
                "Authorized fixture observation records once at " + site.origin());
    }

    private static void reject(GameTestHelper h, IslandDiscoveryData data, UUID world, UUID owner,
                               Island island, List<Site> plan, String reason) {
        var before = save(h, data);
        h.assertFalse(data.recordSurvey(world, owner, island, plan), reason);
        h.assertValueEqual(save(h, data), before, "Refused proof preserves the ledger");
    }

    private static IslandDiscoveryData reopen(GameTestHelper h, IslandDiscoveryData data) {
        return IslandDiscoveryData.load(save(h, data), h.getLevel().registryAccess());
    }

    private static CompoundTag save(GameTestHelper h, IslandDiscoveryData data) {
        return data.save(new CompoundTag(), h.getLevel().registryAccess());
    }

    private static String key(UUID world, UUID owner, Site site) {
        return world + "/" + owner + "/" + site.layoutVersion() + "/" + (site.main() ? "main" : "wild") + "/"
                + site.islandColumn() + "/" + site.islandRow() + "/" + site.id() + "/" + site.origin().asLong();
    }
}
