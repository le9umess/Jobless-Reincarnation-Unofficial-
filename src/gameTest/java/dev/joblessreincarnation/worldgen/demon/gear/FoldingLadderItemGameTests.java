package dev.joblessreincarnation.worldgen.demon.gear;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.encounter.StoneTreantParty;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FoldingLadderItemGameTests {
    private static final String BATCH = "foldingLadder02";
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final Direction SIDE = Direction.SOUTH;

    private static final class Cliff {
        final GameTestHelper h;
        final ServerLevel level;
        final FakePlayer user;
        final BlockPos wall, top;
        final BlockState ladder;

        Cliff(GameTestHelper h) {
            this.h = h;
            level = h.getLevel();
            // absolutePos starts at the structure block. The template spans relative Y=1..6.
            wall = h.absolutePos(new BlockPos(6, 6, 6));
            top = wall.relative(SIDE);
            ladder = DemonBlocks.get("ochre_iron_ladder").defaultBlockState().setValue(LadderBlock.FACING, SIDE);
            h.assertTrue(ladder.getBlock() instanceof FoldingLadderItem.Section && ladder.is(BlockTags.CLIMBABLE),
                    "Production climbable ladder registration");
            prepareWall(wall);
            user = player();
        }

        void prepareWall(BlockPos support) {
            for (int i = 0; i < 6; i++) {
                var back = support.below(i);
                var cell = back.relative(SIDE);
                var front = cell.relative(SIDE);
                h.assertTrue(h.getBounds().contains(back.getCenter()) && h.getBounds().contains(front.getCenter()),
                        "Ladder fixture outside the template: " + back + " .. " + front);
                set(back, Blocks.STONE.defaultBlockState());
                set(cell, Blocks.AIR.defaultBlockState());
                set(front, Blocks.AIR.defaultBlockState());
                h.assertTrue(level.getBlockState(back).is(Blocks.STONE) && level.getBlockState(cell).isAir()
                        && level.getBlockState(front).isAir(), "Unprepared ladder fixture at " + cell);
            }
        }

        FakePlayer player() {
            var p = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Climber"));
            p.setPos(wall.relative(SIDE, 3).below().getBottomCenter());
            p.getAbilities().mayBuild = true;
            p.setItemInHand(HAND, WastelandGear.get("folding_ladder").getDefaultInstance());
            return p;
        }

        void set(BlockPos pos, BlockState state) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }

        boolean click(FakePlayer p, BlockPos pos, boolean sneaking) {
            p.setShiftKeyDown(sneaking);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(SIDE, .5), SIDE, pos, false);
            return p.gameMode.useItemOn(p, level, p.getItemInHand(HAND), HAND, hit).consumesAction();
        }

        void charge(int expected) {
            h.assertValueEqual(FoldingLadderItem.remaining(user.getItemInHand(HAND)), expected, "Remaining physical rungs");
        }

        void column(int count) { column(top, count); }

        void column(BlockPos start, int count) {
            for (int i = 0; i < 6; i++) {
                var pos = start.below(i);
                BlockState state = level.getBlockState(pos);
                h.assertTrue(i < count ? state == ladder : state.isAir(),
                        "Expected " + count + " rungs from " + start + ", offset " + i + " at " + pos + " was " + state);
            }
        }

        int drops() {
            return level.getEntitiesOfClass(ItemEntity.class, new AABB(top).expandTowards(1, -5, 0).inflate(.5)).stream()
                    .map(ItemEntity::getItem).filter(s -> s.is(ladder.getBlock().asItem())).mapToInt(ItemStack::getCount).sum();
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void paidColumnFoldsOnceAfterSaveAndHandoff(GameTestHelper h) {
        Cliff c = new Cliff(h);
        var kit = c.user.getItemInHand(HAND);
        CustomData.update(DataComponents.CUSTOM_DATA, kit, tag -> tag.putString("unrelated", "intact"));
        h.assertValueEqual(kit.getMaxStackSize(), 1, "Packs cannot stack");
        c.charge(6);
        h.assertTrue(c.click(c.user, c.wall, false), "Wall use deploys");
        c.charge(0);
        c.column(6);
        c.set(c.wall.east(), Blocks.STONE.defaultBlockState());
        h.assertFalse(c.click(c.user, c.wall.east(), false), "A spent pack has no seventh section");
        var other = c.player();
        h.assertFalse(c.click(other, c.top, true), "Another pack has no claim");
        // Exercise the real NeoForge attachment serializer without loading or replacing a world chunk.
        LevelChunk column = c.level.getChunkAt(c.top);
        var nbt = column.writeAttachmentsToNBT(c.level.registryAccess());
        h.assertTrue(nbt != null, "Deployment receipts must be persistent");
        var copy = new LevelChunk(c.level, column.getPos());
        copy.readAttachmentsFromNBT(c.level.registryAccess(), nbt.copy());
        var marks = copy.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS);
        h.assertTrue(marks != null && marks.equals(column.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS)),
                "Chunk receipt survived encoding");
        column.setData(ModAttachments.LADDER_SECTIONS, marks.copy());
        var serialized = kit.save(c.level.registryAccess());
        c.user.setItemInHand(HAND, ItemStack.EMPTY);
        other.setItemInHand(HAND, ItemStack.parse(c.level.registryAccess(), serialized).orElseThrow());
        h.assertTrue(c.click(other, c.top.below(1), true), "The actual pack can be passed on");
        h.assertValueEqual(FoldingLadderItem.remaining(other.getItemInHand(HAND)), 6, "No charge lost in persistence");
        c.column(0);
        h.assertTrue(other.getItemInHand(HAND).get(DataComponents.CUSTOM_DATA).copyTag()
                .getString("unrelated").equals("intact"), "Preserve unrelated item data");
        h.assertValueEqual(c.drops(), 0, "Folding does not also generate loot");
        h.assertFalse(c.click(other, c.top, true), "No second fold");
        c.set(c.top, c.ladder);
        c.user.setItemInHand(HAND, ItemStack.parse(c.level.registryAccess(), serialized).orElseThrow());
        h.assertFalse(c.click(c.user, c.top, true), "Stale receipt cannot reclaim a replacement");
        c.charge(0);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void partialDeploymentsCannotCrossPayOrTakeOldRungs(GameTestHelper h) {
        Cliff c = new Cliff(h);
        c.user.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
        h.assertTrue(c.user.isCreative() && c.user.getAbilities().instabuild, "Real creative abilities");
        c.set(c.top.below(2), c.ladder);
        h.assertTrue(c.click(c.user, c.wall, false), "Only the first two free cells deploy");
        c.charge(4);
        c.column(3);
        h.assertFalse(c.click(c.user, c.top.below(2), true), "An old ladder has no folding receipt");
        c.prepareWall(c.wall.east());
        c.column(c.top.east(), 0);
        h.assertTrue(c.click(c.user, c.wall.east(), false), "Remainder can be used independently");
        c.charge(0);
        h.assertTrue(c.level.getBlockState(c.top.east().below(3)) == c.ladder
                && c.level.getBlockState(c.top.east().below(4)).isAir(), "Second wall charged exactly four");
        c.column(3);
        c.column(c.top.east(), 4);
        h.assertTrue(c.click(c.user, c.top, true), "Fold the first batch only");
        c.charge(2);
        h.assertTrue(c.level.getBlockState(c.top.below(2)) == c.ladder, "Protected old fixture");
        c.column(c.top.east(), 4);
        h.assertTrue(c.click(c.user, c.top.east(), true), "Fold the second batch");
        c.charge(6);
        c.column(c.top.east(), 0);
        for (int i = 0; i < 6; i++) {
            var state = c.level.getBlockState(c.top.below(i));
            h.assertTrue(i == 2 ? state == c.ladder : state.isAir(), "Only the old rung remains at offset 2");
        }
        h.assertFalse(c.click(c.user, c.top.below(2), true), "The old rung still has no claim");
        c.charge(6);
        h.assertValueEqual(c.drops(), 0, "No spare ladder drops in creative");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void ordinaryBreakAndReplacementNeverRefundTheSameRung(GameTestHelper h) {
        Cliff c = new Cliff(h);
        h.assertTrue(c.click(c.user, c.wall, false), "Deploy before mining");
        BlockPos missing = c.top.below(2);
        h.assertTrue(c.level.destroyBlock(missing, true, c.user), "Ordinary break");
        h.assertValueEqual(c.drops(), 1, "Ordinary survival loot remains intact");
        // Persist the ordinary break before putting an identical, unowned ladder back in the cell.
        var column = c.level.getChunkAt(missing);
        var encoded = column.writeAttachmentsToNBT(c.level.registryAccess());
        h.assertTrue(encoded != null, "The other five section receipts must still exist");
        var copy = new LevelChunk(c.level, column.getPos());
        copy.readAttachmentsFromNBT(c.level.registryAccess(), encoded.copy());
        var marks = copy.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS);
        h.assertTrue(marks != null && !marks.contains(c.level.dimension().location() + "/" + missing.asLong()),
                "Ordinary break must retire its exact receipt before save");
        column.setData(ModAttachments.LADDER_SECTIONS, marks.copy());
        var saved = c.user.getItemInHand(HAND).save(c.level.registryAccess());
        c.user.setItemInHand(HAND, ItemStack.parse(c.level.registryAccess(), saved).orElseThrow());
        c.charge(0);
        c.set(missing, c.ladder);
        h.assertFalse(c.click(c.user, missing, true), "Replacement cannot start a fold after receipt reload");
        c.charge(0);
        c.column(6);
        h.assertTrue(c.click(c.user, c.top, true), "Five remaining rungs are still recoverable");
        c.charge(5);
        h.assertTrue(c.level.getBlockState(missing) == c.ladder, "Hand-placed replacement retained");
        h.assertFalse(c.click(c.user, missing, true), "No stray credit");
        h.assertValueEqual(c.drops(), 1, "Only the broken rung paid ordinary loot");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void unsafeCellsStopWithoutClearingOrBridging(GameTestHelper h) {
        Cliff c = new Cliff(h);
        c.set(c.top.below(), Blocks.STONE.defaultBlockState()); // Fire needs a floor even before the first tick.
        for (Block block : new Block[] {Blocks.WATER, Blocks.LAVA, Blocks.FIRE, Blocks.STONE}) {
            c.set(c.top, block.defaultBlockState());
            h.assertFalse(c.click(c.user, c.wall, false), "Blocked or hazardous first cell");
            h.assertTrue(c.level.getBlockState(c.top).is(block), "No replacement of " + block);
            c.charge(6);
        }
        c.set(c.top, Blocks.AIR.defaultBlockState());
        c.set(c.top.below(), Blocks.AIR.defaultBlockState());
        c.set(c.wall.below(2), Blocks.MAGMA_BLOCK.defaultBlockState());
        h.assertTrue(c.click(c.user, c.wall, false), "Stop at damaging support");
        c.column(2);
        c.charge(4);
        h.assertTrue(c.click(c.user, c.top, true), "Fold dry sections");
        c.set(c.wall.below(2), Blocks.AIR.defaultBlockState());
        h.assertTrue(c.click(c.user, c.wall, false), "Stop at missing support");
        c.column(2);
        c.set(c.top.below(), c.ladder.setValue(LadderBlock.WATERLOGGED, true));
        h.assertTrue(c.click(c.user, c.top, true), "Only dry section returns");
        c.charge(5);
        h.assertFalse(c.click(c.user, c.top.below(), true), "Do not remove a wet ladder");
        h.assertFalse(c.level.getFluidState(c.top.below()).isEmpty(), "Keep water");
        c.set(c.top.below(), c.ladder);
        h.assertTrue(c.click(c.user, c.top.below(), true), "Drain without losing ownership");
        c.charge(6);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void blockedOrUnauthorizedActionsLeaveBothSidesAlone(GameTestHelper h) {
        Cliff c = new Cliff(h);
        c.user.getAbilities().mayBuild = false;
        h.assertFalse(c.click(c.user, c.wall, false), "No adventure bypass");
        c.user.getAbilities().mayBuild = true;
        var stand = new ArmorStand(c.level, c.top.getX() + .5, c.top.getY() - 1, c.top.getZ() + .5);
        h.assertTrue(c.level.addFreshEntity(stand), "Real occupied cell");
        try {
            h.assertTrue(stand.getBoundingBox().intersects(new AABB(c.top)), "Stand overlaps the first ladder cell");
            h.assertTrue(c.click(c.user, c.wall, false), "The centred 0.5-wide stand clears a 3/16 rung");
            c.charge(0);
            h.assertTrue(c.click(c.user, c.top, true), "Fold beside stand");
            stand.setPos(c.top.getX() + .5, c.top.getY() - 1, c.top.getZ() + .25);
            h.assertFalse(c.click(c.user, c.wall, false), "No placement through an occupant in the actual shape");
            c.charge(6);
            c.column(0);
        } finally {
            stand.discard();
        }
        ItemStack bad = c.user.getItemInHand(HAND);
        CustomData.update(DataComponents.CUSTOM_DATA, bad,
                tag -> tag.putInt(JoblessReincarnation.MOD_ID + ":ladder_sections", -1));
        h.assertFalse(c.click(c.user, c.wall, false), "Unknown stock is not a full kit");
        c.column(0);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void placementAndBreakVetoKeepRealStockAndReceipts(GameTestHelper h) {
        Cliff c = new Cliff(h);
        int[] seen = {0, 0};
        Consumer<BlockEvent.EntityMultiPlaceEvent> deny = e -> {
            if (e.getEntity() != c.user) return;
            seen[0] = e.getReplacedBlockSnapshots().size();
            e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, deny);
        try {
            h.assertFalse(c.click(c.user, c.wall, false), "Multi-place veto");
        } finally {
            NeoForge.EVENT_BUS.unregister(deny);
        }
        h.assertValueEqual(seen[0], 6, "One placement event covering all six");
        c.charge(6);
        c.column(0);
        h.assertFalse(c.level.captureBlockSnapshots || c.level.restoringBlockSnapshots
                || !c.level.capturedBlockSnapshots.isEmpty(), "No leaked capture");
        h.assertTrue(c.click(c.user, c.wall, false), "Unblocked retry");
        Consumer<BlockEvent.BreakEvent> protect = e -> {
            if (e.getPlayer() == c.user && e.getPos().equals(c.top.below())) {
                seen[1]++;
                e.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
        try {
            h.assertTrue(c.click(c.user, c.top, true), "Only permitted breaks");
            c.charge(5);
            h.assertTrue(c.level.getBlockState(c.top.below()) == c.ladder, "Vetoed section still present");
            h.assertFalse(c.click(c.user, c.top.below(), true), "No bonus for retrying a vetoed rung");
        } finally {
            NeoForge.EVENT_BUS.unregister(protect);
        }
        h.assertValueEqual(seen[1], 2, "Both attempts consulted break protection");
        h.assertTrue(c.click(c.user, c.top.below(), true), "Released protection can be retried");
        c.charge(6);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void singlePlaceVetoAndConcurrentBreakCannotDuplicate(GameTestHelper h) {
        Cliff c = new Cliff(h);
        c.set(c.wall.below(), Blocks.AIR.defaultBlockState());
        int[] vetoes = {0};
        Consumer<BlockEvent.EntityPlaceEvent> deny = e -> {
            if (e.getEntity() == c.user && !(e instanceof BlockEvent.EntityMultiPlaceEvent)) {
                vetoes[0]++;
                e.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, deny);
        try {
            h.assertFalse(c.click(c.user, c.wall, false), "Single-place veto");
        } finally {
            NeoForge.EVENT_BUS.unregister(deny);
        }
        h.assertValueEqual(vetoes[0], 1, "Single placement reached protection");
        c.charge(6);
        c.column(0);
        c.set(c.wall.below(), Blocks.STONE.defaultBlockState());
        Consumer<BlockEvent.EntityMultiPlaceEvent> removeOne = e -> {
            if (e.getEntity() == c.user) {
                c.level.destroyBlock(c.top.below(2), true);
                e.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, removeOne);
        try {
            h.assertFalse(c.click(c.user, c.wall, false), "Veto after one rung was already mined");
        } finally {
            NeoForge.EVENT_BUS.unregister(removeOne);
        }
        c.column(0);
        c.charge(5);
        h.assertValueEqual(c.drops(), 1, "One drop plus five rolled-back rungs, never seven");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void supportLossAndPistonMovementOnlyLoseTheirOwnSlots(GameTestHelper h) {
        var c = new Cliff(h);
        h.assertTrue(c.click(c.user, c.wall, false), "Deploy first");
        var dislodged = c.top.below(3);
        c.level.setBlock(c.wall.below(3), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        h.assertTrue(c.level.getBlockState(dislodged).isAir() && c.drops() == 1, "Support loss pays ordinary loot");
        c.set(c.wall.below(3), Blocks.STONE.defaultBlockState());
        c.set(dislodged, c.ladder);
        // The moving-block flag and actual replacement must invalidate the source receipt.
        var shifted = c.top.below();
        h.assertTrue(c.level.removeBlock(shifted, true), "Piston source vacated");
        c.set(c.wall.east().below(), Blocks.STONE.defaultBlockState());
        c.set(shifted.east(), c.ladder);
        c.set(shifted, c.ladder);
        h.assertFalse(c.click(c.user, shifted.east(), true), "Receipt did not travel with the block");
        h.assertTrue(c.click(c.user, c.top, true), "Recover the four survivors");
        c.charge(4);
        h.assertTrue(c.level.getBlockState(dislodged) == c.ladder && c.level.getBlockState(shifted) == c.ladder,
                "Two replacements remain untouched");
        h.assertValueEqual(c.drops(), 1, "Never paid the missing rungs again");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aBreakListenerCannotSwapOrReenterTheClaim(GameTestHelper h) {
        var c = new Cliff(h);
        h.assertTrue(c.click(c.user, c.wall, false), "Deploy first");
        int[] calls = {0};
        Consumer<BlockEvent.BreakEvent> listener = e -> {
            if (e.getPlayer() != c.user || !e.getPos().equals(c.top)) return;
            calls[0]++;
            h.assertFalse(c.click(c.user, c.top.below(), true), "No nested fold while checking a break");
            c.set(c.top, Blocks.AIR.defaultBlockState());
            c.set(c.top, c.ladder);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, listener);
        try {
            h.assertFalse(c.click(c.user, c.top, true), "A same-state replacement no longer belongs to this kit");
        } finally { NeoForge.EVENT_BUS.unregister(listener); }
        h.assertValueEqual(calls[0], 1, "The protection callback actually ran");
        c.column(6);
        c.charge(0);
        h.assertTrue(c.click(c.user, c.top.below(), true), "Unchanged marks are still valid");
        c.charge(5);
        c.column(1);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aPlacementVetoDoesNotOverwriteALaterPlayerBlock(GameTestHelper h) {
        var c = new Cliff(h);
        var changed = c.top.below(3);
        Consumer<BlockEvent.EntityMultiPlaceEvent> listener = e -> {
            if (e.getEntity() != c.user) return;
            c.set(changed, Blocks.GOLD_BLOCK.defaultBlockState());
            e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, listener);
        try {
            h.assertFalse(c.click(c.user, c.wall, false), "Placement was canceled");
        } finally { NeoForge.EVENT_BUS.unregister(listener); }
        c.charge(5);
        h.assertTrue(c.level.getBlockState(changed).is(Blocks.GOLD_BLOCK), "Keep intervening player edit");
        for (int i = 0; i < 6; i++) if (i != 3)
            h.assertTrue(c.level.getBlockState(c.top.below(i)).isAir(), "Only rollback this placement");
        h.assertTrue(c.click(c.user, c.wall, false), "Retry to the new obstacle");
        c.charge(2);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void staleRemainderNeverPaysForANewerDeployment(GameTestHelper h) {
        var c = new Cliff(h);
        h.assertTrue(c.click(c.user, c.wall, false), "Initial batch");
        var stale = c.user.getItemInHand(HAND).copy();
        h.assertTrue(c.click(c.user, c.top, true), "First fold");
        h.assertTrue(c.click(c.user, c.wall, false), "New batch at identical coordinates");
        var later = c.player();
        later.setItemInHand(HAND, stale);
        h.assertFalse(c.click(later, c.top, true), "Earlier inventory snapshot cannot collect a later column");
        c.column(6);
        h.assertTrue(c.click(c.user, c.top, true), "New receipt remains valid");
        c.charge(6);
        h.assertValueEqual(c.drops(), 0, "No ordinary drops during folding");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void missingWorldReceiptAndForeignDimensionCannotAuthorizeAFold(GameTestHelper h) {
        var c = new Cliff(h);
        h.assertTrue(c.click(c.user, c.wall, false), "Deploy");
        var chunk = c.level.getChunkAt(c.top);
        var marks = chunk.removeData(ModAttachments.LADDER_SECTIONS);
        h.assertTrue(marks != null, "Chunk owns claims");
        try {
            h.assertFalse(c.click(c.user, c.top, true), "No reconstruction from the stack alone");
            var foreign = new CompoundTag();
            for (String key : marks.getAllKeys()) {
                foreign.put("test:elsewhere/" + key.substring(key.indexOf('/') + 1), marks.get(key).copy());
            }
            chunk.setData(ModAttachments.LADDER_SECTIONS, foreign);
            h.assertFalse(c.click(c.user, c.top, true), "Even the same column in another dimension is not this one");
            c.column(6);
            c.charge(0);
        } finally { chunk.setData(ModAttachments.LADDER_SECTIONS, marks); }
        h.assertTrue(c.click(c.user, c.top, true), "Restored correct attachment");
        c.charge(6);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void anUnloadedColumnNeverBecomesAnInteractionTarget(GameTestHelper h) {
        var c = new Cliff(h);
        var remote = c.wall.offset(16384, 0, 16384);
        var source = c.level.getChunkSource();
        int x = remote.getX() >> 4, z = remote.getZ() >> 4;
        h.assertTrue(source.getChunkNow(x, z) == null, "Cold test column");
        var hit = new BlockHitResult(remote.getCenter().relative(SIDE, .5), SIDE, remote, false);
        // Enter the hook directly. ServerPlayerGameMode itself reads the clicked block first.
        for (boolean folding : new boolean[]{false, true}) {
            c.user.setShiftKeyDown(folding);
            h.assertFalse(c.user.getItemInHand(HAND).getItem().onItemUseFirst(
                    c.user.getItemInHand(HAND), new UseOnContext(c.user, HAND, hit)).consumesAction(),
                    "Cold request denied");
        }
        h.assertTrue(source.getChunkNow(x, z) == null, "No cold load on either action");
        c.charge(6);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void malformedCountsAndSlotsCannotRestoreCapacity(GameTestHelper h) {
        var bad = new CompoundTag();
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        for (int i : new int[] {-1, 0, 64, Integer.MAX_VALUE}) {
            bad.putInt(first, i);
            h.assertTrue(FoldingLadderItem.Stock.available(bad) < 0, "Invalid slot mask");
        }
        bad.putInt(first, 63);
        bad.putInt(second, 1);
        h.assertTrue(FoldingLadderItem.Stock.available(bad) < 0, "Cannot owe more than six");
        bad.putString(second, "1");
        h.assertTrue(FoldingLadderItem.Stock.available(bad) < 0, "Reject wrong tag type");
        bad.remove(first);
        bad.remove(second);
        bad.putInt("corrupt", 1);
        h.assertTrue(FoldingLadderItem.Stock.available(bad) < 0, "Unknown batch");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void waterPlacedDuringAnEventSurvivesCancellation(GameTestHelper h) {
        var c = new Cliff(h);
        Consumer<BlockEvent.EntityMultiPlaceEvent> wet = e -> {
            if (e.getEntity() != c.user) return;
            c.set(c.top, c.ladder.setValue(LadderBlock.WATERLOGGED, true));
            e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, wet);
        try {
            h.assertFalse(c.click(c.user, c.wall, false), "Waterlogged placement veto");
        } finally { NeoForge.EVENT_BUS.unregister(wet); }
        c.charge(6);
        h.assertTrue(c.level.getBlockState(c.top).is(Blocks.WATER) && c.level.getFluidState(c.top).isSource(),
                "Water must stay even after retracting all of our rungs");
        h.assertValueEqual(c.drops(), 0, "No wet ladder payout");
        h.succeed();
    }


    private static BlockHitResult aim(ServerPlayer player, BlockPos block, Direction side) {
        var eye = player.getEyePosition();
        var delta = block.getCenter().relative(side, .5).subtract(eye);
        player.setYRot((float)Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        player.setXRot((float)-Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
        var end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        return player.serverLevel().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player));
    }

    private static boolean use(ServerPlayer player, BlockHitResult hit) {
        return player.gameMode.useItemOn(player, player.serverLevel(), player.getMainHandItem(), HAND, hit).consumesAction();
    }

    private static final class Wall implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel w;
        final BlockPos base;
        final Direction side;
        final Vec3 flush;
        final List<BlockPos> owned = new ArrayList<>();

        Wall(GameTestHelper h, Direction side) {
            this.h = h;
            w = h.getLevel();
            this.side = side;
            var chunk = new ChunkPos(h.absolutePos(new BlockPos(4, 2, 4)));
            base = new BlockPos(chunk.getMinBlockX()+7, w.getMaxBuildHeight()-16, chunk.getMinBlockZ()+7);
            flush = base.getBottomCenter().relative(side, .5 + .6F / 2 + .000001);
        }

        void install(int height) {
            h.assertTrue(NpcLoadedChunks.ready(w, new AABB(base).inflate(3)), "Need an isolated, loaded column");
            add(base.relative(side).below(), Blocks.STONE);
            for (int y = 0; y < height; y++) {
                add(base.above(y), Blocks.STONE);
                add(base.relative(side).above(y), Blocks.AIR);
            }
        }

        void add(BlockPos p, Block block) {
            h.assertTrue(w.getBlockState(p).isAir() && w.getBlockEntity(p) == null, "Existing block in test area");
            owned.add(p);
            if (block != Blocks.AIR) w.setBlock(p, block.defaultBlockState(), 2);
        }

        void column(int size, boolean present) {
            for (int i=0; i<size; i++) {
                var actual = w.getBlockState(base.relative(side).above(i));
                h.assertTrue(present ? actual.is(DemonBlocks.get("ochre_iron_ladder"))
                        && actual.getValue(LadderBlock.FACING) == side : actual.isAir(), "Rung " + i + " " + side);
            }
        }

        @Override public void close() {
            for (var p : owned.reversed()) w.setBlock(p, Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        }
    }

    private static void climb(GameTestHelper h, Direction side, int height) throws Exception {
        try (var wall = new Wall(h, side); var party = new StoneTreantParty(h)) {
            wall.install(height);
            var p = party.add(wall.flush);
            var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
            p.setItemInHand(HAND, pack);
            var top = wall.base.above(height-1);
            var hit = aim(p, top, side);
            double distance = hit.getLocation().distanceTo(p.getEyePosition());
            h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(top)
                    && hit.getDirection() == side && distance <= p.blockInteractionRange()
                    && p.canInteractWithBlock(top, 0) && Math.abs(p.blockInteractionRange()-4.5) < 1e-5,
                    "Not a real survival ray to " + side + " at rung " + height + " distance=" + distance);
            float yaw = p.getYRot(), pitch = p.getXRot();
            var origin = p.position();
            h.assertTrue(use(p, hit), "Flush deployment failed " + side + " at " + height);
            wall.column(height, true);
            var away = p.position().subtract(origin);
            var outward = Vec3.atLowerCornerOf(side.getNormal());
            h.assertTrue(away.dot(outward) >= .1874 && away.length() <= .19 && away.y == 0
                    && p.getYRot() == yaw && p.getXRot() == pitch && wall.w.noCollision(p)
                    && FoldingLadderItem.remaining(pack) == 6-height, "Move only far enough to clear the rung");
            // The normal forward travel path supplies vertical speed from horizontal ladder collision.
            // Never set Y, jump or inject a climb velocity. Do not tick the test world.
            int ticks = 0;
            while (ticks < 80 && p.getY() < origin.y + height - .02) {
                p.baseTick();
                p.travel(new Vec3(0, 0, 1));
                ++ticks;
            }
            JoblessReincarnation.LOGGER.info("Ladder {} {} ray={} reach={} step={} climb={} travelSteps={}",
                    side, height, distance, p.blockInteractionRange(), away, p.getY()-origin.y, ticks);
            h.assertTrue(p.getY() >= origin.y + height - .02, "Forward travel stopped early " + side
                    + " y=" + (p.getY()-origin.y) + " onLadder=" + p.onClimbable());
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void flushSurvivalFifthAndSixthRungsClimbAllFourFaces(GameTestHelper h) throws Exception {
        for (var side : Direction.Plane.HORIZONTAL) {
            climb(h, side, 5);
            climb(h, side, 6);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void sneakDeployFromLedgeAndFoldAmongOccupiedRungs(GameTestHelper h) throws Exception {
        try (var wall = new Wall(h, SIDE); var party = new StoneTreantParty(h)) {
            wall.install(6);
            var top = wall.base.above(5);
            var p = party.add(top.above().getBottomCenter().relative(SIDE,.68));
            p.setShiftKeyDown(true);
            p.setPose(Pose.CROUCHING);
            var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
            p.setItemInHand(HAND, pack);
            var here = p.position();
            var hit = aim(p, top, SIDE);
            h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(top)
                    && hit.getDirection() == SIDE && use(p, hit), "Crouch on a supported ledge and deploy");
            h.assertTrue(p.position().equals(here), "No shove off the ledge");
            wall.column(6, true);
            // Second independent stance in the bottom ladder cell. A bystander occupies a higher rung.
            p.moveTo(wall.base.getBottomCenter().relative(SIDE, 1.01));
            party.add(wall.base.above(3).getBottomCenter().relative(SIDE, 1.01));
            var low = wall.base.relative(SIDE).above();
            var eye = p.getEyePosition();
            var toward = low.getCenter().relative(SIDE, -.4).subtract(eye).normalize();
            var fold = wall.w.clip(new ClipContext(eye, eye.add(toward.scale(p.blockInteractionRange())),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            h.assertTrue(p.blockPosition().equals(wall.base.relative(SIDE)) && fold.getType()==HitResult.Type.BLOCK
                    && fold.getBlockPos().equals(low) && use(p, fold), "Collect while standing inside ladder cell");
            wall.column(6, false);
            h.assertValueEqual(FoldingLadderItem.remaining(pack), 6, "Occupants cannot strand lower or upper sections");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void blockedBackstepAndPlaceVetoNeverShiftTheUser(GameTestHelper h) throws Exception {
        try (var wall = new Wall(h, SIDE); var party = new StoneTreantParty(h)) {
            wall.install(6);
            var p = party.add(wall.flush);
            var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
            p.setItemInHand(HAND, pack);
            var obstacle = party.add(wall.flush.relative(SIDE,.71));
            var top = wall.base.above(5);
            var hit = aim(p,top,SIDE);
            h.assertTrue(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(top), "Reach top");
            var initial = p.position();
            h.assertFalse(use(p,hit), "Blocked retreat cancels even the unobstructed upper sections");
            h.assertTrue(initial.equals(p.position()) && FoldingLadderItem.remaining(pack)==6, "No charge or shift");
            wall.column(6,false);
            wall.w.removePlayerImmediately(obstacle, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            int[] vetoes = {0};
            Consumer<BlockEvent.EntityMultiPlaceEvent> deny = e -> {
                if (e.getEntity() == p) { vetoes[0]++; e.setCanceled(true); }
            };
            NeoForge.EVENT_BUS.addListener(BlockEvent.EntityMultiPlaceEvent.class, deny);
            try {
                h.assertFalse(use(p,hit), "Vetoed near-wall transaction");
            } finally { NeoForge.EVENT_BUS.unregister(deny); }
            h.assertTrue(vetoes[0] == 1 && initial.equals(p.position()) && FoldingLadderItem.remaining(pack)==6,
                    "Veto before moving or permanently spending");
            wall.column(6,false);
            h.assertTrue(use(p,hit), "No stale lock or receipt after refusal");
            wall.column(6,true);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void outOfReachFaceDoesNotExtendTheRay(GameTestHelper h) throws Exception {
        try (var wall = new Wall(h, SIDE); var party = new StoneTreantParty(h)) {
            wall.install(7);
            var p = party.add(wall.flush);
            var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
            p.setItemInHand(HAND,pack);
            var top = wall.base.above(6);
            var hit = aim(p,top,SIDE);
            h.assertFalse(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(top), "Ray cannot reach seventh centre");
            var face = top.getCenter().relative(SIDE,.5);
            h.assertTrue(face.distanceTo(p.getEyePosition()) > p.blockInteractionRange(), "Expected out-of-range probe");
            h.assertFalse(use(p,new BlockHitResult(face,SIDE,top,false)), "Even a supplied out-of-range hit is refused");
            h.assertTrue(p.position().equals(wall.flush) && FoldingLadderItem.remaining(pack)==6, "No invalid charge");
            wall.column(7,false);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void pickupEntitiesDoNotBlockPlacementOrGetConsumed(GameTestHelper h) {
        var c = new Cliff(h);
        var pos = c.top.getBottomCenter().add(0,.2,-.40);
        var item = new ItemEntity(c.level, pos.x, pos.y, pos.z, new ItemStack(Items.STICK));
        var xp = new ExperienceOrb(c.level, pos.x, pos.y, pos.z, 1);
        try {
            h.assertTrue(c.level.addFreshEntity(item) && c.level.addFreshEntity(xp), "Missing pickup entities");
            h.assertTrue(c.click(c.user, c.wall, false), "Pickups must not obstruct the collision slice");
            c.column(6);
            h.assertTrue(c.click(c.user, c.top, true), "Fold around pickups");
            c.charge(6);
            h.assertTrue(item.isAlive() && xp.isAlive() && item.getItem().is(Items.STICK), "Lost an unrelated pickup");
        } finally { item.discard(); xp.discard(); }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void anOverlappingRepairPaysBackOnlyOutstandingBits(GameTestHelper h) {
        var c = new Cliff(h);
        var pack = c.user.getItemInHand(HAND);
        pack.set(DataComponents.CUSTOM_NAME, Component.literal("North Face"));
        CustomData.update(DataComponents.CUSTOM_DATA,pack,t -> t.putInt("other",42));
        h.assertTrue(c.click(c.user, c.wall, false), "First batch");
        c.charge(0);
        var copy = pack.copy();
        var repaired = FoldingLadderItem.refill(pack, 2);
        h.assertTrue(ItemStack.matches(pack, copy) && repaired != null && repaired != pack
                && FoldingLadderItem.remaining(repaired)==2, "Do not mutate an input or overfill");
        h.assertTrue(FoldingLadderItem.refill(repaired,5)==null && FoldingLadderItem.refill(pack,0)==null,
                "Reject excess and zero");
        c.user.setItemInHand(HAND, ItemStack.parse(c.level.registryAccess(), repaired.save(c.level.registryAccess())).orElseThrow());
        h.assertFalse(c.click(c.user,c.top,true) || c.click(c.user,c.top.below(),true),
                "Neither refilled bit can be redeemed again");
        h.assertTrue(c.click(c.user,c.top.below(2),true), "Recover four outstanding rungs only");
        c.charge(6);
        c.column(2);
        var paid = c.user.getItemInHand(HAND);
        h.assertTrue(Component.literal("North Face").equals(paid.get(DataComponents.CUSTOM_NAME))
                && paid.get(DataComponents.CUSTOM_DATA).copyTag().getInt("other")==42, "Preserve name and unrelated data");
        h.assertFalse(c.click(c.user,c.top,true), "Full kit has no matching credit");
        h.assertValueEqual(c.drops(),0,"No loose item from a fold");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void repairedForeignBatchNeverOpensAnotherColumn(GameTestHelper h) {
        var c = new Cliff(h);
        c.set(c.wall.below(3),Blocks.AIR.defaultBlockState());
        c.prepareWall(c.wall.east());
        h.assertTrue(c.click(c.user,c.wall,false) && c.click(c.user,c.wall.east(),false), "Two independent batches");
        c.charge(0);
        var owned = c.user.getItemInHand(HAND);
        var marks = c.level.getChunkAt(c.top).getData(ModAttachments.LADDER_SECTIONS);
        var prefix = c.level.dimension().location()+"/";
        var a = marks.getCompound(prefix+c.top.asLong()).getUUID("id").toString();
        var b = c.level.getChunkAt(c.top.east()).getData(ModAttachments.LADDER_SECTIONS)
                .getCompound(prefix+c.top.east().asLong()).getUUID("id").toString();
        h.assertFalse(a.equals(b), "Distinct batches");
        var first = a.compareTo(b)<0 ? c.top : c.top.east();
        var last = first.equals(c.top) ? c.top.east() : c.top;
        var fixed = FoldingLadderItem.refill(owned,4);
        h.assertTrue(fixed!=null && FoldingLadderItem.remaining(fixed)==4, "Refill crosses the sorted batch boundary");
        c.user.setItemInHand(HAND,fixed);
        h.assertFalse(c.click(c.user,first,true) || c.click(c.user,last,true), "Retired slots remained collectible");
        h.assertTrue(c.click(c.user,last.below(),true), "Two real claims remain");
        c.charge(6);
        c.column(first,3);
        c.column(last,1);
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void invalidAliasAndOversizedReceiptFailClosed(GameTestHelper h) {
        String first = "00112233-aabb-4010-8911-001122334455";
        var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
        for (int test=0; test<5; test++) {
            var debt = new CompoundTag();
            debt.putInt(first, 1);
            switch (test) {
                case 0 -> debt.putInt(first.toUpperCase(java.util.Locale.ROOT), 2);
                case 1 -> debt.putInt(first, 64);
                case 2 -> debt.putInt(new UUID(0,0).toString(),1);
                case 3 -> { for (int i=0; i<6; i++) debt.putInt(new UUID(3,i).toString(),1); }
                default -> debt.remove(first);
            }
            var bad = pack.copy();
            CustomData.update(DataComponents.CUSTOM_DATA,bad,t -> t.put(JoblessReincarnation.MOD_ID+":ladder_sections",debt));
            h.assertTrue(FoldingLadderItem.remaining(bad)==0 && FoldingLadderItem.refill(bad,1)==null,
                    "Never repair malformed or repeated receipts");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void adventureSpectatorAndLostPermissionCannotChangeLadders(GameTestHelper h) {
        var c = new Cliff(h);
        for (GameType type : List.of(GameType.ADVENTURE,GameType.SPECTATOR)) {
            c.user.gameMode.changeGameModeForPlayer(type);
            h.assertFalse(c.click(c.user,c.wall,false),"Cannot place as "+type);
            c.column(0);
            c.charge(6);
        }
        c.user.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        h.assertTrue(c.click(c.user,c.wall,true),"Survival crouched wall placement");
        c.user.getAbilities().mayBuild=false;
        h.assertFalse(c.click(c.user,c.top,true),"A receipt never grants edit permission");
        c.column(6);
        c.charge(0);
        c.user.getAbilities().mayBuild=true;
        h.assertTrue(c.click(c.user,c.top,true),"Retry after restoring permission");
        c.column(0);
        c.charge(6);
        h.succeed();
    }

    private static FakePlayer listener(GameTestHelper h, Cliff c, List<String> messages) {
        var speaker = new FakePlayer(c.level,new GameProfile(UUID.randomUUID(),"Echo")) {
            @Override public void displayClientMessage(Component line,boolean actionBar) {
                if (line.getContents() instanceof TranslatableContents t
                        && t.getKey().startsWith("message.jobless_reincarnation.folding_ladder.")) {
                    h.assertTrue(actionBar, "Ladder guidance must remain in the action bar");
                    messages.add(t.getKey().substring(t.getKey().lastIndexOf('.')+1));
                }
            }
        };
        speaker.setPos(c.user.position());
        speaker.setItemInHand(HAND,WastelandGear.get("folding_ladder").getDefaultInstance());
        speaker.getAbilities().mayBuild = true;
        return speaker;
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void doorsButtonsAndLeversConsumeBeforeLadderFeedback(GameTestHelper h) {
        var c = new Cliff(h);
        var messages = new ArrayList<String>();
        var speaker = listener(h, c, messages);
        for (var facing : List.of(SIDE, SIDE.getOpposite())) {
            var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
            c.set(c.wall.below(), door);
            c.set(c.wall, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            var hit = aim(speaker, c.wall, SIDE);
            h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(c.wall)
                    && hit.getDirection() == SIDE, "Hit the door leaf");
            h.assertTrue(use(speaker, hit) && c.level.getBlockState(c.wall).getValue(DoorBlock.OPEN),
                    "Open a door even on its sturdy face");
            c.column(0);
        }
        c.prepareWall(c.wall);
        for (var block : List.of(Blocks.STONE_BUTTON, Blocks.LEVER)) {
            c.set(c.top, block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, SIDE));
            var hit = aim(speaker, c.top, SIDE);
            h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(c.top), "Hit " + block);
            h.assertTrue(use(speaker, hit) && c.level.getBlockState(c.top).getValue(BlockStateProperties.POWERED),
                    "Activate " + block);
        }
        h.assertTrue(messages.isEmpty(), "Consumed clicks cannot report a placement failure: " + messages);
        c.set(c.top, Blocks.GLASS_PANE.defaultBlockState());
        var miss = aim(speaker, c.top, SIDE);
        h.assertTrue(miss.getBlockPos().equals(c.top), "Hit an inert thin surface");
        var ctx = new UseOnContext(speaker, HAND, miss);
        h.assertTrue(speaker.getMainHandItem().onItemUseFirst(ctx) == net.minecraft.world.InteractionResult.PASS
                && messages.isEmpty(), "Do not predict failure before block interaction");
        for (int i = 0; i < 3; i++) h.assertFalse(use(speaker, miss), "No ladder on a pane");
        h.assertTrue(messages.equals(List.of("blocked")), "Only the item fallback reports blockage");
        h.assertValueEqual(FoldingLadderItem.remaining(speaker.getMainHandItem()), 6, "No unintended placement");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void wetAndProtectedSectionsHaveTheirOwnFoldNotice(GameTestHelper h) {
        var c = new Cliff(h);
        var messages = new ArrayList<String>();
        var speaker = listener(h, c, messages);
        h.assertTrue(c.click(speaker, c.wall, false), "Deploy before folding");
        var pack = speaker.getMainHandItem().copy();
        var column = c.level.getChunkAt(c.top);
        var marks = column.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS);
        h.assertTrue(marks != null, "Deployment created a receipt");
        var receipts = marks.copy();
        var section = c.ladder.getBlock();
        h.assertTrue(((LiquidBlockContainer) section).placeLiquid(c.level, c.top, c.level.getBlockState(c.top),
                Fluids.WATER.getSource(false)), "Waterlog the deployed rung");
        var wet = c.ladder.setValue(LadderBlock.WATERLOGGED, true);
        for (int i = 0; i < 3; i++) h.assertFalse(c.click(speaker, c.top, true), "Never drain a wet section");
        h.assertTrue(messages.equals(List.of("underwater")) && c.level.getBlockState(c.top) == wet
                && c.level.getFluidState(c.top).isSource(), "One wet fold warning, water retained: " + messages);
        h.assertTrue(ItemStack.matches(pack, speaker.getMainHandItem())
                && receipts.equals(column.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS)),
                "Wet refusal must preserve the pack and its section receipts");
        h.assertValueEqual(c.drops(), 0, "Wet refusal must not drop a rung");
        h.assertValueEqual(FoldingLadderItem.remaining(speaker.getMainHandItem()), 0, "Wet section remains charged");
        var other = new ArrayList<String>();
        var next = listener(h, c, other);
        next.setItemInHand(HAND, speaker.getMainHandItem());
        speaker.setItemInHand(HAND, ItemStack.EMPTY);
        h.assertTrue(((BucketPickup) section).pickupBlock(next, c.level, c.top, wet).is(Items.WATER_BUCKET)
                && c.level.getFluidState(c.top).isEmpty(), "Drain through the normal ladder bucket hook");
        c.column(6);
        Consumer<BlockEvent.BreakEvent> protect = event -> {
            if (event.getPlayer() == next && event.getPos().equals(c.top)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, protect);
        try {
            for (int i = 0; i < 3; i++) h.assertFalse(c.click(next, c.top, true), "Respect break veto");
            h.assertTrue(other.equals(List.of("cannot_fold")), "Vetoed fold warning: " + other);
            c.column(6);
            h.assertValueEqual(FoldingLadderItem.remaining(next.getMainHandItem()), 0, "Veto cannot refund");
            h.assertTrue(ItemStack.matches(pack, next.getMainHandItem())
                    && receipts.equals(column.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS)),
                    "Dry veto must preserve both receipts");
        } finally {
            NeoForge.EVENT_BUS.unregister(protect);
        }
        h.assertTrue(c.click(next, c.top, true), "Retry after release");
        h.assertValueEqual(FoldingLadderItem.remaining(next.getMainHandItem()), 6, "Six returned once");
        c.column(0);
        h.assertValueEqual(c.drops(), 0, "Drained bundle returns to the pack without extra drops");
        h.assertTrue(other.equals(List.of("cannot_fold")), "Successful retry added no warning");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void noticesArePrivateAndThrottledIndependently(GameTestHelper h) {
        var c = new Cliff(h);
        var messages = new ArrayList<String>();
        var speaker = listener(h, c, messages);
        c.set(c.top,Blocks.STONE.defaultBlockState());
        for (int i=0;i<3;i++) h.assertFalse(c.click(speaker,c.wall,false), "Blocked wall");
        c.set(c.top, c.ladder);
        for (int i=0;i<3;i++) h.assertFalse(c.click(speaker,c.top,true), "Ordinary ladder is not this bundle");
        c.set(c.top,Blocks.AIR.defaultBlockState());
        h.assertTrue(c.click(speaker,c.wall,false), "Deploy");
        c.prepareWall(c.wall.east());
        for (int i=0;i<3;i++) h.assertFalse(c.click(speaker,c.wall.east(),false), "Empty");
        h.assertTrue(c.click(speaker,c.top,true), "Fold");
        speaker.setPos(c.wall.getBottomCenter().relative(SIDE,.80));
        speaker.setOnGround(false);
        for (int i=0;i<3;i++) h.assertFalse(c.click(speaker,c.wall,false),"Unsafe shove in the air");
        h.assertTrue(messages.equals(List.of("blocked","wrong_pack","empty","too_close")), "Wrong feedback "+messages);
        var clock = new FoldingLadderItem.Hints();
        UUID a=UUID.randomUUID(), b=UUID.randomUUID();
        h.assertTrue(clock.allow(a,"empty",9) && clock.allow(b,"empty",9) && clock.allow(a,"blocked",10)
                && !clock.allow(a,"empty",48) && clock.allow(a,"empty",49) && !clock.allow(a,"blocked",49),
                "40 ticks per person per sentence, including same-tick duplicates");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aPlayerClearOfTheThinShapeStaysPutEvenAtTheFoot(GameTestHelper h) throws Exception {
        try (var wall = new Wall(h, SIDE); var party = new StoneTreantParty(h)) {
            wall.install(6);
            var p = party.add(wall.base.getBottomCenter().relative(SIDE, 1));
            var original = p.position();
            var pack = WastelandGear.get("folding_ladder").getDefaultInstance();
            p.setItemInHand(HAND,pack);
            var target = wall.base.above(5);
            var hit = aim(p,target,SIDE);
            h.assertTrue(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target)
                    && use(p,hit), "Thin rung beside player at 0.5 from face");
            h.assertTrue(original.equals(p.position()) && FoldingLadderItem.remaining(pack)==0,
                    "No move unless the player intersects the rung itself");
            wall.column(6,true);
        }
        h.succeed();
    }

    private FoldingLadderItemGameTests() {}
}
