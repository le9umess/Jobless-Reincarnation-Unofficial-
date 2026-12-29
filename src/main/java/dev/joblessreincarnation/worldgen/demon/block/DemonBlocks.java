package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/** Shared terrain palette. This does not populate any existing town loot or recipe. */
public final class DemonBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(JoblessReincarnation.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(JoblessReincarnation.MOD_ID);
    private static final Map<String, DeferredBlock<Block>> PALETTE = new LinkedHashMap<>();
    private static final Set<String> WITH_LORE = Set.of(
            "camp_stone_hearth", "carved_bone_signpost", "windbent_sapling", "stonebark_sapling", "drying_rack");

    static {
        add("dry_red_earth", id -> new Block(soil(MapColor.TERRACOTTA_RED,SoundType.ROOTED_DIRT)));
        add("cracked_red_earth", id -> new Block(soil(MapColor.TERRACOTTA_RED,SoundType.ROOTED_DIRT)));
        add("sunbaked_earth", id -> new Block(soil(MapColor.TERRACOTTA_RED,SoundType.ROOTED_DIRT)));
        add("windblown_sand", id -> new Block(soil(MapColor.SAND,SoundType.SAND)));
        add("coarse_red_sand", id -> new Block(soil(MapColor.TERRACOTTA_ORANGE,SoundType.GRAVEL)));
        add("gravel_wash_stone", id -> new Block(soil(MapColor.TERRACOTTA_ORANGE,SoundType.GRAVEL)));
        add("dry_salt_crust", id -> new Block(stone(MapColor.TERRACOTTA_WHITE)));
        add("halite_stone", id -> new Block(stone(MapColor.TERRACOTTA_WHITE)));
        add("ochre_shale", id -> new Block(stone(MapColor.TERRACOTTA_ORANGE)));
        add("chalkstone", id -> new Block(stone(MapColor.TERRACOTTA_WHITE)));
        add("charcoal_basalt", id -> new Block(stone(MapColor.TERRACOTTA_GRAY)));
        add("stagnant_violetstone", id -> new Block(stone(MapColor.TERRACOTTA_PURPLE)));
        add("branched_monolith", id -> new RotatedPillarBlock(stone(MapColor.TERRACOTTA_BROWN)));
        add("crystal_dust_earth", id -> new Block(soil(MapColor.TERRACOTTA_RED,SoundType.ROOTED_DIRT)));
        add("windbent_log", id -> new Bark(wood(), "stripped_" + id));
        add("stripped_windbent_log", id -> new RotatedPillarBlock(wood()));
        add("windbent_planks", id -> new Block(wood()));
        add("windbent_leaves", id -> new LeavesBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_LEAVES).noOcclusion()));
        add("windbent_sapling", id -> DemonFlora.create(id));
        add("windbent_slab", id -> new SlabBlock(wood()));
        add("windbent_stairs", id -> new StairBlock(get("windbent_planks").defaultBlockState(),wood()));
        add("windbent_fence", id -> new FenceBlock(wood()));
        add("stonebark_log", id -> new Bark(wood(), "stripped_" + id));
        add("stripped_stonebark_log", id -> new RotatedPillarBlock(wood()));
        add("stonebark_planks", id -> new Block(wood()));
        add("stonebark_leaves", id -> new LeavesBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_LEAVES).noOcclusion()));
        add("stonebark_sapling", id -> DemonFlora.create(id));
        add("stonebark_slab", id -> new SlabBlock(wood()));
        add("stonebark_stairs", id -> new StairBlock(get("stonebark_planks").defaultBlockState(),wood()));
        add("stonebark_fence", id -> new FenceBlock(wood()));
        add("withered_tuft", id -> DemonFlora.create(id));
        add("hookthorn_bush", id -> DemonFlora.create(id));
        add("salt_whisker", id -> DemonFlora.create(id));
        add("rockfilm_lichen", id -> DemonFlora.create(id));
        add("droopleaf_crop", id -> DemonFlora.create(id));
        add("tooth_flower", id -> DemonFixtures.create(id));
        add("coarse_salt_ore", id -> new Block(stone(MapColor.TERRACOTTA_WHITE)));
        add("spiral_fossil", id -> new RotatedPillarBlock(stone(MapColor.SAND)));
        add("ochre_iron_ore", id -> new Block(stone(MapColor.TERRACOTTA_BROWN).strength(3,3)));
        add("afterglow_schist", id -> new Block(stone(MapColor.TERRACOTTA_PURPLE).lightLevel(s -> 3)));
        add("directional_mine_lamp", id -> DemonFixtures.create(id));
        add("camp_stone_hearth", id -> DemonFixtures.create(id));
        add("drying_rack", id -> DemonFixtures.create(id));
        add("ochre_iron_ladder", id -> DemonFixtures.create(id));
        add("trestle_support", id -> DemonFixtures.create(id));
        add("carved_bone_signpost", id -> DemonFixtures.create(id));
        add("spiral_wall_panel", id -> DemonFixtures.create(id));
        add("ochre_rock_bricks", id -> new Block(stone(MapColor.TERRACOTTA_ORANGE)));
        add("ochre_rock_brick_stairs", id -> new StairBlock(get("ochre_rock_bricks").defaultBlockState(),stone(MapColor.TERRACOTTA_ORANGE)));
        add("ochre_rock_brick_slab", id -> new SlabBlock(stone(MapColor.TERRACOTTA_ORANGE)));
        add("ochre_rock_brick_wall", id -> new WallBlock(stone(MapColor.TERRACOTTA_ORANGE)));
        add("charrock_bricks", id -> new Block(stone(MapColor.TERRACOTTA_GRAY)));
        add("charrock_brick_stairs", id -> new StairBlock(get("charrock_bricks").defaultBlockState(),stone(MapColor.TERRACOTTA_GRAY)));
        add("charrock_brick_slab", id -> new SlabBlock(stone(MapColor.TERRACOTTA_GRAY)));
        add("charrock_brick_wall", id -> new WallBlock(stone(MapColor.TERRACOTTA_GRAY)));
        add("giant_shell_ridge", id -> DemonFixtures.create(id));
        add("giant_shell_eave", id -> DemonFixtures.create(id));
        add("black_iron_bricks", id -> new Block(blackIron()));
        add("cracked_black_iron_bricks", id -> new Block(blackIron()));
        add("black_iron_pillar", id -> new Block(blackIron()));
        add("black_iron_lit_window", id -> new Block(blackIron().lightLevel(state -> 3)));
    }

    private static void add(String name, Function<String,Block> factory) {
        var block = BLOCKS.register(name, () -> factory.apply(name));
        PALETTE.put(name,block);
        if (WITH_LORE.contains(name)) {
            var line = Component.translatable("tooltip." + JoblessReincarnation.MOD_ID + "." + name)
                    .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false));
            ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()
                    .component(DataComponents.LORE, new ItemLore(List.of(line)))));
        } else {
            ITEMS.registerSimpleBlockItem(name, block);
        }
    }

    public static Block get(String name) {
        var block = PALETTE.get(name);
        if (block == null) throw new IllegalArgumentException("Unknown terrain block " + name);
        return block.get();
    }

    public static List<String> names() { return List.copyOf(PALETTE.keySet()); }

    public static void display(CreativeModeTab.Output tab) {
        for (var block : PALETTE.values()) tab.accept(block.get());
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
    }

    private static BlockBehaviour.Properties soil(MapColor color, SoundType sound) {
        return BlockBehaviour.Properties.of().mapColor(color).strength(.65F).sound(sound);
    }

    private static BlockBehaviour.Properties stone(MapColor color) {
        return BlockBehaviour.Properties.of().mapColor(color).strength(1.6F,6F)
                .requiresCorrectToolForDrops().sound(SoundType.STONE);
    }

    // Keep stone-brick mining and occlusion. Only the blast resistance matches obsidian.
    private static BlockBehaviour.Properties blackIron() {
        return BlockBehaviour.Properties.ofFullCopy(Blocks.STONE_BRICKS).mapColor(MapColor.COLOR_BLACK)
                .explosionResistance(Blocks.OBSIDIAN.getExplosionResistance());
    }

    private static BlockBehaviour.Properties wood() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2F,3F)
                .sound(SoundType.WOOD).ignitedByLava();
    }

    private static final class Bark extends RotatedPillarBlock {
        private final String peeled;
        Bark(Properties properties, String peeled) {
            super(properties);
            this.peeled = peeled;
        }

        @Override public @Nullable BlockState getToolModifiedState(BlockState state, UseOnContext context,
                                                                   ItemAbility action, boolean simulate) {
            if (action == ItemAbilities.AXE_STRIP && context.getItemInHand().canPerformAction(action)) {
                return DemonBlocks.get(peeled).defaultBlockState().setValue(AXIS,state.getValue(AXIS));
            }
            return super.getToolModifiedState(state,context,action,simulate);
        }
    }

    private DemonBlocks() {}
}
