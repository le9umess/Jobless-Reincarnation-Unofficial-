package dev.joblessreincarnation.worldgen.demon.block;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.joblessreincarnation.JoblessReincarnation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BlackIronBlockGameTests {
    private static final String MOD = JoblessReincarnation.MOD_ID;
    private static final String BRICKS = "black_iron_bricks";
    private record Piece(String id, boolean capped, int light, String png) {}
    private static final List<Piece> PIECES = List.of(
            new Piece(BRICKS, false, 0, "3f42b2fb75a78c50e598bfbf31e7b49e99635d8c386ed7d7af56c5164ae0d912"),
            new Piece("cracked_black_iron_bricks", false, 0, "04cf4da07064d4fe9a92baeeb20cd60dae6bf36f284944c25d5796a2dcd2857f"),
            new Piece("black_iron_pillar", true, 0, "82818cd8c481c0fca28628b6ba04a2d50a19eb20bf32f643ba8ae0d792b48898"),
            new Piece("black_iron_lit_window", true, 3, "13577a0417505e89345f21e1cc6469b77266df529b4ae804d5731c0d9cc93afe"));

    @GameTest(template = "empty", batch = "blackIron")
    public static void blackIronHasFourCreativeBlocksAndNoRecipeOutputs(GameTestHelper h) {
        var tab = new ArrayList<Item>();
        DemonBlocks.display((stack, visibility) -> tab.add(stack.getItem()));
        var items = new ArrayList<Item>();
        for (var piece : PIECES) {
            var key = ResourceLocation.fromNamespaceAndPath(MOD, piece.id());
            var block = DemonBlocks.get(piece.id());
            var item = block.asItem();
            h.assertTrue(BuiltInRegistries.BLOCK.getKey(block).equals(key)
                    && BuiltInRegistries.ITEM.getKey(item).equals(key)
                    && item instanceof BlockItem placed && placed.getBlock() == block
                    && block.getDescriptionId().equals("block." + MOD + "." + piece.id()), "Identity: " + key);
            h.assertTrue(Collections.frequency(tab, item) == 1, "One creative entry: " + key);
            var stack = new ItemStack(item);
            h.assertFalse(stack.is(ItemTags.STONE_CRAFTING_MATERIALS) || stack.is(ItemTags.STONE_TOOL_MATERIALS),
                    "Finished masonry became raw tool material: " + key);
            items.add(item);
        }
        var level = h.getLevel();
        for (var holder : level.getRecipeManager().getRecipes()) {
            var result = holder.value().getResultItem(level.registryAccess());
            h.assertFalse(items.contains(result.getItem()), "Unexpected black iron output: " + holder.id());
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "blackIron")
    public static void blackIronKeepsStoneMiningAndSingleSelfDropsWithObsidianResistance(GameTestHelper h) {
        var level = h.getLevel();
        var at = h.absolutePos(new BlockPos(2, 2, 2));
        var bricks = Blocks.STONE_BRICKS.defaultBlockState();
        var pick = new ItemStack(Items.WOODEN_PICKAXE);
        var silk = new ItemStack(Items.IRON_PICKAXE);
        var fortune = new ItemStack(Items.DIAMOND_PICKAXE);
        var enchantments = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        silk.enchant(enchantments.getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
        fortune.enchant(enchantments.getHolderOrThrow(Enchantments.FORTUNE), 3);
        for (var piece : PIECES) {
            var block = DemonBlocks.get(piece.id());
            var state = block.defaultBlockState();
            h.assertTrue(block.getStateDefinition().getPossibleStates().size() == 1 && !state.hasBlockEntity()
                    && state.canOcclude() && state.isCollisionShapeFullBlock(level, at)
                    && state.isSolidRender(level, at), "Fixed opaque cube: " + piece.id());
            h.assertTrue(state.getLightEmission(level, at) == piece.light(), "Window-only light: " + piece.id());
            h.assertTrue(block.getExplosionResistance() == Blocks.OBSIDIAN.getExplosionResistance()
                    && state.getDestroySpeed(level, at) == bricks.getDestroySpeed(level, at), "Blast/mining: " + piece.id());
            h.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && state.requiresCorrectToolForDrops()
                    && pick.isCorrectToolForDrops(state) && !new ItemStack(Items.DIAMOND_SHOVEL).isCorrectToolForDrops(state),
                    "Stone-brick tool tier: " + piece.id());
            h.assertTrue(block.getLootTable().location().equals(ResourceLocation.fromNamespaceAndPath(MOD, "blocks/" + piece.id())),
                    "Own block loot table: " + piece.id());
            for (var tool : List.of(pick, silk, fortune)) {
                var drops = Block.getDrops(state, level, at, null, null, tool);
                h.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(block)),
                        "Expected a single unmodified block: " + piece.id() + " / " + tool);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "blackIron")
    public static void blackIronUsesApprovedR3TexturesAndVerticalFaceAssignments(GameTestHelper h) throws Exception {
        Path assets = ModList.get().getModFileById(MOD).getFile().findResource("assets/" + MOD);
        var sha = MessageDigest.getInstance("SHA-256");
        for (var piece : PIECES) {
            var name = piece.id();
            var target = MOD + ":block/" + name;
            var png = Files.readAllBytes(assets.resolve("textures/block/" + name + ".png"));
            h.assertValueEqual(HexFormat.of().formatHex(sha.digest(png)), piece.png(), "Approved R3 texture: " + name);
            var variants = json(assets, "blockstates/" + name).getAsJsonObject("variants");
            h.assertTrue(variants.size() == 1 && variants.getAsJsonObject("").size() == 1
                    && variants.getAsJsonObject("").get("model").getAsString().equals(target), "No rotated faces: " + name);
            var item = json(assets, "models/item/" + name);
            h.assertTrue(item.size() == 1 && item.get("parent").getAsString().equals(target), "Block item: " + name);
            var model = json(assets, "models/block/" + name);
            var textures = model.getAsJsonObject("textures");
            String parent = piece.capped() ? "minecraft:block/cube_column" : "minecraft:block/cube_all";
            h.assertTrue(model.size() == 2 && model.get("parent").getAsString().equals(parent)
                    && textures.size() == (piece.capped() ? 2 : 1)
                    && textures.get(piece.capped() ? "side" : "all").getAsString().equals(target)
                    && (!piece.capped() || textures.get("end").getAsString().equals(MOD + ":block/" + BRICKS)),
                    "R3 face assignment: " + name);
        }
        h.succeed();
    }

    private static JsonObject json(Path assets, String path) throws IOException {
        return JsonParser.parseString(Files.readString(assets.resolve(path + ".json"))).getAsJsonObject();
    }
}
