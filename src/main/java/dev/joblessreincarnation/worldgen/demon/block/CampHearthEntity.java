package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.JourneyCamp;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CampfireCookingRecipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Four separate one-item cooking slots. The server owns all mutations and cooking time. */
public final class CampHearthEntity extends BlockEntity {
    private static final int SLOTS = 4;
    private static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, JoblessReincarnation.MOD_ID);
    private static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CampHearthEntity>> HEARTH =
            TYPES.register("camp_stone_hearth", () -> BlockEntityType.Builder.of(CampHearthEntity::new,
                    DemonBlocks.get("camp_stone_hearth")).build(null));

    private final NonNullList<ItemStack> food = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private final int[] progress = new int[SLOTS];
    private final int[] duration = new int[SLOTS];
    private final RecipeManager.CachedCheck<SingleRecipeInput, CampfireCookingRecipe> recipes =
            RecipeManager.createCheck(RecipeType.CAMPFIRE_COOKING);

    public static void register(IEventBus bus) { TYPES.register(bus); }

    public static BlockEntityType<CampHearthEntity> type() { return HEARTH.get(); }

    public CampHearthEntity(BlockPos pos, BlockState state) {
        super(type(), pos, state);
    }

    /** Existing stack reference for the renderer. The renderer must treat it as read-only. */
    public ItemStack food(int slot) { return food.get(slot); }

    public boolean hasRawMeat() {
        for (var portion : food) if (JourneyCamp.raw(portion)) return true;
        return false;
    }

    boolean placeFood(ServerLevel server, Player player, ItemStack hand, int cookingTime) {
        if (hand.isEmpty() || !isCurrent(server)) return false;
        for (int slot = 0; slot < SLOTS; slot++) {
            if (!food.get(slot).isEmpty()) continue;
            food.set(slot, hand.consumeAndReturn(1, player));
            progress[slot] = 0;
            duration[slot] = Math.max(1, cookingTime);
            setChanged();
            syncFood(server);
            if (player instanceof ServerPlayer cook)
                JourneyCamp.started(server, this, cook, food.get(slot));
            server.gameEvent(GameEvent.BLOCK_CHANGE, worldPosition, GameEvent.Context.of(player, getBlockState()));
            return true;
        }
        return false;
    }

    void cook(ServerLevel server) {
        cook(server, JourneyCamp::fire, JourneyCamp::cooked);
    }

    @FunctionalInterface
    interface Meal {
        void cooked(ServerLevel level, BlockPos pos, ItemStack raw, ItemStack cooked);
    }

    void cook(ServerLevel server, BiPredicate<ServerLevel, BlockPos> fire, Meal meal) {
        if (!isCurrent(server)) return;
        boolean advanced = false;
        boolean finished = false;
        for (int slot = 0; slot < SLOTS; slot++) {
            var raw = food.get(slot);
            if (raw.isEmpty()) continue;
            var input = new SingleRecipeInput(raw);
            if (duration[slot] <= 0) {
                // A slot read without valid timing starts from the current recipe, if one still exists.
                var recipe = recipes.getRecipeFor(input, server);
                if (recipe.isEmpty()) {
                    dropSlot(server, slot, raw);
                    finished = true;
                    continue;
                }
                duration[slot] = Math.max(1, recipe.get().value().getCookingTime());
            }
            if (progress[slot] < duration[slot]) {
                progress[slot]++;
                advanced = true;
            }
            if (progress[slot] < duration[slot]) continue;

            var result = recipes.getRecipeFor(input, server)
                    .map(recipe -> recipe.value().assemble(new SingleRecipeInput(raw.copy()), server.registryAccess()))
                    .orElse(ItemStack.EMPTY);
            if (!isCurrent(server) || food.get(slot) != raw) return;
            if (result.isEmpty()) result = raw;
            if (!result.isItemEnabled(server.enabledFeatures())) continue;
            if (isRoast(raw, result) && fire.test(server, worldPosition)) {
                serveRoast(server, slot, raw, result, fire, meal);
            } else {
                dropSlot(server, slot, result);
            }
            if (!isCurrent(server)) return;
            finished = true;
        }
        if (advanced) setChanged();
        if (finished) {
            syncFood(server);
            server.gameEvent(GameEvent.BLOCK_CHANGE, worldPosition, GameEvent.Context.of(getBlockState()));
        }
    }

    private void serveRoast(ServerLevel server, int slot, ItemStack raw, ItemStack result,
                            BiPredicate<ServerLevel, BlockPos> fire, Meal meal) {
        // Containers.dropItemStack splits the stack to empty and hides addFreshEntity's result.
        // Clear first so reentrant removal cannot release a second serving.
        var portion = raw.copy();
        var cooked = result.copy();
        var drop = new ItemEntity(server, worldPosition.getX() + .5, worldPosition.getY() + .5,
                worldPosition.getZ() + .5, cooked.copy());
        clearSlot(slot);
        if (!server.addFreshEntity(drop)) {
            // A veto must not award a meal or retry every tick. Reset this portion to uncooked.
            if (isCurrent(server) && food.get(slot).isEmpty()) {
                food.set(slot, portion);
                setChanged();
            } else {
                Containers.dropItemStack(server, worldPosition.getX(), worldPosition.getY(),
                        worldPosition.getZ(), portion);
            }
            return;
        }
        if (!drop.isRemoved() && server.getEntity(drop.getUUID()) == drop && ItemStack.matches(drop.getItem(), cooked)
                && isCurrent(server) && fire.test(server, worldPosition)) {
            meal.cooked(server, worldPosition.immutable(), portion, cooked);
        }
    }

    static boolean isRoast(ItemStack raw, ItemStack cooked) {
        if (raw.isEmpty() || raw.getCount() != 1 || cooked.isEmpty() || ItemStack.isSameItem(raw, cooked)
                || cooked.getCount() > cooked.getMaxStackSize()) return false;
        if (raw.is(DemonSupplies.get("raw_tortoise_meat"))) return cooked.is(DemonSupplies.get("cooked_tortoise_meat"));
        if (raw.is(DemonSupplies.get("raw_coyote_meat"))) return cooked.is(DemonSupplies.get("cooked_coyote_meat"));
        return raw.is(Tags.Items.FOODS_RAW_MEAT) && cooked.is(Tags.Items.FOODS_COOKED_MEAT);
    }

    void dropUncooked(ServerLevel server) {
        for (int slot = 0; slot < SLOTS; slot++) {
            var raw = food.get(slot);
            if (!raw.isEmpty()) dropSlot(server, slot, raw);
        }
    }

    private boolean isCurrent(ServerLevel server) {
        return getLevel() == server && !isRemoved() && DemonFixtures.hearthBurning(getBlockState())
                && server.getServer().isSameThread();
    }

    private void clearSlot(int slot) {
        // Clear the owner before spawning the drop. A second removal can only see an empty slot.
        food.set(slot, ItemStack.EMPTY);
        progress[slot] = 0;
        duration[slot] = 0;
        setChanged();
    }

    private void dropSlot(ServerLevel server, int slot, ItemStack stack) {
        clearSlot(slot);
        Containers.dropItemStack(server, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), stack);
    }

    private void syncFood(ServerLevel server) {
        var state = getBlockState();
        server.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        food.clear();
        ContainerHelper.loadAllItems(tag, food, registries);
        int[] storedProgress = tag.getIntArray("CookingTimes");
        int[] storedDuration = tag.getIntArray("CookingTotalTimes");
        for (int slot = 0; slot < SLOTS; slot++) {
            int total = food.get(slot).isEmpty() || slot >= storedDuration.length ? 0 : Math.max(0, storedDuration[slot]);
            duration[slot] = total;
            progress[slot] = slot < storedProgress.length ? Math.clamp(storedProgress[slot], 0, total) : 0;
        }
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ContainerHelper.saveAllItems(tag, food, registries);
        tag.putIntArray("CookingTimes", progress.clone());
        tag.putIntArray("CookingTotalTimes", duration.clone());
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return ContainerHelper.saveAllItems(new CompoundTag(), food, registries);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
