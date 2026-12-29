package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.VillageKit.Point;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdSlopeGameTests {
    private static VillageKit kit(GameTestHelper h) throws IOException {
        var id=ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,"demon/village/kit.json");
        try (var reader=h.getLevel().getServer().getResourceManager().openAsReader(id)) {
            return VillageKit.read(reader);
        }
    }

    @GameTest(template="empty", batch="migurdSlope04")
    public static void villageApronDoesNotCollideWithEarlierFoundation(GameTestHelper h) throws IOException {
        var pieces=kit(h);
        var atlas=new DemonAtlas(115L);
        var terrain=new IslandTerrain(atlas,atlas.main());
        var plan=new MigurdPlan(atlas,terrain,pieces).plan();
        h.assertTrue(plan.meeting().equals(new Point(-3442,97,7803)), "Preserve village anchor");
        h.assertTrue(plan.doors().get(1).equals(new Point(-3470,94,7792)), "Earlier house stays put");
        h.assertTrue(plan.doors().get(5).equals(new Point(-3468,98,7774)), "Only one block of grade correction needed");
        h.assertTrue(plan.equals(new MigurdPlan(atlas,terrain,pieces).plan()), "Plan must be repeatable");
        h.succeed();
    }

    @GameTest(template="empty", batch="migurdSlope04")
    public static void villageConflictingSlopesKeepTwelveApproaches(GameTestHelper h) throws IOException {
        var pieces=kit(h);
        for (long seed:new long[]{5,8,115,134,144,159,176,219,225}) {
            var atlas=new DemonAtlas(seed);
            var plan=new MigurdPlan(atlas,new IslandTerrain(atlas,atlas.main()),pieces).plan();
            h.assertTrue(plan.doors().size()==12 && doorsReached(plan)==12,"Missing planned approach: "+seed);
        }
        h.succeed();
    }

    // Plan only. Match the village test's full paving blocks and vertical step clearance.
    static int doorsReached(MigurdPlan.Result plan) {
        var blocks=new HashMap<Point,Character>();
        for (var e:plan.edits()) blocks.put(e.pos(),e.code());
        var seen=new HashSet<Point>();
        var open=new ArrayDeque<Point>();
        open.add(plan.meeting());
        seen.add(plan.meeting());
        int[][] directions={{1,0},{0,1},{-1,0},{0,-1}};
        while (!open.isEmpty()) {
            var p=open.removeFirst();
            for (var dir:directions) for (int dy=-1;dy<=1;dy++) {
                var q=new Point(p.x()+dir[0],p.y()+dy,p.z()+dir[1]);
                if (seen.contains(q)) continue;
                char floor=blocks.getOrDefault(new Point(q.x(),q.y()-1,q.z()),'.');
                if ("xcpshBW".indexOf(floor)<0 || !air(blocks,q,0) || !air(blocks,q,1)) continue;
                if (dy!=0 && !air(blocks,dy>0 ? p : q,2)) continue;
                seen.add(q);
                open.add(q);
            }
        }
        return (int) plan.doors().stream().filter(seen::contains).count();
    }

    private static boolean air(HashMap<Point,Character> blocks,Point p,int dy) {
        return blocks.getOrDefault(new Point(p.x(),p.y()+dy,p.z()),'.')=='.';
    }
}
