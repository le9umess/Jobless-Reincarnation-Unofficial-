package dev.joblessreincarnation.worldgen.demon.caves;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;

/** Local u runs along the strike, v across it. Heights always denote solid tops. */
final class CavePlan {
    static final int U = 64, V = 24;
    private static final long GOLDEN = 0x9e3779b97f4a7c15L;

    record Site(int x, int z, int dx, int dz, int grade, int sideGrade) {
        int x(int u, int v) { return x + dx*u - dz*v; }
        int z(int u, int v) { return z + dz*u + dx*v; }
        int u(int wx, int wz) { return (wx-x)*dx + (wz-z)*dz; }
        int v(int wx, int wz) { return (wz-z)*dx - (wx-x)*dz; }
    }

    /** A short flight with independently sampled landing levels. */
    static final class Lane {
        final int from, to, v, sign;
        private final int[] tops;
        Lane(int v, int... profile) {
            this.v = v;
            from = profile[0];
            to = profile[profile.length-2];
            sign = Integer.signum(to-from);
            tops = new int[Math.abs(to-from)+1];
            for (int i=2; i<profile.length; i+=2) {
                int u = profile[i-2], y = profile[i-1];
                int n = sign*(profile[i]-u), rise = profile[i+1]-y;
                if (n<=0 || Math.abs(rise)>n) throw new IllegalArgumentException("Non-walkable cave flight");
                for (int j=0; j<=n; ++j)
                    tops[sign*(u-from)+j] = y + Math.floorDiv(rise*j+n/2,n);
            }
        }
        boolean has(int u) { return (u-from)*sign>=0 && (to-u)*sign>=0; }
        int y(int u) { return tops[sign*(u-from)]; }
    }

    final long seed;
    final int mode, shell, fan, bridge;
    final Site site;
    final Lane entry, spur, span, deep;
    final List<Lane> tunnels;
    final int[] frames;

    CavePlan(DemonAtlas atlas, IslandTerrain terrain, IslandSites occupied) {
        var island = terrain.island();
        long cell = (long)island.col()<<32 ^ (island.row() & 0xffffffffL);
        seed = atlas.seed() ^ mix(cell);
        mode = (int)Long.remainderUnsigned(mix(seed ^ GOLDEN),3L);
        int start = switch (mode) { case 0 -> -9; case 1 -> 56; default -> -56; };
        int lip = mode==1 ? -10 : -7;
        int exit = mode==0 ? 56 : mode==1 ? -55 : -46;
        fan = mode==1 ? 14 : mode==0 ? -52 : -7;
        shell = mode==1 ? 22 : mode==0 ? -43 : -17;
        bridge = mode==1 ? 9 : mode==0 ? 0 : 17;
        site = choose(terrain, start, lip, exit, occupied);
        int y = site.grade;
        int ledge = y-(mode==1 ? 20 : mode==0 ? 22 : 23);
        int end = y-Math.clamp(y-16,66,74);
        int shoulder = mode==1 ? 31 : mode==0 ? -34 : -26;
        entry = new Lane(lip, start,y,shoulder,ledge,fan,ledge);
        spur = new Lane(lip-10,start,site.sideGrade,shoulder,ledge,fan,ledge);
        if (mode==0) {
            // Long descending trestle between the west shell and the east fault.
            span = deep = new Lane(8,fan,ledge,-36,y-25,-13,y-39,13,y-39,26,y-50,51,end,exit,end);
            tunnels = List.of(span);
            frames = new int[]{-24,-12,12,23};
        } else if (mode==1) {
            // Switch back twice, passing a long, level truss over a deep fissure.
            Lane gallery = new Lane(0,fan,ledge,18,ledge,41,y-32,46,y-32);
            span = deep = new Lane(10,46,y-32,22,y-37,-4,y-37,-22,y-53,-47,end,exit,end);
            tunnels = List.of(gallery,span);
            frames = new int[]{21,-3,-17};
        } else {
            // Lift the wooden crossing into the upper gallery. The lower drift
            // returns underneath it to a low lens below the fossil terrace.
            span = new Lane(-7,fan,ledge,5,y-34,29,y-34,47,y-45,51,y-45);
            deep = new Lane(9,51,y-45,27,y-52,9,y-55,-10,y-58,-29,end,exit,end);
            tunnels = List.of(span,deep);
            frames = new int[]{5,29,40};
        }
    }

    boolean inside(int u, int v) { return u>=-U && u<U && v>=-V && v<V; }

    int bend(int u) {
        // One-cell transitions, including the joins with the two return routes.
        return (int)StrictMath.rint(1.14*StrictMath.sin((u+(seed&127))*.13));
    }

    private record Choice(Site site, int score) {}

    private Site choose(IslandTerrain terrain, int start, int v, int exit, IslandSites occupied) {
        var island = terrain.island();
        // The entire 128 x 48 reserve lies deep inside .76R. Its inner edge on
        // the story island is >1,037 from centre, outside all waypoints and arcs.
        long salt = mix(seed ^ 0x7815c07f915e0a41L);
        double phase = (salt>>>11)*0x1.0p-53*2*StrictMath.PI;
        var choices = new ArrayList<Choice>(16);
        for (int i=0; i<16; i++) {
            long bits = mix(salt+i*GOLDEN);
            double angle = phase+i*(2*StrictMath.PI/16);
            double distance = island.radius()*(.54+.03*((bits>>>11)*0x1.0p-53));
            int x = island.x()+(int)StrictMath.rint(distance*StrictMath.cos(angle));
            int z = island.z()+(int)StrictMath.rint(distance*StrictMath.sin(angle));
            int dx = switch ((int)bits&3) { case 0 -> 1; case 2 -> -1; default -> 0; };
            int dz = switch ((int)bits&3) { case 1 -> 1; case 3 -> -1; default -> 0; };
            var at = new Site(x,z,dx,dz,0,0);
            int front = v+bend(start);
            var a = terrain.sample(at.x(start,front),at.z(start,front));
            int b = height(terrain,at,start,front-10);
            int c = height(terrain,at,start-Integer.signum(fan-start),front);
            int m = height(terrain,at,bridge,mode==2?-7:8);
            int d = height(terrain,at,exit,9);
            int y = a.ground();
            int score = 14*Math.abs(c-y) + 8*Math.abs(b-y) + Math.abs(y-83)
                    + 6*Math.max(0,y-90) + Math.max(0,y+1-d) + Math.max(0,y-8-m)
                    - (a.salt()?18:0) - (a.region()==IslandTerrain.Region.CANYON?10:0);
            choices.add(new Choice(new Site(x,z,dx,dz,y,Math.clamp(b,y-2,y+2)),score));
        }
        choices.sort(Comparator.comparingInt(Choice::score));
        for (var choice : choices) {
            if (occupied==null || clear(choice.site,occupied)) return choice.site;
        }
        // Future, denser layouts must never punch a hole through a settlement.
        throw new NoRoom();
    }

    static final class NoRoom extends RuntimeException {}

    private static boolean clear(Site at, IslandSites occupied) {
        // Once per candidate, with the complete survey even when buildings are off.
        // Test the entire reserve so a corner overlap cannot seal a landing.
        for (int u=-U; u<U; u++) {
            for (int v=-V; v<V; v++) {
                if (occupied.reservedFull(at.x(u,v),at.z(u,v))) return false;
            }
        }
        return true;
    }

    private static int height(IslandTerrain terrain, Site at, int u, int v) {
        return terrain.sample(at.x(u,v),at.z(u,v)).ground();
    }

    static long mix(long x) {
        x=(x ^ (x>>>30))*0xbf58476d1ce4e5b9L;
        x=(x ^ (x>>>27))*0x94d049bb133111ebL;
        return x ^ (x>>>31);
    }
}
