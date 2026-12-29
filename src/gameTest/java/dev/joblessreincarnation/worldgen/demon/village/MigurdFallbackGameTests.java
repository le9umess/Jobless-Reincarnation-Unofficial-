package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.MigurdPlan.Mode;
import java.io.IOException;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdFallbackGameTests {
    private static VillageKit kit(GameTestHelper h) throws IOException {
        var id=ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,"demon/village/kit.json");
        try (var reader=h.getLevel().getServer().getResourceManager().openAsReader(id)) {
            return VillageKit.read(reader);
        }
    }

    @GameTest(template="empty", batch="migurdFallback04")
    public static void migurdFullPlansKeepDistinctStatus(GameTestHelper h) throws IOException {
        var kit=kit(h);
        for (long seed : new long[]{945601272413284209L,115L}) {
            var atlas=new DemonAtlas(seed);
            var p=new MigurdPlan(atlas,new IslandTerrain(atlas,atlas.main()),kit);
            var result=p.planWithFallback();
            h.assertTrue(result.full() && result.layout().doors().size()==12, "Expected twelve homes");
            h.assertTrue(result.mode()==(seed==115 ? Mode.GRADED : Mode.ORIGINAL), "Wrong village grade strategy");
            h.assertTrue(seed==115 ? result.reason().contains("Overlapping village slopes") : result.reason().isEmpty(),
                    "Lost diagnostic or retried an intact plan");
            h.assertTrue(result.layout().equals(p.plan()), "Plan depends on a previous pass");
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="migurdFallback04")
    public static void migurdLateFailureDoesNotLeakPartialWrites(GameTestHelper h) throws IOException {
        var kit=kit(h);
        // Fault injection in an in-memory kit only. Fail after planting, then during
        // plot selection, then before the first house. Runtime resource checks stay intact.
        var atlas=new DemonAtlas(945601272413284209L);
        var terrain=new IslandTerrain(atlas,atlas.main());
        for (int houses : new int[]{12,1,0}) {
            var test=new VillageKit(kit.palette(),kit.houses().subList(0,houses),kit.field(),List.of());
            var p=new MigurdPlan(atlas,terrain,test);
            var r=p.planWithFallback();
            var mode=houses==12?Mode.CORE:houses==1?Mode.GATEHOUSE:Mode.NATURAL;
            int count=houses==12?3:houses;
            h.assertTrue(r.mode()==mode && !r.full() && !r.reason().isEmpty(), "Degradation was not reported");
            h.assertTrue(r.layout().doors().size()==count, "Lost gate or retained partial doors");
            h.assertTrue(r.equals(p.planWithFallback()), "A retry changed the result");
            h.assertTrue(r.layout().edits().stream().noneMatch(e -> e.code()=='*'), "Leaked farm from failed attempt");
            if (count==0) h.assertTrue(r.layout().edits().isEmpty(), "Natural trail must not edit blocks");
            else h.assertTrue(r.layout().edits().stream().anyMatch(e -> e.pos().x()==r.layout().meeting().x()
                    && e.pos().z()==r.layout().meeting().z() && e.pos().y()==r.layout().meeting().y()-1
                    && "pcx".indexOf(e.code())>=0), "No paved meeting point");
        }
        h.succeed();
    }
}
