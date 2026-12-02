package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationBearingOrderGameTests {
    private static List<BlockPos> fields(BlockPos gate) {
        return List.of(gate.south(240), gate.offset(160,0,160), gate.offset(-160,0,160), gate.east(240),
                gate.offset(160,0,-160), gate.north(240), gate.offset(-160,0,-160), gate.west(240));
    }

    // From a point already on the expected exterior ray the scout can point straight ahead.
    // Reading the public walking direction this way distinguishes bearings that share a village corner.
    private static boolean pointsBeyond(GraduationField.Search search, BlockPos gate, BlockPos field) {
        var direction=search.direction(field);
        long x=field.getX()-gate.getX(), z=field.getZ()-gate.getZ();
        long dx=direction.getX()-field.getX(), dz=direction.getZ()-field.getZ();
        return x*dz==z*dx && x*dx+z*dz>0;
    }

    @GameTest(template="empty")
    public static void searchUsesTheFirstRemainingCandidateSectorInSouthFirstOrder(GameTestHelper h) {
        var gate=h.absolutePos(BlockPos.ZERO);
        var order=fields(gate);
        for(int i=0;i<=order.size();i++) {
            // Reverse the input and mix in out-of-band and village-interior points.
            var candidates=new ArrayList<>(order.subList(i,order.size()).reversed());
            candidates.addAll(List.of(gate.south(79),gate.south(301),gate.north(96)));
            var search=new GraduationField.Search(gate,candidates);
            if(i==order.size()) h.assertTrue(search.exhausted(),"Rejected points cannot create a phantom bearing");
            else h.assertTrue(pointsBeyond(search,gate,order.get(i)),
                    "First eligible sector should point beyond "+order.get(i)+"; actual direction "+search.direction(order.get(i)));
        }
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="graduationBearingSharedExit",skyAccess=true,timeoutTicks=2000)
    public static void blockedSouthTurnsSoutheastWithoutReplayingTheSharedExit(GameTestHelper h) {
        var w=h.getLevel(); var gate=h.absolutePos(new BlockPos(20,2,34));
        for(int x=-9;x<=9;x++) for(int z=-2;z<=15;z++) {
            var feet=gate.offset(x,0,z);
            w.setBlock(feet.below(),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for(int y=0;y<5;y++) w.setBlock(feet.above(y),Blocks.AIR.defaultBlockState(),2);
        }
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0 || z!=0)
            for(int y=0;y<4;y++) w.setBlock(gate.offset(x,y,z),Blocks.STONE.defaultBlockState(),2);
        var order=fields(gate); var search=new GraduationField.Search(gate,order.reversed());
        var tutor=ModContent.ROXY_TUTOR.get().create(w);
        h.assertTrue(tutor!=null,"The fixture can create a tutor");
        tutor.moveTo(Vec3.atBottomCenterOf(gate)); tutor.setOnGround(true);
        h.assertTrue(w.addFreshEntity(tutor),"The tutor starts inside the four-block enclosure");
        tutor.claimExcursionMovement();
        var walker=new ExcursionWalker();
        class Walk implements Runnable {
            final LinkedHashSet<BlockPos> blocked=new LinkedHashSet<>();
            BlockPos leg; long changedAt; boolean done;
            void close(){done=true; tutor.releaseExcursionMovement(); tutor.discard();}
            public void run() {
                if(done) return;
                try {
                    long now=w.getGameTime(); var at=tutor.blockPosition();
                    h.assertTrue(at.equals(gate),"The physical starting foot must stay the same across the bearing change");
                    if(blocked.size()==3) {
                        if(now-changedAt<=600) return;
                        var next=search.scoutStep(w,at,now);
                        h.assertTrue(next!=null && next.getZ()>gate.getZ() && !blocked.contains(next),
                                "The southeast survey must try a fresh southern gate foot even after the short retry timer expires");
                        close(); h.succeed(); return;
                    }
                    if(leg==null) leg=search.scoutStep(w,at,now);
                    if(leg==null) return;
                    var motion=walker.move(tutor,leg,null);
                    h.assertFalse(motion==ExcursionTravel.Motion.ARRIVED,"The enclosure prevents the real native walk");
                    if(motion==ExcursionTravel.Motion.BLOCKED) {
                        h.assertTrue(blocked.add(leg),"Each blocked walk was actually issued to a different foot");
                        search.scoutBlocked(w,at,leg,now); leg=null;
                        var expected=order.get(blocked.size()==3 ? 1 : 0);
                        h.assertTrue(pointsBeyond(search,gate,expected),
                                "After "+blocked.size()+" blocked walks the direction should point beyond "+expected+"; got "+search.direction(expected));
                        changedAt=now;
                    }
                } catch(RuntimeException|Error e){close(); throw e;}
            }
        }
        var walk=new Walk(); h.onEachTick(walk);
        h.runAfterDelay(1950,()->{if(!walk.done){walk.close();h.fail("Gate survey timed out at "+walk.leg+" after "+walk.blocked);}});
    }

    private GraduationBearingOrderGameTests() {}
}
