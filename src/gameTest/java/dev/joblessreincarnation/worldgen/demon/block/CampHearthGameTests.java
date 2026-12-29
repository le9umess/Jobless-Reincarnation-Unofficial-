package dev.joblessreincarnation.worldgen.demon.block;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.FireBallProjectile;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CampHearthGameTests {
    private static final BlockPos POT = new BlockPos(3, 2, 3);
    private static final String ID = "camp_stone_hearth";

    @GameTest(template = "empty", timeoutTicks = 700)
    public static void oldHearthUsesFourRealRecipesAndResumesAfterNbtReload(GameTestHelper h) throws IOException {
        var level = h.getLevel();
        var pos = place(h, POT, hearth().defaultBlockState());
        h.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT), "New placement starts lit");
        level.removeBlockEntity(pos);
        var chunk = level.getChunkAt(pos);
        h.assertTrue(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) == null,
                "Legacy block stays in place with no block entity");

        var raw = List.of(DemonSupplies.get("raw_coyote_meat"), DemonSupplies.get("raw_tortoise_meat"),
                Items.CHICKEN, Items.COD);
        var cooked = List.of(DemonSupplies.get("cooked_coyote_meat"), DemonSupplies.get("cooked_tortoise_meat"),
                Items.COOKED_CHICKEN, Items.COOKED_COD);

        CampBlockTestPlayers.run(h, players -> {
            var first = players.add(1, 1);
            var second = players.add(2, 1);
            use(h, POT, first, new ItemStack(Items.STICK));
            h.assertTrue(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) == null,
                    "Irrelevant use does not create an old hearth entity");

            for (int i = 0; i < raw.size(); i++) {
                var stack = new ItemStack(raw.get(i), 2);
                use(h, POT, i % 2 == 0 ? first : second, stack);
                h.assertValueEqual(stack.getCount(), 1, "Each contender consumes only one raw item for slot " + i);
            }
            var excess = new ItemStack(Items.POTATO, 2);
            use(h, POT, second, excess);
            h.assertValueEqual(excess.getCount(), 2, "A fifth offering remains in hand");
        });

        var original = entity(h, pos);
        var full = original.saveWithFullMetadata(level.registryAccess());
        int[] times = full.getIntArray("CookingTotalTimes");
        int firstFinish = Arrays.stream(times).min().orElseThrow();
        h.assertTrue(times.length == 4 && firstFinish > 1 && times[0] == 600 && times[1] == 600,
                "Real recipes include both mod meats and the vanilla campfire recipes");

        for (int i = 0; i < firstFinish / 2; i++) original.cook(level);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(original.saveWithFullMetadata(level.registryAccess()), bytes);
        level.removeBlockEntity(pos);
        var tag = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap());
        var loaded = BlockEntity.loadStatic(pos, level.getBlockState(pos), tag, level.registryAccess());
        h.assertTrue(loaded instanceof CampHearthEntity, "Read the registered hearth through the native block entity decoder");
        var restored = (CampHearthEntity) loaded;
        level.setBlockEntity(restored);
        h.assertTrue(level.getBlockEntity(pos) == restored, "The reloaded entity owns the original block");
        var restoredTag = restored.saveWithFullMetadata(level.registryAccess());
        h.assertTrue(Arrays.equals(restoredTag.getIntArray("CookingTotalTimes"), times)
                && Arrays.stream(restoredTag.getIntArray("CookingTimes")).allMatch(v -> v == firstFinish / 2),
                "All four durations and partial progress survived compressed NBT");

        var clientSnapshot = new CampHearthEntity(pos, level.getBlockState(pos));
        var update = restored.getUpdatePacket().getTag();
        clientSnapshot.handleUpdateTag(update, level.registryAccess());
        for (int i = 0; i < raw.size(); i++) {
            h.assertTrue(restored.food(i).is(raw.get(i)) && restored.food(i).getCount() == 1
                    && ItemStack.matches(clientSnapshot.food(i), restored.food(i)),
                    "Save and native update carry the current one-item render slot " + i);
        }
        h.assertFalse(update.contains("CookingTimes") || update.contains("CookingTotalTimes"), "Progress stays server-side");

        for (int i = firstFinish / 2; i < firstFinish - 1; i++) restored.cook(level);
        for (var item : cooked) h.assertValueEqual(drops(h, pos, item), 0, "Cooked item does not appear ahead of its recipe");
        h.startSequence().thenWaitUntil(() -> {
            for (int i = 0; i < cooked.size(); i++) {
                h.assertValueEqual(drops(h, pos, cooked.get(i)), 1, "Live ticker emits exactly one real recipe result " + i);
                h.assertTrue(restored.food(i).isEmpty(), "Finished slot clears " + i);
            }
            h.assertTrue(liveDrops(h, pos, cooked.getFirst()).stream().noneMatch(ItemEntity::hasPickUpDelay),
                    "Wait until the native item is ready for pickup");
        }).thenExecute(() -> CampBlockTestPlayers.run(h, players -> {
            var first = players.add(1, 1);
            var second = players.add(2, 1);
            // Each contender queries the world index afresh, as ordinary player collision does.
            var shared = cooked.getFirst();
            collect(h, pos, first, shared);
            collect(h, pos, second, shared);
            h.assertValueEqual(first.getInventory().countItem(shared) + second.getInventory().countItem(shared), 1,
                    "Two same-tick pickups can take only the one emitted item");
            h.assertValueEqual(drops(h, pos, shared), 0, "Successful pickup leaves no live item to take again");
        })).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void waterAndShovelDropRawFoodOnlyOnce(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var level = h.getLevel();
            var pos = place(h, POT, hearth().defaultBlockState());
            var player = players.add(1, 1);
            var pig = EntityType.PIG.create(level);
            pig.setPos(Vec3.atCenterOf(pos));
            float hp = pig.getHealth();
            level.getBlockState(pos).entityInside(level, pos, pig);
            h.assertTrue(pig.getHealth() == hp && !pig.isOnFire(), "Standing in the lit hearth is harmless");

            var raw = new ItemStack(Items.BEEF, 2);
            raw.set(DataComponents.CUSTOM_NAME, Component.literal("Raw camp food"));
            use(h, POT, player, raw);
            var old = entity(h, pos);
            old.cook(level);
            var water = (LiquidBlockContainer) hearth();
            h.assertTrue(water.placeLiquid(level, pos, level.getBlockState(pos), Fluids.WATER.getSource(false)),
                    "The native water-container interaction succeeds");
            var wet = level.getBlockState(pos);
            h.assertTrue(wet.getValue(BlockStateProperties.WATERLOGGED) && !wet.getValue(BlockStateProperties.LIT)
                    && entity(h, pos) == old && old.food(0).isEmpty(), "Water extinguishes and clears the existing entity");
            h.assertValueEqual(drops(h, pos, Items.BEEF), 1, "Water drops one raw portion");
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2)).stream()
                    .anyMatch(drop -> drop.getItem().is(Items.BEEF)
                            && ItemStack.isSameItemSameComponents(drop.getItem(), raw)), "The raw drop retains its components");
            h.assertFalse(water.placeLiquid(level, pos, wet, Fluids.WATER.getSource(false)), "No second filling of the same hearth");
            var charge = new ItemStack(Items.FIRE_CHARGE, 2);
            var tinder = new ItemStack(DemonSupplies.get("treant_dry_wood"), 2);
            use(h, POT, player, charge);
            use(h, POT, player, tinder);
            h.assertValueEqual(charge.getCount(), 2, "Water prevents spending a fire charge");
            h.assertValueEqual(tinder.getCount(), 2, "Water prevents spending dry wood");
            h.assertFalse(level.getBlockState(pos).getValue(BlockStateProperties.LIT), "The wet hearth stays unlit");

            h.assertTrue(((BucketPickup) hearth()).pickupBlock(player, level, pos, wet).is(Items.WATER_BUCKET),
                    "Native bucket pickup drains the hearth");
            use(h, POT, player, tinder);
            h.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT) && tinder.getCount() == 1,
                    "One dry wood relights the dry hearth");
            use(h, POT, player, new ItemStack(Items.CHICKEN));
            var shovel = new ItemStack(Items.IRON_SHOVEL);
            use(h, POT, player, shovel);
            h.assertTrue(!level.getBlockState(pos).getValue(BlockStateProperties.LIT) && shovel.getDamageValue() == 1,
                    "Vanilla shovel use douses the hearth and damages the tool");
            h.assertValueEqual(drops(h, pos, Items.CHICKEN), 1, "Shovel drops the second raw portion once");
            use(h, POT, player, shovel);
            h.assertValueEqual(shovel.getDamageValue(), 1, "An already doused hearth does not use up a shovel");
            h.assertValueEqual(drops(h, pos, Items.BEEF), 1, "Later uses cannot release the old raw slot again");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firestartersUseVanillaItemsWithoutPlacingExtraFire(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var level = h.getLevel();
            var pos = place(h, POT, hearth().defaultBlockState().setValue(BlockStateProperties.LIT, false));
            var player = players.add(1, 1);
            var steel = new ItemStack(Items.FLINT_AND_STEEL);
            use(h, POT, player, steel);
            h.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT) && steel.getDamageValue() == 1,
                    "Native flint and steel lights the hearth and spends durability");
            use(h, POT, player, steel);
            h.assertValueEqual(steel.getDamageValue(), 1, "Already lit hearth spends no more durability");
            use(h, POT, player, new ItemStack(Items.IRON_SHOVEL));
            var charge = new ItemStack(Items.FIRE_CHARGE, 2);
            use(h, POT, player, charge);
            h.assertTrue(level.getBlockState(pos).getValue(BlockStateProperties.LIT) && charge.getCount() == 1,
                    "Native fire charge lights the hearth and consumes one");
            h.assertTrue(level.getBlockState(pos.north()).isAir(), "Tools targeting the hearth do not place adjacent fire");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void breakingOrPushingAHearthNeverMovesItsFood(GameTestHelper h) {
        var level = h.getLevel();
        var pos = place(h, POT, hearth().defaultBlockState());
        CampBlockTestPlayers.run(h, players -> {
            var player = players.add(1, 1);
            var direct = POT.south(3);
            var directPos = place(h, direct, hearth().defaultBlockState());
            use(h, direct, player, new ItemStack(Items.BEEF));
            h.assertTrue(level.destroyBlock(directPos, true), "Normal break removes the original block");
            h.assertValueEqual(drops(h, directPos, Items.BEEF), 1, "Normal break drops one uncooked portion");
            h.assertTrue(level.getBlockEntity(directPos) == null, "Broken hearth entity is gone");

            use(h, POT, player, new ItemStack(Items.PORKCHOP));
        });
        h.setBlock(POT.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        h.setBlock(POT.west(2), Blocks.REDSTONE_BLOCK);
        h.runAfterDelay(4, () -> {
            h.assertTrue(!level.getBlockState(pos).is(hearth()) && !level.getBlockState(pos.east()).is(hearth()),
                    "A real piston breaks the hearth without moving it into the destination");
            h.assertTrue(!(level.getBlockEntity(pos) instanceof CampHearthEntity)
                    && !(level.getBlockEntity(pos.east()) instanceof CampHearthEntity), "No moved cooking entity");
            h.assertValueEqual(drops(h, pos, Items.PORKCHOP), 1, "Piston drops exactly one uncooked portion");
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void onlyAValidDirectFireBallImpactLightsADryStoneHearth(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var actor = players.add(1, 1);
            var dark = hearth().defaultBlockState().setValue(BlockStateProperties.LIT, false);
            var pos = place(h, POT, dark);
            var wet = place(h, POT.south(), dark.setValue(BlockStateProperties.WATERLOGGED, true));
            var vanilla = place(h, POT.south(2), Blocks.CAMPFIRE.defaultBlockState().setValue(BlockStateProperties.LIT, false));
            var unlitNeighbor = place(h, POT.east(), dark);
            shoot(h, actor, POT);
            h.assertTrue(h.getLevel().getBlockState(pos).getValue(BlockStateProperties.LIT), "Direct accepted spell lights this dry hearth");
            h.assertFalse(h.getLevel().getBlockState(unlitNeighbor).getValue(BlockStateProperties.LIT), "Adjacent hearth stays dark");
            shoot(h, actor, POT.south());
            h.assertFalse(h.getLevel().getBlockState(wet).getValue(BlockStateProperties.LIT), "Water prevents spell ignition");
            shoot(h, actor, POT.south(2));
            h.assertTrue(h.getLevel().getBlockState(vanilla).getValue(BlockStateProperties.LIT), "A separate direct hit lights the dry campfire");
            h.getLevel().setBlock(pos, dark, Block.UPDATE_ALL);
            actor.setHealth(0);
            shoot(h, actor, POT);
            h.assertFalse(h.getLevel().getBlockState(pos).getValue(BlockStateProperties.LIT), "A dead owner cannot ignite a block");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyJourneyHearthsSpendOtherSmeltingFuels(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var level = h.getLevel();
            var dark = hearth().defaultBlockState().setValue(BlockStateProperties.LIT, false);
            var pos = place(h, POT, dark);
            var player = players.add(2, 2);
            var coal = new ItemStack(Items.COAL, 3);
            use(h, POT, player, coal);
            h.assertTrue(level.getBlockState(pos) == dark && coal.getCount() == 3,
                    "The ordinary fixture does not accept extra fuels");
            h.assertFalse(DemonFixtures.lightWithJourneyFuel(level, pos, dark, player,
                    InteractionHand.MAIN_HAND, Direction.UP, false), "Inactive fallback hearth");
            player.getAbilities().mayBuild = false;
            try {
                h.assertFalse(DemonFixtures.lightWithJourneyFuel(level, pos, dark, player,
                        InteractionHand.MAIN_HAND, Direction.UP, true), "No adventure placement permission");
            } finally {
                player.getAbilities().mayBuild = true;
            }
            h.assertTrue(coal.getCount() == 3 && level.getBlockState(pos) == dark, "No denied request spends fuel");
            h.assertTrue(DemonFixtures.lightWithJourneyFuel(level, pos, dark, player,
                    InteractionHand.MAIN_HAND, Direction.UP, true), "The active site can burn coal");
            h.assertFalse(DemonFixtures.lightWithJourneyFuel(level, pos, dark, player,
                    InteractionHand.MAIN_HAND, Direction.UP, true), "A stale second click cannot spend again");
            h.assertTrue(coal.getCount() == 2 && DemonFixtures.hearthBurning(level.getBlockState(pos)),
                    "The server lights once and consumes one");
            var wet = dark.setValue(BlockStateProperties.WATERLOGGED, true);
            level.setBlock(pos, wet, Block.UPDATE_ALL);
            h.assertFalse(DemonFixtures.lightWithJourneyFuel(level, pos, wet, player,
                    InteractionHand.MAIN_HAND, Direction.UP, true), "Waterlogged camp stays dark");
            h.assertValueEqual(coal.getCount(), 2, "Waterlogging costs no fuel");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void journeyFuelChecksTheSmeltingEventAndRejectsContainers(GameTestHelper h) {
        var wet = new ItemStack(DemonSupplies.get("treant_wet_wood"));
        var extra = new ItemStack(Items.FLINT);
        Consumer<FurnaceFuelBurnTimeEvent> grant = e -> {
            if (e.getRecipeType() == RecipeType.SMELTING && (e.getItemStack() == extra || e.getItemStack() == wet)) {
                e.setBurnTime(120);
            }
        };
        NeoForge.EVENT_BUS.addListener(FurnaceFuelBurnTimeEvent.class, grant);
        try {
            h.assertTrue(DemonFixtures.journeyFuel(extra), "The actual smelting-specific fuel event is consulted");
            h.assertTrue(wet.getBurnTime(RecipeType.SMELTING) > 0 && !DemonFixtures.journeyFuel(wet),
                    "Wet wood still requires the drying rack even if promoted to fuel");
        } finally {
            NeoForge.EVENT_BUS.unregister(grant);
        }
        h.assertFalse(DemonFixtures.journeyFuel(extra), "No fuel after the temporary event ends");
        for (var item : List.of(Items.STICK, Items.OAK_PLANKS, Items.CHARCOAL, DemonSupplies.get("longburn_bundle"))) {
            h.assertTrue(DemonFixtures.journeyFuel(new ItemStack(item)), "Usable fuel: " + item);
        }
        for (var item : List.of(Items.LAVA_BUCKET, Items.BUCKET, Items.CHEST, Items.WATER_BUCKET, Items.STONE)) {
            var stack = new ItemStack(item);
            h.assertTrue(!DemonFixtures.journeyFuel(stack) && stack.getCount() == 1, "Never spend " + item);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void cookedMeatNotifiesOnlyAfterItsRealDrop(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var level = h.getLevel();
            var pos = place(h, POT, hearth().defaultBlockState());
            var player = players.add(1, 1);
            var oven = entity(h, pos);
            var raw = DemonSupplies.get("raw_tortoise_meat");
            var cooked = DemonSupplies.get("cooked_tortoise_meat");
            use(h, POT, player, new ItemStack(raw));
            use(h, POT, player, new ItemStack(Items.POTATO));
            use(h, POT, player, new ItemStack(Items.COD));
            h.assertTrue(oven.placeFood(level, player, new ItemStack(Items.STONE), 1), "Missing recipe fixture");
            int[] calls = {0};
            CampHearthEntity.Meal receive = (world, at, input, output) -> {
                h.assertTrue(world == level && at.equals(pos) && oven.food(0).isEmpty()
                        && input.is(raw) && output.is(cooked) && input.getCount() == 1 && output.getCount() == 1,
                        "Both snapshots survive cooking and the owner slot is clear");
                h.assertValueEqual(drops(h, pos, cooked), 1, "Callback sees the cooked entity in the world");
                input.shrink(1);
                output.shrink(1);
                calls[0]++;
            };
            for (int i = 0; i < 599; i++) oven.cook(level, (w, at) -> true, receive);
            h.assertValueEqual(calls[0], 0, "No early meal or invalid-recipe callback");
            for (int i = 0; i < 3; i++) oven.cook(level, (w, at) -> true, receive);
            h.assertValueEqual(calls[0], 1, "Only the meat completes a meal");
            for (var item : List.of(cooked, Items.BAKED_POTATO, Items.COOKED_COD, Items.STONE)) {
                h.assertValueEqual(drops(h, pos, item), 1, "One independent drop per slot: " + item);
            }
            h.assertFalse(CampHearthEntity.isRoast(new ItemStack(raw), new ItemStack(raw)), "Raw fallback");
            h.assertFalse(CampHearthEntity.isRoast(new ItemStack(raw), ItemStack.EMPTY), "No output");
            h.assertFalse(CampHearthEntity.isRoast(ItemStack.EMPTY, new ItemStack(cooked)), "No input");
            h.assertTrue(CampHearthEntity.isRoast(new ItemStack(Items.BEEF), new ItemStack(Items.COOKED_BEEF)),
                    "Vanilla raw and cooked meats are accepted");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void cancelledOrInterruptedCookDoesNotAdvanceTheJourney(GameTestHelper h) {
        CampBlockTestPlayers.run(h, players -> {
            var level = h.getLevel();
            var pos = place(h, POT, hearth().defaultBlockState());
            var oven = entity(h, pos);
            var player = players.add(1, 1);
            int[] calls = {0};
            CampHearthEntity.Meal receive = (w, at, raw, cooked) -> calls[0]++;
            h.assertTrue(oven.placeFood(level, player, new ItemStack(Items.BEEF), 1), "Prime the meal");
            Consumer<EntityJoinLevelEvent> cancel = e -> {
                if (e.getLevel() == level && e.getEntity() instanceof ItemEntity drop
                        && drop.blockPosition().equals(pos) && drop.getItem().is(Items.COOKED_BEEF)) {
                    e.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, cancel);
            try {
                oven.cook(level, (w, at) -> true, receive);
            } finally {
                NeoForge.EVENT_BUS.unregister(cancel);
            }
            h.assertTrue(oven.food(0).is(Items.BEEF) && drops(h, pos, Items.COOKED_BEEF) == 0,
                    "Cancelled insertion keeps the portion raw");
            oven.cook(level, (w, at) -> true, receive);
            use(h, POT, player, new ItemStack(Items.IRON_SHOVEL));
            oven.cook(level, (w, at) -> true, receive);
            h.assertValueEqual(drops(h, pos, Items.BEEF), 1, "Dousing releases the portion exactly once");
            use(h, POT, player, new ItemStack(DemonSupplies.get("treant_dry_wood")));
            h.assertTrue(oven.placeFood(level, player, new ItemStack(Items.CHICKEN), 1), "Relit fixture");
            oven.cook(level, (w, at) -> false, receive);
            h.assertValueEqual(drops(h, pos, Items.COOKED_CHICKEN), 1, "Ordinary cooking survives a closed route");
            h.assertValueEqual(calls[0], 0, "No quest progress for a failed, interrupted or ordinary cook");
        });
        h.succeed();
    }

    private static void shoot(GameTestHelper h, ServerPlayer actor, BlockPos target) {
        var fire = new FireBallProjectile(h.getLevel(), actor);
        fire.setPos(h.absoluteVec(Vec3.atLowerCornerOf(target).add(-1.75, .24, .5)));
        fire.setDeltaMovement(new Vec3(2.75, 0, 0));
        h.assertTrue(h.getLevel().addFreshEntity(fire), "The native projectile joins the fixture");
        fire.tick();
        h.assertTrue(fire.isRemoved(), "The projectile resolves once on the loaded collision lane");
    }

    private static Block hearth() { return DemonBlocks.get(ID); }

    private static BlockPos place(GameTestHelper h, BlockPos pos, BlockState state) {
        h.setBlock(pos.below(), Blocks.STONE);
        h.setBlock(pos, state);
        return h.absolutePos(pos);
    }

    private static CampHearthEntity entity(GameTestHelper h, BlockPos pos) {
        var result = h.getLevel().getBlockEntity(pos);
        if (!(result instanceof CampHearthEntity hearth)) throw new AssertionError("Missing hearth at " + pos);
        return hearth;
    }

    private static void use(GameTestHelper h, BlockPos pos, ServerPlayer player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        h.useBlock(pos, player);
    }

    private static List<ItemEntity> liveDrops(GameTestHelper h, BlockPos pos, Item item) {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2),
                drop -> !drop.isRemoved() && drop.getItem().is(item));
    }

    private static int drops(GameTestHelper h, BlockPos pos, Item item) {
        return liveDrops(h, pos, item).stream().mapToInt(drop -> drop.getItem().getCount()).sum();
    }

    private static void collect(GameTestHelper h, BlockPos pos, ServerPlayer player, Item item) {
        for (var drop : liveDrops(h, pos, item)) drop.playerTouch(player);
    }
}
