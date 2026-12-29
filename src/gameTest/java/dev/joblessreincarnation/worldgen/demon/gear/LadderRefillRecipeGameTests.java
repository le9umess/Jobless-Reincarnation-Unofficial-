package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LadderRefillRecipeGameTests {
    private static final String BATCH = "ladderRefill01";
    private static final String USED = JoblessReincarnation.MOD_ID + ":ladder_sections";
    private static final String A = "00000001-0000-4000-8000-000000000001";
    private static final String B = "fffffff0-0000-4000-8000-000000000002";
    private static final ResourceLocation ID = id("folding_ladder_refill");
    private static final BlockPos TABLE = new BlockPos(4, 2, 5);
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, path);
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static ItemStack rungs(int count) {
        return new ItemStack(DemonBlocks.get("ochre_iron_ladder"), count);
    }

    private static ItemStack pack(int a, int b) {
        var pack = new ItemStack(WastelandGear.get("folding_ladder"));
        pack.set(DataComponents.CUSTOM_NAME, Component.literal("Climber #17"));
        CustomData.update(DataComponents.CUSTOM_DATA, pack, data -> {
            data.putString("other_mod", "preserve");
            var bits = new CompoundTag();
            if (b != 0) bits.putInt(B, b);
            if (a != 0) bits.putInt(A, a);
            if (!bits.isEmpty()) data.put(USED, bits);
        });
        return pack;
    }

    private static LadderRefillRecipe recipe(GameTestHelper h) {
        var holder = h.getLevel().getRecipeManager().byKey(ID).orElseThrow();
        check(holder.value() instanceof LadderRefillRecipe && holder.value().isSpecial()
                && holder.value().getSerializer() == BuiltInRegistries.RECIPE_SERIALIZER.getOptional(ID).orElseThrow(),
                "Expected the registered data-driven custom recipe");
        return (LadderRefillRecipe) holder.value();
    }

    private static void reject(GameTestHelper h, ItemStack... items) {
        var input = CraftingInput.of(items.length, 1, List.of(items));
        var before = input.items().stream().map(ItemStack::copy).toList();
        var recipe = recipe(h);
        check(!recipe.matches(input, h.getLevel()) && recipe.assemble(input, h.getLevel().registryAccess()).isEmpty(),
                "Invalid input yielded a pack");
        for (int i = 0; i < input.size(); i++)
            check(ItemStack.matches(input.getItem(i), before.get(i)), "Rejection changed input " + i);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void refillWinsOnlyItsOwnInputsAndPreservesBatchOrder(GameTestHelper h) {
        var recipe = recipe(h);
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        check(!recipe.canCraftInDimensions(1, 1) && recipe.canCraftInDimensions(1, 2)
                && recipe.canCraftInDimensions(2, 1) && recipe.canCraftInDimensions(2, 2), "Trimmed grid");
        var initial = pack(37, 10); // A: 0,2,5 then B: 1,3. Deliberately inserted B first.
        var original = initial.copy();
        var input = CraftingInput.of(3, 3, List.of(rungs(4), ItemStack.EMPTY, rungs(1),
                ItemStack.EMPTY, initial, ItemStack.EMPTY, rungs(64), ItemStack.EMPTY, rungs(2)));
        var matches = manager.getRecipesFor(RecipeType.CRAFTING, input, level);
        check(matches.size() == 1 && matches.getFirst().id().equals(ID)
                && manager.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow().id().equals(ID),
                "Refill lost priority or conflicts with another recipe");
        var expected = pack(0, 8);
        for (int i = 0; i < 2; i++) {
            var result = recipe.assemble(input, level.registryAccess());
            check(result != initial && ItemStack.matches(result, expected)
                    && FoldingLadderItem.remaining(result) == 5, "Wrong UUID/low-bit order or lost components");
            check(recipe.getRemainingItems(input).stream().allMatch(ItemStack::isEmpty), "Duplicate remainder");
            result.shrink(1);
            check(ItemStack.matches(initial, original) && input.getItem(6).getCount() == 64, "Preview mutated inputs");
        }
        var fresh = CraftingInput.of(3, 3, List.of(rungs(1), rungs(1), rungs(1),
                new ItemStack(DemonSupplies.get("travel_knot")), rungs(1), rungs(1), rungs(1), ItemStack.EMPTY, ItemStack.EMPTY));
        var recipes = manager.getRecipesFor(RecipeType.CRAFTING, fresh, level);
        check(!recipe.matches(fresh, level) && recipes.size() == 1 && recipes.getFirst().id().equals(id("folding_ladder")),
                "Original six-rung recipe changed");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void refillRejectsMissingMixedExcessAndMalformedInputs(GameTestHelper h) {
        reject(h, pack(0, 0), rungs(1));
        reject(h, pack(1, 0));
        reject(h, rungs(1), rungs(1));
        reject(h, pack(1, 0), pack(1, 0), rungs(1));
        reject(h, pack(1, 0).copyWithCount(2), rungs(1));
        reject(h, pack(1, 0), new ItemStack(Items.LADDER));
        reject(h, pack(3, 0), rungs(1), new ItemStack(Items.STICK));
        reject(h, pack(1, 0), rungs(1), rungs(1));
        reject(h, pack(63, 0), rungs(1), rungs(1), rungs(1), rungs(1), rungs(1), rungs(1), rungs(1));
        for (var invalid : List.of(pack(-1, 0), pack(64, 0), pack(63, 1))) reject(h, invalid, rungs(1));
        for (int scenario = 0; scenario < 5; scenario++) {
            var broken = pack(0, 0);
            var debt = new CompoundTag();
            switch (scenario) {
                case 0 -> debt.putString(A, "1");
                case 1 -> debt.putInt("invalid", 1);
                case 2 -> debt.putInt(new UUID(0, 0).toString(), 1);
                case 3 -> debt.putInt(A, 0);
                default -> { } // An explicit empty mask compound is not a damaged six-section pack.
            }
            CustomData.update(DataComponents.CUSTOM_DATA, broken, tag -> tag.put(USED, debt));
            reject(h, broken, rungs(1));
        }
        var wrongType = pack(0, 0);
        CustomData.update(DataComponents.CUSTOM_DATA, wrongType, tag -> tag.putInt(USED, 63));
        reject(h, wrongType, rungs(1));
        h.succeed();
    }

    private static ItemStack take(ServerPlayer player, AbstractContainerMenu menu) {
        check(menu == player.containerMenu && menu.getCarried().isEmpty(), "No active grid or occupied cursor");
        var preview = menu.getSlot(0).getItem().copy();
        check(!preview.isEmpty(), "Missing result");
        menu.clicked(0, 0, ClickType.PICKUP, player);
        check(ItemStack.matches(preview, menu.getCarried()) && menu.getSlot(0).getItem().isEmpty(), "Wrong pickup");
        var out = menu.getCarried();
        menu.setCarried(ItemStack.EMPTY);
        return out;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void realInventoryRefillConsumesOnePerSlotAndRejectsOverpayment(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(TABLE).getBottomCenter());
            var menu = player.inventoryMenu;
            menu.getSlot(4).set(pack(37, 10));
            menu.getSlot(2).set(rungs(64));
            var result = take(player, menu);
            check(ItemStack.matches(result, pack(36, 10)) && menu.getSlot(4).getItem().isEmpty()
                    && ItemStack.matches(menu.getSlot(2).getItem(), rungs(63)), "Single stack paid more than one");
            menu.getSlot(2).set(ItemStack.EMPTY);
            menu.getSlot(1).set(pack(1, 0));
            menu.getSlot(2).set(rungs(7));
            menu.getSlot(3).set(rungs(1));
            check(menu.getSlot(0).getItem().isEmpty(), "Stale result after overpayment");
            menu.clicked(0, 0, ClickType.PICKUP, player);
            check(menu.getCarried().isEmpty() && ItemStack.matches(menu.getSlot(1).getItem(), pack(1, 0))
                    && ItemStack.matches(menu.getSlot(2).getItem(), rungs(7))
                    && ItemStack.matches(menu.getSlot(3).getItem(), rungs(1)), "Excess input was consumed");
            menu.getSlot(3).set(ItemStack.EMPTY);
            check(ItemStack.matches(take(player, menu), pack(0, 0))
                    && ItemStack.matches(menu.getSlot(2).getItem(), rungs(6)), "Final refill lost data or consumed excess");
            menu.getSlot(2).set(ItemStack.EMPTY);
        }
        h.succeed();
    }

    private static CraftingMenu table(GameTestHelper h, ServerPlayer player) {
        h.setBlock(TABLE, Blocks.CRAFTING_TABLE);
        player.moveTo(h.absolutePos(TABLE.south()).getBottomCenter());
        h.useBlock(TABLE, player);
        check(player.containerMenu instanceof CraftingMenu && player.containerMenu.stillValid(player), "Real crafting table");
        return (CraftingMenu) player.containerMenu;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void realTableShiftTakeKeepsSixIndependentRemainders(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var player = party.add(h.absolutePos(TABLE.south()).getBottomCenter());
            var grid = table(h, player);
            grid.getSlot(9).set(pack(63, 0));
            for (int slot = 1; slot <= 6; slot++) grid.getSlot(slot).set(rungs(slot + 1));
            check(ItemStack.matches(grid.getSlot(0).getItem(), pack(0, 0)), "Full refill preview");
            grid.clicked(0, 0, ClickType.QUICK_MOVE, player);
            check(grid.getSlot(0).getItem().isEmpty() && grid.getSlot(9).getItem().isEmpty(), "Reused carrier");
            for (int slot = 1; slot <= 6; slot++) {
                check(ItemStack.matches(grid.getSlot(slot).getItem(), rungs(slot)), "Remainder in slot " + slot);
                grid.getSlot(slot).set(ItemStack.EMPTY);
            }
            check(player.getInventory().items.stream().filter(stack -> ItemStack.matches(stack, pack(0, 0))).count() == 1,
                    "Shift click must deliver exactly one refilled pack");
            player.closeContainer();
        }
        h.succeed();
    }

    private static final class Cliff {
        final GameTestHelper h;
        final ServerPlayer player;
        final BlockPos wall, top;

        Cliff(GameTestHelper h, StoneTreantParty party) throws Exception {
            this.h = h;
            wall = h.absolutePos(new BlockPos(6, 6, 6));
            top = wall.south();
            var level = h.getLevel();
            for (int i = 0; i < 6; i++) {
                level.setBlock(wall.below(i), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                level.setBlock(top.below(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
            player = party.add(wall.south(3).below().getBottomCenter());
            player.setItemInHand(HAND, pack(0, 0));
            check(use(wall, false) && stock() == 0 && attached() == 6, "Reserve six real sections");
        }

        boolean use(BlockPos p, boolean crouching) {
            player.setShiftKeyDown(crouching);
            try {
                var hit = new BlockHitResult(Vec3.atCenterOf(p).relative(Direction.SOUTH, .5), Direction.SOUTH, p, false);
                return player.gameMode.useItemOn(player, h.getLevel(), player.getItemInHand(HAND), HAND, hit).consumesAction();
            } finally { player.setShiftKeyDown(false); }
        }

        int stock() { return FoldingLadderItem.remaining(player.getItemInHand(HAND)); }

        int attached() {
            int count = 0;
            for (int i = 0; i < 6; i++)
                if (h.getLevel().getBlockState(top.below(i)).is(DemonBlocks.get("ochre_iron_ladder"))) count++;
            return count;
        }

        List<ItemEntity> drops() {
            return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(top).expandTowards(0, -5, 0).inflate(1),
                    drop -> drop.getItem().is(rungs(1).getItem()));
        }

        void craft(ItemStack... material) {
            var carried = player.getItemInHand(HAND);
            player.setItemInHand(HAND, ItemStack.EMPTY);
            boolean useTable = material.length > 3;
            AbstractContainerMenu menu = useTable ? table(h, player) : player.inventoryMenu;
            menu.getSlot(1).set(carried);
            for (int i = 0; i < material.length; i++) menu.getSlot(i + 2).set(material[i]);
            var result = take(player, menu);
            for (int i = 0; i <= material.length; i++)
                check(menu.getSlot(i + 1).getItem().isEmpty(), "Unpaid section or extra pack");
            if (useTable) player.closeContainer();
            // Persist exactly the produced item; no copy of the pre-refill pack is put back.
            var regs = h.getLevel().registryAccess();
            player.setItemInHand(HAND, ItemStack.parse(regs, result.save(regs)).orElseThrow());
            player.moveTo(wall.south(3).below().getBottomCenter());
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void refillingTwoHangingSectionsLeavesThemAsOrdinaryLadders(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var cliff = new Cliff(h, party);
            cliff.craft(rungs(1), rungs(1));
            check(cliff.stock() == 2 && cliff.attached() == 6, "Crafting changed the hanging column");
            check(!cliff.use(cliff.top, true) && !cliff.use(cliff.top.below(), true), "Retired slots still claimable");
            check(cliff.use(cliff.top.below(2), true), "Unreplaced four must fold");
            check(cliff.stock() == 6 && cliff.attached() == 2 && cliff.drops().isEmpty(), "Expected eight total sections");
            for (int i = 0; i < 2; i++)
                check(h.getLevel().destroyBlock(cliff.top.below(i), true, cliff.player), "Ordinary rung break");
            check(cliff.stock() == 6 && cliff.attached() == 0
                    && cliff.drops().stream().mapToInt(e -> e.getItem().getCount()).sum() == 2,
                    "A retired section must drop once as an ordinary ladder");
            cliff.drops().forEach(ItemEntity::discard);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void fullyRefilledHangingPackCannotCollectAnOldColumnAfterReload(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var cliff = new Cliff(h, party);
            cliff.craft(rungs(1), rungs(1), rungs(1), rungs(1), rungs(1), rungs(1));
            check(ItemStack.matches(cliff.player.getItemInHand(HAND), pack(0, 0)), "Name or other data lost");
            for (int i = 0; i < 6; i++) {
                var pos = cliff.top.below(i);
                cliff.player.moveTo(pos.south(2).getBottomCenter());
                check(!cliff.use(pos, true), "Paid twice at old slot " + i);
            }
            check(cliff.stock() == 6 && cliff.attached() == 6 && cliff.drops().isEmpty(), "Total must remain six plus six");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void minedRungRepairsARealFiveSectionPack(GameTestHelper h) throws Exception {
        try (var party = new StoneTreantParty(h)) {
            var cliff = new Cliff(h, party);
            check(h.getLevel().destroyBlock(cliff.top.below(2), true, cliff.player), "Mine one rung");
            check(cliff.use(cliff.top, true) && cliff.stock() == 5 && cliff.attached() == 0, "Recover five");
            var drops = cliff.drops();
            check(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), rungs(1)), "One real loose section");
            var drop = drops.getFirst();
            drop.setNoPickUpDelay();
            drop.playerTouch(cliff.player);
            check(drop.isRemoved() && cliff.drops().isEmpty(), "Real pickup");
            var inventory = cliff.player.getInventory();
            int slot = inventory.findSlotMatchingItem(rungs(1));
            check(slot >= 0, "Pickup missing");
            cliff.craft(inventory.removeItem(slot, 1));
            check(cliff.stock() == 6 && cliff.attached() == 0 && inventory.countItem(rungs(1).getItem()) == 0,
                    "Six to zero to five to six must not leave a seventh rung");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 80)
    public static void crafterChecksTheActualPackAndConsumesOneItemPerOccupiedSlot(GameTestHelper h) {
        var pos = new BlockPos(5, 2, 7);
        var power = pos.south();
        h.setBlock(pos.north(), Blocks.BARREL);
        h.setBlock(pos, Blocks.CRAFTER);
        CrafterBlockEntity machine = h.getBlockEntity(pos);
        Container barrel = h.getBlockEntity(pos.north());
        // Keep the exact same slot layout for every pulse, including the negative controls.
        var inputs = List.of(pack(3, 0), pack(1, 0), pack(0, 0), pack(64, 0), pack(0, 14));
        for (int i = 0; i < inputs.size(); i++) {
            final int cycle = i;
            var input = inputs.get(i);
            h.runAfterDelay(1 + i * 12, () -> {
                machine.setItem(0, input.copy());
                machine.setItem(4, rungs(5));
                machine.setItem(8, rungs(2));
                h.pulseRedstone(power, 7);
                check(h.getBlockState(pos).getValue(CrafterBlock.TRIGGERED), "No real redstone edge");
            });
            h.runAfterDelay(10 + i * 12, () -> {
                if (cycle == 0 || cycle == 4) {
                    var expected = cycle == 0 ? pack(0, 0) : pack(0, 8);
                    check(machine.getItem(0).isEmpty() && ItemStack.matches(machine.getItem(4), rungs(4))
                            && ItemStack.matches(machine.getItem(8), rungs(1)), "Incorrect crafter payment");
                    check(ItemStack.matches(barrel.getItem(0), expected) && barrel.countItem(expected.getItem()) == 1,
                            "Expected one named pack with updated debt");
                } else {
                    check(ItemStack.matches(machine.getItem(0), input) && ItemStack.matches(machine.getItem(4), rungs(5))
                            && ItemStack.matches(machine.getItem(8), rungs(2)) && barrel.isEmpty(), "Invalid matrix consumed");
                }
                check(machine.countItem(rungs(1).getItem()) + barrel.countItem(rungs(1).getItem())
                        == (cycle == 0 || cycle == 4 ? 5 : 7), "Duplicated loose rungs");
                machine.clearContent();
                barrel.clearContent();
                if (cycle == inputs.size() - 1) h.succeed();
            });
        }
    }

    private LadderRefillRecipeGameTests() {}
}
