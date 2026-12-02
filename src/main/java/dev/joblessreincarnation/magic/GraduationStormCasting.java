package dev.joblessreincarnation.magic;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationRecallPayload;
import dev.joblessreincarnation.network.GraduationRecallSlots;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;

import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** One server-owned casting turn, advanced by the scene director and selectable through recall. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class GraduationStormCasting {
    public static final int CHANT_TICKS = 120,
            INFUSION_TICKS = 1000,
            GRACE_TICKS = 160,
            HOT_TICKS = 120;
    public static final int TURN_TICKS = 6000, CAST_RADIUS = 24;
    private static final Map<ServerLevel, GraduationStormCasting> TURNS = new IdentityHashMap<>();
    private static Function<Player, Prediction> clientPrediction = player -> null;

    public enum Phase {
        READY,
        CHANTING,
        CHANNELING,
        GRACE,
        PASSED
    }

    public enum Method {
        ENDURANCE,
        COMBINATION
    }

    public enum Failure {
        NO_MANA,
        GRACE_EXPIRED
    }

    public enum Notice {
        NEED_MANA,
        OUTSIDE_FIELD
    }

    public interface Listener {
        /** Persist qualification and pending reward before starting the success presentation. */
        boolean commitPass(UUID session, long attempt, Method method);

        void failed(UUID session, long attempt, Failure cause);

        void changed(UUID session);

        /** Send the private END to the original connection, even after a dimension change. */
        void retired(UUID session, ServerPlayer recipient);

        /** Private system feedback for a rejected use; openingCost is the attempted cost. */
        void notice(UUID session, Notice cause, int openingCost);
    }

    /** shelterFloor is the feet-level centre of the dome, one block above its ground anchor. */
    public record Field(ServerLevel level, Vec3 centre, BlockPos treeRoot, BlockPos shelterFloor) {
        public Field {
            Objects.requireNonNull(level);
            Objects.requireNonNull(centre);
            treeRoot = treeRoot.immutable();
            shelterFloor = shelterFloor.immutable();
        }
    }

    /**
     * Server game-time stamps. An absent timestamp is -1. The selection revision only tracks
     * selection/layout.
     */
    public record Snapshot(
            UUID session,
            long attempt,
            Phase phase,
            long phaseStart,
            long formedAt,
            int infusedTicks,
            @Nullable BlockPos hotspot,
            long hotUntil,
            int temporarySlot,
            ResourceLocation selected,
            @Nullable ResourceLocation previous,
            long selectionRevision,
            int barRevision,
            int openingCost,
            int sustainCost,
            boolean everFormed) {}

    public record Prediction(ResourceLocation selected, int openingCost, boolean resumable) {}

    public static void setClientPrediction(Function<Player, Prediction> lookup) {
        clientPrediction = Objects.requireNonNull(lookup);
    }

    static @Nullable Prediction prediction(Player player) {
        return player.level().isClientSide ? clientPrediction.apply(player) : null;
    }

    private final ServerPlayer owner;
    @Nullable private final ServerGamePacketListenerImpl connection;
    private final UUID session;
    private final Field field;
    private final Listener listener;
    private final long openedAt;
    private Phase phase = Phase.READY;
    private long attempt, phaseStart, formedAt = -1, hotUntil = -1, lastTick = Long.MIN_VALUE;
    private final int openingCost, sustainCost;
    private int infusedTicks, slot, barRevision;
    private boolean everFormed, closed;
    private long selectionRevision = 1;
    private ResourceLocation selected = GraduationRecallSlots.TRIAL_SPELL;
    @Nullable private ResourceLocation previous;
    @Nullable private BlockPos hotspot;
    private double hotSurfaceY;
    private ItemStack held = ItemStack.EMPTY;
    private int handSlot = -1;

    private GraduationStormCasting(
            ServerPlayer owner, UUID session, Field field, Listener listener, int slot) {
        this.owner = owner;
        this.connection = owner.connection;
        this.session = session;
        this.field = field;
        this.listener = listener;
        this.slot = slot;
        openedAt = phaseStart = now();
        var data = owner.getData(ModAttachments.CASTING);
        barRevision = data.revision();
        previous =
                data.selectedSpell().equals(SpellCatalog.ICICLE_FIELD.id())
                        ? data.previousSpell()
                        : data.selectedSpell();
        openingCost = MagicConfig.EXAM_STORM_OPENING_COST.getAsInt();
        sustainCost = MagicConfig.EXAM_STORM_SUSTAIN_COST.getAsInt();
    }

    /**
     * Returns null when the scene cannot lend its temporary slot. Reopening a live instance is
     * idempotent.
     */
    public static @Nullable GraduationStormCasting openTurn(
            ServerPlayer owner, UUID session, Field field, Listener listener) {
        if (owner.serverLevel() != field.level()
                || field.level().dimension() != Level.OVERWORLD
                || !owner.isAlive()
                || owner.isRemoved()
                || owner.isSpectator()
                || !IcicleLesson.qualified(owner)) return null;
        var existing = TURNS.get(field.level());
        if (existing != null)
            return existing.owner == owner && existing.session.equals(session) ? existing : null;
        SpellCatalog.normalizeSelection(owner);
        int slot = GraduationRecallSlots.trialSlot(owner);
        if (slot < 0) return null;
        SpellCasting.cancel(owner);
        var turn =
                new GraduationStormCasting(
                        owner,
                        Objects.requireNonNull(session),
                        field,
                        Objects.requireNonNull(listener),
                        slot);
        TURNS.put(field.level(), turn);
        GraduationRecallPayload.opened(owner);
        return turn;
    }

    private long now() {
        return field.level().getGameTime();
    }

    private static @Nullable GraduationStormCasting find(ServerPlayer p) {
        var turn = TURNS.get(p.serverLevel());
        return turn != null && turn.owner == p ? turn : null;
    }

    public static boolean active(ServerPlayer p) {
        return find(p) != null;
    }

    public static @Nullable Snapshot snapshot(ServerPlayer p) {
        var turn = find(p);
        return turn == null ? null : turn.snapshot();
    }

    public Snapshot snapshot() {
        return new Snapshot(
                session,
                attempt,
                phase,
                phaseStart,
                formedAt,
                infusedTicks,
                hotspot,
                hotUntil,
                slot,
                selected,
                previous,
                selectionRevision,
                barRevision,
                openingCost,
                sustainCost,
                everFormed);
    }

    private boolean live() {
        return !closed
                && TURNS.get(field.level()) == this
                && owner.serverLevel() == field.level()
                && owner.isAlive()
                && !owner.isRemoved()
                && !owner.isSpectator()
                && IcicleLesson.qualified(owner)
                && now() >= openedAt
                && now() - openedAt < TURN_TICKS;
    }

    private boolean inField(Vec3 feet) {
        double dx = feet.x - field.centre().x, dz = feet.z - field.centre().z;
        return dx * dx + dz * dz <= CAST_RADIUS * CAST_RADIUS;
    }

    private boolean inField() {
        return inField(owner.position());
    }

    private boolean cloudUp() {
        return phase == Phase.CHANNELING || phase == Phase.GRACE;
    }

    private boolean stormSelected() {
        return selected.equals(GraduationRecallSlots.TRIAL_SPELL);
    }

    private boolean refreshLayout(boolean notify) {
        var data = owner.getData(ModAttachments.CASTING);
        if (data.revision() == barRevision) return true;
        int ice = GraduationRecallSlots.trialSlot(owner);
        if (ice < 0) {
            close();
            return false;
        }
        slot = ice;
        barRevision = data.revision();
        selectionRevision++;
        if (notify) listener.changed(session);
        return !closed;
    }

    /**
     * Same-session rejects also publish the authoritative selection before the caller sends its
     * acknowledgement.
     */
    public static long recall(
            ServerPlayer p, UUID session, long revision, int slot, ResourceLocation expectedSpell) {
        var turn = find(p);
        if (turn == null || !turn.session.equals(session)) return -1;
        turn.select(revision, slot, expectedSpell);
        return turn.closed ? -1 : turn.selectionRevision;
    }

    public boolean select(long revision, int index, ResourceLocation expectedSpell) {
        boolean applied = false;
        if (live()) expire(now());
        if (live()
                && refreshLayout(false)
                && phase != Phase.PASSED
                && revision == selectionRevision
                && owner.containerMenu == owner.inventoryMenu
                && owner.getMainHandItem().is(ModContent.TRAINING_STAFF.get())
                && index >= -1
                && index < CastingData.SLOT_COUNT) {
            ResourceLocation target =
                    index == -1
                            ? GraduationRecallSlots.previousOrNext(owner, slot, selected, previous)
                            : GraduationRecallSlots.spellAt(owner, slot, index);
            if (target != null && target.equals(expectedSpell) && !target.equals(selected)) {
                finishHold(true);
                SpellCasting.cancel(owner);
                previous = selected;
                selected = target;
                selectionRevision++;
                applied = true;
            }
        }
        if (!closed) listener.changed(session);
        return applied;
    }

    public static ResourceLocation effectiveSelection(Player p) {
        if (p instanceof ServerPlayer server) {
            var turn = find(server);
            if (turn != null) return turn.selected;
        } else {
            var prediction = prediction(p);
            if (prediction != null) return prediction.selected();
        }
        return SpellCatalog.selected(p).id();
    }

    static @Nullable GraduationStormCasting selectedStorm(ServerPlayer p) {
        var turn = find(p);
        return turn != null && turn.stormSelected() ? turn : null;
    }

    boolean canStart() {
        if (!live() || phase == Phase.PASSED) return false;
        expire(now());
        if (closed || (phase != Phase.READY && phase != Phase.GRACE)) return false;
        if (!inField()) {
            listener.notice(session, Notice.OUTSIDE_FIELD, openingCost);
            return false;
        }
        var mana = ManaGrowth.prepare(owner);
        if (mana.cooldown() > 0
                || owner.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())) return false;
        if (phase == Phase.READY && mana.mana() < openingCost) {
            listener.notice(session, Notice.NEED_MANA, openingCost);
            return false;
        }
        return true;
    }

    /** The NeoForge Start event happens before vanilla assigns getUseItem(). */
    void start(ItemStack stack) {
        held = stack;
        handSlot = owner.getInventory().selected;
        if (phase == Phase.READY) {
            attempt++;
            setPhase(Phase.CHANTING);
        } else {
            setPhase(Phase.CHANNELING);
        }
        // A start/resume edge is not itself a paid infusion tick.
        lastTick = now();
        listener.changed(session);
    }

    private boolean stillHolding() {
        return !held.isEmpty()
                && owner.isUsingItem()
                && owner.getUsedItemHand() == InteractionHand.MAIN_HAND
                && owner.getUseItem() == held
                && owner.getMainHandItem() == held
                && owner.getInventory().selected == handSlot
                && owner.containerMenu == owner.inventoryMenu;
    }

    static boolean stopped(ServerPlayer p, ItemStack stack) {
        var turn = find(p);
        if (turn == null || turn.held != stack || stack.isEmpty()) return false;
        if (turn.finishHold(false)) turn.listener.changed(turn.session);
        return true;
    }

    private boolean finishHold(boolean stopItem) {
        if (stopItem) stopHeldItem();
        else clearHold();
        if (phase == Phase.CHANTING) setPhase(Phase.READY);
        else if (phase == Phase.CHANNELING) setPhase(Phase.GRACE);
        else return false;
        return true;
    }

    private void clearHold() {
        held = ItemStack.EMPTY;
        handSlot = -1;
    }

    private void stopHeldItem() {
        boolean using = !held.isEmpty() && owner.isUsingItem() && owner.getUseItem() == held;
        clearHold();
        if (using) owner.stopUsingItem();
    }

    private void setPhase(Phase next) {
        phase = next;
        phaseStart = now();
    }

    /**
     * Once per effective server tick, from the scene director after participant/end-of-turn checks.
     */
    public void tick() {
        if (closed) return;
        if (!live() || !refreshLayout(true)) {
            close();
            return;
        }
        long now = now();
        if (now == lastTick) return;
        lastTick = now;
        expire(now);
        if (phase != Phase.CHANTING && phase != Phase.CHANNELING) return;
        if (!stillHolding() || !inField()) {
            boolean outside = !inField();
            finishHold(true);
            listener.changed(session);
            if (outside) listener.notice(session, Notice.OUTSIDE_FIELD, openingCost);
            return;
        }
        if (phase == Phase.CHANTING) {
            if (now - phaseStart < CHANT_TICKS) return;
            var mana = ManaGrowth.prepare(owner);
            if (mana.cooldown() > 0
                    || owner.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())) {
                finishHold(true);
                listener.changed(session);
                return;
            }
            if (!mana.spendForExam(openingCost)) {
                fail(Failure.NO_MANA);
                return;
            }
            if (openingCost != 0) owner.syncData(ModAttachments.MANA);
            formedAt = now;
            everFormed = true;
            setPhase(Phase.CHANNELING);
            listener.changed(session);
            return;
        }
        int cost = costForTick(sustainCost, infusedTicks + 1);
        if (!owner.getData(ModAttachments.MANA).spendForExam(cost)) {
            fail(Failure.NO_MANA);
            return;
        }
        infusedTicks++;
        if (cost != 0) owner.syncData(ModAttachments.MANA);
        if (infusedTicks == INFUSION_TICKS) pass(Method.ENDURANCE);
    }

    static int costForTick(int total, int n) {
        return (int) ((long) total * n / INFUSION_TICKS - (long) total * (n - 1) / INFUSION_TICKS);
    }

    private void expire(long now) {
        if (phase == Phase.GRACE && now - phaseStart >= GRACE_TICKS) {
            fail(Failure.GRACE_EXPIRED);
            return;
        }
        if (hotspot != null && now >= hotUntil) {
            hotspot = null;
            hotUntil = -1;
            listener.changed(session);
        }
    }

    private void endCloud() {
        if (cloudUp())
            owner.getData(ModAttachments.MANA)
                    .endExamCloud(MagicConfig.RECOVERY_DELAY_TICKS.getAsInt());
        stopHeldItem();
        hotspot = null;
        hotUntil = -1;
    }

    private void fail(Failure cause) {
        endCloud();
        infusedTicks = 0;
        formedAt = -1;
        setPhase(Phase.READY);
        listener.failed(session, attempt, cause);
        if (!closed) listener.changed(session);
    }

    private void pass(Method method) {
        if (!live() || !cloudUp() || !inField()) return;
        endCloud();
        setPhase(
                Phase
                        .PASSED); // Claim before invoking the director, which can synchronously
                                  // close this turn.
        if (!listener.commitPass(session, attempt, method)) {
            close();
            return;
        }
        if (!closed) listener.changed(session);
    }

    public void close() {
        if (closed) return;
        closed = true;
        endCloud();
        SpellCasting.cancel(
                owner); // Includes an ordinary fire/wind chant selected through this overlay.
        // A recall packet can retire the turn immediately before a queued vanilla staff use.
        var recipient = connection != null && connection.getConnection().isConnected()
                && connection.player.connection == connection ? connection.player : null;
        if (recipient != null) GraduationRecallPayload.retiring(recipient, session);
        TURNS.remove(field.level(), this);
        if (recipient != null) listener.retired(session, recipient);
    }

    @SubscribeEvent
    public static void worldUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            var turn = TURNS.get(level);
            if (turn != null) turn.close();
        }
    }

    static void leave(ServerPlayer p) {
        // During dimension change serverLevel() may already point at the destination.
        var turn = TURNS.get(p.getServer().overworld());
        if (turn != null && turn.owner == p) turn.close();
    }

    static boolean blocksRegeneration(ServerPlayer p) {
        var turn = find(p);
        return turn != null && turn.cloudUp() && !turn.closed;
    }

    // Server-only, one lifetime. The projectile never persists or synchronizes this reference.
    record CloudStamp(GraduationStormCasting turn, long attempt) {}

    static @Nullable CloudStamp stamp(ServerPlayer p) {
        var turn = find(p);
        if (turn == null || !turn.live()) return null;
        turn.expire(turn.now());
        return turn.cloudUp() && !turn.closed ? new CloudStamp(turn, turn.attempt) : null;
    }

    private static boolean matches(ServerPlayer p, @Nullable CloudStamp stamp) {
        var turn = find(p);
        if (stamp == null || turn != stamp.turn || turn.attempt != stamp.attempt || !turn.live())
            return false;
        turn.expire(turn.now());
        return !turn.closed && turn.attempt == stamp.attempt && turn.cloudUp();
    }

    static void fireHit(ServerPlayer caster, @Nullable CloudStamp stamp, BlockHitResult hit) {
        if (hit.getDirection() != Direction.UP || !matches(caster, stamp)) return;
        var turn = stamp.turn;
        var level = turn.field.level();
        var ground = hit.getBlockPos();
        var point = hit.getLocation();
        double dx = point.x - turn.field.centre().x, dz = point.z - turn.field.centre().z;
        if (dx * dx + dz * dz
                        > (long) GraduationScenePayload.RAIN_RADIUS
                                * GraduationScenePayload.RAIN_RADIUS
                || !level.hasChunkAt(ground)) return;
        var block = level.getBlockState(ground);
        if (block.isAir()
                || block.getCollisionShape(level, ground).isEmpty()
                || !block.getFluidState().isEmpty()
                || !level.getFluidState(ground.above()).isEmpty()
                || !level.canSeeSky(ground.above())
                || level.getHeight(Heightmap.Types.MOTION_BLOCKING, ground.getX(), ground.getZ())
                        > ground.getY() + 1
                || block.is(BlockTags.LOGS)
                || block.is(BlockTags.LEAVES)
                || ground.equals(turn.field.treeRoot())
                || turn.inShelter(point)) return;
        turn.hotspot = ground.immutable();
        turn.hotSurfaceY = point.y;
        turn.hotUntil = turn.now() + HOT_TICKS;
        turn.listener.changed(turn.session);
    }

    private boolean inShelter(Vec3 point) {
        var anchor = Vec3.atBottomCenterOf(field.shelterFloor());
        double dx = point.x - anchor.x,
                dz = point.z - anchor.z,
                dy = Math.max(0, point.y - anchor.y);
        return point.y >= anchor.y - 1 && dx * dx + dy * dy + dz * dz <= 9;
    }

    static void airReleased(ServerPlayer caster, @Nullable CloudStamp stamp, Vec3 feet, Vec3 look) {
        if (!matches(caster, stamp)) return;
        var t = stamp.turn;
        if (t.hotspot == null
                || !t.inField(feet)
                || !t.inField()
                || !(look.y >= Math.cos(Math.PI / 4) - 1e-7)) return;
        Vec3 spot = Vec3.atBottomCenterOf(t.hotspot);
        double dx = feet.x - spot.x, dz = feet.z - spot.z;
        if (dx * dx + dz * dz <= 9 && Math.abs(feet.y - t.hotSurfaceY) <= 3)
            t.pass(Method.COMBINATION);
    }
}
