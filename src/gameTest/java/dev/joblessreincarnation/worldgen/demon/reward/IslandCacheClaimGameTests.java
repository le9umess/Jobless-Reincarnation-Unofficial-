package dev.joblessreincarnation.worldgen.demon.reward;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.InteractionTestPlayers;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches.Seat;
import dev.joblessreincarnation.worldgen.demon.reward.IslandCaches.Tier;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import dev.joblessreincarnation.worldgen.demon.village.MigurdVillage;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandCacheClaimGameTests {
    private static final long SEED = 945601272413284209L;
    private static final UUID WORLD = UUID.fromString("b4faae98-f927-4f97-a46f-da49f4b7bc47");
    private static final UUID OTHER_WORLD = UUID.fromString("7f44e79b-41cc-45d6-9392-a327fe61e14b");
    private static final List<Tier> SUPPLY_TIERS = List.of(Tier.CAMP, Tier.WORKSHOP, Tier.SPIRAL);
    private static final int SLOTS = 27;
    private static final BlockPos ARRIVAL = new BlockPos(7603, 75, -2955);
    private static final BlockPos HEARTH = new BlockPos(7598, 75, -2955);

    @GameTest(template = "empty")
    public static void nativeArrivalCacheRequiresBothLocalReceiptsAndItsOriginalIdentity(GameTestHelper h) {
        var level = h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var surface = new IslandSurface(new DemonAtlas(SEED), true, WORLD);
        var owner = generateReceiptChunk(h, surface, new ChunkPos(ARRIVAL));
        var hearth = generateReceiptChunk(h, surface, new ChunkPos(HEARTH));
        var seat = new Seat(Tier.CAMP, ARRIVAL, Direction.WEST, ARRIVAL.west(), "arrival", null);
        var saved = owner.getBlockEntityNbtForSaving(ARRIVAL, level.registryAccess());
        h.assertTrue(saved != null, "The actual generated owner carries a cache block entity");
        var box = readBox(h, ARRIVAL, owner.getBlockState(ARRIVAL), saved);
        var pending = box.saveWithoutMetadata(level.registryAccess()).getCompound(IslandCaches.SOURCE);

        var caches = surface.caches(ARRIVAL);
        h.assertTrue(caches != null && !pending.isEmpty(), "The generated receipt survives BE loading");
        var ownerPos = owner.getPos();
        var hearthPos = hearth.getPos();
        h.assertTrue(!ownerPos.equals(hearthPos), "This fixture must have two distinct owning chunks");
        var ownerStamp = owner.getData(ModAttachments.ISLAND_FEATURES);
        var hearthStamp = hearth.getData(ModAttachments.ISLAND_FEATURES);
        var receipts = Map.of(ownerPos, ownerStamp, hearthPos, hearthStamp);
        h.assertTrue(caches.witnessed(seat, pending, receipts::get), "Both real source receipts authorize this origin");
        h.assertFalse(caches.witnessed(seat, pending, Map.of(ownerPos, ownerStamp)::get),
                "An unloaded hearth must not be treated as an authenticated source");
        h.assertFalse(caches.witnessed(seat, pending, Map.of(hearthPos, hearthStamp)::get),
                "A hearth without a cache owner receipt cannot authenticate a box");

        var wrongWorld = hearthStamp.copy();
        wrongWorld.putUUID("world", OTHER_WORLD);
        h.assertFalse(caches.witnessed(seat, pending, Map.of(ownerPos, ownerStamp, hearthPos, wrongWorld)::get),
                "Another world's matching hearth coordinates are not a witness");

        var changedHearth = hearthStamp.copy();
        changedHearth.putLong("camp", HEARTH.east().asLong());
        h.assertFalse(caches.witnessed(seat, pending, Map.of(ownerPos, ownerStamp, hearthPos, changedHearth)::get),
                "A wrong camp position cannot witness the same cache");

        var foreignProof = pending.copy();
        foreignProof.putUUID("world", OTHER_WORLD);
        var wrongPosition = pending.copy();
        wrongPosition.putLong("pos", ARRIVAL.east().asLong());
        h.assertFalse(caches.witnessed(seat, foreignProof, receipts::get), "A foreign BE origin is rejected");
        h.assertFalse(caches.witnessed(seat, wrongPosition, receipts::get), "A BE origin cannot move with the shell");

        var wrongIndex = ownerStamp.copy();
        var boxes = wrongIndex.getCompound("caches");
        boxes.remove(Long.toString(ARRIVAL.asLong()));
        boxes.put(Long.toString(ARRIVAL.east().asLong()), pending.copy());
        h.assertFalse(caches.witnessed(seat, pending, Map.of(ownerPos, wrongIndex, hearthPos, hearthStamp)::get),
                "The same payload at another box key does not authorize the original request");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void actualBlockEntityGeneratesSuppliesOnceAcrossSaveAndDepletion(GameTestHelper h) {
        var level = h.getLevel();
        var registry = level.registryAccess();
        int column = 2;
        for (var tier : SUPPLY_TIERS) {
            var pos = h.absolutePos(new BlockPos(column++, 2, 3));
            var original = installPending(h, pos, tier, slots());
            var before = original.saveWithoutMetadata(registry);
            h.assertTrue(before.contains(IslandCaches.SOURCE) && contents(level, before).stream().allMatch(ItemStack::isEmpty),
                    "Pending generation has recorded origin and no stock: " + tier);

            // This is the transaction step after source and player authorization, not a fake authenticated player.
            h.assertTrue(original.unpack(tier, WORLD), "The real registered pool fills the BE: " + tier);
            var first = original.saveWithFullMetadata(registry);
            var stock = contents(level, first);
            h.assertTrue(stock.stream().anyMatch(stack -> !stack.isEmpty()) && !first.contains(IslandCaches.SOURCE),
                    "Contents and consumption of the pending receipt share one save: " + tier);
            h.assertFalse(original.unpack(tier, WORLD), "A second request on the live BE cannot roll again");
            sameContents(h, stock, contents(level, original.saveWithoutMetadata(registry)), "Second request");

            var restored = reload(h, original);
            sameContents(h, stock, contents(level, restored.saveWithoutMetadata(registry)), "Reload of the awarded box");
            h.assertFalse(restored.isRemoved() || restored.restricted() || restored.unpack(tier, WORLD),
                    "Saved stock is ordinary storage and needs no second receipt: " + tier);
            restored.clearContent();
            var depleted = reload(h, restored);
            h.assertTrue(depleted.isEmpty() && !depleted.saveWithoutMetadata(registry).contains(IslandCaches.SOURCE)
                    && !depleted.unpack(tier, WORLD), "An empty saved box never regenerates its first stock: " + tier);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fullPendingInventorySurvivesRefusalAndReload(GameTestHelper h) {
        var level = h.getLevel();
        var registry = level.registryAccess();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var full = slots();
        for (int slot = 0; slot < SLOTS; slot++) {
            var item = new ItemStack(slot % 2 == 0 ? Items.COBBLESTONE : Items.STICK, 64);
            item.set(DataComponents.CUSTOM_NAME, Component.literal("Fixture slot " + slot));
            full.set(slot, item);
        }
        var before = installPending(h, pos, Tier.WORKSHOP, full);
        var pending = before.saveWithoutMetadata(registry).getCompound(IslandCaches.SOURCE).copy();
        h.assertFalse(pending.isEmpty(), "The full fixture starts with a real persisted pending receipt");
        h.assertFalse(before.unpack(Tier.WORKSHOP, WORLD), "A pending receipt cannot replace pre-existing contents");
        sameContents(h, full, contents(level, before.saveWithoutMetadata(registry)), "Full inventory after refused claim");

        var after = reload(h, before);
        sameContents(h, full, contents(level, after.saveWithoutMetadata(registry)), "All full slots after reload");
        h.assertFalse(after.unpack(Tier.WORKSHOP, WORLD), "Reload cannot turn a full pending box into fresh stock");
        h.assertTrue(after.restricted() && pending.equals(after.saveWithoutMetadata(registry).getCompound(IslandCaches.SOURCE)),
                "Refusal does not consume the origin receipt");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void pendingSupplyBoxRejectsNativeHopperAndExistingItemHandler(GameTestHelper h) {
        var level = h.getLevel();
        var registry = level.registryAccess();
        var pos = h.absolutePos(new BlockPos(3, 3, 3));
        level.setBlock(pos.below(), Blocks.HOPPER.defaultBlockState(), Block.UPDATE_ALL);
        var hopper = (HopperBlockEntity) level.getBlockEntity(pos.below());
        h.assertTrue(hopper != null, "The native hopper exists immediately below the crate");

        var box = placeOrdinary(h, pos, Tier.CAMP);
        box.setItem(0, new ItemStack(Items.STICK, 1));
        var held = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN);
        h.assertTrue(held != null && HopperBlockEntity.suckInItems(level, hopper)
                && box.isEmpty() && hopper.getItem(0).is(Items.STICK), "Ordinary storage is a native-hopper positive control");
        hopper.clearContent();

        var fullTag = box.saveWithFullMetadata(registry);
        var protectedStock = slots();
        protectedStock.set(7, new ItemStack(Items.COPPER_INGOT, 9));
        ContainerHelper.saveAllItems(fullTag, protectedStock, registry);
        fullTag.put(IslandCaches.SOURCE, marker(pos, Tier.CAMP));
        box.loadWithComponents(fullTag, registry);
        h.assertTrue(box.restricted() && !box.sealed(), "This is an unopened crate, separate from the T4 clasp");
        h.assertTrue(level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN) == null
                && box.getSlotsForFace(Direction.DOWN).length == 0, "Capability and sided fallback are restricted");
        h.assertTrue(held.extractItem(7, 1, false).isEmpty(), "An old item-handler reference cannot extract");

        var offered = new ItemStack(Items.PAPER, 2);
        h.assertTrue(ItemStack.matches(held.insertItem(7, offered, false), offered), "A stale handler cannot insert either");
        h.assertFalse(HopperBlockEntity.suckInItems(level, hopper), "A real hopper cannot pull hidden stored items");
        var saved = box.saveWithoutMetadata(registry);
        h.assertTrue(hopper.isEmpty() && saved.contains(IslandCaches.SOURCE), "No transfer or receipt consumption");
        sameContents(h, protectedStock, contents(level, saved), "Hidden inventory after hopper attempt");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void dismantlingAndReplacingASupplyShellCannotRecreateItsReward(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var support = pos.below();
        level.setBlock(support, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        var original = installPending(h, pos, Tier.CAMP, slots());
        var drops = Block.getDrops(original.getBlockState(), level, pos, original);
        var shellBlock = DemonChests.get(Tier.CAMP.block);
        h.assertTrue(drops.size() <= 1 && drops.stream().allMatch(stack -> stack.is(shellBlock.asItem())
                && stack.getCount() == 1 && !stack.has(DataComponents.BLOCK_ENTITY_DATA)
                && !stack.has(DataComponents.CONTAINER)), "An unopened cache may drop only a plain shell");
        h.assertTrue(level.destroyBlock(pos, false) && original.isRemoved(), "The original BE has been dismantled");

        // Test normal empty-shell placement even if a future rule suppresses the old shell drop.
        var shell = drops.isEmpty() ? new ItemStack(shellBlock) : drops.getFirst();
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(pos.south());
            player.setItemInHand(InteractionHand.MAIN_HAND, shell);
            var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0, 0.5, 0), Direction.UP, support, false);
            h.assertTrue(shell.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction(),
                    "Vanilla BlockItem places the plain shell at the old position");
            var placed = level.getBlockEntity(pos);
            h.assertTrue(placed instanceof DemonChestEntity && placed != original, "The replacement is a new storage entity");
            var box = (DemonChestEntity) placed;
            h.assertTrue(!box.restricted() && box.isEmpty()
                    && !box.saveWithoutMetadata(level.registryAccess()).contains(IslandCaches.SOURCE)
                    && !box.unpack(Tier.CAMP, WORLD), "Replacing a normal shell does not restore provenance or rewards");
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstClaimRequiresOpenOverworldAcrossAllSites(GameTestHelper h) {
        for (var phase : DemonWorlds.Phase.values()) {
            h.assertTrue(IslandCaches.admitted(Level.OVERWORLD, phase) == (phase == DemonWorlds.Phase.OPEN),
                    "Only open worlds may award stock: " + phase);
            h.assertTrue(!IslandCaches.admitted(Level.NETHER, phase) && !IslandCaches.admitted(Level.END, phase),
                    "No first claims outside this world's Overworld: " + phase);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void unopenedStockSurvivesMiningAndExplosionsUntilFirstClaim(GameTestHelper h) {
        var level = h.getLevel();
        InteractionTestPlayers.run(h, actors -> {
            var player = actors.at(h.absolutePos(new BlockPos(3, 2, 5)));
            var access = level.registryAccess();
            int column = 2;
            for (var tier : SUPPLY_TIERS) {
                var pos = h.absolutePos(new BlockPos(column++, 2, 3));
                actors.collectDropsAt(pos);
                var box = installPending(h, pos, tier, slots());
                var state = box.getBlockState();
                var block = state.getBlock();
                var before = box.saveWithoutMetadata(access);
                var tag = box.getUpdateTag(access);
                h.assertTrue(tag.size() == 1 && tag.getBoolean("breakGuard") && tag.equals(box.getUpdatePacket().getTag()),
                        "Only the mining guard is synchronized; no stock, position or world identity");
                h.assertTrue(state.getDestroyProgress(player, level, pos) == 0 && !block.canEntityDestroy(state, level, pos, player)
                        && !block.onDestroyedByPlayer(state, level, pos, player, true, state.getFluidState())
                        && Block.getDrops(state, level, pos, box).isEmpty(), "Do not lose the first claim to mining: " + tier);
                var blast = new Explosion(level, null, pos.getX(), pos.getY(), pos.getZ(), 4F, false, Explosion.BlockInteraction.DESTROY);
                state.onExplosionHit(level, pos, blast, (stack, at) -> { throw new AssertionError("Receipt dropped"); });
                block.onBlockExploded(state, level, pos, blast);
                h.assertTrue(level.getBlockEntity(pos) == box && before.equals(box.saveWithoutMetadata(access)),
                        "Blast leaves the unopened box and its claim intact: " + tier);
                h.assertFalse(box.unpack(tier, OTHER_WORLD) || box.unpack(tier == Tier.CAMP ? Tier.SPIRAL : Tier.CAMP, WORLD),
                        "An incorrect tier or world cannot consume a receipt");
                h.assertTrue(box.unpack(tier, WORLD) && !box.guardBreak()
                        && !box.getUpdatePacket().getTag().getBoolean("breakGuard")
                        && state.getDestroyProgress(player, level, pos) > 0 && !box.isEmpty(),
                        "Stock commits once and lifts the mining guard: " + tier);
                var shell = Block.getDrops(state, level, pos, box);
                h.assertTrue(shell.size() == 1 && shell.getFirst().is(block.asItem())
                        && !shell.getFirst().has(DataComponents.BLOCK_ENTITY_DATA) && !shell.getFirst().has(DataComponents.CONTAINER)
                        && block.onDestroyedByPlayer(state, level, pos, player, true, state.getFluidState())
                        && level.getBlockEntity(pos) == null, "Opened chest can be dismantled as a plain shell: " + tier);
            }
        });
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void removingTheVisibleClaspDoesNotCountAsDenVictory(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var box = installPending(h, pos, Tier.DEN, slots());
        var original = box.saveWithoutMetadata(level.registryAccess()).getCompound(IslandCaches.SOURCE);
        level.setBlock(pos, box.getBlockState().setValue(DemonChestBlock.LOCKED, false), Block.UPDATE_ALL);
        h.assertTrue(level.getBlockEntity(pos) == box && !box.sealed() && box.guardBreak() && !box.unpack(Tier.DEN, WORLD)
                && !box.unpack(Tier.SPIRAL, WORLD) && original.equals(box.saveWithoutMetadata(level.registryAccess())
                        .getCompound(IslandCaches.SOURCE)), "A changed skin cannot grant a victory, ordinary roll or an empty box");
        h.succeed();
    }

    private static ProtoChunk generateReceiptChunk(GameTestHelper h, IslandSurface surface, ChunkPos pos) {
        var level = h.getLevel();
        var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, level.registryAccess().registryOrThrow(Registries.BIOME), null);
        var fill = surface.fill(chunk);
        h.assertTrue(fill != null && fill.join() == chunk, "The actual island NOISE pass owns this receipt chunk");
        chunk.setPersistedStatus(ChunkStatus.CARVERS);
        var world = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "registryAccess" -> level.registryAccess();
                    case "getSeed" -> SEED;
                    default -> throw new AssertionError("Unexpected world access while collecting one receipt: " + method.getName());
                });
        h.assertTrue(surface.decorate(world, chunk) && chunk.hasData(ModAttachments.ISLAND_FEATURES),
                "The actual FEATURES pass records the selected receipt chunk");
        return chunk;
    }

    private static CompoundTag marker(BlockPos pos, Tier tier) {
        String source = switch (tier) {
            case CAMP -> "arrival";
            case WORKSHOP -> "maintenance";
            case SPIRAL -> "stone_casket";
            case DEN -> "claim_site";
        };
        return new Seat(tier, pos, Direction.NORTH, pos.north(), source, null).marker(WORLD);
    }

    private static DemonChestEntity placeOrdinary(GameTestHelper h, BlockPos pos, Tier tier) {
        var level = h.getLevel();
        level.setBlock(pos, DemonChests.get(tier.block).defaultBlockState(), Block.UPDATE_ALL);
        var entity = level.getBlockEntity(pos);
        h.assertTrue(entity instanceof DemonChestEntity && entity.getLevel() == level,
                "A real registered BE is installed in the GameTest server level");
        return (DemonChestEntity) entity;
    }

    private static DemonChestEntity installPending(GameTestHelper h, BlockPos pos, Tier tier, NonNullList<ItemStack> items) {
        var box = placeOrdinary(h, pos, tier);
        var registry = h.getLevel().registryAccess();
        var tag = box.saveWithFullMetadata(registry);
        tag.put(IslandCaches.SOURCE, marker(pos, tier));
        ContainerHelper.saveAllItems(tag, items, registry);
        box.loadWithComponents(tag, registry);
        return box;
    }

    private static DemonChestEntity readBox(GameTestHelper h, BlockPos pos, BlockState state, CompoundTag tag) {
        var loaded = BlockEntity.loadStatic(pos, state, tag.copy(), h.getLevel().registryAccess());
        h.assertTrue(loaded instanceof DemonChestEntity, "Registered native NBT loader restores the cache BE");
        return (DemonChestEntity) loaded;
    }

    private static DemonChestEntity reload(GameTestHelper h, DemonChestEntity before) {
        var level = h.getLevel();
        var pos = before.getBlockPos();
        var after = readBox(h, pos, before.getBlockState(), before.saveWithFullMetadata(level.registryAccess()));
        level.removeBlockEntity(pos);
        level.setBlockEntity(after);
        h.assertTrue(level.getBlockEntity(pos) == after && before.isRemoved() && !after.isRemoved(),
                "Replace the old BE with its actual saved form");
        return after;
    }

    private static NonNullList<ItemStack> slots() {
        return NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    }

    private static NonNullList<ItemStack> contents(ServerLevel level, CompoundTag tag) {
        var items = slots();
        ContainerHelper.loadAllItems(tag, items, level.registryAccess());
        return items;
    }

    private static void sameContents(GameTestHelper h, List<ItemStack> expected, List<ItemStack> actual, String message) {
        for (int slot = 0; slot < SLOTS; slot++) {
            h.assertTrue(ItemStack.matches(expected.get(slot), actual.get(slot)), message + ", slot " + slot);
        }
    }

    private IslandCacheClaimGameTests() {}
}
