package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The regular travel arena is held by GameTest. This separate remote chunk has no such ticket. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExcursionTicketRestoreGameTests {
    private static final TicketType<UUID> SETUP = TicketType.create("jr_excursion_test_setup", UUID::compareTo);

    @GameTest(template="empty",batch="excursionDiskReturnTicket",timeoutTicks=20000)
    public static void villageObserverWakesAnUnloadedGeneratedActorThroughDiskProof(GameTestHelper h) {
        ServerLevel world = h.getLevel();
        var village = h.absolutePos(new BlockPos(5,1,5));
        var origin = new ChunkPos(village);
        var remote = new ChunkPos(origin.x+310,origin.z+129);
        var feet = new BlockPos(remote.getMiddleBlockX(),village.getY(),remote.getMiddleBlockZ());
        UUID setup = UUID.randomUUID(), id = UUID.randomUUID();
        var leases = new ExcursionReturnTickets(UUID.randomUUID());
        var observer = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"G01OnlyInVillage"));
        observer.moveTo(Vec3.atBottomCenterOf(village));
        world.addNewPlayer(observer);
        var trial = new Object() {
            int phase, seenTick;
            boolean setupTicket, closed;
            void cleanup() {
                if (closed) return;
                closed=true;
                if (world.getEntity(id) instanceof CaravaggioEntity horse) horse.discard();
                if (setupTicket) world.getChunkSource().removeRegionTicket(SETUP,remote,3,setup,false);
                leases.close(world);
                observer.discard();
            }
            void tick() {
                if (closed) return;
                try {
                    switch (phase) {
                        case 0 -> {
                            // First cache a negative disk proof. A later natural generation and
                            // unload must be discoverable without clearing this service's cache.
                            if (h.getTick()<40) {
                                leases.refresh(world,GlobalPos.of(world.dimension(),feet),null,List.of());
                                h.assertValueEqual(leases.count(),0,"Unexplored source has no production lease");
                                return;
                            }
                            world.getChunkSource().addRegionTicket(SETUP,remote,3,setup,false);
                            setupTicket=true; phase=1;
                        }
                        case 1 -> {
                            if (!world.isPositionEntityTicking(feet) || !world.areEntitiesLoaded(remote.toLong())) return;
                            for (int dx=-3;dx<=3;dx++) for (int dz=-3;dz<=3;dz++)
                                if (world.getChunkSource().getChunkNow(remote.x+dx,remote.z+dz)==null) return;
                            world.setBlock(feet.below(),Blocks.GRASS_BLOCK.defaultBlockState(),2);
                            world.setBlock(feet,Blocks.AIR.defaultBlockState(),2);
                            world.setBlock(feet.above(),Blocks.AIR.defaultBlockState(),2);
                            var horse=ModContent.CARAVAGGIO.get().create(world);
                            horse.setUUID(id);
                            horse.moveTo(Vec3.atBottomCenterOf(feet));
                            horse.pasture(feet);
                            h.assertTrue(world.addFreshEntity(horse),"Canonical witness horse added to a real remote section");
                            phase=2;
                        }
                        case 2 -> {
                            if (!(world.getEntity(id) instanceof CaravaggioEntity horse) || horse.tickCount<3 || !horse.onGround()) return;
                            h.assertTrue(leases.count()==0 && world.players().stream().allMatch(p->p.position().distanceToSqr(horse.position())>1024*1024),
                                    "All observers are far outside the source's simulation distance");
                            world.getChunkSource().removeRegionTicket(SETUP,remote,3,setup,false);
                            setupTicket=false; phase=3;
                        }
                        case 3 -> {
                            if (world.getEntity(id)!=null || world.getChunkSource().getChunkNow(remote.x,remote.z)!=null
                                    || world.areEntitiesLoaded(remote.toLong())) return;
                            for (int dx=-3;dx<=3;dx++) for (int dz=-3;dz<=3;dz++)
                                if (world.getChunkSource().getChunkNow(remote.x+dx,remote.z+dz)!=null) return;
                            h.assertTrue(!world.isPositionEntityTicking(feet),"Actual source entity and its FULL chunk have unloaded");
                            phase=4;
                        }
                        case 4,5 -> {
                            if (h.getTick()%5==0) leases.refresh(world,GlobalPos.of(world.dimension(),feet),null,List.of());
                            if (!(world.getEntity(id) instanceof CaravaggioEntity horse) || !world.isPositionEntityTicking(feet)) return;
                            if (phase==4) { seenTick=horse.tickCount; phase=5; return; }
                            if (horse.tickCount-seenTick<5) return;
                            h.assertTrue(leases.count()==1 && horse.getUUID().equals(id) && !setupTicket,
                                    "Only the real bounded lease restored this previously unloaded, actually ticking UUID");
                            cleanup();
                            h.assertValueEqual(leases.count(),0,"All restore tickets are withdrawn");
                            h.succeed();
                        }
                    }
                } catch(RuntimeException|Error failed){ cleanup(); throw failed; }
            }
        };
        h.onEachTick(trial::tick);
        h.runAfterDelay(19950,()->{if(!trial.closed){int phase=trial.phase;trial.cleanup();h.assertTrue(false,"Remote disk restore timed out in phase "+phase);}});
    }
    private ExcursionTicketRestoreGameTests() {}
}
