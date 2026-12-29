package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;

/**
 * Frozen island relief in absolute block coordinates. Sample once per X/Z column.
 * ground is the last solid block, not feet Y or a heightmap's first free Y.
 * At blend=0 ignore the entire column. In the outer blend, first interpolate
 * ground against the unmodified bed, then resolve the actual water cap once.
 */
public final class IslandTerrain {
    public enum Region { COAST, BADLANDS, MESA, CANYON, BLACKRIDGE }
    /** washEdge is signed distance to the modelled salt margin in blocks, or 99 outside its bank. */
    public record Column(Region region, int ground, boolean salt, boolean trail, double blend, boolean sea,
                         double washEdge) {
        public Column(Region region, int ground, boolean salt, boolean trail, double blend, boolean sea) {
            this(region,ground,salt,trail,blend,sea,99);
        }
    }

    private static final Column OUTSIDE = new Column(Region.COAST, 62, false, false, 0, false);
    private static final double OUTER_FADE = 256;
    private static final int[] GRADES = {74, 96, 83, 86, 137};
    private final DemonAtlas.Island island;
    private final long seed;
    private final double east, south, ringX, ringZ, ringRadius, fork, upland, wakeU;
    private final double spurX, spurZ, stretch, washGrade;
    private final DemonAtlas.Point[] marks;
    private final Leg[] legs;

    public IslandTerrain(DemonAtlas atlas, DemonAtlas.Island island) {
        this.island = island;
        // Domain and cell are stable even when neighbours are skipped. No save UUID or story state.
        seed = mix(atlas.seed() ^ 0x92b136bd430d72a9L ^ ((long) island.col() << 32) ^ (island.row() & 0xffffffffL));
        double r = island.radius();
        fork = (.08 + .10 * value(seed + 1)) * r;
        upland = 1 + .17 * value(seed + 2);
        washGrade = .19 * value(seed + 8);
        if (island.story()) {
            if (!atlas.main().equals(island)) throw new IllegalArgumentException("Not this atlas's story island");
            marks = atlas.marks().toArray(DemonAtlas.Point[]::new);
            legs = new Leg[marks.length - 1];
            for (int i = 0; i < legs.length; i++)
                legs[i] = new Leg(marks[i], marks[i+1], GRADES[i], GRADES[i+1], seed + 300 + 2*i);
            // Aim the basin along the local approach, with a natural break in the ridge at the pass.
            double x = marks[0].x() - island.x(), z = marks[0].z() - island.z();
            double length = Math.sqrt(x*x + z*z);
            wakeU = length;
            spurX = spurZ = stretch = 0;
            east = x / length;
            south = z / length;
            ringRadius = 265 + 30 * value(seed + 3);
            x = marks[4].x() - marks[3].x();
            z = marks[4].z() - marks[3].z();
            length = Math.sqrt(x*x + z*z);
            ringX = marks[4].x() - island.x() + ringRadius * x / length;
            ringZ = marks[4].z() - island.z() + ringRadius * z / length;
        } else {
            marks = new DemonAtlas.Point[0];
            legs = new Leg[0];
            wakeU = 0;
            double wind = value(seed + 4) * Math.PI;
            east = StrictMath.cos(wind);
            south = StrictMath.sin(wind);
            ringRadius = (.207 + .052 * value(seed + 5)) * r;
            double arc = wind + 2.38 + .25 * value(seed + 6);
            double offset = (.27 + .068 * value(seed + 7)) * r;
            ringX = StrictMath.cos(arc) * offset;
            ringZ = StrictMath.sin(arc) * offset;
            // A wind gap in a skewed arc, so wild basins do not repeat the city silhouette.
            double breach = wind + Math.PI * value(seed + 9);
            spurX = StrictMath.cos(breach);
            spurZ = StrictMath.sin(breach);
            stretch = .16 + .12 * value(seed + 10);
        }
    }

    public DemonAtlas.Island island() { return island; }

    /** Unwarped basin centre in the absolute column coordinates used by sample(). */
    public double nominalRingX() { return island.x() + ringX; }
    public double nominalRingZ() { return island.z() + ringZ; }

    public Column sample(int x, int z) {
        double dx = (double) x - island.x(), dz = (double) z - island.z();
        double squared = dx*dx + dz*dz, reach = island.reach(), r = island.radius();
        if (squared >= reach*reach) return OUTSIDE;
        double distance = Math.sqrt(squared);
        // The .76R lower bound lets us skip all polar functions in the interior.
        double inland = distance < .76*r - 260 ? 260
                : distance >= r + 256 ? -256 : island.shore(StrictMath.atan2(dz, dx)) - distance;
        if (inland < 0) {
            // The entire R+256 .. R+1280 annulus is wet and fully owned.
            double bed = 41 + 5 * noise(1, dx/180, dz/180) + 2 * noise(2, dx/54, dz/54);
            double shelf = step(-inland / 256);
            double bottom = lerp(61 - 6 * step(-inland / 38), bed, shelf);
            return new Column(Region.COAST, round(bottom), false, false,
                    step((reach-distance) / OUTER_FADE), true);
        }

        double u = dx * east + dz * south, v = dz * east - dx * south;
        double coarse = noise(3, u/290, v/242);
        double warp = noise(4, u/185, v/213);
        double a = u + 67 * warp, b = v + 64 * coarse;
        double relief = noise(5, a/87, b/71);
        double fold = noise(6, a/42, b/36);
        double detail = noise(7, u/18, v/13);

        // One broken annular crest; the basin remains dry. Vary the two sides of each ridge.
        double rx = dx - ringX + 38 * warp, rz = dz - ringZ + 49 * coarse;
        double along = rx * spurX + rz * spurZ, across = rz * spurX - rx * spurZ;
        double radius = island.story() ? hyp(rx,rz) : hyp(along * (1-stretch), across * (1+stretch));
        double radial = radius - ringRadius + 22 * relief;
        double width = 105 + .035*r + 34*fold;
        double ridge = step(1 - Math.abs(radial) / width);
        if (!island.story()) {
            double gap = (along - .38*Math.abs(across)) / ringRadius + .28*warp + .18*relief;
            ridge *= 1 - step((gap-.30)/.53);
        }
        double rise = 59 + 22 * coarse + 13 * relief + 5 * fold;
        // Low-frequency warped bands are both the biome field and the heights' envelopes.
        // Two broad lobes ensure even the smaller islands have a shelf and a ravine belt.
        double mesa = noise(8, a/327, b/302) + .23 * relief;
        double gorge = noise(9, a/350, b/223) + .18 * fold;
        mesa = Math.max(mesa, 1 - hyp(a-.32*r, b-.06*r) / (.22*r));
        gorge = Math.max(gorge, 1 - hyp(a+.20*r, b+.23*r) / (.24*r));
        if (island.story()) {
            double wake = hyp(x-marks[0].x(), z-marks[0].z());
            double plain = step((wake-84 + 22*warp + 15*fold)/117);
            mesa = lerp(-.2, mesa, plain);
            gorge = lerp(-.2, gorge, plain);
            double travel = Math.min(hyp(x-marks[2].x(), z-marks[2].z()), hyp(x-marks[3].x(), z-marks[3].z()));
            gorge = Math.max(gorge, 1 - travel / (199 + 45*fold + 32*relief));
        }
        double canyon = step((gorge-.035)/.51);
        double terrace = step((mesa-.04)/.52) * (1 - canyon);
        Region region = ridge > .21 ? Region.BLACKRIDGE : canyon > .36 ? Region.CANYON
                : terrace > .34 ? Region.MESA : Region.BADLANDS;

        // Wind-cut benches, broad at the top and broken along their leading edges.
        double height = 86 + 7*coarse + 4*relief + 1.65*fold + .7*detail;
        double cap = 20 + 13*warp + 7*relief + 2.6*fold;
        double seam = Math.abs(noise(10, (a+.33*b)/130, b/58)) + .07 * detail;
        double face = 4*step((seam-.12)/.09) + 9*step((seam-.25)/.075)
                + 5*step((seam-.37)/.09) + 11*step((seam-.48)/.115) + 6*step((seam-.66)/.1);
        height += upland * (terrace * cap + canyon * (face - 3 + 7*relief));
        height += ridge * rise;
        double ledge = 5.6 + 1.7 * warp;
        double layer = height + 2 * fold + .018*u;
        double fraction = layer / ledge - Math.floor(layer / ledge);
        height += (.21 + .58*Math.max(terrace, Math.max(canyon, ridge))) * ledge
                * (step((fraction-.33)/.34) - fraction);

        // Broken scarps on exposed ridges. Broad lobes pick the faces, a narrower
        // cross-grain cut interrupts their otherwise parallel benches.
        double exposed = step((Math.max(canyon,ridge)-.24)/.58);
        if (exposed>0) {
            double vein = noise(13,(a+.42*b)/36,(b-.18*a)/20) + .24*fold;
            double rill = noise(14,(u+.35*v)/24,(v-.3*u)/13);
            height += exposed * (3.4*(step((vein-.05)/.19)-.46) + 1.8*rill
                    - 2.9*step((.19-Math.abs(vein+.28+.15*rill))/.14));
        }

        // Dry salt beds taper before the marine shelf. This bit marks the surface only.
        double channel = channel(u, v, r, detail);
        double basin = step((inland-117)/120) * (1-step(ridge/.68));
        if (channel < 78 && basin > 0) {
            double floor = 76 + 1.6 * noise(11, u/155, v/127) + .45*fold;
            double bank = step(channel/18) * (3.9 + fold + .65*detail);
            height = lerp(height, floor + bank, basin * step((78-channel)/74));
        }
        double edge = channel <= 8 && basin > .93 ? channel : 99;
        height = Math.max(73, height);
        if (inland < 140) {
            double windward = step((noise(12,u/256,v/231) + .2 * coarse - .16)/.46);
            double low = 62 + 3*step(inland/36);
            double cliff = windward * (13 + 4*relief) * step((inland-8-3*fold)/8);
            height = lerp(low + cliff, height, step((inland-18)/122));
            if (inland < 79 + 28*warp + 9*relief) region = Region.COAST;
        }
        if (region == Region.COAST) edge=99;
        if (!island.story()) return land(region,height,edge,false);
        return route(x,z,region,height,edge,fold,relief);
    }

    private double channel(double u, double v, double r, double detail) {
        double broad = noise(20,u/198,v/390);
        double bend = noise(21,u/68,v/196);
        double stream = .095*r + 126*broad + 35*bend + 6*detail;
        if (island.story()) {
            double gap = Math.abs(u - wakeU);
            stream = lerp(36 + 14*bend + 3*detail, stream, step((gap-42)/212));
        }
        double divide = step((fork-u)/(.35*r));
        double tributary = stream - divide * (.36*r + 120*noise(22,u/175,v/293) + 29*bend);
        // Alternating constrictions and deposits have a shorter scale than the meander.
        double fan = noise(25,(u+.16*v)/24,v/34);
        double bar = noise(26,(u-.24*v)/12,v/19);
        double width = Math.clamp(6.7 + 3.4*noise(23,u/79,v/83) + 4.9*fan
                + 1.85*bar + .75*detail, 2.7, 15);
        stream += 2.4*bar;
        tributary += 2.4*bar;
        double distance = Math.min(Math.abs(v-stream)-width, Math.abs(v-tributary)-.78*width);
        // A smaller dry wash on the opposite slope terminates in a shallow salt pan.
        double wash = v + .395*r + washGrade*u + 83*noise(24,u/172,v/323) + 24*bend;
        double pan = step(1-hyp(u+.03*r, wash)/78);
        return Math.min(distance, Math.abs(wash)-width*.61-24*pan);
    }

    private Column route(int x, int z, Region region, double height, double edge, double fold, double relief) {
        // Grade across, not along, the settlement. The full 221 x 193 reservation lies
        // inside this ellipse. Keep the cut-and-fill of individual houses out of this pass.
        double vx = x-marks[1].x(), vz = z-marks[1].z();
        double rim = hyp(vx/159, vz/139) - 1;
        double nearest = Double.POSITIVE_INFINITY, road = 0, halfWidth = 2.8;
        Leg pass = legs[legs.length-1];
        for (Leg leg : legs) {
            double px = x-leg.x, pz = z-leg.z;
            double along = px * leg.east + pz * leg.south;
            if (along < -90 || along > leg.length + 90) continue;
            double across = pz * leg.east - px * leg.south;
            if (Math.abs(across) > 150) continue;
            double t = Math.clamp(along / leg.length, 0, 1);
            double bump = 4*t*(1-t);
            double lateral = across - bump*bump*(leg.arc + leg.turn*(2*t-1));
            double remaining = leg.length*(1-t);
            if (leg == pass) {
                // Follow a pair of alternating spurs. Retain the exact stop and lookout.
                double curve = 6.5*StrictMath.sin(remaining/12.5) + 2.2*StrictMath.sin(remaining/22);
                lateral -= Math.copySign(1,leg.turn)*step(along/55)*curve;
            }
            double d = hyp(lateral, along - t*leg.length);
            if (d < nearest) {
                nearest = d;
                if (leg == pass) {
                    double width = 1.52 + .66*noise(30,remaining/18,.36) + .17*fold;
                    halfWidth = lerp(1.04,Math.clamp(width,1.10,1.99),step(remaining/21));
                }
                road = lerp(leg.before, leg.after, step((along-22)/(leg.length-44)));
            }
        }
        double camp = hyp(x-marks[0].x(), z-marks[0].z());
        if (camp < 208) {
            // A continuous line of shoulders hides the sea even on the shallow side of the basin.
            double rise = step((camp-36)/80) * step((208-camp)/62);
            height = Math.max(height, 74 + rise * (10 + 3*fold));
            if (camp < 61) height = lerp(GRADES[0],height,step((camp-7)/54));
        }
        boolean trail = nearest <= halfWidth;
        if (nearest < 90) {
            double shoulder = 31 + .66*Math.abs(height-road);
            if (halfWidth<2.8) shoulder += 7.5*fold + 4*relief;
            height = lerp(height, road, step(1-(nearest-5)/Math.min(85,shoulder)));
            if (nearest < 6) edge = 99;
        }
        if (camp <= 7) {
            height = GRADES[0];
            edge = 99;
        }
        // Weather the outer edge but preserve a continuous grade at both road crossings.
        double erosion = step((nearest-7)/40) * (.11*fold + .09*relief);
        double village = 1 - step(rim / (.49+erosion));
        if (village > 0) {
            // The locked household plots sit on rolling, broken shelves. Fade the
            // relief under the meeting point and before the two trail crossings.
            double ridge = noise(31,(vx+.42*vz)/35,(vz-.18*vx)/41);
            double cut = noise(32,(vx-.27*vz)/18,(vz+.31*vx)/20);
            double roll = 2.65*ridge + 1.15*cut + 1.35*(step((cut+.34)/.83)-.5) + .56*fold;
            double variable = step((hyp(vx,vz)-5)/25)*(1-step((rim-.04)/.31));
            double villageHeight = GRADES[1] + .052*vx - .102*vz + roll*variable;
            height = lerp(height, villageHeight, village);
            if (village > .3) region = Region.MESA;
            if (village > .08) edge = 99;
        }
        // Open the pass towards the basin, continuing the final approach. Keep the
        // first three blocks of the lip intact, then lower the near ridge below the sightline.
        double px = x-marks[4].x(), pz = z-marks[4].z();
        double forward = px*pass.east + pz*pass.south;
        if (forward > -52 && forward < 220) {
            double side = Math.abs(pz*pass.east - px*pass.south);
            double breakWidth = 9 + Math.max(0,forward)*(.29 + .06*fold);
            double gap = step((forward+52)/55) * step((220-forward)/84)
                    * step(1-(side-breakWidth)/(53+16*relief));
            double floor = Math.max(96, GRADES[4] - .34*Math.max(0,forward-3))
                    - (4 + 2.5*relief + 1.5*fold)*step((forward-14)/89);
            height = lerp(height, Math.min(height,floor), gap);
        }
        return land(region,height,height < 81.5 ? edge : 99,trail);
    }

    private static final class Leg {
        final int x, z, before, after;
        final double length, east, south, arc, turn;

        Leg(DemonAtlas.Point start, DemonAtlas.Point end, int before, int after, long seed) {
            x = start.x();
            z = start.z();
            this.before = before;
            this.after = after;
            length = hyp(end.x()-x, end.z()-z);
            east = (end.x()-x)/length;
            south = (end.z()-z)/length;
            arc = 29*value(seed);
            turn = 38*value(seed+1);
        }
    }

    private static Column land(Region region, double height, double edge, boolean trail) {
        return new Column(region,round(height),edge<0,trail,1,false,edge);
    }

    private static int round(double level) { return (int) Math.floor(level+.5); }
    private static double hyp(double a, double b) { return Math.sqrt(a*a + b*b); }
    private static double lerp(double a, double b, double f) { return a + (b-a)*f; }
    private static double step(double t) {
        t = Math.clamp(t, 0, 1);
        return t*t*(3-2*t);
    }

    // Coordinate hash on a smooth lattice. No mutable RNG or finite repeating texture.
    private static long mix(long x) {
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return x ^ (x >>> 31);
    }
    private static double value(long x) { return (mix(x) >>> 11) * 0x1.0p-52 - 1; }

    private double noise(int id, double x, double z) {
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double f = step(x-i), g = step(z-j);
        long east = 0x9e3779b97f4a7c15L, south = 0xc2b2ae3d27d4eb4fL;
        long origin = (seed ^ (id*0x632be59bd9b4e019L)) + i*east + j*south;
        return lerp(lerp(value(origin), value(origin+east), f),
                lerp(value(origin+south),value(origin+south+east),f),g);
    }
}
