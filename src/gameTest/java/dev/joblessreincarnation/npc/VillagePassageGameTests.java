package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VillagePassageGameTests {
    @GameTest(template="graduation_road", batch="graduationPavedSquare", skyAccess=true, timeoutTicks=240)
    public static void pavedSquareRoadKeepsItsFloorUnderAnArch(GameTestHelper h) {
        var w=h.getLevel();
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var square=layout.byKey.get("village_square");
        int lx=square.x()+square.width()/2, lz=square.z()+square.depth()/2;
        BlockPos centre=h.absolutePos(new BlockPos(18,8,30));
        var village=new MeadowVillageGround(GraduationFieldGameTests.village(h,centre.offset(88-lx,0,175-lz)),layout);
        BlockPos start=centre.north(10), goal=centre.south(10);
        for (int z=-12;z<=12;z++) for (int x=-4;x<=4;x++) {
            BlockPos p=centre.offset(x,0,z);
            Block road=z<0 ? Blocks.COBBLESTONE : z<4 ? Blocks.OAK_PLANKS : Blocks.STONE_SLAB;
            ground(w,p,Math.abs(x)<=1 ? road : Blocks.FARMLAND);
            if (Math.abs(x)<=1) w.setBlock(p.above(2),Blocks.STONE_BRICKS.defaultBlockState(),2);
        }
        var survey=village.new Survey();
        var horse=ModContent.CARAVAGGIO.get().getDimensions();
        var tutor=ModContent.ROXY_TUTOR.get().getDimensions();
        Vec3 a=Vec3.atBottomCenterOf(start), b=Vec3.atBottomCenterOf(goal);
        h.assertTrue(centre.equals(survey.floor(w,centre.getX(),centre.getZ(),centre.getY()))
                        && goal.equals(survey.floor(w,goal.getX(),goal.getZ(),goal.getY()))
                        && survey.passage(w,start,goal) && village.physical(w,horse,a,b) && village.physical(w,tutor,a,b),
                "Both footprints can follow the three-wide paved road through the square, over slabs and under its roof");
        h.assertTrue(survey.floor(w,centre.getX(),centre.getZ(),centre.getY()+3)==null
                        && !village.physical(w,horse,a.add(0,3,0),b.add(0,3,0)),
                "The upper face of the roof over that same open street is not village ground");
        w.setBlock(centre.east().above(),Blocks.OAK_LEAVES.defaultBlockState(),2);
        h.assertTrue(!village.physical(w,horse,a,b) && village.physical(w,tutor,a,b),
                "Low leaves clip the horse's shoulder while the narrower tutor still fits");
        w.removeBlock(centre.east().above(),false);
        // The actual one-block planner must pick this layer too. All other standing columns around the
        // street are cultivated, and the heightmap directly above the required lane returns the arch.
        var route=new MeadowApproach(start,goal,Set.of(),village);
        h.onEachTick(new Runnable() {
            private BlockPos previous=start;
            public void run() {
                route.survey(w);
                BlockPos step;
                while ((step=route.next())!=null) {
                    h.assertTrue(step.getY()==start.getY() && Math.abs(step.getX()-start.getX())<=1
                                    && village.physical(w,horse,horseNode(previous),horseNode(step)),
                            "The selected native leg remains on the usable street beneath the arch");
                    previous=step;
                }
                if (GraduationField.horizontalDistanceSquared(previous,goal)<=49) h.succeed();
                else h.assertFalse(route.failed(),"A high roof must not hide the only usable route from the planner");
            }
        });
    }

    @GameTest(template="graduation_road", batch="graduationAuthoredPlaza", skyAccess=true, timeoutTicks=300)
    public static void authoredPavingLeadsBothWalkersAroundTheIntactWell(GameTestHelper h) {
        var w=h.getLevel();
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var plaza=layout.byKey.get("village_square");
        int lx=plaza.x()+plaza.width()/2, lz=plaza.z()+plaza.depth()/2;
        BlockPos centre=h.absolutePos(new BlockPos(18,8,30));
        var village=new MeadowVillageGround(GraduationFieldGameTests.village(h,centre.offset(88-lx,0,175-lz)),layout);
        BlockPos start=centre.north(12), goal=centre.south(15);
        for(int x=-10;x<=10;x++) for(int z=-16;z<=18;z++) {
            boolean inSquare=plaza.rect().contains(lx+x,lz+z);
            ground(w,centre.offset(x,0,z),inSquare ? Blocks.GRASS_BLOCK : Math.abs(x)<=1 ? Blocks.DIRT_PATH : Blocks.FARMLAND);
        }
        var template=w.getStructureManager().get(plaza.template()).orElseThrow();
        var origin=centre.offset(plaza.x()-lx,-1,plaza.z()-lz).offset(plaza.offset());
        var settings=new StructurePlaceSettings().setRotation(plaza.rotation()).setIgnoreEntities(true).setKnownShape(true);
        h.assertTrue(template.placeInWorld(w,origin,origin,settings,w.random,2)
                        && w.getBlockState(centre.below()).is(Blocks.WATER) && w.getBlockState(centre.east()).is(Blocks.STONE_BRICKS),
                "The generated village template supplies its own paving, flowerbeds, stone well wall and water");
        var horse=ModContent.CARAVAGGIO.get().getDimensions();
        var tutor=ModContent.ROXY_TUTOR.get().getDimensions();
        Vec3 wall=Vec3.atBottomCenterOf(centre.east().above());
        h.assertTrue(!village.physical(w,horse,horseNode(start),horseNode(goal))
                        && !village.physical(w,tutor,Vec3.atBottomCenterOf(start),Vec3.atBottomCenterOf(goal))
                        && !village.physical(w,horse,wall,wall),
                "Neither body can cross the well, and the top of the intact rim cannot be chosen as street level");
        var route=new MeadowApproach(start,goal,Set.of(),village);
        h.onEachTick(new Runnable() {
            private BlockPos previous=start;
            private boolean passedWell;
            public void run() {
                route.survey(w);
                BlockPos step;
                while((step=route.next())!=null) {
                    h.assertTrue(village.physical(w,horse,horseNode(previous),horseNode(step))
                                    && village.physical(w,tutor,Vec3.atBottomCenterOf(previous),Vec3.atBottomCenterOf(step)),
                            "Every leg fits the actual horse and tutor beside the public square's fixtures");
                    if(previous.getZ()<centre.getZ() && step.getZ()>=centre.getZ()) {
                        double t=(double)(centre.getZ()-previous.getZ())/(step.getZ()-previous.getZ());
                        double x=previous.getX()+t*(step.getX()-previous.getX());
                        passedWell=Math.abs(x-centre.getX())>=2;
                    }
                    previous=step;
                }
                if(GraduationField.horizontalDistanceSquared(previous,goal)<=49) {
                    h.assertTrue(passedWell,"The selected route crossed beside the real well on authored side paving");
                    h.succeed();
                } else h.assertFalse(route.failed(),"Both original body widths have a continuous walking route around the well");
            }
        });
    }

    @GameTest(template="graduation_road", batch="graduationWithdrawingHooves", skyAccess=true)
    public static void outboundFeetCanOnlyWithdrawFromExistingContacts(GameTestHelper h) {
        var w=h.getLevel();
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var house=layout.byKey.get("rawls_cabin");
        BlockPos edge=h.absolutePos(new BlockPos(18,8,30));
        var village=new MeadowVillageGround(GraduationFieldGameTests.village(h,
                edge.offset(88-house.x(),0,175-house.z()-house.depth()/2)),layout);
        for(int x=-8;x<=4;x++) for(int z=-3;z<=3;z++) ground(w,edge.offset(x,0,z),Blocks.GRASS_BLOCK);
        var horse=ModContent.CARAVAGGIO.get().getDimensions();
        Vec3 from=Vec3.atBottomCenterOf(edge.west()), west=new Vec3(-2,0,0);
        h.assertTrue(village.physical(w,horse,from,from.add(west))
                        && !village.physical(w,horse,from,from.subtract(west))
                        && !village.physical(w,horse,from.add(west),from),
                "The overlapping shoulder can leave the saved house plot but cannot enter or traverse it");
        w.setBlock(edge,Blocks.STONE_BRICKS.defaultBlockState(),2);
        w.setBlock(edge.above(),Blocks.STONE_BRICKS.defaultBlockState(),2);
        h.assertFalse(village.physical(w,horse,from,from.add(west)),"A solid wall still clips the retreating body");

        BlockPos path=edge.west(5), crop=path.east();
        from=Vec3.atBottomCenterOf(path);
        var footprint=horse.makeBoundingBox(from);
        w.setBlock(crop.below(),Blocks.FARMLAND.defaultBlockState(),2);
        w.setBlock(crop,Blocks.WHEAT.defaultBlockState(),2);
        Vec3 partial=new Vec3(-.08,0,0);
        h.assertTrue(ExcursionFeet.cropFreeTravel(w,footprint,partial) && ExcursionFeet.cropFreeTravel(w,footprint,west)
                        && village.physical(w,horse,from,from.add(west)),
                "A retreat can monotonically shrink the existing crop contact over several small steps");
        h.assertTrue(!ExcursionFeet.cropFreeTravel(w,footprint,Vec3.ZERO)
                        && !ExcursionFeet.cropFreeTravel(w,footprint,west.reverse())
                        && !ExcursionFeet.cropFreeTravel(w,footprint.move(west),west.reverse())
                        && !village.physical(w,horse,from,from.subtract(west)),
                "Standing, advancing through the row, and re-entry cannot use the retreat exception");
        w.setBlock(path.west(2).below(),Blocks.FARMLAND.defaultBlockState(),2);
        h.assertTrue(!ExcursionFeet.cropFreeTravel(w,footprint,west) && !village.physical(w,horse,from,from.add(west)),
                "Leaving one cultivated column grants no contact with a new one on the far side");
        try (var trip=new ExcursionTestVillage(h)) {
            trip.install();
            h.assertTrue(ExcursionTravel.begin(w,UUID.randomUUID(),trip.teacher,trip.horse),"The original horse is on its outbound trip");
            BlockPos lane=trip.gate.south(4);
            for(int x=-2;x<=3;x++) for(int z=-2;z<=2;z++) ground(w,lane.offset(x,0,z),Blocks.GRASS_BLOCK);
            w.setBlock(lane.east().below(),Blocks.FARMLAND.defaultBlockState(),2);
            trip.horse.moveTo(lane.getX()+.42,lane.getY(),lane.getZ()+.5,0,0);
            trip.horse.setOnGround(true);
            Node rounded=new Node(lane.getX(),lane.getY(),lane.getZ()-1);
            Node exit=new Node(rounded.x-1,rounded.y,rounded.z), across=new Node(rounded.x+1,rounded.y,rounded.z);
            rounded.type=exit.type=across.type=PathType.WALKABLE;
            var outward=new Path(List.of(rounded,exit),exit.asBlockPos(),true);
            var inward=new Path(List.of(rounded,across),across.asBlockPos(),true);
            h.assertTrue(ExcursionFeet.safePath(trip.horse,outward) && ExcursionFeet.cropFreeNext(trip.horse,outward)
                            && !ExcursionFeet.safePath(trip.horse,inward) && !ExcursionFeet.cropFreeNext(trip.horse,inward)
                            && ExcursionFeet.shortApproach(trip.horse,trip.horse.position().add(partial))!=null,
                    "The reached integer horse node is skipped by native navigation; the real first move and each fine step must withdraw");
        }
        h.succeed();
    }

    @GameTest(template="graduation_road", batch="graduationTerraceHooves", skyAccess=true)
    public static void horseCanShareDryTerracesWithoutCrossingACliff(GameTestHelper h) {
        var w=h.getLevel();
        BlockPos p=h.absolutePos(new BlockPos(16,8,30));
        var layout=BuenaVillageLayout.load(w.getServer().getResourceManager(),w.getStructureManager());
        var village=new MeadowVillageGround(GraduationFieldGameTests.village(h,p),layout);
        // Two neighbouring one-block grassy steps. The diagonal hoof at the far corner reaches
        // a third level, while the centre of the horse stays over the upper two terraces.
        int[][] drop={{0,0,0},{0,1,1},{1,2,2}};
        for (int z=0;z<3;z++) for (int x=0;x<3;x++)
            ground(w,p.offset(x-2,-drop[z][x],z-1),Blocks.GRASS_BLOCK);
        var horse=ModContent.CARAVAGGIO.get().create(w);
        var size=horse.getDimensions(horse.getPose());
        Vec3 start=new Vec3(p.getX(),p.getY(),p.getZ()), end=start.add(-1,0,1);
        for(int i=0;i<=10;i++) {
            Vec3 support=ExcursionFeet.surface(w,horse,start.lerp(end,i/10.0));
            h.assertTrue(support!=null && support.y==start.y,
                    "The native standing surface remains level throughout the diagonal");
        }
        h.assertTrue(village.physical(w,size,start,end),"A distant low hoof corner does not invalidate the continuous central footing");

        BlockPos shelf=p.east(6);
        for(int x=-2;x<=4;x++) for(int z=-2;z<=3;z++)
            ground(w,shelf.offset(x,x<=0 ? 0 : -2,z),Blocks.GRASS_BLOCK);
        Vec3 sliver=new Vec3(shelf.getX()+1+size.width()*.5-.04,shelf.getY(),shelf.getZ()+.5);
        h.assertTrue(ExcursionFeet.surface(w,horse,sliver)!=null && !village.physical(w,size,sliver,sliver.add(0,0,1)),
                "A four-centimetre overlap with the shelf cannot carry the centre over the drop");
        Vec3 ledge=Vec3.atBottomCenterOf(shelf);
        h.assertFalse(village.physical(w,size,ledge,ledge.add(2,-2,0)),"A genuine two-block drop cannot become a walking leg");
        h.succeed();
    }

    private static void ground(ServerLevel w,BlockPos feet,Block block) {
        w.setBlock(feet.below(),block.defaultBlockState(),2);
        for (int y=0;y<5;y++) w.setBlock(feet.above(y),Blocks.AIR.defaultBlockState(),2);
    }

    private static Vec3 horseNode(BlockPos p) {
        return new Vec3(p.getX()+1,p.getY(),p.getZ()+1);
    }
}
