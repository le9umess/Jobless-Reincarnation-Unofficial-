package dev.joblessreincarnation.worldgen.demon.site;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonMusicAdmission;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.craft.RuinTools;
import dev.joblessreincarnation.worldgen.demon.craft.RuinWorkbench;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Synthetic old seal receipts and temporary identities, exercised through the real workbench. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RuinAuthorizedWorkbenchGameTests {
    private static final String CHISEL = "fossil_chisel";
    private static final String BOOTS = "trail_boots";
    private static final BlockPos TABLE = new BlockPos(4, 2, 5);
    private static final BlockPos CRAFTER = new BlockPos(5, 2, 7);
    private static final BlockPos OLD_RUIN = new BlockPos(8765, 86, -3084);

    @GameTest(template = "empty")
    public static void oldSealOwnerCanCraftBootsAndARealPreviewNeedsLiveAuthorityAtTake(GameTestHelper h)
            throws ReflectiveOperationException {
        withFixture(h, fixture -> {
            var owner = fixture.owner;
            var visitor = fixture.visitor;
            var menu = fixture.open(owner);
            var input = bootsGrid();
            fill(menu, input);
            require(result(menu, BOOTS), "The returned reader must get a real authorized preview");

            var guestMenu = fixture.open(visitor);
            fill(guestMenu, input);
            guestMenu.clicked(0, 0, ClickType.PICKUP, visitor);
            require(guestMenu.getSlot(0).getItem().isEmpty() && guestMenu.getCarried().isEmpty()
                    && result(menu, BOOTS), "Two players at the same table must keep independent authority and previews");
            same(input, i -> guestMenu.getSlot(i + 1).getItem(), "Visitor input");

            UUID ownerId = owner.getUUID();
            // Leave the genuinely issued result in place but detach the owning connection's identity.
            require(fixture.byId.remove(ownerId, owner), "Fixture owner must still be registered before revoking");
            try {
                require(result(menu, BOOTS), "The previously authorized result must still be in the slot");
                menu.clicked(0, 0, ClickType.PICKUP, owner);
                require(menu.getSlot(0).getItem().isEmpty() && menu.getCarried().isEmpty()
                        && owner.deliveries.isEmpty(), "A stale formerly authorized preview must not deliver boots");
                same(input, i -> menu.getSlot(i + 1).getItem(), "Input after loss of authority");
            } finally {
                require(fixture.byId.putIfAbsent(ownerId, owner) == null, "Restore only this fixture's missing player entry");
            }

            menu.slotsChanged(menu.getSlot(1).container);
            require(result(menu, BOOTS), "Restoring the current player must allow another real preview");
            menu.clicked(0, 0, ClickType.PICKUP, owner);
            require(ItemStack.matches(new ItemStack(RuinTools.get(BOOTS)), menu.getCarried())
                    && menu.getSlot(0).getItem().isEmpty() && owner.deliveries.equals(List.of(recipeId(BOOTS))),
                    "Authorized take must deliver exactly one pair with one real recipe completion");
            emptyMatrix(menu);
            fixture.noNewDrops();
        });
    }

    @GameTest(template = "empty")
    public static void authorizedShiftCraftLeavesFullInventoryIntactThenConsumesTwoChiselRecipes(GameTestHelper h)
            throws ReflectiveOperationException {
        withFixture(h, fixture -> {
            var owner = fixture.owner;
            var menu = fixture.open(owner);
            var input = chiselGrid(2);
            var inventory = owner.getInventory();
            for (int slot = 0; slot < inventory.items.size(); slot++) {
                inventory.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
            fill(menu, input);
            require(inventory.getFreeSlot() < 0 && result(menu, CHISEL), "Prepare an eligible preview and full storage");
            var full = inventory.items.stream().map(ItemStack::copy).toList();
            menu.clicked(0, 0, ClickType.QUICK_MOVE, owner);
            require(result(menu, CHISEL) && menu.getCarried().isEmpty() && owner.deliveries.isEmpty(),
                    "No inventory room must not deliver a result, complete a recipe, or erase the preview");
            same(full, inventory::getItem, "Full storage");
            same(input, i -> menu.getSlot(i + 1).getItem(), "Full-storage recipe");
            fixture.noNewDrops();

            inventory.setItem(0, ItemStack.EMPTY);
            inventory.setItem(1, ItemStack.EMPTY);
            menu.clicked(0, 0, ClickType.QUICK_MOVE, owner);
            require(inventory.countItem(RuinTools.get(CHISEL)) == 2 && menu.getCarried().isEmpty()
                    && inventory.countItem(Items.COBBLESTONE) == (inventory.items.size() - 2) * 64
                    && owner.deliveries.equals(List.of(recipeId(CHISEL), recipeId(CHISEL))),
                    "One shift-click must perform two authorized takes with no other inventory changes");
            require(menu.getSlot(0).getItem().isEmpty(), "A depleted matrix must have no result");
            emptyMatrix(menu);
            fixture.noNewDrops();
        });
    }

    @GameTest(template = "empty")
    public static void recipeBookPreservesModifiedBootsAndStacksWhenClickedAgain(GameTestHelper h)
            throws ReflectiveOperationException {
        withFixture(h, fixture -> {
            var owner = fixture.owner;
            var menu = fixture.open(owner);
            var inventory = owner.getInventory();
            var manager = fixture.level.getRecipeManager();
            var boots = manager.byKey(recipeId(BOOTS)).orElseThrow();
            var input = bootsGrid();
            for (int k = 0; k < 9; k++) inventory.setItem(9 + k, input.get(k).copy());
            inventory.getItem(13).setDamageValue(3);
            var altered = inventory.getItem(13).copy();
            menu.handlePlacement(false, boots, owner);
            emptyMatrix(menu);
            require(ItemStack.matches(inventory.getItem(13), altered), "Modified boots remain in the same slot");
            inventory.setItem(18, new ItemStack(Items.LEATHER_BOOTS));
            menu.handlePlacement(false, boots, owner);
            require(result(menu, BOOTS) && ItemStack.matches(inventory.getItem(13), altered),
                    "Only the spare default pair is valid");
            menu.clicked(0, 0, ClickType.PICKUP, owner);
            require(menu.getCarried().is(RuinTools.get(BOOTS)), "Take the pair from a real book placement");
            emptyMatrix(menu);
            menu.setCarried(ItemStack.EMPTY);
            inventory.clearContent();
            var chisel = manager.byKey(recipeId(CHISEL)).orElseThrow();
            var supplies = chiselGrid(2);
            for (int k = 0; k < 9; k++) inventory.setItem(9 + k, supplies.get(k).copy());
            menu.handlePlacement(false, chisel, owner);
            same(chiselGrid(1), n -> menu.getSlot(1 + n).getItem(), "First autofill");
            menu.handlePlacement(false, chisel, owner);
            same(chiselGrid(2), n -> menu.getSlot(1 + n).getItem(), "Second autofill");
            menu.clicked(0, 0, ClickType.QUICK_MOVE, owner);
            emptyMatrix(menu);
            require(inventory.countItem(RuinTools.get(CHISEL)) == 2, "No loss or duplication from book");
            fixture.noNewDrops();
        });
    }

    @GameTest(template = "empty")
    public static void actualCrafterCannotUseTheAdjacentAuthorizedWorkbenchOwner(GameTestHelper h)
            throws ReflectiveOperationException {
        withFixture(h, fixture -> {
            var owner = fixture.owner;
            var menu = fixture.open(owner);
            var input = chiselGrid(1);
            fill(menu, input);
            require(result(menu, CHISEL)
                    && fixture.level.getEntity(owner.getUUID()) == owner
                    && fixture.level.getServer().getPlayerList().getPlayers().contains(owner)
                    && owner.distanceToSqr(Vec3.atCenterOf(h.absolutePos(CRAFTER))) < 9,
                    "The Crafter must have a real nearby eligible maker with a live workbench preview");

            var crafterPos = fixture.place(CRAFTER, Blocks.CRAFTER);
            var receiverPos = crafterPos.north(); // Vanilla Crafter defaults to NORTH_UP.
            fixture.placeAbsolute(receiverPos, Blocks.BARREL);
            var crafter = (CrafterBlockEntity) fixture.level.getBlockEntity(crafterPos);
            var receiver = (Container) fixture.level.getBlockEntity(receiverPos);
            require(crafter != null && receiver != null, "Fixture needs the actual Crafter and receiver block entities");
            for (int slot = 0; slot < input.size(); slot++) crafter.setItem(slot, input.get(slot).copy());

            // Execute the native scheduled-tick body now, while the synchronous player/ledger scope is active.
            fixture.level.getBlockState(crafterPos).tick(fixture.level, crafterPos, fixture.level.getRandom());
            same(input, crafter::getItem, "Crafter must not use the adjacent player's recipe rights");
            same(input, i -> menu.getSlot(i + 1).getItem(), "Nearby workbench during the Crafter attempt");
            require(receiver.isEmpty() && owner.deliveries.isEmpty() && result(menu, CHISEL),
                    "The denied system attempt keeps the barrel, player and personal preview unchanged");
            fixture.noNewDrops();

            crafter.clearContent();
            crafter.setItem(0, new ItemStack(Items.OAK_PLANKS));
            fixture.level.getBlockState(crafterPos).tick(fixture.level, crafterPos, fixture.level.getRandom());
            require(crafter.isEmpty() && receiver.countItem(Items.OAK_BUTTON) == 1,
                    "The same native tick and receiver must process the ordinary recipe");
        });
    }

    private static void withFixture(GameTestHelper h, Consumer<Fixture> test) throws ReflectiveOperationException {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        require(server instanceof GameTestServer && server.isSameThread() && level == server.overworld(),
                "Use only the disposable GameTest overworld on its server thread");
        var phase = DemonWorlds.phase(level);
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        var world = DemonWorlds.identity(level);
        var fixture = new Fixture(h);
        try {
            DemonMusicAdmission.check(level, DemonWorlds.Phase.OPEN, new DemonAtlas(level.getSeed()), true, () -> {
                try (fixture) {
                    fixture.prepare();
                    test.accept(fixture);
                }
            });
        } finally {
            require(DemonWorlds.phase(level) == phase && DemonWorlds.active(level.getChunkSource().randomState()) == atlas
                    && DemonWorlds.identity(level).equals(world), "Restore the exact prior world admission");
            fixture.assertRestored();
        }
        h.succeed();
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper test;
        final ServerLevel level;
        final List<ServerPlayer> online;
        final Map<UUID, ServerPlayer> byId;
        final Map<UUID, ServerStatsCounter> stats;
        final Map<UUID, PlayerAdvancements> advancements;
        final Map<String, SavedData> cache;
        final List<ServerPlayer> priorPlayers;
        final Map<UUID, ServerPlayer> priorIds;
        final Map<UUID, ServerStatsCounter> priorStats;
        final Map<UUID, PlayerAdvancements> priorAdvancements;
        final Map<String, SavedData> priorCache;
        final List<Probe> probes = new ArrayList<>();
        final Set<UUID> allocated = new HashSet<>();
        final List<BlockPos> blocks = new ArrayList<>();
        final AABB bounds;
        final Set<UUID> priorDrops;
        Probe owner, visitor;
        CompoundTag synthetic;
        IslandDiscoveryData ledger;

        Fixture(GameTestHelper test) throws ReflectiveOperationException {
            this.test = test;
            level = test.getLevel();
            var list = level.getServer().getPlayerList();
            online = field(PlayerList.class, list, "players");
            byId = field(PlayerList.class, list, "playersByUUID");
            stats = field(PlayerList.class, list, "stats");
            advancements = field(PlayerList.class, list, "advancements");
            cache = field(DimensionDataStorage.class, level.getDataStorage(), "cache");
            priorPlayers = List.copyOf(online);
            priorIds = new HashMap<>(byId);
            priorStats = new HashMap<>(stats);
            priorAdvancements = new HashMap<>(advancements);
            priorCache = new HashMap<>(cache);
            bounds = new AABB(test.absolutePos(TABLE)).minmax(new AABB(test.absolutePos(CRAFTER))).inflate(3);
            priorDrops = new HashSet<>();
            for (var entity : level.getEntitiesOfClass(ItemEntity.class, bounds)) priorDrops.add(entity.getUUID());
        }

        void prepare() {
            place(TABLE, Blocks.CRAFTING_TABLE);
            owner = connect("RuinLedgerOwner", TABLE.south());
            visitor = connect("RuinLedgerGuest", TABLE.west());
            UUID world = DemonWorlds.identity(level).orElseThrow();

            // Persisted-dev2 format supplied in memory. The guest has only his own first seal.
            var visits = new CompoundTag();
            visits.putByte(oldKey(world, owner.getUUID()), (byte) 3);
            visits.putByte(oldKey(world, visitor.getUUID()), (byte) 1);
            synthetic = new CompoundTag();
            synthetic.putInt("format", 1);
            synthetic.put("visits", visits);
            ledger = IslandDiscoveryData.load(synthetic, level.registryAccess());
            cache.put(IslandDiscoveryData.NAME, ledger);

            for (String design : List.of(CHISEL, BOOTS)) {
                var recipe = level.getRecipeManager().byKey(recipeId(design)).orElseThrow();
                require(!owner.getRecipeBook().contains(recipe) && IslandDiscovery.knowsRuinCraft(owner, design)
                        && !IslandDiscovery.knowsRuinCraft(visitor, design),
                        "The exact legacy two seals, not an injected recipe-book entry, qualify the fixture owner");
            }
            RuinWorkbench.login(new PlayerEvent.PlayerLoggedInEvent(owner));
            RuinWorkbench.login(new PlayerEvent.PlayerLoggedInEvent(visitor));
            for (String design : List.of(CHISEL, BOOTS)) {
                var recipe = level.getRecipeManager().byKey(recipeId(design)).orElseThrow();
                require(owner.getRecipeBook().contains(recipe) && !visitor.getRecipeBook().contains(recipe),
                        "The real login handler must restore both recipes only for the old complete reader");
            }
        }

        private Probe connect(String name, BlockPos relative) {
            UUID id = UUID.randomUUID();
            require(!byId.containsKey(id) && !stats.containsKey(id) && !advancements.containsKey(id)
                    && level.getEntity(id) == null, "Do not replace any pre-existing player");
            allocated.add(id);
            var p = new Probe(level, new GameProfile(id, name));
            probes.add(p);
            p.moveTo(Vec3.atBottomCenterOf(test.absolutePos(relative)));
            p.setOnGround(true);
            require(byId.putIfAbsent(id, p) == null, "Only add this disposable identity to PlayerList");
            online.add(p);
            level.addNewPlayer(p);
            require(!p.isFakePlayer() && !p.isCreative() && !p.isSpectator()
                    && level.getServer().getPlayerList().getPlayer(id) == p
                    && level.getEntity(id) == p, "A live non-fake survival actor in the test world is required");
            return p;
        }

        CraftingMenu open(Probe player) {
            test.useBlock(TABLE, player);
            require(player.containerMenu instanceof CraftingMenu menu && menu.stillValid(player),
                    "The placed vanilla table must open a live personal workbench");
            return (CraftingMenu) player.containerMenu;
        }

        BlockPos place(BlockPos relative, Block block) {
            return placeAbsolute(test.absolutePos(relative), block);
        }

        BlockPos placeAbsolute(BlockPos pos, Block block) {
            require(level.isLoaded(pos) && level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null,
                    "Only use an empty loaded cell in the GameTest fixture");
            blocks.add(pos);
            require(level.setBlockAndUpdate(pos, block.defaultBlockState()), "Place the real test block");
            return pos;
        }

        private List<ItemEntity> newDrops() {
            return level.getEntitiesOfClass(ItemEntity.class, bounds, item -> !priorDrops.contains(item.getUUID()));
        }

        void noNewDrops() {
            require(newDrops().isEmpty(), "Crafting leaked an item into the test area");
        }

        @Override public void close() {
            try {
                require(ledger == null || cache.get(IslandDiscoveryData.NAME) == ledger && !ledger.isDirty()
                        && synthetic.equals(ledger.save(new CompoundTag(), level.registryAccess())),
                        "Crafting may read the synthetic ledger but must not alter it");
            } finally {
                try {
                    for (var player : probes) {
                        if (player.containerMenu instanceof CraftingMenu menu) {
                            menu.setCarried(ItemStack.EMPTY);
                            menu.clearCraftingContent();
                            player.closeContainer();
                        }
                        player.getInventory().clearContent();
                    }
                } finally {
                    restoreFixture();
                }
            }
        }

        private void restoreFixture() {
            try {
                for (var player : probes) {
                    if (level.getEntity(player.getUUID()) == player) {
                        level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
                    }
                }
            } finally {
                for (var player : probes) {
                    online.remove(player);
                    byId.remove(player.getUUID(), player);
                }
                for (UUID id : allocated) {
                    var reader = advancements.remove(id);
                    if (reader != null) reader.stopListening();
                    stats.remove(id);
                }
                if (priorCache.containsKey(IslandDiscoveryData.NAME)) {
                    cache.put(IslandDiscoveryData.NAME, priorCache.get(IslandDiscoveryData.NAME));
                } else {
                    cache.remove(IslandDiscoveryData.NAME);
                }
                for (BlockPos pos : blocks) {
                    if (level.getBlockEntity(pos) instanceof Container container) container.clearContent();
                    level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                }
                for (var drop : newDrops()) drop.discard();
            }
        }

        void assertRestored() {
            require(priorPlayers.equals(online) && priorIds.equals(byId) && priorStats.equals(stats)
                    && priorAdvancements.equals(advancements) && priorCache.equals(cache),
                    "Restore exact prior PlayerList and SavedData cache state");
            for (UUID id : allocated) require(level.getEntity(id) == null, "Remove only the test actor");
            for (BlockPos pos : blocks) require(level.getBlockState(pos).isAir(), "Restore the test cell");
        }
    }

    private static final class Probe extends ServerPlayer {
        final List<ResourceLocation> deliveries = new ArrayList<>();

        Probe(ServerLevel level, GameProfile profile) {
            super(level.getServer(), level, profile, ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
        }

        @Override public BlockPos adjustSpawnLocation(ServerLevel level, BlockPos pos) {
            // The fixture positions the actor before adding it, without searching around world spawn.
            return pos;
        }

        @Override public void triggerRecipeCrafted(RecipeHolder<?> recipe, List<ItemStack> ingredients) {
            if (recipe.id().equals(recipeId(CHISEL)) || recipe.id().equals(recipeId(BOOTS))) {
                require(IslandDiscovery.knowsRuinCraft(this, recipe.id().getPath()),
                        "Every actual result callback must have the current authorized actor");
                deliveries.add(recipe.id());
            }
            super.triggerRecipeCrafted(recipe, ingredients);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Class<?> type, Object instance, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(instance);
    }

    private static String oldKey(UUID world, UUID player) {
        return world + "/" + player + "/1/main/0/0/ruins/" + OLD_RUIN.asLong();
    }

    private static ResourceLocation recipeId(String name) {
        return ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, name);
    }

    private static List<ItemStack> bootsGrid() {
        var fitting = DemonSupplies.get("ochre_fitting");
        return List.of(new ItemStack(fitting), new ItemStack(DemonSupplies.get("travel_knot")), new ItemStack(fitting),
                ItemStack.EMPTY, new ItemStack(Items.LEATHER_BOOTS), ItemStack.EMPTY,
                ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
    }

    private static List<ItemStack> chiselGrid(int count) {
        var fitting = DemonSupplies.get("ochre_fitting");
        var planks = DemonBlocks.get("stonebark_planks");
        return List.of(new ItemStack(fitting, count), new ItemStack(DemonSupplies.get("carved_fragment"), count),
                new ItemStack(fitting, count), ItemStack.EMPTY, new ItemStack(planks, count), ItemStack.EMPTY,
                ItemStack.EMPTY, new ItemStack(planks, count), ItemStack.EMPTY);
    }

    private static void fill(CraftingMenu menu, List<ItemStack> grid) {
        for (int slot = 0; slot < grid.size(); slot++) menu.getSlot(slot + 1).set(grid.get(slot).copy());
    }

    private static boolean result(CraftingMenu menu, String name) {
        return ItemStack.matches(new ItemStack(RuinTools.get(name)), menu.getSlot(0).getItem());
    }

    private static void same(List<ItemStack> expected, IntFunction<ItemStack> actual, String what) {
        for (int slot = 0; slot < expected.size(); slot++) {
            require(ItemStack.matches(expected.get(slot), actual.apply(slot)), what + " changed slot " + slot);
        }
    }

    private static void emptyMatrix(CraftingMenu menu) {
        for (int slot = 1; slot <= 9; slot++) require(menu.getSlot(slot).getItem().isEmpty(), "Input not consumed: " + slot);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private RuinAuthorizedWorkbenchGameTests() {}
}
