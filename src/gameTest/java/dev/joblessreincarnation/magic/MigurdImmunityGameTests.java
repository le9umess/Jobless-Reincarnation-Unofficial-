package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.MigurdActor;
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
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdImmunityGameTests {
    @GameTest(template = "empty", batch = "migurdImmunity")
    public static void protectedVillagersStillStopProjectilesAndRemainSelectable(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        var feet = chunk.getMiddleBlockPosition(level.getMaxBuildHeight() - 24);
        var at = feet.getBottomCenter();
        h.assertTrue(level.getEntities((Entity) null, new AABB(feet).inflate(4)).isEmpty(), "Empty test lane required");
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(at.add(0, 0, -3));
            player.setYRot(0);
            player.setXRot(0);
            for (var type : List.of(ModContent.ROWIN_MIGURDIA.get(), ModContent.ROKUS_MIGURDIA.get(),
                    ModContent.ROKARI_MIGURDIA.get(), ModContent.MIGURD_VILLAGER_GIRL.get())) {
                var actor = Objects.requireNonNull(type.create(level));
                var ordinary = Objects.requireNonNull(EntityType.COW.create(level));
                try {
                    actor.moveTo(at);
                    ordinary.setCustomName(actor.getName().copy());
                    ordinary.moveTo(at.add(1.5, 0, 0));
                    h.assertTrue(level.addFreshEntity(actor) && level.addFreshEntity(ordinary), "Physical comparison pair");
                    float life = actor.getHealth();
                    h.assertTrue(actor.isPickable() && player.canInteractWithEntity(actor, 0)
                            && player.hasLineOfSight(actor) && !actor.canAttack(player)
                            && !actor.hurt(level.damageSources().playerAttack(player), 5), "Selection and ordinary attack");
                    h.assertTrue(AirBurstSpell.inPulse(player, actor) && !AirBurstSpell.eligible(player, actor)
                            && !MireTargets.eligible(player, actor) && !IcicleFields.eligible(player, actor)
                            && !ControlSpellTargets.permitted(null, actor) && !ControlSpellTargets.canAffect(player, actor)
                            && !AttackSpellImpact.canAffect(player, actor), "Control and splash must reject this person");
                    h.assertTrue(ControlSpellTargets.canAffect(player, ordinary) && AttackSpellImpact.canAffect(player, ordinary),
                            "A matching name cannot protect a different entity");
                    IcicleWet.splash(actor, player);
                    var water = new WaterBolt(level, player);
                    water.setFormStage(2);
                    impact(h, actor, water);
                    var fire = new FireBallProjectile(level, player);
                    fire.setPower(7F, 5);
                    impact(h, actor, fire);
                    h.assertTrue(actor.getHealth() == life && actor.position().equals(at) && !actor.isOnFire()
                            && actor.getDeltaMovement().lengthSqr() == 0 && !actor.hasData(ModAttachments.ICICLE_WET)
                            && !actor.hasEffect(ModContent.SLUGGISH) && !actor.hasEffect(ModContent.SEARING)
                            && !actor.hasData(ModAttachments.SEARING), "Unwanted damage, motion or effect");
                } finally {
                    actor.discard();
                    ordinary.discard();
                }
            }
        }
        h.succeed();
    }

    private static void impact(GameTestHelper h, MigurdActor actor, Projectile shot) {
        boolean[] contact = {false};
        Consumer<ProjectileImpactEvent> observer = event -> {
            if (event.getProjectile() == shot && event.getRayTraceResult() instanceof EntityHitResult hit
                    && hit.getEntity() == actor) contact[0] = true;
        };
        NeoForge.EVENT_BUS.addListener(ProjectileImpactEvent.class, observer);
        try {
            shot.setPos(actor.position().add(0, 1, -2));
            shot.setDeltaMovement(0, 0, 1);
            h.assertTrue(h.getLevel().addFreshEntity(shot), "Missing spell");
            for (int i = 0; i < 3 && !shot.isRemoved(); i++) shot.tick();
            h.assertTrue(contact[0] && shot.isRemoved(), "Spell passed through the villager");
        } finally {
            NeoForge.EVENT_BUS.unregister(observer);
            shot.discard();
        }
    }

    private MigurdImmunityGameTests() {}
}
