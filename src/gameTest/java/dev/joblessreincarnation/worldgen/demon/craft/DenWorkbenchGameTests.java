package dev.joblessreincarnation.worldgen.demon.craft;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.gear.WastelandGear;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewardFixture;
import dev.joblessreincarnation.worldgen.demon.reward.DenRewards;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenWorkbenchGameTests {
    private static final String BATCH = "denWorkbench04";
    private static final BlockPos TABLE = new BlockPos(4, 2, 5);
    private static final List<Design> FOUR = List.of(
            new Design("wolf_fang_dagger", "  A", " OO", "K  "),
            new Design("tortoise_maul", "SFS", " PF", " P "),
            new Design("tortoise_shield", "PSP", "FSF", " P "),
            new Design("tortoise_cuirass", "SHS", "OIO", " O "));

    private DenWorkbenchGameTests() {}

    private record Design(String id, String top, String middle, String bottom) {
        ItemStack result() { return new ItemStack(WastelandGear.get(id)); }
        List<ItemStack> grid(int count) {
            var stacks = new ArrayList<ItemStack>(9);
            for (char token : (top + middle + bottom).toCharArray()) {
                ItemLike item = switch (token) {
                    case 'A' -> DemonSupplies.get("acid_wolf_fang");
                    case 'O' -> DemonSupplies.get("ochre_iron_ingot");
                    case 'K' -> DemonSupplies.get("travel_knot");
                    case 'F' -> DemonSupplies.get("ochre_fitting");
                    case 'S' -> DemonSupplies.get("tortoise_scute");
                    case 'H' -> DemonSupplies.get("coyote_pelt");
                    case 'I' -> Items.IRON_INGOT;
                    case 'P' -> DemonBlocks.get("stonebark_planks");
                    case ' ' -> Items.AIR;
                    default -> throw new AssertionError(token);
                };
                stacks.add(item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, count));
            }
            return stacks;
        }
        RecipeHolder<?> holder(GameTestHelper h) {
            return h.getLevel().getRecipeManager().byKey(RuinRecipe.id(id)).orElseThrow();
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void fourRecipesAreBookPatternsOnlyWithoutAnOwner(GameTestHelper h) {
        var level = h.getLevel();
        for (var design : FOUR) {
            var holder = design.holder(h);
            var recipe = (RuinRecipe) holder.value();
            var grid = design.grid(1);
            var input = CraftingInput.of(3, 3, grid);
            require(RuinRecipe.bound(holder, recipe) && recipe.den() && !recipe.isIncomplete() && !recipe.isSpecial()
                    && holder.id().equals(BuiltInRegistries.ITEM.getKey(design.result().getItem()))
                    && RuinRecipe.denOutput(design.result()) && RuinRecipe.guarded(design.result())
                    && recipe.getWidth() == 3 && recipe.getHeight() == 3 && recipe.fits(input)
                    && !recipe.canCraftInDimensions(2, 2)
                    && ItemStack.matches(design.result(), recipe.getResultItem(level.registryAccess())), design.id);
            require(!recipe.matches(input, level) && recipe.assemble(input, level.registryAccess()).isEmpty()
                    && level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).isEmpty(),
                    "No anonymous assembly or conflicting public recipe: " + design.id);
            var mirrored = design.grid(1);
            for (int row = 0; row < 3; row++) java.util.Collections.swap(mirrored, row * 3, row * 3 + 2);
            require(recipe.fits(CraftingInput.of(3, 3, mirrored)), "Normal shaped mirror");
            for (int i = 0; i < 9; i++) {
                var bad = design.grid(1);
                bad.set(i, bad.get(i).isEmpty() ? new ItemStack(Items.STICK) : ItemStack.EMPTY);
                require(!recipe.fits(CraftingInput.of(3, 3, bad)), "Missing or extra slot " + i + ": " + design.id);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH, timeoutTicks = 90)
    public static void nativeCrafterKeepsAllFourMatricesAndStillCraftsAControl(GameTestHelper h) {
        var pos = new BlockPos(5, 2, 7);
        var power = pos.south();
        h.setBlock(pos.north(), Blocks.BARREL);
        h.setBlock(pos, Blocks.CRAFTER);
        CrafterBlockEntity crafter = h.getBlockEntity(pos);
        Container receiver = h.getBlockEntity(pos.north());
        for (int index = 0; index < FOUR.size(); index++) {
            var design = FOUR.get(index);
            var grid = design.grid(1);
            h.runAfterDelay(1 + index * 12, () -> {
                for (int i = 0; i < 9; i++) crafter.setItem(i, grid.get(i).copy());
                h.pulseRedstone(power, 7);
                require(h.getBlockState(pos).getValue(CrafterBlock.TRIGGERED), "Missing redstone edge");
            });
            h.runAfterDelay(10 + index * 12, () -> {
                for (int i = 0; i < 9; i++) require(ItemStack.matches(crafter.getItem(i), grid.get(i)), design.id);
                require(receiver.isEmpty(), "Machine output: " + design.id);
                crafter.clearContent();
            });
        }
        h.runAfterDelay(49, () -> {
            crafter.setItem(0, new ItemStack(Items.OAK_PLANKS));
            h.pulseRedstone(power, 7);
        });
        h.runAfterDelay(58, () -> {
            require(crafter.isEmpty() && ItemStack.matches(receiver.getItem(0), new ItemStack(Items.OAK_BUTTON)),
                    "Positive control: the same crafter and barrel must actually work");
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void bookAloneStaleResultsAndInventoryGridCannotIssueGear(GameTestHelper h) throws Exception {
        run(h, (player, peer) -> {
            for (var design : FOUR) {
                var holder = design.holder(h);
                player.awardRecipes(List.of(holder));
                require(player.getRecipeBook().contains(holder) && !DenRewards.knows(player), "Book-only actor");
                var grid = design.grid(1);
                for (int i = 0; i < 9; i++) player.getInventory().setItem(9 + i, grid.get(i).copy());
                player.inventoryMenu.handlePlacement(true, holder, player);
                require(player.inventoryMenu.getSlot(0).getItem().isEmpty(), "Inventory recipe book issued gear");
                var inventoryResult = (ResultContainer) player.inventoryMenu.getSlot(0).container;
                inventoryResult.setRecipeUsed(holder);
                inventoryResult.setItem(0, design.result());
                player.inventoryMenu.clicked(0, 0, ClickType.PICKUP, player);
                require(player.inventoryMenu.getCarried().isEmpty() && inventoryResult.isEmpty(), "Stale 2x2 output");
                var menu = open(h, player);
                for (boolean all : List.of(false, true)) menu.handlePlacement(all, holder, player);
                for (int i = 0; i < 9; i++) require(ItemStack.matches(grid.get(i), player.getInventory().getItem(i+9)),
                        "Book moved a material without authority: " + design.id);
                empty(menu);
                player.getInventory().clearContent();
                fill(menu, grid);
                require(menu.getSlot(0).getItem().isEmpty(), "Preview from a book unlock");
                var result = (ResultContainer) menu.getSlot(0).container;
                for (var click : List.of(ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.THROW)) {
                    for (int i = 0; i < 2; i++) {
                        result.setRecipeUsed(i == 0 ? null : holder);
                        result.setItem(0, design.result());
                        menu.clicked(0, 0, click, player);
                        denied(menu, player, grid);
                    }
                }
                result.setItem(0, design.result());
                require(menu.quickMoveStack(player, 0).isEmpty(), "Direct quick move");
                denied(menu, player, grid);
                reset(player);
            }
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void winnerCanCraftEachDesignButAnotherReaderCannotTakeThePreview(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> DenRewardFixture.withWin(owner, () -> {
            RuinWorkbench.syncBook(owner);
            var table = open(h, owner);
            var other = open(h, visitor);
            for (var design : FOUR) {
                var holder = design.holder(h);
                require(owner.getRecipeBook().contains(holder) && !visitor.getRecipeBook().contains(holder),
                        "Personal book entry: " + design.id);
                var grid = design.grid(1);
                fill(other, grid);
                require(other.getSlot(0).getItem().isEmpty(), "Visitor has no rights");
                clear(other);
                fill(table, grid);
                preview(table, design);
                table.clicked(0, 0, ClickType.PICKUP, visitor);
                denied(table, visitor, grid);
                require(owner.getInventory().isEmpty(), "Visitor's click disturbed owner inventory");
                table.slotsChanged(table.getSlot(1).container);
                preview(table, design);
                table.clicked(0, 0, ClickType.PICKUP, owner);
                require(ItemStack.matches(table.getCarried(), design.result()) && DenRewards.knows(owner),
                        "One authorized take must preserve the pattern");
                table.setCarried(ItemStack.EMPTY);
                empty(table);
            }
        }));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void authorizedBookAndShiftConsumeOneMatrixPerOutput(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> DenRewardFixture.withWin(owner, () -> {
            RuinWorkbench.syncBook(owner);
            var table = open(h, owner);
            for (var design : FOUR) {
                var grid = design.grid(2);
                for (int i = 0; i < 9; i++) owner.getInventory().setItem(9 + i, grid.get(i).copy());
                table.handlePlacement(false, design.holder(h), owner);
                preview(table, design);
                intact(table, design.grid(1));
                table.handlePlacement(false, design.holder(h), owner);
                preview(table, design);
                intact(table, grid);
                require(owner.getInventory().isEmpty(), "Book consumed or duplicated items");
                table.clicked(0, 0, ClickType.QUICK_MOVE, owner);
                empty(table);
                require(owner.getInventory().countItem(WastelandGear.get(design.id)) == 2
                        && table.getCarried().isEmpty() && DenRewards.knows(owner), "Two authorized outputs: " + design.id);
                owner.getInventory().clearContent();
            }
        }));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void supersededAuthorityAndFabricatedHolderRefuseARealPreview(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> {
            var design = FOUR.getFirst();
            var grid = design.grid(1);
            var table = open(h, owner);
            DenRewardFixture.withWin(owner, () -> {
                RuinWorkbench.syncBook(owner);
                fill(table, grid);
                preview(table, design);
                var holder = design.holder(h);
                ((ResultContainer)table.getSlot(0).container).setRecipeUsed(new RecipeHolder<>(holder.id(), holder.value()));
                table.clicked(0, 0, ClickType.SWAP, owner);
                denied(table, owner, grid);
                table.slotsChanged(table.getSlot(1).container);
                preview(table, design);
            });
            require(!DenRewards.knows(owner) && owner.getRecipeBook().contains(design.holder(h)), "Only old book retained");
            table.clicked(0, 0, ClickType.QUICK_MOVE, owner);
            denied(table, owner, grid);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void shiftRechecksConnectionBetweenNativeTransfers(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> DenRewardFixture.withWin(owner, () -> {
            var design = FOUR.get(2);
            RuinWorkbench.syncBook(owner);
            int[] passes = {0};
            var original = owner.connection;
            owner.openMenu(new SimpleMenuProvider((id, inventory, p) -> new CraftingMenu(id, inventory,
                    ContainerLevelAccess.create(h.getLevel(), h.absolutePos(TABLE))) {
                @Override public ItemStack quickMoveStack(Player actor, int slot) {
                    var taken = super.quickMoveStack(actor, slot);
                    if (slot == 0 && ++passes[0] == 1) {
                        require(ItemStack.matches(taken, design.result()), "Native first pass");
                        preview(this, design);
                        owner.connection = visitor.connection;
                    }
                    return taken;
                }
            }, Component.literal("Den craft QA")));
            var table = (CraftingMenu) owner.containerMenu;
            fill(table, design.grid(2));
            preview(table, design);
            try {
                table.clicked(0, 0, ClickType.QUICK_MOVE, owner);
            } finally {
                owner.connection = original;
            }
            require(passes[0] == 2 && owner.getInventory().countItem(WastelandGear.get(design.id)) == 1
                    && visitor.getInventory().isEmpty() && table.getSlot(0).getItem().isEmpty(),
                    "A changed connection must stop the second pass");
            intact(table, design.grid(1));
        }));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void newlyLearnedDenRecipeRefreshesOpenTableAndRequiresSpace(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> {
            var design = FOUR.get(1);
            var menu = open(h, owner);
            var grid = design.grid(1);
            fill(menu, grid);
            denied(menu, owner, grid);
            DenRewardFixture.withWin(owner, () -> {
                RuinWorkbench.syncBook(owner);
                preview(menu, design);
                var inventory = owner.getInventory();
                for (int i = 0; i < inventory.items.size(); i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
                menu.clicked(0, 0, ClickType.QUICK_MOVE, owner);
                intact(menu, grid);
                preview(menu, design);
                require(inventory.countItem(Items.STONE) == inventory.items.size() * 64
                        && menu.getCarried().isEmpty(), "No free slot, no item or ingredient loss");
                inventory.setItem(4, ItemStack.EMPTY);
                menu.clicked(0, 4, ClickType.SWAP, owner);
                empty(menu);
                require(ItemStack.matches(inventory.getItem(4), design.result())
                        && inventory.countItem(Items.STONE) == (inventory.items.size() - 1) * 64
                        && menu.getCarried().isEmpty() && DenRewards.knows(owner), "Number key takes exactly one maul");
            });
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void staleDenOutputAndChangedInputsCannotSurviveTake(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> DenRewardFixture.withWin(owner, () -> {
            var design = FOUR.get(3);
            var menu = open(h, owner);
            RuinWorkbench.syncBook(owner);
            var grid = design.grid(1);
            fill(menu, grid);
            var result = (ResultContainer)menu.getSlot(0).container;
            var renamed = design.result();
            renamed.set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
            for (var unexpected : List.of(renamed, FOUR.getFirst().result(), new ItemStack(Items.STICK))) {
                preview(menu, design);
                result.setItem(0, unexpected);
                menu.clicked(0, 0, ClickType.PICKUP, owner);
                denied(menu, owner, grid);
                menu.slotsChanged(menu.getSlot(1).container);
            }
            // Remove a real ingredient without triggering a refresh. The stale slot proof is still on the table.
            preview(menu, design);
            menu.getSlot(1).getItem().shrink(1);
            grid.set(0, ItemStack.EMPTY);
            menu.clicked(0, 0, ClickType.THROW, owner);
            denied(menu, owner, grid);
        }));
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void existingGearCanStillBeRepairedWithoutLearningItsDesign(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> {
            var design = FOUR.getFirst();
            var first = design.result();
            require(first.isDamageableItem() && first.isRepairable(), "Dagger supports vanilla two-item repair");
            first.setDamageValue(first.getMaxDamage() - 1);
            repair(owner, open(h, owner), first);
            owner.closeContainer();
            repair(owner, owner.inventoryMenu, first);
            require(!DenRewards.knows(owner) && !owner.getRecipeBook().contains(design.holder(h)),
                    "Repair cannot teach the locked recipe");
        });
    }

    private static void repair(ServerPlayer owner, AbstractContainerMenu menu, ItemStack first) {
        menu.getSlot(1).set(first.copy());
        menu.getSlot(2).set(first.copy());
        var expected = menu.getSlot(0).getItem().copy();
        require(expected.is(first.getItem()) && expected.getDamageValue() < first.getDamageValue(),
                "Vanilla repair result");
        menu.clicked(0, 0, ClickType.PICKUP, owner);
        require(ItemStack.matches(menu.getCarried(), expected) && menu.getSlot(0).getItem().isEmpty()
                && menu.getSlot(1).getItem().isEmpty() && menu.getSlot(2).getItem().isEmpty(),
                "Repair takes both original items once");
        menu.setCarried(ItemStack.EMPTY);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void closedConnectionCannotDeliverAnApprovedDenPreview(GameTestHelper h) throws Exception {
        run(h, (owner, visitor) -> DenRewardFixture.withWin(owner, () -> {
            RuinWorkbench.syncBook(owner);
            var table = open(h, owner);
            var design = FOUR.get(2);
            var grid = design.grid(1);
            fill(table, grid);
            preview(table, design);
            var channel = owner.connection.getConnection().channel();
            require(channel instanceof io.netty.channel.embedded.EmbeddedChannel && channel.isOpen(),
                    "Only close an isolated test connection");
            channel.close().syncUninterruptibly();
            require(!owner.connection.isAcceptingMessages(), "Expected a closed test connection");
            table.clicked(0, 0, ClickType.PICKUP, owner);
            denied(table, owner, grid);
        }));
    }

    private static void run(GameTestHelper h, BiConsumer<ServerPlayer, ServerPlayer> checks) throws Exception {
        var level = h.getLevel();
        h.setBlock(TABLE, Blocks.CRAFTING_TABLE);
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(TABLE.south()).getBottomCenter());
            var visitor = party.add(h.absolutePos(TABLE.west()).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                require(DemonWorlds.identity(level).isPresent() && !DenRewards.knows(owner) && !DenRewards.knows(visitor),
                        "Fresh readers in an open world");
                try {
                    checks.accept(owner, visitor);
                    require(level.getEntitiesOfClass(ItemEntity.class, new AABB(h.absolutePos(TABLE)).inflate(3),
                            item -> RuinRecipe.denOutput(item.getItem())).isEmpty(), "Unexpected dropped gear");
                } finally {
                    reset(owner);
                    reset(visitor);
                }
            });
        }
        h.succeed();
    }

    private static CraftingMenu open(GameTestHelper h, ServerPlayer player) {
        h.useBlock(TABLE, player);
        require(player.containerMenu instanceof CraftingMenu && player.containerMenu.stillValid(player), "Real workbench");
        return (CraftingMenu) player.containerMenu;
    }

    private static void reset(ServerPlayer player) {
        if (player.containerMenu instanceof CraftingMenu table) {
            clear(table);
            player.closeContainer();
        }
        player.getInventory().clearContent();
    }

    private static void clear(CraftingMenu menu) {
        menu.setCarried(ItemStack.EMPTY);
        for (int i = 1; i <= 9; i++) menu.getSlot(i).set(ItemStack.EMPTY);
    }

    private static void fill(CraftingMenu menu, List<ItemStack> grid) {
        for (int i = 0; i < 9; i++) menu.getSlot(i + 1).set(grid.get(i).copy());
    }

    private static void preview(CraftingMenu menu, Design design) {
        require(ItemStack.matches(menu.getSlot(0).getItem(), design.result()), "Wrong preview: " + design.id);
    }

    private static void empty(CraftingMenu menu) {
        for (int i = 0; i <= 9; i++) require(menu.getSlot(i).getItem().isEmpty(), "Unexpected item in slot " + i);
    }

    private static void intact(CraftingMenu menu, List<ItemStack> grid) {
        for (int i = 0; i < 9; i++) require(ItemStack.matches(menu.getSlot(i + 1).getItem(), grid.get(i)), "Changed slot " + i);
    }

    private static void denied(CraftingMenu menu, ServerPlayer player, List<ItemStack> grid) {
        intact(menu, grid);
        require(menu.getSlot(0).getItem().isEmpty() && menu.getCarried().isEmpty()
                && player.getInventory().isEmpty(), "Refused take changed cursor or inventory");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
