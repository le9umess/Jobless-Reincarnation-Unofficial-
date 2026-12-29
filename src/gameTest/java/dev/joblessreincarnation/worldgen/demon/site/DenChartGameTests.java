package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenChartGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("dae6c6cb-7501-47dd-bbfb-0603a1f10001");
    private static final UUID OWNER = UUID.fromString("dae6c6cb-7501-47dd-bbfb-0603a1f10002");
    private static final UUID OTHER = UUID.fromString("dae6c6cb-7501-47dd-bbfb-0603a1f10003");
    private static final BlockPos CLASP = new BlockPos(7240, 95, -2705);
    private static final BooleanSupplier NO_KNOWLEDGE_READ = () -> {
        throw new AssertionError("No local den should need a player's diary");
    };
    private static final BiPredicate<UUID, BlockPos> NO_REWARD_READ = (id, pos) -> {
        throw new AssertionError("Unexpected victory check at " + pos);
    };

    private static IslandSurface surface(GameTestHelper h, boolean structures) {
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        return new IslandSurface(new DemonAtlas(SEED), structures, WORLD);
    }

    private static SeaChart project(IslandSurface surface, IslandDiscoveryData data, UUID owner,
                                    ResourceKey<Level> dimension, Vec3 feet, BooleanSupplier known,
                                    BiPredicate<UUID, BlockPos> won) {
        return IslandChart.project(WORLD, owner, data, surface, dimension, feet, i -> true, known, won);
    }

    private static SeaChart.Island local(SeaChart chart) {
        return chart.islands().stream().filter(SeaChart.Island::here).findFirst().orElseThrow();
    }

    private static Vec3 middle(Island island) {
        return new Vec3(island.x() + .5, 95, island.z() + .5);
    }

    @GameTest(template = "empty", batch = "denChart01")
    public static void denChartUsesTheClaspWithoutRevealingOrRecordingIt(GameTestHelper h) {
        for (boolean enabled : new boolean[]{true, false}) {
            var surface = surface(h, enabled);
            var data = new IslandDiscoveryData();
            var before = data.save(new CompoundTag(), h.getLevel().registryAccess());
            var pos = CLASP.getBottomCenter().add(48, 130, 0);
            var hidden = local(project(surface, data, OWNER, Level.OVERWORLD, pos, () -> false, NO_REWARD_READ));
            h.assertTrue(hidden.den() == -1 && hidden.visitedOnly() && !hidden.complete(), "Unknown den");
            var near = local(project(surface, data, OWNER, Level.OVERWORLD, pos, () -> true, (id, box) -> {
                h.assertTrue(id.equals(OWNER) && box.equals(CLASP), "Must consult the original local clasp");
                return false;
            }));
            h.assertTrue(near.den() == -2 && near.seals().equals(hidden.seals())
                    && near.extras().isEmpty() && near.visitedOnly(), "48 inclusive, no fourth seal");
            for (int sign : new int[]{1, -1}) {
                var page = local(project(surface, data, OWNER, Level.OVERWORLD,
                        CLASP.getBottomCenter().add(49 * sign, 0, 0), () -> true, (id, box) -> false));
                h.assertTrue(page.den() == (sign == 1 ? 12 : 4), "Direction must update when the reader moves");
            }
            h.assertTrue(before.equals(data.save(new CompoundTag(), h.getLevel().registryAccess())),
                    "An empty local page cannot become a survey or award");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "denChart01")
    public static void denChartWinIsLocalToThePlayerAndActualIsland(GameTestHelper h) {
        var surface = surface(h, true);
        var atlas = surface.atlas();
        var main = atlas.main();
        var remote = atlas.wild(-2, -2).orElseThrow();
        var terrain = new IslandTerrain(atlas, remote);
        var remoteBox = new IslandLandmarks(atlas, terrain, new IslandSites(atlas, terrain, true))
                .allBoxSlots().stream().filter(slot -> slot.site().kind() == IslandSites.Kind.DEN)
                .findFirst().orElseThrow().box();
        var data = new IslandDiscoveryData();
        var core = IslandChart.core(WORLD, surface, main);
        for (var site : core) h.assertTrue(data.visit(WORLD, OWNER, site, SurveyEvidence.Origin.CURRENT)
                == IslandDiscoveryData.Change.COMPLETE, "Real survey origin");
        h.assertTrue(data.recordSurvey(WORLD, OWNER, main, core), "Complete the three sites before checking a den");
        IslandChart.track(data, WORLD, OWNER, surface, main, i -> true);
        BiPredicate<UUID, BlockPos> won = (id, box) -> id.equals(OWNER) && box.equals(CLASP);
        var home = local(project(surface, data, OWNER, Level.OVERWORLD, middle(main), () -> true, won));
        h.assertTrue(home.den() == -3 && home.complete() && home.seals().size() == 3 && home.extras().isEmpty(),
                "A local win must not replace or extend a completed trio");
        var guest = local(project(surface, data, OTHER, Level.OVERWORLD, middle(main), () -> true, won));
        h.assertTrue(guest.den() >= 0 && !guest.complete() && guest.visitedOnly(), "Another player's win leaked");
        var chart = project(surface, data, OWNER, Level.OVERWORLD, middle(remote), () -> true, (id, box) -> {
            h.assertTrue(remoteBox.equals(box), "Checked a nonlocal or guessed cache address");
            return won.test(id, box);
        });
        h.assertTrue(chart.islands().size() == 2 && local(chart).den() >= 0
                && chart.islands().stream().filter(i -> !i.here()).allMatch(i -> i.den() == -1),
                "Main win leaked into the remote den or an off-island row");
        var visits = data.observedIslands(WORLD, OWNER);
        h.assertTrue(visits.size() == 1 && visits.get(ChartMemory.Cell.of(main)).size() == 3,
                "Chart navigation created discoveries");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "denChart01")
    public static void denChartSkipsOceanOtherDimensionsAndAbsentPlans(GameTestHelper h) {
        var surface = surface(h, true);
        var off = surface(h, false);
        var atlas = surface.atlas();
        var data = new IslandDiscoveryData();
        var main = atlas.main();
        var site = IslandChart.core(WORLD, surface, main).getFirst();
        data.visit(WORLD, OWNER, site, SurveyEvidence.Origin.CURRENT);
        var noDen = atlas.wild(2, 0).orElseThrow();
        h.assertTrue(local(project(surface, data, OWNER, Level.OVERWORLD, middle(noDen), () -> true,
                NO_REWARD_READ)).den() == -1, "No den on this enabled remote island");
        h.assertTrue(local(project(off, data, OWNER, Level.OVERWORLD, middle(atlas.wild(-2, -2).orElseThrow()),
                NO_KNOWLEDGE_READ, NO_REWARD_READ)).den() == -1, "Disabled remote island");
        for (var dimension : List.of(Level.OVERWORLD, Level.NETHER, Level.END)) {
            var pos = dimension == Level.OVERWORLD ? new Vec3(16800, 64, -576) : middle(main);
            var chart = project(surface, data, OWNER, dimension, pos, NO_KNOWLEDGE_READ, NO_REWARD_READ);
            h.assertTrue(chart.islands().size() == 1 && chart.islands().getFirst().den() == -1,
                    "Off-island den clue");
        }
        h.succeed();
    }

    private DenChartGameTests() {}
}
