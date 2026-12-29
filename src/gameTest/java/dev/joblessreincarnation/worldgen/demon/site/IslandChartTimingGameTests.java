package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.SeaChart;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Island;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Half;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.site.SurveyEvidence.Origin;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Instrument the synchronous server paths only. No live storage, terrain writes, packets or test players. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandChartTimingGameTests {
    private static final long[] SEEDS = {945601272413284209L, 0L, 42L, 115L, -1L,
            4578308642302286051L, -5967369942977118046L, 4885453929466243787L};
    private static final UUID OWNER = new UUID(0x70122104L, 1);
    private static final Vec3 INLAND = new Vec3(DemonAtlas.ORIGIN_X + .5, 80, DemonAtlas.ORIGIN_Z + .5);
    private static final long BUDGET_NS = 50_000_000L;
    private static final String TRACE = "TRACE_ISLAND_CHART_04";

    private IslandChartTimingGameTests() {}

    @GameTest(template = "empty", batch = "islandChartTiming04", timeoutTicks = 240)
    public static void chartRestartThreeWildIslandsAndRealNextIsland(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer().isSameThread(), "Time only the server thread");
        MigurdVillage.prepare(h.getLevel().getServer().getResourceManager());
        var border = h.getLevel().getWorldBorder();
        Predicate<Island> inside = i -> i.x() - i.reach() >= border.getMinX()
                && i.x() + i.reach() < border.getMaxX()
                && i.z() - i.reach() >= border.getMinZ()
                && i.z() + i.reach() < border.getMaxZ();
        var totals = new Totals();
        for (int index = 0; index < SEEDS.length; index++) {
            long seed = SEEDS[index];
            UUID world = new UUID(0x7012210400000000L, seed);
            // Keep only the NBT across the setup/measurement boundary. No plan or atlas is shared.
            var sample = new Sample(seed, world, inside);
            h.runAfterDelay(1 + 3 * index, () -> sample.prepare(h));
            h.runAfterDelay(2 + 3 * index, () -> sample.project(h, totals));
            h.runAfterDelay(3 + 3 * index, () -> sample.track(h, totals));
        }
        h.runAfterDelay(3 * SEEDS.length + 1, () -> {
            h.assertTrue(totals.count == SEEDS.length * 2, "Every timing pair must be present");
            JoblessReincarnation.LOGGER.info("{} summary seeds={} pairs={} over50_calls={} worst_ns={} worst={}",
                    TRACE, SEEDS.length, totals.count, totals.over, totals.max, totals.worst);
            h.succeed();
        });
    }

    private static final class Sample {
        final long seed;
        final UUID world;
        final Predicate<Island> inside;
        CompoundTag saved;

        Sample(long seed, UUID world, Predicate<Island> inside) {
            this.seed = seed;
            this.world = world;
            this.inside = inside;
        }

        private IslandSurface fresh() {
            return new IslandSurface(new DemonAtlas(seed), true, world);
        }

        private void observe(IslandDiscoveryData data, Island island, Site point) {
            if (point.id().equals("ruins")) {
                data.examine(world, OWNER, point, Half.FIRST, Origin.CURRENT);
                data.examine(world, OWNER, point, Half.SECOND, Origin.CURRENT);
            } else {
                data.visit(world, OWNER, point, Origin.CURRENT);
            }
            data.chart().inspected(world, OWNER, island);
        }

        void prepare(GameTestHelper h) {
            var source = fresh();
            var history = new IslandDiscoveryData();
            int recorded = 0;
            // Stop at three distinct real trios. This search does not choose the later navigation target.
            for (int radius = 1; radius <= 4 && recorded < 3; radius++) {
                for (int col = -radius; col <= radius && recorded < 3; col++) {
                    for (int row = -radius; row <= radius && recorded < 3; row++) {
                        if (Math.max(Math.abs(col), Math.abs(row)) != radius) continue;
                        var island = source.atlas().wild(col, row).orElse(null);
                        if (island == null || !inside.test(island)) continue;
                        var trio = IslandSurveyPlan.choose(true, source.surveySites(world, island));
                        if (trio.size() != 3) continue;
                        observe(history, island, trio.getFirst());
                        recorded++;
                    }
                }
            }
            h.assertTrue(recorded == 3 && history.observedIslands(world, OWNER).size() == 3,
                    "Missing three genuine partially observed islands at seed " + seed);
            saved = history.save(new CompoundTag(), h.getLevel().registryAccess());
        }

        void project(GameTestHelper h, Totals totals) {
            var regs = h.getLevel().registryAccess();
            var surface = fresh();
            var nbt = saved.copy();
            long start = System.nanoTime();
            var loaded = IslandDiscoveryData.load(nbt, regs);
            long restored = System.nanoTime();
            var first = IslandChart.project(world, OWNER, loaded, surface, Level.OVERWORLD, INLAND, inside);
            long opened = System.nanoTime();
            var second = IslandChart.project(world, OWNER, loaded, surface, Level.OVERWORLD, INLAND, inside);
            long reopened = System.nanoTime();
            h.assertTrue(first.equals(second) && first.visible() && first.islands().size() == 3
                    && first.islands().stream().allMatch(i -> !i.complete() && !i.here() && i.seals().size() == 3
                            && i.seals().stream().filter(SeaChart.Seal::seen).count() == 1 && i.extras().isEmpty())
                    && !loaded.isDirty() && saved.equals(loaded.save(new CompoundTag(), regs)),
                    "Both opens must show the same three partial islands without mutation: " + seed);
            String cells = first.islands().stream().map(i -> i.col() + "/" + i.row()).collect(Collectors.joining(","));
            totals.emit(seed, "project", opened - restored, reopened - opened,
                    "load_ns=" + (restored - start) + " load_plus_first_ns=" + (opened - start) + " cells=" + cells);
        }

        void track(GameTestHelper h, Totals totals) {
            // As in afterSurvey: the main survey has already been built, no remote plan has been opened.
            var surface = fresh();
            var main = surface.atlas().main();
            var data = new IslandDiscoveryData();
            List<Site> trio = IslandSurveyPlan.choose(true, surface.surveySites(world, main));
            for (var point : trio) observe(data, main, point);
            h.assertTrue(trio.size() == 3 && data.recordSurvey(world, OWNER, main, trio)
                    && data.rewards().forIsland(world, OWNER, main) != null && !data.chart().routed(world, OWNER),
                    "Expected real main award before route calculation: " + seed);
            var regs = h.getLevel().registryAccess();
            var before = data.save(new CompoundTag(), regs);
            long start = System.nanoTime();
            boolean chosen = IslandChart.track(data, world, OWNER, surface, main, inside);
            long cold = System.nanoTime() - start;

            // A second call on the same receipt is just a guard. Replay the *unrouted* receipt for hot search.
            var replay = IslandDiscoveryData.load(before, regs);
            boolean eligible = replay.rewards().forIsland(world, OWNER, main) != null && !replay.chart().routed(world, OWNER);
            start = System.nanoTime();
            boolean chosenAgain = IslandChart.track(replay, world, OWNER, surface, main, inside);
            long hot = System.nanoTime() - start;
            var target = data.chart().target(world, OWNER, surface.atlas());
            var persisted = IslandDiscoveryData.load(data.save(new CompoundTag(), regs), regs);
            start = System.nanoTime();
            boolean rerolled = IslandChart.track(persisted, world, OWNER, surface, main, inside);
            long guard = System.nanoTime() - start;
            h.assertTrue(eligible && chosen && chosenAgain && target != null && !target.story() && inside.test(target)
                    && target.equals(replay.chart().target(world, OWNER, surface.atlas()))
                    && !rerolled && target.equals(persisted.chart().target(world, OWNER, surface.atlas())),
                    "Cold and hot searches must agree, and reopening must retain the target: " + seed);
            totals.emit(seed, "track", cold, hot, "saved_guard_ns=" + guard + " target=" + target.col() + "/"
                    + target.row() + " center=" + target.x() + "/" + target.z());
        }
    }

    private static final class Totals {
        int count, over;
        long max;
        String worst = "none";

        void emit(long seed, String path, long cold, long hot, String details) {
            count++;
            if (cold > BUDGET_NS) over++;
            if (hot > BUDGET_NS) over++;
            if (Math.max(cold, hot) > max) {
                max = Math.max(cold, hot);
                worst = path + "/" + seed + (cold >= hot ? "/cold" : "/hot");
            }
            JoblessReincarnation.LOGGER.info(String.format(Locale.ROOT,
                    "%s path=%s seed=%d cold_ns=%d hot_ns=%d cold_ms=%.4f hot_ms=%.4f cold_over50=%b hot_over50=%b %s",
                    TRACE, path, seed, cold, hot, cold / 1e6, hot / 1e6, cold > BUDGET_NS, hot > BUDGET_NS, details));
        }
    }
}
