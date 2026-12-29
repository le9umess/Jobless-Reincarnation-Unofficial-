package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Test the loaded tables directly, independently of box placement, ownership or progression. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonSupplyLootGameTests {
    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static LootTable table(GameTestHelper h, String name) {
        var key = ResourceKey.create(Registries.LOOT_TABLE, id("chests/demon/" + name));
        var table = h.getLevel().getServer().reloadableRegistries().getLootTable(key);
        h.assertTrue(table != LootTable.EMPTY && table.getParamSet() == LootContextParamSets.CHEST, "Missing chest table " + name);
        return table;
    }

    private static LootParams context(GameTestHelper h) {
        return new LootParams.Builder(h.getLevel())
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(BlockPos.ZERO)))
                .create(LootContextParamSets.CHEST);
    }

    private static void item(GameTestHelper h, ItemStack stack, String expected, int count, long seed) {
        h.assertTrue(!stack.isEmpty() && id(expected).equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))
                && stack.getCount() == count && stack.getComponentsPatch().isEmpty(),
                "Expected " + expected + " x" + count + " without attached data at seed " + seed);
    }

    // For these constant counts, 1.21.1 consumes one nextInt per multi-entry pool.
    // A zero seed would use the level random source, so all fixtures are nonzero.
    private static long seed(int n) { return n * 0x9e3779b97f4a7c15L; }

    @GameTest(template = "empty")
    public static void campDrawsOneWeightedSupplyAndOneLocalMaterial(GameTestHelper h) {
        var table = table(h, "camp");
        var params = context(h);
        for (int n = 1; n <= 256; n++) {
            long seed = seed(n);
            var random = RandomSource.create(seed);
            int draw = random.nextInt(10);
            var stacks = table.getRandomItems(params, seed);
            h.assertTrue(stacks.size() == 2, "One supply and one material");
            if (draw < 4) item(h, stacks.get(0), "packed_rations", 1, seed);
            else if (draw < 7) item(h, stacks.get(0), "cooked_coyote_meat", 1, seed);
            else if (draw < 9) item(h, stacks.get(0), "treant_dry_wood", 4, seed);
            else item(h, stacks.get(0), "salt_whisker", 2, seed);
            item(h, stacks.get(1), random.nextInt(2) == 0 ? "coarse_salt" : "salt_gray_feather", 1, seed);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void workshopDrawsOnePartAndAnIndependentHalfChanceSample(GameTestHelper h) {
        var table = table(h, "workshop");
        var params = context(h);
        for (int n = 1; n <= 256; n++) {
            long seed = seed(n);
            var random = RandomSource.create(seed);
            int draw = random.nextInt(10);
            boolean sample = random.nextFloat() < .5f;
            var stacks = table.getRandomItems(params, seed);
            h.assertTrue(stacks.size() == (sample ? 2 : 1), "Only the sample may be absent");
            if (draw < 4) item(h, stacks.get(0), "ochre_fitting", 2, seed);
            else if (draw < 7) item(h, stacks.get(0), "ochre_iron_ladder", 3, seed);
            else item(h, stacks.get(0), "carved_fragment", 1, seed);
            if (sample) item(h, stacks.get(1), "spiral_fragment", 1, seed);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void spiralAlwaysGivesExactlyOnePublicDecorationOrLamp(GameTestHelper h) {
        var table = table(h, "spiral");
        var params = context(h);
        for (int n = 1; n <= 256; n++) {
            long seed = seed(n);
            var stacks = table.getRandomItems(params, seed);
            h.assertTrue(stacks.size() == 1, "No extra loot or personal unlocks");
            item(h, stacks.get(0), RandomSource.create(seed).nextInt(2) == 0
                    ? "spiral_wall_panel" : "directional_mine_lamp", 1, seed);
        }
        h.succeed();
    }
}
