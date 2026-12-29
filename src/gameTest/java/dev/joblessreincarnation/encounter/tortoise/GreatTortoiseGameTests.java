package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.encounter.tortoise.GreatTortoiseEntity.Motion;
import dev.joblessreincarnation.registry.ModContent;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GreatTortoiseGameTests {
    private static BlockPos centre(GameTestHelper h) {
        var chunk = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        return new BlockPos(chunk.getMinBlockX() + 8, h.getLevel().getMaxBuildHeight() - 30, chunk.getMinBlockZ() + 8);
    }

    private static GreatTortoiseEntity create(GameTestHelper h, boolean adult) {
        var mob = Objects.requireNonNull(ModContent.GREAT_TORTOISE.get().create(h.getLevel()));
        mob.moveTo(centre(h).getBottomCenter(), 0, 0);
        if (adult) {
            mob.size(true);
            mob.setHealth(mob.getMaxHealth());
        }
        return mob;
    }

    @GameTest(template = "empty")
    public static void greatTortoiseReloadKeepsIdentityAndUsesTheNewBudget(GameTestHelper h) {
        var roster = ModContent.GREAT_TORTOISE.get();
        for (boolean adult : new boolean[]{false, true}) {
            var original = create(h, adult);
            var data = new CompoundTag();
            h.assertTrue(original.save(data) && data.getString("id").equals("jobless_reincarnation:great_tortoise"),
                    "Stable entity id for existing tortoises");
            var old = new CompoundTag();
            old.putLong("home", centre(h).west(4).asLong());
            old.putBoolean("adult", adult);
            data.put("JrGreatTortoise", old);
            data.putString("neoforge:spawn_type", "NATURAL");
            var entity = EntityType.create(data, h.getLevel()).orElseThrow();
            h.assertTrue(entity instanceof GreatTortoiseEntity && entity.getType() == roster
                    && entity.getUUID().equals(original.getUUID()), "Old typed save must retain its UUID and entity type");
            var loaded = (GreatTortoiseEntity) entity;
            h.assertTrue(loaded.isAdultSize() == adult && loaded.origin().equals(centre(h).west(4))
                    && loaded.getSpawnType() == net.minecraft.world.entity.MobSpawnType.NATURAL,
                    "Size, position of birth and spawn type must survive an unchanged tag");
            h.assertTrue(loaded.getClassification(true) == roster.getCategory()
                    && loaded.getClassification(false) == roster.getCategory()
                    && roster.getCategory() != net.minecraft.world.entity.MobCategory.CREATURE,
                    "New spawns and loaded animals debit the same independent category");
        }
        h.succeed();
    }

    private static TortoiseHead head(GreatTortoiseEntity mob) { return (TortoiseHead) mob.getParts()[0]; }
    private static boolean close(double a, double b) { return Math.abs(a - b) < .0001; }

    @GameTest(template="empty",batch="tortoiseSteering")
    public static void slowTurnsClampAndUseTheShortArc(GameTestHelper h) {
        for (boolean adult : new boolean[]{true,false}) {
            float limit = adult ? .9f : 1.2f;
            float yaw = 0;
            for (int tick=0;tick<205;tick++) {
                float newYaw = TortoiseWalk.turn(yaw,180,adult);
                h.assertTrue(Math.abs(newYaw-yaw) <= limit+.0001F,"Too fast for foot arc");
                yaw = newYaw;
            }
            h.assertTrue(close(Math.abs(yaw),180) && TortoiseWalk.turn(179,-179,adult) > 179
                    && TortoiseWalk.turn(-179,179,adult)<-179, "Bad turn at wrap");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseUsesOneScaledTrackedBeak(GameTestHelper h) {
        for (boolean adult : new boolean[]{false, true}) {
            var mob = create(h, adult);
            var part = head(mob);
            double scale = adult ? 1 : .6;
            h.assertTrue(mob.isAdultSize() == adult && close(mob.getScale(), scale)
                    && close(mob.getBbWidth(), 4 * scale) && close(mob.getBbHeight(), 2.7 * scale)
                    && mob.getMaxHealth() == (adult ? 80 : 40), "Common and adult physical scales");
            h.assertTrue(mob.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) == 1
                    && mob.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE) == 1, "Both resistance paths");
            h.assertTrue(mob.isMultipartEntity() && mob.getParts().length == 1 && head(mob) == part
                    && part.is(mob) && part.getParent() == mob && !part.shouldBeSaved(), "Only one persistent proxy");
            h.assertTrue(part.getId() == mob.getId() + 1 && part.isPickable() && part.canBeHitByProjectile()
                    && close(part.getBoundingBox().maxZ - mob.getZ(), 3.618773 * scale), "Resting southern beak");
            var feet = mob.position();
            h.assertTrue(close(TortoiseHead.bounds(feet, 0, mob.getScale(), Motion.WALK, 0).maxZ - feet.z, 3.606 * scale)
                    && close(TortoiseHead.bounds(feet, 0, mob.getScale(), Motion.PEEK, 10).maxZ - feet.z, 2.259 * scale)
                    && TortoiseHead.bounds(feet, 0, mob.getScale(), Motion.PEEK, 11).maxZ - feet.z > 2.264 * scale
                    && close(TortoiseHead.bounds(feet, 0, mob.getScale(), Motion.PEEK, 18).maxZ - feet.z, 3.047412 * scale),
                    "Stride and exposed PEEK geometry");
            mob.setId(mob.getId() + 1000);
            mob.moveTo(mob.position().add(1, 0, 0), 90, 0);
            h.assertTrue(part.getId() == mob.getId() + 1 && close(mob.getX() - part.getBoundingBox().minX, 3.618773 * scale),
                    "Changing ID or turning west moves the same part");
            mob.knockback(1, 1, 0);
            h.assertTrue(mob.getDeltaMovement().horizontalDistanceSqr() == 0, "Knockback moved the grazer");
            h.assertTrue(close(TortoiseWalk.stepLength(adult) * 48, adult ? 1.2 : .72), "07 stride length");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "greatTortoisePick")
    public static void tortoiseBeakOutsideBodyReceivesDirectPlayerDamage(GameTestHelper h) {
        var mob = create(h, true);
        var part = head(mob);
        ServerLevel level = h.getLevel();
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(mob.position().add(0, 0, 5));
            player.moveTo(mob.position().add(0, 0, 5), 180, 0);
            try {
                h.assertTrue(level.addFreshEntity(mob) && level.getPartEntities().contains(part), "Tracked head");
                Vec3 eye = player.getEyePosition();
                Vec3 end = mob.position().add(0, 1, 2.25);
                var hit = ProjectileUtil.getEntityHitResult(player, eye, end, new AABB(eye, end).inflate(.2),
                        e -> e.isPickable() && e.is(mob), 9);
                h.assertTrue(hit != null && hit.getEntity() == part && !mob.getBoundingBox().intersects(new AABB(eye, end)),
                        "Three-block melee ray reaches the beak outside the torso");
                var source = level.damageSources().playerAttack(player);
                h.assertTrue(part.hurt(source, 8) && close(mob.getHealth(), 72)
                        && mob.getLastHurtByMob() == player, "Damage must be credited to the player on the parent");
                h.assertTrue(!mob.hurt(source, 48) && close(mob.getHealth(), 72), "Same swing cannot damage the body twice");
                h.assertTrue(mob.visualPhase() == Motion.RETRACT && !part.isPickable() && !part.isAttackable()
                        && !part.canBeHitByProjectile() && !part.hurt(source, 100), "A retracted part cannot be hit");
                mob.setTarget(player);
                h.assertTrue(mob.getTarget() == null && !mob.doHurtTarget(player), "Never retaliate");
            } finally {
                mob.discard();
            }
        });
        h.assertTrue(!level.getPartEntities().contains(part) && !part.isPickable(), "Head detached with parent");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void tortoiseBodyDirectionLightningExplosionAndReload(GameTestHelper h) {
        var level = h.getLevel();
        LivingEntity attacker = Objects.requireNonNull(EntityType.ZOMBIE.create(level));
        var front = create(h, false);
        attacker.moveTo(front.position().add(0, 0, 4));
        var source = level.damageSources().mobAttack(attacker);
        h.assertTrue(front.hurt(source, 8) && close(front.getHealth(), 32), "Front body receives full damage");
        var rear = create(h, true);
        attacker.moveTo(rear.position().add(0, 0, -4));
        h.assertTrue(rear.hurt(source, 8) && close(rear.getHealth(), 78), "Side and rear shell stop 75 percent");
        var saved = new CompoundTag();
        rear.saveWithoutId(saved);
        var loaded = create(h, false);
        loaded.load(saved);
        h.assertTrue(loaded.isAdultSize() && close(loaded.getHealth(), 78) && close(loaded.getBbWidth(), 4)
                && loaded.visualPhase() == Motion.RETRACT && !head(loaded).isPickable()
                && loaded.motionStartTick() == rear.motionStartTick(), "Reload preserves size, lost health and defence");
        var lightning = create(h, false);
        var bolt = Objects.requireNonNull(EntityType.LIGHTNING_BOLT.create(level));
        head(lightning).thunderHit(level, bolt);
        var strike = level.damageSources().lightningBolt();
        h.assertTrue(!head(lightning).hurt(strike, 8) && close(lightning.getHealth(), 40)
                && lightning.hurt(strike, 8) && close(lightning.getHealth(), 38), "Originless lightning, body only");
        var blast = create(h, false);
        var explosion = level.damageSources().explosion(attacker, attacker);
        h.assertTrue(!head(blast).hurt(explosion, 8) && blast.hurt(explosion, 8) && close(blast.getHealth(), 38),
                "Rear explosion, body only");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "greatTortoiseFooting")
    public static void tortoiseChecksTheWholeSweepBeforeMoving(GameTestHelper h) {
        var level = h.getLevel();
        var mob = create(h, true);
        var origin = centre(h);
        var support = origin.below();
        var step = new Vec3(0, 0, 1);
        TortoiseWalk.Column open = (world, pos, adult) -> adult;
        var floor = new java.util.ArrayList<BlockPos>();
        try {
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                BlockPos tile = support.offset(x, 0, z);
                h.assertTrue(level.isEmptyBlock(tile), "Test pad requires air");
                floor.add(tile);
                level.setBlock(tile, Blocks.STONE.defaultBlockState(), 2);
            }
            h.assertTrue(TortoiseWalk.clear(level, mob, origin, step, 0, open), "Flat pad");
            h.assertTrue(!TortoiseWalk.clear(level, mob, origin, step, 0,
                    (world, pos, adult) -> !pos.equals(origin.offset(2, 0, 3))), "Protected outer column");
            h.assertTrue(!TortoiseWalk.clear(level, mob, origin.offset(0, 0, -24), step, 0, open), "Home leash");
            level.setBlock(support.offset(-2, 0, 3), Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(!TortoiseWalk.clear(level, mob, origin, step, 0, open), "Unsupported front corner");
        } finally {
            for (var tile : floor) level.setBlock(tile, Blocks.AIR.defaultBlockState(), 2);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 370, batch = "greatTortoiseRecovery")
    public static void tortoisePeeksKeepsParentCooldownAndRecovers(GameTestHelper h) {
        var level = h.getLevel();
        var mob = create(h, true);
        mob.setNoAi(true);
        mob.setNoGravity(true);
        mob.setPersistenceRequired();
        var part = head(mob);
        var attacker = Objects.requireNonNull(EntityType.ZOMBIE.create(level));
        attacker.moveTo(mob.position().add(0, 0, 4));
        var source = level.damageSources().mobAttack(attacker);
        h.assertTrue(level.addFreshEntity(mob) && mob.hurt(source, 4), "Initial attack");
        h.runAfterDelay(14, () -> h.assertTrue(mob.visualPhase() == Motion.CLOSED && !part.isPickable(), "Closed"));
        h.runAfterDelay(113, () -> h.assertTrue(mob.visualPhase() == Motion.PEEK && !part.isPickable()
                && !part.hurt(source, 8), "Head still behind the shell lip"));
        h.runAfterDelay(130, () -> {
            h.assertTrue(mob.visualPhase() == Motion.PEEK && part.isPickable()
                    && close(part.getBoundingBox().maxZ - mob.getZ(), 3.067), "Peek exposes the shorter beak");
            h.assertTrue(part.hurt(source, 4) && close(mob.getHealth(), 72), "First head strike");
        });
        h.runAfterDelay(132, () -> {
            int old = mob.invulnerableTime;
            h.assertTrue(old > 10 && part.invulnerableTime == old && !part.hurt(source, 4), "Normal cooldown applies");
            part.invulnerableTime = 0; // Simulate only the public target field EF lowers for the next strike.
            h.assertTrue(part.hurt(source, 4) && close(mob.getHealth(), 68) && mob.invulnerableTime == old
                    && part.invulnerableTime == old, "Lend and restore, do not permanently clear the parent");
            h.assertTrue(!mob.hurt(source, 20) && close(mob.getHealth(), 68) && mob.visualPhase() == Motion.PEEK,
                    "No second body callback, no shortened peek");
        });
        h.runAfterDelay(149, () -> h.assertTrue(mob.visualPhase() == Motion.PEEK, "Forty-tick exposure"));
        h.runAfterDelay(152, () -> h.assertTrue(mob.visualPhase() == Motion.RETRACT, "Withdraw after exposure"));
        h.runAfterDelay(335, () -> {
            try {
                h.assertTrue(mob.headExposed() && mob.visualPhase() == Motion.IDLE,
                        "After ten seconds a no-AI test actor is exposed and ready to leave");
            } finally {
                mob.discard();
            }
            h.succeed();
        });
    }
}
