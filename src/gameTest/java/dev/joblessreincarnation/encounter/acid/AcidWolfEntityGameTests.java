package dev.joblessreincarnation.encounter.acid;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.acid.AcidWolfEntity.Motion;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A registered survival actor, live server raycasts and hurt calls within one isolated GameTest tick.
 * Only the flat site's terrain predicates and the otherwise real combat clock are supplied here. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AcidWolfEntityGameTests {
    private static final String BATCH = "acidCombat02";

    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }

    private static final class Field implements AcidWolfEntity.Site, AutoCloseable {
        final ServerLevel w;
        final ServerPlayer player;
        final BlockPos root;
        final Vec3 origin, aim;
        final long start;
        final List<BlockPos> changed = new ArrayList<>();
        final List<Entity> owned = new ArrayList<>();
        AcidWolfEntity wolf;
        int age = -1, barredX = Integer.MAX_VALUE, roadAfterZ = Integer.MAX_VALUE;
        boolean hot = true;

        Field(ServerLevel w, ServerPlayer player, BlockPos root) {
            this.w = w;
            this.player = player;
            this.root = root;
            this.origin = root.north(4).getBottomCenter();
            this.aim = root.south(3).getBottomCenter();
            this.start = w.getGameTime() + 1;
        }

        @Override public boolean safe(ServerLevel level, BlockPos p) {
            return p.getZ() < roadAfterZ && chasing(level, p);
        }
        @Override public boolean chasing(ServerLevel level, BlockPos p) {
            return hot && w == level && Math.abs(p.getX() - root.getX()) <= 6
                    && Math.abs(p.getZ() - root.getZ()) <= 6 && p.getX() != barredX;
        }
        @Override public boolean admissible(ServerLevel level, BlockPos p, AcidWolfEntity self) {
            return safe(level, p) && self == wolf && p.equals(BlockPos.containing(origin))
                    && level.getBlockState(p.below()).is(Blocks.STONE);
        }

        void place(BlockPos p, BlockState state) {
            check(w.getBlockState(p).isAir() && w.getBlockEntity(p) == null, "Test space occupied " + p);
            check(w.setBlock(p, state, 2), "Could not place " + p);
            changed.add(p);
        }

        void install() {
            check(w.getDifficulty() == Difficulty.NORMAL && StoneTreantSpawns.traveler(player), "Normal survival required");
            check(NpcLoadedChunks.ready(w, AABB.ofSize(root.getCenter(), 12, 6, 12))
                    && w.isPositionEntityTicking(root), "Expected loaded test arena");
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++)
                place(root.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            wolf = new AcidWolfEntity(ModContent.ACID_WOLF.get(), w, this);
            owned.add(wolf);
            wolf.moveTo(origin, 0, 0);
            check(wolf.checkSpawnRules(w, MobSpawnType.NATURAL) && !wolf.checkSpawnRules(w, MobSpawnType.SPAWNER),
                    "Only a natural seed should pass the terrain gate");
            EventHooks.finalizeMobSpawn(wolf, w, w.getCurrentDifficultyAt(wolf.blockPosition()), MobSpawnType.NATURAL, null);
            check(!wolf.isSpawnCancelled() && w.addFreshEntity(wolf), "Real spawn index required");
            wolf.setNoAi(true);
            wolf.tick();
            wolf.move(MoverType.SELF, new Vec3(0, -.08, 0));
            wolf.setDeltaMovement(0, -.08, 0);
            wolf.setNoAi(false);
            check(wolf.isAlive() && wolf.onGround() && wolf.getMaxHealth() == 36 && wolf.getPickRadius() == .3F,
                    "Missing admitted wolf");
            relocate(aim);
        }

        void relocate(Vec3 at) { player.moveTo(at); player.setOnGround(true); player.setDeltaMovement(Vec3.ZERO); }
        void through(int t) { while (age < t) wolf.advance(start + ++age); }
        void phase(Motion m) { check(wolf.visualPhase() == m, "T" + age + ": expected " + m + ", saw " + wolf.visualPhase()); }
        void hit() {
            float hp = wolf.getHealth();
            check(wolf.hurt(player.damageSources().playerAttack(player), 1) && wolf.getHealth() < hp, "No real damage");
        }
        void missOntoFloor() {
            through(24);
            phase(Motion.SPIT);
            relocate(aim.add(2, 0, 0));
            through(31);
            check(player.getHealth() == 20 && wolf.poolCount() == 1, "Dodge leaves one untracked ground stain");
        }
        @Override public void close() {
            for (var e : owned) if (!e.isRemoved()) e.discard();
            for (var p : changed.reversed()) w.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static void scene(GameTestHelper h, Consumer<Field> trial) throws Exception {
        var w = h.getLevel();
        var c = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var at = new BlockPos(c.getMinBlockX() + 7, w.getMaxBuildHeight() - 20, c.getMinBlockZ() + 7);
        try (var party = new StoneTreantParty(h)) {
            var p = party.add(at.getBottomCenter());
            DemonMusicAdmission.check(w, DemonWorlds.Phase.OPEN, new DemonAtlas(w.getSeed()), true, () -> {
                try (var f = new Field(w, p, at)) { f.install(); trial.accept(f); }
            });
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void biteWarnsForTwelveAndDoesNotRepeatDuringRecovery(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.relocate(f.origin.add(0, 0, 1.6));
            f.through(11);
            f.phase(Motion.BITE);
            check(f.player.getHealth() == 20 && !f.wolf.doHurtTarget(f.player), "Unexpected early damage");
            f.through(12);
            check(f.player.getHealth() == 14, "Bite did not connect for six");
            f.through(19);
            f.phase(Motion.BITE);
            f.through(20);
            f.phase(Motion.IDLE);
            f.through(51);
            check(f.player.getHealth() == 14, "Repeated bite in cooldown");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aSideStepEscapesTheLockedJaws(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.relocate(f.origin.add(0, 0, 1.6));
            f.through(10);
            f.phase(Motion.BITE);
            f.relocate(f.origin.add(1.6, 0, 0));
            f.through(20);
            check(f.player.getHealth() == 20 && f.wolf.poolCount() == 0, "Bite followed a side-step");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void pawHitStillReleasesFromMouthAndPoolCanBeWashed(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(5);
            f.hit();
            f.through(11);
            f.phase(Motion.PAW);
            f.through(12);
            f.phase(Motion.THROAT);
            f.through(23);
            f.phase(Motion.THROAT);
            f.through(24);
            f.phase(Motion.SPIT);
            f.through(30);
            check(f.wolf.poolCount() == 0 && f.player.getHealth() == 20, "Impact before flight finished");
            f.through(31);
            check(f.wolf.poolCount() == 1 && f.player.getHealth() == 16, "One direct hit");
            f.through(33);
            f.phase(Motion.SPIT);
            f.through(34);
            f.phase(Motion.IDLE);
            f.through(51);
            check(f.player.getHealth() == 15, "Missing first ground pulse");
            f.wolf.wash(f.aim, 0);
            check(f.wolf.poolCount() == 0, "Basic bolt should immediately remove the pool");
            f.through(71);
            check(f.player.getHealth() == 15, "Damage after rinse");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void throatInterruptCancelsReleaseAndResetsAfterEightTicks(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(12);
            f.phase(Motion.THROAT);
            f.hit();
            f.phase(Motion.HURT);
            f.through(19);
            f.phase(Motion.HURT);
            f.through(20);
            f.phase(Motion.IDLE);
            f.through(51);
            check(f.wolf.poolCount() == 0 && f.player.getHealth() == 20, "Interrupted shot replayed");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aWallInsertedAfterLaunchBlocksAcid(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(25);
            f.phase(Motion.SPIT);
            f.place(f.root, Blocks.STONE.defaultBlockState());
            f.place(f.root.above(), Blocks.STONE.defaultBlockState());
            f.through(52);
            check(f.player.getHealth() == 20 && f.wolf.poolCount() == 0, "Shot passed through new wall");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void rinseRequiresUnobstructedImpactStrictlyInsideTheMargin(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.missOntoFloor();
            f.wolf.wash(f.aim.add(2, 0, 0), 0);
            f.wolf.wash(f.aim.add(0, 2.2, 0), 0);
            check(f.wolf.poolCount() == 1, "Outside edge, or merely passing above");
            f.place(f.root.south(3).west(), Blocks.STONE.defaultBlockState());
            f.wolf.wash(f.aim.add(-1.8, 0, 0), 0);
            f.place(f.root.south(3).above(), Blocks.STONE.defaultBlockState());
            f.wolf.wash(f.aim.add(0, 2, 0), 2.25);
            check(f.wolf.poolCount() == 1, "Water passed through a wall or ceiling");
            f.wolf.wash(f.aim.add(3, 0, 0), 2.25);
            check(f.wolf.poolCount() == 0, "Mastery splash should reach the exposed side");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void waterImpactReachesThePoolThroughItsDistantOwner(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.missOntoFloor();
            check(AcidVisuals.patches(f.wolf).size() == 1 && AcidVisuals.flight(f.wolf) == null,
                    "A late tracker needs the ground patch only");
            AcidWash.at(f.w, f.aim.add(2,0,0),0);
            check(f.wolf.poolCount() == 1, "The half-block safety rim is exclusive");
            AcidWash.at(f.w, f.aim.add(1.999,0,0),0);
            check(f.wolf.poolCount() == 0 && AcidVisuals.patches(f.wolf).isEmpty(),
                    "Wet patch still drawn or active");
            f.relocate(f.aim);
            f.through(51);
            check(f.player.getHealth() == 20, "A cleared patch pulsed");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void flowingWaterAtTheRimRemovesTheWholePoolBeforeDamage(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.missOntoFloor();
            f.relocate(f.aim);
            f.through(50);
            f.place(f.root.south(3).west(), Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 6));
            f.through(51);
            check(f.player.getHealth() == 20 && f.wolf.poolCount() == 0, "Runoff did not stop the due hit");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void inactiveOwnerOrResetClockCannotReplaySpit(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(24);
            f.phase(Motion.SPIT);
            f.hot = false;
            f.through(25);
            f.hot = true;
            f.wolf.advance(f.start + 31);
            check(f.wolf.poolCount() == 0 && f.player.getHealth() == 20, "Resumed a cold throw");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coldFootprintStopsExternalMotionAndAStoredPoolDoesNotReload(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.missOntoFloor();
            var saved = new CompoundTag();
            f.wolf.addAdditionalSaveData(saved);
            check(saved.getCompound("JrAcidHome").getLong("home") == f.root.north(4).asLong(), "Lost original home");
            f.wolf.readAdditionalSaveData(saved);
            f.phase(Motion.IDLE);
            check(f.wolf.poolCount() == 0 && f.wolf.getTarget() == null, "Attack state survived load");
            f.barredX = f.root.getX() + 2;
            var here = f.wolf.position();
            f.wolf.move(MoverType.SELF, new Vec3(3, 0, 0));
            check(here.distanceToSqr(f.wolf.position()) < 1e-9, "Tunneled through a protected column");
            f.barredX = Integer.MAX_VALUE;
            f.wolf.move(MoverType.SELF, new Vec3(.1, 0, 0));
            check(f.wolf.getX() > here.x, "Did not resume legal movement");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void immuneInnocentCannotBeBittenOrTargeted(GameTestHelper h) throws Exception {
        scene(h, f -> {
            var bystander = EntityType.PIG.create(f.w);
            f.owned.add(bystander);
            bystander.moveTo(f.origin.add(0, 0, 1.7));
            check(f.w.addFreshEntity(bystander), "Missing innocent");
            float health = bystander.getHealth();
            f.player.getAbilities().invulnerable = true;
            f.through(28);
            check(f.wolf.getTarget() == null && !f.wolf.doHurtTarget(bystander) && bystander.getHealth() == health,
                    "Ineligible traveller or passive creature was attacked");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void losingTheIndexedTravellerCancelsAnAirborneShot(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(25);
            f.phase(Motion.SPIT);
            f.w.removePlayerImmediately(f.player, Entity.RemovalReason.DISCARDED);
            f.through(52);
            check(f.wolf.poolCount() == 0 && f.wolf.getTarget() == null, "Stale target survived logout");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void releasedLineMeetsWaterAndLeavesNothingBehind(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.through(25);
            f.phase(Motion.SPIT);
            f.place(f.root, Blocks.WATER.defaultBlockState());
            f.through(55);
            check(f.player.getHealth() == 20 && f.wolf.poolCount() == 0, "Acid travelled through water");
            check(f.w.getBlockState(f.root).is(Blocks.WATER), "Unexpected terrain change");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void trueMotionUsesTheApprovedStrideAndKeepsTheOriginalHome(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.relocate(f.origin.add(0, 0, 3));
            f.through(0);
            f.phase(Motion.RUN);
            f.wolf.travel(Vec3.ZERO);
            check(Math.abs(f.wolf.getZ() - f.origin.z - .25) < .001, "Run speed is displacement per tick");
            f.player.getAbilities().invulnerable = true;
            f.wolf.move(MoverType.SELF, new Vec3(0, -.08, 1));
            var here = f.wolf.position();
            f.through(1);
            f.phase(Motion.WALK);
            f.wolf.travel(Vec3.ZERO);
            check(Math.abs(here.z - f.wolf.getZ() - .10) < .001, "Walk speed on the way home");
            check(AcidSpray.flightTicks(Math.hypot(7 - 1.33, 1.18 - .06)) == 7, "Flight interpolation mismatch");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void retaliationTemporarilyOpensOnlyTheRoadAndThenRequiresInwardTravel(GameTestHelper h) throws Exception {
        scene(h, f -> {
            f.roadAfterZ = f.root.getZ() + 1;
            f.through(0);
            f.phase(Motion.IDLE);
            check(f.wolf.getTarget() == null, "Passer-by on road should be safe");
            f.hit();
            f.through(8);
            f.phase(Motion.PAW);
            check(f.wolf.getTarget() == f.player, "Real player damage should lift the road exclusion");
            f.relocate(f.root.south(5).getBottomCenter());
            var wall = f.root.south(3);
            f.place(wall, Blocks.STONE.defaultBlockState());
            f.place(wall.above(), Blocks.STONE.defaultBlockState());
            f.wolf.move(MoverType.SELF, new Vec3(0, -.08, 3));
            f.wolf.move(MoverType.SELF, new Vec3(0, -.08, 2));
            check(f.wolf.blockPosition().equals(f.root.south()), "Pursuit could not enter road");
            f.barredX = f.root.getX() + 2;
            f.wolf.move(MoverType.SELF, new Vec3(3, 0, 0));
            check(f.wolf.blockPosition().equals(f.root.south()), "Pursuit leaked through a non-road exclusion");
            f.through(199);
            check(f.wolf.permitted(f.w, f.wolf.getBoundingBox()), "Early expiry");
            f.w.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            f.w.setBlock(wall.above(), Blocks.AIR.defaultBlockState(), 2);
            f.through(200);
            f.phase(Motion.WALK);
            check(!f.wolf.permitted(f.w, f.wolf.getBoundingBox()) && f.wolf.getTarget() == null,
                    "Road attack still enabled at expiry");
            var here = f.wolf.position();
            f.wolf.move(MoverType.SELF, new Vec3(0, 0, .15));
            check(f.wolf.position().equals(here), "Return corridor allowed outward travel");
            f.wolf.travel(Vec3.ZERO);
            check(f.wolf.getZ() < here.z && f.player.getHealth() == 20, "Did not disengage and return");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aSecondAttackerCannotStealTheCurrentWarning(GameTestHelper h) throws Exception {
        scene(h, f -> {
            try (var second = new StoneTreantParty(h)) {
                var next = second.add(f.aim.add(2, 0, 0));
                f.through(5);
                f.phase(Motion.PAW);
                check(f.wolf.getTarget() == f.player, "Expected nearer first actor");
                check(f.wolf.hurt(next.damageSources().playerAttack(next), 1), "Second actor did not wound wolf");
                f.through(23);
                check(f.wolf.getTarget() == f.player, "New attacker inherited another warning");
                f.through(31);
                check(f.player.getHealth() == 16 && next.getHealth() == 20, "Transferred the current shot");
                f.through(64);
                check(f.wolf.getTarget() == next, "Did not switch on the next round");
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void lawfulDamageRefreshesTheRoadExceptionWithoutBroadeningTheDen(GameTestHelper h) throws Exception {
        var home = new BlockPos(-200, 90, -500);
        check(AcidWolfEntity.inRange(home, home.north(32), false)
                && !AcidWolfEntity.inRange(home, home.north(32).east(), false)
                && AcidWolfEntity.inRange(home, home.north(40), true)
                && !AcidWolfEntity.inRange(home, home.north(40).east(), true), "Home radius boundary");
        scene(h, f -> {
            f.roadAfterZ = f.root.getZ() + 1;
            f.place(f.root, Blocks.STONE.defaultBlockState());
            f.place(f.root.above(), Blocks.STONE.defaultBlockState());
            f.through(0);
            f.hit();
            f.through(150);
            float hp = f.wolf.getHealth();
            check(f.wolf.hurt(f.player.damageSources().thrown(f.player, f.player), 3)
                    && f.wolf.getHealth() < hp, "No second real player injury");
            f.through(349);
            check(f.wolf.permitted(f.w, f.player.getBoundingBox()), "Renewal expired before 200 ticks");
            f.through(350);
            check(!f.wolf.permitted(f.w, f.player.getBoundingBox()), "Renewal failed to expire");
        });
    }

    private AcidWolfEntityGameTests() {}
}
