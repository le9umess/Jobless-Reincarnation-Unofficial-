package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas.Point;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Column;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Region;
import java.util.ArrayList;
import java.util.List;

/**
 * A frozen plan, not evidence of discovery or successful placement. Construct once per island.
 * Every candidate is resolved against the bare height field before caves or decoration.
 */
public final class IslandSites {
    public enum Kind { BONES, SALT_FALL, HUNTERS, WRECK, RUINS, DEN }
    /** Absolute feet Y at the centre. Radius is the inclusive half-width on BOTH horizontal axes. */
    public record Site(Kind kind, int x, int y, int z, int radius) {}

    private final List<Site> full, sites, platforms;
    private final List<Spur> spurs;

    /** Full plan with optional structures enabled. */
    public IslandSites(DemonAtlas atlas, IslandTerrain terrain) {
        this(atlas, terrain, true);
    }

    /** Pass the world option when deciding which plots to reserve for actual construction. */
    public IslandSites(DemonAtlas atlas, IslandTerrain terrain, boolean structures) {
        this(atlas, terrain, structures, Survey.PRIMARY+1600);
    }

    // A bounded survey also makes exhaustion reproducible without changing the terrain.
    IslandSites(DemonAtlas atlas, IslandTerrain terrain, boolean structures, int candidates) {
        this(atlas,terrain,structures,candidates,2048);
    }

    IslandSites(DemonAtlas atlas, IslandTerrain terrain, boolean structures, int candidates, int platformBudget) {
        Survey survey = new Survey(atlas, terrain, candidates, platformBudget);
        full = survey.plan();
        sites = structures ? full : !terrain.island().story() ? List.of()
                : full.stream().filter(s -> s.kind != Kind.WRECK && s.kind != Kind.HUNTERS).toList();
        platforms = List.copyOf(survey.platforms);
        spurs = List.copyOf(survey.spurs);
    }

    public List<Site> all() { return sites; }

    /** Exploration islands have no story spurs. Their natural no-build areas remain stable
     * across both structure settings. Only an active DEN adds the separate 64-block buffer. */
    List<Site> exclusions() { return full; }

    public boolean platform(Site site) { return platforms.contains(site); }

    /**
     * Apply before laying the solid support column, never as a floating top block. On natural benches both outer
     * rings keep their natural heights. Clamping a one-step field between two one-step cones
     * preserves the one-step bound, including the transition to the level centre.
     */
    public int ground(int x, int z, int naturalGround) {
        for (int k=0; k<spurs.size(); k++) {
            Spur spur = spurs.get(k);
            if (spur.contains(x,z)) return spur.grade(x,z,naturalGround);
        }
        for (int k=0; k<platforms.size(); k++) {
            Site s = platforms.get(k);
            long d = Math.max(Math.abs((long)x-s.x), Math.abs((long)z-s.z));
            if (d>s.radius) continue;
            int slope = Math.max(0,(int)d-core(s.kind));
            return Math.clamp(naturalGround,s.y-1-slope,s.y-1+slope);
        }
        return naturalGround;
    }

    private static int core(Kind kind) { return kind==Kind.DEN ? 10 : kind==Kind.RUINS ? 7 : 5; }

    public boolean reserved(int x, int z) { return contains(sites,x,z); }

    /** Stable exclusion for caves and natural landmarks, even if construction is disabled. */
    public boolean reservedFull(int x, int z) { return contains(full,x,z); }

    private boolean contains(List<Site> sites, int x, int z) {
        for (int k=0; k<spurs.size(); k++) if (spurs.get(k).contains(x,z)) return true;
        for (int i = 0; i < sites.size(); i++) {
            Site p = sites.get(i);
            if (Math.abs((long)x-p.x) <= p.radius && Math.abs((long)z-p.z) <= p.radius) return true;
        }
        return false;
    }

    /**
     * Last resort only, on the main island. u points out to the sea and v runs along the shore.
     * V1 has R=2048, shore >= .76R and |shore'| <= .58R. The centre lies at floor(shore)-165
     * on a cardinal axis, radius >=1391. Even the rear corners (u=-25, |v|=25) stay outside
     * radius 1365. The shoreline variation across 25 blocks is <22. For |u|,|v|<=25 the
     * resulting inland depth lies strictly between 117 and 214, beyond the coast and before
     * salt. The taper |v|<=165-u keeps the seaward path dry all the way to the last beach step.
     */
    private record Spur(Site site, int ex, int ez) {
        static final int INSET = 165, WIDTH = 25;

        boolean contains(int x, int z) {
            long dx = (long)x-site.x, dz = (long)z-site.z;
            long u = dx*ex+dz*ez;
            return u>=-WIDTH && u<INSET && Math.abs(dz*ex-dx*ez)<=Math.min(WIDTH,INSET-u);
        }

        boolean overlaps(int x,int z,int r) {
            int dx = x-site.x, dz = z-site.z, u = dx*ex+dz*ez;
            return u>=-WIDTH-r && u<=INSET+r && Math.abs(dz*ex-dx*ez)<=WIDTH+r;
        }

        int grade(int x,int z,int natural) {
            int dx=x-site.x, dz=z-site.z, u=dx*ex+dz*ez, v=Math.abs(dz*ex-dx*ez);
            int top=site.y-1, r=site.radius, d=Math.max(Math.abs(u),v);
            if (d<=r) return top-Math.max(0,d-core(site.kind))/3;

            // Both sites lose exactly two levels by their edge. Continue in broad steps to
            // Y62. At least three dry columns stay open across the whole approach.
            int run=Math.max(0,u-r);
            double t=Math.min(1, (double)run/(INSET-3-r));
            int deck=top-2-(int)Math.round((top-64)*t);
            int path=Math.max(2,r-run/2), limit=Math.min(WIDTH,INSET-u);
            double side = (double)Math.max(0,v-path-1)/Math.max(1,limit-path-1);
            double rear = (double)Math.max(0,-u-r-1)/(WIDTH-r-1);
            double f=Math.max(side,rear);
            return deck+(int)Math.round((natural-deck)*f*f*(3-2*f));
        }
    }

    private static final class Survey {
        private static final int PRIMARY = 96;
        private static final int[] X = {1, 0, -1, 0}, Z = {0, 1, 0, -1};
        private final IslandTerrain terrain;
        private final DemonAtlas.Island island;
        private final List<Point> marks;
        private final long key;
        private final List<Site> chosen = new ArrayList<>(6);
        private final List<Site> platforms = new ArrayList<>(2);
        private final int[] previous = new int[37];
        private final int candidates, platformBudget;
        private final List<Spur> spurs = new ArrayList<>(2);

        Survey(DemonAtlas atlas, IslandTerrain terrain, int candidates, int platformBudget) {
            this.candidates = candidates;
            this.platformBudget = platformBudget;
            this.terrain = terrain;
            island = terrain.island();
            if (!(island.story() ? island.equals(atlas.main())
                    : atlas.wild(island.col(),island.row()).filter(island::equals).isPresent()))
                throw new IllegalArgumentException("Wrong atlas");
            marks = island.story() ? atlas.marks() : List.of();
            key = mix(atlas.seed() ^ 0x3b6738fbd4aa90d5L ^ ((long)island.col()<<32) ^ (island.row()&0xffffffffL));
        }

        List<Site> plan() {
            // Roll admission independently of placement, order, structure mode and nearby islands.
            if (island.story() || (mix(key+101)&1) == 0) inland(Kind.RUINS, 14, 1);
            if (island.story() || (mix(key+102)&3) == 0) inland(Kind.DEN, 18, 2);
            fall();
            inland(Kind.BONES, 11, 5);
            wreck();
            inland(Kind.HUNTERS, 9, 6);
            return List.copyOf(chosen);
        }

        private void inland(Kind kind, int radius, int domain) {
            // Seeded primary plots, then a finite co-prime walk over every cell of a
            // 40 x 40 reserve lattice. No later search when loading a chunk or opening a chest.
            long base = mix(key+domain);
            int span = island.radius()*7/10;
            int start = Math.floorMod(base, 1600);
            for (int n=0; n<Math.min(candidates, PRIMARY+1600); n++) {
                long h = mix(base + n);
                int x, z;
                if (n < PRIMARY) {
                    x = Math.floorMod((int)h, 2*span+1)-span;
                    z = Math.floorMod((int)(h>>>32), 2*span+1)-span;
                    if (island.story() && (kind == Kind.RUINS || kind == Kind.DEN)) {
                        Point startPoint = marks.get(n%4);
                        x = startPoint.x()-island.x() + x/3;
                        z = startPoint.z()-island.z() + z/3;
                    }
                } else {
                    int cell = (start+(n-PRIMARY)*673)%1600;
                    x = (2*(cell%40)-39)*span/40;
                    z = (2*(cell/40)-39)*span/40;
                }
                if (x*x+z*z > span*span) continue;
                x += island.x();
                z += island.z();
                if (!free(x,z,radius)) continue;
                Column c = terrain.sample(x,z);
                if (c.region() == Region.COAST || c.region() == Region.BLACKRIDGE) continue;
                if (kind == Kind.DEN && c.ground() < (n < PRIMARY ? 91 : 86)) continue;
                if (kind == Kind.RUINS && c.ground() < 82) continue;
                if (kind == Kind.BONES && n < PRIMARY && c.region() != Region.BADLANDS) continue;
                if (!plot(kind,x,z,radius,c)) continue;
                if ((kind == Kind.RUINS || kind == Kind.DEN) && !approach(x,z)
                        && !(island.story() && n>=PRIMARY+192 && beach(x,z))) continue;
                chosen.add(new Site(kind,x,c.ground()+1,z,radius));
                return;
            }
            if (island.story() && (kind==Kind.RUINS || kind==Kind.DEN))
                platform(kind,radius,base);
        }

        // Independent of the natural candidate budget. Start on the dry belt between the
        // cliff lip and the first salt, with short exits to the beach. Then check inner shelves.
        private void platform(Kind kind, int r, long base) {
            double phase = (mix(base+89)>>>11)*0x1.0p-53;
            for (int n=0; n<Math.min(2048,platformBudget); n++) {
                double angle = (phase+(n*797%2048)/2048.0)*2*Math.PI;
                double distance = island.shore(angle)-168-(n/512)*187;
                int x = island.x() + (int)Math.round(StrictMath.cos(angle)*distance);
                int z = island.z() + (int)Math.round(StrictMath.sin(angle)*distance);
                if (!free(x,z,r)) continue;
                Column c = terrain.sample(x,z);
                if (c.ground() < (kind==Kind.DEN ? 86 : 82) || c.region()==Region.BLACKRIDGE) continue;
                if (!plot(kind,x,z,r,c,true) || !(beach(x,z) || approach(x,z))) continue;
                Site site = new Site(kind,x,c.ground()+1,z,r);
                platforms.add(site);
                chosen.add(site);
                return;
            }
            spur(kind,r,base);
        }

        private void spur(Kind kind, int r, long base) {
            // RUINS is first and DEN second. Face away from the first site on each axis:
            // the two choices are guaranteed disjoint from it, including any outward ramp.
            Site first = chosen.isEmpty() ? null : chosen.getFirst();
            int east = first == null ? (int)(base&2) : first.x>island.x() ? 2 : 0;
            int south = first == null ? 1+(int)((base>>>1)&2) : first.z>island.z() ? 3 : 1;
            Spur a=bench(kind,r,east), b=bench(kind,r,south);
            Spur preferred = cost(a)<=cost(b) ? a : b;
            spurs.add(preferred);
            platforms.add(preferred.site);
            chosen.add(preferred.site);
        }

        private Spur bench(Kind kind,int r,int k) {
            int ex=X[k], ez=Z[k];
            int distance=(int)Math.floor(island.shore(StrictMath.atan2(ez,ex)))-Spur.INSET;
            int x=island.x()+ex*distance, z=island.z()+ez*distance;
            int y=Math.clamp(terrain.sample(x,z).ground(),kind==Kind.DEN ? 86 : 82,128);
            return new Spur(new Site(kind,x,y+1,z,r),ex,ez);
        }

        // Prefer the smaller earthworks. Terrain affects this choice, never its availability.
        private int cost(Spur spur) {
            int total=0;
            for (int u=-20; u<=156; u+=8) {
                for (int v=-8; v<=8; v+=8) {
                    int x=spur.site.x+u*spur.ex-v*spur.ez;
                    int z=spur.site.z+u*spur.ez+v*spur.ex;
                    int y=terrain.sample(x,z).ground();
                    total+=Math.abs(spur.grade(x,z,y)-y);
                }
            }
            return total;
        }

        private void wreck() {
            double phase = (mix(key+4)>>>11)*0x1.0p-53;
            for (int n=0; n<Math.min(candidates,512); n++) {
                double angle = (phase + (n*197%512)/512.0)*2*Math.PI;
                double distance = island.shore(angle) - 16;
                int x = island.x() + (int)Math.round(StrictMath.cos(angle)*distance);
                int z = island.z() + (int)Math.round(StrictMath.sin(angle)*distance);
                if (!free(x,z,8)) continue;
                Column c = terrain.sample(x,z);
                if (c.ground() > 65 || !plot(Kind.WRECK,x,z,8,c) || !beach(x,z)) continue;
                chosen.add(new Site(Kind.WRECK,x,c.ground()+1,z,8));
                return;
            }
            // Never place an optional wreck without a dry exit.
        }

        // Transects cross the dry wash. The actual square stays entirely on one dry bank.
        private void fall() {
            long base = mix(key+3);
            int span = island.radius()*7/10;
            for (int line=0; line<Math.min(candidates,128); line++) {
                long h = mix(base+line);
                int along = Math.floorMod(h, 2*span+1)-span;
                for (int d=-span; d<=span; d+=7) {
                    int cross = (h&1)==0 ? d : -d;
                    int x = island.x() + ((line&1)==0 ? along : cross);
                    int z = island.z() + ((line&1)==0 ? cross : along);
                    if (!terrain.sample(x,z).salt()) continue;
                    for (int j=0; j<4; j++) {
                        int k = (j+(int)(h>>>32))&3;
                        int t = 1;
                        while (t<36 && terrain.sample(x+t*X[k],z+t*Z[k]).salt()) t++;
                        if (t == 36) continue;
                        int a = x+(t+18)*X[k], b = z+(t+18)*Z[k];
                        if (!free(a,b,13)) continue;
                        Column c = terrain.sample(a,b);
                        int low = terrain.sample(a-13*X[k],b-13*Z[k]).ground();
                        int high = terrain.sample(a+13*X[k],b+13*Z[k]).ground();
                        if (high-low < 4 || !plot(Kind.SALT_FALL,a,b,13,c)) continue;
                        chosen.add(new Site(Kind.SALT_FALL,a,c.ground()+1,b,13));
                        return;
                    }
                    d += 14;
                }
            }
            // Do not add a clue when the wash or its walkable return path is missing.
        }

        private boolean free(int x, int z, int r) {
            for (Spur spur : spurs) if (spur.overlaps(x,z,r+16)) return false;
            for (Site p : chosen) {
                int gap = r+p.radius+128;
                if (Math.abs(x-p.x) <= gap && Math.abs(z-p.z) <= gap) return false;
            }
            if (!island.story()) return true;
            for (int i=0; i<marks.size(); i++) {
                Point a = marks.get(i);
                int dx=x-a.x(), dz=z-a.z();
                int margin = r+(i==0 ? 212 : i==1 ? 170 : 120);
                if (Math.abs(dx)<=margin && Math.abs(dz)<=margin) return false;
                if (i==0) continue;
                Point b = marks.get(i-1);
                double u=b.x()-a.x(), v=b.z()-a.z();
                double t=Math.clamp((dx*u+dz*v)/(u*u+v*v),0,1);
                double side=dx-u*t, ahead=dz-v*t;
                // The grade curves deviate by at most 29+38 blocks from their straight leg.
                int setback = 96+2*r;
                if (side*side+ahead*ahead <= setback*setback) return false;
                if (i==4) {
                    double length=Math.sqrt(u*u+v*v);
                    double forward=-(dx*u+dz*v)/length;
                    if (forward>=-64-r && forward<=760+r && Math.abs(dx*v-dz*u)/length<=440+2*r)
                        return false;
                }
            }
            return true;
        }

        // All corners and every interior cell, including the one-step return routes. Probe
        // the edges first so a rejected steep face does not cost a complete height scan.
        private boolean plot(Kind kind, int x, int z, int r, Column c) {
            return plot(kind,x,z,r,c,false);
        }

        private boolean plot(Kind kind, int x, int z, int r, Column c, boolean platform) {
            int y = c.ground();
            boolean coast = kind==Kind.WRECK;
            int limit = coast ? 2 : kind==Kind.SALT_FALL ? 10 : 5;
            if (!dry(c, coast)) return false;
            for (int k=0; k<4; k++) {
                Column edge = terrain.sample(x+r*X[k],z+r*Z[k]);
                if (!dry(edge,coast) || Math.abs(edge.ground()-y)>limit) return false;
            }
            int core = core(kind);
            if (!platform && kind!=Kind.SALT_FALL) {
                for (int dx=-core; dx<=core; dx+=core) {
                    for (int dz=-core; dz<=core; dz+=core) {
                        if (Math.abs(terrain.sample(x+dx,z+dz).ground()-y)>2) return false;
                    }
                }
            }
            for (int dz=-r; dz<=r; dz++) {
                int left = 0;
                for (int dx=-r; dx<=r; dx++) {
                    Column p = terrain.sample(x+dx,z+dz);
                    int top = p.ground();
                    if (!dry(p,coast) || Math.abs(top-y)>limit) return false;
                    if (!platform && kind!=Kind.SALT_FALL && Math.abs(dx)<=core && Math.abs(dz)<=core
                            && Math.abs(top-y)>2) return false;
                    if (dx>-r && Math.abs(top-left)>1) return false;
                    if (dz>-r && Math.abs(top-previous[dx+r])>1) return false;
                    previous[dx+r]=left=top;
                }
            }
            return true;
        }

        private static boolean dry(Column p, boolean coast) {
            return p.blend()==1 && !p.sea() && !p.salt() && !p.trail() && (p.region()==Region.COAST)==coast;
        }

        // A constructive witness: follow cardinal unit steps from an existing route mark,
        // or reach a dry, walkable sea-level landing on an exploration island.
        private boolean approach(int x, int z) {
            if (!island.story()) return beach(x,z);
            Point near = marks.getFirst();
            int shortest = Integer.MAX_VALUE;
            for (int i=0; i<4; i++) {
                Point p = marks.get(i);
                int distance = Math.abs(x-p.x())+Math.abs(z-p.z());
                if (distance < shortest) {
                    shortest = distance;
                    near = p;
                }
            }
            if (walk(x,z,near.x(),near.z(),false)) return true;
            // Check both L-shaped alternatives, which can skirt an intervening cliff.
            return walk(x,z,near.x(),z,false) && walk(near.x(),z,near.x(),near.z(),false)
                    || walk(x,z,x,near.z(),false) && walk(x,near.z(),near.x(),near.z(),false);
        }

        private boolean beach(int x, int z) {
            int dx=x-island.x(), dz=z-island.z();
            if (dx==0 && dz==0) return false;
            double factor = (island.radius()+2)/Math.sqrt((double)dx*dx+(double)dz*dz);
            return walk(x,z,island.x()+(int)Math.round(dx*factor),
                    island.z()+(int)Math.round(dz*factor),true);
        }

        private boolean walk(int x, int z, int ex, int ez, boolean water) {
            int ax=Math.abs(ex-x), az=Math.abs(ez-z);
            int sx=Integer.compare(ex,x), sz=Integer.compare(ez,z);
            int error=0, y=terrain.sample(x,z).ground();
            for (int i=0; i<ax+az; i++) {
                if ((error<=0 && x!=ex) || z==ez) {
                    x+=sx;
                    error+=az;
                } else {
                    z+=sz;
                    error-=ax;
                }
                Column p=terrain.sample(x,z);
                if (p.sea()) return water && y==62;
                if (Math.abs(p.ground()-y)>1) return false;
                y=p.ground();
            }
            return !water;
        }

        private static long mix(long x) {
            x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
            x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
            return x ^ (x >>> 31);
        }
    }
}
