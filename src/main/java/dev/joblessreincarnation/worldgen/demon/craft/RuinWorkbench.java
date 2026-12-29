package dev.joblessreincarnation.worldgen.demon.craft;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.ArrayList;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameRules;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.jetbrains.annotations.Nullable;

/** A matching pattern is never sufficient. Only the current, live workbench can preview or issue a result. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class RuinWorkbench {
    private RuinWorkbench() {}

    /** Keep the result's identity on its exact slot, across vanilla's early Shift achievement callback. */
    public interface Preview {
        void jr$design(@Nullable RuinRecipe recipe);
        @Nullable RuinRecipe jr$design();
    }

    static final String PLAIN = "message.jobless_reincarnation.island_discovery.plain_boots";

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncBook(player);
    }

    /** A contributor can win while on the death screen. Wait for the listener to bind the new player. */
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isFakePlayer()) return;
        var server = player.serverLevel().getServer();
        server.tell(new TickTask(server.getTickCount(), () -> {
            if (RuinRecipe.live(player)) syncBook(player, true);
        }));
    }

    /** Call after a relief selection or a committed personal den victory. Never use the book as authority. */
    public static void syncBook(ServerPlayer player) { syncBook(player, false); }

    private static void syncBook(ServerPlayer player, boolean denOnly) {
        var entries = new ArrayList<RecipeHolder<?>>();
        // Only this one UI update may share one answer for the four designs.
        Boolean denKnown = null;
        for (var name : RuinRecipe.designs()) {
            var holder = player.serverLevel().getRecipeManager().byKey(RuinRecipe.id(name)).orElse(null);
            if (holder == null || !(holder.value() instanceof RuinRecipe recipe)
                    || (denOnly && !recipe.den()) || !RuinRecipe.bound(holder, recipe)
                    || player.getRecipeBook().contains(holder)) continue;
            if (recipe.den() && denKnown == null) denKnown = RuinRecipe.knowsDen(player);
            if (recipe.den() ? Boolean.TRUE.equals(denKnown) : recipe.learned(player)) entries.add(holder);
        }
        if (!entries.isEmpty()) player.awardRecipes(entries);
        if (!denOnly) refreshRelief(player);
        // A personal win may arrive while the owner is looking at an already-filled table.
        if (player.containerMenu instanceof CraftingMenu table && table.getSlot(10).container == player.getInventory()
                && table.getSlot(1).container instanceof CraftingContainer inputs) {
            var grid = inputs.asCraftInput();
            if (grid.width() != 3 || grid.height() != 3) return;
            var match = matching(player, grid);
            if (match != null && match.value() instanceof RuinRecipe recipe && recipe.den()) table.slotsChanged(inputs);
        }
    }

    /** Re-evaluate an open relief grid after a selection change, without touching unrelated recipes. */
    public static void refreshRelief(ServerPlayer player) {
        if (!player.serverLevel().getServer().isSameThread() || player.connection == null
                || player.connection.player != player || player.hasDisconnected() || !player.connection.isAcceptingMessages()
                || !(player.containerMenu instanceof CraftingMenu table) || table.getSlot(10).container != player.getInventory()
                || !(table.getSlot(1).container instanceof CraftingContainer inputs)) return;
        var grid = inputs.asCraftInput();
        if (grid.width() == 1 && grid.height() == 2 && matching(player, grid) != null) table.slotsChanged(inputs);
    }

    private static boolean authorized(CraftingMenu menu, ServerPlayer player, RecipeHolder<?> holder, RuinRecipe recipe) {
        return current(menu, player, holder, recipe) && recipe.learned(player);
    }

    private static boolean current(CraftingMenu menu, ServerPlayer player, RecipeHolder<?> holder, RuinRecipe recipe) {
        return player.containerMenu == menu && menu.stillValid(player)
                && menu.getSlot(10).container == player.getInventory()
                && RuinRecipe.bound(holder, recipe)
                && player.serverLevel().getRecipeManager().byKey(holder.id()).orElse(null) == holder;
    }

    private static @Nullable RecipeHolder<?> matching(Player player, CraftingInput grid) {
        // Vanilla trims the input rectangle. A vertical pair can start at any of six offsets.
        boolean narrow = grid.width() == 1 && grid.height() == 2;
        if (!narrow && (grid.width() != 3 || grid.height() < 2)) return null;
        for (String name : RuinRecipe.designs()) {
            if (narrow != RuinRecipe.RELIEF.equals(name)) continue;
            var holder = player.level().getRecipeManager().byKey(RuinRecipe.id(name)).orElse(null);
            if (holder != null && holder.value() instanceof RuinRecipe recipe
                    && RuinRecipe.bound(holder, recipe) && recipe.fits(grid)) return holder;
        }
        return null;
    }

    public static boolean preview(AbstractContainerMenu menu, Player player, CraftingContainer inputs, ResultContainer result) {
        if (!(menu instanceof CraftingMenu table) || !(player instanceof ServerPlayer maker)
                || table.getSlot(1).container != inputs || table.getSlot(0).container != result) return false;
        var slot = (Preview) table.getSlot(0);
        slot.jr$design(null);
        var grid = inputs.asCraftInput();
        var holder = matching(maker, grid);
        if (holder == null || !(holder.value() instanceof RuinRecipe recipe)) {
            if (grid.width() == 3 && grid.height() == 2 && grid.getItem(4).is(Items.LEATHER_BOOTS)) {
                var boots = maker.serverLevel().getRecipeManager().byKey(RuinRecipe.id("trail_boots")).orElse(null);
                if (boots != null && boots.value() instanceof RuinRecipe pair && pair.boots() && pair.exceptBoots(grid)
                        && authorized(table, maker, boots, pair)) maker.displayClientMessage(Component.translatable(PLAIN), true);
            }
            return false;
        }
        ItemStack output = ItemStack.EMPTY;
        result.setRecipeUsed(null);
        var expected = current(table, maker, holder, recipe) ? recipe.resultFor(maker) : ItemStack.EMPTY;
        if (!expected.isEmpty() && result.setRecipeUsed(player.level(), maker, holder)) {
            output = expected;
            slot.jr$design(recipe);
        }
        result.setItem(0, output);
        menu.setRemoteSlot(0, output);
        if (maker.connection != null && maker.connection.player == maker && !maker.hasDisconnected())
            maker.connection.send(new ClientboundContainerSetSlotPacket(menu.containerId, menu.incrementStateId(), 0, output));
        return true;
    }

    /** A real two-item vanilla repair is not manufacture from raw materials. No anonymous slot fallback. */
    private static boolean repair(AbstractContainerMenu menu, ServerPlayer maker, RecipeHolder<?> holder, ItemStack output) {
        if (holder == null || !(holder.value() instanceof RepairItemRecipe recipe)
                || menu != maker.containerMenu || !menu.stillValid(maker)
                || (menu instanceof InventoryMenu ? menu != maker.inventoryMenu
                        : menu.getSlot(10).container != maker.getInventory())
                || maker.serverLevel().getRecipeManager().byKey(holder.id()).orElse(null) != holder
                || !(menu.getSlot(1).container instanceof CraftingContainer inputs)) return false;
        var input = inputs.asCraftInput();
        return recipe.matches(input, maker.level()) && ItemStack.matches(recipe.assemble(input, maker.registryAccess()), output);
    }

    /** Covers normal, number key, throw, and each individual pass of shift-click's loop. */
    public static boolean refuse(AbstractContainerMenu menu, Player player, int slot) {
        if (slot != 0 || !(menu instanceof CraftingMenu || menu instanceof InventoryMenu)
                || !(player instanceof ServerPlayer maker)
                || !(menu.getSlot(0).container instanceof ResultContainer result)) return false;
        var stack = result.getItem(0);
        var slotProof = (Preview) menu.getSlot(0);
        var proof = slotProof.jr$design();
        if (stack.isEmpty() || ((proof == null || !proof.den()) && !RuinRecipe.guarded(stack))) return false;
        var holder = result.getRecipeUsed();
        if (RuinRecipe.denOutput(stack) || (proof != null && proof.den())) {
            if (proof == null && repair(menu, maker, holder, stack)) return false;
        } else if (!(menu instanceof CraftingMenu) || !RuinRecipe.reliefOutput(stack) && proof == null
                && (holder == null || !(holder.value() instanceof RuinRecipe))) return false;
        if (menu instanceof CraftingMenu table && holder != null
                && table.getSlot(1).container instanceof CraftingContainer inputs) {
            var grid = inputs.asCraftInput();
            if (holder.value() instanceof RuinRecipe recipe && proof == recipe && recipe.makes(stack)
                    && recipe.fits(grid) && current(table, maker, holder, recipe)
                    && ItemStack.matches(recipe.resultFor(maker), stack)
                    && (!maker.level().getGameRules().getBoolean(GameRules.RULE_LIMITED_CRAFTING)
                        || maker.getRecipeBook().contains(holder))) return false;
        }
        slotProof.jr$design(null);
        result.setRecipeUsed(null);
        result.setItem(0, ItemStack.EMPTY);
        // Refuse this click. A valid new selection can only be taken by a later click.
        if (holder != null && holder.value() instanceof RuinRecipe recipe && recipe.relief()
                && player.containerMenu == menu) refreshRelief(maker);
        menu.broadcastFullState();
        return true;
    }

    public static boolean allowPlacement(AbstractContainerMenu menu, ServerPlayer player, RecipeHolder<?> holder) {
        if (holder == null || !(holder.value() instanceof RuinRecipe recipe)) return true;
        if (!(menu instanceof CraftingMenu table) || !authorized(table, player, holder, recipe)
                || !player.getRecipeBook().contains(holder)) return false;
        if (!recipe.boots()) return true;
        // Vanilla StackedContents counts item IDs alone. Do not even move other materials for a modified pair.
        var plain = new ItemStack(Items.LEATHER_BOOTS);
        if (player.getInventory().findSlotMatchingUnusedItem(plain) >= 0) return true;
        boolean modified = false;
        for (int i = 1; i <= 9; i++) {
            var input = table.getSlot(i).getItem();
            if (ItemStack.isSameItemSameComponents(input, plain)) return true;
            if (input.is(Items.LEATHER_BOOTS)) modified = true;
        }
        if (modified || player.getInventory().items.stream().anyMatch(x -> x.is(Items.LEATHER_BOOTS))) {
            player.displayClientMessage(Component.translatable(PLAIN), true);
            return false;
        }
        return true; // With no pair, keep the normal recipe book ghost pattern.
    }

    /** Preserve the book's normal second-click stacking logic for the personal 3x3 menu. */
    public static boolean bookMatches(CraftingMenu table, Player player, CraftingContainer inputs, RecipeHolder<?> holder) {
        return player instanceof ServerPlayer owner && holder.value() instanceof RuinRecipe recipe
                && recipe.fits(inputs.asCraftInput()) && authorized(table, owner, holder, recipe);
    }
}
