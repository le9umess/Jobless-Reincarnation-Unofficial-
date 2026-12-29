package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Physical companions only. The journey director owns membership, interactions and milestones. */
public final class JourneyParty implements AutoCloseable {
    private static final int STUCK = 140;
    private static final int YIELD_TICKS = 200;
    private static final long UNWARNED = Long.MIN_VALUE;
    private final ServerLevel level;
    private final UUID world;
    private final UUID guideId;
    private final UUID erisId;
    private @Nullable Walker man, girl;
    private @Nullable ServerPlayer leader, stationLeader;
    private long followUntil, spawnAfter;
    private boolean seated;
    // On a real village handoff the two actors already occupy opposite sides of the trail.
    private boolean alignWithGate;
    private int guideSide = -1;
    private @Nullable BlockPos campFire;
    private boolean closed;

    public JourneyParty(ServerLevel level) {
        this.level = level;
        world = DemonWorlds.identity(level).orElseThrow(() -> new IllegalStateException("No open journey"));
        guideId = FirstFireParty.identity(world);
        erisId = CampCompanion.identity(world);
    }

    private boolean current() {
        return !closed && level.getServer().isSameThread() && DemonWorlds.identity(level).filter(world::equals).isPresent()
                && !CampCompanion.teaching(level);
    }

    private boolean attached(@Nullable Walker walker, UUID id) {
        if (walker == null) return false;
        Mob mob = walker.mob;
        return mob.level() == level && mob.isAlive() && !mob.isRemoved() && !mob.isPassenger()
                && id.equals(mob.getUUID()) && level.getEntity(id) == mob;
    }

    private boolean live() {
        return attached(man, guideId) && attached(girl, erisId) && girl.mob instanceof RoaActor eris
                && eris.campTraveller() && !eris.inCoach();
    }

    public @Nullable Mob guide() { return current() && live() ? man.mob : null; }
    public @Nullable RoaActor eris() { return current() && live() ? (RoaActor) girl.mob : null; }
    public boolean owns(Entity e) { return current() && live() && (man.mob == e || girl.mob == e); }

    private boolean present(ServerPlayer p) {
        return p.level() == level && p.connection != null && p.connection.player == p && !p.hasDisconnected()
                && RoaStory.eligible(p) && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p;
    }

    /** Called only with the pair relinquished by MigurdVisit.takeForRoad. Never look up
     * replacement bodies by name or adopt a nearby actor that was not handed over. */
    boolean take(Mob guide, RoaActor eris) {
        if (closed || !level.getServer().isSameThread() || man != null || girl != null) return false;
        boolean ok = false;
        try {
            if (!current() || !(guide instanceof RuijerdActor) || eris == null || !eris.campTraveller()
                    || eris.inCoach() || !canTake(guide, guideId) || !canTake(eris, erisId)) return false;
            man = new Walker(guide);
            girl = new Walker(eris);
            alignWithGate = true;
            pause();
            ((RuijerdActor) guide).campPose(CampPose.STAND);
            ok = true;
            return true;
        } finally {
            if (!ok) {
                man = girl = null;
                // take() accepts only the original objects relinquished by releaseForRoad.
                // stopTracking has already cleared isAddedToLevel() on a hidden section.
                if (guide instanceof RuijerdActor) release(guide, guideId);
                if (eris != null && eris.isEris() && !eris.inCoach() && eris.campTraveller()) release(eris, erisId);
            }
        }
    }

    // A hidden chunk loses the visible UUID lookup before it loses the original
    // section callback. Only release the already admitted, still owned reference.
    private void release(Mob mob, UUID id) {
        FirstFireParty.release(level, mob, id);
    }

    private boolean ownsBody(Mob mob, UUID id) {
        return mob.level() == level && id.equals(mob.getUUID()) && level.getEntity(id) == mob;
    }

    private boolean canTake(Mob mob, UUID id) {
        return ownsBody(mob, id) && mob.isAlive() && !mob.isRemoved() && !mob.isPassenger() && !mob.isVehicle()
                && !mob.shouldBeSaved() && level.isPositionEntityTicking(mob.blockPosition())
                && NpcLoadedChunks.ready(level, mob.getBoundingBox()) && !NpcDialogues.hasReader(mob);
    }

    /** Only consult after a failed fixed settle(). A long walk is not a failed placement. */
    boolean stalled(long now) {
        return man == null || girl == null || man.stalled(now) || girl.stalled(now);
    }

    /** Query after a failed fixed settle. The director must actually send the hint
     * before acknowledging it. A moving flank or a distant straggler is not a blocked seat. */
    @Nullable Mob blockedByOccupant(long now) {
        return blockedByOccupant(now, false);
    }

    @Nullable Mob blockedByOccupant(long now, boolean fireSeats) {
        if (!current() || !live()) return null;
        boolean guideBlocked = man.needsRoom(now,fireSeats);
        if (guideBlocked && man.alert == UNWARNED) return man.mob;
        if (girl.needsRoom(now,fireSeats)) return girl.mob;
        return guideBlocked ? man.mob : null;
    }

    /** A reminder cannot postpone an existing deadline or arm the other actor. */
    void alertedAt(Mob blocked, long now) {
        alertedAt(blocked,now,false);
    }

    void alertedAt(Mob blocked, long now, boolean fireSeats) {
        if (!current() || !live()) return;
        Walker who = man.mob == blocked ? man : girl.mob == blocked ? girl : null;
        if (who != null && who.alert == UNWARNED && who.needsRoom(now,fireSeats)) who.alert = now;
    }

    /** The general obstruction notice only covers delayed, stationary, non-occupant orders. */
    void alertedAt(long now) {
        if (!current() || !live()) return;
        if (man.alert == UNWARNED && man.stalled(now) && !man.occupantOnly(now)) man.alert = now;
        if (girl.alert == UNWARNED && girl.stalled(now) && !girl.occupantOnly(now)) girl.alert = now;
    }

    /** Follow a few steps behind, with the destination used only as a bearing, never a remote load request. */
    public void follow(ServerPlayer player, BlockPos destination) {
        if (!current() || !present(player)) return;
        if (man == null && (level.getEntity(guideId) != null || level.getEntity(erisId) != null)) return;
        var origin = player.blockPosition();
        Vec3 axis = destination.getBottomCenter().subtract(player.position()).multiply(1, 0, 1).normalize();
        if (axis.lengthSqr() < .5) axis = new Vec3(0, 0, 1);
        if (alignWithGate && man != null && girl != null) {
            var across = new Vec3(-axis.z, 0, axis.x);
            double side = man.mob.position().subtract(girl.mob.position()).dot(across);
            guideSide = side > 0 ? 1 : -1;
            alignWithGate = false;
        }
        var left = flank(player, origin, axis, guideSide, man);
        var right = flank(player, origin, axis, -guideSide, girl);
        if (left == null || right == null || left.equals(right)) {
            if (leader != null) pause();
            return;
        }
        if (!ensure(left, right)) return;
        stationLeader = null;
        leader = player;
        followUntil = level.getGameTime() + 20;
        clearFire();
        seated = false;
        man.order(left, null, true);
        girl.order(right, null, true);
    }

    private @Nullable BlockPos flank(ServerPlayer player, BlockPos origin, Vec3 axis, int sign, @Nullable Walker walker) {
        return flank(player, origin, axis, sign, walker, false);
    }

    private @Nullable BlockPos flank(ServerPlayer player, BlockPos origin, Vec3 axis, int sign,
                                     @Nullable Walker walker, boolean regroup) {
        var lateral = new Vec3(-axis.z, 0, axis.x).scale(sign);
        var ideal = BlockPos.containing(origin.getBottomCenter().add(lateral.scale(1.7)).subtract(axis.scale(2)));
        for (var at : BlockPos.withinManhattan(ideal, 2, 2, 2)) {
            var relative = at.getBottomCenter().subtract(origin.getBottomCenter());
            if (relative.dot(lateral) < .5 || relative.dot(axis) > 0 || !level.isPositionEntityTicking(at)) continue;
            if (!safe(walker == null ? null : walker.mob, at)) continue;
            // Avoid starting a new pair on the far side of a wall beside the road.
            if (regroup && (walker == null || at.getBottomCenter().subtract(player.position()).dot(axis) >= 0
                    || !walker.allowed(walker.mob.blockPosition(), at))) continue;
            if ((walker == null || regroup) && !corridor(player.position(), at.getBottomCenter())) continue;
            return at.immutable();
        }
        return null;
    }

    /** Fixed feet are exact, including the guide's screened cell below the pass. Never pick a substitute. */
    public boolean settle(BlockPos ruijerdFeet, BlockPos erisFeet, boolean sit) {
        return settle(ruijerdFeet, erisFeet, sit, null);
    }

    boolean settle(BlockPos ruijerdFeet, BlockPos erisFeet, boolean sit, @Nullable ServerPlayer owner) {
        return settle(ruijerdFeet, erisFeet, sit, owner, null);
    }

    boolean settle(BlockPos ruijerdFeet, BlockPos erisFeet, boolean sit, @Nullable ServerPlayer owner,
                   @Nullable BlockPos fire) {
        if (!current()) return false;
        leader = null;
        stationLeader = owner;
        if (ruijerdFeet.equals(erisFeet) || !ensure(ruijerdFeet, erisFeet)) {
            pause();
            return false;
        }
        if (!sit || fire == null || !ruijerdFeet.equals(man.target) || !erisFeet.equals(girl.target)) clearFire();
        seated = sit;
        campFire = sit && fire != null ? fire.immutable() : null;
        man.order(ruijerdFeet, sit ? null : erisFeet, false);
        girl.order(erisFeet, null, false);
        return settled();
    }

    private void faceFire(BlockPos fire) {
        ((RoaActor) girl.mob).faceHearth(true);
        man.face(fire.getX()+.5, fire.getZ()+.5);
        girl.face(fire.getX()+.5, fire.getZ()+.5);
    }

    private void clearFire() {
        campFire=null;
        if (girl != null && girl.mob instanceof RoaActor eris) eris.faceHearth(false);
    }

    private boolean settled() {
        if (!man.arrived() || !girl.arrived()) return false;
        if (seated && man.mob instanceof RuijerdActor guide) {
            if (campFire != null) faceFire(campFire);
            else if (guide.campPose() != CampPose.SITTING) {
                man.face(girl.mob);
                girl.face(man.mob);
            }
            if (guide.campPose() != CampPose.SITTING) guide.campPose(CampPose.SITTING);
        }
        return true;
    }

    private boolean ensure(BlockPos left, BlockPos right) {
        if (man != null || girl != null) return live();
        if (level.getGameTime() < spawnAfter || level.getEntity(guideId) != null || level.getEntity(erisId) != null) return false;
        var a = ModContent.RUIJERD.get().create(level);
        var b = ModContent.ROA_ERIS.get().create(level);
        if (a == null || b == null || a.shouldBeSaved() || b.shouldBeSaved()) return false;
        b.grow();
        b.campPose(CampPose.STAND);
        if (!safe(a, left) || !safe(b, right)) return false;
        a.setUUID(guideId);
        b.setUUID(erisId);
        FirstFireParty.face(a, left, 0);
        FirstFireParty.face(b, right, 0);
        boolean joinedA = false, joinedB = false, complete = false;
        spawnAfter = level.getGameTime() + 20; // Also guard against a re-entrant join callback.
        try {
            joinedA = level.addFreshEntity(a);
            if (!joinedA || closed || !safe(b, right)) return false;
            joinedB = level.addFreshEntity(b);
            if (!joinedB || closed) return false;
            man = new Walker(a);
            girl = new Walker(b);
            complete = live();
            return complete;
        } finally {
            if (!complete) {
                if (joinedA) release(a, guideId);
                if (joinedB) release(b, erisId);
                man = girl = null;
            }
        }
    }

    public boolean tick(Collection<ServerPlayer> audience) {
        return tickAt(audience, level.getGameTime());
    }

    boolean tickAt(Collection<ServerPlayer> audience, long now) {
        if (!level.getServer().isSameThread()) return false;
        if (!current() || audience.stream().noneMatch(this::present)
                || man != null && (!live() || !level.isPositionEntityTicking(man.mob.blockPosition())
                        || !level.isPositionEntityTicking(girl.mob.blockPosition()))) {
            close();
            return false;
        }
        if (man == null) return true;
        if (leader != null && (now > followUntil || !audience.contains(leader) || !present(leader))) pause();
        if (NpcDialogues.hasReader(man.mob) || NpcDialogues.hasReader(girl.mob)) {
            man.waitHere(now);
            girl.waitHere(now);
            return true;
        }
        ServerPlayer owner = leader != null ? leader : stationLeader;
        if (owner == null || !audience.contains(owner) || !present(owner)) {
            owner = audience.stream().filter(this::present).findFirst().orElseThrow();
            stationLeader = owner;
        }
        man.tick(now, audience, owner);
        girl.tick(now, audience, owner);
        if (seated) settled();
        return true;
    }

    private void pause() {
        leader = stationLeader = null;
        clearFire();
        seated = false;
        if (man != null) man.cancel();
        if (girl != null) girl.cancel();
    }

    /** Transfer both exact references once. Do not check hasReader here: the final
     * confirmed pass answer is still on NpcDialogues.answer's stack. */
    record Departure(ServerLevel level, UUID world, RuijerdActor guide, RoaActor eris) {}

    @Nullable Departure detachForReturn() {
        if (!level.getServer().isSameThread()) return null;
        if (!current() || !live() || !(man.mob instanceof RuijerdActor guide)
                || man.mob.isVehicle() || girl.mob.isVehicle()) {
            close();
            return null;
        }
        pause();
        var pair = new Departure(level, world, guide, (RoaActor) girl.mob);
        man = girl = null;
        closed = true;
        return pair;
    }

    /** In addition to the current collision box, reserve clearance for a seated guide to stand up. */
    private boolean safe(@Nullable Mob mob, BlockPos at) {
        return safe(level, mob, at);
    }

    static boolean safe(ServerLevel level, @Nullable Mob mob, BlockPos at) {
        var box = body(at.getBottomCenter());
        return soundFloor(level, at, box) && level.noCollision(mob, box)
                && level.getEntities(mob, box, e -> e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }

    /** A safe destination may be reserved while occupied. Never use this to move or spawn an actor. */
    static boolean occupiedSeat(ServerLevel level, @Nullable Mob mob, BlockPos at) {
        var box = body(at.getBottomCenter());
        if (!soundFloor(level,at,box) || level.getBlockCollisions(mob,box).iterator().hasNext()) return false;
        boolean visitor = false;
        for (var e : level.getEntities(mob,box,e -> e.isAlive() && !e.isSpectator()
                && (e instanceof LivingEntity || e.blocksBuilding || e.isPickable() || e.canBeCollidedWith()))) {
            if (!(e instanceof Player || e instanceof Mob) || e.isPassenger() || e.isVehicle()) return false;
            visitor = true;
        }
        return visitor;
    }

    private static boolean soundFloor(ServerLevel level, BlockPos at, AABB box) {
        return level.isInWorldBounds(at) && level.getWorldBorder().isWithinBounds(box)
                && level.isPositionEntityTicking(at) && NpcLoadedChunks.ready(level, box)
                && !level.getBlockState(at.below()).hasBlockEntity() && level.getFluidState(at.below()).isEmpty()
                && SceneSite.safeGround(level, at) && !level.containsAnyLiquid(box);
    }

    private static AABB body(Vec3 feet) {
        return new AABB(feet.x - .42, feet.y, feet.z - .42, feet.x + .42, feet.y + 1.99, feet.z + .42);
    }

    private enum Lane { CLEAR, OCCUPIED, CLOSED }

    private boolean corridor(Vec3 from, Vec3 to) {
        return corridor(from, to, null) == Lane.CLEAR;
    }

    /** A soft result is tentative until every span of this entire route has passed.
     * A person in front of a wall must never hide the wall. */
    private Lane corridor(Vec3 from, Vec3 to, @Nullable Mob correcting) {
        double distance = from.distanceTo(to);
        if (distance > 64 || !NpcLoadedChunks.ready(level, body(from).minmax(body(to)))) return Lane.CLOSED;
        int steps = Math.max(1, (int) Math.ceil(distance * 2));
        var previous = body(from);
        Lane lane = Lane.CLEAR;
        for (int i = 1; i <= steps; i++) {
            var next = body(from.lerp(to, (double) i / steps));
            lane = span(previous.minmax(next), correcting, lane);
            if (lane == Lane.CLOSED) break;
            previous = next;
        }
        return lane;
    }

    /** Caller checked the full swept rectangle with NpcLoadedChunks before any block access. */
    private Lane span(AABB box, @Nullable Mob correcting, Lane lane) {
        if (lane == Lane.CLOSED) return lane;
        if (correcting != null) {
            var min = BlockPos.containing(box.minX, box.minY, box.minZ);
            var max = BlockPos.containing(box.maxX, box.minY, box.maxZ);
            for (var cell : BlockPos.betweenClosed(min, max)) if (!level.isPositionEntityTicking(cell)) return Lane.CLOSED;
        }
        if (level.getBlockCollisions(correcting, box).iterator().hasNext() || level.containsAnyLiquid(box))
            return Lane.CLOSED;
        if (correcting != null) {
            for (var e : level.getEntities(correcting, box, e -> e.isAlive() && !e.isSpectator()
                    && (e instanceof LivingEntity || e.blocksBuilding || e.isPickable() || e.canBeCollidedWith()))) {
                // Never waive vehicles, riders, armour stands or pickable non-living obstacles.
                if (!(e instanceof Player || e instanceof Mob) || e.isPassenger() || e.isVehicle()) return Lane.CLOSED;
                lane = Lane.OCCUPIED;
            }
        }
        return lane;
    }

    private final class Walker {
        final Mob mob;
        @Nullable BlockPos target, forward;
        @Nullable Path path;
        long retry, progress, regroupAt, walkedAt;
        long alert = UNWARNED, visibleSince = UNWARNED;
        boolean rallied;
        double best;
        Vec3 sample;
        boolean following;

        Walker(Mob mob) {
            this.mob = mob;
            sample = mob.position();
        }

        void order(BlockPos at, @Nullable BlockPos ahead, boolean follow) {
            if (at.equals(target) && Objects.equals(ahead, forward) && follow == following) return;
            if (follow && following && !mob.onGround()) return;
            alert = UNWARNED;
            if (target == null || follow != following || !follow && !at.equals(target)) {
                visibleSince = UNWARNED;
                rallied = false;
                brake();
                sample = mob.position();
                progress = walkedAt = level.getGameTime();
                best = mob.position().distanceTo(at.getBottomCenter());
            }
            // Regular updates from a moving leader must not restart a stalled actor's clock.
            following = follow;
            target = at.immutable();
            forward = ahead == null ? null : ahead.immutable();
            path = null;
            retry = 0;
            if (!seated && !acting()) pose(CampPose.STAND);
        }

        boolean acting() { return mob instanceof RoaActor a && a.demonstrating(); }

        void pose(CampPose pose) {
            if (mob instanceof RuijerdActor a) a.campPose(pose);
            else ((RoaActor) mob).campPose(pose);
        }

        void face(Mob other) {
            face(other.getX(),other.getZ());
        }

        void face(double x, double z) {
            if (acting()) return;
            float yaw = (float) Math.toDegrees(Math.atan2(mob.getX() - x, z - mob.getZ()));
            mob.setYRot(yaw);
            mob.setYBodyRot(yaw);
            mob.setYHeadRot(yaw);
        }

        void brake() {
            if (acting()) return;
            mob.getNavigation().stop();
            if (mob.getMoveControl().hasWanted())
                mob.getMoveControl().setWantedPosition(mob.getX(), mob.getY(), mob.getZ(), 0);
            mob.setDeltaMovement(0, mob.getDeltaMovement().y, 0);
            if (!(mob instanceof RuijerdActor a && a.campPose() == CampPose.SITTING)) pose(CampPose.STAND);
        }

        void waitHere(long now) {
            alert = visibleSince = UNWARNED;
            brake();
            path = null;
            sample = mob.position();
            progress = now;
        }

        void cancel() {
            alert = visibleSince = UNWARNED;
            target = forward = null;
            path = null;
            brake();
        }

        boolean arrived() {
            if (target == null || !mob.onGround() || !mob.blockPosition().equals(target)
                    || mob.position().distanceToSqr(target.getBottomCenter()) >= 1.0e-6) return false;
            // The actor already occupies these feet. A passing player cannot evict it.
            // Choosing, approaching, and correcting to a seat still use the stricter safe().
            var box = body(target.getBottomCenter());
            return soundFloor(level,target,box) && !level.getBlockCollisions(mob,box).iterator().hasNext();
        }

        private boolean waitingForView(long now) {
            return visibleSince != UNWARNED && now >= visibleSince && now - visibleSince < 100;
        }

        boolean stalled(long now) {
            if (target == null || following || acting() || arrived() || waitingForView(now)
                    || !mob.onGround() || mob.isVehicle() || NpcDialogues.hasReader(mob)) return false;
            return !safe(mob, target) || now - Math.max(progress, walkedAt) >= 180;
        }

        boolean needsRoom(long now, boolean fireSeats) {
            // A fire can block the straight line to the opposite seat. Test the seat itself as well.
            return (fireSeats && campFire != null && stalled(now) && occupiedSeat(level, mob, target))
                    || occupantOnly(now);
        }

        boolean occupantOnly(long now) {
            if (!stalled(now)) return false;
            Vec3 goal = target.getBottomCenter();
            if (!soundFloor(level, target, body(goal))) return false;
            return regroupLane(goal) == Lane.OCCUPIED;
        }

        // A fixed order that was very far away first brings the same body back to
        // its escort. Do not repeatedly recall it as it walks from there to cover.
        private boolean catchUp(long now, ServerPlayer owner, double distance) {
            double gap = mob.distanceToSqr(owner);
            boolean far = following ? gap > 32 * 32 || gap >= 8 * 8 && now - Math.max(progress, walkedAt) >= STUCK
                    : !rallied && distance > 32 && gap >= 8 * 8;
            if (!far || mob.isVehicle() || !mob.onGround()) {
                visibleSince = UNWARNED;
                return false;
            }
            if (visibleSince == UNWARNED || now < visibleSince) visibleSince = now;
            // Prefer leaving the player's view. No sight query over a cold or distant route.
            if (waitingForView(now) && owner.getViewVector(1).dot(mob.getEyePosition()
                    .subtract(owner.getEyePosition())) > 0) return false;
            if (now < regroupAt) return false;
            regroupAt = now + 10;
            Vec3 axis = Vec3.directionFromRotation(0, owner.getYRot());
            int side = this == man ? guideSide : -guideSide;
            var feet = flank(owner, owner.blockPosition(), axis, side, this, true);
            if (feet == null) feet = flank(owner, owner.blockPosition(), axis, -side, this, true);
            // An owner beyond the cover plane may have no legal flank. Retry, but
            // do not suppress a fixed-stop notice forever in that case.
            if (feet == null) return false;
            FirstFireParty.face(mob, feet, mob.getYRot());
            waitHere(now);
            rallied = !following;
            best = mob.position().distanceTo(target.getBottomCenter());
            return true;
        }

        void tick(long now, Collection<ServerPlayer> audience, ServerPlayer owner) {
            if (target == null) return;
            if (acting()) {
                waitHere(now);
                return;
            }
            Vec3 goal = target.getBottomCenter();
            double distance = mob.position().distanceTo(goal);
            if (following ? mob.position().distanceToSqr(sample) >= 1 : distance < best - .35) {
                alert = UNWARNED;
                best = distance;
                sample = mob.position();
                progress = now;
            }
            // A detour may increase range. Respect actual steps for both warnings and
            // regrouping so a moving actor never snaps to the goal mid-detour.
            if (mob.position().distanceToSqr(sample) >= .25 * .25) {
                alert = UNWARNED;
                sample = mob.position();
                walkedAt = now;
            }
            if (alert != UNWARNED && (now < alert || !mob.onGround() || mob.isVehicle())) alert = UNWARNED;
            if (catchUp(now, owner, distance)) return;
            boolean available = safe(mob, target);
            if (available && mob.onGround() && mob.blockPosition().equals(target)
                    && distance <= .45) {
                if (distance >= .001) {
                    // Only centre within this supported cell. SceneSite.place clears velocity,
                    // but vanilla needs the existing downward motion to detect the floor next tick.
                    double down = Math.min(0, mob.getDeltaMovement().y);
                    FirstFireParty.face(mob, target, mob.getYRot());
                    mob.setDeltaMovement(0, down, 0);
                }
                waitHere(now);
                return;
            }
            if (!available) {
                // Never waive the destination itself, even after a full warning.
                brake();
                path = null;
                return;
            }
            boolean due = alert != UNWARNED && now - alert >= YIELD_TICKS;
            if (!following && !waitingForView(now) && !mob.isVehicle() && mob.onGround()
                    && now - Math.max(progress,walkedAt) >= STUCK && (now >= regroupAt || due)) {
                regroupAt = now + 10;
                // The 140-tick shortcut never crosses an occupied or solid lane.
                // After the actual notice + 200 ticks, only the safe fixed seat matters.
                if (allowed(mob.blockPosition(), target)
                        && (due || (distance <= 32 && regroupLane(goal) == Lane.CLEAR))) {
                    FirstFireParty.face(mob, target, mob.getYRot());
                    waitHere(now);
                    var notice = Component.translatable("message.jobless_reincarnation.migurd.npc_unstuck_tp",
                            mob.getName(), target.getX(), target.getY(), target.getZ());
                    for (var viewer : audience) if (present(viewer)) viewer.sendSystemMessage(notice);
                    return;
                }
            }
            if (path == null || path.isDone()) {
                // A short level step does not need the full navigation halo around the village or pass.
                if (stride(distance)) return;
                if (now < retry) return;
                retry = now + 10;
                path = plan();
            }
            if (path == null) {
                brake();
                return;
            }
            // Keep only a local copy of the path. Vanilla navigation must not replan into a cold chunk.
            while (!path.isDone()) {
                int index = path.getNextNodeIndex();
                var step = path.getNodePos(index);
                double remaining = mob.position().distanceToSqr(step.getBottomCenter());
                if (remaining < .34 * .34) {
                    if (canTurn(path, index, step)) {
                        path.advance();
                        continue;
                    }
                    // Finish centring before turning. If still blocked there, replan
                    // instead of steering forever at the centre of the same block.
                    if (remaining < .07 * .07) {
                        path = null;
                        brake();
                        return;
                    }
                }
                if (!allowed(mob.blockPosition(), step) || !safe(mob, step)) {
                    path = null;
                    brake();
                    return;
                }
                walk(step, distance);
                return;
            }
        }

        /**
         * Keep the direct sweep first. On slopes trace the same bearing, never search around
         * a wall. Only safe() can authorize the terminal cell. Each diagonal includes both
         * corner columns in its swept box, even if the centre line touches only their edge.
         */
        private Lane regroupLane(Vec3 goal) {
            Vec3 from = mob.position();
            if (from.distanceToSqr(goal) > 64 * 64) return Lane.CLOSED;
            Lane straight = corridor(from, goal, mob);
            if (straight == Lane.CLEAR) return Lane.CLEAR;
            // Even a nominally clear line above a gap does not authorize passing a body.
            // Demand the original bounded, supported stair trace before waiving occupancy.
            Lane steps = Lane.CLEAR;
            var start = mob.blockPosition();
            int dx = target.getX() - start.getX(), dz = target.getZ() - start.getZ();
            int count = Math.max(Math.abs(dx), Math.abs(dz));
            if (count == 0 || count > 64 || !NpcLoadedChunks.ready(level,
                    body(from).minmax(body(goal)).inflate(.5, 0, .5))) return Lane.CLOSED;
            BlockPos previous = start;
            for (int i = 1; i <= count; i++) {
                double t = (double) i / count;
                var column = start.offset((int) Math.round(dx * t), 0, (int) Math.round(dz * t));
                if (!allowed(previous, column) || !level.isPositionEntityTicking(column)) return Lane.CLOSED;
                var next = i == count ? goal : surface(column, from.y);
                if (next == null) return Lane.CLOSED;
                steps = stepLane(from, next, steps);
                if (steps == Lane.CLOSED) return Lane.CLOSED;
                from = next;
                previous = column;
            }
            return straight == Lane.OCCUPIED ? Lane.OCCUPIED : steps;
        }

        /** Only the local walking surface within one block of the last foot, never a higher roof. */
        private @Nullable Vec3 surface(BlockPos column, double y) {
            int bottom = (int) Math.floor(y) - 2;
            for (int i = (int) Math.floor(y + .5); i >= bottom; --i) {
                var floor = new BlockPos(column.getX(), i, column.getZ());
                if (!level.isInWorldBounds(floor) || !level.isInWorldBounds(floor.above(2))) continue;
                var state = level.getBlockState(floor);
                if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) continue;
                double top = i + 1;
                if (state.getBlock() instanceof StairBlock || state.getBlock() instanceof SlabBlock) {
                    // A bottom stair lacks a full sturdy UP face. At its centre the traveller
                    // stands on the high tread. A bottom slab instead gives a half-block rise.
                    var shape = state.getCollisionShape(level, floor);
                    if (shape.isEmpty() || !level.getBlockState(floor.above()).isAir()
                            || !level.getBlockState(floor.above(2)).isAir()) continue;
                    top = i + shape.max(Direction.Axis.Y);
                } else if (!SceneSite.safeGround(level, floor.above())) continue;
                if (Math.abs(top - y) <= 1) return new Vec3(floor.getX() + .5, top, floor.getZ() + .5);
            }
            return null;
        }

        private Lane stepLane(Vec3 from, Vec3 to, Lane lane) {
            if (Math.abs(to.y - from.y) > 1) return Lane.CLOSED;
            // Rise on the lower column before crossing up, or cross high before stepping down.
            double high = Math.max(from.y, to.y);
            AABB a = body(new Vec3(from.x, high, from.z)), b = body(new Vec3(to.x, high, to.z));
            if (from.y != high) lane = span(body(from).minmax(a), mob, lane);
            lane = span(a.minmax(b), mob, lane);
            return to.y == high ? lane : span(b.minmax(body(to)), mob, lane);
        }

        private void walk(BlockPos step, double distance) {
            pose(CampPose.WALK);
            double speed = following && distance > 7 ? 1.28 : 1.05;
            mob.getMoveControl().setWantedPosition(step.getX() + .5, step.getY(), step.getZ() + .5, speed);
        }

        private boolean stride(double distance) {
            var from = mob.blockPosition();
            if (!mob.onGround() || mob.getY() != target.getY()) return false;
            int dx = target.getX() - from.getX(), dz = target.getZ() - from.getZ();
            int x = 2 * Math.abs(dx) >= Math.abs(dz) ? Integer.signum(dx) : 0;
            int z = 2 * Math.abs(dz) >= Math.abs(dx) ? Integer.signum(dz) : 0;
            var step = from.offset(x, 0, z);
            // The next cell may be vacant while the visitor overlaps the diagonal into it.
            if (!allowed(from, step) || !safe(mob, step)
                    || corridor(mob.position(), step.getBottomCenter(), following ? null : mob) != Lane.CLEAR)
                return false;
            if (x != 0 && z != 0 && (!safe(mob, from.offset(x, 0, 0)) || !safe(mob, from.offset(0, 0, z)))) return false;
            walk(step, distance);
            return true;
        }

        private boolean allowed(BlockPos previous, BlockPos step) {
            if (forward == null) return true;
            long dx = forward.getX() - (long) target.getX(), dz = forward.getZ() - (long) target.getZ();
            if (dx * dx + dz * dz < 36) return true;
            // A turn towards the pass may not take a shortcut past the guide's stop.
            long next = (step.getX() - (long) target.getX()) * dx + (step.getZ() - (long) target.getZ()) * dz;
            if (next <= 0 || previous.equals(step)) return true;
            // If a new order caught him past that plane, allow only movement back towards it.
            return next < (previous.getX() - (long) target.getX()) * dx + (previous.getZ() - (long) target.getZ()) * dz;
        }

        /** Keep the start node and finish a turn when the short cut would clip a person or the stove. */
        private boolean canTurn(Path route, int index, BlockPos step) {
            if (following || index + 1 == route.getNodeCount()) return true;
            var next = route.getNodePos(index + 1);
            return step.getY() != next.getY() || mob.getY() != step.getY()
                    || corridor(mob.position(), next.getBottomCenter(), mob) == Lane.CLEAR;
        }

        private @Nullable Path plan() {
            double radius = Math.ceil(mob.getAttributeValue(Attributes.FOLLOW_RANGE)) + 8;
            var from = mob.blockPosition();
            if (radius > 64 || !NpcLoadedChunks.ready(level, new AABB(from).inflate(radius, 0, radius))) return null;
            var route = mob.getNavigation().createPath(target, 0);
            if (route == null || route.isDone() || route.getNodeCount() > 80) return null;
            if (usable(route, from)) return route;
            if (following) return null;

            // Vanilla can route through a standing visitor. Retry once for a fixed order
            // inside the same warm region. The destination still has to be vacant in tick().
            var fire = campFire;
            var above = fire == null ? null : fire.above();
            int r = (int) radius;
            var region = new PathNavigationRegion(level, from.offset(-r, -r, -r), from.offset(r, r, r));
            var detour = new WalkNodeEvaluator() {
                @Override public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob walker) {
                    var cell = new BlockPos(x, y, z);
                    if (fire != null && (cell.equals(fire) || cell.equals(above))) return PathType.FENCE;
                    var type = super.getPathTypeOfMob(context, x, y, z, walker);
                    // OPEN is also used for headroom and the air above a drop.
                    if (type == PathType.OPEN || walker.getPathfindingMalus(type) < 0) return type;
                    return safe(walker, cell) ? type : PathType.FENCE;
                }

                @Override public int getNeighbors(Node[] out, Node node) {
                    int count = super.getNeighbors(out, node);
                    // A diagonal past a low shoulder can win every search and then
                    // invalidate the whole path in usable(). Reject just that edge
                    // while another way around it is still available.
                    var previous = node.asBlockPos();
                    int kept = 0;
                    for (int i = 0; i < count; i++) {
                        var step = out[i].asBlockPos();
                        if (allowed(previous, step) && clearCorner(previous, step)) out[kept++] = out[i];
                    }
                    return kept;
                }
            };
            detour.setCanPassDoors(true);
            float reach = (float) mob.getAttributeValue(Attributes.FOLLOW_RANGE);
            var around = new PathFinder(detour, (int) (reach * 16)).findPath(region, mob, Set.of(target), reach, 0, 1);
            if (around == null || around.isDone() || around.getNodeCount() > 80) return null;
            return usable(around, from) ? around : null;
        }

        private boolean clearCorner(BlockPos from, BlockPos step) {
            if (from.getY() != step.getY()) return true;
            int dx = step.getX() - from.getX(), dz = step.getZ() - from.getZ();
            return dx == 0 || dz == 0 || safe(mob, from.offset(dx, 0, 0)) && safe(mob, from.offset(0, 0, dz));
        }

        private boolean usable(Path route, BlockPos from) {
            BlockPos previous = from;
            for (int i = route.getNextNodeIndex(); i < route.getNodeCount(); i++) {
                var cell = route.getNodePos(i);
                if (!walkableRise(previous, cell) || !allowed(previous, cell) || !safe(mob, cell)) return false;
                if (!following && !clearCorner(previous, cell)) return false;
                previous = cell;
            }
            return previous.equals(target) || previous.distSqr(target) < from.distSqr(target) - 1;
        }
    }

    static boolean walkableRise(BlockPos from, BlockPos to) {
        int dy = to.getY() - from.getY();
        return dy >= -3 && dy <= 1;
    }

    private void discard() {
        if (man != null) release(man.mob, guideId);
        if (girl != null) release(girl.mob, erisId);
        man = girl = null;
    }

    @Override public void close() {
        if (closed || !level.getServer().isSameThread()) return;
        closed = true;
        discard();
        leader = stationLeader = null;
    }
}
