package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.CampMemory;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** A single physical cast in the loaded story world, independent of the number of readers. */
final class FirstFireParty {
    final ServerLevel level;
    final CampMemory memory;
    final BlockPos centre;
    final UUID erisId;
    final UUID guardId;
    final CompletableFuture<FirstFireRoad.Plan> route;
    private boolean awake;
    private @Nullable RoaActor eris;
    private @Nullable RuijerdActor guard;
    private long seen;
    private long retry;
    static final int WATCH_TICKS = 40;
    private record Watch(ServerGamePacketListenerImpl connection, long since) {}
    private final Map<ServerPlayer, Watch> arrivals = new IdentityHashMap<>();

    FirstFireParty(ServerPlayer p) throws IOException {
        this(p, prepareRoad(p.serverLevel()));
    }

    FirstFireParty(ServerPlayer p, CompletableFuture<FirstFireRoad.Plan> route) throws IOException {
        level = p.serverLevel();
        this.route = java.util.Objects.requireNonNull(route);
        memory = CampMemory.of(level);
        centre = CampCompanion.centre(p);
        erisId = CampCompanion.identity(memory.world());
        guardId = identity(memory.world());
        awake = memory.awake(level);
        seen = level.getGameTime();
    }

    private static CompletableFuture<FirstFireRoad.Plan> prepareRoad(ServerLevel level) throws IOException {
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        if (atlas == null) throw new IOException("No active story island");
        if (!(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed))
            throw new IOException("Missing story generator");
        var surface = fixed.islands(level.getChunkSource().randomState());
        if (surface == null || surface.atlas() != atlas) throw new IOException("Mismatched island survey");
        return CompletableFuture.supplyAsync(() -> surface.prepareSettlement()
                ? FirstFireRoad.plan(atlas) : new FirstFireRoad.Plan(List.of(), -1, -1), Util.backgroundExecutor());
    }

    static UUID identity(UUID world) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:travel_party/v1/" + world + "/guard")
                .getBytes(StandardCharsets.UTF_8));
    }

    boolean current() { return DemonWorlds.identity(level).filter(memory.world()::equals).isPresent(); }
    boolean isAwake() { return awake; }
    BlockPos hearth() { return centre.north(3); }

    boolean lit() {
        var at = hearth();
        if (!level.hasChunkAt(at)) return false;
        var state = level.getBlockState(at);
        return state.is(DemonBlocks.get("camp_stone_hearth")) && state.getValue(BlockStateProperties.LIT)
                && level.getFluidState(at).isEmpty();
    }

    private boolean attached(@Nullable Mob actor, UUID id) {
        return actor != null && !actor.isRemoved() && actor.isAlive() && actor.level() == level
                && actor.getUUID().equals(id) && level.getEntity(id) == actor;
    }

    boolean live() {
        return current() && attached(eris, erisId) && attached(guard, guardId)
                && eris.campTraveller() && !eris.inCoach() && !guard.isPassenger();
    }

    boolean owns(Entity actor) { return live() && (actor == eris || actor == guard); }
    RoaActor eris() { return eris; }
    RuijerdActor guard() { return guard; }
    boolean atCamp() {
        return live() && centre.closerToCenterThan(guard.position(), 8) && centre.closerToCenterThan(eris.position(), 8);
    }
    boolean changing() { return eris.campPose().transitioning() || guard.campPose().transitioning(); }

    void touch() { seen = level.getGameTime(); }

    boolean distant(long now) {
        if (now - seen < 200) return false;
        for (var p : level.players()) {
            if (!p.isFakePlayer() && p.isAlive() && (live() ? guard.distanceToSqr(p) < 24 * 24
                    : centre.closerToCenterThan(p.position(), 28))) { touch(); return false; }
        }
        return true;
    }

    /** No loading or block changes. The two sides of the fire are reserved by ChapterSeats. */
    boolean assemble() {
        if (!current() || CampCompanion.teaching(level)) return false;
        if (atCamp()) { touch(); return true; }
        if (live() && !distant(level.getGameTime())) return false;
        touch();
        if (level.getGameTime() < retry) return false;
        retry = level.getGameTime() + 20;
        discard();
        if (level.getEntity(erisId) != null || level.getEntity(guardId) != null) return false;
        var girl = ModContent.ROA_ERIS.get().create(level);
        var man = ModContent.RUIJERD.get().create(level);
        if (girl == null || man == null) return false;
        girl.grow();
        girl.setUUID(erisId);
        man.setUUID(guardId);
        var left = flank(girl, -1);
        var right = flank(man, 1);
        if (left == null || right == null) return false;
        face(girl, left, -64);
        face(man, right, 64);
        girl.campPose(awake ? CampPose.STAND : CampPose.ASLEEP);
        man.campPose(CampPose.SITTING);
        if (!level.addFreshEntity(girl)) return false;
        eris = girl;
        if (!level.addFreshEntity(man)) { discard(); return false; }
        guard = man;
        if (!live()) { discard(); return false; }
        // Only a new pair opens this window for bystanders. The periodic prepare()
        // of an already assembled camp must never renew it.
        for (var viewer : level.players()) watch(viewer);
        return true;
    }

    private boolean nearby(ServerPlayer p) {
        return p.serverLevel() == level && !p.isFakePlayer() && !p.isRemoved() && p.isAlive()
                && p.connection != null && p.connection.player == p && !p.hasDisconnected()
                && p.connection.isAcceptingMessages() && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p
                && centre.closerToCenterThan(p.position(), 24);
    }

    private boolean paired(ServerPlayer p) {
        var chunks = level.getChunkSource().chunkMap;
        return chunks.getPlayersWatching(eris).contains(p) && chunks.getPlayersWatching(guard).contains(p);
    }

    void watch(ServerPlayer p) {
        if (nearby(p) && !paired(p)) arrivals.putIfAbsent(p, new Watch(p.connection, level.getGameTime()));
    }

    boolean awaiting(ServerPlayer p, long now) {
        var watch = arrivals.get(p);
        return watch != null && watch.connection() == p.connection && now >= watch.since()
                && now - watch.since() < WATCH_TICKS && nearby(p) && atCamp() && !paired(p);
    }

    private boolean sent(ServerPlayer p, Mob actor) {
        var pos = actor.chunkPosition();
        return p.getChunkTrackingView().contains(pos) && !p.connection.chunkSender.isPending(pos.toLong())
                && level.getChunkSource().chunkMap.getChunkToSend(pos.toLong()) != null;
    }

    private void pairArrivals(long now) {
        if (arrivals.isEmpty()) return;
        for (var viewer : List.copyOf(arrivals.keySet())) {
            if (!awaiting(viewer, now)) {
                arrivals.remove(viewer);
            } else if (sent(viewer, eris) && sent(viewer, guard)) {
                // A position heartbeat would do this later. Refresh native tracking only
                // after both chunk batches have been queued, without moving the viewer.
                level.getChunkSource().move(viewer);
                if (live() && paired(viewer)) arrivals.remove(viewer);
            }
        }
    }

    private @Nullable BlockPos flank(Mob actor, int side) {
        for (int z : new int[]{0, -1, -2}) for (int x : new int[]{2, 3}) {
            var at = hearth().offset(x * side, 0, z);
            if (clear(level, actor, at, true)) return at;
        }
        return null;
    }

    static boolean clear(ServerLevel world, Mob actor, BlockPos feet, boolean wide) {
        var at = feet.getBottomCenter();
        double radius = wide ? 1.36 : .43;
        var box = new AABB(at.x - radius, at.y, at.z - radius, at.x + radius,
                at.y + (actor instanceof RuijerdActor ? 2.07 : 1.78), at.z + radius);
        if (!world.isInWorldBounds(feet) || !world.getWorldBorder().isWithinBounds(box)
                || !NpcLoadedChunks.ready(world, box) || !world.isPositionEntityTicking(feet)) return false;
        for (var base : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                BlockPos.containing(box.maxX, box.minY, box.maxZ))) {
            if (!SceneSite.safeGround(world, base) || !world.getFluidState(base.below()).isEmpty()) return false;
        }
        return !world.containsAnyLiquid(box) && world.noCollision(actor, box)
                && world.getEntities(actor, box, e -> e.isAlive() && !e.isSpectator()
                    && (e instanceof net.minecraft.world.entity.LivingEntity || e.blocksBuilding)).isEmpty();
    }

    static void face(Mob actor, BlockPos at, float yaw) {
        SceneSite.place(actor, at);
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setYBodyRot(yaw);
        actor.yBodyRotO = actor.yHeadRotO = actor.yRotO = yaw;
        actor.setXRot(0);
    }

    boolean standable() {
        return live() && clear(level, guard, guard.blockPosition(), false)
                && clear(level, eris, eris.blockPosition(), false);
    }

    boolean awaken() throws IOException {
        if (!live() || !clear(level, eris, eris.blockPosition(), false)) return false;
        if (!awake) {
            memory.awaken(level);
            awake = true;
            eris.campPose(CampPose.WAKING);
        }
        return true;
    }

    boolean rise() {
        if (!live() || !awake) return false;
        if (guard.campPose() == CampPose.SITTING) {
            if (!standable()) return false;
            guard.campPose(CampPose.RISING);
        }
        return true;
    }

    void tick(long now) {
        pairArrivals(now);
        if (!live()) return;
        if (eris.campPose() == CampPose.WAKING && now - eris.campPoseSince() >= CampPose.BLEND_TICKS)
            eris.campPose(CampPose.STAND);
        if (guard.campPose() == CampPose.RISING && now - guard.campPoseSince() >= CampPose.BLEND_TICKS)
            guard.campPose(CampPose.STAND);
        if (eris.campPose().fixed()) hold(eris, -64);
        if (guard.campPose().fixed()) hold(guard, 64);
    }

    private static void hold(Mob actor, float yaw) {
        actor.getNavigation().stop();
        actor.setYBodyRot(yaw);
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot(0);
        actor.setDeltaMovement(0, Math.min(0, actor.getDeltaMovement().y), 0);
    }

    void stopMoving() {
        if (!live()) return;
        for (Mob actor : List.of(guard, eris)) actor.getNavigation().stop();
        if (guard.campPose() == CampPose.WALK) guard.campPose(CampPose.STAND);
        if (eris.campPose() == CampPose.WALK) eris.campPose(CampPose.STAND);
    }

    /** The village takes both live references or neither. Never discard an accepted actor. */
    boolean handOff(ServerPlayer owner) {
        if (!live() || !MigurdVisit.takeEscort(owner, guard, eris)) return false;
        arrivals.clear();
        guard = null;
        eris = null;
        return true;
    }

    void discard() {
        arrivals.clear();
        // A hidden entity leaves the visible lookup before its UUID is released.
        // Only these original, successfully admitted bodies are ours. handOff clears both.
        var girl = eris;
        var man = guard;
        eris = null;
        guard = null;
        if (girl != null && girl.isEris() && !girl.inCoach() && girl.campTraveller())
            release(level, girl, erisId);
        if (man != null) release(level, man, guardId);
    }

    static void release(ServerLevel level, Mob actor, UUID expected) {
        if (actor.level() == level && !actor.isRemoved() && !actor.shouldBeSaved()
                && expected.equals(actor.getUUID())) actor.discard();
    }
}
