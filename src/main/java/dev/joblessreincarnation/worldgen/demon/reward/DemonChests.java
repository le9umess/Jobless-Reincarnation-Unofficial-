package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Storage only. No loot assignment, world hooks or personal rewards. */
public final class DemonChests {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD);
    private static final Map<String, Supplier<? extends Block>> TYPES = new LinkedHashMap<>();

    static {
        add("camp_crate", () -> new DemonChestBlock(wood(), 8.54));
        add("workshop_chest", () -> new DemonChestBlock(wood(), 10.38));
        add("spiral_coffer", () -> new DemonChestBlock(properties().mapColor(MapColor.STONE)
                .strength(3.0F, 6.0F).sound(SoundType.STONE), 9.125));
        add("coyote_seal_chest", () -> new DemonChestBlock.Clasp(wood()));
    }

    static final Supplier<BlockEntityType<DemonChestEntity>> TYPE = ENTITIES.register("demon_chest",
            () -> BlockEntityType.Builder.of(DemonChestEntity::new,
                    TYPES.values().stream().map(Supplier::get).toArray(Block[]::new)).build(null));

    private static BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of().noOcclusion().pushReaction(PushReaction.BLOCK).noLootTable();
    }

    private static BlockBehaviour.Properties wood() {
        return properties().mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD);
    }

    private static void add(String id, Supplier<DemonChestBlock> factory) {
        var block = BLOCKS.register(id, factory);
        TYPES.put(id, block);
        ITEMS.registerSimpleBlockItem(id, block);
    }

    public static Block get(String shortId) {
        var entry = TYPES.get(shortId);
        if (entry == null) throw new IllegalArgumentException("Unknown demon chest " + shortId);
        return entry.get();
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        bus.addListener(DemonChests::capabilities);
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, TYPE.get(),
                (box, side) -> box.restricted() ? null : new InvWrapper(box));
    }

    private DemonChests() {}
}
