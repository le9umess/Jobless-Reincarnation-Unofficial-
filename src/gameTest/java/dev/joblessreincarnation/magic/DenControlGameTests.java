package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.encounter.coyote.DenBattles;
import dev.joblessreincarnation.encounter.coyote.PaxCoyoteEntity;
import dev.joblessreincarnation.registry.ModContent;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenControlGameTests {
    private static final String BATCH = "denControl04";

    @GameTest(template = "empty", batch = BATCH)
    public static void realKnockbackMustChangeVelocity(GameTestHelper h) {
        var wolf = ModContent.PAX_COYOTE.get().create(h.getLevel());
        h.assertTrue(wolf != null, "Missing coyote");
        var resistance = wolf.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        var initial = new Vec3(.02, 0, .01);
        wolf.setDeltaMovement(initial);
        resistance.setBaseValue(1);
        wolf.knockback(.6, 1, 0);
        h.assertFalse(ControlSpellTargets.displaced(initial, wolf.getDeltaMovement()), "Resisted impulse");
        resistance.setBaseValue(0);
        Consumer<LivingKnockBackEvent> cancel = e -> {
            if (e.getEntity() == wolf) e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(LivingKnockBackEvent.class, cancel);
        try {
            wolf.knockback(.6, 1, 0);
            h.assertFalse(ControlSpellTargets.displaced(initial, wolf.getDeltaMovement()), "Cancelled impulse");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
        wolf.knockback(.6, 1, 0);
        h.assertTrue(ControlSpellTargets.displaced(initial, wolf.getDeltaMovement())
                && !ControlSpellTargets.displaced(initial, new Vec3(Double.NaN, 0, 0)), "Actual finite motion");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void existingSlowAndNovaExpiryDoNotImplyNewControl(GameTestHelper h) {
        h.assertTrue(ControlSpellTargets.reduced(.205, .205 * .4)
                && ControlSpellTargets.reduced(.205 * .7, .205 * .25), "Mire and stronger frost");
        h.assertFalse(ControlSpellTargets.reduced(.082, .082) || ControlSpellTargets.reduced(.05125, .1435)
                || ControlSpellTargets.reduced(0, 0) || ControlSpellTargets.reduced(Double.NaN, .1)
                || ControlSpellTargets.reduced(.205, -1), "No effect, expired nova or invalid attribute");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void ordinaryWolfKeepsExistingMagicAndDebuffRules(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(4, 2, 4)).getBottomCenter();
        var wolf = ModContent.PAX_COYOTE.get().create(level);
        try (var actors = new StoneTreantParty(h)) {
            var caster = actors.add(at.add(0, 0, 2));
            wolf.moveTo(at);
            wolf.setOnGround(true);
            h.assertTrue(level.addFreshEntity(wolf), "Ordinary coyote");
            h.assertTrue(DenBattles.mayAffect(caster, wolf) && AirBurstSpell.eligible(caster, wolf)
                    && MireTargets.eligible(caster, wolf) && IcicleFields.eligible(caster, wolf)
                    && AttackSpellImpact.canAffect(caster, wolf), "Non-roster target");
            h.assertTrue(AttackSpellImpact.directLivingTarget(new WaterBolt(level, caster), wolf) == wolf
                    && AttackSpellImpact.directLivingTarget(new FireBallProjectile(level, caster), wolf) == wolf,
                    "Owner resolution preserves live ordinary targets");
            var before = ControlSpellTargets.speed(wolf);
            AttackSpellImpact.applyDebuff(caster, wolf, SpellCatalog.WATER_BOLT, 1);
            h.assertTrue(!wolf.hasEffect(ModContent.SLUGGISH) && ControlSpellTargets.speed(wolf) == before,
                    "No new effect below the existing stage");
            AttackSpellImpact.applyDebuff(caster, wolf, SpellCatalog.WATER_BOLT, 2);
            var after = ControlSpellTargets.speed(wolf);
            h.assertTrue(wolf.hasEffect(ModContent.SLUGGISH)
                    && ControlSpellTargets.reduced(before, after) == (MagicConfig.SLUGGISH_REDUCTION.get() > 0),
                    "Actual configured water debuff");
            AttackSpellImpact.applyDebuff(caster, wolf, SpellCatalog.WATER_BOLT, 2);
            h.assertFalse(ControlSpellTargets.reduced(after, ControlSpellTargets.speed(wolf)), "No stacking");
        } finally {
            if (wolf != null) wolf.discard();
        }
        h.succeed();
    }

    /** Call from the live battle fixture for each unregistered, outside, eliminated or withdrawn caster.
     * This helper requires a real ongoing round and does not impersonate a victory or mutate its roster. */
    public static void verifyDenied(GameTestHelper h, ServerPlayer outsider, PaxCoyoteEntity wolf) {
        var level = outsider.serverLevel();
        h.assertTrue(wolf.isAlive() && wolf.level() == level && !DenBattles.mayAffect(outsider, wolf),
                "Requires a denied caster and a live roster member");
        h.assertFalse(AirBurstSpell.eligible(outsider, wolf) || MireTargets.eligible(outsider, wolf)
                || IcicleFields.eligible(outsider, wolf) || AttackSpellImpact.canAffect(outsider, wolf)
                || ControlSpellTargets.canAffect(outsider, wolf), "Air, fields, splash, storm and attributed burn");
        var water = new WaterBolt(level, outsider);
        var fire = new FireBallProjectile(level, outsider);
        h.assertTrue(AttackSpellImpact.directLivingTarget(water, wolf) == null
                && AttackSpellImpact.directLivingTarget(fire, wolf) == null, "No direct post-hit effects");
        float hp = wolf.getHealth(), shield = wolf.getAbsorptionAmount();
        var speed = ControlSpellTargets.speed(wolf);
        boolean wet = IcicleWet.contact(wolf, outsider.getUUID());
        boolean searing = wolf.hasEffect(ModContent.SEARING);
        h.assertFalse(AttackSpellImpact.damage(water, wolf, 1, SpellCatalog.WATER_BOLT, 2)
                || AttackSpellImpact.damage(fire, wolf, 1, SpellCatalog.FIRE_BALL, 2), "No collateral damage");
        IcicleWet.splash(wolf, outsider);
        AttackSpellImpact.applyDebuff(outsider, wolf, SpellCatalog.WATER_BOLT, 2);
        AttackSpellImpact.applyDebuff(outsider, wolf, SpellCatalog.FIRE_BALL, 2);
        h.assertTrue(wolf.getHealth() == hp && wolf.getAbsorptionAmount() == shield
                && speed == ControlSpellTargets.speed(wolf) && wet == IcicleWet.contact(wolf, outsider.getUUID())
                && searing == wolf.hasEffect(ModContent.SEARING), "No health, absorption, wet, slow or burn change");
    }

    private DenControlGameTests() {}
}
