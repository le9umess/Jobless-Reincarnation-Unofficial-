package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the transaction on an isolated flat pad, downstream of the real-world habitat checks.
 * No saved groups, player registrations, natural spawn settings or global rules are modified. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteFormationGameTests {
    private static final String BATCH = "coyoteTransaction02";
    private enum Refusal { NONE, POSITION, FINALIZE, SPAWN_CANCELLED, JOIN, FINAL_GATE, REGISTER }

    @GameTest(template = "empty", batch = BATCH)
    public static void fourSeatsReserveOnlyTheThreeUncountedFollowers(GameTestHelper h) {
        h.assertTrue(CoyoteSpawns.capacity(289, 66, 0, false)
                && !CoyoteSpawns.capacity(289, 67, 0, false), "Initial placement needs four free places");
        h.assertTrue(CoyoteSpawns.capacity(289, 67, 0, true)
                && !CoyoteSpawns.capacity(289, 68, 0, true), "Native callback already counted the seed");
        h.assertTrue(CoyoteSpawns.capacity(289, 64, 3, true)
                && !CoyoteSpawns.capacity(289, 65, 3, true), "Two forms against one vanilla snapshot");
        h.assertFalse(CoyoteSpawns.capacity(0, 0, 0, true)
                || CoyoteSpawns.capacity(16, 0, 0, false), "No extrapolated capacity in a cold or small world");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void widerFoundingLeaderCannotClipTheNextColumn(GameTestHelper h) {
        var world = h.getLevel();
        var feet = h.absolutePos(new BlockPos(7, 2, 7));
        var obstacle = feet.east();
        h.assertTrue(world.getBlockState(obstacle).isAir()
                && CoyoteSpawns.bodyClear(world, feet, null, true), "Clear before filling an adjacent cell");
        world.setBlock(obstacle, Blocks.STONE.defaultBlockState(), 2);
        try {
            h.assertTrue(CoyoteSpawns.bodyClear(world, feet, null, false)
                    && !CoyoteSpawns.bodyClear(world, feet, null, true), "0.98 fits, 1.078 does not");
        } finally { world.setBlock(obstacle, Blocks.AIR.defaultBlockState(), 2); }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void positionFinalizeAndJoinVetoRetractEveryPriorCompanion(GameTestHelper h) {
        for (var failure : List.of(Refusal.POSITION, Refusal.FINALIZE, Refusal.SPAWN_CANCELLED, Refusal.JOIN))
            trial(h, failure);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void rosterPublishesLastAndNestedJoinsCannotSplitThePack(GameTestHelper h) {
        for (var failure : List.of(Refusal.FINAL_GATE, Refusal.REGISTER, Refusal.NONE))
            trial(h, failure);
        h.succeed();
    }

    private static void trial(GameTestHelper h, Refusal failure) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Run only in the GameTest server");
        var home = h.absolutePos(new BlockPos(7, 2, 7));
        int x = (home.getX() & 15) < 8 ? 3 : -3, z = (home.getZ() & 15) < 8 ? 3 : -3;
        var pads = List.of(home, home.offset(x, 0, 0), home.offset(0, 0, z), home.offset(x, 0, z));
        for (var pad : pads) world.setBlock(pad.below(), Blocks.STONE.defaultBlockState(), 2);
        var area = new AABB(home).inflate(4);
        h.assertTrue(world.getEntitiesOfClass(PaxCoyoteEntity.class, area).isEmpty() && noLoot(world, area),
                "The isolated trial starts without wolves or drops");
        var id = UUID.randomUUID();
        var groups = new CoyoteGroups();
        if (failure == Refusal.REGISTER) {
            var old = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            h.assertTrue(groups.register(id, home.east(128), old), "Existing pack exactly at the live boundary");
        }
        var before = groups.save(new net.minecraft.nbt.CompoundTag(), world.registryAccess());
        var seed = ModContent.PAX_COYOTE.get().create(world);
        seed.moveTo(home.getBottomCenter(), 0, 0);
        var attempted = new ArrayList<PaxCoyoteEntity>();
        int[] counts = new int[4];
        Consumer<MobSpawnEvent.PositionCheck> position = e -> {
            if (e.getLevel() != world || !(e.getEntity() instanceof PaxCoyoteEntity wolf)
                    || wolf == seed || !pads.contains(wolf.blockPosition())) return;
            attempted.add(wolf);
            h.assertTrue(wolf.companion && e.getSpawnType() == MobSpawnType.NATURAL, "Before the position event");
            if (++counts[0] == 3 && failure == Refusal.POSITION)
                e.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);
        };
        Consumer<FinalizeSpawnEvent> finalize = e -> {
            if (!attempted.contains(e.getEntity())) return;
            h.assertTrue(e.getSpawnType() == MobSpawnType.NATURAL, "Native follower finalization");
            if (++counts[1] == 3) {
                if (failure == Refusal.FINALIZE) e.setCanceled(true);
                if (failure == Refusal.SPAWN_CANCELLED) e.setSpawnCancelled(true);
            }
        };
        Consumer<EntityJoinLevelEvent> join = e -> {
            if (!attempted.contains(e.getEntity())) return;
            h.assertTrue(groups.find(id, seed.getUUID()) == null, "No publication during any join");
            h.assertFalse(CoyoteSpawns.transact(world, seed, pads, groups, id, ignored -> true),
                    "No recursive pack inside a join callback");
            if (++counts[2] == 3 && failure == Refusal.JOIN) e.setCanceled(true);
        };

        try {
            EventHooks.finalizeMobSpawn(seed, world, world.getCurrentDifficultyAt(home), MobSpawnType.NATURAL, null);
            h.assertTrue(seed.natural && !seed.companion && Math.abs(seed.getScale() - 1.10F) < .0001F
                    && world.addFreshEntity(seed), "Genuine finalized seed already has the founder scale");
            NeoForge.EVENT_BUS.addListener(MobSpawnEvent.PositionCheck.class, position);
            NeoForge.EVENT_BUS.addListener(FinalizeSpawnEvent.class, finalize);
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
            boolean ok = CoyoteSpawns.transact(world, seed, pads, groups, id, members -> {
                counts[3]++;
                h.assertTrue(members.size() == 4 && groups.find(id, seed.getUUID()) == null, "Final gate precedes registration");
                return failure != Refusal.FINAL_GATE;
            });
            h.assertTrue(counts[0] == 3 && counts[1] == (failure == Refusal.POSITION ? 2 : 3)
                    && counts[2] == (failure == Refusal.POSITION || failure == Refusal.FINALIZE
                            || failure == Refusal.SPAWN_CANCELLED ? 2 : 3)
                    && counts[3] == (failure == Refusal.NONE || failure == Refusal.FINAL_GATE || failure == Refusal.REGISTER ? 1 : 0),
                    "Each event actually ran before " + failure + ": " + java.util.Arrays.toString(counts));
            h.assertTrue(ok == (failure == Refusal.NONE) && world.getEntity(seed.getUUID()) == seed,
                    "Caller retains its original seed on " + failure);
            var group = groups.find(id, seed.getUUID());
            if (ok) {
                h.assertTrue(group != null && group.alive(0, seed.getUUID()), "Seed is first");
                for (int i = 0; i < 3; i++) {
                    var follower = attempted.get(i);
                    h.assertTrue(group.alive(i + 1, follower.getUUID()) && follower.isAlive()
                            && Math.abs(follower.getScale() - 1F) < .0001F
                            && world.getEntity(follower.getUUID()) == follower
                            && follower.position().equals(pads.get(i + 1).getBottomCenter()), "Live ordered slot " + (i+1));
                }
            } else {
                h.assertTrue(group == null && before.equals(groups.save(new net.minecraft.nbt.CompoundTag(), world.registryAccess())),
                        "A failed transaction never writes a roster");
                for (var mob : attempted) h.assertTrue(mob.isRemoved() && world.getEntity(mob.getUUID()) == null,
                        "No orphan after " + failure);
            }
            h.assertTrue(noLoot(world, area), "Discard without drops or experience");
        } finally {
            NeoForge.EVENT_BUS.unregister(join);
            NeoForge.EVENT_BUS.unregister(finalize);
            NeoForge.EVENT_BUS.unregister(position);
            for (var wolf : attempted) if (!wolf.isRemoved()) wolf.discard();
            seed.discard();
        }
    }

    private static boolean noLoot(ServerLevel level, AABB area) {
        return level.getEntitiesOfClass(ItemEntity.class, area).isEmpty()
                && level.getEntitiesOfClass(ExperienceOrb.class, area).isEmpty();
    }

    private CoyoteFormationGameTests() {}
}
