package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Foot cells along the original main-island trail. Hearth and rack are proposed block cells.
 * Never a permission to overwrite a block, place an actor or acknowledge a visit. The caller
 * checks the loaded floor, headroom, occupants and any player changes immediately before use.
 */
public record JourneyRoute(BlockPos scout, BlockPos quarry, BlockPos camp, BlockPos hearth,
                           BlockPos rack, BlockPos cover, BlockPos pass) {
    private static final Map<DemonAtlas, CompletableFuture<JourneyRoute>> ROUTES = new WeakHashMap<>();

    public JourneyRoute {
        scout = scout.immutable();
        quarry = quarry.immutable();
        camp = camp.immutable();
        hearth = hearth.immutable();
        rack = rack.immutable();
        cover = cover.immutable();
        pass = pass.immutable();
    }

    /** Server thread. Retry a cold query later. No level or chunk is passed to the worker. */
    public static @Nullable JourneyRoute resolve(ServerLevel level) {
        if (!level.getServer().isSameThread() || level.getServer().overworld() != level
                || DemonWorlds.phase(level) != DemonWorlds.Phase.OPEN
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var state = level.getChunkSource().randomState();
        var atlas = DemonWorlds.active(state);
        var world = DemonWorlds.identity(level).orElse(null);
        if (atlas == null || atlas.seed() != level.getSeed() || world == null) return null;
        var surface = fixed.islands(state);
        return surface != null && surface.treantWorld(atlas, world) ? prepared(atlas) : null;
    }

    // Once complete, the value retains only immutable positions, never the weak key or a save.
    private static synchronized @Nullable JourneyRoute prepared(DemonAtlas atlas) {
        var task = ROUTES.get(atlas);
        if (task == null) {
            try {
                task = CompletableFuture.supplyAsync(() -> plan(atlas), Util.backgroundExecutor());
                ROUTES.put(atlas, task);
            } catch (RejectedExecutionException stopped) {
                return null;
            }
        }
        return task.isDone() && !task.isCompletedExceptionally() ? task.getNow(null) : null;
    }

    /** Pure layout. IslandSites excludes plots around the marks, caves use the outer belt,
     * and IslandSurface reserves 25 blocks around each mark against flora. Within these small
     * windows the unmodified IslandTerrain ground is the floor. No features need warming. */
    public static @Nullable JourneyRoute plan(DemonAtlas atlas) {
        if (!atlas.hasRoom()) return null;
        var terrain = new IslandTerrain(atlas, atlas.main());
        var marks = atlas.marks();
        BlockPos scout = feet(terrain, marks.get(2));
        BlockPos camp = feet(terrain, marks.get(3));
        BlockPos pass = feet(terrain, marks.get(4));
        var reserve = CraterReserve.of(atlas);
        BlockPos quarry = opening(terrain, reserve, scout, Axis.to(scout, camp));
        var stop = overnight(terrain, reserve, camp);
        if (quarry == null || stop == null) return null;
        BlockPos cover = shelter(terrain, pass, Axis.to(camp, pass));
        return new JourneyRoute(scout, quarry, camp, stop.hearth, stop.rack, cover, pass);
    }

    private static BlockPos feet(IslandTerrain terrain, DemonAtlas.Point mark) {
        return new BlockPos(mark.x(), terrain.sample(mark.x(), mark.z()).ground() + 1, mark.z());
    }

    /** Local forward and right are a unit frame, independent of seed, leg length and quadrant. */
    private record Axis(double east, double south) {
        static Axis to(BlockPos a, BlockPos b) {
            double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
            double length = Math.hypot(dx, dz);
            return new Axis(dx / length, dz / length);
        }

        double forward(int dx, int dz) { return dx * east + dz * south; }
        double right(int dx, int dz) { return dz * east - dx * south; }

        BlockPos project(BlockPos origin, double forward, double right) {
            return origin.offset((int) Math.round(east * forward - south * right), 0,
                    (int) Math.round(south * forward + east * right));
        }
    }

    private static boolean dry(IslandTerrain.Column column, int feetY) {
        return column.ground() + 1 == feetY && column.blend() == 1 && !column.sea()
                && !column.salt() && column.washEdge() >= 4;
    }

    /** Keep the entire 2-wide, 3-high unfolded body (three centred columns per axis)
     * off the trail. The much stricter wild spawn substrate and exclusion band do not apply. */
    private static @Nullable BlockPos opening(IslandTerrain terrain, CraterReserve.Disk disk,
                                               BlockPos scout, Axis leg) {
        BlockPos best = null;
        double cost = Double.POSITIVE_INFINITY;
        for (int dx = -9; dx <= 9; dx++) for (int dz = -9; dz <= 9; dz++) {
            int distance = dx * dx + dz * dz;
            if (distance < 25 || distance > 81) continue;
            double along = leg.forward(dx, dz) - 6;
            double side = Math.abs(leg.right(dx, dz)) - 4;
            double score = along * along + side * side;
            if (score >= cost) continue;
            var centre = scout.offset(dx, 0, dz);
            if (!platform(terrain, disk, centre) || !levelApproach(terrain, scout, centre)) continue;
            best = centre;
            cost = score;
        }
        return best;
    }

    private static boolean platform(IslandTerrain terrain, CraterReserve.Disk disk, BlockPos centre) {
        for (int x = centre.getX() - 1; x <= centre.getX() + 1; x++) {
            for (int z = centre.getZ() - 1; z <= centre.getZ() + 1; z++) {
                var column = terrain.sample(x, z);
                if (disk.contains(x, z) || column.trail() || !dry(column, centre.getY())) return false;
            }
        }
        return true;
    }

    // Include both sides of every diagonal. The actor can step straight off the road.
    private static boolean levelApproach(IslandTerrain terrain, BlockPos from, BlockPos to) {
        for (var p : BlockPos.betweenClosed(from, to)) {
            if (!dry(terrain.sample(p.getX(), p.getZ()), from.getY())) return false;
        }
        return true;
    }

    private record Stop(BlockPos hearth, BlockPos rack) {}

    /** Place both fixtures on one shoulder of the bend. Keep the graded centre and its
     * neighbours free for the party, favouring a higher bank immediately behind the fire. */
    private static @Nullable Stop overnight(IslandTerrain terrain, CraterReserve.Disk disk, BlockPos camp) {
        var edges = new ArrayList<BlockPos>();
        for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) {
            int d = dx * dx + dz * dz;
            if (d < 16 || d > 25) continue;
            var p = camp.offset(dx, 0, dz);
            var column = terrain.sample(p.getX(), p.getZ());
            if (!column.trail() && dry(column, p.getY()) && !disk.contains(p.getX(), p.getZ())) edges.add(p);
        }
        Stop best = null;
        int score = Integer.MIN_VALUE;
        for (int i = 0; i < edges.size(); i++) for (int j = i + 1; j < edges.size(); j++) {
            var fire = edges.get(i);
            var rack = edges.get(j);
            int distance = (int) fire.distSqr(rack);
            if (distance < 9 || distance > 20) continue;
            int dx = fire.getX() + rack.getX() - 2 * camp.getX();
            int dz = fire.getZ() + rack.getZ() - 2 * camp.getZ();
            double span = Math.hypot(dx, dz);
            int bank = 0;
            for (int r = 8; r <= 12; r += 2) {
                int x = camp.getX() + (int) Math.round(r * dx / span);
                int z = camp.getZ() + (int) Math.round(r * dz / span);
                bank += terrain.sample(x, z).ground();
            }
            int rank = 16 * bank - Math.abs(distance - 16);
            if (rank > score) {
                score = rank;
                best = new Stop(fire, rack);
            }
        }
        return best;
    }

    // R3: P3 -> P4 is the forward unit vector. Survey the natural tread under the entire
    // footprint. A fractional centre can straddle a step: support it on the higher lip, never
    // move it to the centre of the lower block. These targets do not spawn any actors.
    private record Watch(Vec3 feet, double height) {}

    private static final double HEAD = 2.05271491875; // standing visual crown, not eye Y (1.79)
    private static final double HALF_WIDTH = .36;
    private static final double REQUIRED_DEPTH = .5;

    private static List<Watch> guards(Ridge ridge, BlockPos pass, Axis axis) {
        // R3 survey in local forward/right blocks. Keep sub-block offsets right up to the ray.
        return List.of(
                watch(ridge, pass, axis, 21.894993732599133, 2.459522199419472, 2.0573),   // serpent
                watch(ridge, pass, axis, 22.00917481337547, -3.110662957359459, 2.2817)); // boar
    }

    private static Watch watch(Ridge ridge, BlockPos pass, Axis axis, double forward, double right, double height) {
        double x = pass.getX() + .5 + axis.east * forward - axis.south * right;
        double z = pass.getZ() + .5 + axis.south * forward + axis.east * right;
        int feet = Integer.MIN_VALUE;
        for (int i = (int) Math.floor(x - HALF_WIDTH); i <= Math.floor(x + HALF_WIDTH); i++) {
            for (int j = (int) Math.floor(z - HALF_WIDTH); j <= Math.floor(z + HALF_WIDTH); j++) {
                feet = Math.max(feet, ridge.top(i, j));
            }
        }
        return new Watch(new Vec3(x, feet, z), height);
    }

    private record StopPoint(BlockPos feet, int priority, double cost) {}

    /** Retreat along the actual bend, not the straight chord. Prefer the road within 12..15;
     * two more blocks are available for the step back and the two 81-ray screens. */
    private static BlockPos shelter(IslandTerrain terrain, BlockPos pass, Axis axis) {
        var choices = new ArrayList<StopPoint>();
        for (int dx = -17; dx <= 17; dx++) for (int dz = -17; dz <= 17; dz++) {
            int d = dx * dx + dz * dz;
            double back = -axis.forward(dx, dz);
            if (d < 144 || d > 289 || back < 10) continue;
            if (Math.abs(axis.right(dx, dz)) > 11) continue;
            var p = pass.offset(dx, 0, dz);
            var c = terrain.sample(p.getX(), p.getZ());
            if (!c.trail() || !dry(c, p.getY())
                    || !levelApproach(terrain, p.offset(-1, 0, -1), p.offset(1, 0, 1))) continue;
            // Step back from the old target (12, +/-7) and stay on the rounded bend.
            int priority = (back < 13 ? 2 : 0) + (d > 225 ? 1 : 0);
            double side = Math.abs(axis.right(dx, dz));
            double cost = (back - 14) * (back - 14) + (side - 7.8) * (side - 7.8);
            choices.add(new StopPoint(p, priority, cost));
        }
        choices.sort(Comparator.comparingInt(StopPoint::priority).thenComparingDouble(StopPoint::cost));

        var ridge = new Ridge(terrain);
        var guards = guards(ridge, pass, axis);
        BlockPos best = null;
        double bestDepth = Double.NEGATIVE_INFINITY;
        for (var stop : choices) {
            double depth = Double.POSITIVE_INFINITY;
            for (var guard : guards) {
                depth = Math.min(depth, ridge.depth(stop.feet, guard));
                if (depth <= bestDepth) break;
            }
            if (depth >= REQUIRED_DEPTH) return stop.feet;
            if (depth > bestDepth) {
                best = stop.feet;
                bestDepth = depth;
            }
        }
        // A degraded vista must never erase the earlier stops. sight() reports the real deficit.
        if (best != null) return best;
        var shoulder = axis.project(pass, -14, 0);
        return new BlockPos(shoulder.getX(), ridge.top(shoulder.getX(), shoulder.getZ()), shoulder.getZ());
    }

    /** Guide halt, distinct from the player and Eris at the pass. */
    public BlockPos guide() { return cover; }

    /** Serpent then boar. Exact feet, pass-to-face clearance and the least-screened crown
     * ray expressed as signed clearance (at most -0.5 for half a block of rock). Natural
     * terrain only: buildings, edits and moving actors require a separate local check. */
    public record Sight(Vec3 guard, double fromPass, double fromCover) {}

    public List<Sight> sight(DemonAtlas atlas) {
        var ridge = new Ridge(new IslandTerrain(atlas, atlas.main()));
        var eye = pass.getBottomCenter().add(0, 1.62, 0);
        return guards(ridge, pass, Axis.to(camp, pass)).stream()
                .map(g -> new Sight(g.feet, ridge.ray(eye, g.feet.add(0, 1.70, 0), false),
                        -ridge.depth(cover, g))).toList();
    }

    /**
     * Keep the surveyed pose wherever its centre is supported and its actual .84-wide
     * collision body clears the step. Otherwise search a small nearby patch, preserving
     * the approach lane, the player's view and the original guide's crown clearance.
     * A failure suppresses the pair only, never the journey. No live world reads here.
     */
    public List<Sight> sentries(DemonAtlas atlas) {
        var ridge = new Ridge(new IslandTerrain(atlas, atlas.main()));
        var axis = Axis.to(camp, pass);
        var plan = RikarisuLayout.plan(atlas);
        var result = new ArrayList<Sight>(2);
        for (var watch : guards(ridge, pass, axis)) {
            var sight = station(ridge, axis, plan, watch, result.isEmpty() ? 1.015 : 1.035);
            if (sight == null) return List.of();
            result.add(sight);
        }
        return List.copyOf(result);
    }

    private @Nullable Sight station(Ridge ridge, Axis axis, RikarisuLayout plan, Watch watch, double scale) {
        Vec3 eye = pass.getBottomCenter().add(0, 1.62, 0);
        var centre = pass.getBottomCenter();
        double sign = Math.signum((watch.feet.z-centre.z)*axis.east - (watch.feet.x-centre.x)*axis.south);
        double best = Double.POSITIVE_INFINITY;
        Sight winner = null;
        // A steep gully can put the original watch below the lip. Follow its
        // near shoulder for up to seven blocks before conceding the lookout.
        for (int radius=0; radius<=70; radius++) {
            if (radius*radius*.01 >= best) break;
            for (int i=-radius; i<=radius; i++) {
                int stride = Math.abs(i)==radius ? 1 : 2*radius;
                for (int j=-radius; j<=radius; j+=stride) {
                    double cost = (i*i+j*j)*.01;
                    if (cost>=best) continue;
                    double x = watch.feet.x+i*.1, z = watch.feet.z+j*.1;
                    double side = ((z-centre.z)*axis.east - (x-centre.x)*axis.south)
                            * sign;
                    double forward=(x-centre.x)*axis.east + (z-centre.z)*axis.south;
                    if (forward<15 || forward>23.2 || side<2.05 || side>3.75) continue;
                    int y=ridge.top((int)Math.floor(x),(int)Math.floor(z));
                    if (!soles(ridge,x,y,z,scale) || !tread(ridge,plan,x,y,z)) continue;
                    var feet = new Vec3(x,y,z);
                    double clear = ridge.ray(eye, feet.add(0,1.7,0),false);
                    if (clear<=0) continue;
                    double depth = ridge.depth(cover,new Watch(feet,watch.height));
                    if (depth<REQUIRED_DEPTH) continue;
                    best=cost;
                    winner=new Sight(feet,clear,-depth);
                }
            }
        }
        return winner;
    }

    /** The R3 soles fit inside a yaw-rotated rectangle in model pixels. Project its
     * four corners to the grid. Requiring the entire enclosing footprint to be level
     * is stricter than the centre collision test, including both boot tips on a stair. */
    private boolean soles(Ridge ridge, double x, int y, double z, double scale) {
        double dx=x-pass.getX()-.5, dz=z-pass.getZ()-.5, length=Math.hypot(dx,dz);
        // Actor faces the pass. Model -Z is forwards and the sole extends farther at the toe.
        double sin=dx/length, cos=-dz/length;
        double r=4.055*scale/16, front=3.27*scale/16, back=2.19*scale/16;
        double x1=x-r*Math.abs(cos)+Math.min(-sin*front,sin*back);
        double x2=x+r*Math.abs(cos)+Math.max(-sin*front,sin*back);
        double z1=z-r*Math.abs(sin)+Math.min(cos*front,-cos*back);
        double z2=z+r*Math.abs(sin)+Math.max(cos*front,-cos*back);
        for (int u=(int)Math.floor(x1); u<=Math.floor(x2); u++)
            for (int v=(int)Math.floor(z1); v<=Math.floor(z2); v++)
                if (ridge.top(u,v)!=y) return false;
        return true;
    }

    private static boolean tread(Ridge ridge, RikarisuLayout plan, double x, int y, double z) {
        for (int u=(int)Math.floor(x-.42); u<=Math.floor(x+.42); u++) {
            for (int v=(int)Math.floor(z-.42); v<=Math.floor(z+.42); v++) {
                int step = y-ridge.top(u,v);
                if (step<0 || step>1) return false;
                var col=plan.columnAt(u,v);
                if (col!=null) for (var r : col.runs()) if (r.lo()<y+3 && r.hi()>=y) return false;
            }
        }
        return true;
    }

    /** Signed minimum vertical gap along a centre-to-centre ray. */
    public static double clearance(IslandTerrain terrain, BlockPos from, double eye, BlockPos to, double aim) {
        return new Ridge(terrain).ray(from.getBottomCenter().add(0, eye, 0),
                to.getBottomCenter().add(0, aim, 0), false);
    }

    /** Per-survey column cache. Hundreds of rays cross the same narrow rock lip. */
    private static final class Ridge {
        private final IslandTerrain terrain;
        private final Map<Long, Integer> heights = new HashMap<>();

        Ridge(IslandTerrain terrain) { this.terrain = terrain; }

        int top(int x, int z) {
            long key = BlockPos.asLong(x, 0, z);
            return heights.computeIfAbsent(key, ignored -> terrain.sample(x, z).ground() + 1);
        }

        // Horizontal 3 x 3 samples around EACH head, not just around the guide or the eye.
        double depth(BlockPos stop, Watch watch) {
            var head = stop.getBottomCenter().add(0, HEAD, 0);
            var crown = watch.feet.add(0, watch.height, 0);
            double worst = Double.POSITIVE_INFINITY;
            for (int i = 0; i < 9; i++) {
                var a = head.add((i % 3 - 1) * HALF_WIDTH, 0, (i / 3 - 1) * HALF_WIDTH);
                for (int j = 0; j < 9; j++) {
                    var b = crown.add((j % 3 - 1) * HALF_WIDTH, 0, (j / 3 - 1) * HALF_WIDTH);
                    worst = Math.min(worst, -ray(a, b, true));
                }
            }
            return worst;
        }

        // Walk fractional voxel crossings. Match the R3 sight audit's midpoint for burial;
        // for clear visibility require the entire interval above each intersected top.
        double ray(Vec3 a, Vec3 b, boolean midpoint) {
            int x = (int) Math.floor(a.x), z = (int) Math.floor(a.z);
            double dx = b.x - a.x, dz = b.z - a.z, rise = b.y - a.y;
            int sx = (int) Math.signum(dx), sz = (int) Math.signum(dz);
            double enter = 0, margin = Double.POSITIVE_INFINITY;
            while (true) {
                double tx = sx == 0 ? 2 : (x + (sx > 0 ? 1 : 0) - a.x) / dx;
                double tz = sz == 0 ? 2 : (z + (sz > 0 ? 1 : 0) - a.z) / dz;
                double exit = Math.min(1, Math.min(tx, tz));
                if (exit - enter > 1e-8) {
                    double t = midpoint ? (enter + exit) * .5 : rise < 0 ? exit : enter;
                    margin = Math.min(margin, a.y + rise * t - top(x, z));
                }
                if (exit == 1) return margin;
                if (tx <= tz) x += sx;
                if (tz <= tx) z += sz;
                enter = exit;
            }
        }
    }
}
