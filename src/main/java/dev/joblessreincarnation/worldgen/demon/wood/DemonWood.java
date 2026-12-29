package dev.joblessreincarnation.worldgen.demon.wood;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.dispenser.BoatDispenseItemBehavior;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class DemonWood {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(JoblessReincarnation.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(JoblessReincarnation.MOD_ID);

    static final Family STONEBARK = family("stonebark", () -> DemonBoatTypes.STONEBARK.getValue());
    static final Family WINDBENT = family("windbent", () -> DemonBoatTypes.WINDBENT.getValue());
    static final List<Family> FAMILIES = List.of(STONEBARK, WINDBENT);

    private DemonWood() {}

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener(DemonWood::setup);
    }

    public static void display(CreativeModeTab.Output output) {
        for (Family wood : FAMILIES) {
            output.accept(wood.door().get());
            output.accept(wood.trapdoor().get());
            output.accept(wood.fenceGate().get());
            output.accept(wood.button().get());
            output.accept(wood.pressurePlate().get());
            output.accept(wood.boat().get());
        }
    }

    private static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            FireBlock fire = (FireBlock) Blocks.FIRE;
            for (Family wood : FAMILIES) {
                DispenserBlock.registerBehavior(wood.boat().get(), new BoatDispenseItemBehavior(wood.boatType().get()));
                // Match the standard wooden fence gates' explicit fire entry.
                fire.setFlammable(wood.fenceGate().get(), 5, 20);
            }
        });
    }

    private static Family family(String name, Supplier<Boat.Type> boatType) {
        String typeId = JoblessReincarnation.MOD_ID + ":" + name;
        BlockSetType blocks = BlockSetType.register(new BlockSetType(typeId));
        WoodType wood = WoodType.register(new WoodType(typeId, blocks));
        String doorId = name + "_door";
        var door = BLOCKS.register(doorId, () -> new DoorBlock(blocks,
                woodProperties().strength(3.0F).noOcclusion().pushReaction(PushReaction.DESTROY)));
        ITEMS.register(doorId, () -> new DoubleHighBlockItem(door.get(), new Item.Properties()));
        return new Family(name, boatType, door,
                product(name + "_trapdoor", () -> new TrapDoorBlock(blocks,
                        woodProperties().strength(3.0F).noOcclusion().isValidSpawn((state, level, pos, type) -> false))),
                product(name + "_fence_gate", () -> new FenceGateBlock(wood,
                        woodProperties().forceSolidOn().strength(2.0F, 3.0F))),
                product(name + "_button", () -> new ButtonBlock(blocks, 30,
                        woodProperties().noCollission().strength(0.5F).pushReaction(PushReaction.DESTROY))),
                product(name + "_pressure_plate", () -> new PressurePlateBlock(blocks,
                        woodProperties().forceSolidOn().noCollission().strength(0.5F).pushReaction(PushReaction.DESTROY))),
                ITEMS.register(name + "_boat", () -> new BoatItem(false, boatType.get(), new Item.Properties().stacksTo(1))));
    }

    private static <T extends Block> DeferredBlock<T> product(String id, Supplier<T> factory) {
        DeferredBlock<T> block = BLOCKS.register(id, factory);
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    private static BlockBehaviour.Properties woodProperties() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).instrument(NoteBlockInstrument.BASS)
                .sound(SoundType.WOOD).ignitedByLava();
    }

    record Family(String name, Supplier<Boat.Type> boatType, DeferredBlock<DoorBlock> door,
                  DeferredBlock<TrapDoorBlock> trapdoor, DeferredBlock<FenceGateBlock> fenceGate,
                  DeferredBlock<ButtonBlock> button, DeferredBlock<PressurePlateBlock> pressurePlate,
                  DeferredItem<BoatItem> boat) {}
}
