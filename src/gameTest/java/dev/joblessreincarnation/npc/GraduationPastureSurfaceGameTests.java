package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationPastureSurfaceGameTests {
    // Leave room both above and below the saved elevation in the flat GameTest world.
    private static final BlockPos GATE = new BlockPos(20, 8, 18);

    @GameTest(template = "graduation_road", batch = "graduationPastureSurface", skyAccess = true)
    public static void aLaterPlannedPastureOutranksAnEarlierRaisedSurface(GameTestHelper h) {
        try (var v = new ExcursionTestVillage(h, h.absolutePos(GATE))) {
            installVillage(v);
            BlockPos firstRaised = v.gate.offset(-3, 2, -1); // (85, 174), first in the search
            BlockPos lastPlanned = v.gate.offset(4, 0, -3);  // (92, 172), last in the search
            growGrass(v, firstRaised);
            growGrass(v, lastPlanned);
            registerAt(v, lastPlanned);

            var record = ExcursionTravelData.existing(v.world);
            v.world.setBlock(lastPlanned.below(), Blocks.DIRT.defaultBlockState(), 2);
            v.horse.moveTo(Vec3.atBottomCenterOf(firstRaised));
            h.assertTrue(ExcursionTravel.availableHorse(v.world) == null && ExcursionTravel.horse(v.world) == v.horse
                            && lastPlanned.equals(record.pasture) && horseCount(v) == 1,
                    "Another usable pasture cannot replace or reassign a registered horse away from its home");
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationPastureSurface", skyAccess = true)
    public static void theFirstSafeRaisedPastureRegistersOneOriginalHorse(GameTestHelper h) {
        try (var v = new ExcursionTestVillage(h, h.absolutePos(GATE))) {
            installVillage(v);
            BlockPos firstRaised = v.gate.offset(-3, 2, -1);
            BlockPos secondRaised = v.gate.offset(3, 1, -1);
            growGrass(v, firstRaised);
            growGrass(v, secondRaised);
            checkPlannedHeights(v);
            registerAt(v, firstRaised);
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", batch = "graduationPastureSurface", skyAccess = true)
    public static void aLoweredPastureRequiresTheHorsesWholeDryFootprint(GameTestHelper h) {
        try (var v = new ExcursionTestVillage(h, h.absolutePos(GATE))) {
            installVillage(v);
            BlockPos lower = v.gate.offset(-3, -2, -1);
            growGrass(v, lower.below());
            growGrass(v, v.gate.offset(3, 3, -1));
            growGrass(v, v.gate.south(5));
            checkPlannedHeights(v);
            expectNoHorse(v, "Grass three blocks above or below the plan and grass outside the sixteen columns");

            growGrass(v, lower);
            BlockPos centre = lower.below(), corner = centre.west().south();
            v.world.setBlock(centre, Blocks.WATER.defaultBlockState(), 2);
            expectNoHorse(v, "Water at the centre of the measured pasture");
            v.world.setBlock(centre, Blocks.FARMLAND.defaultBlockState(), 2);
            expectNoHorse(v, "Tilled ground at the centre");
            v.world.setBlock(centre, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            v.world.setBlock(corner, Blocks.AIR.defaultBlockState(), 2);
            expectNoHorse(v, "A missing corner under the broad horse despite a solid grass centre");
            v.world.setBlock(corner, Blocks.FARMLAND.defaultBlockState(), 2);
            expectNoHorse(v, "A tilled corner under one hoof");
            v.world.setBlock(corner, Blocks.DIRT.defaultBlockState(), 2);
            BlockPos overhang = lower.west().above();
            v.world.setBlock(overhang, Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(v.world.canSeeSky(lower), "The centre remains open to the sky beside the overhang");
            expectNoHorse(v, "A side obstruction intersecting the horse's actual body");
            v.world.setBlock(overhang, Blocks.AIR.defaultBlockState(), 2);
            registerAt(v, lower);
        }
        h.succeed();
    }

    private static void installVillage(ExcursionTestVillage v) {
        var world = v.world;
        world.setDayTime(6000);
        world.getDataStorage().set(ExcursionTravelData.NAME, null);
        var layout = BuenaVillageLayout.load(world.getServer().getResourceManager(), world.getStructureManager());
        var plan = BuenaVillagePlan.assess(-4874625772835164530L, v.gate.getX() - 88, v.gate.getZ() - 175,
                BlockPos.ZERO, layout, (x, z) -> new BuenaVillagePlan.Column(v.gate.getY() - 1, true),
                world.getMinBuildHeight(), world.getMaxBuildHeight());
        v.h.assertTrue(plan != null, "The QA 12 seed has a valid village plan at the fixture's reference elevation");
        var tag = new CompoundTag();
        tag.putInt("format", BuenaVillageData.FORMAT);
        tag.putBoolean("eligible", true);
        tag.put("plan", plan.save());
        var village = BuenaVillageData.load(tag, world.registryAccess());
        village.residentSeen(plan.id, "roxy_tutor", plan.residentUuid("roxy_tutor"));
        world.getDataStorage().set(BuenaVillageData.NAME, village);
        world.setBlock(v.home.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        v.teacher = ModContent.ROXY_TUTOR.get().create(world);
        v.teacher.setUUID(plan.residentUuid("roxy_tutor"));
        v.teacher.moveTo(Vec3.atBottomCenterOf(v.home));
        v.h.assertTrue(world.addFreshEntity(v.teacher) && GraduationJourney.isVillageTutor(v.teacher)
                        && world.isPositionEntityTicking(v.gate),
                "The server has the original village tutor and is simulating its gate");
    }

    /** Build natural soil under the whole body, with grass only at the intended candidate centre. */
    private static void growGrass(ExcursionTestVillage v, BlockPos feet) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            for (int y = v.gate.getY() - 5; y < feet.getY(); y++)
                v.world.setBlock(feet.offset(x, 0, z).atY(y), Blocks.DIRT.defaultBlockState(), 2);
        }
        v.world.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
    }

    private static void checkPlannedHeights(ExcursionTestVillage v) {
        var plan = BuenaVillageData.get(v.world).plan();
        for (int z : new int[]{174, 175, 173, 172}) for (int x : new int[]{85, 91, 84, 92}) {
            BlockPos nominalGround = new BlockPos(plan.originX + x, plan.height(x, z), plan.originZ + z);
            v.h.assertFalse(v.world.getBlockState(nominalGround).is(Blocks.GRASS_BLOCK),
                    "The old search has no grass at its saved ground height in column " + x + ", " + z);
        }
    }

    private static void expectNoHorse(ExcursionTestVillage v, String condition) {
        var offered = ExcursionTravel.availableHorse(v.world);
        v.horse = ExcursionTravel.horse(v.world);
        var record = ExcursionTravelData.existing(v.world);
        v.h.assertTrue(offered == null && v.horse == null && horseCount(v) == 0 && (record == null || record.horse == null),
                condition + " cannot admit or register Caravaggio");
    }

    private static void registerAt(ExcursionTestVillage v, BlockPos expected) {
        var plan = BuenaVillageData.get(v.world).plan();
        var id = plan.residentUuid("caravaggio");
        int[] admissions = {0};
        Consumer<EntityJoinLevelEvent> count = event -> {
            if (event.getLevel() == v.world && event.getEntity() instanceof CaravaggioEntity) admissions[0]++;
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, EntityJoinLevelEvent.class, count);
        try {
            var offered = ExcursionTravel.availableHorse(v.world);
            v.horse = ExcursionTravel.horse(v.world);
            v.h.assertTrue(offered != null && offered == v.horse && offered == v.world.getEntity(id)
                            && offered.onGround() && offered.position().equals(Vec3.atBottomCenterOf(expected)),
                    "The original village horse is available on the expected pasture at " + expected);
            var record = ExcursionTravelData.existing(v.world);
            v.h.assertTrue(plan.id.equals(record.village) && id.equals(record.horse) && expected.equals(record.pasture)
                            && GlobalPos.of(v.world.dimension(), expected).equals(record.horseLast),
                    "The saved village, original UUID, pasture and last position describe that horse");
            v.h.assertTrue(ExcursionTravel.availableHorse(v.world) == offered && ExcursionTravel.availableHorse(v.world) == offered
                            && admissions[0] == 1 && horseCount(v) == 1,
                    "Repeated native requests admit the original horse exactly once");
        } finally {
            NeoForge.EVENT_BUS.unregister(count);
        }
    }

    private static int horseCount(ExcursionTestVillage v) {
        return v.world.getEntitiesOfClass(CaravaggioEntity.class, new AABB(v.gate).inflate(12)).size();
    }

    private GraduationPastureSurfaceGameTests() {}
}
