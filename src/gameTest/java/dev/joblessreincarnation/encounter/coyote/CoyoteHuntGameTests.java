package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity.Motion;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * One GameTest callback, one isolated registered roster, one real survival player.
 * The flat test world supplies a physical pad instead of a mesa. Only the hunt clock
 * is stepped: the server clock stays put, and every displacement uses vanilla physics.
 */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CoyoteHuntGameTests {
    private static final String BATCH = "coyoteHunt01";
    private static final String STORE = "jobless_pax_coyotes";
    private static final SavedData.Factory<CoyoteGroups> FACTORY =
            new SavedData.Factory<>(CoyoteGroups::new, CoyoteGroups::load);

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static final class Arena implements CoyoteHunt.Site, AutoCloseable {
        final ServerLevel level;
        final BlockPos root;
        final Vec3 centre;
        final AABB area;
        final ServerPlayer player;
        final CoyoteGroups groups = new CoyoteGroups();
        final List<BlockPos> floor = new ArrayList<>();
        final List<PaxCoyoteEntity> pack = new ArrayList<>();
        final long start;
        CoyoteGroups.Group group;
        int time = -1;
        boolean isolated;

        Arena(ServerLevel level, BlockPos root, ServerPlayer player) {
            this.level = level;
            this.root = root;
            this.centre = root.getBottomCenter();
            this.area = new AABB(root).inflate(6, 3, 6);
            this.player = player;
            this.start = level.getGameTime() + 1;
        }

        @Override public boolean safe(ServerLevel world, BlockPos feet) {
            return world == level && feet.getY() == root.getY()
                    && Math.abs(feet.getX() - root.getX()) <= 6 && Math.abs(feet.getZ() - root.getZ()) <= 6
                    && world.getBlockState(feet.below()).is(Blocks.STONE)
                    && world.getBlockState(feet).isAir() && world.getBlockState(feet.above()).isAir();
        }

        void install() {
            check(level.getDifficulty() == Difficulty.NORMAL && StoneTreantSpawns.traveler(player),
                    "Use the normal test world and an online survival player");
            check(NpcLoadedChunks.ready(level, AABB.ofSize(centre, 12, 6, 12))
                    && level.isPositionEntityTicking(root), "Arena must be hot");
            check(level.getEntitiesOfClass(PaxCoyoteEntity.class, area).isEmpty()
                    && drops().isEmpty() && orbs().isEmpty(), "Arena was not isolated");
            isolated = true;
            for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) {
                var pos = root.offset(dx, -1, dz);
                check(level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null, "Occupied floor " + pos);
                check(level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2), "Missing test floor " + pos);
                floor.add(pos);
            }
            // Start the two inside runners a quarter-turn apart on the production orbit.
            for (int k = 0; k < 4; k++) {
                double turn = k * Math.PI / 2 + (start % 360) * Math.PI / 180;
                double r = k < 2 ? 2.55 : 4.1;
                var wolf = Objects.requireNonNull(ModContent.PAX_COYOTE.get().create(level));
                pack.add(wolf);
                wolf.companion = k != 0;
                wolf.moveTo(centre.add(Math.sin(turn) * r, 0, Math.cos(turn) * r), 0, 0);
                EventHooks.finalizeMobSpawn(wolf, level, level.getCurrentDifficultyAt(wolf.blockPosition()),
                        MobSpawnType.NATURAL, null);
                check(wolf.natural && !wolf.isSpawnCancelled() && level.addFreshEntity(wolf)
                        && level.getEntity(wolf.getUUID()) == wolf, "Missing indexed member " + k);
                wolf.setNoAi(true);
            }
            var world = DemonWorlds.identity(level).orElseThrow();
            var roster = pack.stream().map(Entity::getUUID).toList();
            check(CoyoteGroups.of(level) == groups && groups.register(world, root, roster, this), "Roster rejected");
            group = Objects.requireNonNull(groups.find(world, roster.getFirst()));
            for (int i = 0; i < 4; i++) pack.get(i).bind(roster.getFirst(), i);
            // tick() must resolve the installed roster itself. Do not let four AI passes race the test clock.
            for (var wolf : pack) {
                wolf.tick();
                // A no-AI bootstrap tick need not run travel. Resolve the floor with the actual collision path.
                wolf.move(MoverType.SELF, new Vec3(0, -.08, 0));
                wolf.setDeltaMovement(0, -.08, 0);
                check(wolf.isAlive() && wolf.onGround() && safe(level, wolf.blockPosition()), "Initial contact " + wolf);
            }
            for (var wolf : pack) wolf.setNoAi(false);
            check(pack.getFirst().isAlpha() && pack.getFirst().getScale() > pack.get(1).getScale(), "Founder scale");
        }

        List<ItemEntity> drops() { return level.getEntitiesOfClass(ItemEntity.class, area); }
        List<ExperienceOrb> orbs() { return level.getEntitiesOfClass(ExperienceOrb.class, area); }

        void step() {
            group.hunt().advance(level, group, start + ++time);
            for (var wolf : pack) if (wolf.isAlive()) {
                wolf.travel(Vec3.ZERO);
                check(area.contains(wolf.position()), "Member left pad at " + time);
            }
        }

        void until(int t) {
            while (time < t) step();
        }

        void dodge(float yaw) {
            var ahead = Vec3.directionFromRotation(0, yaw);
            player.move(MoverType.SELF, new Vec3(-ahead.z, 0, ahead.x).scale(.22));
        }

        void phase(int slot, Motion phase) {
            var wolf = pack.get(slot);
            check(wolf.visualPhase() == phase, "t=" + time + " member=" + slot + " expected=" + phase
                    + " actual=" + wolf.visualPhase() + " at=" + wolf.position() + " ground=" + wolf.onGround());
        }

        @Override public void close() {
            try {
                for (var wolf : pack) if (!wolf.isRemoved()) wolf.discard();
                if (isolated) {
                    drops().forEach(Entity::discard);
                    orbs().forEach(Entity::discard);
                }
            } finally {
                for (var pos : floor) if (level.getBlockState(pos).is(Blocks.STONE))
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    private static void exercise(GameTestHelper h, Consumer<Arena> test) throws Exception {
        var level = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var root = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 20, chunk.getMinBlockZ() + 7);
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(root.getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                var store = level.getDataStorage();
                var previous = store.get(FACTORY, STORE);
                try (var arena = new Arena(level, root, player)) {
                    store.set(STORE, arena.groups);
                    arena.install();
                    test.accept(arena);
                } finally {
                    store.set(STORE, previous);
                }
            });
        }
        h.succeed();
    }

    private enum Dodge { NONE, HIGH, LOW }

    private static void sequence(Arena a, Dodge dodge) {
        var alpha = a.pack.getFirst();
        var flanker = a.pack.get(1);
        var player = a.player;
        float hp = player.getHealth();
        float highYaw = 0;
        for (int t = 0; t < 14; t++) {
            if (dodge == Dodge.HIGH && t >= 4 && t < 12) a.dodge(highYaw);
            a.step();
            a.phase(0, Motion.WARN_HIGH);
            if (t == 0) highYaw = alpha.lockedYaw();
            check(alpha.getTarget() == player && alpha.onGround() && alpha.lockedYaw() == highYaw
                    && player.getHealth() == hp, "High warning tracked a dodge or hit too early at " + t);
        }
        if (dodge == Dodge.HIGH) check(player.position().distanceTo(a.centre) > 1.6, "High sidestep was blocked");

        double peak = 0;
        int apex = 0, landing = 0, highHits = 0;
        var launch = alpha.position();
        for (int frame = 1; frame <= 12; frame++) {
            float before = player.getHealth();
            a.step();
            if (player.getHealth() < before) highHits++;
            a.phase(0, Motion.HIGH);
            if (frame == 1) check(a.time == 14 && alpha.getY() > launch.y && !alpha.onGround(),
                    "First impulse must actually lift the warning actor at t=14");
            check(alpha.lockedYaw() == highYaw, "Redirected high attack");
            for (var wolf : a.pack) check(wolf.visualPhase() != Motion.WARN_LOW && wolf.visualPhase() != Motion.LOW,
                    "Low attack began before the high actor contacted the ground");
            double rise = alpha.getY() - launch.y;
            if (rise > peak) { peak = rise; apex = frame; }
            if (alpha.onGround()) { landing = frame; break; }
            check(rise > 0 && alpha.position().distanceToSqr(launch) > 0, "Airborne without leaving the floor");
        }
        JoblessReincarnation.LOGGER.info("Pax hunt {} high apex={} rise={} landing={} contacts={}",
                dodge, apex, peak, landing, highHits);
        check(apex == 4 && peak > .5 && landing == 8 && Math.abs(alpha.getY() - launch.y) < .001,
                "Expected physical apex T4 and ground T8, got " + apex + "/" + peak + "/" + landing);
        check(alpha.position().distanceToSqr(launch) > 1, "Vertical animation without a forward leap");
        // The next AI pass sees the landing produced by travel() on the preceding step.
        float beforeRecovery = player.getHealth();
        a.step();
        if (player.getHealth() < beforeRecovery) highHits++;
        a.phase(0, Motion.IDLE);
        check(a.pack.stream().noneMatch(w -> w.visualPhase() == Motion.WARN_LOW || w.visualPhase() == Motion.LOW),
                "Second attacker bypassed the landing acknowledgement");
        check(alpha.onGround() && alpha.getTarget() == null, "High attack did not release on landing");
        check(highHits == (dodge == Dodge.HIGH ? 0 : 1), "High contact count " + highHits);
        if (dodge == Dodge.HIGH) {
            check(player.getHealth() == hp, "Locked high strike followed the sidestep");
            return;
        }

        float afterHigh = player.getHealth();
        float lowYaw = 0;
        int warning = a.time + 1;
        for (int t = 0; t < 14; t++) {
            if (dodge == Dodge.LOW && t >= 4 && t < 12) a.dodge(lowYaw);
            a.step();
            a.phase(1, Motion.WARN_LOW);
            if (t == 0) lowYaw = flanker.lockedYaw();
            check(flanker.onGround() && flanker.getTarget() == player && flanker.lockedYaw() == lowYaw
                    && afterHigh == player.getHealth(), "Low warning followed the victim or hit early at " + t);
        }
        check(Math.abs(Mth.wrapDegrees(lowYaw - highYaw)) >= 60, "The two real bearings did not flank");
        if (dodge == Dodge.LOW) check(player.position().distanceTo(a.centre) > 1.6, "Low sidestep was blocked");
        Vec3 lowStart = flanker.position();
        int lowHits = 0;
        for (int frame = 0; frame < 8; frame++) {
            float before = player.getHealth();
            a.step();
            if (frame == 0) check(a.time == warning + 14, "Incorrect second warning duration");
            a.phase(1, Motion.LOW);
            check(flanker.lockedYaw() == lowYaw && flanker.onGround()
                    && Math.abs(flanker.getY() - lowStart.y) < .001, "Low strike lifted or retargeted");
            if (player.getHealth() < before) lowHits++;
        }
        a.step();
        a.phase(1, Motion.IDLE);
        check(flanker.position().distanceToSqr(lowStart) > 1,
                "Low attacker never moved: " + lowStart + " to " + flanker.position());
        check(lowHits == (dodge == Dodge.LOW ? 0 : 1), "Low contact count " + lowHits);
        JoblessReincarnation.LOGGER.info("Pax hunt {} highYaw={} lowYaw={} lowWarning={} lowStart={} lowHits={}",
                dodge, highYaw, lowYaw, warning, warning + 14, lowHits);
        float finalHealth = player.getHealth();
        a.until(a.time + 10);
        check(player.getHealth() == finalHealth && finalHealth > 0, "Delayed duplicate hit after recovery");
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void coyotesWarnSeparatelyThenLeapAndBiteFromTheFlank(GameTestHelper h) throws Exception {
        exercise(h, a -> sequence(a, Dodge.NONE));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sidestepAvoidsTheLockedLeap(GameTestHelper h) throws Exception {
        exercise(h, a -> sequence(a, Dodge.HIGH));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sidestepAvoidsTheLockedLowBite(GameTestHelper h) throws Exception {
        exercise(h, a -> sequence(a, Dodge.LOW));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void damagingTheWarningActorInterruptsTheWholeRound(GameTestHelper h) throws Exception {
        exercise(h, a -> {
            var wolf = a.pack.getFirst();
            float health = a.player.getHealth();
            a.until(3);
            a.phase(0, Motion.WARN_HIGH);
            float original = wolf.getHealth();
            check(wolf.hurt(a.level.damageSources().playerAttack(a.player), 2)
                    && wolf.getHealth() < original && wolf.isAlive(), "Missing interrupting damage");
            a.phase(0, Motion.HURT);
            check(wolf.getTarget() == null && a.group.brain().target() == null, "Interrupted order still held");
            while (a.time < 22) {
                a.step();
                for (var member : a.pack) {
                    var pose = member.visualPhase();
                    check(pose != Motion.WARN_HIGH && pose != Motion.HIGH && pose != Motion.WARN_LOW
                            && pose != Motion.LOW, "The aborted round still attacked at " + a.time);
                }
            }
            check(a.player.getHealth() == health, "Cancelled strike did damage");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void killingTheFounderPaysFiveXpAndPromotesTheOriginalSecond(GameTestHelper h) throws Exception {
        exercise(h, a -> {
            check(a.level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT), "Death must use ordinary loot rules");
            var alpha = a.pack.getFirst();
            var heir = a.pack.get(1);
            float size = heir.getScale(), hp = heir.getHealth(), victimHealth = a.player.getHealth();
            a.until(3);
            a.phase(0, Motion.WARN_HIGH);
            check(alpha.hurt(a.level.damageSources().playerAttack(a.player), 100)
                    && alpha.isDeadOrDying(), "Founder was not killed by the player");
            a.phase(0, Motion.DEATH);
            check(a.group.brain().leader() == 1 && heir.isAlpha() && !a.pack.get(2).isAlpha()
                    && !a.pack.get(3).isAlpha(), "The original second did not inherit command alone");
            int pelt = 0, meat = 0;
            for (var drop : a.drops()) {
                var stack = drop.getItem();
                if (stack.is(DemonSupplies.get("coyote_pelt"))) pelt += stack.getCount();
                else if (stack.is(DemonSupplies.get("raw_coyote_meat"))) meat += stack.getCount();
                else throw new AssertionError("Unexpected wild drop " + stack);
            }
            int xp = 0;
            for (var orb : a.orbs()) {
                var tag = new CompoundTag();
                orb.addAdditionalSaveData(tag);
                xp += orb.getValue() * tag.getInt("Count");
            }
            JoblessReincarnation.LOGGER.info("Pax hunt succession heir={} pelt={} meat={} XP={}",
                    heir.getUUID(), pelt, meat, xp);
            check(pelt == 1 && meat == 1 && xp == 5, "Death produced pelt/meat/xp " + pelt + "/" + meat + "/" + xp);
            a.step(); // Consume cancellation of the founder's live order.
            for (int t = 0; t < 40; t++) {
                a.step();
                a.phase(1, Motion.HOWL);
                check(a.player.getHealth() == victimHealth, "Attack during regroup");
            }
            a.step();
            check(heir.visualPhase() != Motion.HOWL && heir.getScale() == size && heir.getHealth() == hp,
                    "Howl never ended or changed the successor's size/health");
            var remaining = a.level.getEntitiesOfClass(PaxCoyoteEntity.class, a.area, Entity::isAlive);
            check(remaining.size() == 3 && remaining.containsAll(a.pack.subList(1, 4)), "Death spawned a replacement");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void separatedChiefDoesNotFreezeTheRemainingThree(GameTestHelper h) throws Exception {
        exercise(h, a -> {
            var founder = a.pack.getFirst();
            var next = a.pack.get(1);
            check(Math.abs(founder.getPickRadius() - .33) < 1E-5 && Math.abs(next.getPickRadius() - .30) < 1E-5,
                    "Selection margin follows scale, independently of walking clearance");
            founder.setNoAi(true);
            float hp = a.player.getHealth();
            a.until(0);
            a.phase(1,Motion.WARN_HIGH);
            check(a.group.brain().leader()==0 && founder.isAlpha() && !next.isAlpha()
                    && a.group.brain().deadMask()==0 && next.getTarget()==a.player, "Spot without succession");
            a.until(14);
            a.phase(1,Motion.HIGH);
            a.until(23);
            check(a.player.getHealth() < hp && a.group.brain().deadMask()==0 && a.group.brain().leader()==0,
                    "A temporarily absent leader cannot deactivate the three live attackers");
            founder.setNoAi(false);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void anotherWolfOutOfRangeDoesNotCancelACommittedLeap(GameTestHelper h) throws Exception {
        exercise(h, a -> {
            var junior = a.pack.get(3);
            var initial = a.player.getHealth();
            a.until(4);
            junior.setPos(a.centre.add(0,-10,0));
            // Do not apply gravity to the separated actor in the test harness.
            junior.setNoGravity(true);
            junior.setDeltaMovement(Vec3.ZERO);
            var lead = a.pack.getFirst();
            for (int t=5;t<=22;++t) {
                a.group.hunt().advance(a.level,a.group,a.start+t);
                for (int i=0;i<3;i++) a.pack.get(i).travel(Vec3.ZERO);
                if (t==14) a.phase(0,Motion.HIGH);
            }
            check(a.player.getHealth()<initial && lead.isAlpha() && a.group.brain().deadMask()==0,
                    "A ten-block fall elsewhere does not cancel the attack");
            check(junior.getTarget()==null, "A separated member cannot attack remotely");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void orbitStrideAndAggressionHaveStableThresholds(GameTestHelper h) throws Exception {
        check(!CoyoteHunt.runFor(2.5*2.5,false) && CoyoteHunt.runFor(6.26,false)
                && CoyoteHunt.runFor(1.01,true) && !CoyoteHunt.runFor(1,true), "Run and walk thresholds");
        exercise(h, a -> {
            var hunt = a.group.hunt();
            check(!CoyoteHunt.inRange(a.root,a.centre.add(27,0,0),false)
                    && CoyoteHunt.inRange(a.root,a.centre.add(40,0,0),true)
                    && !CoyoteHunt.inRange(a.root,a.centre.add(40.01,0,0),true)
                    && !CoyoteHunt.inRange(a.root,a.centre.add(0,8,0),true), "Expanded leash only on ground");
            a.step();
            var other = a.pack.get(3);
            check(other.hurt(a.level.damageSources().playerAttack(a.player), 1)
                    && hunt.alerted(), "A surviving pack mate shares its attacker");
            hunt.advance(a.level,a.group,a.start+199);
            check(hunt.alerted(), "Last alert tick was lost");
            hunt.struck(a.level,a.player,a.start+199);
            hunt.advance(a.level,a.group,a.start+398);
            check(hunt.alerted(), "A hit should extend the alarm");
            hunt.advance(a.level,a.group,a.start+399);
            check(!hunt.alerted(), "Retaliation must expire at 200 ticks");
            Vec3 pad = other.den(a.root);
            Vec3 stroll = other.idleGoal(pad,a.start+400);
            check(stroll.distanceTo(pad) >= 1.499 && stroll.distanceTo(pad) <= 5.001
                    && stroll.equals(other.idleGoal(pad,a.start+539))
                    && !stroll.equals(other.idleGoal(pad,a.start+581)), "Wandering kept a frozen formation");
        });
    }

    private CoyoteHuntGameTests() {}
}
