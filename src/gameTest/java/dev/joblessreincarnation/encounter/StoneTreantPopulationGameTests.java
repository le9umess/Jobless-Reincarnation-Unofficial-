package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the live entity index in one callback, independently of natural spawn admission. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantPopulationGameTests {
    private static final String BATCH = "stoneTreantPopulation04";

    private static final class Population {
        final GameTestHelper h;
        final ServerLevel level;
        final Vec3 origin;
        final List<Mob> owned = new ArrayList<>();

        Population(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            h.assertTrue(level.getServer() instanceof GameTestServer && level.getServer().isSameThread(),
                    "Requires the isolated GameTest server thread");
            // Use one already-loaded test chunk, vertically separate from the surrounding test floors.
            // Offset the query point, not the live entities, when probing the radius.
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
            origin = new Vec3(chunk.getMinBlockX() + 4.5, level.getMaxBuildHeight() - 12, chunk.getMinBlockZ() + 4.5);
            h.assertTrue(level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                    && level.isPositionEntityTicking(BlockPos.containing(origin)), "Test chunk is not active");
        }

        <T extends Mob> T add(EntityType<T> type, int dx, int dz) {
            var mob = type.create(level);
            if (mob == null) throw new AssertionError("Missing test mob " + type);
            owned.add(mob);
            mob.setNoGravity(true);
            mob.setNoAi(true);
            mob.setSilent(true);
            mob.moveTo(origin.add(dx, 0, dz));
            h.assertTrue(level.addFreshEntity(mob) && level.getEntity(mob.getUUID()) == mob && mob.isAlive(),
                    "Fixture was not indexed: " + type);
            return mob;
        }

        void zeroHealth(Mob mob) {
            // No damage source, kill, loot, or wait for a death tick. The body must still be queryable.
            mob.setHealth(0);
            h.assertTrue(!mob.isAlive() && !mob.isRemoved() && level.getEntity(mob.getUUID()) == mob
                    && level.getEntitiesOfClass(Mob.class, mob.getBoundingBox(), other -> other == mob).contains(mob),
                    "Death check requires an indexed zero-health body");
        }
    }

    private static void exercise(GameTestHelper h, Consumer<Population> assertions) {
        var f = new Population(h);
        long start = f.level.getGameTime();
        try {
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, null), "Population gate already closed");
            assertions.accept(f);
            h.assertTrue(f.level.getGameTime() == start, "A population case must not span ticks");
        } finally {
            for (Mob mob : f.owned) if (!mob.isRemoved()) mob.discard();
        }
        for (Mob mob : f.owned) h.assertTrue(f.level.getEntity(mob.getUUID()) != mob, "Test mob left behind");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantPopulationUsesInclusiveSphericalRadius(GameTestHelper h) {
        exercise(h, f -> {
            var tree = f.add(ModContent.STONE_TREANT.get(), 0, 0);
            var at = tree.position();
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, at, null), "Same-tick duplicate admitted");
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, at.add(63.75, 0, 0), null), "Inside radius");
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, at.add(64, 0, 0), null), "Exactly 64 must count");
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, at.add(0, 0, -64), null), "Negative Z boundary");
            // The query is below the tree: its foot plane touches the old broad-phase box's top.
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, at.add(0, -64, 0), null),
                    "A treant exactly 64 above the candidate must count");
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, at.add(0, -64.000005, 0), null),
                    "Broad-phase padding must not widen the actual radius");
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, at.add(64.25, 0, 0), null), "Outside by a quarter block");
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, at.add(46, 0, 46), null), "Box corner is outside sphere");
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, at.add(60, -24, 0), null), "Vertical separation matters");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantPopulationExcludesOnlySelfAndDeadPeers(GameTestHelper h) {
        exercise(h, f -> {
            var self = f.add(ModContent.STONE_TREANT.get(), 0, 0);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "Self cannot reject its own unfold");
            var peer = f.add(ModContent.STONE_TREANT.get(), 3, 0);
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "Self exemption leaked to a peer");
            f.zeroHealth(peer);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "Dead peer still counted");
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, f.origin, null), "Live origin lost after peer death");
            f.zeroHealth(self);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, null), "Dead treants still reserve the radius");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantPopulationSevenEnemiesAllowEightDeny(GameTestHelper h) {
        exercise(h, f -> {
            var self = f.add(ModContent.STONE_TREANT.get(), 0, 0);
            for (int i = 0; i < 7; i++) f.add(EntityType.HUSK, 2 + i % 4 * 2, i / 4 * 2);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "Seven other monsters should allow");
            f.add(EntityType.PIG, 0, 3);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "A pig became the eighth enemy");
            var eighth = f.add(EntityType.HUSK, 8, 2);
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, f.origin, self), "Eighth enemy must block unfolding");
            f.zeroHealth(self);
            h.assertFalse(StoneTreantSpawns.roomForOne(f.level, f.origin, null), "Eight must also block a new spawn");
            f.zeroHealth(eighth);
            h.assertTrue(StoneTreantSpawns.roomForOne(f.level, f.origin, null), "Seven living plus one dead must allow");
        });
    }
}
