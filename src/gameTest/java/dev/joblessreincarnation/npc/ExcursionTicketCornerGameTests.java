package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionTicketCornerGameTests {
    private static final TicketType<UUID> PREPARE = TicketType.create("jr_test_full_corner", UUID::compareTo);

    @GameTest(template = "empty", batch = "excursionTicketCorner", timeoutTicks = 25000)
    public static void onlyReturnTicketsCanWalkTheSideChunkBetweenTwoDiagonalFootprints(GameTestHelper h) {
        new Corner(h).start();
    }

    private static final class Corner {
        final GameTestHelper h;
        final ServerLevel level;
        final ChunkPos origin = new ChunkPos(65_533 + Math.floorMod(UUID.randomUUID().hashCode(),20_000),
                -68_871 - Math.floorMod(UUID.randomUUID().hashCode(),20_000));
        final BlockPos start, side, end;
        final UUID preparation = UUID.randomUUID();
        final ExcursionReturnTickets tickets = new ExcursionReturnTickets(UUID.randomUUID());
        final Map<BlockPos,BlockState> floors = new HashMap<>();
        final ExcursionWalker walker = new ExcursionWalker();
        FakePlayer villageObserver;
        RoxyTutorEntity teacher;
        int phase = -1;
        long stageStarted;
        long coreReady = -1;

        Corner(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            start = new BlockPos(origin.getMinBlockX()+13,96,origin.getMinBlockZ()+14);
            side = start.offset(0,0,5);
            end = start.offset(6,0,5);
        }

        void start() {
            try {
                villageObserver = new FakePlayer(level,new GameProfile(UUID.randomUUID(),"JRCornerViewer"));
                villageObserver.moveTo(h.absoluteVec(new Vec3(2,2,2)));
                level.addNewPlayer(villageObserver);
                // Distance zero prepares FULL, never entity-ticking. Start with just the old 5x5
                // proof to check that acquiring the stronger ticket would not generate its outer rim.
                for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++)
                    level.getChunkSource().addRegionTicket(PREPARE,new ChunkPos(origin.x+x,origin.z+z),0,preparation);
                h.runAfterDelay(1,this::tick);
            } catch (RuntimeException | Error e) { close(); throw e; }
        }

        void tick() {
            try {
                if (phase == -1) {
                    if (hasFull(-2,2)) {
                        if (coreReady<0) coreReady=h.getTick();
                        tickets.refresh(level,GlobalPos.of(level.dimension(),start),null,List.of());
                        h.assertTrue(tickets.count()==0 && !level.getChunkSource().hasChunk(origin.x-3,origin.z-3),
                                "The formerly sufficient 5x5 cannot acquire a lease or promote its ungenerated 7x7 corner");
                        if (h.getTick()-coreReady>=60) {
                            for (int x=-3;x<=4;x++) for (int z=-3;z<=4;z++) {
                                if(Math.abs(x)<=2 && Math.abs(z)<=2)continue;
                                level.getChunkSource().addRegionTicket(PREPARE,new ChunkPos(origin.x+x,origin.z+z),0,preparation);
                            }
                            phase=0;
                        }
                    } else h.assertTrue(h.getTick()<18_000,"The initial 5x5 FULL-only preparation finished");
                } else if (phase == 0) {
                    if (hasFull(-3,4) && level.areEntitiesLoaded(new ChunkPos(start).toLong())
                            && level.areEntitiesLoaded(new ChunkPos(side).toLong()) && level.areEntitiesLoaded(new ChunkPos(end).toLong())) {
                        h.assertFalse(level.isPositionEntityTicking(start) || level.isPositionEntityTicking(side)
                                || level.isPositionEntityTicking(end),"FULL-only preparation supplies no simulation to the route");
                        h.assertTrue(villageObserver.distanceToSqr(Vec3.atBottomCenterOf(start)) > 1024*1024,
                                "The remaining village observer supplies no ticket to the route");
                        for (int x=-2;x<=8;x++) for (int z=-2;z<=7;z++) {
                            BlockPos ground=start.offset(x,-1,z);
                            LevelChunk chunk=level.getChunkSource().getChunkNow(ground.getX()>>4,ground.getZ()>>4);
                            floors.put(ground,chunk.getBlockState(ground));
                            chunk.setBlockState(ground,Blocks.GRASS_BLOCK.defaultBlockState(),false);
                        }
                        teacher=ModContent.ROXY_TUTOR.get().create(level);
                        teacher.moveTo(Vec3.atBottomCenterOf(start)); teacher.setOnGround(true);
                        h.assertTrue(level.addFreshEntity(teacher),"A real tutor is admitted to the tracked remote FULL chunk");
                        teacher.claimExcursionMovement();
                        phase=1; stageStarted=h.getTick();
                    } else h.assertTrue(h.getTick()<20_000,"Remote FULL-only preparation finished before the deadline");
                } else if (phase<4) {
                    // Only the two physical diagonal footprints receive module tickets: the side is never requested.
                    tickets.refresh(level,GlobalPos.of(level.dimension(),start),null,List.of(GlobalPos.of(level.dimension(),end)));
                    if (phase==1 && ticking()) { phase=2; stageStarted=h.getTick(); }
                    if (phase==2 || phase==3) {
                        var motion=walker.move(teacher,phase==2 ? side : end,null);
                        h.assertTrue(motion!=ExcursionTravel.Motion.BLOCKED,"Vanilla navigation can traverse the ticket-proven route");
                        if (motion==ExcursionTravel.Motion.ARRIVED) {
                            if (phase==2) h.assertValueEqual(new ChunkPos(teacher.blockPosition()),new ChunkPos(side),
                                    "The original tutor actually crossed the side chunk");
                            else h.assertTrue(new ChunkPos(teacher.blockPosition()).equals(new ChunkPos(end)) && tickets.count()==2,
                                    "The real walk reaches the diagonal destination using exactly the two endpoint centres");
                            walker.reset(); phase++; stageStarted=h.getTick();
                            if (phase==4) tickets.close(level);
                        }
                    }
                    h.assertTrue(h.getTick()-stageStarted<1200,
                            "The side chunk must run entity ticks from the diagonal centres alone: phase="+phase
                                    +", ticking="+level.isPositionEntityTicking(start)+"/"+level.isPositionEntityTicking(side)+"/"+level.isPositionEntityTicking(end));
                } else if (!level.isPositionEntityTicking(side)) {
                    h.assertTrue(tickets.count()==0 && level.getEntity(teacher.getUUID())==teacher,
                            "With the module's tickets removed the side returns to tracked-only, retaining the same entity");
                    close(); h.succeed(); return;
                } else h.assertTrue(h.getTick()-stageStarted<400,"The side chunk must eventually lose the module's simulation");
                h.runAfterDelay(1,this::tick);
            } catch (RuntimeException | Error e) { close(); throw e; }
        }

        boolean ticking() {
            return level.isPositionEntityTicking(start)&&level.isPositionEntityTicking(side)&&level.isPositionEntityTicking(end);
        }

        boolean hasFull(int min,int max) {
            for (int x=min;x<=max;x++) for (int z=min;z<=max;z++) {
                long pos=ChunkPos.asLong(origin.x+x,origin.z+z);
                var holder=level.getChunkSource().chunkMap.getVisibleChunkIfPresent(pos);
                if(holder==null || !(holder.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk))return false;
            }
            return true;
        }

        void close() {
            if(teacher!=null)teacher.discard();
            if(villageObserver!=null)villageObserver.discard();
            tickets.close(level);
            floors.forEach((pos,state)->{
                LevelChunk c=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                if(c!=null)c.setBlockState(pos,state,false);
            });
            for(int x=-3;x<=4;x++)for(int z=-3;z<=4;z++)
                level.getChunkSource().removeRegionTicket(PREPARE,new ChunkPos(origin.x+x,origin.z+z),0,preparation);
        }
    }
}
