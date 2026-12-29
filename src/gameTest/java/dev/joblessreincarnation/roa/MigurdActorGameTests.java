package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.compat.epic.FriendlyNpcEpicPatch;
import dev.joblessreincarnation.compat.epic.NpcEpicAnimations;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.MigurdActor.Person;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdActorGameTests {
    private record Body(Person person, EntityType<MigurdActor> type, String id, double width, double pixels) {}

    private static List<Body> bodies() {
        return List.of(new Body(Person.ROWIN, ModContent.ROWIN_MIGURDIA.get(), "rowin_migurdia", .60, 32.6023),
                new Body(Person.ROKUS, ModContent.ROKUS_MIGURDIA.get(), "rokus_migurdia", .62, 32.0403),
                new Body(Person.ROKARI, ModContent.ROKARI_MIGURDIA.get(), "rokari_migurdia", .59, 31.74),
                new Body(Person.GIRL, ModContent.MIGURD_VILLAGER_GIRL.get(), "migurd_villager_girl", .55, 31.74));
    }

    @GameTest(template = "empty", batch = "migurdActor")
    public static void rowinRemainsInRenderRangeAtTheApproachMarker(GameTestHelper h) {
        // Entity culling uses the live bounding box and view scale, independently of server retention.
        double scale = Entity.getViewScale();
        class Sightline {
            void check(Entity actor, boolean extended, String role) {
                double vanilla = actor.getBoundingBox().getSize() * 64.0;
                double limit = extended ? 72.0 : vanilla;
                double near = 66 * scale, inside = (limit - .01) * scale, outside = (limit + .01) * scale;
                h.assertTrue(actor.shouldRenderAtSqrDistance(near * near) == (extended || vanilla > 66),
                        "Unexpected approach visibility: " + role);
                h.assertTrue(actor.shouldRenderAtSqrDistance(inside * inside)
                        && !actor.shouldRenderAtSqrDistance(outside * outside), "Wrong scaled cutoff: " + role);
            }
        }
        var sight = new Sightline();
        for (var body : bodies()) {
            var actor = Objects.requireNonNull(body.type().create(h.getLevel()));
            sight.check(actor, body.person() == Person.ROWIN || body.person() == Person.ROKARI, body.id());
        }
        var eris = Objects.requireNonNull(ModContent.ROA_ERIS.get().create(h.getLevel()));
        sight.check(eris, false, "young Eris");
        eris.grow();
        h.assertTrue(eris.olderEris() && !eris.campTraveller(), "Age alone does not start a journey");
        sight.check(eris, false, "older Eris at the estate");
        eris.campPose(CampPose.STAND);
        h.assertTrue(eris.campTraveller(), "Test the actual travel state");
        sight.check(eris, true, "travelling Eris");

        var guide = Objects.requireNonNull(ModContent.RUIJERD.get().create(h.getLevel()));
        h.assertTrue(guide.campPose() == CampPose.STAND && guide.getBoundingBox().getSize() * 64.0 > 72,
                "Standing Ruijerd already has sufficient native range");
        sight.check(guide, false, "standing Ruijerd");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdActor")
    public static void migurdBodiesAreTemporaryDistinctAndUnarmed(GameTestHelper h) {
        var level = h.getLevel();
        var at = new ChunkPos(h.absolutePos(BlockPos.ZERO)).getMiddleBlockPosition(level.getMaxBuildHeight() - 24);
        for (var body : bodies()) {
            var type = body.type();
            var key = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, body.id());
            h.assertTrue(BuiltInRegistries.ENTITY_TYPE.getKey(type).equals(key) && type.getCategory() == MobCategory.CREATURE
                    && !type.canSerialize() && SpawnEggItem.byId(type) == null && !BuiltInRegistries.ITEM.containsKey(key),
                    "Unexpected registration " + key);
            var actor = Objects.requireNonNull(type.create(level));
            try {
                actor.moveTo(at.getBottomCenter());
                h.assertTrue(level.addFreshEntity(actor), "Live temporary actor " + key);
                var label = Component.literal("Same name");
                actor.setCustomName(label);
                actor.setCustomNameVisible(true);
                h.assertTrue(label.equals(actor.getCustomName()) && actor.isCustomNameVisible() && actor.person() == body.person()
                        && !actor.shouldBeSaved() && !actor.save(new CompoundTag()) && !VoyageEstate.resident(level, actor),
                        "Role cannot come from a label or an estate identity");
                h.assertTrue(Math.abs(actor.getBbWidth() - body.width()) < .0001
                        && Math.abs(actor.getBbHeight() - body.pixels() * .79 / 16) < .001
                        && Math.abs(actor.getEyeHeight() - 26.25 * .79 / 16) < .00001
                        && actor.getAttributeValue(Attributes.SCALE) == 1, "R2 standing scale applied twice");
                h.assertTrue(actor.isPickable() && !actor.isNoAi() && actor.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0
                        && actor.getNavigation() instanceof GroundPathNavigation ground && ground.canPassDoors()
                        // In 1.21.1 GroundPathNavigation.canOpenDoors() reads canPassDoors().
                        // Query the pathfinder's independent open-door flag directly.
                        && !ground.getNodeEvaluator().canOpenDoors()
                        && actor.targetSelector.getAvailableGoals().isEmpty(), "Movement and interaction must remain available");
                var patch = EpicFightCapabilities.getEntityPatch(actor, FriendlyNpcEpicPatch.class);
                h.assertTrue(patch != null && patch.getArmature().hasJoint("Head") && patch.getArmature().hasJoint("Arm_R")
                        && patch.getArmature().hasJoint("Hand_R") && NpcEpicAnimations.role(actor) == NpcEpicAnimations.Role.ROXY
                        && NpcEpicAnimations.of(actor) != null, "Missing shared friendly biped " + key);
                h.assertTrue(!actor.isAttackable() && !actor.canBeSeenAsEnemy() && !actor.isPushable()
                        && !actor.canBeLeashed() && !actor.canChangeDimensions(level, level) && !actor.canUsePortal(true)
                        && !actor.canPickUpLoot() && actor.isInvulnerableTo(level.damageSources().generic()),
                        "Non-combatant " + key);
                for (var item : actor.getAllSlots()) h.assertTrue(item.isEmpty(), "Visual prop became equipment");
            } finally {
                actor.discard();
            }
        }
        for (String prop : List.of("rowin_short_spear", "rokus_cane", "migurd_gate_spear", "rokus_walking_cane"))
            h.assertFalse(BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, prop)),
                    "NPC-only prop registered as an item");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdActor")
    public static void migurdTrackingReceivesOnlyPermittedActionsAndTheirRelease(GameTestHelper h) {
        for (var body : bodies()) {
            var actor = Objects.requireNonNull(body.type().create(h.getLevel()));
            var observer = Objects.requireNonNull(body.type().create(h.getLevel()));
            try {
                h.assertTrue(!actor.calling() && !actor.offering() && !actor.walking() && !actor.nodding(), "Non-idle start");
                actor.calling(true);
                actor.walking(true);
                actor.nodding(true);
                var full = actor.getEntityData().getNonDefaultValues();
                h.assertTrue(full != null, "No initial state");
                observer.getEntityData().assignValues(full);
                boolean gate = body.person() == Person.ROWIN;
                h.assertTrue(observer.calling() == gate && !observer.offering() && observer.walking()
                        && observer.nodding() == (body.person() == Person.GIRL), "Incorrect late-tracker state " + body.id());
                actor.getEntityData().packDirty();
                actor.calling(false);
                actor.walking(false);
                actor.nodding(false);
                actor.offering(true);
                observer.getEntityData().assignValues(Objects.requireNonNull(actor.getEntityData().packDirty()));
                h.assertTrue(observer.offering() == gate && !observer.calling() && !observer.walking() && !observer.nodding(),
                        "Incorrect farewell state " + body.id());
                actor.offering(false);
                if (gate) observer.getEntityData().assignValues(Objects.requireNonNull(actor.getEntityData().packDirty()));
                h.assertFalse(observer.offering(), "The knife pose survived release");
                for (var item : actor.getAllSlots()) h.assertTrue(item.isEmpty(), "Pose granted a weapon");
            } finally {
                observer.discard();
                actor.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "migurdActor")
    public static void migurdLookDoesNotEraseTheDirectorsContinuousNod(GameTestHelper h) {
        var girl = Objects.requireNonNull(ModContent.MIGURD_VILLAGER_GIRL.get().create(h.getLevel()));
        try {
            girl.moveTo(h.absolutePos(new BlockPos(3, 3, 3)).getBottomCenter());
            girl.setYHeadRot(0);
            girl.setYBodyRot(0);
            var eye = girl.getEyePosition();
            var look = girl.getLookControl();
            look.setLookAt(eye.x + 3, eye.y + 1, eye.z, 30, 30);
            look.tick();
            h.assertTrue(girl.getYHeadRot() != 0 && girl.getXRot() != 0, "Stationary head cannot turn");
            look.setLookAt(eye.x - 3, eye.y + 2, eye.z, 30, 30);
            girl.nodding(true);
            for (int t = 0; t < 16; t++) {
                float input = (float) (6 * Math.sin(Math.PI * t / 16));
                girl.setXRot(input);
                look.tick();
                h.assertTrue(girl.nodding() && girl.getXRot() == input, "Look control overwrote pitch at " + t);
            }
            girl.nodding(false);
            look.tick();
            h.assertTrue(!girl.nodding() && girl.getXRot() == 0 && !look.isLookingAtTarget(), "Stale look after release");
        } finally {
            girl.discard();
        }
        h.succeed();
    }

    private MigurdActorGameTests() {}
}
