package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RikarisuGuard;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real sentry types on the isolated test server. No gate, story admission or player save is required. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RikarisuImmunityGameTests {
    @GameTest(template = "empty", batch = "rikarisuMagic")
    public static void onlySentriesRejectControlSplashAndContactEffects(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = centre(h);
        try (var party = new StoneTreantParty(h)) {
            var p = party.add(at.add(0, 0, -3));
            p.setYRot(0);
            p.setXRot(0);
            for (var type : List.of(ModContent.RIKARISU_GUARD_SNAKE.get(), ModContent.RIKARISU_GUARD_BOAR.get())) {
                var guard = Objects.requireNonNull(type.create(level));
                var cow = Objects.requireNonNull(EntityType.COW.create(level));
                var water = new WaterBolt(level, p);
                var fire = new FireBallProjectile(level, p);
                try {
                    guard.stand(at, p.blockPosition());
                    cow.setCustomName(guard.getName().copy());
                    cow.moveTo(at.add(1.25, 0, 0));
                    h.assertTrue(level.addFreshEntity(guard) && level.addFreshEntity(cow), "Two live targets");
                    h.assertTrue(AirBurstSpell.inPulse(p, guard) && !AirBurstSpell.eligible(p, guard)
                            && !MireTargets.eligible(p, guard) && !IcicleFields.eligible(p, guard)
                            && !ControlSpellTargets.canAffect(p, guard) && !AttackSpellImpact.canAffect(p, guard),
                            "A sentry in the wind cone must be excluded from control and splash");
                    h.assertTrue(!ControlSpellTargets.permitted(null, guard)
                            && AttackSpellImpact.directLivingTarget(water, guard) == null
                            && AttackSpellImpact.directLivingTarget(fire, guard) == null,
                            "Direct hits and ownerless effects must not act on the sentry");
                    IcicleWet.splash(guard, p);
                    AttackSpellImpact.applyDebuff(p, guard, SpellCatalog.WATER_BOLT, 2);
                    AttackSpellImpact.applyDebuff(p, guard, SpellCatalog.FIRE_BALL, 2);
                    unaffected(h, guard, at, guard.getMaxHealth());

                    h.assertTrue(AirBurstSpell.eligible(p, cow) && MireTargets.eligible(p, cow)
                            && IcicleFields.eligible(p, cow) && AttackSpellImpact.canAffect(p, cow)
                            && AttackSpellImpact.directLivingTarget(water, cow) == cow
                            && AttackSpellImpact.directLivingTarget(fire, cow) == cow,
                            "Same-name ordinary creatures keep the original targeting rules");
                    var pulse = AirBurstSpell.targets(p);
                    h.assertTrue(pulse.contains(cow) && !pulse.contains(guard), "The same wind cone selects only the cow");
                    IcicleWet.splash(cow, p);
                    h.assertTrue(IcicleWet.contact(cow, p.getUUID()), "Ordinary water contact still works");
                    float before = cow.getHealth();
                    fire.setFormStage(2);
                    impact(h, guard, fire);
                    h.assertTrue(cow.getHealth() < before, "A guard impact still splashes the adjacent creature");
                    unaffected(h, guard, at, guard.getMaxHealth());
                } finally {
                    water.discard();
                    fire.discard();
                    cow.discard();
                    guard.discard();
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rikarisuImpacts")
    public static void physicalImpactsDoNotIgniteDebuffOrDisplaceEitherGuard(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var at = centre(h);
        try (var party = new StoneTreantParty(h)) {
            var p = party.add(at.add(0, 0, -3));
            for (var type : List.of(ModContent.RIKARISU_GUARD_SNAKE.get(), ModContent.RIKARISU_GUARD_BOAR.get())) {
                var guard = Objects.requireNonNull(type.create(level));
                try {
                    guard.stand(at, p.blockPosition());
                    h.assertTrue(level.addFreshEntity(guard), "Live physical sentry");
                    float health = guard.getHealth();
                    var ordinary = new FireBallProjectile(level, p);
                    ordinary.setPower(7F, 5);
                    impact(h, guard, ordinary);
                    unaffected(h, guard, at, health);
                    var mastered = new FireBallProjectile(level, p);
                    mastered.setFormStage(2);
                    impact(h, guard, mastered);
                    unaffected(h, guard, at, health);
                    var stone = new StoneCannonProjectile(level, p);
                    stone.setPower(8F, 1);
                    impact(h, guard, stone);
                    unaffected(h, guard, at, health);
                    var water = new WaterBolt(level, p);
                    water.setFormStage(2);
                    impact(h, guard, water);
                    unaffected(h, guard, at, health);
                } finally {
                    guard.discard();
                }
            }
        }
        h.succeed();
    }

    private static Vec3 centre(GameTestHelper h) {
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var feet = chunk.getMiddleBlockPosition(h.getLevel().getMaxBuildHeight() - 24);
        h.assertTrue(h.getLevel().getEntities((Entity) null, new AABB(feet).inflate(4)).isEmpty(),
                "Empty test lane inside one loaded chunk");
        return feet.getBottomCenter();
    }

    private static void impact(GameTestHelper h, RikarisuGuard guard, Projectile shot) {
        boolean[] struck = {false};
        Consumer<ProjectileImpactEvent> observer = event -> {
            if (event.getProjectile() == shot && event.getRayTraceResult() instanceof EntityHitResult hit
                    && hit.getEntity() == guard) struck[0] = true;
        };
        NeoForge.EVENT_BUS.addListener(ProjectileImpactEvent.class, observer);
        try {
            shot.setPos(guard.position().add(0, 1, -2));
            shot.setDeltaMovement(0, 0, 1);
            h.assertTrue(h.getLevel().addFreshEntity(shot), "Projectile entered the test lane");
            for (int i = 0; i < 3 && !shot.isRemoved(); i++) shot.tick();
            h.assertTrue(struck[0] && shot.isRemoved(), "Expected a real direct contact: " + shot.getType());
        } finally {
            NeoForge.EVENT_BUS.unregister(observer);
            shot.discard();
        }
    }

    private static void unaffected(GameTestHelper h, RikarisuGuard guard, Vec3 at, float hp) {
        h.assertTrue(guard.isAlive() && guard.getHealth() == hp && guard.position().equals(at)
                && guard.getDeltaMovement().lengthSqr() == 0 && !guard.isOnFire()
                && !guard.hasEffect(ModContent.SEARING) && !guard.hasEffect(ModContent.SLUGGISH)
                && !guard.hasData(ModAttachments.SEARING) && !guard.hasData(ModAttachments.ICICLE_WET),
                "Guard took damage, moved, burned, became wet or acquired a debuff");
    }

    private RikarisuImmunityGameTests() {}
}
