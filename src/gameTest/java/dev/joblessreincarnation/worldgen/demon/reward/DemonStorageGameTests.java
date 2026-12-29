package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.joblessreincarnation.worldgen.demon.reward.DemonChestBlock.*;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DemonStorageGameTests {
    private static final List<String> IDS = List.of("camp_crate", "workshop_chest", "spiral_coffer", "coyote_seal_chest");

    private static DemonChestEntity place(GameTestHelper h, BlockPos at, String id) {
        var level = h.getLevel();
        var block = DemonChests.get(id);
        level.setBlock(at, block.defaultBlockState(), Block.UPDATE_ALL);
        var entity = level.getBlockEntity(at);
        h.assertTrue(entity instanceof DemonChestEntity && entity.getType() == DemonChests.TYPE.get(),
                "All four blocks use the registered storage type");
        return (DemonChestEntity) entity;
    }

    @GameTest(template = "empty")
    public static void fourSingleBoxesMatchAllFortyModelSelectors(GameTestHelper h) {
        var level = h.getLevel();
        int total = 0;
        for (int i = 0; i < IDS.size(); i++) {
            String id = IDS.get(i);
            var at = h.absolutePos(new BlockPos(2 + i, 2, 2));
            var block = DemonChests.get(id);
            var entity = place(h, at, id);
            var state = block.defaultBlockState();
            boolean clasp = i == 3;
            h.assertTrue(block.asItem() instanceof BlockItem item && item.getBlock() == block
                    && BuiltInRegistries.BLOCK.getKey(block).equals(BuiltInRegistries.ITEM.getKey(item))
                    && block.getDescriptionId().equals("block.jobless_reincarnation." + id), "Own block and item " + id);
            h.assertTrue(state.getValue(FACING) == Direction.NORTH && !state.getValue(OPEN)
                    && state.hasProperty(LOCKED) == clasp && sealed(state) == clasp, "Safe initial state " + id);
            h.assertTrue(entity.isEmpty() && entity.getContainerSize() == 27, "No generated supplies");
            var saved = entity.saveWithoutMetadata(level.registryAccess());
            h.assertTrue(!saved.contains("LootTable") && !saved.contains("LootTableSeed"), "No table implied by a shell");
            h.assertTrue(block.getStateDefinition().getPossibleStates().size() == (clasp ? 16 : 8), "Selector count");
            for (var variant : block.getStateDefinition().getPossibleStates()) {
                total++;
                var direction = variant.getValue(FACING);
                h.assertTrue(variant.getRenderShape() == RenderShape.MODEL && entity.getType().isValid(variant)
                        && variant.getPistonPushReaction() == PushReaction.BLOCK
                        && !PistonBaseBlock.isPushable(variant, level, at, Direction.EAST, true, Direction.EAST),
                        "No double chest, piston transport or special renderer");
                h.assertTrue(variant.rotate(Rotation.CLOCKWISE_90).getValue(FACING) == direction.getClockWise()
                        && variant.mirror(Mirror.LEFT_RIGHT).mirror(Mirror.LEFT_RIGHT) == variant,
                        "Horizontal transforms preserve the inventory state");
            }
        }
        h.assertValueEqual(total, 40, "Four model selector sets");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void twoViewersShareOneBoxAndTheLastCloseLowersTheLid(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var box = place(h, pos, IDS.getFirst());
        var neighbour = place(h, pos.east(), IDS.getFirst());
        InteractionTestPlayers.run(h, actors -> {
            var a = actors.at(pos.south());
            var b = actors.at(pos.west());
            var first = (ChestMenu) box.createMenu(1, a.getInventory(), a);
            ChestMenu second = null;
            try {
                try {
                    second = (ChestMenu) box.createMenu(2, b.getInventory(), b);
                    h.assertTrue(first != null && second != null && first.getContainer() == box && second.getContainer() == box
                            && first.getRowCount() == 3 && second.getRowCount() == 3 && first.stillValid(a) && second.stillValid(b),
                            "Two native generic 9x3 menus");
                    h.assertTrue(world.getBlockState(pos).getValue(OPEN) && !world.getBlockState(pos.east()).getValue(OPEN),
                            "Lids do not merge");
                    first.getSlot(26).set(new ItemStack(Items.STICK, 11));
                    h.assertTrue(second.getSlot(26).getItem().getCount() == 11 && neighbour.isEmpty(), "Shared view of slot 26 only");
                } finally {
                    if (first != null) first.removed(a);
                }
                h.assertTrue(world.getBlockState(pos).getValue(OPEN), "First close keeps second viewer");
            } finally {
                if (second != null) second.removed(b);
            }
            h.assertTrue(!world.getBlockState(pos).getValue(OPEN) && world.getBlockEntity(pos) == box
                    && box.getItem(26).getCount() == 11, "Last close lowers lid without losing items");
            box.clearContent();
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void storageRoundTripsItemsAndNeverRollsAnImportedTable(GameTestHelper h) {
        var world = h.getLevel();
        var access = world.registryAccess();
        for (int i = 0; i < 3; i++) {
            var pos = h.absolutePos(new BlockPos(2 + i, 2, 3));
            var box = place(h, pos, IDS.get(i));
            var stack = new ItemStack(Items.PAPER, 5);
            box.setItem(0, stack.copy());
            box.setItem(26, new ItemStack(Items.STICK, 2));
            var tag = box.saveWithFullMetadata(access);
            tag.putString("LootTable", "minecraft:chests/simple_dungeon");
            tag.putLong("LootTableSeed", 42L);
            var copy = (DemonChestEntity) BlockEntity.loadStatic(pos, box.getBlockState(), tag, access);
            h.assertTrue(copy != null && ItemStack.matches(copy.getItem(0), stack)
                    && copy.getItem(26).getCount() == 2 && copy.getItem(1).isEmpty()
                    && !copy.saveWithoutMetadata(access).contains("LootTable"), "Only stored stacks survive the round trip");
            var handler = world.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN);
            h.assertTrue(handler != null && handler.extractItem(26, 1, false).getCount() == 1
                    && box.getItem(26).getCount() == 1, "Ordinary boxes permit automation");
            var drops = Block.getDrops(box.getBlockState(), world, pos, box);
            h.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(DemonChests.get(IDS.get(i)))),
                    "A shell drop is empty; contents follow the removal path only");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void sealedClaspDeniesMenusBlastAndAutomationEvenWithStoredItems(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 3, 3));
        var access = world.registryAccess();
        world.setBlock(pos.below(), Blocks.HOPPER.defaultBlockState(), Block.UPDATE_ALL);
        var hopper = (HopperBlockEntity) world.getBlockEntity(pos.below());
        var box = place(h, pos, IDS.getLast());
        var state = box.getBlockState();
        InteractionTestPlayers.run(h, actors -> {
            var p = actors.at(pos.south());
            // A sentinel stack catches accidental disclosure even when no real rewards have been wired.
            var items = NonNullList.withSize(27, ItemStack.EMPTY);
            items.set(2, new ItemStack(Items.STICK, 7));
            var tag = new CompoundTag();
            ContainerHelper.saveAllItems(tag, items, access);
            box.loadWithComponents(tag, access);
            h.assertTrue(!box.canOpen(p) && box.createMenu(1, p.getInventory(), p) == null
                    && state.getMenuProvider(world, pos) == null && !box.stillValid(p), "Locked storage refuses menu access");
            h.assertTrue(box.getItem(2).isEmpty() && box.removeItem(2, 7).isEmpty()
                    && box.removeItemNoUpdate(2).isEmpty() && !box.canTakeItem(hopper, 2, items.get(2)),
                    "Direct container operations cannot extract");
            for (Direction face : Direction.values()) {
                h.assertTrue(world.getCapability(Capabilities.ItemHandler.BLOCK, pos, face) == null
                        && box.getSlotsForFace(face).length == 0 && !box.canTakeItemThroughFace(2, items.get(2), face)
                        && !box.canPlaceItemThroughFace(2, items.get(2), face), "No automation from " + face);
            }
            h.assertTrue(hopper != null && !HopperBlockEntity.suckInItems(world, hopper) && hopper.isEmpty(),
                    "Hopper cannot take the stored sentinel");
            h.assertTrue(Block.getDrops(state, world, pos, box).isEmpty()
                    && !state.getBlock().onDestroyedByPlayer(state, world, pos, p, true, state.getFluidState()),
                    "Neither shell nor contents from a locked break");
            var blast = new Explosion(world, null, pos.getX(), pos.getY(), pos.getZ(), 4F, false, Explosion.BlockInteraction.DESTROY);
            state.onExplosionHit(world, pos, blast, (stack, at) -> { throw new AssertionError("Drop from sealed chest"); });
            state.getBlock().onBlockExploded(state, world, pos, blast);
            h.assertTrue(world.getBlockEntity(pos) == box && !world.getBlockState(pos).getValue(OPEN), "Explosion leaves the clasp in place");
            var readback = NonNullList.withSize(27, ItemStack.EMPTY);
            ContainerHelper.loadAllItems(box.saveWithoutMetadata(access), readback, access);
            h.assertTrue(ItemStack.matches(items.get(2), readback.get(2)), "Sealed inventory is intact on disk");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void itemStateCannotImportAnOpenOrUnsealedClasp(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var box = place(h, pos, IDS.getLast());
        var block = box.getBlockState().getBlock();
        // Reproduce the model values BlockItem can apply immediately before setPlacedBy.
        var imported = block.defaultBlockState().setValue(FACING, Direction.EAST).setValue(LOCKED, false).setValue(OPEN, true);
        world.setBlock(pos, imported, Block.UPDATE_ALL);
        var old = world.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN);
        InteractionTestPlayers.run(h, actors -> {
            block.setPlacedBy(world, pos, imported, actors.at(pos.south()), new ItemStack(block));
            h.assertTrue(world.getBlockState(pos) == block.defaultBlockState().setValue(FACING, Direction.EAST)
                    && box.sealed() && box.isEmpty(), "Player placement always starts closed, sealed and without rewards");
            h.assertTrue(old != null && !old.insertItem(0, new ItemStack(Items.PAPER), false).isEmpty()
                    && old.extractItem(0, 1, false).isEmpty(), "A previously obtained handler must check the current lock");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void retiredClaspDoesNotDropAPermanentOrphanLock(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        var box = place(h, pos, IDS.getLast());
        var open = box.getBlockState().setValue(LOCKED, false);
        world.setBlock(pos, open, Block.UPDATE_ALL);
        h.assertTrue(world.getBlockEntity(pos) == box && !box.sealed()
                && Block.getDrops(open, world, pos, box).isEmpty(),
                "A released site does not give a portable, permanently locked box");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void orphanOpenStateIsClosedWithoutCreatingInventory(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        var box = place(h, pos, IDS.getLast());
        world.setBlock(pos, box.getBlockState().setValue(OPEN, true), Block.UPDATE_ALL);
        box.recheck();
        h.assertTrue(world.getBlockEntity(pos) == box && box.sealed() && !box.getBlockState().getValue(OPEN)
                && box.isEmpty(), "An open bit cannot override a missing viewer or a lock");
        h.succeed();
    }

    private DemonStorageGameTests() {}
}
