package dev.joblessreincarnation.roa;

import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.compat.epic.FriendlyNpcEpicPatch;
import dev.joblessreincarnation.compat.epic.NpcEpicAnimations;
import dev.joblessreincarnation.registry.ModContent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RikarisuGuardGameTests {
    private static final String MOD = JoblessReincarnation.MOD_ID;

    @GameTest(template = "empty", batch = "rikarisuGuard")
    public static void twoSentriesKeepTheirFeetFacingAndFriendlyPatches(GameTestHelper h) {
        var level = h.getLevel();
        var origin = h.absolutePos(new BlockPos(6, 4, 6));
        for (boolean snake : List.of(true, false)) {
            var type = (snake ? ModContent.RIKARISU_GUARD_SNAKE : ModContent.RIKARISU_GUARD_BOAR).get();
            var actor = type.create(level);
            h.assertTrue(actor != null && actor.snake() == snake && type.getCategory() == MobCategory.CREATURE,
                    "Distinct non-hostile sentry types");
            Vec3 feet = origin.getBottomCenter().add(snake ? -.2 : .2, 0, .2);
            BlockPos pass = snake ? origin.west(4).north(3) : origin.south(5).east(3);
            actor.stand(feet, pass);
            try {
                h.assertTrue(level.addFreshEntity(actor), "Admit this temporary sentry");
                var patch = EpicFightCapabilities.getEntityPatch(actor, FriendlyNpcEpicPatch.class);
                h.assertTrue(patch != null && patch.getArmature().hasJoint("Head")
                        && patch.getArmature().hasJoint("Arm_R") && patch.getArmature().hasJoint("Elbow_R")
                        && patch.getArmature().hasJoint("Hand_R") && NpcEpicAnimations.of(actor) != null,
                        "Actual friendly biped patch and available base motions");
                var forward = pass.getBottomCenter().subtract(feet).normalize();
                h.assertTrue(actor.position().equals(feet) && actor.getLookAngle().dot(forward) > .99999
                        && actor.getYRot() == actor.yBodyRot && actor.getYRot() == actor.getYHeadRot(),
                        "Use precise fractional feet and face the supplied pass");
                h.assertTrue(Math.abs(actor.getEyeHeight() - (snake ? 1.895195 : 1.861741)) < .00001
                        && Math.abs(actor.getBbWidth() - .84) < .0001
                        && Math.abs(actor.getBbHeight() - (snake ? 2.06 : 2.282)) < .0001,
                        "R3 eye centres and standing clearance");
                h.assertTrue(actor.isNoAi() && actor.goalSelector.getAvailableGoals().isEmpty()
                        && actor.targetSelector.getAvailableGoals().isEmpty() && actor.getNavigation().isDone()
                        && !actor.canBeSeenAsEnemy() && !actor.canPickUpLoot() && !actor.isPushable()
                        && !actor.canBeLeashed() && !actor.canChangeDimensions(level, level), "Stationary and passive");
                h.assertTrue(!type.canSerialize() && !actor.shouldBeSaved() && !actor.save(new CompoundTag())
                        && !VoyageEstate.resident(level, actor), "No saved actor or estate role");
                for (var stack : actor.getAllSlots()) h.assertTrue(stack.isEmpty(), "No wearable or held scabbard");
                h.assertTrue(actor.isInvulnerableTo(level.damageSources().generic()), "No ordinary combat");
            } finally {
                if (!actor.isRemoved()) actor.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rikarisuGuard")
    public static void guardReviewMeshesAndStandaloneScabbardRemainIntact(GameTestHelper h) throws Exception {
        var serpent = resource(h, "animmodels/entity/pass_serpent_epic.json",
                "082edb24f8eb54ef3d37c510a1566450039f931e19ef308f25c67abf2a591dee");
        var boar = resource(h, "animmodels/entity/pass_boar_epic.json",
                "0d2234d548617c11557c5c915f3e1130bab3dbd0d847a3549a42b8b12c80d0b6");
        for (var bytes : List.of(serpent, boar)) {
            var mesh = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            var positions = mesh.getAsJsonObject("vertices").getAsJsonObject("positions").getAsJsonArray("array");
            // EF's source Z becomes model Y. Neither watch pose touches Root or the boot vertices.
            float floor = Float.POSITIVE_INFINITY;
            for (int i = 2; i < positions.size(); i += 3) floor = Math.min(floor, positions.get(i).getAsFloat());
            h.assertTrue(floor == 0 && !mesh.has("armature"), "Boot soles on the local origin, shared EF skeleton");
        }
        resource(h, "textures/entity/pass_serpent_epic.png", "a9afbbbe8c6498a0174ab82d66bcb11889dc2626e092894c7bb3b670d496925f");
        resource(h, "textures/entity/pass_boar_epic.png", "57726e50358b71a5d3059958a979faff3579d8dd79725135dc3751d9c0aba86e");
        resource(h, "textures/block/npc/pass_scabbard.png", "20763e7a95bf9be30dc801715c5ad6a2bd64d3add4dca7c564dedd1abd08ea2f");
        var prop = resource(h, "models/npc/pass_scabbard.json", "804ab9406aa6e66055ac6fcd289672fabf6132558047269e490a9a700ad60e5a");
        var model = JsonParser.parseString(new String(prop, StandardCharsets.UTF_8)).getAsJsonObject();
        h.assertTrue(model.getAsJsonArray("elements").size() == 24
                && model.getAsJsonObject("textures").get("surface").getAsString().equals(MOD + ":block/npc/pass_scabbard")
                && !BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(MOD, "pass_scabbard")),
                "Standalone NPC prop only");
        h.succeed();
    }

    private static byte[] resource(GameTestHelper h, String name, String sha) throws Exception {
        var file = ModList.get().getModFileById(MOD).getFile().findResource("assets/" + MOD + "/" + name);
        byte[] bytes = Files.readAllBytes(file);
        if (name.endsWith(".json")) bytes = new String(bytes, StandardCharsets.UTF_8)
                .replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
        h.assertValueEqual(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), sha, name);
        return bytes;
    }

    private RikarisuGuardGameTests() {}
}
