package dev.joblessreincarnation.encounter;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantEntity.Motion;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Exercise actual targeting, visibility, collision, damage, interrupted clocks and saves.
 * GameTestServer creates a flat world. A small physical pad supplies the two terrain predicates
 * for this suite only. Admission to the island is tested separately, never inferred from a hit here.
 */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoneTreantCombatGameTests {
    private static final String BATCH = "stoneTreantCombat00";

    private static final class Pad implements AutoCloseable, StoneTreantEntity.Site {
        final GameTestHelper h;
        final ServerLevel level;
        final StoneTreantParty party;
        final BlockPos anchor;
        final Vec3 center;
        final StoneTreantEntity tree;
        final long start;
        final List<BlockPos> placed = new ArrayList<>();
        int age = -1;

        Pad(GameTestHelper h) throws Exception {
            this.h = h;
            level = h.getLevel();
            party = new StoneTreantParty(h);
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
            anchor = new BlockPos(chunk.getMinBlockX() + 7, level.getMaxBuildHeight() - 20, chunk.getMinBlockZ() + 7);
            center = anchor.getBottomCenter();
            start = level.getGameTime();
            tree = Objects.requireNonNull(ModContent.STONE_TREANT.get().create(level));
        }

        void install() {
            h.assertTrue(level.getDifficulty() == Difficulty.NORMAL, "Expected a normal-difficulty test server");
            h.assertTrue(NpcLoadedChunks.ready(level, new AABB(anchor).inflate(4)), "All pad queries must be hot");
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) stone(anchor.offset(x, -1, z));
            tree.moveTo(center);
            tree.setOnGround(true);
            tree.setNoGravity(true);
            h.assertTrue(level.addFreshEntity(tree), "Index one real treant");
        }

        void stone(BlockPos pos) {
            h.assertTrue(level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null,
                    "Use only an empty fixture cell");
            placed.add(pos);
            h.assertTrue(level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2), "Place test stone");
        }

        @Override public boolean clear(ServerLevel world, BlockPos root, StoneTreantEntity actor) {
            return stable(world, root) && actor == tree
                    && world.noCollision(actor, AABB.ofSize(center.add(0, 1.5, 0), 2, 3, 2));
        }

        @Override public boolean stable(ServerLevel world, BlockPos root) {
            return world == level && anchor.equals(root) && world.getBlockState(root.below()).is(Blocks.STONE)
                    && world.getBlockState(root).isAir();
        }

        ServerPlayer player(double x, double z) throws Exception {
            var player = party.add(center.add(x, 0, z));
            h.assertTrue(StoneTreantSpawns.traveler(player), "Real survival actor must meet all online rules");
            return player;
        }

        void to(int end) {
            while (age < end) tree.advance(start + ++age, this);
        }

        void check(int end, Motion motion, int since) {
            to(end);
            h.assertTrue(tree.visualPhase() == motion && tree.motionStartTick() == start + since,
                    "At " + end + " expected " + motion + " since " + since + ", got "
                    + tree.visualPhase() + " since " + (tree.motionStartTick() - start));
        }

        @Override public void close() {
            try {
                tree.discard();
            } finally {
                try {
                    party.close();
                } finally {
                    for (var pos : placed) if (level.getBlockState(pos).is(Blocks.STONE))
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void disguiseOnlyAffectsClientEnemyHintsWhileDormant(GameTestHelper h) throws Exception {
        for (var phase : Motion.values()) {
            h.assertTrue(StoneTreantEntity.concealed(true, phase) == (phase == Motion.DORMANT),
                    "The enemy hint must resume on the first quake tick");
            h.assertFalse(StoneTreantEntity.concealed(false, phase), "The server retains enemy selection");
        }
        try (var f = new Pad(h)) {
            f.install();
            var player = f.player(0, 2.4);
            var mob = f.tree;
            h.assertTrue(mob.visualPhase() == Motion.DORMANT && mob.isPickable()
                    && mob.canBeSeenAsEnemy() && player.canAttack(mob), "The first hit still targets a real monster");
            float before = mob.getHealth();
            h.assertTrue(mob.hurt(player.damageSources().playerAttack(player), 1) && mob.getHealth() < before,
                    "Concealment is cosmetic and cannot absorb a surprise hit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantOneContactForTheCommittedPlayerOnly(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            var first = f.player(0, 2.5);
            var other = f.player(.6, 2.9);
            float hp = first.getHealth(), before = other.getHealth();
            var t = f.tree;
            f.check(0, Motion.QUAKE, 0);
            h.assertTrue(t.getTarget() == first && Math.abs(t.lockedYaw()) < .001, "Closest player due south");
            f.check(11, Motion.QUAKE, 0);
            h.assertTrue(t.getBbWidth() == 1.35F && t.getBbHeight() == 1.10F, "Keep the low warning body");
            f.check(12, Motion.UNFOLD, 12);
            h.assertTrue(t.getBbWidth() == 1.80F && t.getBbHeight() == 2.65F, "Unfold body after clearance");
            h.assertTrue(t.getBoundingBoxForCulling().contains(f.center.add(0, 1, 3.22)), "Retain the far branch");
            f.check(19, Motion.UNFOLD, 12);
            f.check(20, Motion.STRIKE, 20);
            f.check(22, Motion.STRIKE, 20);
            h.assertTrue(first.getHealth() == hp && other.getHealth() == before, "No warning damage");
            f.check(23, Motion.STRIKE, 20);
            float after = first.getHealth();
            h.assertTrue(after < hp && after > 0 && other.getHealth() == before, "One real hit on the locked target");
            t.advance(f.start + 23, f);
            f.check(27, Motion.STRIKE, 20);
            f.check(28, Motion.RECOVER, 28);
            f.check(47, Motion.RECOVER, 28);
            f.check(48, Motion.DORMANT, 48);
            h.assertTrue(t.getTarget() == null && t.getBbHeight() == 1.10F && first.getHealth() == after
                    && other.getHealth() == before, "No repeat hit even without any immunity frames");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantSideStepRidgeAndSolidWallDodgeWithoutRedirect(GameTestHelper h) throws Exception {
        for (int mode = 0; mode < 4; mode++) try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 2.5);
            var other = f.player(.3, 2.9);
            float hp = victim.getHealth(), safe = other.getHealth();
            f.check(22, Motion.STRIKE, 20);
            h.assertTrue(f.tree.clearStrike(f.level, victim), "The original swing can reach");
            switch (mode) {
                case 0 -> victim.moveTo(f.center.add(1.75, 0, 2));
                case 1 -> victim.moveTo(f.center.add(0, 1, 2.5));
                case 2 -> f.stone(f.anchor.south(2));
                default -> victim.moveTo(f.center.add(0, 0, 3.8));
            }
            h.assertFalse(f.tree.clearStrike(f.level, victim), "Dodge or shield must deny contact " + mode);
            f.to(23);
            victim.moveTo(f.center.add(0, 0, 2.5));
            f.to(48);
            h.assertTrue(hp == victim.getHealth() && other.getHealth() == safe && Math.abs(f.tree.lockedYaw()) < .001,
                    "No retargeting, correction turn or late hit " + mode);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void noRepeatedShakingWhenTheBranchCannotClearTheTrail(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            var player = f.player(0, 1.9);
            float hp = player.getHealth();
            // Face west first. The candidate is south, not in the last cosmetic idle direction.
            f.tree.setYRot(90);
            var wall = f.anchor.south(3);
            f.stone(wall);
            f.to(105);
            h.assertTrue(f.tree.getTarget() == null && f.tree.visualPhase() == Motion.DORMANT
                    && f.tree.motionStartTick() == 0 && player.getHealth() == hp, "No false warning behind a slab");
            player.moveTo(f.center.add(-2.7, 0, 0));
            f.check(110, Motion.QUAKE, 110);
            h.assertTrue(Math.abs(f.tree.lockedYaw() - 90) < .001, "Start on the first clear heading");
            f.check(133, Motion.STRIKE, 130);
            h.assertTrue(player.getHealth() < hp, "Normal strike once the target has moved into reach");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantNarrowImpactAndTipClearance(GameTestHelper h) throws Exception {
        for (double offset : new double[]{.69, .74, -.69, -.74}) try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 3);
            float hp = victim.getHealth();
            f.check(22, Motion.STRIKE, 20);
            victim.moveTo(f.center.add(offset, 0, 3));
            f.to(23);
            h.assertTrue((victim.getHealth() < hp) == (Math.abs(offset) < .71),
                    "The locked strike must miss just beyond the visible branch and player half-width " + offset);
        }
        for (int age : new int[]{10, 18, 22}) try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 1.8);
            float hp = victim.getHealth();
            f.to(age);
            // A low obstacle at the far tip leaves the direct ray to the victim clear.
            var obstacle = f.anchor.south(3);
            f.stone(obstacle);
            f.level.setBlock(obstacle, Blocks.STONE_SLAB.defaultBlockState(), 2);
            try {
                h.assertTrue(f.tree.hasLineOfSight(victim), "Slab is behind the victim");
                f.to(24);
                h.assertTrue(hp == victim.getHealth(), "No contact through a low obstacle at " + age);
                if (age < 20) h.assertTrue(f.tree.visualPhase() == Motion.DORMANT, "Suppress obstructed windup");
            } finally {
                f.level.setBlock(obstacle, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantWarningOnlyOnceAtRangeAndNeverAgainstNpc(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            var pig = Objects.requireNonNull(EntityType.PIG.create(f.level));
            try {
                pig.moveTo(f.center.add(2.5, 0, 0));
                h.assertTrue(f.level.addFreshEntity(pig), "Index a non-player");
                f.to(10);
                h.assertTrue(f.tree.visualPhase() == Motion.DORMANT && f.tree.getTarget() == null, "Ignore animals");
                var person = f.player(-5.75, 0);
                float hp = person.getHealth(), pigHp = pig.getHealth();
                f.check(15, Motion.QUAKE, 15);
                h.assertTrue(Math.abs(f.tree.lockedYaw() - 90) < .001, "Negative X is west");
                f.check(63, Motion.DORMANT, 63);
                f.check(152, Motion.DORMANT, 63);
                h.assertTrue(person.getHealth() == hp && pig.getHealth() == pigHp, "Distant travelers stay safe");
                person.moveTo(f.center.add(-2.5, 0, 0));
                f.check(154, Motion.QUAKE, 154);
            } finally {
                pig.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantLosesCommitOnTargetChangeBlockedSiteOrMissingTicks(GameTestHelper h) throws Exception {
        for (int mode = 0; mode < 5; mode++) try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 2.4);
            var other = f.player(0, 3);
            float hp = victim.getHealth(), before = other.getHealth();
            f.check(0, Motion.QUAKE, 0);
            if (mode == 0) {
                f.stone(f.anchor.east().above(2));
                f.check(12, Motion.DORMANT, 12);
            } else if (mode == 1) {
                f.to(22);
                f.tree.setTarget(other);
                f.tree.setTarget(victim);
                f.check(23, Motion.RECOVER, 23);
            } else if (mode == 2) {
                f.to(20);
                f.age = 22;
                f.check(23, Motion.DORMANT, 23);
            } else if (mode == 3) {
                f.to(22);
                victim.getAbilities().invulnerable = true;
                f.check(23, Motion.RECOVER, 23);
            } else {
                f.to(22);
                f.level.setBlock(f.anchor.below(), Blocks.AIR.defaultBlockState(), 2);
                f.to(23);
                f.level.setBlock(f.anchor.below(), Blocks.STONE.defaultBlockState(), 2);
            }
            f.to(29);
            h.assertTrue(victim.getHealth() == hp && other.getHealth() == before, "Cancelled contact " + mode);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantSaveRestartsFromStoneAtTheOriginalRoot(GameTestHelper h) throws Exception {
        for (int age : new int[]{2, 22, 23, 28}) try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 2.5);
            f.to(age);
            float hp = victim.getHealth();
            var data = new CompoundTag();
            h.assertTrue(f.tree.save(data) && data.getLong("JrTreantRoot") == f.anchor.asLong(), "Remember root");
            f.tree.discard();
            var restored = Objects.requireNonNull(ModContent.STONE_TREANT.get().create(f.level));
            try {
                restored.load(data);
                h.assertTrue(restored.visualPhase() == Motion.DORMANT && restored.getTarget() == null
                        && restored.getBbHeight() == 1.10F && restored.position().equals(f.center), "Fresh reload");
                for (int i = 0; i < 20; i++) restored.advance(f.start + i, f);
                h.assertTrue(restored.visualPhase() == Motion.DORMANT && victim.getHealth() == hp,
                        "No pre-save hit or recovery callback after reload at " + age);
            } finally {
                restored.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantForcedDisplacementCancelsAndOnlyReturnsToClearRoot(GameTestHelper h) throws Exception {
        for (boolean blocked : new boolean[]{true, false}) try (var f = new Pad(h)) {
            f.install();
            var tree = f.tree;
            var victim = f.player(0, 2.5);
            float hp = victim.getHealth();
            h.assertTrue(!tree.isPushable() && !tree.isPushedByFluid(net.neoforged.neoforge.common.NeoForgeMod.WATER_TYPE.value())
                    && tree.getPistonPushReaction() == PushReaction.IGNORE
                    && tree.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE) == 1, "Root push rules");
            f.check(22, Motion.STRIKE, 20);
            tree.setPos(f.center.add(1.75, 0, 0));
            tree.setOnGround(true);
            f.check(23, Motion.DORMANT, 23);
            if (blocked) f.stone(f.anchor);
            f.to(32);
            if (blocked) {
                h.assertTrue(!tree.isRemoved() && !tree.position().equals(f.center), "Cannot return through a block");
                var box = new AABB(f.anchor).inflate(3);
                var prior = f.level.getEntitiesOfClass(ItemEntity.class, box);
                f.to(122);
                h.assertTrue(tree.isRemoved() && f.level.getEntitiesOfClass(ItemEntity.class, box).equals(prior),
                        "No abandoned natural spawn or free loot after displacement");
            } else {
                h.assertTrue(tree.position().equals(f.center) && tree.getTarget() == null, "Re-root at the original site only");
                f.check(51, Motion.DORMANT, 23);
                f.check(52, Motion.QUAKE, 52);
            }
            h.assertTrue(victim.getHealth() == hp, "A dislodged branch cannot finish the prior hit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantNeedsActualDamageToCancelTheSwing(GameTestHelper h) throws Exception {
        try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 2.5);
            f.check(22, Motion.STRIKE, 20);
            float hp = f.tree.getHealth(), playerHp = victim.getHealth();
            var snowball = Objects.requireNonNull(EntityType.SNOWBALL.create(f.level));
            f.tree.hurt(f.level.damageSources().thrown(snowball, victim), 0);
            h.assertTrue(f.tree.getHealth() == hp && f.tree.visualPhase() == Motion.STRIKE,
                    "A zero-damage projectile is not a free interrupt");
            f.check(23, Motion.STRIKE, 20);
            h.assertTrue(victim.getHealth() < playerHp, "Snowball did not cancel contact");
        }
        try (var f = new Pad(h)) {
            f.install();
            var victim = f.player(0, 2.5);
            float hp = victim.getHealth();
            f.check(22, Motion.STRIKE, 20);
            h.assertTrue(f.tree.hurt(f.level.damageSources().playerAttack(victim), 2)
                    && f.tree.visualPhase() == Motion.HURT && f.tree.getTarget() == null, "A real hit interrupts");
            f.to(30);
            h.assertTrue(victim.getHealth() == hp && f.tree.visualPhase() == Motion.DORMANT, "No strike after hit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void treantFanRespectsContactHeightAndAllYawSigns(GameTestHelper h) {
        var feet = new Vec3(-42.5, 86, 23.5);
        for (float yaw : new float[]{0, 45, 90, 135, 180, -90, -45, -135}) {
            var forward = Vec3.directionFromRotation(0, yaw);
            var side = new Vec3(forward.z, 0, -forward.x);
            var middle = feet.add(forward.scale(3)).add(0, .9, 0);
            var aligned = AABB.ofSize(middle, .6, 1.8, .6);
            h.assertTrue(StoneTreantEntity.inFan(feet, yaw, aligned), "Tip at three " + yaw);
            for (var dodge : List.of(forward.scale(1), forward.scale(-5), side.scale(1.6), side.scale(-1.6),
                    new Vec3(0, 1, 0), new Vec3(0, -2, 0))) {
                h.assertFalse(StoneTreantEntity.inFan(feet, yaw, aligned.move(dodge)), "Outside " + yaw + " " + dodge);
            }
        }
        h.succeed();
    }
}
