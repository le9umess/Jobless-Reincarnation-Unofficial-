package dev.joblessreincarnation.worldgen.demon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Frozen atlas v1, in absolute Overworld block coordinates. The reference is a
 * survey datum, never a player's spawn point. No RNG shared between islands,
 * no chunks, time, player data or mutable world border in the geometry.
 */
public final class DemonAtlas {
    public static final int VERSION = 1;
    public static final int ORIGIN_X = 88, ORIGIN_Z = 352;
    public static final int GRID = 12_288, PAD = 1_536, GATE = 768;
    public static final int MAX_RADIUS = 2_048, LIMIT = 29_999_984;
    private static final int MAX_CELL = LIMIT / GRID + 1;
    private static final int MAX_TRAVEL = 131_072;
    // 16 bearings x 5 radii. Order, rounding and domain names are save data.
    private static final int[][] SITES = {
        {8192,0}, {8448,0}, {8704,0}, {8960,0}, {9216,0},
        {7568,3136}, {7808,3232}, {8048,3328}, {8272,3424}, {8512,3520},
        {5792,5792}, {5968,5968}, {6160,6160}, {6336,6336}, {6512,6512},
        {3136,7568}, {3232,7808}, {3328,8048}, {3424,8272}, {3520,8512},
        {0,8192}, {0,8448}, {0,8704}, {0,8960}, {0,9216},
        {-3136,7568}, {-3232,7808}, {-3328,8048}, {-3424,8272}, {-3520,8512},
        {-5792,5792}, {-5968,5968}, {-6160,6160}, {-6336,6336}, {-6512,6512},
        {-7568,3136}, {-7808,3232}, {-8048,3328}, {-8272,3424}, {-8512,3520},
        {-8192,0}, {-8448,0}, {-8704,0}, {-8960,0}, {-9216,0},
        {-7568,-3136}, {-7808,-3232}, {-8048,-3328}, {-8272,-3424}, {-8512,-3520},
        {-5792,-5792}, {-5968,-5968}, {-6160,-6160}, {-6336,-6336}, {-6512,-6512},
        {-3136,-7568}, {-3232,-7808}, {-3328,-8048}, {-3424,-8272}, {-3520,-8512},
        {0,-8192}, {0,-8448}, {0,-8704}, {0,-8960}, {0,-9216},
        {3136,-7568}, {3232,-7808}, {3328,-8048}, {3424,-8272}, {3520,-8512},
        {5792,-5792}, {5968,-5968}, {6160,-6160}, {6336,-6336}, {6512,-6512},
        {7568,-3136}, {7808,-3232}, {8048,-3328}, {8272,-3424}, {8512,-3520}
    };
    private static final int[][] ROUTE = {{760,-160},{384,-64},{144,144},{-96,48},{-240,-296}};
    private static final ThreadLocal<MessageDigest> SHA = ThreadLocal.withInitial(() -> {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException ex) { throw new AssertionError(ex); }
    });

    public record Point(int x, int z) {}

    public record Island(int col, int row, int x, int z, int radius,
                         boolean story, int a, int b, int c) {
        public int gate() { return radius + GATE; }
        public int reach() { return radius + PAD; }
        public double shore(double radians) {
            return radius * (.88 + .06 * StrictMath.cos(3*radians + a/39.0)
                    + .035 * StrictMath.sin(5*radians + b/39.0)
                    + .025 * StrictMath.sin(9*radians + c/39.0));
        }
        public boolean overlaps(double minX, double minZ, double maxX, double maxZ, int distance) {
            return minX <= x + distance && minZ <= z + distance
                    && maxX >= x - distance && maxZ >= z - distance;
        }
        public double distanceSquared(double minX, double minZ, double maxX, double maxZ) {
            double dx = Math.max(0, Math.max(minX - x, x - maxX));
            double dz = Math.max(0, Math.max(minZ - z, z - maxZ));
            return dx*dx + dz*dz;
        }
        public boolean blocks(double minX, double minZ, double maxX, double maxZ) {
            int r = gate();
            return overlaps(minX,minZ,maxX,maxZ,r) && distanceSquared(minX,minZ,maxX,maxZ) <= r*r;
        }
    }

    private record Cell(int col, int row, Optional<Island> island) {}
    private final AtomicReferenceArray<Cell> cells = new AtomicReferenceArray<>(256);
    public record Limits(int minX, int minZ, int maxX, int maxZ) {
        static final Limits FULL = new Limits(-LIMIT,-LIMIT,LIMIT,LIMIT);
        public Limits {
            if (minX < -LIMIT || minZ < -LIMIT || maxX > LIMIT || maxZ > LIMIT
                    || minX >= maxX || minZ >= maxZ) throw new IllegalArgumentException("Invalid atlas extent");
        }
        public boolean fits(int x, int z, int reach) {
            return x-reach > minX && z-reach > minZ && x+reach < maxX && z+reach < maxZ;
        }
    }

    private final Limits limits;
    private final long seed;
    private final Island main;
    private final List<Point> marks;

    public DemonAtlas(long seed) { this(seed,Limits.FULL); }

    public DemonAtlas(long seed, Limits limits) {
        this.limits = limits;
        this.seed = seed;
        byte[] h = stream("story",0,0);
        int index = (int) (((long) word(h,0) * 65536 + word(h,2)) % SITES.length);
        main = create(0,0,SITES[index][0],SITES[index][1],MAX_RADIUS,true);
        h = stream("points",0,0);
        double angle = u(h[0]) * (2 * StrictMath.PI / 256);
        double sn = StrictMath.sin(angle), cs = StrictMath.cos(angle);
        Point[] points = new Point[ROUTE.length];
        for (int i = 0; i < points.length; i++) {
            int dx = ROUTE[i][0], dz = ROUTE[i][1];
            int x = (int) StrictMath.rint(main.x + dx*cs - dz*sn) + u(h[2*i+1]) % 49 - 24;
            int z = (int) StrictMath.rint(main.z + dz*cs + dx*sn) + u(h[2*i+2]) % 49 - 24;
            points[i] = new Point(x,z);
        }
        marks = List.of(points);
    }

    public Limits limits() { return limits; }
    public boolean hasRoom() { return limits.fits(main.x,main.z,main.reach()); }
    public long seed() { return seed; }
    public Island main() { return main; }
    /** Wake camp, settlement, trail, overnight stop and the pass above Rikarisu. */
    public List<Point> marks() { return marks; }

    private byte[] stream(String domain, int x, int z) {
        String key = "atlas-v1|" + seed + "|" + domain + "|" + x + "|" + z;
        return SHA.get().digest(key.getBytes(StandardCharsets.US_ASCII));
    }

    private static int u(byte b) { return b & 255; }
    private static int word(byte[] h, int k) { return (u(h[k]) << 8) | u(h[k+1]); }

    private Island create(int col, int row, int dx, int dz, int r, boolean story) {
        byte[] h = stream(story ? "storyshore" : "wildshore", dx, dz);
        return new Island(col,row,dx + ORIGIN_X,dz + ORIGIN_Z,r,story,u(h[0]),u(h[1]),u(h[2]));
    }

    public static int column(int x) { return (int)Math.floorDiv((long)x - ORIGIN_X + GRID/2, GRID); }
    public static int row(int z) { return (int)Math.floorDiv((long)z - ORIGIN_Z + GRID/2, GRID); }

    public Optional<Island> wild(int col, int row) {
        if ((col == 0 && row == 0) || col < -MAX_CELL || col > MAX_CELL
                || row < -MAX_CELL || row > MAX_CELL) return Optional.empty();
        // A bounded, opportunistic cache. A collision only repeats the same calculation.
        int slot = (col * 73 + row * 131) & 255;
        Cell hit = cells.get(slot);
        if (hit != null && hit.col == col && hit.row == row) return hit.island;
        Optional<Island> result = candidate(col,row);
        cells.set(slot,new Cell(col,row,result));
        return result;
    }

    private Optional<Island> candidate(int col, int row) {
        byte[] h = stream("wild",col,row);
        if (u(h[0]) >= 128) return Optional.empty();
        int dx = GRID*col + 16*(word(h,1) % 257 - 128);
        int dz = GRID*row + 16*(word(h,3) % 257 - 128);
        int x = dx + ORIGIN_X, z = dz + ORIGIN_Z;
        int r = 1_280 + 256*(u(h[5]) % 4);
        if (!limits.fits(x,z,r+PAD)
                || Math.max(Math.abs(main.x - x),Math.abs(main.z - z)) < 8192) return Optional.empty();
        return Optional.of(create(col,row,dx,dz,r,false));
    }

    /** Broad phase for local generation. Caller resolves the actual round coast. */
    public Optional<Island> at(int x, int z) {
        if (main.overlaps(x,z,x,z,main.reach())) return Optional.of(main);
        var other = wild(column(x),row(z));
        if (other.isEmpty()) return other;
        var island = other.get();
        return island.overlaps(x,z,x,z,island.reach()) ? other : Optional.empty();
    }

    private static boolean valid(double x0, double z0, double x1, double z1) {
        return x0 >= -30_000_000 && z0 >= -30_000_000 && x1 <= 30_000_000 && z1 <= 30_000_000
                && x0 <= x1 && z0 <= z1 && x1-x0 <= MAX_TRAVEL && z1-z0 <= MAX_TRAVEL;
    }

    /** Closed rectangles: touching the line counts. Teleports only query their destination. */
    public boolean intersects(double x0, double z0, double x1, double z1) {
        if (!valid(x0,z0,x1,z1) || main.blocks(x0,z0,x1,z1)) return true;
        int c1 = column((int)Math.floor(x1)), r1 = row((int)Math.floor(z1));
        for (int i = column((int)Math.floor(x0)); i <= c1; i++)
            for (int j = row((int)Math.floor(z0)); j <= r1; j++) {
                var island = wild(i,j);
                if (island.isPresent() && island.get().blocks(x0,z0,x1,z1)) return true;
            }
        return false;
    }

    /** Bounded supercover: each wild gate lies strictly inside its cell. */
    public boolean swept(double x0, double z0, double x1, double z1,
                         double ex0, double ez0, double ex1, double ez1) {
        if (x0 == ex0 && z0 == ez0 && x1 == ex1 && z1 == ez1) return intersects(x0,z0,x1,z1);
        double left = Math.min(x0,ex0), north = Math.min(z0,ez0);
        double right = Math.max(x1,ex1), south = Math.max(z1,ez1);
        if (!valid(x0,z0,x1,z1) || !valid(ex0,ez0,ex1,ez1) || !valid(left,north,right,south)) return true;
        if (main.blocks(left,north,right,south) && crosses(main,x0,z0,x1,z1,ex0,ez0,ex1,ez1)) return true;
        int c1 = column((int)Math.floor(right)), r1 = row((int)Math.floor(south));
        for (int i = column((int)Math.floor(left)); i <= c1; i++)
            for (int j = row((int)Math.floor(north)); j <= r1; j++) {
                var candidate = wild(i,j);
                if (candidate.isEmpty()) continue;
                var island = candidate.get();
                if (island.blocks(left,north,right,south) && crosses(island,x0,z0,x1,z1,ex0,ez0,ex1,ez1))
                    return true;
            }
        return false;
    }

    // Between any two times when an edge passes the centre, the closest point
    // on each axis moves linearly. Minimise its squared distance on that interval.
    // This includes changes of pose and small vehicles with offset passengers.
    private static boolean crosses(Island island, double x0, double z0, double x1, double z1,
                                   double ex0, double ez0, double ex1, double ez1) {
        double[] start = {x0-island.x, z0-island.z, island.x-x1, island.z-z1};
        double[] velocity = {ex0-x0, ez0-z0, x1-ex1, z1-ez1};
        double[] times = {0,1,1,1,1,1};
        int count = 2;
        for (int i = 0; i < 4; i++) {
            if (velocity[i] == 0) continue;
            double t = -start[i]/velocity[i];
            if (t > 0 && t < 1) times[count++] = t;
        }
        Arrays.sort(times,0,count);
        double r = island.gate() + 1e-9;
        for (int k = 1; k < count; k++) {
            double lo = times[k-1], hi = times[k];
            if (lo == hi) continue;
            double mid = (lo+hi)*.5;
            double dot = 0, speed2 = 0;
            for (int i = 0; i < 4; i++) {
                if (start[i]+velocity[i]*mid <= 0) continue;
                dot += start[i]*velocity[i];
                speed2 += velocity[i]*velocity[i];
            }
            double t = speed2 == 0 ? mid : Math.clamp(-dot/speed2,lo,hi);
            double d2 = 0;
            for (int i = 0; i < 4; i++) {
                double d = Math.max(0,start[i] + velocity[i]*t);
                d2 += d*d;
            }
            if (d2 <= r*r) return true;
        }
        return false;
    }
}
