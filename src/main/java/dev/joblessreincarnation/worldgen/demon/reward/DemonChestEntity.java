package dev.joblessreincarnation.worldgen.demon.reward;

import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Plain storage. A LootTable field in imported NBT is never consulted. */
final class DemonChestEntity extends BaseContainerBlockEntity implements WorldlyContainer {
    private static final int SIZE = 27;
    private static final int[] ALL = IntStream.range(0, SIZE).toArray();
    private static final int[] NONE = new int[0];
    // Present only on unopened generated boxes. Never copied to an item or inferred from empty slots.
    private @Nullable CompoundTag pending;
    private static final String BREAK_GUARD = "breakGuard";
    private boolean clientGuard;
    private boolean rolling;
    private NonNullList<ItemStack> stacks = NonNullList.withSize(SIZE, ItemStack.EMPTY);
    private final ContainerOpenersCounter viewers = new ContainerOpenersCounter() {
        @Override protected boolean isOwnContainer(Player p) {
            return !p.isSpectator() && p.containerMenu instanceof ChestMenu menu
                    && menu.getContainer() == DemonChestEntity.this && stillValid(p);
        }

        @Override protected void onOpen(Level world, BlockPos pos, BlockState state) {
            lid(true, true);
        }

        @Override protected void onClose(Level world, BlockPos pos, BlockState state) {
            lid(false, true);
        }

        @Override protected void openerCountChanged(Level world, BlockPos pos, BlockState state, int oldCount, int count) {}
    };

    DemonChestEntity(BlockPos pos, BlockState state) {
        super(DemonChests.TYPE.get(), pos, state);
    }

    boolean sealed() { return DemonChestBlock.sealed(getBlockState()); }

    boolean restricted() { return sealed() || pending != null; }

    @Nullable CompoundTag denMarker() {
        return pending != null && getBlockState().is(DemonChests.get("coyote_seal_chest")) ? pending.copy() : null;
    }

    // Keep client mining prediction consistent without sending the receipt, inventory or world ID.
    boolean guardBreak() { return restricted() || level != null && level.isClientSide && clientGuard; }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putBoolean(BREAK_GUARD, pending != null);
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        clientGuard = tag.getBoolean(BREAK_GUARD);
    }

    @Override public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet,
                                       HolderLookup.Provider registries) {
        handleUpdateTag(packet.getTag(), registries);
    }

    private boolean matches(IslandCaches.Tier tier, UUID world) {
        var state = getBlockState();
        return pending != null && pending.hasUUID("world") && world.equals(pending.getUUID("world"))
                && pending.contains("pos", Tag.TAG_LONG) && pending.getLong("pos") == worldPosition.asLong()
                && pending.getString("id").equals(tier.block) && state.is(DemonChests.get(tier.block))
                && pending.getString("face").equals(state.getValue(DemonChestBlock.FACING).getName())
                && !state.getValue(DemonChestBlock.OPEN) && !sealed();
    }

    boolean unpack(IslandCaches.Tier tier, UUID world) {
        if (rolling || isRemoved() || !(level instanceof ServerLevel server) || !server.getServer().isSameThread()
                || !matches(tier, world) || !super.isEmpty()) return false;
        rolling = true;
        try {
            var supplies = IslandCaches.roll(server, worldPosition, tier, world);
            if (supplies == null || isRemoved() || server.getBlockEntity(worldPosition) != this
                    || !matches(tier, world) || !super.isEmpty()) return false;
            // Save inventory and dismissal of the pending marker in the same block entity.
            for (int s = 0; s < SIZE; s++) stacks.set(s, supplies.getItem(s));
            pending = null;
            setChanged();
            invalidateCapabilities();
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            return true;
        } finally {
            rolling = false;
        }
    }

    @Override public void setBlockState(BlockState state) {
        boolean changed = sealed() != DemonChestBlock.sealed(state);
        super.setBlockState(state);
        if (changed && level != null) {
            invalidateCapabilities();
            if (!level.isClientSide && state.getValue(DemonChestBlock.OPEN))
                level.scheduleTick(worldPosition, state.getBlock(), 1);
        }
    }

    @Override public boolean onlyOpCanSetNbt() { return true; }

    @Override protected Component getDefaultName() { return getBlockState().getBlock().getName(); }
    @Override public int getContainerSize() { return SIZE; }
    @Override protected NonNullList<ItemStack> getItems() { return stacks; }
    @Override protected void setItems(NonNullList<ItemStack> items) { stacks = items; }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.loadAdditional(tag, provider);
        pending = tag.contains(IslandCaches.SOURCE) ? tag.getCompound(IslandCaches.SOURCE).copy() : null;
        stacks = NonNullList.withSize(SIZE, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(tag, stacks, provider);
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider provider) {
        super.saveAdditional(tag, provider);
        if (pending != null) tag.put(IslandCaches.SOURCE, pending.copy());
        ContainerHelper.saveAllItems(tag, stacks, provider);
    }

    @Override public boolean stillValid(Player player) {
        return !isRemoved() && !sealed() && level != null && level == player.level() && super.stillValid(player);
    }

    @Override public boolean canOpen(Player player) {
        return stillValid(player) && super.canOpen(player);
    }

    @Override protected @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory) {
        if (sealed()) return null;
        if (pending != null && (!(inventory.player instanceof ServerPlayer viewer)
                || !IslandCaches.open(viewer, this, pending))) {
            inventory.player.displayClientMessage(Component.translatable(
                    "message.jobless_reincarnation.demon_chest.unavailable"), true);
            return null;
        }
        return ChestMenu.threeRows(id, inventory, this);
    }

    @Override public void startOpen(Player player) {
        if (level != null && !level.isClientSide && !player.isSpectator() && stillValid(player))
            viewers.incrementOpeners(player, level, worldPosition, getBlockState());
    }

    @Override public void stopOpen(Player player) {
        if (level != null && !level.isClientSide && !isRemoved() && !player.isSpectator() && viewers.getOpenerCount() > 0)
            viewers.decrementOpeners(player, level, worldPosition, getBlockState());
    }

    private void lid(boolean open, boolean sound) {
        if (level == null || level.isClientSide || isRemoved() || level.getBlockEntity(worldPosition) != this) return;
        var state = getBlockState();
        if (open && sealed() || state.getValue(DemonChestBlock.OPEN) == open) return;
        level.setBlock(worldPosition, state.setValue(DemonChestBlock.OPEN, open), Block.UPDATE_CLIENTS);
        if (sound) level.playSound(null, worldPosition, open ? SoundEvents.CHEST_OPEN : SoundEvents.CHEST_CLOSE,
                SoundSource.BLOCKS, .5F, 1.0F);
    }

    @Override public void onLoad() {
        super.onLoad();
        // A saved open model does not mean a live menu survived the chunk reload.
        if (level != null && !level.isClientSide && getBlockState().getValue(DemonChestBlock.OPEN))
            level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
    }

    void recheck() {
        if (level == null || level.isClientSide || isRemoved()) return;
        viewers.recheckOpeners(level, worldPosition, getBlockState());
        lid(!sealed() && viewers.getOpenerCount() > 0, false);
    }

    // Guard both vanilla sided transfer and existing item-handler references after a state change.
    @Override public int[] getSlotsForFace(Direction face) { return restricted() ? NONE : ALL; }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) { return !restricted(); }
    @Override public boolean canTakeItem(Container target, int slot, ItemStack stack) { return !restricted(); }
    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) { return !restricted(); }
    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) { return !restricted(); }
    @Override public boolean isEmpty() { return restricted() || super.isEmpty(); }
    @Override public ItemStack getItem(int slot) { return restricted() ? ItemStack.EMPTY : super.getItem(slot); }
    @Override public ItemStack removeItem(int slot, int count) {
        return restricted() ? ItemStack.EMPTY : super.removeItem(slot, count);
    }
    @Override public ItemStack removeItemNoUpdate(int slot) {
        return restricted() ? ItemStack.EMPTY : super.removeItemNoUpdate(slot);
    }
    @Override public void setItem(int slot, ItemStack stack) { if (!restricted()) super.setItem(slot, stack); }
    @Override public void clearContent() { if (!restricted()) { super.clearContent(); setChanged(); } }
}
