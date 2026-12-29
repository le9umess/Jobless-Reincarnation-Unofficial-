package dev.joblessreincarnation.worldgen.demon.boundary;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.CraterReserve;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.event.level.BlockEvent;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CraterRulesGameTests {
    private CraterRulesGameTests() {}
    private static final DemonAtlas STORY = new DemonAtlas(945601272413284209L);

    // Work on the actual unrounded western edge. There is no player, ticket or block lookup there.
    private static BlockPos outer() {
        var disk = CraterReserve.of(STORY);
        return new BlockPos((int)Math.floor(disk.x()-CraterReserve.RADIUS),95,(int)Math.round(disk.z()));
    }

    @GameTest(template="empty", batch="craterRules03")
    public static void craterRejectsMiningOnlyForAnAdmittedWorld(GameTestHelper h) throws ReflectiveOperationException {
        var level=h.getLevel();
        var outside=outer();
        var inside=outside.east();
        try (var group = new StoneTreantParty(h)) {
            var player=group.add(h.absolutePos(new BlockPos(1,1,1)).getBottomCenter());
            for (var phase:DemonWorlds.Phase.values()) {
                DemonMusicAdmission.check(level,phase,STORY,true,()->{
                    var attempt=new BlockEvent.BreakEvent(level,inside,Blocks.STONE.defaultBlockState(),player);
                    CraterRules.breaking(attempt);
                    h.assertTrue(attempt.isCanceled()==(phase==DemonWorlds.Phase.OPEN),"Admission "+phase);
                    h.assertFalse(CraterRules.denied(player,outside),"Exterior position refused");
                });
            }
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,STORY,false,()->
                    h.assertFalse(CraterRules.denied(player,inside),"Invalid atlas admitted"));
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="craterRules03")
    public static void craterAllSnapshotsDecideOneTransaction(GameTestHelper h) throws ReflectiveOperationException {
        var level=h.getLevel();
        var first=h.absolutePos(new BlockPos(1,1,1));
        var here=BlockSnapshot.create(level.dimension(),level,first);
        var next=BlockSnapshot.create(level.dimension(),level,first.east());
        var state=Blocks.STONE.defaultBlockState();
        var single=new BlockEvent.EntityPlaceEvent(here,state,null);
        var pair=new BlockEvent.EntityMultiPlaceEvent(List.of(here,next),state,null);
        try (var group = new StoneTreantParty(h)) {
            var player=group.add(first.getBottomCenter());
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,STORY,true,()->{
                var outside=outer();
                // Translate two already-loaded fixture cells onto the exact atlas edge. No distant block reads.
                var inward=outside.subtract(first);
                var outward=outside.east().subtract(first);
                h.assertFalse(CraterRules.anyCell(single,p->CraterRules.denied(player,p.offset(inward))),
                        "A valid exterior single was stopped");
                h.assertTrue(CraterRules.anyCell(pair,p->CraterRules.denied(player,p.offset(inward))),
                        "The second cell inside the rim must veto the whole bed");
                h.assertTrue(CraterRules.anyCell(pair,p->CraterRules.denied(player,p.offset(outward))),
                        "The first protected cell was skipped");
                h.assertFalse(CraterRules.anyCell(pair,p->CraterRules.denied(player,p.offset(inward).west())),
                        "An entirely exterior pair was refused");
                h.assertTrue(CraterRules.denied(player,outside.east().above(130))
                        && !CraterRules.denied(player,outside.below(100)),"A vertical door changed the column decision");
            });
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="craterRules03")
    public static void craterBucketTargetIsTheResolvedCellNotTheClick(GameTestHelper h) throws ReflectiveOperationException {
        var level=h.getLevel();
        try (var group = new StoneTreantParty(h)) {
            var actor = group.add(h.absolutePos(new BlockPos(1,1,1)).getBottomCenter());
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,STORY,true,()->{
                var outer=outer();
                var waterlogged=outer.east();
                h.assertTrue(!CraterRules.denied(actor,outer) && CraterRules.denied(actor,outer.relative(Direction.EAST)),
                        "Outside support could pour inside");
                h.assertTrue(CraterRules.denied(actor,waterlogged)
                        && !CraterRules.denied(actor,waterlogged.relative(Direction.WEST)),
                        "Containing cell and recursive outward destination confused");
                h.assertTrue(CraterRules.denied(actor,waterlogged.below()) && CraterRules.denied(actor,waterlogged.above()),
                        "Filling at another elevation bypassed the rim");
            });
        }
        h.succeed();
    }

    /** Native item paths, not just a second geometric comparison. Above build height vanilla
     * reads VOID_AIR and refuses setBlock before getChunkAt, even on a missing-hook regression.
     * The denial notice distinguishes our veto from that vanilla failure. No terrain writes. */
    @GameTest(template="empty", batch="craterRules03")
    public static void craterBucketMixinsReachTheActualLiquidAndSnowFrames(GameTestHelper h)
            throws ReflectiveOperationException {
        var level=h.getLevel();
        var outside=outer().atY(level.getMaxBuildHeight()+16);
        var inside=outside.east();
        var solid=h.absolutePos(BlockPos.ZERO); // The GameTest structure block is already loaded and cannot hold water.
        h.assertTrue(level.getBlockState(solid).is(Blocks.STRUCTURE_BLOCK),"No solid recursion fixture");
        try (var group=new StoneTreantParty(h)) {
            var pour=group.add(h.absolutePos(new BlockPos(1,1,1)).getBottomCenter());
            var snow=group.add(h.absolutePos(new BlockPos(2,1,1)).getBottomCenter());
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,STORY,true,()->{
                int now=level.getServer().getTickCount();
                var hit=new BlockHitResult(Vec3.atCenterOf(outside),Direction.EAST,outside,false);
                var bucket=(BucketItem) Items.WATER_BUCKET;
                // The first candidate is solid; the actual recursive call has a null hit.
                boolean success=bucket.emptyContents(pour,level,solid,hit,new ItemStack(Items.WATER_BUCKET));
                h.assertFalse(success || CraterRules.notice(pour,now),"Water guard missed recursive actual cell");
                var snowHit=new BlockHitResult(Vec3.atCenterOf(inside),Direction.EAST,inside,false);
                var stack=new ItemStack(Items.POWDER_SNOW_BUCKET);
                var context=new BlockPlaceContext(snow,InteractionHand.MAIN_HAND,stack,snowHit);
                var result=((BlockItem) Items.POWDER_SNOW_BUCKET).place(context);
                h.assertTrue(!result.consumesAction() && stack.getCount()==1 && !CraterRules.notice(snow,now),
                        "Solid bucket reached vanilla placement before being refused");
            });
        }
        h.succeed();
    }

    @GameTest(template="empty", batch="craterRules03")
    public static void craterCreativeHintIsPrivateAndMiningDoesNotSpendIt(GameTestHelper h)
            throws ReflectiveOperationException {
        var level=h.getLevel();
        try (var group = new StoneTreantParty(h)) {
            var a=group.add(h.absolutePos(new BlockPos(1,1,1)).getBottomCenter());
            var b=group.add(h.absolutePos(new BlockPos(2,1,1)).getBottomCenter());
            h.assertTrue(a.setGameMode(GameType.CREATIVE) && a.isCreative(),"Test must really change game type");
            DemonMusicAdmission.check(level,DemonWorlds.Phase.OPEN,STORY,true,()->{
                var outside=outer();
                var inside=outside.east();
                var mine=new BlockEvent.BreakEvent(level,inside,Blocks.STONE.defaultBlockState(),a);
                CraterRules.breaking(mine);
                CraterRules.placed(a,outside);
                h.assertTrue(!mine.isCanceled() && !CraterRules.denied(a,inside)
                        && !seen(a) && !seen(b),"Creative break or exterior placement used the first-build notice");
                CraterRules.placed(a,inside);
                var saved=a.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
                var id=DemonWorlds.identity(level).orElseThrow();
                h.assertTrue(seen(a) && id.equals(saved.getUUID(CraterRules.SEEN)) && !seen(b),
                        "Creative hint escaped its owner or world");
                CraterRules.placed(a,inside.above());
                h.assertTrue(CraterRules.denied(b,inside) && !seen(b),"Creative permission escaped to another player");
            });
        }
        h.succeed();
    }

    private static boolean seen(ServerPlayer actor) {
        return actor.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).hasUUID(CraterRules.SEEN);
    }

    @GameTest(template="empty", batch="craterRules03")
    public static void craterRepeatedEditsStayBlockedAndTheNoticeDoesNotSpam(GameTestHelper h)
            throws ReflectiveOperationException {
        try (var group = new StoneTreantParty(h)) {
            var a=group.add(h.absolutePos(new BlockPos(1,1,1)).getBottomCenter());
            var b=group.add(h.absolutePos(new BlockPos(2,1,1)).getBottomCenter());
            int now = Integer.MAX_VALUE-2;
            h.assertTrue(CraterRules.notice(a,now) && CraterRules.notice(b,now),"Shared cooldown");
            h.assertFalse(CraterRules.notice(a,now) || CraterRules.notice(a,now+59),"Repeated reminder within 60 ticks");
            h.assertTrue(CraterRules.notice(a,now+60) && !CraterRules.notice(a,now+61),"Cooldown drift or overflow");
        }
        h.succeed();
    }
}
