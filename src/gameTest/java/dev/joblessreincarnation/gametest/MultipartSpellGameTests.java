package dev.joblessreincarnation.gametest;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.SwordLessonGameTests.Fixture;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.StoneCannonProjectile;
import dev.joblessreincarnation.magic.WaterBolt;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MultipartSpellGameTests {
    private static final String BATCH = "multipartSpellImpact";

    private MultipartSpellGameTests() {}

    @GameTest(template = "empty", batch = BATCH)
    public static void waterBoltLetsTheDragonHeadAndBodyCalculateTheirDamage(GameTestHelper h) {
        check(h, SpellCatalog.WATER_BOLT, true, Protection.NONE);
        check(h, SpellCatalog.WATER_BOLT, false, Protection.NONE);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void fireBallReachesTheDragonHeadAndBodyWithNativeFireImmunity(GameTestHelper h) {
        check(h, SpellCatalog.FIRE_BALL, true, Protection.NONE);
        check(h, SpellCatalog.FIRE_BALL, false, Protection.NONE);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void stoneCannonCountsTheDragonHeadAndBodyAsOneContact(GameTestHelper h) {
        check(h, SpellCatalog.STONE_CANNON, true, Protection.NONE);
        check(h, SpellCatalog.STONE_CANNON, false, Protection.NONE);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void multipartHitsHonorAlliesAndPartInvulnerability(GameTestHelper h) {
        check(h, SpellCatalog.WATER_BOLT, true, Protection.ALLIED);
        check(h, SpellCatalog.FIRE_BALL, false, Protection.ALLIED);
        check(h, SpellCatalog.WATER_BOLT, true, Protection.INVULNERABLE_PART);
        h.succeed();
    }

    private enum Protection { NONE, ALLIED, INVULNERABLE_PART }

    private record Shot(Projectile projectile, float damage) {}
    private record PartCheck(EnderDragonPart target, DamageSource source, boolean nativeInvulnerability) {}
    private record IncomingHit(DamageSource source, float amount) {}

    private static void check(GameTestHelper h, SpellCatalog spell, boolean head, Protection protection) {
        try (var fixture = new Fixture(h)) {
            var level = h.getLevel();
            var caster = fixture.actor();
            caster.setPos(h.absoluteVec(new Vec3(4, 2, 3)));
            EnderDragon dragon = EntityType.ENDER_DRAGON.create(level);
            if (dragon == null) throw new AssertionError("The real dragon fixture could not be created");
            dragon.setNoAi(true);
            fixture.admit(dragon, new Vec3(7.5, 2, 7));
            dragon.getPhaseManager().setPhase(EnderDragonPhase.HOLDING_PATTERN);

            EnderDragonPart body = Arrays.stream(dragon.getSubEntities()).filter(part -> part.name.equals("body"))
                    .findFirst().orElseThrow();
            // The one-tick shot uses registered vanilla parts without running dragon flight or griefing.
            for (EnderDragonPart part : dragon.getSubEntities()) part.setPos(h.absoluteVec(new Vec3(8, 2, 13)));
            dragon.head.setPos(h.absoluteVec(new Vec3(9, 2, 7)));
            body.setPos(h.absoluteVec(new Vec3(6, 2, 7)));
            EnderDragonPart struck = head ? dragon.head : body;
            h.assertTrue(level.getPartEntities().contains(struck), "Server lookup contains the real dragon part");

            if (protection == Protection.INVULNERABLE_PART) struck.setInvulnerable(true);
            var scoreboard = level.getScoreboard();
            PlayerTeam team = null;
            try {
                if (protection == Protection.ALLIED) {
                    team = scoreboard.addPlayerTeam("JRPart" + UUID.randomUUID().toString().substring(0, 8));
                    team.setAllowFriendlyFire(false);
                    scoreboard.addPlayerToTeam(caster.getScoreboardName(), team);
                    scoreboard.addPlayerToTeam(dragon.getScoreboardName(), team);
                    h.assertTrue(caster.isAlliedTo(dragon), "The fixture has a real allied target");
                }

                float before = dragon.getHealth();
                Shot shot = newShot(fixture, caster, spell, head);
                var impacts = new ArrayList<Entity>();
                var partChecks = new ArrayList<PartCheck>();
                var incomingHits = new ArrayList<IncomingHit>();
                Consumer<ProjectileImpactEvent> impact = event -> {
                    if (event.getProjectile() == shot.projectile() && event.getRayTraceResult() instanceof EntityHitResult hit)
                        impacts.add(hit.getEntity());
                };
                Consumer<EntityInvulnerabilityCheckEvent> partCheck = event -> {
                    if (event.getSource().getDirectEntity() == shot.projectile()
                            && event.getEntity() instanceof EnderDragonPart part && part.getParent() == dragon) {
                        partChecks.add(new PartCheck(part, event.getSource(), event.getOriginalInvulnerability()));
                    }
                };
                // Invulnerability can be queried repeatedly during one hurt. The incoming event
                // records each entry into the parent's damage pipeline, before hurt cooldowns.
                Consumer<LivingIncomingDamageEvent> incoming = event -> {
                    if (event.getEntity() == dragon && event.getSource().getDirectEntity() == shot.projectile())
                        incomingHits.add(new IncomingHit(event.getSource(), event.getContainer().getOriginalDamage()));
                };

                NeoForge.EVENT_BUS.addListener(ProjectileImpactEvent.class, impact);
                NeoForge.EVENT_BUS.addListener(EntityInvulnerabilityCheckEvent.class, partCheck);
                NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, true, LivingIncomingDamageEvent.class, incoming);
                try {
                    shot.projectile().tick();
                } finally {
                    NeoForge.EVENT_BUS.unregister(incoming);
                    NeoForge.EVENT_BUS.unregister(partCheck);
                    NeoForge.EVENT_BUS.unregister(impact);
                }
                String label = spell + " / " + struck.name + " / " + protection;
                h.assertTrue(impacts.equals(List.of(struck)), label + " intersects exactly the selected part");
                if (protection == Protection.ALLIED) {
                    h.assertTrue(incomingHits.isEmpty(), label + " does not enter the allied parent's damage pipeline");
                    h.assertValueEqual(dragon.getHealth(), before, label + " leaves allied health intact");
                    return;
                }

                var expectedType = spell == SpellCatalog.FIRE_BALL ? DamageTypes.FIREBALL : DamageTypes.THROWN;
                boolean immune = spell == SpellCatalog.FIRE_BALL || protection == Protection.INVULNERABLE_PART;
                h.assertTrue(!partChecks.isEmpty() && partChecks.stream().allMatch(check ->
                                check.target() == struck && check.source().is(expectedType)
                                        && check.source().getEntity() == caster && check.nativeInvulnerability() == immune),
                        label + " checks the selected part with the original source, caster and native immunity: " + partChecks);
                h.assertTrue(incomingHits.size() == (immune ? 0 : 1),
                        label + " enters the parent's damage pipeline only for a permitted hit: " + incomingHits);
                if (immune) {
                    h.assertValueEqual(dragon.getHealth(), before, label + " leaves health intact");
                    h.assertFalse(dragon.isOnFire() || dragon.hasEffect(ModContent.SEARING), label + " adds no burning");
                } else {
                    float loss = head ? shot.damage() : shot.damage() / 4.0F + Math.min(shot.damage(), 1.0F);
                    IncomingHit event = incomingHits.getFirst();
                    h.assertTrue(event.source().is(expectedType) && event.source().getEntity() == caster
                                    && Math.abs(event.amount() - loss) < 0.001F,
                            label + " reaches the parent with the vanilla part amount: " + event);
                    h.assertTrue(Math.abs(dragon.getHealth() - (before - loss)) < 0.001F,
                            label + " applies the vanilla part amount once; expected " + loss + ", actual " + (before - dragon.getHealth()));
                }
            } finally {
                if (team != null) scoreboard.removePlayerTeam(team);
            }
        }
    }

    private static Shot newShot(Fixture fixture, LivingEntity caster, SpellCatalog spell, boolean head) {
        var h = fixture.helper;
        var level = h.getLevel();
        Shot shot = switch (spell) {
            case WATER_BOLT -> {
                var water = new WaterBolt(level, caster);
                water.setFormStage(2);
                yield new Shot(water, water.getDamage());
            }
            case FIRE_BALL -> {
                var fire = new FireBallProjectile(level, caster);
                fire.setFormStage(2);
                yield new Shot(fire, fire.damage());
            }
            case STONE_CANNON -> {
                var stone = new StoneCannonProjectile(level, caster);
                stone.setFormStage(2);
                yield new Shot(stone, stone.damage());
            }
            default -> throw new IllegalArgumentException("Not an attack projectile: " + spell);
        };
        // The adept head shot can also cross the body; it may not deal a second hit to that dragon.
        Vec3 from = new Vec3(head ? 11.8 : 2.5, 2.5, 7);
        Vec3 to = from.add(head ? -3.9 : 3.9, 0, 0);
        shot.projectile().setDeltaMovement(h.absoluteVec(to).subtract(h.absoluteVec(from)));
        fixture.admit(shot.projectile(), from);
        return shot;
    }
}
