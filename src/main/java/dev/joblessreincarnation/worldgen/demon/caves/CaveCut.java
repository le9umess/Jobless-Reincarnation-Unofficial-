package dev.joblessreincarnation.worldgen.demon.caves;

import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static dev.joblessreincarnation.worldgen.demon.caves.CaveCut.Tile.*;

/** Transient per-chunk brush. No mutable noise stream, chunk reads or neighbour writes. */
final class CaveCut {
    enum Tile {
        AIR, SHALE, HARDPAN, SALT, HALITE, CHALK, BASALT, GRAVEL, VIOLET, DUST,
        FOSSIL, SALT_ORE, IRON, GLOW,
        PLANK, BEAM, POST, BRACE_LEFT, BRACE_RIGHT, LAMP_LEFT, LAMP_RIGHT, LADDER
    }

    interface Sink { void set(int x, int y, int z, Tile tile); }

    record Cell(int x, int y, int z, Tile tile) {}
    record Niche(int x, int y, int z, List<Cell> cells) {}

    private final CavePlan plan;
    private final boolean built;
    private final Tile[] strip = new Tile[384];
    private int first = 320, last = -65;
    private int u, v, surface, grain;

    CaveCut(CavePlan plan, boolean built) {
        this.plan = plan;
        this.built = built;
    }

    void chunk(IslandTerrain terrain, int minX, int minZ, Sink sink) {
        for (int x=minX; x<minX+16; x++) {
            for (int z=minZ; z<minZ+16; z++) {
                column(terrain,x,z,sink);
            }
        }
    }

    private void column(IslandTerrain terrain, int x, int z, Sink sink) {
        u = plan.site.u(x,z);
        int raw = plan.site.v(x,z);
        if (!plan.inside(u,raw)) return;
        v = raw-plan.bend(u);
        var column = terrain.sample(x,z);
        if (column.blend()!=1 || column.sea() || column.trail()) return;
        surface = column.ground();
        grain = grainAt(v);
        carve(column.salt());
        if (last<first) return;
        for (int y=first; y<=last; y++) {
            Tile t = strip[y+64];
            if (t!=null) sink.set(x,y,z,t);
        }
        Arrays.fill(strip,first+64,last+65,null);
        first=320;
        last=-65;
    }

    /** Inspect the existing bench after lower, upper and transverse cuts have all run. */
    Optional<Niche> maintenanceNiche(IslandTerrain terrain) {
        if (!built) return Optional.empty();
        for (int side : new int[]{4,-4}) {
            int strike=plan.bridge+side;
            if (!plan.span.has(strike-1) || !plan.span.has(strike+1)) continue;
            int floor=plan.span.y(strike)-6;
            int rawWalk=plan.span.v+plan.bend(strike)-5;
            var cells=new ArrayList<Cell>(32);
            Tile lamp=plan.span.sign>0?LAMP_LEFT:LAMP_RIGHT;
            if (!matches(terrain,strike,rawWalk-3,floor,cells,GRAVEL,POST,POST,POST,POST,BEAM)
                    || !matches(terrain,strike,rawWalk-2,floor,cells,GRAVEL,AIR,AIR,AIR,AIR,BEAM)
                    || !matches(terrain,strike,rawWalk-1,floor,cells,GRAVEL,AIR,AIR,AIR,AIR,BEAM)
                    || !matches(terrain,strike,rawWalk,floor,cells,GRAVEL,AIR,AIR,AIR,lamp,BEAM)) continue;

            // Keep both steps on the open drift at a fixed raw lateral coordinate,
            // including across a one-column change in the survey's bend.
            int previous=plan.span.y(strike-1)-Math.clamp(10-Math.abs(side-1),0,7);
            int next=plan.span.y(strike+1)-Math.clamp(10-Math.abs(side+1),0,7);
            if (Math.abs(previous-floor)>1 || Math.abs(next-floor)>1
                    || !matches(terrain,strike-1,rawWalk,previous,cells,GRAVEL,AIR,AIR,AIR)
                    || !matches(terrain,strike+1,rawWalk,next,cells,GRAVEL,AIR,AIR,AIR)) continue;
            return Optional.of(new Niche(plan.site.x(strike,rawWalk-2),floor+1,
                    plan.site.z(strike,rawWalk-2),List.copyOf(cells)));
        }
        return Optional.empty();
    }

    private boolean matches(IslandTerrain terrain, int strike, int lateral, int floor, List<Cell> cells, Tile... expected) {
        int x=plan.site.x(strike,lateral), z=plan.site.z(strike,lateral);
        var actual=new Tile[expected.length];
        column(terrain,x,z,(wx,y,wz,tile)->{
            int i=y-floor;
            if (i>=0 && i<actual.length) actual[i]=tile;
        });
        if (!Arrays.equals(expected,actual)) return false;
        for (int i=0; i<actual.length; ++i) cells.add(new Cell(x,floor+i,z,actual[i]));
        return true;
    }

    private int grainAt(int lateral) {
        return (int)CavePlan.mix(plan.seed ^ ((long)u<<32) ^ (lateral&0xffffffffL));
    }

    private void set(int y, Tile t) { fill(y,y,t); }

    private void fill(int lo, int hi, Tile tile) {
        if (lo>hi) return;
        first = Math.min(first,lo);
        last = Math.max(last,hi);
        Arrays.fill(strip,lo+64,hi+65,tile);
    }

    private void gallery(int floor, int roof, Tile tread, Tile rock, boolean daylight) {
        // Open a thin lip rather than leave an unsupported one-block cap overhead.
        boolean open = daylight || roof>=surface-1;
        fill(Math.min(surface-1,floor-2),floor-1,rock);
        set(floor,tread);
        fill(floor+1,open ? Math.max(surface+1,roof) : roof,AIR);
        if (!open) set(roof+1,rock);
    }

    private void carve(boolean saltBed) {
        for (CavePlan.Lane lane : plan.tunnels) {
            if (!lane.has(u)) continue;
            int w = v-lane.v;
            if (lane==plan.span && Math.abs(u-plan.bridge)<=11) bridge(lane,w);
            else if (lane==plan.deep && Math.abs(u-lane.to)<=28) chamber(lane,w);
            else mine(lane,w);
        }
        upper(plan.entry,false,saltBed);
        upper(plan.spur,true,saltBed);

        // Each hairpin has a level transverse shelf. Keep it open when
        // structures are disabled and at the seam between any two chunks.
        link(plan.spur,plan.tunnels.getFirst());
        if (plan.tunnels.size()>1) link(plan.tunnels.getFirst(),plan.deep);
    }

    private void link(CavePlan.Lane a, CavePlan.Lane b) {
        if (Math.abs(u-a.to)>1 || v<Math.min(a.v,b.v)-1 || v>Math.max(a.v,b.v)+1) return;
        if (u!=a.to && b.has(u) && b.y(u)!=a.y(a.to) && Math.abs(v-b.v)<=2) return;
        int h=a.y(a.to);
        gallery(h,h+6,a==plan.spur?SHALE:GRAVEL,a==plan.spur?SHALE:BASALT,false);
    }

    private void upper(CavePlan.Lane lane, boolean secondary, boolean saltBed) {
        int w=v-lane.v, n=(u-lane.from)*lane.sign;
        if (n>=-2 && n<9) {
            mouth(lane,n,w,secondary,saltBed);
            return;
        }
        if (!lane.has(u)) return;
        int h=lane.y(u), r=u-plan.shell;
        if (!secondary && Math.abs(r)<=8 && w>=-4 && w<=5) {
            int base=plan.entry.y(plan.fan);
            // Spiral ribs are a cross-section of the wall, not a floating disk.
            if (w==-4) {
                double stretch = plan.mode==2 ? 1.33 : plan.mode==1 ? .90 : 1.06;
                double x=r/stretch;
                for (int i=1; i<=17; i++) {
                    double y=i-9+r*(plan.mode==1?-.14:.07);
                    double radius=Math.sqrt(x*x+y*y);
                    double angle=StrictMath.atan2(y,x);
                    double phase=StrictMath.log1p(radius/3)*1.45+(plan.mode==1?1:-1)*angle/(2*Math.PI);
                    Tile material=radius<.85 ? FOSSIL : radius>7.2 ? SHALE
                            : phase-Math.floor(phase)<.18 ? SHALE
                            : (i*3+u*2)%7==0 ? FOSSIL : CHALK;
                    set(base+i,material);
                }
                return;
            }
            int roof=base+18-Math.max(0,Math.abs(r)-5);
            boolean open = (r*r + (w-2)*(w-2)*4 <= 17);
            gallery(h,roof,Math.abs(w)>=4 && (grain&7)==0 ? SALT : SHALE,SHALE,open);
            if (w==-3 && Math.abs(r)>5) set(h+1,CHALK);
            return;
        }
        int width=(secondary?2:3)+((grain&7)==0?1:0);
        if (Math.abs(w)>width) return;
        boolean rim=Math.abs(w)==width;
        boolean salt=rim && (grain&3)==1;
        int roof=h+5+Math.max(0,3-Math.abs(w))+(grain>>>30);
        gallery(h,roof,salt?SALT:((grain&4)==0?HARDPAN:SHALE),SHALE,n<10);
        if (rim && !salt && n>5) {
            set(h+1,(grain&1)==0?HALITE:SHALE);
            if ((grain&12)==0) set(h,SALT_ORE);
        }
    }

    /** Gravel fans down the sides of the breach. Leave the salt pan between
     * the two throats intact, and keep the middle three columns step-free in v. */
    private void mouth(CavePlan.Lane lane,int n,int w,boolean secondary,boolean saltBed) {
        int side=Math.abs(w);
        int h=lane.y(n<0 ? lane.from : u);
        double angle=.43*n+(w<0 ? 2.7 : .3)+(plan.seed&31)+(secondary?1.6:0);
        int band=(int)StrictMath.rint(1.3*StrictMath.sin(angle));
        if (side<=1) {
            Tile top=n<0 && saltBed ? SALT : (band>0 && n>1 ? HARDPAN : SHALE);
            gallery(h,h+6,top,SHALE,true);
            return;
        }
        int rim=(secondary?3:4)+band;
        if (n<0 || side>rim) return;
        int lift=side==2 ? Math.max(0,1-band) : (side-2)*2+((grain>>>30)&1);
        int shelf=Math.min(h+lift,surface);
        // The outside lip crumbles in groups. Use solid stone, never gravity sand.
        boolean chipped=side==rim || n<=1;
        if (chipped && shelf==surface && (grain&3)!=0) return;
        boolean shoulder=side>=3 && side<rim && n>=2 && (grain&3)!=0;
        if (shoulder && shelf==surface) shelf++;
        Tile top=saltBed && chipped && shelf==surface ? SALT
                : (band<0 || side==3 ? SHALE : GRAVEL);
        gallery(shelf,shelf+2,top,SHALE,true);
    }

    private void mine(CavePlan.Lane lane, int w) {
        int side=Math.abs(w);
        if (side>5) return;
        boolean frame=false;
        if (lane==plan.span) {
            for (int x:plan.frames) if (x==u) frame=true;
        } else frame=plan.mode==1 ? u==30 : (u==18 || u==-3);
        int h=lane.y(u);
        int radius=4+((grain>>>29)==0 ? 1 : 0);
        if (side>radius) return;
        int roof=h+Math.max(5,8-side)+(grain>>>30);
        boolean track=built && (lane==plan.span || plan.mode==2) && side<=1;
        gallery(h,roof,track?PLANK:((grain&2)==0?GRAVEL:BASALT),BASALT,false);
        if (side>=4) {
            int rise=1+(grain>>>30);
            fill(h+1,h+rise,BASALT);
            if ((grain&7)==2) set(h+rise,IRON);
        }
        if (built && frame && side<=3) frame(h,w,lane.sign);
    }

    private void frame(int h, int w, int direction) {
        int side=Math.abs(w);
        if (side==3) fill(h+1,h+5,POST);
        set(h+6,BEAM);
        if (side==2) set(h+5,w>0?BRACE_LEFT:BRACE_RIGHT);
        if (w==0) set(h+5,direction>0?LAMP_LEFT:LAMP_RIGHT);
    }

    private void bridge(CavePlan.Lane lane, int w) {
        int t=u-plan.bridge, along=Math.abs(t), side=Math.abs(w);
        if (side>8) return;
        int h=lane.y(u);
        int depth=Math.clamp(10-along,0,7);
        // The lower inspection drift and higher return ledge both reach
        // the two abutments. Neither needs placed blocks or a ladder.
        int floor=h+(w>=3 ? Math.min(3,depth) : -depth);
        int vault=h+10+(grain>>>30)-Math.max(0,side-4);
        gallery(floor,vault,(w>=3 || side>=4)?GRAVEL:BASALT,BASALT,false);
        if (side==8) {
            int rise=1+(grain>>>30);
            fill(floor+1,floor+rise,BASALT);
            if ((grain&3)==0) set(floor+rise,IRON);
        }
        if (!built) return;
        if (side<=1 && along>=3) set(h,PLANK);
        if (along==3 && side<=2) {
            fill(floor+1,h-1,side==2?POST:AIR);
            set(h,BEAM);
        }
        if (along==6 && side<=2) {
            if (side==2) fill(floor+1,h-1,POST);
            set(h,BEAM);
        }
        if (t==-6 && w==-3) fill(floor+1,h,LADDER);
        if (along==7 && w==2) {
            fill(floor+1,h+8,POST);
            set(h+9,BEAM);
        }
        if (along==7 && w>=3) frame(floor,w-5,lane.sign);
        if (along==4 && w<=-4) {
            // Low work bench, capped at the back by an exposed beam end.
            set(floor+5,BEAM);
            if (w==-5) set(floor+4,lane.sign>0?LAMP_LEFT:LAMP_RIGHT);
            if (w==-8) fill(floor+1,floor+4,POST);
        }
    }

    // An overhanging tooth can truncate the top of a seam. Only redistribute
    // the exposed ore, never the part lost to a descending roof.
    private static boolean exposed(int bits,int height,int ledge) {
        return (bits&7)<3 && ((bits&3)!=0 || ledge<height-2);
    }

    private void chamber(CavePlan.Lane lane, int w) {
        int along=Math.abs(lane.to-u), side=Math.abs(w), h=lane.y(u);
        int centre=plan.mode==1 ? 9 : plan.mode==2 ? 15 : 12;
        int width=5+Math.clamp((24-Math.abs(centre-along)*2)/4,0,5);
        boolean split=along>=6 && along<=19;
        if (split) width=Math.max(width,7);
        if (side>width) return;
        boolean rim=side>=width-1;
        boolean pit=split && side<3;
        int floor=pit?h-5-(grain&1):h;
        int vault=switch (plan.mode) {
            case 1 -> 7+Math.max(0,13-Math.abs(along-10)*2);
            case 2 -> 8+Math.max(0,5-Math.abs(along-15)/2);
            default -> 8+Math.max(0,10-Math.abs(along-13));
        };
        // Only the last two turns carry lights. Follow the falling grade, alternating
        // the wall side. The warm arrow always points back towards the old workings.
        int rise=along==20?7:8;
        int hang=along==20 || along==5 ? plan.bend(u-2*lane.sign)-plan.bend(u) : 0;
        int arm=along==20 ? w-hang : hang-w;
        boolean bracket=built && (along==20 || along==5) && arm>=0;
        int natural=Math.max(5,vault-side/2)+(grain>>>30);
        int roof=h+(bracket?Math.max(natural,rise+1):natural);
        gallery(floor,roof,pit?BASALT:DUST,VIOLET,false);
        if (pit && Math.abs(along-12)<=1 && side<=1) fill(floor+1,roof,VIOLET);
        int ledge=1+((along+3)/5+plan.mode)%4;
        if (rim) {
            fill(h+1,h+ledge,VIOLET);
            // Carry the seam around a corner at shin height. On the divided
            // path the outer row is moved to the lip of the chasm below.
            if (exposed(grain,natural,ledge) && (side==width-1 || !split))
                set(h+Math.min(ledge,1+((along/2)&1)),GLOW);
            if ((grain&3)==0) fill(roof-2,roof,VIOLET);
        }
        // Move two pairs of existing rim glints to the terminal fault and
        // the foot of the far wall. Each pair is present in every profile.
        int line=along+plan.mode;
        if (side==3 && split) {
            int outer=grainAt(lane.v+Integer.signum(w)*width);
            int height=Math.max(5,vault-width/2)+(outer>>>30);
            if (exposed(outer,height,ledge) || (line%4==0 && line!=12 && line!=16)) set(h,GLOW);
        }
        if (along<=1 && w==0) set(h,GLOW);
        if (along==2 && w==1) set(h+1,GLOW);
        if (along==2 && w==width-1) set(h+2,GLOW);
        if (along<=3 && w==-4) {
            fill(h+1,h+3,VIOLET);
            if (along!=1) set(h+2,GLOW);
        }
        if (bracket) {
            if (side==width) fill(h+1,h+rise,POST);
            set(h+rise+1,BEAM);
            if (side==width-1) set(h+rise,w>0?BRACE_LEFT:BRACE_RIGHT);
            if (w==hang) set(h+rise,lane.sign>0?LAMP_LEFT:LAMP_RIGHT);
        }
    }
}
