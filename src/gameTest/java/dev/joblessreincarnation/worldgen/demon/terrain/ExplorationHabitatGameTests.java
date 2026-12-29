package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.caves.IslandCaves;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExplorationHabitatGameTests {
    private static final long SEED = 945601272413284209L;
    private static final String BATCH = "explorationHabitat";

    @GameTest(template = "empty", batch = BATCH)
    public static void failedStoryWarmupWaitsTenPollsNotTenPlayers(GameTestHelper h) {
        var surface = new IslandSurface(new DemonAtlas(SEED),true,UUID.randomUUID());
        var queued = new ArrayDeque<Runnable>();
        surface.prepareTreantTerrain(task -> { throw new RejectedExecutionException(); });
        for (int i = 1; i < 10; ++i) {
            surface.prepareExploration(Set.of(),queued::add);
            for (int observer=0; observer<20; ++observer) surface.prepareTreantTerrain(queued::add);
            h.assertTrue(queued.isEmpty() && surface.treantTerrain()==null,"Retry budget counted players or warmed early");
        }
        surface.prepareExploration(Set.of(),queued::add);
        surface.prepareTreantTerrain(queued::add);
        surface.prepareTreantTerrain(queued::add);
        h.assertTrue(queued.size()==1 && surface.treantTerrain()==null,"Retry exactly once on poll ten");
        CompletableFuture.runAsync(queued.remove(),Util.backgroundExecutor()).join();
        surface.prepareTreantTerrain(queued::add);
        h.assertTrue(queued.isEmpty() && surface.treantTerrain()!=null,"A completed survey never schedules twice");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void islandJobsYieldAfterFailureAndIgnoreLateResults(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas,true,UUID.randomUUID());
        var a = atlas.wild(3,2).orElseThrow();
        var b = atlas.wild(-2,3).orElseThrow();
        var c = atlas.wild(2,0).orElseThrow();
        var nearby = new LinkedHashSet<>(List.of(a,b,c));
        var jobs = new ArrayDeque<Runnable>();
        surface.prepareExploration(nearby, task -> { throw new RejectedExecutionException(); });
        surface.prepareExploration(nearby,jobs::add);
        h.assertTrue(jobs.size()==1,"Rejected requests must leave a slot for another island");
        surface.prepareExploration(nearby,jobs::add);
        h.assertTrue(jobs.size()==1,"A second observer cannot schedule a duplicate");
        surface.prepareExploration(Set.of(),jobs::add);
        jobs.remove().run();
        h.assertTrue(surface.habitat(c.x(),c.z())==null,"Late completion after full departure");
        surface.prepareExploration(nearby,jobs::add);
        h.assertTrue(jobs.size()==2,"Bound all in-flight work, not just each poll");
        surface.prepareExploration(nearby,jobs::add);
        h.assertTrue(jobs.size()==2,"The same island has no second in-flight job");
        surface.prepareExploration(Set.of(),jobs::add);
        while (!jobs.isEmpty()) jobs.remove().run();
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void warmViewsSurviveCollisionsInTheGenerationCache(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas,true,UUID.randomUUID());
        var a = atlas.wild(3,2).orElseThrow();
        var b = atlas.wild(-2,3).orElseThrow();
        var nearby = new LinkedHashSet<>(List.of(a,b));
        var jobs = new ArrayDeque<Runnable>();
        surface.prepareExploration(nearby,jobs::add);
        h.assertTrue(surface.habitat(a.x(),a.z())==null && jobs.size()==2, "No synchronous warm-up");
        while (!jobs.isEmpty()) CompletableFuture.runAsync(jobs.removeLast(), Util.backgroundExecutor()).join();
        var first = surface.habitat(a.x(),a.z());
        var second = surface.habitat(b.x(),b.z());
        h.assertTrue(first!=null && second!=null && first.island().equals(a) && second.island().equals(b),
                "Each survey owns its real region");
        for (int i=0; i<16; ++i) {
            surface.prepareExploration(nearby,jobs::add);
            h.assertTrue(jobs.isEmpty() && surface.habitat(a.x(),a.z())==first
                    && surface.habitat(b.x(),b.z())==second,"Colliding islands churned or swapped");
        }
        surface.prepareExploration(Set.of(b),jobs::add);
        h.assertTrue(surface.habitat(a.x(),a.z())==null && surface.habitat(b.x(),b.z())==second,
                "One island's last visitor left without cooling another");
        var impostor = new DemonAtlas(SEED+1).main();
        h.assertFalse(surface.prepareHabitat(impostor),"A different atlas cannot authorize a foreign layout");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 400)
    public static void occupiedIslandsDoNotEvictOneAnotherWhenTheHeavyCacheIsFull(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var surface = new IslandSurface(atlas,false,UUID.randomUUID());
        var occupied = new LinkedHashSet<DemonAtlas.Island>();
        for (int i=1; i<=180 && occupied.size()<33; ++i) atlas.wild(i,3).ifPresent(occupied::add);
        h.assertTrue(occupied.size()==33,"Need one more active island than heavy slots");
        var jobs = new ArrayDeque<Runnable>();
        int count = 0;
        for (int round=0; round<18; ++round) {
            surface.prepareExploration(occupied,jobs::add);
            h.assertTrue(jobs.size()<=2,"At most two remote surveys at a time");
            while (!jobs.isEmpty()) {
                CompletableFuture.runAsync(jobs.remove(),Util.backgroundExecutor()).join();
                ++count;
            }
        }
        h.assertTrue(count==33,"No cache churn or forgotten active island");
        for (var cell:occupied)
            h.assertTrue(surface.habitat(cell.x(),cell.z()).island().equals(cell),"Wrong live owner");
        surface.prepareExploration(Set.of(),jobs::add);
        for (var cell:occupied)
            h.assertTrue(surface.habitat(cell.x(),cell.z())==null,"An empty world releases every view");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void surveyedCaveBoundsMatchEveryColumnIncludingOpenMouths(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        for (var cell : List.of(atlas.wild(3,2).orElseThrow(),atlas.wild(-2,3).orElseThrow())) {
            var surface = new IslandSurface(atlas,false,UUID.randomUUID());
            var caves = new IslandCaves(atlas,new IslandTerrain(atlas,cell),
                    new IslandSites(atlas,new IslandTerrain(atlas,cell),false));
            h.assertTrue(CompletableFuture.supplyAsync(()->surface.prepareHabitat(cell),Util.backgroundExecutor()).join(),
                    "A structure-free cave layout still warms");
            var box = caves.surveyBounds().orElseThrow();
            var habitat = surface.habitat(cell.x(),cell.z());
            for (int x=box.minX()-1;x<=box.maxX()+1;x++) for (int z=box.minZ()-1;z<=box.maxZ()+1;z++) {
                boolean reserved = caves.reserved(x,z);
                h.assertTrue(reserved==box.near(x,z,0),"Cardinal cave footprint must include exactly the planned columns");
                if (reserved) h.assertFalse(habitat.marginsClear(x,z),"Cave reservations include both exits");
            }
            for (BlockPos lip:caves.entrances())
                h.assertFalse(habitat.outsideSites(lip.getX(),lip.getZ()),"Do not chase into a shaft");
        }
        h.succeed();
    }

    private ExplorationHabitatGameTests() {}
}
