package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.WildSpawnRules;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Only replace the salt-bank placement predicate. Use the actual final admission, entity index,
 * spawn callbacks and save path. The detached world identity exists for the synchronous trial only. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AcidWolfBirthGameTests {
    private static final String BATCH = "acidBirth02";

    @GameTest(template = "empty", batch = BATCH)
    public static void horizontalLifetimeBeginsAtCommitOnly(GameTestHelper h) {
        var id = new UUID(12, 8);
        var point = new BlockPos(-600, 80, -400);
        var history = new AcidWolfSpawns.Births(id);
        var reference = point.mutable();
        h.assertTrue(history.clear(id, point, 3) && history.clear(id, point, 40), "Read-only previews");
        h.assertTrue(history.remember(reference, 50), "First birth");
        reference.move(12, 0, 0);
        h.assertFalse(history.remember(point.west(256), 50), "Cannot claim the boundary in the same tick");
        h.assertFalse(history.clear(id, point.offset(-256, 120, 0), 6049), "Last protected tick, horizontal distance");
        h.assertTrue(history.clear(id, point.offset(-256, 120, 1), 6049), "Outside the exact circle");
        h.assertTrue(history.clear(new UUID(12,9), point, 6049), "Different world");
        h.assertTrue(new AcidWolfSpawns.Births(id).clear(id, point, 6049), "No state is restored from disk");
        h.assertTrue(history.remember(point.east(257), 6049), "Independent site");
        h.assertTrue(history.clear(id, point, 6050) && !history.clear(id, point.east(257), 6050),
                "Expiry is per confirmed position");
        h.assertTrue(history.remember(point, 6050), "Retry after 6000 ticks without refreshing on refusal");
        h.succeed();
    }

    private static final class Trial extends AcidWolfEntity.NaturalSite implements AutoCloseable {
        final ServerLevel level;
        final GameTestHelper h;
        final BlockPos origin;
        final List<AcidWolfEntity> owned = new ArrayList<>();
        boolean blocked;

        Trial(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2,2,2)));
            origin = chunk.getBlockAt(5,level.getMaxBuildHeight()-45,7);
            h.assertTrue(level.isPositionEntityTicking(origin), "Hot test pad required");
        }

        @Override public boolean admissible(ServerLevel w, BlockPos p, AcidWolfEntity a) {
            // Deliberately simulate two previously accepted candidates. The final commit must
            // still notice a competing birth even if this earlier check would accept both.
            return !blocked && w == level && p.equals(a.blockPosition()) && (p.equals(origin) || p.equals(origin.east(4)));
        }

        AcidWolfEntity create(BlockPos p, MobSpawnType reason) {
            var wolf = new AcidWolfEntity(ModContent.ACID_WOLF.get(), level, this);
            owned.add(wolf);
            wolf.moveTo(p.getBottomCenter(), 0, 0);
            EventHooks.finalizeMobSpawn(wolf, level, level.getCurrentDifficultyAt(p), reason, null);
            wolf.setNoAi(true);
            return wolf;
        }

        void join(AcidWolfEntity actor) {
            h.assertTrue(level.addFreshEntity(actor) && level.getEntity(actor.getUUID()) == actor, "Expected indexed wolf");
        }

        AcidWolfEntity restore(CompoundTag save) {
            var copy = new AcidWolfEntity(ModContent.ACID_WOLF.get(), level, this);
            owned.add(copy);
            copy.load(save.copy());
            copy.setNoAi(true);
            join(copy);
            return copy;
        }

        @Override public void close() {
            for (var wolf : owned) if (!wolf.isRemoved()) wolf.discard();
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void firstTickWinsAndOrdinaryRemovalDoesNotForget(GameTestHelper h) throws Exception {
        var w = h.getLevel();
        var atlas = new DemonAtlas(w.getSeed());
        try (var pad = new Trial(h)) {
            DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                var a = pad.create(pad.origin, MobSpawnType.NATURAL);
                var b = pad.create(pad.origin.east(4), MobSpawnType.NATURAL);
                pad.join(a);
                pad.join(b);
                h.assertTrue(AcidWolfSpawns.birthClear(w, pad.origin), "Neither finalize nor insertion is a birth");
                a.tick();
                h.assertTrue(a.isAlive() && a.shouldDropLoot() && !AcidWolfSpawns.birthClear(w, pad.origin),
                        "Do not reject self before the first confirmed tick");
                b.tick();
                h.assertTrue(b.isRemoved() && AcidWolfSpawns.birthClear(w, pad.origin.east(257)),
                        "Second candidate fails without extending the protected area");
                a.discard();
                h.assertFalse(AcidWolfSpawns.birthClear(w, pad.origin.west(256)), "Despawn must not erase recent birth");
                h.assertTrue(AcidWolfSpawns.birthClear(w, pad.origin.west(257)), "Unrelated site");
                var far = pad.origin.east(16384);
                h.assertTrue(w.getChunkSource().getChunkNow(far.getX()>>4,far.getZ()>>4)==null
                        && AcidWolfSpawns.birthClear(w, far)
                        && w.getChunkSource().getChunkNow(far.getX()>>4,far.getZ()>>4)==null, "Never load a distant cell");
            });
            DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, atlas, true, () ->
                    h.assertTrue(AcidWolfSpawns.birthClear(w, pad.origin), "Same seed is not the same world identity"));
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void unindexedCommandsAndFailedCandidatesCannotReserveBirths(GameTestHelper h) throws Exception {
        var w = h.getLevel();
        try (var pad = new Trial(h)) {
            DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, new DemonAtlas(w.getSeed()), true, () -> {
                var unindexed = pad.create(pad.origin, MobSpawnType.NATURAL);
                unindexed.tick();
                h.assertTrue(unindexed.isRemoved() && AcidWolfSpawns.birthClear(w,pad.origin), "Unindexed candidate");
                var command = pad.create(pad.origin, MobSpawnType.COMMAND);
                pad.join(command);
                command.tick();
                h.assertTrue(command.isAlive() && AcidWolfSpawns.birthClear(w,pad.origin), "Command cannot reserve");
                command.discard();
                var canceled = pad.create(pad.origin,MobSpawnType.NATURAL);
                Consumer<EntityJoinLevelEvent> deny = event -> {
                    if (event.getEntity() == canceled) event.setCanceled(true);
                };
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, deny);
                try {
                    h.assertTrue(!w.addFreshEntity(canceled) && AcidWolfSpawns.birthClear(w,pad.origin), "Rejected join");
                } finally { NeoForge.EVENT_BUS.unregister(deny); }
                var artificial = pad.create(pad.origin, MobSpawnType.SPAWNER);
                pad.join(artificial);
                artificial.tick();
                h.assertTrue(artificial.isRemoved() && AcidWolfSpawns.birthClear(w,pad.origin), "Artificial spawn");
                var displaced = pad.create(pad.origin, MobSpawnType.NATURAL);
                pad.join(displaced);
                displaced.moveTo(pad.origin.east(4).getBottomCenter(),0,0);
                displaced.tick();
                h.assertTrue(displaced.isRemoved() && AcidWolfSpawns.birthClear(w,pad.origin), "Moved off original pad");
                var denied = pad.create(pad.origin, MobSpawnType.NATURAL);
                pad.join(denied);
                pad.blocked = true;
                denied.tick();
                h.assertTrue(denied.isRemoved() && AcidWolfSpawns.birthClear(w,pad.origin), "Failed site recheck");
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void pendingReloadChecksSiteAndConfirmedReloadDoesNotRepay(GameTestHelper h) throws Exception {
        var w = h.getLevel();
        try (var pad = new Trial(h)) {
            DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, new DemonAtlas(w.getSeed()), true, () -> {
                var initial = pad.create(pad.origin,MobSpawnType.NATURAL);
                pad.join(initial);
                var pending = initial.saveWithoutId(new CompoundTag());
                initial.discard();
                h.assertTrue(AcidWolfSpawns.birthClear(w,pad.origin), "Pending save cannot create a memory");
                var first = pad.restore(pending);
                first.tick();
                h.assertTrue(first.isAlive() && !AcidWolfSpawns.birthClear(w,pad.origin), "Pending admission completes once");
                var verified = first.saveWithoutId(new CompoundTag());
                h.assertFalse(verified.getCompound("JrAcidHome").contains("pending"), "Already confirmed");
                first.discard();
                pad.blocked = true;
                var existing = pad.restore(verified);
                existing.tick();
                h.assertTrue(existing.isAlive() && existing.shouldDropLoot(), "Existing resident did not re-enter admission");
                h.assertFalse(AcidWolfSpawns.confirm(w,existing), "Cannot confirm an old actor");
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "wildVisibility", timeoutTicks = 40)
    public static void deathDoesNotEraseTheLargerBirthZone(GameTestHelper h) {
        // Test a real death and both exclusion radii without depending on another structure's start tick.
        h.runAfterDelay(5, () -> {
            var w = h.getLevel();
            try (var pad = new Trial(h)) {
                var area = new AABB(pad.origin).inflate(3);
                h.assertTrue(w.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Expected isolated site");
                try {
                    DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, new DemonAtlas(w.getSeed()), true, () -> {
                        var wolf = pad.create(pad.origin, MobSpawnType.NATURAL);
                        pad.join(wolf);
                        wolf.tick();
                        h.assertTrue(wolf.isAlive() && wolf.shouldDropLoot(), "Confirmed before death");
                        h.assertTrue(wolf.hurt(w.damageSources().generic(), 100) && wolf.isDeadOrDying(), "Natural death");
                        h.assertFalse(AcidWolfSpawns.birthClear(w, pad.origin.east(256)), "Birth still applies at 256");
                        h.assertTrue(WildSpawnRules.Species.ACID.spacing == 128
                                && !WildSpawnRules.hidden(w, WildSpawnRules.Species.ACID, pad.origin.east(128)),
                                "Original 128-block recovery also applies");
                    });
                } finally { w.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard); }
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            h.succeed();
        });
    }

    private AcidWolfBirthGameTests() {}
}
