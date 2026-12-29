package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent.PositionCheck;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CraterReserveGameTests {
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty", batch = "craterReserve")
    public static void craterUsesFrozenUnwarpedCentre(GameTestHelper h) {
        var atlas = new DemonAtlas(SEED);
        var disk = CraterReserve.of(atlas);
        checkCentre(h, atlas, 8681.144292824585, -2509.1976502255075);
        checkCentre(h, new DemonAtlas(42), 7748.874963668531, -2472.0966897148346);
        h.assertTrue(disk.equals(CraterReserve.of(new DemonAtlas(SEED))), "Reopen changed the basin");
        h.assertTrue(CraterReserve.of(atlas) == disk, "Repeated query rebuilt the atlas geometry");
        // At these two columns rounding the nominal centre would invert the answer.
        h.assertTrue(disk.contains(8981, -2510) && !disk.contains(8381, -2509), "Rounded or shifted crater");
        h.succeed();
    }

    private static void checkCentre(GameTestHelper h, DemonAtlas atlas, double x, double z) {
        var disk = CraterReserve.of(atlas);
        h.assertTrue(Math.abs(disk.x() - x) < 1e-8 && Math.abs(disk.z() - z) < 1e-8, "Atlas v1 datum changed");
        var pass = atlas.marks().get(4);
        h.assertTrue(disk.contains(pass.x(), pass.z()), "Original pass outside the nominal basin");
        var camp = atlas.marks().getFirst();
        h.assertFalse(disk.contains(camp.x(), camp.z()), "Camp protected as a city");
    }

    @GameTest(template = "empty", batch = "craterReserve")
    public static void craterIsAnOpenWorldOnlyClosedDiskAcrossAllHeights(GameTestHelper h) {
        var circle = new CraterReserve.Disk(-800, -900);
        h.assertTrue(circle.contains(-1100, -900) && circle.contains(-620, -660), "300-block edge excluded");
        h.assertFalse(circle.contains(-1100, -901) || circle.contains(-619, -660)
                || circle.contains(Integer.MAX_VALUE, Integer.MIN_VALUE), "Outside or overflow");
        var atlas = new DemonAtlas(SEED);
        for (var phase : DemonWorlds.Phase.values()) {
            h.assertTrue(CraterReserve.reserved(phase, atlas, 8681, -2509) == (phase == DemonWorlds.Phase.OPEN),
                    "Wrong world phase " + phase);
        }
        h.assertFalse(CraterReserve.reserved(DemonWorlds.Phase.OPEN, null, 8681, -2509), "Missing atlas");
        for (int y : new int[]{-64, 75, 319}) {
            var at = new BlockPos(8681, y, -2509);
            h.assertTrue(CraterReserve.reserved(DemonWorlds.Phase.OPEN, atlas, at.getX(), at.getZ()), "Height leak");
        }
        h.assertFalse(CraterReserve.reserved(DemonWorlds.Phase.OPEN, new DemonAtlas(42), 8681, -2509),
                "Two worlds shared a reserve");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "craterReserve")
    public static void craterChecksLastWolfAndBothBeetleSeats(GameTestHelper h) {
        var disk = new CraterReserve.Disk(0, 0);
        var seed = new BlockPos(214, 95, 214);
        var seats = Set.of(seed, seed.west(3), seed.north(3), seed.west(3).north(3));
        var full = CoyoteHabitat.square(seed, seats::contains);
        h.assertTrue(full.size() == 4 && full.stream().filter(p -> disk.contains(p.getX(), p.getZ())).count() == 1
                && disk.contains(full.getLast().getX(), full.getLast().getZ()), "Invalid straddling quartet");
        h.assertTrue(CoyoteHabitat.square(seed, p -> seats.contains(p) && !disk.contains(p.getX(), p.getZ())).isEmpty(),
                "Seed alone authorized the fourth wolf");
        var beetles = List.of(new BlockPos(301, -36, 0), new BlockPos(299, -36, 0));
        h.assertTrue(beetles.stream().filter(p -> disk.contains(p.getX(), p.getZ())).count() == 1,
                "One ambient shelf straddles the gate");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "craterReserve")
    public static void craterLimitsOnlyOurFreshWildlife(GameTestHelper h) {
        for (EntityType<?> type : List.of(ModContent.PAX_COYOTE.get(), ModContent.STONE_TREANT.get(),
                ModContent.SPIRAL_CARABID.get(), ModContent.GREAT_TORTOISE.get(), ModContent.ACID_WOLF.get())) {
            h.assertTrue(CraterReserve.managed(type, MobSpawnType.NATURAL)
                    && CraterReserve.managed(type, MobSpawnType.CHUNK_GENERATION), "Wild spawn not covered");
            h.assertFalse(CraterReserve.managed(type, MobSpawnType.COMMAND)
                    || CraterReserve.managed(type, MobSpawnType.SPAWN_EGG), "Manual spawn veto");
        }
        h.assertTrue(CraterReserve.managed(ModContent.PAX_COYOTE.get(), MobSpawnType.EVENT), "Den guard bypass");
        h.assertFalse(CraterReserve.managed(EntityType.WOLF, MobSpawnType.NATURAL)
                || CraterReserve.managed(ModContent.RUIJERD.get(), MobSpawnType.EVENT), "Non-wildlife blocked");
        // Detached probe: never insert an entity, change world admission or request a distant chunk.
        var level = h.getLevel();
        var wolf = ModContent.PAX_COYOTE.get().create(level);
        if (wolf == null) { h.fail("No test wolf"); return; }
        wolf.setPos(h.absolutePos(BlockPos.ZERO).getBottomCenter());
        var event = new PositionCheck(wolf, level, MobSpawnType.NATURAL, null);
        event.setResult(PositionCheck.Result.SUCCEED);
        var feet = wolf.blockPosition();
        boolean protectedFeet = CraterReserve.protectedAt(level, feet.getX(), feet.getZ());
        CraterReserve.position(event);
        h.assertTrue(event.getResult() == (protectedFeet ? PositionCheck.Result.FAIL : PositionCheck.Result.SUCCEED)
                && !wolf.isAddedToLevel(), "Position event changed unrelated state");
        h.succeed();
    }
}
