package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscoveryData.Change;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** From the verified-observation boundary through personal chart projection. All recorded addresses come from the seeded plan. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandChartServiceGameTests {
    private static final String BATCH = "islandChartService01";
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("ef8edf91-fbbd-4e1a-b898-46e377800001");
    private static final UUID A = UUID.fromString("ef8edf91-fbbd-4e1a-b898-46e377800002");
    private static final UUID B = UUID.fromString("ef8edf91-fbbd-4e1a-b898-46e377800003");
    private static final Predicate<Island> OPEN = island -> true;

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static IslandSurface surface(GameTestHelper h, boolean structures) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        return new IslandSurface(new DemonAtlas(SEED), structures, WORLD);
    }

    private static Vec3 centre(Island island) {
        return new Vec3(island.x() + .5, 96, island.z() + .5);
    }

    private static SeaChart read(IslandSurface surface, IslandDiscoveryData data, UUID owner, Vec3 at) {
        return IslandChart.project(WORLD, owner, data, surface, Level.OVERWORLD, at, OPEN);
    }

    private static SeaChart.Island page(SeaChart chart, Island island) {
        return chart.islands().stream().filter(p -> p.col() == island.col() && p.row() == island.row())
                .findFirst().orElseThrow(() -> new AssertionError("Missing island " + island));
    }

    private static IslandDiscoveryData reload(GameTestHelper h, IslandDiscoveryData data) {
        var regs = h.getLevel().registryAccess();
        var saved = data.save(new CompoundTag(), regs);
        var restored = IslandDiscoveryData.load(saved.copy(), regs);
        require(saved.equals(restored.save(new CompoundTag(), regs)), "Reading the chart rewrote the survey");
        return restored;
    }

    private static void record(IslandDiscoveryData data, UUID owner, Island island, Site point) {
        if (data.observed(WORLD, owner, point)) return;
        if (point.id().equals("ruins")) {
            require(data.examine(WORLD, owner, point, Half.FIRST, Origin.CURRENT) == Change.HALF, "First seal");
            require(!data.observed(WORLD, owner, point), "One half became a full scene");
            require(data.examine(WORLD, owner, point, Half.SECOND, Origin.CURRENT) == Change.COMPLETE, "Second seal");
        } else {
            require(data.visit(WORLD, owner, point, Origin.CURRENT) == Change.COMPLETE, "Visit " + point);
        }
        require(data.observed(WORLD, owner, point), "Missing personal observation");
        data.chart().inspected(WORLD, owner, island);
    }

    private static void complete(IslandDiscoveryData data, IslandSurface surface, Island island, UUID owner) {
        var core = IslandChart.core(WORLD, surface, island);
        require(core.size() == 3, "No real trio at " + island);
        for (Site point : core) record(data, owner, island, point);
        require(data.recordSurvey(WORLD, owner, island, core), "The three original addresses must qualify");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void chartUnlockIsPersonalAndSpectatorsCannotRead(GameTestHelper h) throws Exception {
        require(!IslandChart.unlocked(null, false, false, false), "Empty history");
        require(IslandChart.unlocked(Step.VILLAGE, false, false, false), "Settlement without a survey");
        require(IslandChart.unlocked(null, false, false, true), "Previous personal survey");
        require(!IslandChart.unlocked(Step.VILLAGE, true, true, true), "An active escort owns the screen");
        for (Step step : List.of(Step.TRAVELLING, Step.WARNED, Step.CLEARED)) {
            require(!IslandChart.unlocked(step, false, false, true), "Interrupted escort " + step);
        }
        var level = h.getLevel();
        var store = level.getDataStorage();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas = new DemonAtlas(SEED);
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var guest = party.add(h.absolutePos(new BlockPos(5, 2, 2)).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                var previous = store.get(IslandDiscoveryData.FACTORY, IslandDiscoveryData.NAME);
                var record = new IslandDiscoveryData();
                store.set(IslandDiscoveryData.NAME, record);
                try {
                    var world = DemonWorlds.identity(level).orElseThrow();
                    require(!IslandChart.visible(owner), "No unlock on OPEN alone");
                    IslandChart.noRoute(owner);
                    require(record.chart().routeUnavailable(world, owner.getUUID())
                            && IslandChart.visible(owner) && IslandChart.needsAdvice(owner), "No-route unlock");
                    require(!IslandChart.visible(guest) && !IslandChart.needsAdvice(guest), "Shared escort outcome");
                    owner.setGameMode(GameType.SPECTATOR);
                    require(owner.isSpectator() && !IslandChart.visible(owner) && !IslandChart.needsAdvice(owner)
                            && IslandChart.snapshot(owner).equals(SeaChart.EMPTY), "Spectator retained access");
                    owner.setGameMode(GameType.SURVIVAL);
                    require(IslandChart.visible(owner), "Spectating destroyed the personal receipt");
                    var surface = new IslandSurface(atlas, true, world);
                    var core = IslandChart.core(world, surface, atlas.main());
                    for (var site : core) require(record.visit(world, owner.getUUID(), site, Origin.CURRENT)
                            == Change.COMPLETE, "Confirmed personal scene");
                    require(record.recordSurvey(world, owner.getUUID(), atlas.main(), core), "Actual main trio");
                    require(IslandChart.visible(owner) && !IslandChart.needsAdvice(owner),
                            "Completing the main island must retire the advice, not the chart");
                } finally {
                    store.set(IslandDiscoveryData.NAME, previous);
                }
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void chartKeepsTheMineAddressButPointsToItsEntrance(GameTestHelper h) {
        var surface = surface(h, true);
        var main = surface.atlas().main();
        var mine = IslandChart.core(WORLD, surface, main).get(2);
        var entrance = surface.chartEntrance(main);
        require(mine.id().equals("mine") && mine.origin().equals(new BlockPos(9406, 32, -3476))
                && new BlockPos(9419, 77, -3468).equals(entrance), "Trial niche and first cave lip");
        var pos = Vec3.atBottomCenterOf(entrance);
        var sheet = read(surface, null, A, pos.add(48, 110, 0));
        var row = page(sheet, main);
        require(sheet.visible() && sheet.islands().size() == 1 && sheet.selected() == 0 && sheet.bearing() == -1
                && row.here() && row.visitedOnly() && !row.complete() && !row.next(), "Temporary empty coastline");
        require(row.seals().stream().map(SeaChart.Seal::terrain).toList().equals(List.of("surface","coast","underground"))
                && row.seals().stream().allMatch(s -> s.scene().isEmpty()), "First-open hints leaked scene names");
        require(row.seals().get(2).bearing() == -2, "At 48 from lip, over 60 from chest");
        var east = page(read(surface, null, A, pos.add(-49, 0, 0)), main).seals().get(2);
        var west = page(read(surface, null, A, pos.add(49, 0, 0)), main).seals().get(2);
        require(SeaChart.direction(east.bearing()).equals("e") && SeaChart.direction(west.bearing()).equals("w"),
                "Reopening on the other side must change the lip hint");
        require(IslandChart.seal(mine, false, pos, null).bearing() == -1, "Never fall back to a buried chest");
        require(read(surface, null, A, centre(main).add(main.radius() + 500, 0, 0)).islands().isEmpty(),
                "A padded atlas square is not a visit to land");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void chartPartialAndExtraVisitsStayWithTheirReader(GameTestHelper h) {
        var surface = surface(h, true);
        var main = surface.atlas().main();
        var core = IslandChart.core(WORLD, surface, main);
        var hunters = surface.surveySites(WORLD, main).stream().filter(p -> p.id().equals("hunters"))
                .findFirst().orElseThrow();
        var data = new IslandDiscoveryData();
        record(data, A, main, core.getFirst());
        record(data, A, main, hunters);
        record(data, B, main, core.get(1));
        require(!IslandChart.track(data, WORLD, A, surface, main, OPEN), "Two observations became an award");
        var restored = reload(h, data);
        var a = page(read(surface, restored, A, centre(main)), main);
        var b = page(read(surface, restored, B, centre(main)), main);
        require(a.seals().getFirst().scene().equals("bones") && a.seals().getFirst().bearing() == -1
                && !a.seals().get(1).seen() && a.extras().equals(List.of("hunters")) && !a.complete(),
                "A's partial survey");
        require(!b.seals().getFirst().seen() && b.seals().get(1).scene().equals("wreck")
                && b.extras().isEmpty() && !b.complete(), "B inherited another reader's page");
        var remote = page(read(surface, restored, B, new Vec3(88, 70, 352)), main);
        require(!remote.here() && remote.seals().stream().allMatch(s -> s.bearing() == -1),
                "Another island exposed unseen directions");
        require(restored.observedIslands(B, A).isEmpty(), "A different world inherited the same owner's visits");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 300)
    public static void chartTargetSurvivesReloadAndFollowsActualVisits(GameTestHelper h) {
        var surface = surface(h, true);
        var atlas = surface.atlas();
        var main = atlas.main();
        var target = atlas.wild(2, 0).orElseThrow();
        var different = atlas.wild(0, -2).orElseThrow();
        var data = new IslandDiscoveryData();
        complete(data, surface, main, A);
        require(IslandChart.track(data, WORLD, A, surface, main, OPEN), "First completion must set a route");
        var restored = reload(h, data);
        var reopened = surface(h, true);
        require(target.equals(restored.chart().target(WORLD, A, reopened.atlas())), "Forgot destination after reload");
        var home = read(reopened, restored, A, centre(main));
        require(home.islands().size() == 1 && home.islands().getFirst().complete()
                && home.islands().getFirst().here() && SeaChart.direction(home.bearing()).equals("ese"),
                "Unvisited target appeared as a page or gave the wrong heading");
        require(read(reopened, restored, B, centre(main)).bearing() == -1
                && page(read(reopened, restored, B, centre(main)), main).visitedOnly(), "Shared route or reward");
        var sea = read(reopened, restored, A, new Vec3(16800, 64, -576));
        require(sea.islands().size() == 1 && !sea.islands().getFirst().here() && sea.bearing() == 5,
                "Mid-ocean added a landfall or lost the route");
        require(read(reopened, restored, A, new Vec3(88, 70, 352)).bearing() == 4, "Fittoa heading");
        var nether = IslandChart.project(WORLD, A, restored, reopened, Level.NETHER,
                new Vec3(target.x() / 8.0, 50, (target.z() - 128) / 8.0), OPEN);
        require(nether.bearing() == 8 && nether.islands().stream().noneMatch(SeaChart.Island::here), "Nether heading");
        require(IslandChart.project(WORLD, A, restored, reopened, Level.END, centre(main), OPEN).bearing() == -1,
                "Unsupported dimension showed a bearing");
        require(IslandChart.project(WORLD, A, restored, reopened, Level.OVERWORLD, centre(main),
                i -> !i.equals(target)).bearing() == -1 && read(reopened, restored, A, centre(main)).bearing() == 5,
                "Temporary border closure rerolled a route");
        var ashore = read(reopened, restored, A, centre(target));
        require(ashore.bearing() == -1 && page(ashore, target).next() && page(ashore, target).here()
                && page(ashore, target).visitedOnly(), "Expected temporary marked shore without arrow");
        require(read(reopened, restored, A, centre(main)).equals(home), "Empty shore persisted after leaving");
        record(restored, A, target, IslandChart.core(WORLD, reopened, target).getFirst());
        var noted = read(reopened, restored, A, centre(main));
        require(noted.bearing() == -1 && page(noted, target).next() && !page(noted, target).here()
                && noted.islands().get(noted.selected()).equals(page(noted, target)), "Remember inspected destination");
        complete(restored, reopened, different, A);
        require(!IslandChart.track(restored, WORLD, A, reopened, different, OPEN)
                && target.equals(restored.chart().target(WORLD, A, atlas)), "Unrelated completion redirected the reader");
        complete(restored, reopened, target, A);
        require(IslandChart.track(restored, WORLD, A, reopened, target, OPEN), "Target completion failed to advance");
        var next = reload(h, restored);
        require(atlas.wild(3, 0).orElseThrow().equals(next.chart().target(WORLD, A, atlas)),
                "Next bearing must originate at the newly completed island");
        var sheet = read(reopened, next, A, centre(target));
        require(sheet.islands().size() == 3 && sheet.islands().stream().allMatch(SeaChart.Island::complete)
                && sheet.islands().stream().noneMatch(SeaChart.Island::next) && sheet.bearing() >= 0,
                "Finalized page retained the marker or leaked the next island");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void chartNoStructuresUsesSaltAndBothSealsWithoutMine(GameTestHelper h) {
        var surface = surface(h, false);
        var main = surface.atlas().main();
        var remote = surface.atlas().wild(2, 0).orElseThrow();
        var data = new IslandDiscoveryData();
        var row = page(read(surface, data, A, centre(main)), main);
        require(row.seals().stream().map(SeaChart.Seal::terrain).toList().equals(List.of("surface", "salt", "highland"))
                && surface.chartEntrance(main) == null, "Off-structure terrain hints used the wrong landmark type");
        complete(data, surface, main, A);
        require(!IslandChart.track(data, WORLD, A, surface, main, OPEN) && data.chart().routed(WORLD, A),
                "A negative route is still a completed search");
        var restored = reload(h, data);
        var ashore = read(surface, restored, A, centre(remote));
        require(ashore.bearing() == -1 && page(ashore, main).complete()
                && page(ashore, main).seals().getLast().scene().equals("ruins")
                && page(ashore, remote).here() && page(ashore, remote).seals().isEmpty()
                && !page(ashore, remote).next(), "No artificial stamps or target on a disabled wild island");
        require(read(surface, restored, A, centre(main)).islands().size() == 1, "Empty remote shore persisted");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void chartOldAwardMigratesOnceEvenWhenBorderExhausted(GameTestHelper h) {
        var surface = surface(h, true);
        var main = surface.atlas().main();
        var data = new IslandDiscoveryData();
        var core = IslandChart.core(WORLD, surface, main);
        for (Site point : core) require(data.visit(WORLD, A, point, Origin.CURRENT) == Change.COMPLETE, "Old visit");
        require(data.recordSurvey(WORLD, A, main, core) && !data.chart().routed(WORLD, A), "Old award fixture");
        var old = reload(h, data);
        var denied = IslandChart.project(WORLD, A, old, surface, Level.OVERWORLD, centre(main), i -> false);
        require(denied.bearing() == -1 && page(denied, main).complete() && old.chart().routed(WORLD, A),
                "Boundary denial lost an award or left migration pending");
        var frozen = reload(h, old);
        require(read(surface, frozen, A, centre(main)).bearing() == -1
                && !IslandChart.track(frozen, WORLD, A, surface, main, OPEN), "Repeated negative route search");
        var eligible = reload(h, data);
        require(read(surface, eligible, A, centre(main)).bearing() == 5
                && surface.atlas().wild(2, 0).orElseThrow().equals(eligible.chart().target(WORLD, A, surface.atlas())),
                "Old completed island failed to acquire its first direction");
        h.succeed();
    }

    private IslandChartServiceGameTests() {}
}
