package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.HashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** A local, read-only reservation proposal. The caller owns the live player/session, never the client. */
record TurningPointSite(SceneSite field, BlockPos city, BlockPos centre,
                        BlockPos companion, BlockPos guard, BlockPos performer, BlockPos focus, Vec3 axis) {
    private static final double VIEW_RADIUS = 6, MARK_RADIUS = 8;
    // Trigger radius stays at six. The cue allows marks up to eight blocks from its fixed centre.
    private static final int[][] PAIRS = offsets(4, 9);
    private static final int[][] REAR = offsets(2, 4);

    private static int[][] offsets(int min, int max) {
        var result = new java.util.ArrayList<int[]>();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            int d = x*x + z*z;
            if (d >= min && d <= max) result.add(new int[]{x, z});
        }
        return result.toArray(int[][]::new);
    }

    /** Navigation only. This does not inspect, load or authorize either meadow. */
    static BlockPos meeting(BlockPos city, @Nullable SceneSite preferred) {
        return (preferred == SceneSite.SOUTH ? SceneSite.SOUTH : SceneSite.NORTH).destination(city).immutable();
    }

    static @Nullable TurningPointSite find(ServerPlayer owner, BlockPos city, @Nullable SceneSite preferred) {
        if (!ready(owner, city)) return null;
        return plan(city, owner.position(), preferred, pos -> clear(owner.serverLevel(), pos, owner));
    }

    /** Recheck the frozen marks. A dialogue, camera cue or existing scene lock is not a new admission. */
    boolean valid(ServerPlayer owner) {
        return ready(owner, city) && fits(owner.position(), pos -> clear(owner.serverLevel(), pos, owner));
    }

    static boolean witnessed(DemonWorlds.Phase phase, RoaProgress history, RoaStudy study) {
        return phase == DemonWorlds.Phase.SEALED && history.ride().isEmpty()
                && LegacyOmenNotice.completed(history, study);
    }

    private static boolean ready(ServerPlayer owner, BlockPos city) {
        var level = owner.serverLevel();
        var server = level.getServer();
        if (!server.isSameThread() || server.overworld() != level || !FittoaChunkGenerator.selected(level)
                || !RoaStory.eligible(owner) || server.getPlayerList().getPlayer(owner.getUUID()) != owner
                || owner.connection == null || owner.connection.player != owner
                || owner.hasDisconnected() || !owner.connection.isAcceptingMessages()
                || owner.isPassenger() || owner.isVehicle() || owner.isSleeping() || owner.isFallFlying()
                || !owner.onGround() || owner.isOnFire() || owner.isInWaterOrBubble()
                || !witnessed(DemonWorlds.phase(level), RoaStory.read(owner), RoaStudy.read(owner))) return false;
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        var env = RoaStory.world(level);
        return atlas != null && atlas.hasRoom() && atlas.seed() == level.getSeed()
                && env != null && env.worldSeed() == level.getSeed() && env.landmarks().at("city_origin").equals(city)
                && RoaEra.consistent(owner) && RoaEra.after(server)
                && (SceneSite.NORTH.near(city, owner.position(), VIEW_RADIUS)
                    || SceneSite.SOUTH.near(city, owner.position(), VIEW_RADIUS))
                && safe(level, owner.blockPosition(), owner.getBoundingBox(), owner);
    }

    /** The two meadows are disjoint. Never probe a remote alternative while the player is elsewhere. */
    static @Nullable TurningPointSite plan(BlockPos origin, Vec3 viewer, @Nullable SceneSite preferred,
                                          Predicate<BlockPos> free) {
        var city = origin.immutable();
        var first = preferred == SceneSite.SOUTH ? SceneSite.SOUTH : SceneSite.NORTH;
        var other = first == SceneSite.NORTH ? SceneSite.SOUTH : SceneSite.NORTH;
        var field = first.near(city, viewer, VIEW_RADIUS) ? first : other;
        if (!field.near(city, viewer, VIEW_RADIUS)) return null;

        var centre = field.destination(city);
        var focus = city.offset(88, 4, 72); // Same source as TurningPointOmen.start, independent of head yaw.
        var axis = Vec3.atLowerCornerOf(centre).subtract(Vec3.atLowerCornerOf(focus)).normalize();
        Vec3 forward = axis.reverse();
        Vec3 side = new Vec3(-forward.z, 0, forward.x);
        Vec3 target = viewer.add(forward.scale(3.5));
        Vec3 middle = Vec3.atBottomCenterOf(centre);
        // Keep the clash on the city side of both the real player and the cue's reference point.
        target = target.add(forward.scale(Math.max(0, 2.5 - target.subtract(middle).dot(forward))));
        var available = cached(free);
        TurningPointSite best = null;
        double score = Double.POSITIVE_INFINITY;
        for (var cursor : BlockPos.withinManhattan(centre, 8, 0, 8)) {
            var g = cursor.immutable();
            if (!inFront(g, middle, viewer, forward)) continue;
            Vec3 guardPos = Vec3.atBottomCenterOf(g);
            double near = guardPos.subtract(target).horizontalDistanceSqr();
            if (near > 2 * score + 5) continue;
            for (int[] delta : PAIRS) {
                var p = g.offset(delta[0], 0, delta[1]);
                if (!inFront(p, middle, viewer, forward)) continue;
                var guest = Vec3.atBottomCenterOf(p);
                var line = guest.subtract(guardPos);
                var contact = guardPos.lerp(guest, .5);
                // Prefer a broadside view, with the guard to the right. Either flank can work.
                double cost = contact.subtract(target).horizontalDistanceSqr()
                        + Math.pow(line.dot(forward), 2) * .6 + (line.lengthSqr() - 4) * .1
                        + (line.dot(side) > 0 ? .15 : 0);
                if (cost >= score || !available.test(g) || !available.test(p)) continue;
                for (int[] back : REAR) {
                    var c = g.offset(back[0], 0, back[1]);
                    var candidate = new TurningPointSite(field, city, centre, c, g, p, focus, axis);
                    if (!candidate.geometry(viewer, available)) continue;
                    score = cost;
                    best = candidate;
                    break;
                }
            }
        }
        return best;
    }

    private static Predicate<BlockPos> cached(Predicate<BlockPos> free) {
        var checked = new HashMap<BlockPos, Boolean>();
        return p -> checked.computeIfAbsent(p, free::test);
    }

    private static boolean inFront(BlockPos mark, Vec3 middle, Vec3 viewer, Vec3 forward) {
        Vec3 p = Vec3.atBottomCenterOf(mark);
        Vec3 offset = p.subtract(middle);
        return offset.y == 0 && offset.horizontalDistanceSqr() <= MARK_RADIUS * MARK_RADIUS
                && offset.dot(forward) >= 1 && p.subtract(viewer).dot(forward) >= 1.5;
    }

    boolean fits(Vec3 viewer, Predicate<BlockPos> free) {
        return (field == SceneSite.NORTH || field == SceneSite.SOUTH) && field.near(city, viewer, VIEW_RADIUS)
                && centre.equals(field.destination(city)) && focus.equals(city.offset(88, 4, 72))
                && axis.equals(Vec3.atLowerCornerOf(centre).subtract(Vec3.atLowerCornerOf(focus)).normalize())
                && geometry(viewer, cached(free));
    }

    private boolean geometry(Vec3 viewer, Predicate<BlockPos> free) {
        var forward = axis.reverse();
        var middle = Vec3.atBottomCenterOf(centre);
        if (!inFront(guard, middle, viewer, forward) || !inFront(performer, middle, viewer, forward)
                || companion.getY() != centre.getY() || companion.distSqr(centre) > MARK_RADIUS * MARK_RADIUS)
            return false;
        Vec3 g = Vec3.atBottomCenterOf(guard), p = Vec3.atBottomCenterOf(performer);
        Vec3 c = Vec3.atBottomCenterOf(companion);
        Vec3 line = p.subtract(g), back = c.subtract(g);
        if (line.lengthSqr() < 4 || line.lengthSqr() > 9 || back.lengthSqr() < 2 || back.lengthSqr() > 4
                || back.dot(line) >= 0 || back.dot(forward) >= 0
                || c.subtract(viewer).horizontalDistanceSqr() < 1.25 * 1.25) return false;
        var contact = g.lerp(p, .5);
        Vec3 eyeColumn = new Vec3(viewer.x, g.y, viewer.z);
        Vec3 towardsViewer = eyeColumn.subtract(contact).normalize();
        Vec3 step = c.lerp(p, .48 / c.distanceTo(p));
        if (step.distanceToSqr(eyeColumn) < 1 || !free.test(companion)) return false;

        // Contact is 1.38 above the midpoint. Sweep both columns at a corner and the viewer-side
        // margin. The visitor starts 2.2 beyond the strike pose, then departs .92 toward town.
        var margin = towardsViewer.scale(.6);
        var arrival = contact.add(line.normalize().scale(3.4));
        var exit = p.add(Vec3.atBottomCenterOf(focus).subtract(p).normalize().scale(.92));
        if (arrival.subtract(eyeColumn).dot(forward) < 1 || c.subtract(eyeColumn).dot(forward) < .5) return false;
        return sweep(g, p, free) && sweep(g.add(margin), p.add(margin), free)
                && sweep(p, arrival, free) && sweep(p, exit, free)
                && sweep(g, c, free) && sweep(c, step, free)
                && sweep(contact, eyeColumn.add(towardsViewer.scale(-1)), free);
    }

    /** Sweep a .7-wide standing column. The same cold-chunk and roof checks apply between marks. */
    private static boolean sweep(Vec3 a, Vec3 b, Predicate<BlockPos> free) {
        for (int x = (int)Math.floor(Math.min(a.x, b.x) - .35); x <= Math.floor(Math.max(a.x, b.x) + .35); x++)
            for (int z = (int)Math.floor(Math.min(a.z, b.z) - .35); z <= Math.floor(Math.max(a.z, b.z) + .35); z++) {
                var column = new AABB(x - .35, a.y - 1, z - .35, x + 1.35, a.y + 1, z + 1.35);
                if ((column.contains(a) || column.contains(b) || column.clip(a, b).isPresent())
                        && !free.test(new BlockPos(x, (int)a.y, z))) return false;
            }
        return true;
    }

    /** Reserve a full two-block standing column without constructing an entity. */
    static boolean clear(ServerLevel level, BlockPos feet) {
        return clear(level, feet, null);
    }

    // The viewer may stand across the edge of the first sight-line cell. Geometry checks
    // the viewer's actual position; all other occupants are checked against the full column.
    static boolean clear(ServerLevel level, BlockPos feet, @Nullable ServerPlayer self) {
        return safe(level, feet, new AABB(feet).expandTowards(0, 1, 0), self);
    }

    private static boolean safe(ServerLevel level, BlockPos feet, AABB box, @Nullable ServerPlayer self) {
        if (level.isOutsideBuildHeight(feet.below()) || level.isOutsideBuildHeight(feet.above())
                || !level.getWorldBorder().isWithinBounds(box) || !NpcLoadedChunks.ready(level, box)
                || !level.isPositionEntityTicking(feet)) return false;
        var wall = RoaRampart.active(level);
        if (wall != null && wall.blocks(box)) return false;
        var chunk = level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4);
        // A transparent roof can still transmit skylight. Check its column as well.
        return chunk != null && chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, feet.getX(), feet.getZ()) < feet.getY()
                && level.canSeeSky(feet.above()) && SceneSite.safeGround(level, feet)
                && !level.containsAnyLiquid(box) && level.noCollision(self, box)
                && level.getEntities(self, box, e -> e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
    }
}
