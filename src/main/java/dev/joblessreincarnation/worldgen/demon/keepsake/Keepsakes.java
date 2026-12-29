package dev.joblessreincarnation.worldgen.demon.keepsake;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class Keepsakes {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD);
    private static final Supplier<Block> RELIEF = add("island_relief");
    private static final Supplier<Block> LAMP = add("commemorative_mine_lamp");
    private static final Supplier<BlockEntityType<KeepsakeEntity>> TYPE = ENTITIES.register("island_keepsake",
            () -> BlockEntityType.Builder.of(KeepsakeEntity::new, relief(), lamp()).build(null));

    private Keepsakes() {}

    private static Supplier<Block> add(String id) {
        Supplier<Block> block = BLOCKS.register(id, () -> DemonFixtures.keepsake(id));
        ITEMS.register(id, () -> new Souvenir(block.get()));
        return block;
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    public static void display(CreativeModeTab.Output out) {
        out.accept(relief());
        out.accept(lamp());
    }

    public static BlockEntityType<KeepsakeEntity> type() { return TYPE.get(); }
    public static Block relief() { return RELIEF.get(); }
    public static Block lamp() { return LAMP.get(); }
    public static ItemStack relief(int mark) { return marked(relief(), mark); }
    public static ItemStack lamp(int mark) { return marked(lamp(), mark); }

    private static ItemStack marked(Block block, int mark) {
        if (!CoastMark.valid(mark)) return ItemStack.EMPTY;
        var result = new ItemStack(block);
        result.set(DataComponents.CUSTOM_DATA, CoastMark.data(mark));
        return result;
    }

    private static final class Souvenir extends BlockItem {
        Souvenir(Block block) { super(block, new Properties()); }

        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            super.appendHoverText(stack, context, lines, flag);
            int mark = CoastMark.of(stack);
            if (!CoastMark.valid(mark)) return;
            lines.add(Component.empty().append(CoastMark.label(mark)).withStyle(ChatFormatting.GOLD));
            if (getBlock() == relief()) lines.add(Component.translatable("tooltip.jobless_reincarnation.island.relief")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
