package dev.joblessreincarnation.worldgen.demon.wood;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.function.Supplier;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.common.asm.enumextension.EnumProxy;

/** Loader parameters evaluated while the vanilla boat enum initializes. Registry access is deferred. */
public final class DemonBoatTypes {
    public static final EnumProxy<Boat.Type> STONEBARK = parameters("stonebark", () -> DemonWood.STONEBARK.boat().get());
    public static final EnumProxy<Boat.Type> WINDBENT = parameters("windbent", () -> DemonWood.WINDBENT.boat().get());

    private DemonBoatTypes() {}

    private static EnumProxy<Boat.Type> parameters(String name, Supplier<Item> boatItem) {
        Supplier<Block> planks = () -> DemonBlocks.get(name + "_planks");
        Supplier<Item> chestBoatItem = () -> Items.AIR;
        Supplier<Item> sticks = () -> Items.STICK;
        return new EnumProxy<>(Boat.Type.class, planks, JoblessReincarnation.MOD_ID + ":" + name,
                boatItem, chestBoatItem, sticks, false);
    }
}
