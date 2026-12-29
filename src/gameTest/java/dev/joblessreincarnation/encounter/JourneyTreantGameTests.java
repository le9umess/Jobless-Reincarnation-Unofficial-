package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyTreantGameTests {
    private static final String BATCH = "journeyTreant";

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyQuarryMatchesNineNativeColumnsWithoutOpeningAWorld(GameTestHelper h) {
        var level = h.getLevel();
        var atlas = new DemonAtlas(945601272413284209L);
        var route = Objects.requireNonNull(JourneyRoute.plan(atlas));
        var feet = route.quarry();
        var surface = new IslandSurface(atlas, true, UUID.randomUUID());
        var expected = JourneyTreant.naturalFloor(surface, feet, level);
        h.assertTrue(expected.size() == 9 && JourneyTreant.naturalFloor(surface, feet.above(), level).isEmpty(),
                "Flat natural site or height mismatch");
        var columns = new HashMap<ChunkPos, ProtoChunk>();
        int i = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var floor = feet.offset(dx, -1, dz);
            var part = columns.computeIfAbsent(new ChunkPos(floor), pos -> {
                var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
                var fill = surface.fill(chunk);
                h.assertTrue(fill != null && fill.join() == chunk, "Missing real NOISE at quarry");
                return chunk;
            });
            var state = part.getBlockState(floor);
            h.assertTrue(state == expected.get(i++) && state.isCollisionShapeFullBlock(part, floor), "Wrong native substrate");
            for (int y = 1; y <= 3; y++) h.assertTrue(part.getBlockState(floor.above(y)).isAir(), "Buried quarry");
        }
        var cold = new BlockPos(26_400_000, 84, -26_400_000);
        var source = level.getChunkSource();
        var absent = new JourneyRoute(cold.north(6),cold,route.camp(),route.hearth(),route.rack(),route.cover(),route.pass());
        h.assertTrue(source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null
                && !JourneyTreant.obstructed(level,absent,null)
                && JourneyTreant.spawn(level, cold, p -> true) == null
                && source.getChunkNow(cold.getX() >> 4, cold.getZ() >> 4) == null, "Cold spawn loaded terrain");
        h.succeed();
    }

    /** Same-tick real combat on a known support fixture. No injected atlas or player progress. */
    private static final class Pad implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel level;
        final BlockPos feet;
        final StoneTreantParty players;
        final StoneTreantEntity tree;
        final JourneyTreant site;
        final List<Entity> extras = new ArrayList<>();
        final List<BlockPos> blocks = new ArrayList<>();
        final AABB area;
        ServerPlayer participant;
        boolean clean;

        Pad(GameTestHelper h) throws Exception {
            this.h = h;
            level = h.getLevel();
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
            feet = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 24, chunk.getMinBlockZ() + 7);
            area = new AABB(feet).inflate(4);
            tree = Objects.requireNonNull(ModContent.STONE_TREANT.get().create(level));
            site = new JourneyTreant(level, feet, Collections.nCopies(9, Blocks.STONE.defaultBlockState()), p -> p == participant);
            players = new StoneTreantParty(h);
        }

        void block(BlockPos p, Block block) {
            if (!blocks.contains(p)) {
                h.assertTrue(level.getBlockState(p).isAir() && level.getBlockEntity(p) == null, "Occupied fixture");
                blocks.add(p);
            }
            h.assertTrue(level.setBlock(p, block.defaultBlockState(), Block.UPDATE_CLIENTS), "Fixture write");
        }

        void install() {
            h.assertTrue(NpcLoadedChunks.ready(level, area) && level.getEntities((Entity)null, area).isEmpty(),
                    "Expected isolated loaded air");
            clean = true;
            for (int dz=-1; dz<=1; dz++) for (int dx=-1; dx<=1; dx++) block(feet.offset(dx,-1,dz), Blocks.STONE);
            tree.moveTo(feet.getBottomCenter());
            tree.setOnGround(true);
            tree.setNoGravity(true);
            h.assertTrue(tree.shouldBeSaved() && !tree.checkSpawnRules(level, MobSpawnType.EVENT),
                    "Ordinary tree opted into story rules");
            tree.journey = site;
            h.assertTrue(!tree.shouldBeSaved() && !tree.checkSpawnRules(level, MobSpawnType.NATURAL)
                    && EventHooks.checkSpawnPosition(tree, level, MobSpawnType.EVENT), "Missing explicit story site");
            EventHooks.finalizeMobSpawn(tree, level, level.getCurrentDifficultyAt(feet), MobSpawnType.EVENT, null);
            h.assertTrue(!tree.isSpawnCancelled() && tree.getSpawnType() == MobSpawnType.EVENT
                    && level.addFreshEntity(tree) && tree.getHealth() == 18 && site.clear(level, feet, tree),
                    "Real encounter tree did not enter the pad");
        }

        <T extends Entity> T actor(T entity, double x, double z) {
            extras.add(entity);
            entity.moveTo(feet.getBottomCenter().add(x, 0, z));
            h.assertTrue(level.addFreshEntity(entity), "Additional test actor not admitted");
            return entity;
        }

        ServerPlayer player(double x, double z) throws Exception {
            var player = players.add(feet.getBottomCenter().add(x, 0, z));
            h.assertTrue(StoneTreantSpawns.traveler(player), "Expected real survival connection");
            return player;
        }

        int drops(boolean wet) {
            var wood = DemonSupplies.get(wet ? "treant_wet_wood" : "treant_dry_wood");
            int count = 0;
            for (var item : level.getEntitiesOfClass(ItemEntity.class, area)) {
                h.assertTrue(item.getItem().is(wood), "Wrong wood for the actual fatal source");
                count += item.getItem().getCount();
            }
            return count;
        }

        void noLoot() {
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty()
                    && level.getEntitiesOfClass(ExperienceOrb.class, area).isEmpty(), "Unconfirmed loot or XP");
        }

        @Override public void close() {
            try {
                tree.discard();
                extras.forEach(Entity::discard);
                if (clean) {
                    level.getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
                    level.getEntitiesOfClass(ExperienceOrb.class, area).forEach(Entity::discard);
                }
            } finally {
                try { players.close(); }
                finally { for (var p : blocks) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS); }
            }
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyStoneWaitsForChoiceAndLosesUnauthorizedTarget(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            var near = f.player(2,0);
            var player = f.player(0,2.6);
            long start = f.level.getGameTime();
            f.tree.advance(start,f.site);
            var swing = f.level.damageSources().playerAttack(player);
            h.assertTrue(f.tree.visualPhase() == StoneTreantEntity.Motion.DORMANT && !f.tree.hurt(swing,100)
                    && !f.tree.hurt(f.level.damageSources().drown(),100), "Pre-choice attack or environmental kill");
            f.participant = player;
            f.tree.setTarget(near);
            h.assertTrue(f.tree.getTarget()==null && !f.tree.hurt(f.level.damageSources().playerAttack(near),100),
                    "Outsider joined the fight");
            for (int i=1; i<=5; i++) f.tree.advance(start+i, f.site);
            h.assertTrue(f.tree.visualPhase()==StoneTreantEntity.Motion.QUAKE && f.tree.getTarget()==player,
                    "Wrong warning target");
            f.participant = null;
            f.tree.advance(start+6, f.site);
            h.assertTrue(f.tree.getTarget()==null && f.tree.visualPhase()==StoneTreantEntity.Motion.DORMANT
                    && !f.tree.hurt(swing,100) && JourneyTreant.hits(f.tree)==0, "Removed participant kept control");
            f.tree.discard();
            h.assertFalse(JourneyTreant.releaseLoot(f.tree), "Cancellation paid");
            f.noLoot();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyQuarryAcceptsDryFullRepairsButRejectsGapsCeilingsOccupantsAndWalls(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            f.participant = f.player(0,3.4);
            var attack = f.level.damageSources().playerAttack(f.participant);
            var corner = f.feet.offset(1,-1,1);
            f.block(corner, Blocks.ANDESITE);
            h.assertTrue(f.site.stable(f.level,f.feet) && f.site.clear(f.level,f.feet,f.tree),
                    "A different full, dry block must still support the encounter");
            for (var bad : List.of(Blocks.AIR, Blocks.STONE_SLAB, Blocks.WATER)) {
                f.block(corner,bad);
                h.assertFalse(f.site.stable(f.level,f.feet) || f.tree.hurt(attack,3),"Unsafe corner " + bad);
            }
            f.block(corner, Blocks.ANDESITE);
            var ceiling = f.feet.offset(-1,2,1);
            f.block(ceiling, Blocks.STONE);
            h.assertFalse(f.site.clear(f.level,f.feet,f.tree),"Unfolded through a ceiling");
            f.block(ceiling, Blocks.AIR);
            var pig = f.actor(Objects.requireNonNull(EntityType.PIG.create(f.level)), .9, 0);
            h.assertFalse(f.site.clear(f.level,f.feet,f.tree),"Unfolded into another living body");
            pig.discard();
            f.block(f.feet.south(2), Blocks.STONE);
            f.block(f.feet.south(2).above(), Blocks.STONE);
            h.assertTrue(!f.tree.hurt(attack,100) && JourneyTreant.hits(f.tree)==0, "Attacked through a wall");
            f.block(f.feet.south(2).above(), Blocks.AIR);
            f.block(f.feet.south(2), Blocks.AIR);
            h.assertTrue(f.tree.hurt(attack,3) && JourneyTreant.hits(f.tree)==1, "Repaired pad still invulnerable");
            f.noLoot();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyErisOneCurrentActorOnlyAndRealHealthChanges(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            f.participant = f.player(0,2.6);
            var eris = f.actor(Objects.requireNonNull(ModContent.ROA_ERIS.get().create(f.level)), -2, 0);
            var other = f.actor(Objects.requireNonNull(ModContent.ROA_ERIS.get().create(f.level)), 2, 0);
            var strike = f.level.damageSources().mobAttack(eris);
            h.assertFalse(f.tree.hurt(strike,1), "Unarmed actor");
            JourneyTreant.allowStrike(f.tree,eris);
            h.assertFalse(f.tree.hurt(f.level.damageSources().mobAttack(other),1), "Lookalike actor spent the strike");
            h.assertTrue(f.tree.hurt(strike,1) && JourneyTreant.hits(f.tree)==1, "No real Eris contact");
            JourneyTreant.allowStrike(f.tree,eris);
            h.assertFalse(f.tree.hurt(strike,5), "Rearmed a spent strike");
            var playerHit = f.level.damageSources().playerAttack(f.participant);
            f.tree.hurt(playerHit,1);
            h.assertTrue(JourneyTreant.hits(f.tree)==1,"Invulnerability counted a hit");
            h.assertTrue(f.tree.hurt(playerHit,100) && f.tree.isDeadOrDying() && JourneyTreant.hits(f.tree)==2,
                    "Lethal blow missing");
            f.noLoot();
            f.tree.discard();
            h.assertFalse(JourneyTreant.releaseLoot(f.tree), "Discarded corpse paid");
            f.noLoot();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyDefersTheOriginalWaterOrMeleeLootUntilOneCommit(GameTestHelper h) throws Exception {
        for (boolean wet : List.of(true, false)) try (var f = new Pad(h)) {
            f.install();
            h.assertTrue(f.level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT), "Expected survival drops");
            var player = f.participant = f.player(0,2.6);
            var other = f.player(-2.4,0);
            var foreign = f.actor(new WaterBolt(f.level, other),-1.3,0);
            h.assertFalse(f.tree.hurt(f.level.damageSources().thrown(foreign,player),100),"Foreign projectile owner");
            foreign.discard();
            var bolt = f.actor(new WaterBolt(f.level,player),0,1.3);
            var source = wet ? f.level.damageSources().thrown(bolt, player) : f.level.damageSources().playerAttack(player);
            h.assertTrue(f.tree.hurt(source,100) && f.tree.isDeadOrDying() && JourneyTreant.hits(f.tree)==1,
                    "Not a one-hit encounter");
            bolt.discard();
            f.noLoot();
            f.participant = null; // The director has already cleared its target set at commit.
            h.assertTrue(JourneyTreant.releaseLoot(f.tree),"Could not settle");
            int count = f.drops(wet);
            h.assertTrue(count>=1 && count<=2 && !JourneyTreant.releaseLoot(f.tree) && f.drops(wet)==count,
                    "Repeated settlement changed the yield");
        }
        h.succeed();
    }

    private enum Contact { FLOOR, EDGE, BLOCKED }

    private static boolean exposed(Pad pad, Projectile spell, Vec3 from) {
        return pad.level.clip(new ClipContext(from, pad.tree.getBoundingBox().getCenter(),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spell)).getType() == HitResult.Type.MISS;
    }

    /** East wall spans [1.5,2.5] x [-.5,.5] relative to the tree's foot centre.
     * The projectile can skim its south edge. Its OLD position cannot see the tree.
     * The cast below goes through each projectile's actual sweep and splash code. */
    private static void pulse(Pad f, ServerPlayer caster, boolean water, Contact contact, boolean accepted) {
        Projectile spell;
        if (water) {
            var bolt = new WaterBolt(f.level, caster);
            bolt.setFormStage(2);
            spell = bolt;
        } else {
            var fire = new FireBallProjectile(f.level, caster);
            fire.setFormStage(2);
            spell = fire;
        }
        var start = f.feet.getBottomCenter().add(2.25, .4, .70);
        Vec3 motion = switch (contact) {
            case FLOOR -> new Vec3(-.9, -.45, 0); // first contact (1.45, 0, .70)
            case EDGE -> new Vec3(-.925, 0, -.25); // first contact (1.51, .4, .50)
            case BLOCKED -> new Vec3(0, 0, -.9); // wall still covers the pulse at z=.51
        };
        f.extras.add(spell);
        spell.setPos(start);
        spell.setDeltaMovement(motion);
        f.h.assertTrue(f.level.addFreshEntity(spell), "No live spell for the splash");
        var hit = f.level.clip(new ClipContext(start, start.add(motion),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spell));
        var normal = contact == Contact.FLOOR ? Direction.UP : Direction.SOUTH;
        f.h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == normal
                && !exposed(f, spell, start) && caster.hasLineOfSight(f.tree), "Bad test corner");
        var centre = hit.getLocation().add(Vec3.atLowerCornerOf(normal.getNormal()).scale(.01));
        f.h.assertTrue(exposed(f, spell, centre) == (contact != Contact.BLOCKED), "Wrong side of the wall");
        if (contact == Contact.EDGE)
            f.h.assertFalse(exposed(f, spell, hit.getLocation()), "Edge does not exercise surface offset");
        var cause = water ? f.level.damageSources().thrown(spell, caster)
                : f.level.damageSources().source(DamageTypes.FIREBALL, spell, caster);
        f.h.assertFalse(f.tree.hurt(cause, 2), "Direct hit borrowed an impact position");
        if (contact == Contact.BLOCKED)
            f.h.assertFalse(JourneyTreant.hurtSplash(f.tree,cause,2,centre), "Caster sight bypassed impact occlusion");
        float before = f.tree.getHealth();
        int hits = JourneyTreant.hits(f.tree);
        spell.tick();
        f.h.assertTrue(spell.isRemoved(), "Real collision never resolved");
        f.h.assertTrue((f.tree.getHealth() < before) == accepted && f.tree.isAlive()
                && JourneyTreant.hits(f.tree) == hits + (accepted ? 1 : 0),
                "Unexpected " + contact + " splash for " + (water ? "water" : "fire") + ", accepted=" + accepted);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeyFloorAndWallEdgeUseTheTrueSplashCentre(GameTestHelper h) throws Exception {
        for (boolean water : List.of(true, false)) for (var contact : List.of(Contact.FLOOR, Contact.EDGE)) {
            try (var f = new Pad(h)) {
                f.install();
                f.block(f.feet.east(2), Blocks.STONE);
                f.participant = f.player(0,3.4);
                pulse(f, f.participant, water, contact, true);
                f.noLoot();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeySplashStillRequiresExposureAndCurrentParticipant(GameTestHelper h) throws Exception {
        for (boolean water : List.of(true, false)) try (var f = new Pad(h)) {
            f.install();
            f.block(f.feet.east(2), Blocks.STONE);
            var caster = f.player(0,3.4);
            f.participant = f.player(-3.4,0);
            pulse(f, caster, water, Contact.FLOOR, false);
            f.participant = caster;
            pulse(f, caster, water, Contact.BLOCKED, false);
            // A refused pulse must not leave the actor locked or grant a future shot a reusable origin.
            pulse(f, caster, water, Contact.EDGE, true);
            f.noLoot();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void journeySplashDoesNotAuthorizeUnrelatedOrUntrainedShots(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            f.block(f.feet.east(2), Blocks.STONE);
            var player = f.participant = f.player(0,3.4);
            var snow = Objects.requireNonNull(EntityType.SNOWBALL.create(f.level));
            snow.setOwner(player);
            var basic = new WaterBolt(f.level, player);
            for (Projectile shot : List.of(snow, basic)) {
                f.actor(shot,2.25,.70);
                shot.setPos(f.feet.getBottomCenter().add(2.25,.4,.70));
                var origin = f.feet.getBottomCenter().add(1.45,.01,.70);
                h.assertTrue(!exposed(f,shot,shot.position()) && exposed(f,shot,origin), "Missing occlusion");
                h.assertFalse(JourneyTreant.hurtSplash(f.tree, f.level.damageSources().thrown(shot,player), 2, origin),
                        "Unrelated spell gained a splash");
                shot.discard();
            }
            h.assertTrue(JourneyTreant.hits(f.tree) == 0 && f.tree.getHealth() == 18, "Invalid damage counted");
        }
        h.succeed();
    }
}
