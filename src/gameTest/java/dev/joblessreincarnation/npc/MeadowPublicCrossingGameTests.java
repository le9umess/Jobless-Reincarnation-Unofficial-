package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MeadowPublicCrossingGameTests {
    private record Village(BuenaVillageLayout layout,BuenaVillagePlan plan,BlockPos centre,BlockPos gate) {
        MeadowScoutRoute route() {
            var route=new MeadowScoutRoute(gate);
            route.mapLandmarks(plan,layout);
            return route;
        }
    }

    private static Village village(GameTestHelper h,BlockPos centre) {
        var w=h.getLevel();
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var square=layout.byKey.get("village_square");
        var gate=centre.offset(88-square.x()-square.width()/2,0,175-square.z()-square.depth()/2);
        return new Village(layout,GraduationFieldGameTests.village(h,gate),centre,gate);
    }

    @GameTest(template="graduation_road",batch="graduationPublicStreetChoice",skyAccess=true)
    public static void anUnseenNorthernSectorCanTakeOneConnectedStreetAcrossTheSquare(GameTestHelper h) {
        var v=village(h,h.absolutePos(new BlockPos(18,8,30)));
        var route=v.route();
        BlockPos north=v.gate().north(303), west=v.gate().west(303), entry=v.centre().south(22), shoulder=v.centre().south(2);
        h.assertTrue(route.publicCrossing(v.gate(),north,p->true,p->false)==null
                        && route.publicCrossing(entry,v.gate().south(303),p->true,p->false)==null,
                "The southern first probe and the stretch before the public junction keep their old headings");
        BlockPos mouth=route.publicCrossing(entry,north,p->true,p->false);
        h.assertTrue(mouth!=null && mouth.getX()>v.centre().getX() && mouth.getZ()==v.centre().getZ(),
                "The nearer connected public arm leads east around the private end of the northern street");
        var data=new ExcursionTravelData();
        h.assertTrue(route.roadSteps(v.layout(),shoulder,mouth,data,true).contains(mouth)
                        && !route.roadSteps(v.layout(),shoulder,north,data,false).contains(mouth)
                        && north.equals(route.surveyHeading(shoulder,north)),
                "The blind turn can move sideways before gaining four northern blocks; a known heading receives no such candidate");
        h.assertTrue(mouth.equals(route.publicCrossing(shoulder,west,p->true,p->false))
                        && mouth.equals(route.publicCrossing(shoulder,north,p->true,p->false)),
                "Changing the unobserved compass label twice preserves the selected street and marks neither end blocked");
        var far=route.publicCrossing(mouth,north,p->true,p->false);
        h.assertTrue(far!=null && far.getX()>mouth.getX()+18 && far.equals(route.publicCrossing(mouth.east(10),north,p->true,p->false)),
                "The same connected cross street remains the target until the party reaches its far end");
        h.assertTrue(route.publicCrossing(far,north,p->true,p->false)==null
                        && route.publicCrossing(shoulder,west,p->true,p->false)==null,
                "Finishing the physical crossing resumes the compass without reversing through the same square");
        route.publicCrossing(v.gate(),north,p->true,p->false);
        h.assertTrue(mouth.equals(route.publicCrossing(entry,north,p->true,p->false)),
                "A separately observed departure and return opens a fresh visit to the junction");
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="graduationPublicStreetBlocked",skyAccess=true)
    public static void onlyARealRefusalSpendsOneStreetAndAColdMouthReadsNoChunk(GameTestHelper h) {
        var v=village(h,h.absolutePos(new BlockPos(18,8,30)));
        var route=v.route();
        BlockPos north=v.gate().north(303), west=v.gate().west(303), start=v.centre().south(20);
        var east=route.publicCrossing(start,north,p->true,p->false);
        route.publicCrossing(start,west,p->true,p->false);
        h.assertTrue(east.equals(route.publicCrossing(start,north,p->true,p->false)) && route.refusePublicCrossing(north),
                "Two compass relabels leave the other public arm available after a genuine refusal");
        var other=route.publicCrossing(start,north,p->true,p->false);
        h.assertTrue(other!=null && other.getX()<v.centre().getX() && !route.refusePublicCrossing(north)
                        && route.publicCrossing(start,north,p->true,p->false)==null,
                "After both independently refused ends, this visit cannot select either one again");
        var blocked=v.route().publicCrossing(start,north,p->p.getX()<=east.getX(),p->false);
        h.assertTrue(other.equals(blocked),"A known blocked eastern far end selects the other public arm before setting out");

        var cold=village(h,v.centre().offset(700000,0,700000));
        var remote=cold.route();
        var absent=cold.centre().south(20);
        var w=h.getLevel();
        int[] reads={0};
        h.assertTrue(remote.publicCrossing(absent,cold.gate().north(303),p->{reads[0]++;return true;},
                        p->w.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null)==null && reads[0]==0
                        && w.getChunkSource().getChunkNow(absent.getX()>>4,absent.getZ()>>4)==null,
                "Absent streets cause neither a surface read nor a chunk request");
        h.assertTrue(remote.publicCrossing(absent,cold.gate().north(303),p->true,p->false)!=null,
                "An earlier missing observation did not consume a physical refusal");
        h.succeed();
    }

    @GameTest(template="graduation_road",batch="graduationPublicStreetWell",skyAccess=true)
    public static void theSelectedPublicTurnFitsTheRealTutorAndHorseBesideTheWell(GameTestHelper h) {
        var w=h.getLevel();
        var v=village(h,h.absolutePos(new BlockPos(18,8,30)));
        var square=v.layout().byKey.get("village_square");
        for(int x=-10;x<=12;x++) for(int z=-10;z<=12;z++) {
            var p=v.centre().offset(x,0,z);
            w.setBlock(p.below(),Blocks.GRASS_BLOCK.defaultBlockState(),2);
            for(int y=0;y<=4;y++) w.setBlock(p.above(y),Blocks.AIR.defaultBlockState(),2);
        }
        var origin=v.centre().offset(-square.width()/2,-1,-square.depth()/2).offset(square.offset());
        var settings=new StructurePlaceSettings().setRotation(square.rotation()).setIgnoreEntities(true).setKnownShape(true);
        h.assertTrue(w.getStructureManager().get(square.template()).orElseThrow().placeInWorld(w,origin,origin,settings,w.random,2)
                        && w.getBlockState(v.centre().below()).is(Blocks.WATER),"Place the authentic village well and its surrounding fixtures");
        var route=v.route();
        var shoulder=v.centre().south(2);
        var mouth=route.publicCrossing(shoulder,v.gate().north(303),p->true,p->false);
        h.assertTrue(mouth!=null && mouth.getX()>v.centre().getX(),"The blind guide chooses the public eastern mouth");
        var corner=new BlockPos(mouth.getX()-3,shoulder.getY(),shoulder.getZ());
        var village=new MeadowVillageGround(v.plan(),v.layout());
        var tutor=ModContent.ROXY_TUTOR.get().create(w);
        var horse=ModContent.CARAVAGGIO.get().create(w);
        try {
            var tutorStart=ExcursionFeet.surface(w,tutor,shoulder);
            var horseStart=ExcursionFeet.surface(w,horse,horseNode(shoulder));
            h.assertTrue(tutorStart!=null && horseStart!=null,"Both native footprints are supported on the southern shoulder");
            tutor.moveTo(tutorStart); horse.moveTo(horseStart); tutor.setOnGround(true); horse.setOnGround(true);
            h.assertTrue(w.addFreshEntity(tutor) && w.addFreshEntity(horse) && ExcursionWalker.canReachFootstep(tutor,mouth)
                            && ExcursionWalker.canReachFootstep(horse,mouth),"Both real native navigators can reach the selected public turn");
            var t=tutor.getDimensions(tutor.getPose()); var s=horse.getDimensions(horse.getPose());
            BlockPos previous=shoulder;
            for (var next:List.of(corner,corner.east().north(),mouth.west().south(),mouth)) {
                h.assertTrue(village.physical(w,t,Vec3.atBottomCenterOf(previous),Vec3.atBottomCenterOf(next))
                                && village.physical(w,s,horseNode(previous),horseNode(next)),
                        "Each side-paving segment clears both bodies beside the intact well");
                previous=next;
            }
            h.assertFalse(village.physical(w,s,horseNode(shoulder),horseNode(v.centre().north(3))),"The direct shortcut across the well stays blocked");
            w.setBlock(corner.west(2).south().above(),Blocks.OAK_LEAVES.defaultBlockState(),2);
            h.assertTrue(village.physical(w,t,Vec3.atBottomCenterOf(shoulder),Vec3.atBottomCenterOf(corner))
                            && !village.physical(w,s,horseNode(shoulder),horseNode(corner)),
                    "A changed low shoulder that clips only the real horse invalidates the suggested leg");
        } finally { tutor.discard(); horse.discard(); }
        h.succeed();
    }

    private static Vec3 horseNode(BlockPos p) { return new Vec3(p.getX()+1,p.getY(),p.getZ()+1); }
}
