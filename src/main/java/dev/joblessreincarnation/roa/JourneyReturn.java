package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A short, interruptible walk off the pass. No dialogue, route marker, spawn or progress authority. */
final class JourneyReturn implements AutoCloseable {
    private static final int VIEW_DISTANCE = 64;
    private static final int LIMIT = 40 * 20;
    private static final int[] STEPS = {0, -1, 1};
    private final ServerLevel level;
    private final JourneyParty.Departure pair;
    private final IslandTerrain terrain;
    private final Vec3 downhill;
    private final long start;
    private final Walker guide, eris;
    private boolean closed;

    /** Only after the last participant has confirmed COMPLETE. Consumes the old party even on failure. */
    static @Nullable JourneyReturn start(@Nullable JourneyParty party, JourneyRoute route) {
        if (party == null) return null;
        var pair = party.detachForReturn();
        if (pair == null) return null;
        boolean handedOver = false;
        try {
            var level = pair.level();
            var atlas = DemonWorlds.active(level.getChunkSource().randomState());
            var back = route.camp().getBottomCenter().subtract(route.pass().getBottomCenter()).multiply(1, 0, 1);
            if (atlas == null || back.lengthSqr() < 1 || !hot(level, pair.guide()) || !hot(level, pair.eris())) return null;
            var result = new JourneyReturn(pair, new IslandTerrain(atlas, atlas.main()), back.normalize());
            handedOver = true;
            return result;
        } finally {
            if (!handedOver) discard(pair);
        }
    }

    private JourneyReturn(JourneyParty.Departure pair, IslandTerrain terrain, Vec3 downhill) {
        this.pair = pair;
        level = pair.level();
        this.terrain = terrain;
        this.downhill = downhill;
        start = level.getGameTime();
        guide = new Walker(pair.guide());
        eris = new Walker(pair.eris());
    }

    /** Only for consuming clicks without opening dialogue. Never identify a replacement by UUID. */
    boolean owns(Entity actor) {
        return !closed && (actor == pair.guide() || actor == pair.eris()) && !actor.isRemoved()
                && actor.level() == level && level.getEntity(actor.getUUID()) == actor;
    }

    boolean tick() { return tickAt(level.getGameTime()); }

    /** False means the actors have already been released. The director drops this handle. */
    boolean tickAt(long now) {
        if (closed || !level.getServer().isSameThread()) return false;
        if (now < start || now - start >= LIMIT || DemonWorlds.identity(level).filter(pair.world()::equals).isEmpty()
                || CampCompanion.teaching(level) || !hot(level, pair.guide()) || !hot(level, pair.eris())
                || !observed()) {
            close();
            return false;
        }
        guide.walk(now, eris.next);
        eris.walk(now, guide.next);
        return true;
    }

    private static boolean hot(ServerLevel level, Mob actor) {
        return actor.isAlive() && !actor.isRemoved() && !actor.isPassenger() && !actor.isVehicle()
                && actor.level() == level && level.getEntity(actor.getUUID()) == actor
                && level.isPositionEntityTicking(actor.blockPosition())
                && NpcLoadedChunks.ready(level, actor.getBoundingBox());
    }

    private boolean observed() {
        for (var viewer : level.players()) {
            if (viewer.isFakePlayer() || viewer.isRemoved() || !viewer.isAlive() || viewer.level() != level
                    || viewer.connection == null || viewer.connection.player != viewer || viewer.hasDisconnected()
                    || level.getServer().getPlayerList().getPlayer(viewer.getUUID()) != viewer) continue;
            if (sees(viewer, pair.guide()) || sees(viewer, pair.eris())) return true;
        }
        return false;
    }

    private boolean sees(ServerPlayer viewer, Mob actor) {
        return viewer.distanceToSqr(actor) <= VIEW_DISTANCE * VIEW_DISTANCE
                && NpcLoadedChunks.ready(level, viewer.getBoundingBox().minmax(actor.getBoundingBox()))
                && viewer.hasLineOfSight(actor);
    }

    /** A diagonal step can straddle a third chunk that is loaded but not ticking entities.
     * Only check the short swept footprint here. A viewer's sightline still only needs loaded blocks. */
    static boolean hotSpan(ServerLevel level, AABB span) {
        if (!NpcLoadedChunks.ready(level, span)) return false;
        var min = BlockPos.containing(span.minX, span.minY, span.minZ);
        var max = BlockPos.containing(span.maxX, span.minY, span.maxZ);
        for (var cell : BlockPos.betweenClosed(min, max)) {
            if (!level.isPositionEntityTicking(cell)) return false;
        }
        return true;
    }

    /** The ridge route bends. Prefer actual adjacent trail columns, using the P4 -> P3 axis
     * for progress only. Never ask navigation to build a search region or walk into cold space. */
    private final class Walker {
        final Mob actor;
        @Nullable BlockPos next;
        long retry;

        Walker(Mob actor) {
            this.actor = actor;
            float yaw = (float) Math.toDegrees(Math.atan2(-downhill.x, downhill.z));
            actor.setYRot(yaw);
            actor.setYBodyRot(yaw);
            actor.setYHeadRot(yaw);
            pose(CampPose.STAND);
        }

        void pose(CampPose pose) {
            if (actor == pair.guide()) pair.guide().campPose(pose);
            else pair.eris().campPose(pose);
        }

        void walk(long now, @Nullable BlockPos reserved) {
            if (!actor.onGround()) return;
            if (next != null && (next.equals(reserved) || actor.position().distanceToSqr(next.getBottomCenter()) < .32 * .32
                    || !clear(next))) next = null;
            if (next == null && now >= retry) {
                next = select(reserved);
                retry = next == null ? now + 5 : now;
            }
            if (next == null) {
                pose(CampPose.STAND);
                if (actor.getMoveControl().hasWanted())
                    actor.getMoveControl().setWantedPosition(actor.getX(), actor.getY(), actor.getZ(), 0);
                return;
            }
            pose(CampPose.WALK);
            actor.getMoveControl().setWantedPosition(next.getX() + .5, next.getY(), next.getZ() + .5, .89);
        }

        private @Nullable BlockPos select(@Nullable BlockPos reserved) {
            var from = actor.blockPosition();
            BlockPos best = null;
            double score = Double.NEGATIVE_INFINITY;
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                double progress = x * downhill.x + z * downhill.z;
                if (progress <= .05) continue;
                for (int y : STEPS) {
                    var step = from.offset(x, y, z);
                    if (step.equals(reserved) || !clear(step)) continue;
                    var column = terrain.sample(step.getX(), step.getZ());
                    double value = progress / Math.sqrt(x * x + z * z) - .12 * Math.abs(y)
                            + (column.trail() ? 2 : 0);
                    if (value > score) {
                        score = value;
                        best = step;
                    }
                    break;
                }
            }
            return best;
        }

        private boolean clear(BlockPos step) {
            var from = actor.blockPosition();
            if (Math.abs(step.getX() - from.getX()) > 1 || Math.abs(step.getZ() - from.getZ()) > 1
                    || Math.abs(step.getY() - from.getY()) > 1 || !JourneyParty.safe(level, actor, step)) return false;
            var end = step.getBottomCenter();
            double y = Math.max(actor.getY(), end.y);
            var span = new AABB(Math.min(actor.getX(), end.x) - .42, y, Math.min(actor.getZ(), end.z) - .42,
                    Math.max(actor.getX(), end.x) + .42, y + 1.99, Math.max(actor.getZ(), end.z) + .42);
            return hotSpan(level, span) && !level.containsAnyLiquid(span)
                    && !level.getBlockCollisions(actor, span).iterator().hasNext();
        }
    }

    private static void discard(JourneyParty.Departure pair) {
        // An unloaded, non-saving companion can be hidden from getEntity while still holding
        // its UUID. Retire the two handed-over references only, never a later occupant of a slot.
        if (pair.guide().level() == pair.level() && !pair.guide().isRemoved()) pair.guide().discard();
        if (pair.eris().level() == pair.level() && !pair.eris().isRemoved()) pair.eris().discard();
    }

    @Override public void close() {
        if (closed || !level.getServer().isSameThread()) return;
        closed = true;
        discard(pair);
    }
}
