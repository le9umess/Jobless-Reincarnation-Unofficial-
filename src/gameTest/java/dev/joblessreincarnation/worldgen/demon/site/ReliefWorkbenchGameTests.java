package dev.joblessreincarnation.worldgen.demon.site;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import dev.joblessreincarnation.worldgen.demon.keepsake.CoastMark;
import dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes;
import dev.joblessreincarnation.worldgen.demon.site.IslandDiscovery.Site;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One server callback per case. Only the survey observations are supplied by the fixture. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReliefWorkbenchGameTests {
    private static final String BATCH = "reliefWorkbench04";
    private static final BlockPos TABLE = new BlockPos(4, 2, 5);
    private static final ResourceLocation RECIPE = ResourceLocation.fromNamespaceAndPath(
            JoblessReincarnation.MOD_ID, "island_relief");

    @GameTest(template = "empty", batch = BATCH)
    public static void reliefTwoReadersKeepPersonalChoicesAcrossReload(GameTestHelper h) throws ReflectiveOperationException {
        run(h, f -> {
            var a = f.owner;
            var b = f.visitor;
            var first = f.main;
            var second = f.wild;
            f.complete(a, first);
            f.complete(a, second);
            var tableA = f.open(a);
            var tableB = f.open(b);
            fill(tableA, 6, 1);
            fill(tableB, 1, 1);
            preview(tableA, second);
            tableB.clicked(0, 0, ClickType.PICKUP, b);
            require(f.mark(b) == 0 && tableB.getSlot(0).getItem().isEmpty()
                    && tableB.getCarried().isEmpty() && b.getInventory().isEmpty(), "Another reader lent permission");
            intact(tableB, 1, 1);
            f.complete(b, first);
            preview(tableB, first);
            f.reload();
            require(!f.data.select(f.world, b.getUUID(), CoastMark.of(second)), "Borrowing a pattern granted access");
            require(f.mark(a) == CoastMark.of(second) && f.mark(b) == CoastMark.of(first), "Reload mixed readers");
            preview(tableA, second);
            preview(tableB, first);
            require(f.data.recordSurvey(f.world, a.getUUID(), first, core(first)), "Repeat survey refused");
            RuinWorkbench.syncBook(a);
            preview(tableA, first);
            require(f.data.select(f.world, a.getUUID(), CoastMark.of(second)), "Could not reselect the other island");
            // No refresh here: the server still holds a previously authorized A, while B is now selected.
            preview(tableA, first);
            tableA.clicked(0, 0, ClickType.PICKUP, a);
            intact(tableA, 6, 1);
            require(a.getInventory().isEmpty() && tableA.getCarried().isEmpty(), "Stale preview delivered");
            require(tableA.getSlot(0).getItem().isEmpty() || CoastMark.of(tableA.getSlot(0).getItem()) == f.mark(a),
                    "Stale result survived refusal");
            tableA.slotsChanged(tableA.getSlot(1).container);
            preview(tableA, second);
            preview(tableB, first);
            var baseline = f.snapshot();
            tableB.clicked(0, 0, ClickType.PICKUP, b);
            tableA.clicked(0, 0, ClickType.PICKUP, a);
            exact(tableA.getCarried(), second);
            exact(tableB.getCarried(), first);
            empty(tableA);
            empty(tableB);
            require(a.getInventory().isEmpty() && b.getInventory().isEmpty(), "Duplicate output in player inventory");
            require(baseline.equals(f.snapshot()), "Crafting modified a personal receipt");
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void reliefBookStacksAndShiftConsumesExactlyTwice(GameTestHelper h) throws ReflectiveOperationException {
        run(h, f -> {
            var p = f.owner;
            f.complete(p, f.main);
            var menu = f.open(p);
            var inv = p.getInventory();
            inv.setItem(9, flake(2));
            inv.setItem(10, panel(2));
            for (int n = 1; n <= 2; n++) {
                menu.handlePlacement(false, f.recipe, p);
                intact(menu, 2, n); // Vanilla centres a one-column, two-row shaped recipe at slots 2 and 5.
                preview(menu, f.main);
            }
            require(inv.isEmpty(), "Second placement lost or duplicated materials");
            menu.clicked(0, 0, ClickType.QUICK_MOVE, p);
            empty(menu);
            require(menu.getCarried().isEmpty(), "Shift moved a result to the cursor");
            inventory(p, f.main, 2);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void reliefShiftRechecksBetweenNativeTransfers(GameTestHelper h) throws ReflectiveOperationException {
        run(h, f -> {
            var p = f.owner;
            f.complete(p, f.wild);
            f.complete(p, f.main);
            int[] calls = {0};
            // Change only the selection between two calls in the native QUICK_MOVE loop.
            // Both transfers still pass through CraftingMenu.quickMoveStack and its normal guard.
            p.openMenu(new SimpleMenuProvider((id, inv, actor) -> new CraftingMenu(id, inv,
                    ContainerLevelAccess.create(f.level, f.table)) {
                @Override public ItemStack quickMoveStack(Player player, int index) {
                    var taken = super.quickMoveStack(player, index);
                    if (index == 0 && ++calls[0] == 1) {
                        exact(taken, f.main);
                        preview(this, f.main);
                        require(f.data.select(f.world, p.getUUID(), CoastMark.of(f.wild)), "Shift fixture selection failed");
                    }
                    return taken;
                }
            }, Component.literal("Relief QA")));
            var menu = (CraftingMenu) p.containerMenu;
            require(menu.stillValid(p), "Missing physical workbench");
            fill(menu, 4, 2);
            preview(menu, f.main);
            menu.clicked(0, 0, ClickType.QUICK_MOVE, p);
            require(calls[0] == 2 && menu.getCarried().isEmpty(), "Expected a successful pass and a refused second pass");
            inventory(p, f.main, 1);
            intact(menu, 4, 1);
            menu.slotsChanged(menu.getSlot(1).container);
            preview(menu, f.wild);
            menu.clicked(0, 0, ClickType.PICKUP, p);
            exact(menu.getCarried(), f.wild);
            empty(menu);
        });
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void reliefRevocationAndClosedChannelCannotTake(GameTestHelper h) throws ReflectiveOperationException {
        run(h, f -> {
            var a = f.owner;
            var b = f.visitor;
            f.complete(a, f.main);
            f.complete(b, f.wild);
            var ma = f.open(a);
            var mb = f.open(b);
            fill(ma, 3, 1);
            fill(mb, 5, 1);
            preview(ma, f.main);
            preview(mb, f.wild);
            var saved = f.snapshot();
            f.install(new IslandDiscoveryData());
            require(f.mark(a) == 0 && a.getRecipeBook().contains(f.recipe), "Book-only fixture missing");
            ma.clicked(0, 0, ClickType.QUICK_MOVE, a);
            require(ma.getSlot(0).getItem().isEmpty() && ma.getCarried().isEmpty() && a.getInventory().isEmpty(),
                    "Old book or old output bypassed revoked authority");
            intact(ma, 3, 1);
            f.install(IslandDiscoveryData.load(saved, f.level.registryAccess()));
            require(f.mark(b) == CoastMark.of(f.wild), "Visitor lost the original proof");
            preview(mb, f.wild);
            var channel = b.connection.getConnection().channel();
            require(channel instanceof EmbeddedChannel && channel.isOpen(), "Only close a fixture channel");
            channel.close().syncUninterruptibly();
            require(!b.connection.isAcceptingMessages(), "Still connected");
            mb.clicked(0, 0, ClickType.PICKUP, b);
            require(mb.getSlot(0).getItem().isEmpty() && mb.getCarried().isEmpty() && b.getInventory().isEmpty(),
                    "Closed channel took the old preview");
            intact(mb, 5, 1);
            require(saved.equals(f.snapshot()), "Failed take changed the restored ledger");
        });
    }

    private static void run(GameTestHelper h, Consumer<Fixture> assertions) throws ReflectiveOperationException {
        var level = h.getLevel();
        var atlas = new DemonAtlas(level.getSeed());
        var previousPhase = DemonWorlds.phase(level);
        var previousWorld = DemonWorlds.identity(level);
        var field = DimensionDataStorage.class.getDeclaredField("cache");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var cache = (Map<String, SavedData>) field.get(level.getDataStorage());
        boolean existed = cache.containsKey(IslandDiscoveryData.NAME);
        var previous = cache.get(IslandDiscoveryData.NAME);
        int tick = level.getServer().getTickCount();
        try (var party = new StoneTreantParty(h)) {
            var owner = party.add(h.absolutePos(TABLE.south()).getBottomCenter());
            var visitor = party.add(h.absolutePos(TABLE.west()).getBottomCenter());
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, atlas, true, () -> {
                try (var f = new Fixture(h, owner, visitor, atlas, cache)) {
                    f.prepare();
                    assertions.accept(f);
                    require(f.drops().isEmpty(), "Unexpected workbench drop");
                }
            });
        } finally {
            if (existed) cache.put(IslandDiscoveryData.NAME, previous);
            else cache.remove(IslandDiscoveryData.NAME);
        }
        require(level.getServer().getTickCount() == tick && DemonWorlds.phase(level) == previousPhase
                && DemonWorlds.identity(level).equals(previousWorld) && cache.containsKey(IslandDiscoveryData.NAME) == existed
                && cache.get(IslandDiscoveryData.NAME) == previous, "Restore the exact admission and cache entry");
        h.succeed();
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel level;
        final BlockPos table;
        final ServerPlayer owner, visitor;
        final UUID world;
        final DemonAtlas.Island main, wild;
        final RecipeHolder<?> recipe;
        final Map<String, SavedData> cache;
        final Set<UUID> existing = new HashSet<>();
        IslandDiscoveryData data;
        boolean placed;

        Fixture(GameTestHelper h, ServerPlayer owner, ServerPlayer visitor, DemonAtlas atlas, Map<String, SavedData> cache) {
            this.h = h;
            this.level = h.getLevel();
            this.table = h.absolutePos(TABLE);
            this.owner = owner;
            this.visitor = visitor;
            this.world = DemonWorlds.identity(level).orElseThrow();
            this.main = atlas.main();
            this.wild = findWild(atlas);
            this.recipe = level.getRecipeManager().byKey(RECIPE).orElseThrow();
            this.cache = cache;
            require(CoastMark.valid(CoastMark.of(main)) && CoastMark.valid(CoastMark.of(wild))
                    && CoastMark.of(main) != CoastMark.of(wild), "Need two distinct real island marks");
            for (var drop : drops()) existing.add(drop.getUUID());
        }

        void prepare() {
            require(level.isLoaded(table) && level.getBlockState(table).isAir() && level.getBlockEntity(table) == null,
                    "Only place a crafting table in an empty loaded test cell");
            placed = level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
            require(placed, "Could not place the test table");
            install(new IslandDiscoveryData());
            require(mark(owner) == 0 && mark(visitor) == 0, "A new reader cannot have a selection");
        }

        void install(IslandDiscoveryData ledger) {
            data = ledger;
            cache.put(IslandDiscoveryData.NAME, data);
        }

        CompoundTag snapshot() { return data.save(new CompoundTag(), level.registryAccess()).copy(); }

        void reload() {
            var tag = snapshot();
            install(IslandDiscoveryData.load(tag, level.registryAccess()));
            require(tag.equals(snapshot()), "Survey data did not survive an in-memory round trip");
        }

        int mark(ServerPlayer p) {
            int mark = data.selected(world, p.getUUID());
            require(IslandDiscovery.selectedRelief(p) == mark, "Workbench did not resolve this reader");
            return mark;
        }

        void complete(ServerPlayer p, DemonAtlas.Island island) {
            var sites = core(island);
            var id = p.getUUID();
            for (int i = 0; i < sites.size(); i++) {
                require(data.visit(world, id, sites.get(i), SurveyEvidence.Origin.CURRENT) == IslandDiscoveryData.Change.COMPLETE,
                        "Each representative must be a first personal observation");
                if (i == 1) require(!data.recordSurvey(world, id, island, sites), "Two observations granted the craft");
            }
            require(data.recordSurvey(world, id, island, sites) && mark(p) == CoastMark.of(island),
                    "Three current sites did not select the surveyed island");
            RuinWorkbench.syncBook(p);
            require(p.getRecipeBook().contains(recipe), "Missing personal book entry");
        }

        CraftingMenu open(ServerPlayer p) {
            h.useBlock(TABLE, p);
            require(p.containerMenu instanceof CraftingMenu && p.containerMenu.stillValid(p), "Real table did not open");
            return (CraftingMenu) p.containerMenu;
        }

        List<ItemEntity> drops() {
            return level.getEntitiesOfClass(ItemEntity.class, new AABB(table).inflate(3),
                    item -> !existing.contains(item.getUUID()) && (item.getItem().is(Keepsakes.relief().asItem())
                            || item.getItem().is(flake(1).getItem()) || item.getItem().is(panel(1).getItem())));
        }

        @Override public void close() {
            try {
                try { clear(owner); } finally { clear(visitor); }
            } finally {
                if (placed && level.getBlockState(table).is(Blocks.CRAFTING_TABLE))
                    level.setBlockAndUpdate(table, Blocks.AIR.defaultBlockState());
                for (var drop : drops()) drop.discard();
            }
        }

        private static void clear(ServerPlayer p) {
            if (p.containerMenu instanceof CraftingMenu menu) {
                menu.setCarried(ItemStack.EMPTY);
                menu.clearCraftingContent();
                p.closeContainer();
            }
            p.getInventory().clearContent();
        }
    }

    private static DemonAtlas.Island findWild(DemonAtlas atlas) {
        for (int row = -4; row <= 4; row++) for (int col = -4; col <= 4; col++) {
            var candidate = atlas.wild(col, row);
            if (candidate.isPresent()) return candidate.get();
        }
        throw new AssertionError("No wild island in fixture atlas");
    }

    // Supply exactly the three primary slots; all positions are evidence fixtures, never loaded world chunks.
    private static List<Site> core(DemonAtlas.Island island) {
        return List.of(site(island, "bones", -16), site(island, "wreck", 0), site(island, "mine", 16));
    }

    private static Site site(DemonAtlas.Island island, String kind, int dx) {
        return new Site(DemonAtlas.VERSION, island.story(), island.col(), island.row(), kind,
                new BlockPos(island.x() + dx, 80, island.z()));
    }

    private static ItemStack flake(int n) { return new ItemStack(DemonSupplies.get("afterglow_flake"), n); }
    private static ItemStack panel(int n) { return new ItemStack(DemonBlocks.get("spiral_wall_panel"), n); }

    private static void fill(CraftingMenu menu, int top, int count) {
        menu.getSlot(top).set(flake(count));
        menu.getSlot(top + 3).set(panel(count));
    }

    private static void intact(CraftingMenu menu, int top, int count) {
        for (int i = 1; i <= 9; i++) {
            var expected = i == top ? flake(count) : i == top + 3 ? panel(count) : ItemStack.EMPTY;
            require(ItemStack.matches(expected, menu.getSlot(i).getItem()), "Changed inputs at " + i);
        }
    }

    private static void empty(CraftingMenu menu) {
        for (int i = 0; i <= 9; i++) require(menu.getSlot(i).getItem().isEmpty(), "Remaining stack at " + i);
    }

    private static void exact(ItemStack stack, DemonAtlas.Island island) {
        int mark = CoastMark.of(island);
        require(CoastMark.of(stack) == mark && ItemStack.matches(stack, Keepsakes.relief(mark)),
                "Wrong relief, stack count or components");
    }

    private static void preview(CraftingMenu menu, DemonAtlas.Island island) {
        exact(menu.getSlot(0).getItem(), island);
    }

    private static void inventory(ServerPlayer p, DemonAtlas.Island island, int amount) {
        int count = 0;
        for (var stack : p.getInventory().items) {
            if (stack.isEmpty()) continue;
            require(ItemStack.isSameItemSameComponents(stack, Keepsakes.relief(CoastMark.of(island))), "Foreign stack or mark");
            count += stack.getCount();
        }
        require(count == amount, "Expected " + amount + " reliefs, got " + count);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
