package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyPartyGameTests {
    @GameTest(template = "empty", batch = "journeyParty")
    public static void travelDoesNotTakeOverAnExistingVillageLease(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var plan = new MigurdMeeting.Plan(f.at, f.at, f.at, f.at);
            var old = new MigurdParty(f.level, plan);
            try (old) {
                h.assertTrue(old.show(MigurdParty.Role.ERIS, f.at.east(2), Component.literal("Eris")), "Older lease");
                var resident = old.actor(MigurdParty.Role.ERIS);
                f.party.follow(f.player, f.at.north(300));
                h.assertFalse(f.party.settle(f.at.west(2), f.at.east(2), false), "No copy or partial pair");
                h.assertTrue(f.party.guide() == null && !f.party.owns(resident) && resident.isAlive()
                        && f.level.getEntity(FirstFireParty.identity(DemonWorlds.identity(f.level).orElseThrow())) == null,
                        "No borrowed actor and no extra guide");
            }
            f.party.follow(f.player, f.at.east(5000));
            var guide = f.party.guide();
            var girl = f.party.eris();
            h.assertTrue(guide != null && girl != null && f.party.owns(guide) && f.party.owns(girl)
                    && girl.campTraveller() && girl.travelCloak() && girl.olderEris(), "Two travellers in the field");
            h.assertTrue(guide.getX() < f.player.getX() && girl.getX() < f.player.getX()
                    && guide.distanceToSqr(girl) >= 1 && guide.distanceToSqr(f.player) < 36
                    && girl.distanceToSqr(f.player) < 36, "Follow the current player, not a distant marker");
            try (var other = new JourneyParty(f.level)) {
                h.assertFalse(other.settle(f.at.west(4), f.at.east(4), false), "No second pair");
            }
            h.assertTrue(f.party.guide() == guide && f.party.eris() == girl, "Other close cannot discard this pair");
            f.disconnect.run();
            h.assertFalse(f.party.tick(List.of(f.player)), "A disconnected last member may still be in the caller list");
            h.assertTrue(guide.isRemoved() && girl.isRemoved() && !f.party.owns(girl), "Clean release");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void exactSeatsRejectHazardsCrowdingAndStaleActors(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var a = f.at.west(3);
            var b = f.at.east(2);
            h.assertFalse(f.party.settle(a, a, false), "Two distinct feet");
            h.assertFalse(f.party.settle(a, f.at, false), "Player feet stay free");
            f.level.setBlock(b.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
            h.assertFalse(f.party.settle(a, b, false), "No neighbouring substitute for an unsafe seat");
            f.level.setBlock(b.below(), Blocks.STONE.defaultBlockState(), 2);
            f.level.setBlock(b.above(), Blocks.STONE.defaultBlockState(), 2);
            h.assertFalse(f.party.settle(a, b, false), "Headroom required");
            h.assertTrue(f.party.tick(List.of(f.player)) && f.party.guide() == null, "Director can retry safely");
            f.level.setBlock(b.above(), Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(f.party.settle(a, b, true), "Initial cast at checked seats");
            var man = (RuijerdActor) f.party.guide();
            var girl = f.party.eris();
            h.assertTrue(man.campPose() == CampPose.SITTING && girl.campPose() == CampPose.STAND,
                    "Only the guide supports sitting");
            h.assertTrue(f.party.settle(a, b, false) && man.campPose() == CampPose.STAND, "Stand to depart");
            girl.discard();
            h.assertTrue(!f.party.tick(List.of(f.player)) && man.isRemoved() && !f.party.settle(a, b, false),
                    "No stale pair or automatic replacement");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void repeatedStopKeepsTheGuideUnderCoverDuringAClearRegroup(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var cover = f.at.west(5).north(2);
            var pass = f.at.east(5).north(2);
            var t = f.level.getGameTime();
            h.assertTrue(f.party.settle(cover, cover.east(2), false), "At cover");
            var man = f.party.guide();
            var girl = f.party.eris();
            h.assertFalse(f.party.settle(cover, pass, false), "A command is not an arrival");
            h.assertTrue(f.party.tickAt(List.of(f.player), t) && girl.getMoveControl().hasWanted()
                    && girl.getMoveControl().getWantedX() > girl.getX() && girl.campPose() == CampPose.WALK,
                    "A real next step goes to MoveControl");
            h.assertFalse(f.party.settle(cover, pass, false), "Same command while stalled");
            h.assertTrue(f.party.tickAt(List.of(f.player), t + 139) && !f.party.settle(cover, pass, false),
                    "No early correction");
            h.assertTrue(f.party.tickAt(List.of(f.player), t + 140) && f.party.settle(cover, pass, false)
                    && girl.position().equals(pass.getBottomCenter()) && man.position().equals(cover.getBottomCenter())
                    && f.player.position().equals(f.at.getBottomCenter()), "Only Eris catches up; exact covered feet");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void aSolidWallNeedsTheFullNotifiedWaitAndAnIntactDestination(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var a = f.at.west(4).north(2);
            var end = f.at.east(1).north(2);
            var b = f.at.east(5).south(2);
            long t = f.level.getGameTime();
            h.assertTrue(f.party.settle(a, b, false), "Initial pair");
            for (int y = 0; y <= 2; y++) f.level.setBlock(a.east(2).above(y), Blocks.STONE.defaultBlockState(), 2);
            h.assertFalse(f.party.settle(end, b, false), "Request movement without snapping");
            var present = List.of(f.player);
            h.assertTrue(f.party.tickAt(present, t) && f.party.tickAt(present, t + 140)
                    && !f.party.settle(end, b, false) && f.party.guide().blockPosition().equals(a),
                    "A clear destination behind a wall is not sufficient");
            h.assertTrue(f.party.tickAt(present,t+420) && f.party.guide().blockPosition().equals(a)
                    && f.party.stalled(t+420) && f.party.blockedByOccupant(t+420)==null, "Wall is not a person");
            f.party.alertedAt(t+420);
            h.assertTrue(f.party.tickAt(present,t+619) && f.party.guide().blockPosition().equals(a),
                    "No shortcut before the warning has had 200 ticks");
            f.level.setBlock(end.above(), Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(f.party.tickAt(present, t+620) && !f.party.settle(end, b, false)
                    && f.party.guide().blockPosition().equals(a), "Recheck the exact destination at correction time");
            f.level.setBlock(end.above(), Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(f.party.tickAt(present, t+621) && f.party.settle(end, b, false)
                    && f.level.getBlockState(a.east(2)).is(Blocks.STONE), "After the warning only the exact seat matters");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void regroupClimbsRealTreadsAndDescendsWithoutMovingTheGuide(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var start = f.at.west(5).north(3);
            var cover = start.west();
            var end = start.east(8).above(2);
            long t = f.level.getGameTime();
            var viewers = List.of(f.player);
            h.assertTrue(f.party.settle(cover, start, false), "Both start below the rise");
            f.level.setBlock(start.east(), Blocks.STONE_SLAB.defaultBlockState(), 2);
            f.level.setBlock(start.east(2), Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), 2);
            for (int i = 3; i <= 8; ++i) {
                f.level.setBlock(start.east(i), Blocks.STONE.defaultBlockState(), 2);
                if (i >= 4) f.level.setBlock(start.east(i).above(), Blocks.STONE.defaultBlockState(), 2);
            }
            h.assertFalse(f.party.settle(cover, end, false), "An order is not arrival");
            h.assertTrue(f.party.tickAt(viewers, t + 139) && f.party.eris().blockPosition().equals(start),
                    "No early correction through the rise");
            h.assertTrue(f.party.tickAt(viewers, t + 140) && f.party.settle(cover, end, false)
                    && f.party.eris().position().equals(end.getBottomCenter()), "Slab, stair and one full ledge");
            h.assertFalse(f.party.settle(cover, start, false), "Order the return");
            h.assertTrue(f.party.tickAt(viewers, t + 280) && f.party.settle(cover, start, false)
                    && f.party.eris().position().equals(start.getBottomCenter())
                    && f.party.guide().position().equals(cover.getBottomCenter()), "Same real steps downhill");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void earlyRegroupRequiresSpaceToRiseAndCannotScaleAFullWall(GameTestHelper h)
            throws ReflectiveOperationException {
        check(h, f -> {
            var start = f.at.west(4).north(2);
            var guide = f.at.west(5).south(2);
            var end = start.east(6);
            var wall = start.east(2);
            long t = f.level.getGameTime();
            var viewers = List.of(f.player);
            h.assertTrue(f.party.settle(guide, start, false), "Initial pair");
            f.level.setBlock(wall, Blocks.STONE.defaultBlockState(), 2);
            f.level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), 2);
            h.assertFalse(f.party.settle(guide, end, false), "Blocked lane");
            h.assertTrue(f.party.tickAt(viewers, t + 140) && f.party.eris().blockPosition().equals(start),
                    "Two full blocks are not a step, even with room to go around");
            f.level.setBlock(wall.above(), Blocks.AIR.defaultBlockState(), 2);
            var lintel = wall.west().above(2);
            f.level.setBlock(lintel, Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(f.party.tickAt(viewers, t + 150) && f.party.eris().blockPosition().equals(start),
                    "Standing fits but the vertical part of the step clips the lintel");
            h.assertTrue(f.party.blockedByOccupant(t+150)==null, "A lintel is not an occupant");
            f.level.setBlock(lintel, Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(f.party.tickAt(viewers, t + 160) && f.party.settle(guide, end, false)
                    && f.level.getBlockState(wall).is(Blocks.STONE), "Retry over the remaining single hump");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void neitherEarlySweepCanPassThroughAPlayerBeforeTheirNoticeExpires(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var start = f.at.west(3);
            var end = f.at.east(3);
            var guide = f.at.south(3);
            var viewers = List.of(f.player);
            long t = f.level.getGameTime();
            h.assertTrue(f.party.settle(guide, start, false) && !f.party.settle(guide, end, false), "Player between feet");
            h.assertTrue(f.party.tickAt(viewers, t + 140) && f.party.eris().blockPosition().equals(start),
                    "The flat shortcut respects occupants");
            f.level.setBlock(start.east(), Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(f.party.tickAt(viewers, t + 150) && f.party.eris().blockPosition().equals(start)
                    && f.player.position().equals(f.at.getBottomCenter()), "The stepped sweep also respects occupants");
            var who = f.party.blockedByOccupant(t+180);
            h.assertTrue(who==f.party.eris(), "The player is the only obstruction above a walkable step");
            f.party.alertedAt(who,t+180);
            f.party.alertedAt(who,t+230);
            h.assertTrue(f.party.tickAt(viewers,t+379) && f.party.eris().blockPosition().equals(start),
                    "199 elapsed ticks still protect the occupant");
            h.assertTrue(f.party.tickAt(viewers,t+380) && f.party.settle(guide,end,false)
                    && f.player.position().equals(f.at.getBottomCenter()), "Correct only the companion at tick 200");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void obliqueStepsCannotRoundPastTheGuidesCover(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var start = f.at.west(4).south();
            var cover = f.at.west().south(3).above();
            var pass = f.at.east(5).north(4);
            long t = f.level.getGameTime();
            var viewers = List.of(f.player);
            h.assertTrue(f.party.settle(start, pass, false), "Approach from behind cover");
            for (var cell : BlockPos.betweenClosed(f.at.west(3).south(), f.at.west().south(4)))
                f.level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            // Penultimate foot (-1,-1) relative to cover projects +1 on the (6,-7) pass direction.
            h.assertFalse(f.party.settle(cover, pass, false), "Request the uphill stop");
            h.assertTrue(f.party.tickAt(viewers, t + 140) && f.party.guide().blockPosition().equals(start),
                    "A safe terminal foot does not authorize a step past the cover plane");
            var east = f.at.east(5).south(3);
            f.party.settle(cover, east, false);
            h.assertTrue(f.party.tickAt(viewers, t + 150) && f.party.guide().position().equals(cover.getBottomCenter()),
                    "The same rise is traversable with the steps wholly behind the plane");
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void villageHandoffKeepsTheOriginalTwoInstancesAndFeet(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var world = DemonWorlds.identity(f.level).orElseThrow();
            var guide = ModContent.RUIJERD.get().create(f.level);
            var girl = ModContent.ROA_ERIS.get().create(f.level);
            try {
                guide.setUUID(FirstFireParty.identity(world));
                girl.setUUID(CampCompanion.identity(world));
                girl.grow();
                girl.campPose(CampPose.STAND);
                FirstFireParty.face(guide, f.at.west(2), 0);
                FirstFireParty.face(girl, f.at.east(2), 0);
                var a = guide.position();
                var b = girl.position();
                h.assertTrue(f.level.addFreshEntity(guide) && f.level.addFreshEntity(girl), "Village pair in world");
                h.assertTrue(f.party.take(guide, girl) && f.party.guide()==guide && f.party.eris()==girl
                        && a.equals(guide.position()) && b.equals(girl.position()), "Walk on from the same two bodies");
                h.assertFalse(f.party.take(guide, girl), "Duplicate transfer");
                h.assertTrue(f.party.tick(List.of(f.player)) && f.party.owns(guide) && f.party.owns(girl),
                        "Replay disposed a current lease");
                // The next leg leads south. The two original flanks must not cross after taking ownership.
                f.party.follow(f.player, f.at.south(50));
                var guideTarget = followTarget(f.party, "man");
                var erisTarget = followTarget(f.party, "girl");
                h.assertTrue(guideTarget.getX() < f.at.getX() && erisTarget.getX() > f.at.getX(),
                        "The first road orders must preserve the west/east alignment of the village pair");
            } finally {
                guide.discard();
                girl.discard();
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void staleHandoffDoesNotDiscardAnActorWithTheSameId(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var world = DemonWorlds.identity(f.level).orElseThrow();
            var old = ModContent.RUIJERD.get().create(f.level);
            var replacement = ModContent.RUIJERD.get().create(f.level);
            var girl = ModContent.ROA_ERIS.get().create(f.level);
            try {
                old.setUUID(FirstFireParty.identity(world));
                replacement.setUUID(old.getUUID());
                girl.setUUID(CampCompanion.identity(world));
                girl.grow();
                girl.campPose(CampPose.STAND);
                FirstFireParty.face(replacement,f.at.west(2),0);
                FirstFireParty.face(girl,f.at.east(2),0);
                h.assertTrue(f.level.addFreshEntity(replacement) && f.level.addFreshEntity(girl), "Setup replacement");
                h.assertFalse(f.party.take(old,girl), "Adopted a replacement by UUID");
                h.assertTrue(girl.isRemoved() && replacement.isAlive() && f.party.guide()==null
                        && f.level.getEntity(old.getUUID())==replacement, "Failed transfer touched another actor");
            } finally {
                old.discard();
                replacement.discard();
                girl.discard();
            }
        });
    }

    @GameTest(template = "empty", batch = "journeyParty")
    public static void realDetourBeyondNineSecondsIsNotAStalledOrder(GameTestHelper h) throws ReflectiveOperationException {
        check(h, f -> {
            var t = f.level.getGameTime();
            var a = f.at.west(4).north(2);
            var b = f.at.east(5).south(2);
            var end = f.at.east(2).north(2);
            var viewers = List.of(f.player);
            h.assertTrue(f.party.settle(a,b,false), "Initial party");
            h.assertFalse(f.party.settle(end,b,false), "Order is not an arrival");
            // Prevent a straight regroup, but leave the destination and the next sideways step free.
            for (int y=0;y<3;y++) f.level.setBlock(a.east(2).above(y),Blocks.STONE.defaultBlockState(),2);
            var man = f.party.guide();
            h.assertTrue(f.party.tickAt(viewers,t+139), "Waiting on the road");
            man.move(net.minecraft.world.entity.MoverType.SELF, new net.minecraft.world.phys.Vec3(0,0,.5));
            h.assertTrue(man.position().distanceToSqr(a.getBottomCenter())>.20, "Actual sideways movement");
            man.setOnGround(true);
            h.assertTrue(f.party.tickAt(viewers,t+180) && !f.party.stalled(t+180) && !man.blockPosition().equals(end),
                    "An actor was still rounding an obstacle at nine seconds");
            f.level.setBlock(end.above(),Blocks.STONE.defaultBlockState(),2);
            h.assertTrue(f.party.stalled(t+181), "Blocked destination is actionable immediately");
            f.level.setBlock(end.above(),Blocks.AIR.defaultBlockState(),2);
            h.assertTrue(!f.party.stalled(t+359) && f.party.stalled(t+360), "Only a sustained stall should warn");
        });
    }

    record Stage(ServerLevel level, BlockPos at, ServerPlayer player, JourneyParty party, Runnable disconnect) {}

    /** Single synchronous callback. Only the director's elapsed time is advanced in the stall tests. */
    static void check(GameTestHelper h, Consumer<Stage> run) throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(7, 4, 7));
        var saved = new LinkedHashMap<BlockPos, BlockState>();
        try (var seats = new StoneTreantParty(h)) {
            for (var cell : BlockPos.betweenClosed(at.offset(-6, -1, -4), at.offset(6, 3, 4))) {
                saved.put(cell.immutable(), level.getBlockState(cell));
                level.setBlock(cell, (cell.getY() < at.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
            }
            var player = seats.add(at.getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                try (var party = new JourneyParty(level)) {
                    run.accept(new Stage(level, at, player, party, seats::close));
                }
            });
        } finally {
            saved.forEach((cell, state) -> level.setBlock(cell, state, 2));
        }
        h.succeed();
    }

    private static BlockPos followTarget(JourneyParty party, String field) {
        try {
            var f = JourneyParty.class.getDeclaredField(field);
            f.setAccessible(true);
            var walker = f.get(party);
            var t = walker.getClass().getDeclaredField("target");
            t.setAccessible(true);
            return (BlockPos) t.get(walker);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private JourneyPartyGameTests() {}
}
