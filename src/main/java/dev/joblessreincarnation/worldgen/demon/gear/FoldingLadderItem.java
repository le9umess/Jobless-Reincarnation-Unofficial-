package dev.joblessreincarnation.worldgen.demon.gear;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

/** A pack carries six physical sections. The stack stores spent bits, never coordinates to visit. */
public final class FoldingLadderItem extends Item {
    private static final int CAPACITY = 6;
    private static final String USED = JoblessReincarnation.MOD_ID + ":ladder_sections";
    private static final ThreadLocal<Boolean> BUSY = new ThreadLocal<>();

    public FoldingLadderItem(Item.Properties properties) {
        super(properties.stacksTo(1));
    }

    /** Use for ochre_iron_ladder in place of LadderBlock, with exactly its existing properties.
     * An ordinary break, support loss or piston move retires the claim. Waterlogging keeps it. */
    public static final class Section extends LadderBlock {
        public Section(BlockBehaviour.Properties properties) { super(properties); }

        @Override protected void onRemove(BlockState old, Level world, BlockPos pos, BlockState next, boolean moving) {
            if (world instanceof ServerLevel w && (moving || !next.is(this) || old.getValue(FACING) != next.getValue(FACING))) {
                var chunk = loaded(w, pos);
                var marks = chunk == null ? null : chunk.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS);
                if (marks != null && marks.contains(key(w, pos))) {
                    marks.remove(key(w, pos));
                    if (marks.isEmpty()) chunk.removeData(ModAttachments.LADDER_SECTIONS);
                    chunk.setUnsaved(true);
                }
            }
            super.onRemove(old, world, pos, next, moving);
        }
    }

    private static String key(ServerLevel w, BlockPos pos) {
        return w.dimension().location() + "/" + pos.asLong();
    }

    private static @Nullable LevelChunk loaded(ServerLevel w, BlockPos p) {
        return w.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
    }

    /** Only trust a mark in the world and column being clicked. Even a malformed receipt cannot
     * select an arbitrary position, another dimension, another batch or an uncharged rung. */
    private record Mark(UUID batch, int index, Direction face) {
        void install(ServerLevel w, LevelChunk column, BlockPos p) {
            var row = new CompoundTag();
            row.putUUID("id", batch);
            row.putInt("index", index);
            row.putString("face", face.getSerializedName());
            column.getData(ModAttachments.LADDER_SECTIONS).put(key(w, p), row);
            column.setUnsaved(true);
        }

        static @Nullable Mark read(ServerLevel w, LevelChunk column, BlockPos p) {
            var marks = column.getExistingDataOrNull(ModAttachments.LADDER_SECTIONS);
            if (marks == null) return null;
            var row = marks.getCompound(key(w, p));
            if (!row.hasUUID("id") || !row.contains("index", Tag.TAG_INT)) return null;
            int index = row.getInt("index");
            Direction face = Direction.byName(row.getString("face"));
            return index >= 0 && index < CAPACITY && face != null && face.getAxis().isHorizontal()
                    ? new Mark(row.getUUID("id"), index, face) : null;
        }
    }

    static final class Stock {
        // One non-zero six-bit mask per outstanding batch. A manually mined section stays spent.
        static int available(CompoundTag spent) {
            if (spent.size() > CAPACITY) return -1;
            int left = CAPACITY;
            for (String id : spent.getAllKeys()) {
                int mask = spent.getInt(id);
                if (id.length() != 36 || !spent.contains(id, Tag.TAG_INT) || mask <= 0 || mask >= 1 << CAPACITY)
                    return -1;
                try {
                    var uuid = UUID.fromString(id);
                    // Exact canonical keys make aliases of an existing UUID invalid as well.
                    if (!uuid.toString().equals(id) || (uuid.getMostSignificantBits() | uuid.getLeastSignificantBits()) == 0)
                        return -1;
                } catch (IllegalArgumentException invalid) { return -1; }
                left -= Integer.bitCount(mask);
                if (left < 0) return -1;
            }
            return left;
        }

        // Compound keys are unique. Never depend on their hash iteration or NBT serialization order.
        static boolean refill(CompoundTag debt, int amount) {
            int left = available(debt);
            if (left < 0 || amount < 1 || amount > CAPACITY - left) return false;
            for (String batch : debt.getAllKeys().stream().sorted().toList()) {
                int mask = debt.getInt(batch);
                while (amount > 0 && mask != 0) {
                    mask &= mask - 1; // Lowest outstanding section first.
                    amount--;
                }
                if (mask == 0) debt.remove(batch);
                else debt.putInt(batch, mask);
                if (amount == 0) return true;
            }
            return false;
        }

        static int deployed(int count) { return (1 << count) - 1; }
        static boolean paid(int mask, int slot) { return (mask & (1 << slot)) != 0; }
        static int returned(int mask, int slot) { return mask & ~(1 << slot); }
    }

    private static @Nullable CompoundTag spent(ItemStack stack) {
        if (stack == null || stack.getCount() != 1 || !(stack.getItem() instanceof FoldingLadderItem)) return null;
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (data.contains(USED) && !data.contains(USED, Tag.TAG_COMPOUND)) return null;
        var spent = data.getCompound(USED);
        if (data.contains(USED) && spent.isEmpty()) return null;
        return Stock.available(spent) < 0 ? null : spent;
    }

    private static void save(ItemStack stack, CompoundTag spent, UUID batch, int mask) {
        if (mask == 0) spent.remove(batch.toString());
        else spent.putInt(batch.toString(), mask);
        store(stack, spent);
    }

    private static void store(ItemStack stack, CompoundTag spent) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            if (spent.isEmpty()) tag.remove(USED);
            else tag.put(USED, spent.copy());
        });
    }

    /** Recipe preview and assembly are pure. Retired positions lose their matching bit even in a cold world. */
    static @Nullable ItemStack refill(ItemStack pack, int amount) {
        var debt = spent(pack);
        if (debt == null || !Stock.refill(debt, amount)) return null;
        var result = pack.copy();
        store(result, debt);
        return result;
    }

    public static int remaining(ItemStack stack) {
        var used = spent(stack);
        return used == null ? 0 : Stock.available(used);
    }

    @Override public boolean isBarVisible(ItemStack stack) { return remaining(stack) < CAPACITY; }
    @Override public int getBarWidth(ItemStack stack) { return Math.round(13F * remaining(stack) / CAPACITY); }
    @Override public int getBarColor(ItemStack stack) { return 0xD99B50; }

    // One short window per server, recipient and sentence. Never persist a hint or broadcast it.
    private static final Map<MinecraftServer, Hints> HINTS = new WeakHashMap<>();
    static final class Hints {
        private record Key(UUID player, String text) {}
        private final Map<Key, Long> seen = new HashMap<>();
        private long cleaned;

        boolean allow(UUID player, String text, long now) {
            if (now < cleaned || now - cleaned >= 40) {
                seen.values().removeIf(t -> now < t || now - t >= 40);
                cleaned = now;
            }
            var key = new Key(player, text);
            var last = seen.get(key);
            if (last != null && now >= last && now - last < 40) return false;
            seen.put(key, now);
            return true;
        }
    }

    private static InteractionResult fail(ServerPlayer player, String suffix) {
        var server = player.serverLevel().getServer();
        if (server.isSameThread() && HINTS.computeIfAbsent(server, ignored -> new Hints())
                .allow(player.getUUID(), suffix, server.overworld().getGameTime()))
            player.displayClientMessage(Component.translatable("message." + JoblessReincarnation.MOD_ID
                    + ".folding_ladder." + suffix), true);
        return InteractionResult.FAIL;
    }

    private record Use(ServerLevel level, ServerPlayer player, InteractionHand hand, ItemStack stack,
                       LevelChunk chunk, BlockPos clicked, Direction side, BlockPos first) {
        boolean valid() {
            return player.level() == level && player.isAlive() && !player.isSpectator() && player.mayBuild()
                    && player.getItemInHand(hand) == stack && !player.getCooldowns().isOnCooldown(stack.getItem())
                    && !level.captureBlockSnapshots && !level.restoringBlockSnapshots
                    && player.canInteractWithBlock(clicked, 0) && allowed(clicked)
                    && level.isPositionEntityTicking(first) && level.areEntitiesLoaded(chunk.getPos().toLong())
                    && loaded(level, first) == chunk && NpcLoadedChunks.ready(level, new AABB(first));
        }

        boolean allowed(BlockPos p) {
            return level.isInWorldBounds(p) && level.mayInteract(player, p) && DemonWorlds.permits(level, new AABB(p));
        }

        boolean editable(BlockPos p) {
            return allowed(p) && player.mayUseItemAt(p, side, stack);
        }

        // Exclude only the user during planning. Vanilla checks the 3/16 collision shape against
        // entities that block building. Dropped items and experience never block a rung.
        boolean clear(BlockPos p, BlockState rung) {
            var shape = rung.getCollisionShape(level, p, CollisionContext.of(player)).move(p.getX(), p.getY(), p.getZ());
            return level.isUnobstructed(player, shape);
        }

        boolean supported(BlockPos p, BlockState rung) {
            var back = p.relative(side.getOpposite());
            if (!allowed(back)) return false;
            var wall = level.getBlockState(back);
            return !wall.hasBlockEntity() && wall.getFluidState().isEmpty() && !player.getType().isBlockDangerous(wall)
                    && rung.canSurvive(level, p);
        }

        boolean canFold(BlockPos p, BlockState rung, Mark expected, CompoundTag used) {
            return valid() && used.equals(spent(stack)) && expected.equals(Mark.read(level, chunk, p))
                    && editable(p) && level.getBlockState(p) == rung;
        }
    }

    static final class Nudge {
        /** Compute the shortest outward motion that clears the real rung. Plane and player are world boxes. */
        static double clearance(AABB plane, AABB player, Direction face) {
            if (!player.intersects(plane)) return 0;
            return switch (face) {
                case NORTH -> player.maxZ - plane.minZ;
                case SOUTH -> plane.maxZ - player.minZ;
                case WEST -> player.maxX - plane.minX;
                case EAST -> plane.maxX - player.minX;
                default -> Double.POSITIVE_INFINITY;
            };
        }
        static Vec3 shift(Direction side, double gap) {
            return gap > 0 ? Vec3.atLowerCornerOf(side.getNormal()).scale(gap + .0005) : Vec3.ZERO;
        }
    }

    private static boolean room(Use use, Vec3 shift, boolean staged) {
        var actor = use.player;
        var w = use.level;
        var original = actor.getBoundingBox();
        var end = original.move(shift);
        var path = original.minmax(end);
        var border = w.getWorldBorder();
        if (actor.isPassenger() || actor.isVehicle() || actor.isSleeping() || actor.noPhysics
                || !actor.onGround() || actor.isChangingDimension() || actor.connection == null
                || !NpcLoadedChunks.ready(w, path) || !DemonWorlds.permitsMove(w, original, end)
                || path.minX < border.getMinX() || path.maxX > border.getMaxX()
                || path.minZ < border.getMinZ() || path.maxZ > border.getMaxZ()
                || !w.noCollision(actor, staged ? end : path) || w.containsAnyLiquid(path)
                || !w.isUnobstructed(actor, Shapes.create(path))) return false;
        var feet = new AABB(end.minX, end.minY - 1e-6, end.minZ, end.maxX, end.minY, end.maxZ);
        var below = w.findSupportingBlock(actor, feet).orElse(null);
        return below != null && !actor.getType().isBlockDangerous(w.getBlockState(below));
    }

    private static boolean stepBack(Use use, Vec3 shift) {
        var player = use.player;
        if (!room(use, shift, true)) return false;
        var start = player.position();
        // Native collision and ledge handling decide the movement. The correction only echoes
        // the position actually reached. It must not move a player through an obstacle.
        player.move(MoverType.SELF, shift.add(0, -1e-5, 0));
        if (player.position().equals(start)) return false;
        if (player.level() != use.level || player.isRemoved()) return false;
        player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(),
                RelativeMovement.ROTATION);
        return player.position().distanceToSqr(start.add(shift)) < 1e-12;
    }

    private static boolean skipTarget(BlockState hit, Level world, BlockPos clicked) {
        return hit.hasBlockEntity() || hit.getBlock() instanceof LadderBlock
                || hit.getMenuProvider(world, clicked) != null;
    }

    // Only reached if the block did not consume the click. Keep the original PASS for the other hand.
    // Never deploy here: NeoForge is already capturing placement snapshots around Item.useOn.
    @Override public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() instanceof ServerPlayer player && context.getLevel() instanceof ServerLevel w) {
            var pos = context.getClickedPos();
            if (NpcLoadedChunks.ready(w, new AABB(pos)) && !skipTarget(w.getBlockState(pos), w, pos))
                fail(player, "blocked");
        }
        return InteractionResult.PASS;
    }

    // The normal right-click event runs before this hook. Own a single placement transaction here:
    // the later ItemStack.useOn path would also wrap retrieval in a second placement transaction.
    @Override public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        var actor = context.getPlayer();
        if (actor == null) return InteractionResult.PASS;
        var world = context.getLevel();
        var clicked = context.getClickedPos();
        var side = context.getClickedFace();
        if (BUSY.get() != null) return InteractionResult.FAIL;
        if (world instanceof ServerLevel w && !NpcLoadedChunks.ready(w, new AABB(clicked)))
            return InteractionResult.FAIL;
        var hit = world.getBlockState(clicked);
        boolean fold = actor.isSecondaryUseActive() && hit.getBlock() instanceof Section;
        // A door leaf can present a full support face from one side. Let it open from either side.
        if (!fold && (skipTarget(hit, world, clicked) || hit.getBlock() instanceof DoorBlock
                || hit.getBlock() instanceof TrapDoorBlock || !side.getAxis().isHorizontal()
                || !hit.isFaceSturdy(world, clicked, side))) return InteractionResult.PASS;
        if (world.isClientSide) return InteractionResult.SUCCESS;
        if (!(actor instanceof ServerPlayer player) || !(world instanceof ServerLevel w)) return InteractionResult.FAIL;
        var first = fold ? clicked : clicked.relative(side);
        var chunk = loaded(w, first);
        var used = spent(stack);
        if (chunk == null || used == null) return fail(player, fold ? "cannot_fold" : "blocked");
        var use = new Use(w, player, context.getHand(), stack, chunk, clicked, side, first);
        double reach = player.blockInteractionRange();
        if (!use.valid() || !new AABB(clicked).inflate(1e-5).contains(context.getClickLocation())
                || player.getEyePosition().distanceToSqr(context.getClickLocation()) > reach * reach + 1e-6)
            return fail(player, fold ? "cannot_fold" : "blocked");
        if (!fold && Stock.available(used) == 0) return fail(player, "empty");
        BUSY.set(true);
        try {
            var result = fold ? collect(use, hit, used) : deploy(use, used);
            if (!result.consumesAction()) return result;
            w.playSound(null, first, SoundEvents.LADDER_PLACE, SoundSource.BLOCKS, .8F, fold ? 1.2F : 1F);
            return InteractionResult.CONSUME;
        } finally { BUSY.remove(); }
    }

    private static InteractionResult deploy(Use use, CompoundTag used) {
        var w = use.level;
        var rung = DemonBlocks.get("ochre_iron_ladder").defaultBlockState().setValue(LadderBlock.FACING, use.side);
        if (!(rung.getBlock() instanceof Section)) return fail(use.player, "blocked");
        var changes = new ArrayList<BlockSnapshot>(CAPACITY);
        int available = Stock.available(used);
        double gap = 0;
        var body = use.player.getBoundingBox();
        for (int i = 0; i < available; i++) {
            var p = use.first.below(i);
            if (!use.editable(p)) break;
            var state = w.getBlockState(p);
            if (!(state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR)) || w.getBlockEntity(p) != null
                    || !use.supported(p, rung) || !use.clear(p, rung)) break;
            var plane = rung.getCollisionShape(w, p, CollisionContext.of(use.player)).bounds().move(p);
            gap = Math.max(gap, Nudge.clearance(plane, body, use.side));
            changes.add(BlockSnapshot.create(w.dimension(), w, p, Block.UPDATE_ALL));
        }
        if (changes.isEmpty()) return fail(use.player, "blocked");
        // Less than 0.19 block even when pressed flush. The small clearance also avoids
        // sitting on the collision boundary when converting to client coordinates.
        var shift = Nudge.shift(use.side, gap);
        if (gap > 3.0 / 16 + 1e-6 || (gap > 0 && !room(use, shift, false)))
            return fail(use.player, "too_close");
        var batch = UUID.randomUUID();
        int placed = 0;
        boolean committed = false;
        try {
            int from = w.capturedBlockSnapshots.size();
            w.captureBlockSnapshots = true;
            try {
                for (var change : changes) {
                    var p = change.getPos();
                    if (w.getBlockState(p) != change.getState() || !w.setBlock(p, rung, Block.UPDATE_ALL)) break;
                    new Mark(batch, placed, use.side).install(w, use.chunk, p);
                    placed++;
                }
            } finally {
                w.captureBlockSnapshots = false;
                w.capturedBlockSnapshots.subList(from, w.capturedBlockSnapshots.size()).clear();
            }
            // Charge before the event. A callback can already mine a rung and take its normal drop.
            save(use.stack, used, batch, Stock.deployed(placed));
            if (placed != changes.size()) return fail(use.player, "blocked");
            var reserved = use.stack.copy();
            boolean denied = placed == 1 ? EventHooks.onBlockPlace(use.player, changes.getFirst(), use.side)
                    : EventHooks.onMultiBlockPlace(use.player, List.copyOf(changes), use.side);
            if (denied || !use.valid() || !ItemStack.matches(reserved, use.stack)
                    || !body.equals(use.player.getBoundingBox())) return fail(use.player, "blocked");
            for (int i = 0; i < placed; i++) {
                var p = changes.get(i).getPos();
                if (!new Mark(batch, i, use.side).equals(Mark.read(w, use.chunk, p))
                        || w.getBlockState(p) != rung || !use.editable(p) || !use.clear(p, rung)
                        || !use.supported(p, rung)) return fail(use.player, "blocked");
            }
            if (gap > 0 && !stepBack(use, shift)) return fail(use.player, "too_close");
            committed = true;
        } finally {
            if (!committed) rollback(use, batch, changes, placed, rung, used);
        }
        for (int i = 0; i < placed; i++) {
            var change = changes.get(i);
            var p = change.getPos();
            if (loaded(w, p) != use.chunk || !new Mark(batch, i, use.side).equals(Mark.read(w, use.chunk, p))
                    || w.getBlockState(p) != rung) continue;
            rung.onPlace(w, p, change.getState(), false);
            w.markAndNotifyBlock(p, use.chunk, change.getState(), rung, Block.UPDATE_ALL, Block.UPDATE_LIMIT);
            w.gameEvent(GameEvent.BLOCK_PLACE, p, GameEvent.Context.of(use.player, rung));
        }
        return InteractionResult.CONSUME;
    }

    private static void rollback(Use use, UUID batch, List<BlockSnapshot> changes, int placed,
                                 BlockState rung, CompoundTag used) {
        var w = use.level;
        int charge = Stock.deployed(placed);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        w.restoringBlockSnapshots = true;
        try {
            for (int i = placed - 1; i >= 0; i--) {
                var snapshot = changes.get(i);
                var p = snapshot.getPos();
                if (loaded(w, p) != use.chunk || !new Mark(batch, i, use.side).equals(Mark.read(w, use.chunk, p)))
                    continue;
                var live = w.getBlockState(p);
                // Preserve water introduced during the event; never overwrite a replacement block.
                if (live == rung ? snapshot.restore(flags)
                        : live == rung.setValue(LadderBlock.WATERLOGGED, true)
                        && w.setBlock(p, live.getFluidState().createLegacyBlock(), flags))
                    charge = Stock.returned(charge, i);
            }
        } finally { w.restoringBlockSnapshots = false; }
        if (used.contains(batch.toString()) && used.equals(spent(use.stack))) save(use.stack, used, batch, charge);
    }

    private static InteractionResult collect(Use use, BlockState rung, CompoundTag used) {
        var mark = Mark.read(use.level, use.chunk, use.clicked);
        if (mark == null || mark.face != rung.getValue(LadderBlock.FACING)) return fail(use.player, "wrong_pack");
        int mask = used.getInt(mark.batch.toString());
        if (!Stock.paid(mask, mark.index)) return fail(use.player, "wrong_pack");
        if (rung.getValue(LadderBlock.WATERLOGGED)) return fail(use.player, "underwater");
        int initial = mask;
        var top = use.clicked.above(mark.index);
        // Veto on the clicked section rejects the whole request. Later protected sections stay paid.
        for (int i = -1; i < CAPACITY; i++) {
            if (i == mark.index) continue;
            int slot = i < 0 ? mark.index : i;
            if (!Stock.paid(mask, slot)) continue;
            var p = top.below(slot);
            var expected = new Mark(mark.batch, slot, mark.face);
            if (!use.canFold(p, rung, expected, used)
                    || CommonHooks.fireBlockBreak(use.level, use.player.gameMode.getGameModeForPlayer(),
                            use.player, p, rung).isCanceled()
                    || !use.canFold(p, rung, expected, used)) {
                if (i < 0) return fail(use.player, "cannot_fold");
                continue;
            }
            if (!use.level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS))
                break;
            mask = Stock.returned(mask, slot);
            save(use.stack, used, mark.batch, mask);
            use.level.gameEvent(GameEvent.BLOCK_DESTROY, p, GameEvent.Context.of(use.player, rung));
        }
        return mask != initial ? InteractionResult.CONSUME : fail(use.player, "cannot_fold");
    }
}
