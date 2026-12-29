package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures.RackState;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DryingRackGameTests {
    private static final BlockPos RACK = new BlockPos(3, 2, 3);

    @GameTest(template = "empty")
    public static void dryingRackLegacyDecorationsAndLootAreDistinct(GameTestHelper h) {
        place(h, RACK, state(RackState.WOOD));
        var level = h.getLevel();
        var pos = h.absolutePos(RACK);
        CampBlockTestPlayers.run(h, players -> {
            var picker = players.add(1, 1);
            for (RackState decoration : List.of(RackState.WOOD, RackState.MEAT)) {
                h.setBlock(RACK, state(decoration));
                use(h, picker, ItemStack.EMPTY);
                h.assertTrue(picker.getMainHandItem().isEmpty(), decoration + " yields nothing on interaction");
                var offering = new ItemStack(wet(), 2);
                use(h, picker, offering);
                h.assertValueEqual(offering.getCount(), 2, "Decorative material does not accept a real twig");
                h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE), decoration, "Original decorative state remains");
                h.assertFalse(level.getBlockTicks().hasScheduledTick(pos, rack()), "No timer for decoration");
            }
        });

        for (RackState kind : RackState.values()) {
            var original = state(kind);
            var reread = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), NbtUtils.writeBlockState(original));
            h.assertValueEqual(reread, original, "Read block-state names from native NBT");
            h.assertFalse(reread.hasBlockEntity(), "Drying uses block state without a block entity");
            var drops = Block.getDrops(reread, level, pos, null);
            h.assertValueEqual(count(drops, rack().asItem()), 1, "The original rack drop stays intact");
            h.assertValueEqual(count(drops, wet()), kind == RackState.WET ? 1 : 0, "Wet payload loot for " + kind);
            h.assertValueEqual(count(drops, dry()), kind == RackState.DRY ? 1 : 0, "Dry payload loot for " + kind);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 760)
    public static void dryingRackFastRehangStartsANewPersistentTimer(GameTestHelper h) {
        place(h, RACK, state(RackState.EMPTY));
        var level = h.getLevel();
        var pos = h.absolutePos(RACK);
        var firstStack = new ItemStack(wet(), 2);
        CampBlockTestPlayers.run(h, players -> {
            var first = players.add(1, 1);
            var second = players.add(2, 1);
            use(h, first, firstStack);
            h.assertValueEqual(firstStack.getCount(), 1, "A successful hang spends exactly one");
            h.assertValueEqual(persistedDelay(h, RACK), 600L, "Native tick NBT records the full first cycle");

            var secondStack = new ItemStack(wet(), 2);
            use(h, second, secondStack);
            h.assertValueEqual(secondStack.getCount(), 2, "The other player cannot insert into the occupied slot");
        });

        h.runAfterDelay(100, () -> CampBlockTestPlayers.run(h, players -> {
            var first = players.add(1, 1);
            var second = players.add(2, 1);
            use(h, second, ItemStack.EMPTY);
            h.assertTrue(second.getMainHandItem().is(wet()) && second.getMainHandItem().getCount() == 1,
                    "Taking early returns the one wet twig");
            h.assertFalse(level.getBlockTicks().hasScheduledTick(pos, rack()), "Removing wet contents cancels the old due tick");
            use(h, first, firstStack);
            h.assertTrue(firstStack.isEmpty(), "The second hang consumes its own twig in the same game tick");
            h.assertValueEqual(persistedDelay(h, RACK), 600L, "The new cycle survives native save and reload with a fresh deadline");
        }));
        h.runAfterDelay(601, () -> {
            h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE), RackState.WET,
                    "The first cycle's old deadline cannot dry the replacement");
            h.assertTrue(persistedDelay(h, RACK) > 0, "The replacement still has time left after reload");
        });
        h.runAfterDelay(702, () -> {
            h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE), RackState.DRY,
                    "The replacement dries at its own deadline");
            CampBlockTestPlayers.run(h, players -> {
                var first = players.add(1, 1);
                var second = players.add(2, 1);
                use(h, first, ItemStack.EMPTY);
                use(h, second, ItemStack.EMPTY);
                h.assertTrue(first.getMainHandItem().is(dry()) && first.getMainHandItem().getCount() == 1
                        && second.getMainHandItem().isEmpty(), "Two same-tick takers share just one dry twig");
            });
            h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE), RackState.EMPTY,
                    "The slot is empty immediately after taking the dry twig");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 755)
    public static void dryingRackUnderwaterRetriesOncePerHundredTicks(GameTestHelper h) {
        place(h, RACK, state(RackState.EMPTY));
        for (var dir : Direction.Plane.HORIZONTAL) h.setBlock(RACK.relative(dir), Blocks.STONE);
        var level = h.getLevel();
        var pos = h.absolutePos(RACK);
        var container = (LiquidBlockContainer) rack();
        h.assertTrue(container.placeLiquid(level, pos, level.getBlockState(pos), Fluids.WATER.getSource(false)),
                "Fill the native waterlogged state");
        CampBlockTestPlayers.run(h, players -> use(h, players.add(1, 1), new ItemStack(wet())));
        h.runAfterDelay(601, () -> {
            var state = level.getBlockState(pos);
            h.assertTrue(state.getValue(BlockStateProperties.WATERLOGGED) && state.getValue(DemonFixtures.RACK_STATE) == RackState.WET,
                    "The submerged twig remains wet at its first deadline");
            long next = persistedDelay(h, RACK);
            h.assertTrue(next >= 98 && next <= 100, "The native saved retry stays on the 100-tick cadence");
            CampBlockTestPlayers.run(h, players -> {
                var player = players.add(1, 1);
                h.assertTrue(((BucketPickup) rack()).pickupBlock(player, level, pos, state).is(Items.WATER_BUCKET),
                        "Remove the water with the native bucket target");
            });
        });
        h.runAfterDelay(690, () -> h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE),
                RackState.WET, "Draining water does not complete the twig before the retry"));
        h.runAfterDelay(702, () -> {
            h.assertValueEqual(level.getBlockState(pos).getValue(DemonFixtures.RACK_STATE), RackState.DRY,
                    "A dry rack completes the twig at the retry");
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void dryingRackBreakAndSupportLossDropTheSingleStoredTwig(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var wetPos = RACK;
            var dryPos = RACK.south(4);
            place(h, wetPos, state(RackState.EMPTY));
            place(h, dryPos, state(RackState.DRY));
            var level = h.getLevel();
            var player = players.add(1, 1);
            use(h, player, new ItemStack(wet()));

            h.setBlock(wetPos.below(), Blocks.AIR);
            var wetBlock = h.absolutePos(wetPos);
            var dryBlock = h.absolutePos(dryPos);
            h.assertTrue(level.getBlockState(wetBlock).isAir(), "A rack without support breaks normally");
            h.assertFalse(level.getBlockTicks().hasScheduledTick(wetBlock, rack()), "Broken racks leave no drying timer");
            h.assertValueEqual(nearby(h, wetBlock, wet()), 1, "Lost support releases one wet twig");
            h.assertValueEqual(nearby(h, wetBlock, rack().asItem()), 1, "Lost support also drops the rack item");

            h.assertTrue(level.destroyBlock(dryBlock, true, player), "Normal breaking removes the dry rack");
            h.assertValueEqual(nearby(h, dryBlock, dry()), 1, "Breaking a dry rack releases one dry twig");
            h.assertValueEqual(nearby(h, dryBlock, rack().asItem()), 1, "Breaking also drops the rack item");
        });
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 700)
    public static void dryingRackPistonKeepsOneTwigAndRearmsAtDestination(GameTestHelper h) {
        place(h, RACK, state(RackState.EMPTY));
        var destination = RACK.east();
        h.setBlock(destination.below(), Blocks.STONE);
        var level = h.getLevel();
        var oldPos = h.absolutePos(RACK);
        var newPos = h.absolutePos(destination);
        CampBlockTestPlayers.run(h, players -> use(h, players.add(1, 1), new ItemStack(wet())));

        h.runAfterDelay(20, () -> {
            h.setBlock(RACK.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
            h.setBlock(RACK.west(2), Blocks.REDSTONE_BLOCK);
        });
        h.runAfterDelay(27, () -> {
            var moved = level.getBlockState(newPos);
            h.assertTrue(moved.is(rack()) && moved.getValue(DemonFixtures.RACK_STATE) == RackState.WET
                    && !level.getBlockState(oldPos).is(rack()), "Native piston movement carries the wet state once");
            h.assertFalse(level.getBlockTicks().hasScheduledTick(oldPos, rack()), "The vacated square has no timer");
            long remaining = persistedDelay(h, destination);
            h.assertTrue(remaining >= 590 && remaining <= 600, "The settled rack has a new timer at its destination");
            h.assertValueEqual(nearby(h, newPos, wet()), 0, "Supported movement does not duplicate the wet payload");
        });
        h.runAfterDelay(601, () -> h.assertValueEqual(level.getBlockState(newPos).getValue(DemonFixtures.RACK_STATE),
                RackState.WET, "The old square's deadline does not affect the moved payload"));
        h.runAfterDelay(635, () -> {
            h.assertValueEqual(level.getBlockState(newPos).getValue(DemonFixtures.RACK_STATE), RackState.DRY,
                    "The moved rack dries using its own scheduled tick");
            h.assertFalse(level.getBlockTicks().hasScheduledTick(newPos, rack()), "A completed rack needs no tick");
            h.succeed();
        });
    }

    // Serialize the real scheduled tick and block name, using a detached container for the reopen.
    private static long persistedDelay(GameTestHelper h, BlockPos relative) {
        var level = h.getLevel();
        var pos = h.absolutePos(relative);
        var owner = new ChunkPos(pos);
        var gameTime = level.getGameTime();
        var serialized = level.getChunkAt(pos).getTicksForSerialization().blocks().save(gameTime,
                block -> BuiltInRegistries.BLOCK.getKey(block).toString());
        var root = new CompoundTag();
        root.put("scheduled", serialized);
        root.put("state", NbtUtils.writeBlockState(level.getBlockState(pos)));
        try {
            var encoded = new ByteArrayOutputStream();
            NbtIo.writeCompressed(root, encoded);
            var nbt = NbtIo.readCompressed(new ByteArrayInputStream(encoded.toByteArray()), NbtAccounter.unlimitedHeap());
            h.assertValueEqual(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), nbt.getCompound("state")),
                    level.getBlockState(pos), "Rack payload and wetness round trip through native state NBT");
            var reopened = LevelChunkTicks.load(nbt.getList("scheduled", Tag.TAG_COMPOUND),
                    id -> BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)), owner);
            long reopenedAt = gameTime + 10_000;
            reopened.unpack(reopenedAt);
            var matches = reopened.getAll().filter(t -> t.type() == rack() && t.pos().equals(pos)).toList();
            h.assertValueEqual(matches.size(), 1, "Exactly one rack tick in the reopened native queue");
            return matches.getFirst().triggerTick() - reopenedAt;
        } catch (IOException invalid) {
            throw new AssertionError("Drying rack tick NBT did not round trip", invalid);
        }
    }

    private static void place(GameTestHelper h, BlockPos at, BlockState state) {
        h.setBlock(at.below(), Blocks.STONE);
        h.setBlock(at, state);
    }

    private static void use(GameTestHelper h, ServerPlayer player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        h.useBlock(RACK, player);
    }

    private static int nearby(GameTestHelper h, BlockPos at, Item item) {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(1.5),
                drop -> drop.getItem().is(item)).stream().mapToInt(drop -> drop.getItem().getCount()).sum();
    }

    private static int count(List<ItemStack> drops, Item item) {
        return drops.stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static Block rack() { return DemonBlocks.get("drying_rack"); }
    private static Item wet() { return DemonSupplies.get("treant_wet_wood"); }
    private static Item dry() { return DemonSupplies.get("treant_dry_wood"); }
    private static BlockState state(RackState value) { return rack().defaultBlockState().setValue(DemonFixtures.RACK_STATE, value); }
}
