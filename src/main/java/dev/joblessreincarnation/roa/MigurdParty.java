package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** One server-thread cast per village session. The director owns admission, dialogue and progress. */
public final class MigurdParty implements AutoCloseable {
    public enum Role { RUIJERD, ERIS, GATEKEEPER, CHIEF, MOTHER, GIRL }

    public record Outgoing(Mob guide, RoaActor eris) {}

    private static final int STUCK = 140;
    private static final int NOD = 16;
    private static final float NOD_DEGREES = 6;
    private final ServerLevel level;
    private final UUID world;
    private AABB village;
    private BlockPos hearth;
    private MigurdMeeting.Plan plan;
    private final EnumMap<Role, Part> cast = new EnumMap<>(Role.class);
    private final EnumMap<Role, Long> retrySpawn = new EnumMap<>(Role.class);
    private boolean closed;

    public MigurdParty(ServerLevel level, MigurdMeeting.Plan plan) {
        this.level = level;
        world = DemonWorlds.identity(level).orElseThrow(() -> new IllegalStateException("No open story world"));
        revise(plan);
    }

    /** Rebind the hearth or its square fallback without replacing the gate or the travellers. */
    void revise(MigurdMeeting.Plan next) {
        plan = next;
        hearth = next.hearth().equals(next.meeting()) ? next.meeting() : next.hearth().north(2);
        var bounds = new AABB(next.meeting()).minmax(new AABB(next.gate())).minmax(new AABB(next.door()))
                .minmax(new AABB(next.hearth())).minmax(new AABB(next.gatekeeper())).inflate(8, 5, 8);
        village = village == null ? bounds : village.minmax(bounds);
    }

    // The cast still owns identities, independently of the registered body or display name.
    private static final class Bodies {
        static @Nullable Mob create(ServerLevel level, Role role) {
            Mob mob = switch (role) {
                case RUIJERD -> ModContent.RUIJERD.get().create(level);
                case ERIS -> ModContent.ROA_ERIS.get().create(level);
                case GATEKEEPER -> ModContent.ROWIN_MIGURDIA.get().create(level);
                case CHIEF -> ModContent.ROKUS_MIGURDIA.get().create(level);
                case MOTHER -> ModContent.ROKARI_MIGURDIA.get().create(level);
                case GIRL -> ModContent.MIGURD_VILLAGER_GIRL.get().create(level);
            };
            if (role == Role.ERIS && mob instanceof RoaActor eris) {
                eris.grow();
                eris.campPose(CampPose.STAND);
            }
            return mob;
        }

        static void pose(Part part, CampPose pose) {
            if (part.role == Role.RUIJERD && part.mob instanceof RuijerdActor guide) guide.campPose(pose);
            if (part.role == Role.ERIS && part.mob instanceof RoaActor eris) {
                eris.faceHearth(pose == CampPose.SITTING);
                eris.campPose(pose == CampPose.SITTING ? CampPose.STAND : pose);
            }
            if (part.mob instanceof MigurdActor person) person.walking(pose == CampPose.WALK);
        }
    }

    private static final class Part {
        final Role role;
        final Mob mob;
        final UUID id;
        BlockPos requested;
        BlockPos goal;
        boolean walking, entering;
        long progress, retry;
        double best;
        long nodUntil;
        boolean greeted;

        Part(Role role, Mob mob, BlockPos requested, BlockPos goal) {
            this.role = role;
            this.mob = mob;
            id = mob.getUUID();
            this.requested = requested.immutable();
            this.goal = goal;
        }

        boolean atGoal() {
            return mob.onGround() && mob.position().distanceToSqr(goal.getBottomCenter()) <= .65 * .65;
        }

        void stop() {
            mob.getNavigation().stop();
            Bodies.pose(this, CampPose.STAND);
            endNod();
        }

        void endNod() {
            if (nodUntil == 0) return;
            nodUntil = 0;
            mob.setXRot(0);
            if (mob instanceof MigurdActor person) person.nodding(false);
        }
    }

    private boolean current() {
        return !closed && level.getServer().isSameThread() && DemonWorlds.identity(level).filter(world::equals).isPresent();
    }

    private boolean attached(Part part) { return attached(part.mob, part.id); }

    private boolean attached(Mob mob, UUID id) {
        return mob.level() == level && !mob.isRemoved() && mob.isAlive() && !mob.isPassenger()
                && mob.getUUID().equals(id) && level.getEntity(id) == mob;
    }

    private UUID identity(Role role) {
        // The camp must release the two existing leases first. Never adopt or discard another scene's actors.
        return switch (role) {
            case RUIJERD -> FirstFireParty.identity(world);
            case ERIS -> CampCompanion.identity(world);
            default -> UUID.nameUUIDFromBytes(("jobless_reincarnation:migurd/v1/" + world + "/" + role.name())
                    .getBytes(StandardCharsets.UTF_8));
        };
    }

    public @Nullable Mob actor(Role role) {
        Part part = cast.get(role);
        return part != null && current() && attached(part) ? part.mob : null;
    }

    public @Nullable Role roleOf(Entity entity) {
        for (var part : cast.values()) {
            if (part.mob == entity && actor(part.role) == entity) return part.role;
        }
        return null;
    }

    private boolean local(BlockPos pos) {
        return village.contains(pos.getCenter());
    }

    private @Nullable BlockPos landing(Mob mob, BlockPos requested) {
        BlockPos actual;
        if (mob instanceof MigurdActor villager && villager.person() == MigurdActor.Person.GIRL
                && requested.equals(plan.girl())) {
            actual = MigurdMeeting.safeGirl(level, plan, mob, this::girlSpace);
        } else if (requested.equals(plan.gatekeeper()) && mob instanceof MigurdActor villager
                && villager.person() == MigurdActor.Person.ROWIN) {
            actual = MigurdMeeting.safeGatekeeper(level, plan, mob);
        } else actual = MigurdMeeting.safe(level, requested, mob);
        return actual != null && local(actual) ? actual : null;
    }

    private boolean girlSpace(BlockPos feet) {
        for (var other : cast.values()) {
            if (other.role == Role.GIRL) continue;
            if (other.goal.distSqr(feet) < 4 || other.mob.position().distanceToSqr(feet.getBottomCenter()) < 4)
                return false;
        }
        return true;
    }

    /** Repeating a show never moves a live actor. A failed spawn cannot replace an existing lease. */
    public boolean show(Role role, BlockPos at, Component name) {
        // A lesson leases the travellers only. Local hosts can still serve returning visitors.
        if (!current() || !local(at) || (role == Role.RUIJERD || role == Role.ERIS)
                && CampCompanion.teaching(level)) return false;
        if (cast.containsKey(role)) return actor(role) != null;
        if (level.getGameTime() < retrySpawn.getOrDefault(role, Long.MIN_VALUE)) return false;
        var id = identity(role);
        if (level.getEntity(id) != null) return false;
        Mob mob = Bodies.create(level, role);
        if (mob == null || mob.shouldBeSaved()) return false;
        var feet = landing(mob, at);
        if (feet == null) return false;
        mob.setUUID(id);
        mob.setCustomName(name.copy());
        mob.setCustomNameVisible(true);
        FirstFireParty.face(mob, feet, 0);
        var part = new Part(role, mob, at, feet);
        // Also guard against a reentrant request during the spawn event. A vetoed
        // object never enters this director's cast and cannot be released by it.
        retrySpawn.put(role, level.getGameTime() + 20);
        if (!level.addFreshEntity(mob)) return false;
        if (!current() || cast.containsKey(role) || !attached(part)) {
            FirstFireParty.release(level, mob, id);
            return false;
        }
        cast.put(role, part);
        retrySpawn.remove(role);
        return true;
    }

    /** Accept a destination. The caller must wait for settled(), not just a successful request. */
    public boolean move(Role role, BlockPos to) {
        var mob = actor(role);
        if (mob == null || !local(to)) return false;
        var part = cast.get(role);
        if (part.requested.equals(to) && (part.walking || part.atGoal())) return true;
        part.stop();
        part.requested = to.immutable();
        part.entering = approachingHouse(plan, mob.blockPosition(), to);
        part.goal = part.requested;
        part.progress = part.retry = level.getGameTime();
        part.best = Double.POSITIVE_INFINITY;
        part.walking = true;
        return true;
    }

    public boolean settled(Role role) {
        var part = cast.get(role);
        return actor(role) != null && !part.walking && part.atGoal();
    }

    boolean headingFor(Role role, BlockPos at) {
        var part = cast.get(role);
        return part != null && part.requested.equals(at) && actor(role) != null;
    }

    boolean settled(Role role, BlockPos at) {
        return headingFor(role,at) && settled(role);
    }

    public void face(Role role, BlockPos at) {
        Mob mob = actor(role);
        if (mob != null) face(mob, at.getX()+.5, at.getZ()+.5);
    }

    private static void face(Mob mob, double x, double z) {
        double dx = x - mob.getX(), dz = z - mob.getZ();
        if (dx * dx + dz * dz < .001) return;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
    }

    public void sit() {
        for (Part part : cast.values()) {
            if (part.role != Role.RUIJERD && part.role != Role.ERIS) continue;
            if (!settled(part.role) || !hearth.closerToCenterThan(part.mob.position(), 6)) continue;
            face(part.role, hearth);
            Bodies.pose(part, CampPose.SITTING);
        }
    }

    /** Both gestures are visual. They leave the guard's inventory and player rewards alone. */
    void gatePose(boolean calling, boolean offering) {
        if (actor(Role.GATEKEEPER) instanceof MigurdActor rowin) {
            rowin.calling(calling && settled(Role.GATEKEEPER));
            rowin.offering(offering);
        }
    }

    /** Silent, including when the player explicitly greets her a second time. */
    public void nod() {
        beginNod(level.getGameTime());
    }

    public void nod(ServerPlayer visitor) {
        if (!present(visitor) || !settled(Role.GIRL)) return;
        var girl = cast.get(Role.GIRL);
        if (sees(girl, visitor)) greet(girl, visitor, level.getGameTime());
    }

    private void beginNod(long now) {
        if (!settled(Role.GIRL) || !(actor(Role.GIRL) instanceof MigurdActor girl)) return;
        Part part = cast.get(Role.GIRL);
        part.greeted = true;
        if (part.nodUntil != 0) return;
        part.nodUntil = now + NOD;
        girl.setXRot(0);
        girl.nodding(true);
    }

    private boolean sees(Part girl, ServerPlayer visitor) {
        return NpcLoadedChunks.ready(level, girl.mob.getBoundingBox().minmax(visitor.getBoundingBox()))
                && girl.mob.hasLineOfSight(visitor);
    }

    private void greet(Part girl, ServerPlayer visitor, long now) {
        if (girl.nodUntil != 0) return;
        face(girl.mob, visitor.getX(), visitor.getZ());
        beginNod(now);
    }

    /** A single physical actor keeps the greeting direction throughout its short gesture. */
    private void attend(Part part, Collection<? extends ServerPlayer> audience,
                        BiPredicate<Role,ServerPlayer> speaking, long now) {
        if (part.nodUntil != 0) {
            if (now < part.nodUntil) {
                long elapsed = Math.max(0L, NOD - (part.nodUntil - now));
                part.mob.setXRot((float) (NOD_DEGREES * Math.sin(Math.PI * elapsed / NOD)));
                return;
            }
            part.endNod();
        }
        ServerPlayer nearest = null;
        double best = 36;
        boolean talking = false;
        for (var visitor : audience) {
            double d = part.mob.distanceToSqr(visitor);
            if (!present(visitor)) continue;
            boolean direct = part.role != Role.GIRL && speaking.test(part.role, visitor);
            if (!direct && (talking || d > 36)) continue;
            if (direct == talking && (d > best || d == best && nearest != null
                    && visitor.getUUID().compareTo(nearest.getUUID()) >= 0)) continue;
            if (part.role == Role.GIRL && !sees(part, visitor)) continue;
            nearest = visitor;
            best = d;
            talking = direct;
        }
        if (nearest == null) {
            face(part.role, part.role == Role.GATEKEEPER || part.role == Role.MOTHER
                    ? plan.gateOffset(-4,0) : hearth);
        } else if (part.role == Role.GIRL && !part.greeted && best <= 25) {
            greet(part, nearest, now);
        } else face(part.mob, nearest.getX(), nearest.getZ());
    }

    private boolean present(ServerPlayer p) {
        return p.level() == level && p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isFakePlayer()
                && p.connection != null && !p.hasDisconnected() && level.getServer().getPlayerList().getPlayer(p.getUUID()) == p;
    }

    /** Tick once on the server thread. False ends the session, never a successful arrival. */
    public boolean tick(Collection<? extends ServerPlayer> audience) {
        return tickAt(audience, level.getGameTime());
    }

    boolean tick(Collection<? extends ServerPlayer> audience, Collection<? extends ServerPlayer> participants) {
        return tick(audience, participants, (role,visitor) -> false);
    }

    boolean tick(Collection<? extends ServerPlayer> audience, Collection<? extends ServerPlayer> participants,
                 BiPredicate<Role,ServerPlayer> speaking) {
        return tickAt(audience, participants, speaking, level.getGameTime());
    }

    // Keep elapsed time independent of retry counts and repeated move requests.
    boolean tickAt(Collection<? extends ServerPlayer> audience, long now) {
        return tickAt(audience, audience, (role,visitor) -> false, now);
    }

    private boolean tickAt(Collection<? extends ServerPlayer> audience,
                           Collection<? extends ServerPlayer> participants,
                           BiPredicate<Role,ServerPlayer> speaking, long now) {
        if (!current() || audience.stream().noneMatch(this::present)
                || (cast.containsKey(Role.RUIJERD) || cast.containsKey(Role.ERIS)) && CampCompanion.teaching(level)) {
            close();
            return false;
        }
        boolean noGirlSeat = false;
        for (Part part : cast.values()) {
            if (!attached(part) || !local(part.mob.blockPosition()) || !level.isPositionEntityTicking(part.mob.blockPosition())) {
                close();
                return false;
            }
            // Drift after braking, or a lost floor, must not leave the director waiting on an idle actor.
            if (!part.walking && !part.atGoal()) move(part.role, part.requested);
            if (part.walking && !advance(part, participants, now)) {
                // A blocked optional greeting must not interrupt the chief's active conversation.
                if (part.role == Role.GIRL) {
                    noGirlSeat = true;
                    continue;
                }
                close();
                return false;
            }
            if (part.mob instanceof MigurdActor && !part.walking && part.atGoal()) attend(part, audience, speaking, now);
        }
        if (noGirlSeat) hide(Role.GIRL);
        return true;
    }

    private boolean advance(Part part, Collection<? extends ServerPlayer> audience, long now) {
        Mob mob = part.mob;
        if (NpcDialogues.hasReader(mob)) {
            part.stop();
            part.progress = now;
            return true;
        }
        if (part.atGoal() && part.goal.equals(landing(mob, part.goal))) {
            part.stop();
            part.walking = false;
            return true;
        }
        var threshold = plan.door().north();
        if (part.entering && (threshold.equals(mob.blockPosition())
                || mob.position().distanceToSqr(threshold.getBottomCenter()) < .85 * .85
                || !approachingHouse(plan, mob.blockPosition(), part.requested))) {
            part.entering = false;
            part.stop();
            part.progress = part.retry = now;
            part.best = Double.POSITIVE_INFINITY;
        }
        var destination = part.entering ? threshold : part.requested;
        double distance = mob.position().distanceTo(destination.getBottomCenter());
        if (distance < part.best - .35) {
            part.best = distance;
            part.progress = now;
        }
        if (now - part.progress >= STUCK) {
            BlockPos actual = landing(mob, part.requested);
            if (actual == null) return false;
            part.stop();
            FirstFireParty.face(mob, actual, mob.getYRot());
            part.goal = actual;
            part.walking = false;
            Component notice = Component.translatable("message.jobless_reincarnation.migurd.npc_unstuck_tp",
                    mob.getName(), actual.getX(), actual.getY(), actual.getZ());
            for (var player : audience) if (present(player)
                    && player.distanceToSqr(actual.getBottomCenter()) > 100) player.sendSystemMessage(notice);
            return true;
        }
        var nav = mob.getNavigation();
        if (now < part.retry && nav.isDone()) return true;
        var path = nav.getPath();
        if (path != null && !path.isDone() && path.getTarget().equals(part.entering ? threshold : part.goal)
                && step(mob, mob.blockPosition(), path.getNodePos(path.getNextNodeIndex()))) return true;
        part.stop();
        if (now < part.retry) return true;
        part.retry = now + 12;
        // The doorway is an intermediate target, not a replacement seat. Keep the
        // final goal intact while another traveller briefly occupies the opening.
        if (part.entering) {
            if (local(threshold) && FireEscort.canStand(level, mob, threshold) && walk(mob, threshold))
                Bodies.pose(part, CampPose.WALK);
            return true;
        }
        var goal = landing(mob, part.requested);
        if (goal == null) return true;
        part.goal = goal;
        if (part.atGoal()) part.walking = false;
        else if (walk(mob, goal)) Bodies.pose(part, CampPose.WALK);
        return true;
    }

    /** Both house variants face south. The central aisle and fire-side seats count
     * as inside. The exterior east wall can be farther north than the entrance. */
    static boolean approachingHouse(MigurdMeeting.Plan plan, BlockPos from, BlockPos goal) {
        var door = plan.door();
        var seat = plan.hearth();
        if (seat.equals(plan.meeting()) || door.equals(plan.meeting()) || goal.distSqr(seat) > 16)
            return false;
        if (Math.abs(from.getY()-door.getY()) > 1 || from.getZ() >= door.getZ()) return true;
        if (Math.abs(from.getX()-door.getX()) <= 1 && from.getZ() >= seat.getZ()-2) return false;
        return from.distSqr(seat) > 16;
    }

    private boolean step(Mob mob, BlockPos previous, BlockPos cell) {
        return local(cell) && Math.abs(cell.getY() - previous.getY()) <= 1 && FireEscort.canStand(level, mob, cell);
    }

    /** Never ask the vanilla pathfinder for a cold region. Check every node, including the doorway. */
    private boolean walk(Mob mob, BlockPos goal) {
        double radius = Math.ceil(mob.getAttributeValue(Attributes.FOLLOW_RANGE)) + 8;
        if (radius > 64 || !NpcLoadedChunks.ready(level, new AABB(mob.blockPosition()).inflate(radius, 0, radius)))
            return false;
        var nav = mob.getNavigation();
        Path path = nav.createPath(goal, 0);
        if (usable(mob, goal, path)) return nav.moveTo(path, 1.1);
        if (path == null || path.isDone() || path.getNodeCount() > 80) return false;

        // Vanilla plans through stationary actors. Retrying the identical path through Rowin
        // would force the 140-tick rescue even in an open street. Try one bounded detour.
        var feet = mob.blockPosition();
        int r = (int) radius;
        var region = new PathNavigationRegion(level, feet.offset(-r,-r,-r), feet.offset(r,r,r));
        var streets = new WalkNodeEvaluator() {
            @Override public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob walker) {
                var type = super.getPathTypeOfMob(context, x, y, z, walker);
                if (type != PathType.WALKABLE && type != PathType.WALKABLE_DOOR && type != PathType.DOOR_OPEN) return type;
                var cell = new BlockPos(x,y,z);
                return local(cell) && FireEscort.canStand(level, walker, cell) ? type : PathType.FENCE;
            }
        };
        streets.setCanPassDoors(true);
        float reach = (float) mob.getAttributeValue(Attributes.FOLLOW_RANGE);
        Path around = new PathFinder(streets, (int) (reach * 16)).findPath(region, mob, Set.of(goal), reach, 0, 1);
        return usable(mob, goal, around) && nav.moveTo(around, 1.1);
    }

    private boolean usable(Mob mob, BlockPos goal, @Nullable Path path) {
        if (path == null || path.isDone() || path.getNodeCount() > 80) return false;
        BlockPos start = mob.blockPosition(), previous = start;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var cell = path.getNodePos(i);
            if (!step(mob, previous, cell)) return false;
            previous = cell;
        }
        // A short navigator may stop at its search radius. Replan there, never claim arrival there.
        return previous.equals(goal)
                || start.distSqr(goal) > 24 * 24 && previous.distSqr(goal) < start.distSqr(goal) - 1;
    }

    /** Both bodies are already published in this world. Validate both references before
     * recording either and leave their positions, pose, and old controller untouched. */
    boolean takeEscort(RuijerdActor guide, RoaActor eris) {
        if (guide == null || eris == null || !current() || CampCompanion.teaching(level)
                || cast.containsKey(Role.RUIJERD) || cast.containsKey(Role.ERIS)
                || !eris.campTraveller() || eris.inCoach()
                || !escortBody(Role.RUIJERD, guide, 3) || !escortBody(Role.ERIS, eris, 7)) return false;
        var guardFeet = guide.blockPosition();
        var erisFeet = eris.blockPosition();
        var guard = new Part(Role.RUIJERD, guide, guardFeet, guardFeet);
        var girl = new Part(Role.ERIS, eris, erisFeet, erisFeet);
        cast.put(Role.RUIJERD, guard);
        cast.put(Role.ERIS, girl);
        return true;
    }

    private boolean escortBody(Role role, Mob mob, int range) {
        return attached(mob, identity(role)) && mob.onGround()
                && FireEscort.within(mob.position(), plan.gate(), range)
                && local(mob.blockPosition()) && level.isPositionEntityTicking(mob.blockPosition())
                && level.getWorldBorder().isWithinBounds(mob.getBoundingBox())
                && NpcLoadedChunks.ready(level, mob.getBoundingBox()) && !NpcDialogues.hasReader(mob);
    }

    /** Hand over only the two live travellers we actually admitted. Never look them up
     * by name or take a new occupant of a stale UUID. The road takes ownership together. */
    @Nullable Outgoing releaseForRoad() {
        Mob guide = actor(Role.RUIJERD);
        Mob girl = actor(Role.ERIS);
        if (!(guide instanceof RuijerdActor) || !(girl instanceof RoaActor eris)
                || !identity(Role.RUIJERD).equals(guide.getUUID()) || !identity(Role.ERIS).equals(eris.getUUID())
                || !eris.campTraveller() || eris.inCoach()
                || NpcDialogues.hasReader(guide) || NpcDialogues.hasReader(eris)) return null;
        cast.get(Role.RUIJERD).stop();
        cast.get(Role.ERIS).stop();
        var result = new Outgoing(guide, eris);
        cast.remove(Role.RUIJERD);
        cast.remove(Role.ERIS);
        return result;
    }

    public void hide(Role role) {
        Part part = cast.remove(role);
        if (part == null || part.mob.level() != level || part.mob.isRemoved()
                || !part.id.equals(part.mob.getUUID()) || part.mob.shouldBeSaved()) return;
        // Hidden actors no longer need navigation or pose changes. In particular,
        // a pose refresh in a cold chunk must not cause that chunk to load.
        if (level.getEntity(part.id) == part.mob) part.stop();
        if (part.mob instanceof MigurdActor villager) {
            villager.calling(false);
            villager.offering(false);
        }
        FirstFireParty.release(level,part.mob,part.id);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        for (Role role : Role.values()) hide(role);
    }
}
