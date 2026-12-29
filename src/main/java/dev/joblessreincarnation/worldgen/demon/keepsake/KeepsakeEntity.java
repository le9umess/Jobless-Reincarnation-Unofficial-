package dev.joblessreincarnation.worldgen.demon.keepsake;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** A decorative coastline only. No world lookup, ownership, discovery or ticking. */
public final class KeepsakeEntity extends BlockEntity {
    private static final String MARK = "mark";

    public KeepsakeEntity(BlockPos pos, BlockState state) {
        super(Keepsakes.type(), pos, state);
    }

    /** CUSTOM_DATA is the single saved representation, persisted by BlockEntity itself. */
    public int mark() {
        return CoastMark.read(components().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY));
    }

    private void setMark(int value) {
        setComponents(CoastMark.valid(value)
                ? DataComponentMap.builder().set(DataComponents.CUSTOM_DATA, CoastMark.data(value)).build()
                : DataComponentMap.EMPTY);
    }

    /** BlockItem has already applied its component patch. Keep just the canonical appearance. */
    public void placed(ItemStack stack) {
        setMark(CoastMark.of(stack));
        if (level instanceof ServerLevel server) {
            setChanged();
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** Rebuild the one component copied by loot even for an imported or malformed block entity. */
    @Override protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        int value = mark();
        components.set(DataComponents.CUSTOM_DATA, CoastMark.valid(value) ? CoastMark.data(value) : null);
    }

    @Override public boolean onlyOpCanSetNbt() { return true; }

    /** Ctrl-pick adds the custom tag and coordinates separately. This block has no such payload. */
    @Deprecated
    @Override public void removeComponentsFromTag(CompoundTag tag) {
        tag.getAllKeys().clear();
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt(MARK, mark());
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        setMark(tag.contains(MARK, Tag.TAG_INT) ? tag.getInt(MARK) : 0);
    }

    @Override public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet,
                                       HolderLookup.Provider registries) {
        if (packet.getType() == getType() && worldPosition.equals(packet.getPos()))
            handleUpdateTag(packet.getTag(), registries);
    }
}
