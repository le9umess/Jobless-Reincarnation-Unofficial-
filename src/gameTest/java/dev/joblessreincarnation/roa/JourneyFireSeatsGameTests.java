package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.util.LinkedHashMap;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyFireSeatsGameTests {
    private JourneyFireSeatsGameTests() {}

    private static JourneyRoute route(BlockPos centre, BlockPos hearth) {
        return new JourneyRoute(centre.north(40), centre.north(35), centre, hearth,
                hearth.east(4), centre.south(36), centre.south(40));
    }

    private static void check(GameTestHelper h, BiConsumer<ServerLevel,BlockPos> run) {
        var level = h.getLevel();
        var fire = h.absolutePos(new BlockPos(6,4,6));
        var saved = new LinkedHashMap<BlockPos,BlockState>();
        try {
            for (var cell : BlockPos.betweenClosed(fire.offset(-2,-1,-2),fire.offset(2,2,2))) {
                var old = level.getBlockState(cell);
                h.assertFalse(old.hasBlockEntity(), "Do not overwrite a block entity in the fixture");
                saved.put(cell.immutable(),old);
                level.setBlock(cell,(cell.getY()<fire.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(),2);
            }
            level.setBlock(fire,DemonBlocks.get("camp_stone_hearth").defaultBlockState()
                    .setValue(BlockStateProperties.LIT,false),2);
            run.accept(level,fire);
        } finally {
            saved.forEach((cell,state) -> level.setBlock(cell,state,2));
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "journeyFireSeats")
    public static void lookingFromCampPutsGuideLeftAndErisRight(GameTestHelper h) {
        check(h,(level,fire) -> {
            // Matches the reviewed P3: the hearth is four blocks north of the camp marker.
            for (int[] axis : new int[][]{{0,-4}, {4,0}, {0,4}, {-4,0}}) {
                int x = axis[0]/4, z = axis[1]/4;
                var plan = route(fire.offset(-axis[0],0,-axis[1]),fire);
                var pair = JourneyCamp.fireSeats(level,plan,fire,null,null);
                h.assertTrue(pair != null && pair.guide().equals(fire.offset(-x+2*z,0,-z-2*x))
                        && pair.eris().equals(fire.offset(-x-2*z,0,-z+2*x)), "Cardinal sides from camp");
            }
            var diagonal = route(fire.offset(-3,0,-3),fire);
            var pair = JourneyCamp.fireSeats(level,diagonal,fire,null,null);
            h.assertTrue(pair != null && pair.guide().equals(fire.offset(1,0,-2))
                    && pair.eris().equals(fire.offset(-2,0,1)), "Unit diagonal; round only after projecting");
            var skew = route(fire.offset(-3,0,4),fire);
            var tilted = JourneyCamp.fireSeats(level,skew,fire,null,null);
            h.assertTrue(tilted != null && tilted.guide().equals(fire.west(2))
                    && tilted.eris().equals(fire.offset(1,0,2)), "Oblique 3:4 axis retains both sides");
            level.setBlock(fire.offset(1,0,-1),Blocks.STONE.defaultBlockState(),2);
            h.assertTrue(JourneyCamp.fireSeats(level,diagonal,fire,null,null)==null,
                    "A wall at the second diagonal sight cell rejects the whole pair");
        });
    }

    @GameTest(template = "empty", batch = "journeyFireSeats")
    public static void exactSeatObstructionsNeverSearchForASingleReplacement(GameTestHelper h) {
        check(h,(level,fire) -> {
            var plan = route(fire.south(4),fire);
            var guide = fire.offset(-2,0,1);
            var eris = fire.offset(2,0,1);
            var baseline = JourneyCamp.fireSeats(level,plan,fire,null,null);
            h.assertTrue(baseline != null && baseline.guide().equals(guide) && baseline.eris().equals(eris),
                    "Both exact cells are initially free");
            for (var p : new BlockPos[]{guide,eris}) {
                for (var cell : new BlockPos[]{p,p.above(),p.above(2)}) {
                    level.setBlock(cell,Blocks.STONE.defaultBlockState(),2);
                    h.assertTrue(JourneyCamp.fireSeats(level,plan,fire,null,null)==null,
                            "A single obstruction must return neither seat: "+cell);
                    level.setBlock(cell,Blocks.AIR.defaultBlockState(),2);
                }
                for (var floor : new Block[]{
                        Blocks.AIR,Blocks.STONE_SLAB,Blocks.MAGMA_BLOCK}) {
                    level.setBlock(p.below(),floor.defaultBlockState(),2);
                    h.assertTrue(JourneyCamp.fireSeats(level,plan,fire,null,null)==null,
                            "Drop, partial support or unsafe floor: "+floor);
                }
                level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
                h.assertTrue(baseline.equals(JourneyCamp.fireSeats(level,plan,fire,null,null)),
                        "Recheck the same cells when clear");
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyFireSeats")
    public static void actualOccupantsAreExcludedOnlyFromTheirOwnSeat(GameTestHelper h) {
        check(h,(level,fire) -> {
            var plan = route(fire.south(4),fire);
            var pair = JourneyCamp.fireSeats(level,plan,fire,null,null);
            h.assertTrue(pair != null, "Initial pair");
            var man = ModContent.RUIJERD.get().create(level);
            var girl = ModContent.ROA_ERIS.get().create(level);
            h.assertTrue(man != null && girl != null, "Registered companions");
            try {
                girl.grow();
                girl.campPose(CampPose.STAND);
                FirstFireParty.face(man,pair.guide(),40);
                FirstFireParty.face(girl,pair.eris(),-40);
                h.assertTrue(level.addFreshEntity(man) && level.addFreshEntity(girl), "Real occupied seats");
                man.campPose(CampPose.SITTING);
                float manYaw = man.getYRot(), girlYaw = girl.getYRot();
                h.assertTrue(JourneyCamp.fireSeats(level,plan,fire,null,null)==null,
                        "An unrelated pair cannot occupy these cells");
                h.assertTrue(JourneyCamp.fireSeats(level,plan,fire,girl,man)==null,
                        "Cannot ignore both actors in both collision queries");
                h.assertTrue(pair.equals(JourneyCamp.fireSeats(level,plan,fire,man,girl)),
                        "The two current occupants keep their positions");
                h.assertTrue(man.campPose()==CampPose.SITTING && girl.campPose()==CampPose.STAND
                        && man.getYRot()==manYaw && girl.getYRot()==girlYaw
                        && man.position().equals(pair.guide().getBottomCenter())
                        && girl.position().equals(pair.eris().getBottomCenter()),
                        "Seat selection does not move, turn or reseat the actors");
            } finally {
                man.discard();
                girl.discard();
            }
            h.assertTrue(pair.equals(JourneyCamp.fireSeats(level,plan,fire,null,null)),
                    "No stale occupants after departure");
        });
    }

    @GameTest(template = "empty", batch = "journeyFireSeats")
    public static void actualHearthAndLoadedWorldBoundsAreRequired(GameTestHelper h) {
        check(h,(level,fire) -> {
            var camp = fire.south(4);
            var plan = route(camp,camp.east(4));
            h.assertTrue(JourneyCamp.fireSeats(level,plan,null,null,null)==null
                    && JourneyCamp.fireSeats(level,plan,plan.hearth(),null,null)==null,
                    "Never use a missing stove or the nominal empty mark");
            var pair = JourneyCamp.fireSeats(level,plan,fire,null,null);
            h.assertTrue(pair != null && pair.guide().equals(fire.offset(-2,0,1)),
                    "Replacement stove controls the axis even before lighting");
            h.assertTrue(JourneyCamp.fireSeats(level,route(fire,fire),fire,null,null)==null,
                    "Coincident camp and stove have no facing");
            h.assertTrue(JourneyCamp.fireSeats(level,route(fire.south(13),fire.south(12)),fire,null,null)==null,
                    "A distant block outside both replacement ranges is ineligible");
            var beyond = new BlockPos(30_000_000,fire.getY(),0);
            h.assertTrue(JourneyCamp.fireSeats(level,route(beyond.south(4),beyond),beyond,null,null)==null,
                    "Outside the horizontal world limit");
            var cold = fire.offset(4_000_000,0,4_000_000);
            var chunks = level.getChunkSource();
            h.assertTrue(chunks.getChunkNow(cold.getX()>>4,cold.getZ()>>4)==null, "Cold fixture");
            h.assertTrue(JourneyCamp.fireSeats(level,route(cold.south(4),cold),cold,null,null)==null
                    && chunks.getChunkNow(cold.getX()>>4,cold.getZ()>>4)==null, "No synchronous chunk load");
        });
    }
}
