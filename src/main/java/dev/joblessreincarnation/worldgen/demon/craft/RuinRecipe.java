package dev.joblessreincarnation.worldgen.demon.craft;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.gear.WastelandGear;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Book patterns are public data. Neither the book nor an anonymous CraftingInput can issue equipment. */
public final class RuinRecipe extends ShapedRecipe {
    private static final String CHISEL = "fossil_chisel", BOOTS = "trail_boots";
    static final String RELIEF = "island_relief";
    private static final String DAGGER = "wolf_fang_dagger", MAUL = "tortoise_maul",
            SHIELD = "tortoise_shield", CUIRASS = "tortoise_cuirass";
    private static final List<String> DEN = List.of(DAGGER, MAUL, SHIELD, CUIRASS);
    private static final List<String> DESIGNS = List.of(CHISEL, BOOTS, RELIEF, DAGGER, MAUL, SHIELD, CUIRASS);
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, JoblessReincarnation.MOD_ID);
    private static final Map<String, SimpleCraftingRecipeSerializer<RuinRecipe>> TYPES = Map.of(
            CHISEL, serializer(CHISEL), BOOTS, serializer(BOOTS), RELIEF, serializer(RELIEF),
            DAGGER, serializer(DAGGER), MAUL, serializer(MAUL), SHIELD, serializer(SHIELD), CUIRASS, serializer(CUIRASS));
    private final String design;

    private static SimpleCraftingRecipeSerializer<RuinRecipe> serializer(String name) {
        return new SimpleCraftingRecipeSerializer<>(category -> new RuinRecipe(name, category));
    }

    public static void register(IEventBus bus) {
        for (var id : DESIGNS) SERIALIZERS.register(id, () -> TYPES.get(id));
        SERIALIZERS.register(bus);
    }

    private RuinRecipe(String name, CraftingBookCategory category) {
        // The book shows only an unmarked icon. A real result always comes from resultFor.
        super("", category, pattern(name), new ItemStack(output(name)));
        design = name;
    }

    private static Item output(String name) {
        if (RELIEF.equals(name)) return Keepsakes.relief().asItem();
        return DEN.contains(name) ? WastelandGear.get(name) : RuinTools.get(name);
    }

    private static ShapedRecipePattern denPattern(String name) {
        var ore = Ingredient.of(DemonSupplies.get("ochre_iron_ingot"));
        if (DAGGER.equals(name)) return ShapedRecipePattern.of(Map.of(
                'A', Ingredient.of(DemonSupplies.get("acid_wolf_fang")),
                'O', ore, 'K', Ingredient.of(DemonSupplies.get("travel_knot"))), "  A", " OO", "K  ");
        var scute = Ingredient.of(DemonSupplies.get("tortoise_scute"));
        if (CUIRASS.equals(name)) return ShapedRecipePattern.of(Map.of(
                'S', scute, 'H', Ingredient.of(DemonSupplies.get("coyote_pelt")),
                'O', ore, 'I', Ingredient.of(Items.IRON_INGOT)), "SHS", "OIO", " O ");
        var parts = Map.of('S', scute, 'F', Ingredient.of(DemonSupplies.get("ochre_fitting")),
                'P', Ingredient.of(DemonBlocks.get("stonebark_planks")));
        return switch (name) {
            case MAUL -> ShapedRecipePattern.of(parts, "SFS", " PF", " P ");
            case SHIELD -> ShapedRecipePattern.of(parts, "PSP", "FSF", " P ");
            default -> throw new IllegalArgumentException("Unknown den recipe " + name);
        };
    }

    private static ShapedRecipePattern pattern(String name) {
        if (DEN.contains(name)) return denPattern(name);
        if (RELIEF.equals(name)) return ShapedRecipePattern.of(Map.of(
                'F', Ingredient.of(DemonSupplies.get("afterglow_flake")),
                'P', Ingredient.of(DemonBlocks.get("spiral_wall_panel"))), "F", "P");
        var fitting = Ingredient.of(DemonSupplies.get("ochre_fitting"));
        if (CHISEL.equals(name)) return ShapedRecipePattern.of(Map.of(
                'F', fitting, 'C', Ingredient.of(DemonSupplies.get("carved_fragment")),
                'P', Ingredient.of(DemonBlocks.get("stonebark_planks"))), "FCF", " P ", " P ");
        return ShapedRecipePattern.of(Map.of('F', fitting, 'K', Ingredient.of(DemonSupplies.get("travel_knot")),
                'B', DataComponentIngredient.of(true, new ItemStack(Items.LEATHER_BOOTS))), "FKF", " B ");
    }

    @Override public RecipeSerializer<?> getSerializer() { return TYPES.get(design); }

    @Override public boolean matches(CraftingInput input, Level level) { return false; }

    @Override public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) { return ItemStack.EMPTY; }

    @Override public boolean canCraftInDimensions(int width, int height) {
        return relief() ? width >= 3 && height >= 3 : super.canCraftInDimensions(width, height);
    }

    boolean fits(CraftingInput input) { return pattern.matches(input); }

    boolean exceptBoots(CraftingInput input) {
        if (!boots() || input.width() != 3 || input.height() != 2 || !input.getItem(4).is(Items.LEATHER_BOOTS)) return false;
        for (int i = 0; i < 6; i++) {
            if (i != 4 && !getIngredients().get(i).test(input.getItem(i))) return false;
        }
        return !getIngredients().get(4).test(input.getItem(4));
    }

    boolean boots() { return BOOTS.equals(design); }

    boolean relief() { return RELIEF.equals(design); }

    boolean den() { return DEN.contains(design); }

    static boolean live(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        return server.isSameThread() && !player.isFakePlayer() && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() && player.connection != null && !player.hasDisconnected()
                && player.connection.player == player && player.connection.isAcceptingMessages()
                && server.getPlayerList().getPlayer(player.getUUID()) == player
                && player.serverLevel().getEntity(player.getUUID()) == player;
    }

    private static int selected(ServerPlayer player) {
        if (!live(player)) return 0;
        int mark = IslandDiscovery.selectedRelief(player);
        return mark != 0 && CoastMark.valid(mark) ? mark : 0;
    }

    static boolean knowsDen(ServerPlayer player) {
        return live(player) && !player.isChangingDimension() && DenRewards.knows(player);
    }

    boolean learned(ServerPlayer player) {
        if (den()) return knowsDen(player);
        return relief() ? selected(player) != 0 : IslandDiscovery.knowsRuinCraft(player, design);
    }

    /** No stored selection: preview and each take independently check the maker's current receipt. */
    ItemStack resultFor(ServerPlayer player) {
        if (den()) return knowsDen(player) ? new ItemStack(output(design)) : ItemStack.EMPTY;
        if (!relief()) return learned(player) ? getResultItem(player.registryAccess()).copy() : ItemStack.EMPTY;
        int mark = selected(player);
        if (mark == 0) return ItemStack.EMPTY;
        var output = Keepsakes.relief(mark);
        return output.getCount() == 1 && makes(output) && CoastMark.of(output) == mark ? output : ItemStack.EMPTY;
    }

    static boolean reliefOutput(ItemStack stack) { return stack.is(Keepsakes.relief().asItem()); }

    static boolean denOutput(ItemStack stack) {
        var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key.getNamespace().equals(JoblessReincarnation.MOD_ID) && DEN.contains(key.getPath());
    }

    boolean makes(ItemStack stack) { return stack.is(output(design)); }

    static ResourceLocation id(String shortId) { return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, shortId); }

    static boolean guarded(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(RuinTools.get(CHISEL)) || stack.is(RuinTools.get(BOOTS))
                || reliefOutput(stack) || denOutput(stack));
    }

    static List<String> designs() { return DESIGNS; }

    static boolean bound(RecipeHolder<?> holder, RuinRecipe recipe) {
        return holder.id().equals(id(recipe.design)) && holder.value() == recipe;
    }
}
