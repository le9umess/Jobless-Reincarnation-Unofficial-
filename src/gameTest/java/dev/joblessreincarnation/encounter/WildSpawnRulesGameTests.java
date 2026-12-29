package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.WildSpawnRules.Species;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WildSpawnRulesGameTests {
    @GameTest(template="empty",batch="wildSafeguards")
    public static void horizontalGapsAndTemporaryLossesAreIndependent(GameTestHelper h) {
        var at = h.absolutePos(new BlockPos(2,2,3)).east(4096);
        for (var kind : Species.values()) {
            int gap = switch(kind) {case PACK -> 160; case ACID -> 128; default -> 64;};
            h.assertTrue(kind.spacing == gap && !WildSpawnRules.separated(at,at.offset(gap,100,0),gap)
                    && WildSpawnRules.separated(at,at.offset(gap,-100,1),gap), "Species spacing " + kind);
            h.assertFalse(WildSpawnRules.recovering(h.getLevel(),kind,at), "Another species exhausted this site");
            WildSpawnRules.lost(h.getLevel(),kind,at);
            h.assertTrue(WildSpawnRules.recovering(h.getLevel(),kind,at.west(gap))
                    && !WildSpawnRules.recovering(h.getLevel(),kind,at.west(gap+1)), "Recovery site wrong");
        }
        h.assertTrue(WildSpawnRules.waiting(12004,5) && !WildSpawnRules.waiting(12005,5)
                && !WildSpawnRules.waiting(4,5), "Ten minute boundary");
        for (var mob : java.util.List.of(ModContent.GREAT_TORTOISE.get().create(h.getLevel()),
                ModContent.STONE_TREANT.get().create(h.getLevel()),ModContent.ACID_WOLF.get().create(h.getLevel()))) {
            h.assertTrue(!mob.removeWhenFarAway(96*96) && mob.removeWhenFarAway(96*96+1), "Nearby despawn " + mob.getType());
            mob.discard();
        }
        h.succeed();
    }

    private static final TicketType<UUID> SIGHT_PAD =
            TicketType.create("jr_test_wild_visibility", UUID::compareTo, 120);

    @GameTest(template="empty", batch="wildVisibility")
    public static void watchedSpawnChecksEyesObstructionsAndOtherObservers(GameTestHelper h) {
        var level = h.getLevel();
        // The two natural-wolf death tests share this level. Their individual +2/+5 timers
        // start when their own chunks are ready, so either 128-block recovery zone can exist
        // by the time this test starts. Use a separate test-only chunk, not a longer delay.
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(3,2,3)).north(512));
        var at = chunk.getBlockAt(7,level.getMaxBuildHeight()-25,7);
        var source = level.getChunkSource();
        var ticket = UUID.randomUUID();
        source.getChunk(chunk.x,chunk.z,ChunkStatus.FULL,true);
        source.addRegionTicket(SIGHT_PAD,chunk,2,ticket,false);
        boolean[] started = {false};
        h.onEachTick(() -> {
            if (started[0]) return;
            boolean ready = level.isPositionEntityTicking(at) && level.areEntitiesLoaded(chunk.toLong())
                    && NpcLoadedChunks.ready(level,new AABB(at.north(6).getBottomCenter(),at.south(5).above(2).getBottomCenter()));
            if (!ready && h.getTick() < 95) return;
            started[0] = true;
            try {
                h.assertTrue(ready,"Visibility test pad did not become active");
                h.assertFalse(WildSpawnRules.recovering(level,Species.ACID,at),"Unrelated wolf death at sight pad");
                checkSightLines(h,at);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            } finally {
                source.removeRegionTicket(SIGHT_PAD,chunk,2,ticket,false);
            }
        });
    }

    private static void checkSightLines(GameTestHelper h,BlockPos at) throws ReflectiveOperationException {
        var level = h.getLevel();
        var mid = at.north(3);
        h.assertTrue(level.getBlockState(mid).isAir() && level.getBlockState(mid.above()).isAir()
                && level.getBlockState(mid.above(2)).isAir(),"Need empty sight corridor");
        try (var party = new StoneTreantParty(h)) {
            var p = party.add(at.north(6).getBottomCenter());
            p.setYRot(0);
            p.setXRot(0);
            h.assertFalse(WildSpawnRules.hidden(level,Species.ACID,at),"In plain sight");
            for (int dy=0;dy<=2;dy++) level.setBlock(mid.above(dy),Blocks.STONE.defaultBlockState(),2);
            for (int dy=0;dy<=2;dy++) h.assertTrue(level.getBlockState(mid.above(dy)).is(Blocks.STONE),
                    "Sight wall was not fully installed");
            h.assertTrue(WildSpawnRules.hidden(level,Species.ACID,at),"Solid wall hides both torso and crown");
            var other = party.add(at.south(5).getBottomCenter());
            other.setYRot(180);
            other.setXRot(0);
            h.assertFalse(WildSpawnRules.hidden(level,Species.ACID,at),"Second sight line matters");
            other.setYRot(0);
            h.assertTrue(WildSpawnRules.hidden(level,Species.ACID,at),"Both observers look away or are blocked");
        } finally {
            for (int dy=0;dy<=2;dy++) level.setBlock(mid.above(dy),Blocks.AIR.defaultBlockState(),2);
        }
        h.succeed();
    }
}
