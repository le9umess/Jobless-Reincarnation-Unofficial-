package dev.joblessreincarnation.encounter.tortoise;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Production size selection after save/load, not a synthetic natural spawn on the flat test map. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GreatTortoiseLootGameTests {
    private static GreatTortoiseEntity restored(GameTestHelper h, boolean adult) {
        var level = h.getLevel();
        var original = Objects.requireNonNull(ModContent.GREAT_TORTOISE.get().create(level));
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(2, 2, 2)));
        original.moveTo(chunk.getBlockAt(7, level.getMaxBuildHeight() - 38, 7), 0, 0);
        if (adult) original.size(true);
        original.setHealth(original.getMaxHealth());
        var saved = original.saveWithoutId(new CompoundTag());
        original.discard();
        var copy = Objects.requireNonNull(ModContent.GREAT_TORTOISE.get().create(level));
        copy.load(saved);
        var expected = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,
                adult ? "entities/great_tortoise_adult" : "entities/great_tortoise");
        h.assertTrue(copy.isAdultSize() == adult && copy.getLootTable().location().equals(expected)
                && level.getServer().reloadableRegistries().getLootTable(copy.getLootTable()) != LootTable.EMPTY,
                "Body scale must select the registered table after a real save/load");
        return copy;
    }

    private static int amount(GameTestHelper h, List<ItemStack> drops, boolean adult) {
        int shell = 0, meat = 0;
        for (var stack : drops) {
            if (ItemStack.isSameItemSameComponents(stack, DemonSupplies.get("tortoise_scute").getDefaultInstance()))
                shell += stack.getCount();
            else if (ItemStack.isSameItemSameComponents(stack, DemonSupplies.get("raw_tortoise_meat").getDefaultInstance()))
                meat += stack.getCount();
            else throw new AssertionError("Unexpected tortoise drop " + stack);
        }
        h.assertTrue((adult ? shell == 2 || shell == 3 : shell == 1) && meat == (adult ? 2 : 1),
                "Adult " + adult + ", scutes " + shell + ", raw meat " + meat);
        return shell;
    }

    @GameTest(template = "empty")
    public static void bothLoadedTablesRollTheActualSizeRange(GameTestHelper h) {
        var level = h.getLevel();
        var random = RandomSource.create(0x3D7A99L);
        for (boolean adult : new boolean[]{false, true}) {
            var mob = restored(h, adult);
            try {
                var table = level.getServer().reloadableRegistries().getLootTable(mob.getLootTable());
                var params = new LootParams.Builder(level)
                        .withParameter(LootContextParams.THIS_ENTITY, mob)
                        .withParameter(LootContextParams.ORIGIN, mob.position())
                        .withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().generic())
                        .create(LootContextParamSets.ENTITY);
                int seen = 0;
                for (int i = 0; i < 64; i++)
                    seen |= 1 << amount(h, table.getRandomItems(params, random), adult);
                h.assertTrue(seen == (adult ? (1 << 2) | (1 << 3) : 1 << 1), "Both adult endpoints and only one small yield");
            } finally {
                mob.discard();
            }
        }
        h.succeed();
    }

    private static <T extends AbstractCookingRecipe> void cook(GameTestHelper h, RecipeType<T> type, ItemStack actual) {
        var level = h.getLevel();
        var input = new SingleRecipeInput(actual.copyWithCount(1));
        var recipes = level.getRecipeManager().getRecipesFor(type, input, level);
        h.assertTrue(recipes.size() == 1, "Ambiguous or missing recipe for dropped meat at " + type);
        var output = recipes.getFirst().value().assemble(input, level.registryAccess());
        h.assertTrue(ItemStack.matches(output, DemonSupplies.get("cooked_tortoise_meat").getDefaultInstance()),
                "Cooking the actual dropped stack must produce one cooked portion");
    }

    @GameTest(template = "empty", batch = "tortoiseLoot06")
    public static void oneDeathThroughEitherHitboxProducesCookableMeatOnlyOnce(GameTestHelper h) throws Exception {
        var level = h.getLevel();
        h.assertTrue(level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT), "Needs normal survival drops");
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(new BlockPos(2, 2, 2)).getBottomCenter());
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.enchant(level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.LOOTING), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, sword);
            for (boolean adult : new boolean[]{false, true}) {
                var mob = restored(h, adult);
                var area = new AABB(mob.blockPosition()).inflate(4);
                h.assertTrue(drops(level, area).isEmpty(), "Expected a clean test volume");
                try {
                    var removed = restored(h, adult);
                    try {
                        h.assertTrue(level.addFreshEntity(removed), "Index cleanup control");
                        removed.discard();
                        h.assertTrue(drops(level, area).isEmpty() && !removed.getParts()[0].isPickable(),
                                "Discard must not create materials or leave an active head");
                    } finally {
                        if (!removed.isRemoved()) removed.discard();
                    }
                    mob.setNoAi(true);
                    mob.setNoGravity(true);
                    h.assertTrue(level.addFreshEntity(mob), "Index tortoise");
                    player.moveTo(mob.position().add(0, 0, adult ? 5 : 3));
                    var head = mob.getParts()[0];
                    var source = level.damageSources().playerAttack(player);
                    Entity first = adult ? head : mob;
                    Entity second = adult ? mob : head;
                    h.assertTrue(first.hurt(source, 400) && mob.isDeadOrDying(), "Lethal survival hit");
                    var stacks = drops(level, area).stream().map(ItemEntity::getItem).map(ItemStack::copy).toList();
                    amount(h, stacks, adult);
                    h.assertFalse(second.hurt(source, 400), "No second award from the other hitbox");
                    h.assertFalse(player.getInventory().contains(DemonSupplies.get("tortoise_scute").getDefaultInstance())
                            || player.getInventory().contains(DemonSupplies.get("raw_tortoise_meat").getDefaultInstance()),
                            "Materials must not be duplicated into the attacker's inventory");
                    mob.die(source);
                    h.assertTrue(amount(h, drops(level, area).stream().map(ItemEntity::getItem).toList(), adult)
                            == amount(h, stacks, adult), "One corpse cannot reroll its scutes");
                    var meat = stacks.stream().filter(s -> s.is(DemonSupplies.get("raw_tortoise_meat"))).findFirst().orElseThrow();
                    cook(h, RecipeType.CAMPFIRE_COOKING, meat);
                    cook(h, RecipeType.SMOKING, meat);
                    cook(h, RecipeType.SMELTING, meat);
                } finally {
                    mob.discard();
                    drops(level, area).forEach(Entity::discard);
                }
            }
        }
        h.succeed();
    }

    private static List<ItemEntity> drops(ServerLevel level, AABB area) {
        return level.getEntitiesOfClass(ItemEntity.class, area);
    }
}
