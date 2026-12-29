package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.terrain.RikarisuLayout.Column;
import dev.joblessreincarnation.worldgen.demon.terrain.RikarisuLayout.Run;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Draw the pass on the curved approach, then dress the intact gate and the fractured
 * keep on the block grid. All elevations in the masonry courses are relative to the
 * sill or courtyard. Only positive additions above this seed's natural rock survive.
 */
final class RikarisuMasonry {
    private enum Material {
        BASALT("charcoal_basalt"), SHALE("ochre_shale"), GRAVEL("gravel_wash_stone"),
        TIMBER("stonebark_planks"), VEIN("stagnant_violetstone"), BRICK("black_iron_bricks"),
        CRACK("cracked_black_iron_bricks"), PILLAR("black_iron_pillar"),
        WINDOW("black_iron_lit_window"), LAMP("directional_mine_lamp");

        final String id;
        Material(String id) { this.id = id; }
    }
    private static final Material BASALT = Material.BASALT, SHALE = Material.SHALE,
            GRAVEL = Material.GRAVEL, TIMBER = Material.TIMBER, VEIN = Material.VEIN,
            BRICK = Material.BRICK, CRACK = Material.CRACK, PILLAR = Material.PILLAR,
            WINDOW = Material.WINDOW, LAMP = Material.LAMP;

    private final RikarisuLayout plan;
    private final IslandTerrain terrain;
    private final long seed;
    private final double east, south;
    private final int px, pz, lip, sill, court;
    private final Map<Long, Strip> survey = new HashMap<>();
    private int site = RikarisuLayout.GATE;

    RikarisuMasonry(RikarisuLayout plan, IslandTerrain terrain, long seed, double east, double south) {
        this.plan = plan;
        this.terrain = terrain;
        this.seed = seed;
        this.east = east;
        this.south = south;
        px = plan.pass().getX();
        pz = plan.pass().getZ();
        lip = plan.pass().getY() - 1;
        sill = plan.threshold().getY();
        // Raise the gallery out of the basin, but keep its silhouette framed by the notch.
        court = Math.clamp(plan.keep().getY() + 11, lip - 26, lip - 20);
    }

    List<Column> build() {
        shoulders();
        talus();
        entrance();
        site = RikarisuLayout.KEEP;
        bailey();
        towers();
        gallery();
        removeDetachedFragments();
        var result = new ArrayList<Column>();
        for (var strip : survey.values()) {
            var column = strip.bake(plan.facing());
            if (!column.runs().isEmpty()) result.add(column);
        }
        result.sort(Comparator.comparingInt(Column::z).thenComparingInt(Column::x));
        return List.copyOf(result);
    }

    private static long key(int x, int z) { return BlockPos.asLong(x, 0, z); }
    private static int grain(int x, int y, int z) {
        return Math.floorMod((x*65717L + y*823L + z*128753L)
                ^ ((z*6887L + x*17471L + y*5021L) >> 5), 101);
    }
    private static int floor(double value) { return (int)Math.floor(value); }
    private int x(double f, double side) { return px + (int)Math.round(east*f - south*side); }
    private int z(double f, double side) { return pz + (int)Math.round(south*f + east*side); }
    private double forward(int x, int z) { return (x-px)*east + (z-pz)*south; }
    private double across(int x, int z) { return (z-pz)*east - (x-px)*south; }
    private Strip at(BlockPos pos) { return at(pos.getX(), pos.getZ()); }
    private Strip at(int x, int z) {
        return survey.computeIfAbsent(key(x,z), k -> new Strip(x, z, terrain.sample(x,z).ground(), site));
    }
    private Strip ruin(int x, int z) { return at(plan.offset(plan.keep(),x,z)); }

    /** A steep cleft at the gate, tapering down to the existing shoulders at both ends. */
    private void shoulders() {
        for (int dx=-80; dx<=80; dx++) for (int dz=-80; dz<=80; dz++) {
            int wx = px+dx, wz = pz+dz;
            double f = forward(wx,wz), side = across(wx,wz), d = Math.abs(side);
            if (d < 4.4 || d > 68) continue;
            // Clip the last loose gravel where the projecting shoulder turns back
            // towards the traveller, retaining the approach in front of the gate.
            if (d>65 && (wx-plan.gate().getX())*plan.facing().getStepX()
                    + (wz-plan.gate().getZ())*plan.facing().getStepZ()>37) continue;
            int sign = side > 0 ? 1 : -1;
            double near = 21.15 - 1.7*Math.sin(d*.216 + sign*1.2) - 2.6*Math.sin(d*.395 - 1.4*sign)
                    + .065*(d-4.4) - .43*Math.max(0,d-44);
            if (side > 0) near += .26*Math.max(0,d-39);
            double far = 34.1 + 2.3*Math.sin(.194*d+sign) + .1*(d-4.4);
            if (f < near || f > far) continue;
            double edge = Math.abs(2*f-near-far)/(far-near);
            int rib = floor((d+1.5*Math.sin(f*.55))*.265);
            double crest = lip + 16 + 4.6*Math.sin(d*.214+sign) + grain(rib*3,sign,11)%9 - 4;
            crest += 7*Math.exp(-Math.pow(d-19.5,2)/72) - .34*Math.max(0,d-24);
            crest -= 11*Math.pow(Math.max(0,(d-47)/18),1.4);
            int cap = floor(crest - (f < 26 ? 3 : 7)*Math.pow(edge,2.35));
            double shelf = 1.6*Math.sin(.61*d+.18*f) + 1.4*Math.sin(d*.43+sign*3.73);
            double flare = lip + 3.6 + .705*(d-4.4) + shelf + (sign < 0 ? .35 : -.4);
            flare = Math.max(lip+4,flare);
            if (d < 7.65) flare = Math.min(flare,lip+7);
            cap = Math.min(cap,floor(flare));
            var s = at(wx,wz);
            if (d > 53) cap = Math.min(cap, s.ground + Math.max(0, (int)Math.ceil((67-d)*1.12)));
            int bend = floor(3*Math.sin((wx+(seed&255))*.041) + 2*Math.cos((wz+((seed>>8)&255))*.036) + .5);
            int fold = (int)Math.rint(1.3*Math.sin(.3*f+.24*d));
            for (int h=s.ground+1; h<=cap; h++) {
                int seam = Math.floorMod(h+bend+rib/2+fold,16);
                var rock = seam >= 4 ? BASALT : seam < 2 ? SHALE : VEIN;
                if (seam == 3 && grain(rib,h,Math.floorDiv(wx,4)) < 57) rock = BASALT;
                if (d>6 && Math.floorMod(h+rib+bend,17) == 1
                        && grain(Math.floorDiv(wx,3),h,Math.floorDiv(wz,2)) < 34) rock = GRAVEL;
                if (h == cap && (bend>1 || rib%5==0 && d>16)) rock = GRAVEL;
                s.put(h,rock);
            }
        }
    }

    private void talus() {
        int[] distances = {10,17,26,31,42,50};
        for (int sign : new int[]{-1,1}) for (int i=0; i<distances.length; i++) {
            int f=16+i%3*2, side=(distances[i]+sign)*sign;
            for (int a=-4; a<=4; a++) for (int b=-4; b<=4; b++) {
                int wx=x(f,side)+a, wz=z(f,side)+b;
                double r=Math.hypot(a,b);
                if (Math.abs(across(wx,wz)) < 7 || r>4.5) continue;
                int n=(int)Math.rint((4.4-r)*(i%2==0 ? 1.3 : 2.1)) + grain(a,i,b)%3 - 1;
                var s=at(wx,wz);
                for (int j=1; j<=n; j++) if (s.get(s.ground+j)==null)
                    s.put(s.ground+j, j<n || i%3!=0 ? BASALT : VEIN);
            }
        }
    }

    private void entrance() {
        for (int x=-10; x<=10; x++) for (int z=-10; z<=10; z++) {
            var s = at(plan.atDoor(x,z));
            double f=forward(s.x,s.z), d=Math.abs(across(s.x,s.z));
            if (f>=24.96 && f<=30.26 && d<=5.8) s.bricks(sill+9,sill+11,10);
            if (f>=22.45 && f<27.9 && d>=4.22 && d<=5.45) s.stack(sill+8,BASALT);
            if (z>=0 && z<=3 && Math.abs(x)<=5) {
                s.stack(sill,BASALT);
                s.bricks(sill+9,sill+11,10);
                // Two four-wide leaves, one dark meeting seam and continuous iron straps.
                for (int h=1; h<=8; h++)
                    s.put(sill+h, Math.abs(x)==5 ? PILLAR : x==0 ? BASALT : h==3 || h==7 ? BRICK : TIMBER);
            }
            if (f>=25 && f<=31 && d>4.6 && d<5.9 && !(Math.abs(x)<=4 && z<=3))
                s.stack(sill+10,PILLAR);
            if (z>=4 && z<=6 && x>=0 && x<=4 && s.get(sill+3-z)==null)
                s.stack(sill+3-z,BASALT);
            if (Math.abs(x)<=4 && z>=-4 && z<0) s.fill(sill+1,sill+8,null);
        }
        for (int sign : new int[]{-1,1}) {
            int wx=x(22,4.85*sign), wz=z(22,4.85*sign);
            var lamp = at(wx,wz);
            int h = Math.max(sill+7,lamp.ground+5);
            lamp.stack(h-4,BASALT);
            lamp.fill(h-4,h-2,PILLAR);
            lamp.bricks(h-1,h-1,10);
            lamp.put(h,LAMP);
            lamp.put(h+1,PILLAR);
            for (int j=1; j<=2; j++) {
                var arm = at(plan.offset(new BlockPos(wx,h,wz),0,j));
                arm.put(h+1,PILLAR);
                arm.put(h,BASALT);
            }
        }
    }

    /** Broken west court, front cross-wall and the charred ribs in the nave. */
    private void bailey() {
        for (int x=-21; x<=21; x++) for (int z=-17; z<=17; z++) {
            int tax=Math.abs(x)+Math.abs(z);
            if (tax>32) continue;
            var s=ruin(x,z);
            s.stack(court-1,BASALT);
            s.bricks(court,court,10);
            if (Math.abs(z)>=15 || Math.abs(x)>=19 || tax>=30) {
                int cap=court+(x < -2 ? 6 : 11)+Math.floorMod(Math.floorDiv(x-z,4),2);
                if (x<=-3 && z<0) cap-=Math.min(4,(Math.abs(x)+1)%7);
                wall(s,cap,10);
                if (tax%4<2) s.put(cap+1,PILLAR);
            }
        }
        for (int x=-15; x<=15; x++) for (int z=-9; z<=11; z++) {
            if (x<=0 && z<=0 && x+z < -9 || Math.abs(x)<13 && z>=-7 && z<=8) continue;
            int cap=court+7+floor((x+16)*.72)+grain(x,63,z)%4;
            if (x>=-4 && x<=0) cap-=5;
            if (x>=3) cap+=4;
            if (z<0 && x<10) cap-=4;
            if (z>=8) cap+=6;
            var s=ruin(x,z);
            wall(s,cap,16);
            if (x%5==0 || z%7==0) s.fill(court+1,cap-1,PILLAR);
            if (z==-9 && Math.floorMod(x,3)==1 && cap>=court+21)
                s.fill(court+14,court+19,BASALT);
        }
        for (int x=-9; x<=11; x+=5) for (int z=-7; z<=8; z++) ruin(x,z).fill(court+1,court+2,PILLAR);
        for (int t=0; t<19; t++) {
            int x=-14+t%7, z=-8+t/5;
            ruin(x,z).stack(court+1+grain(x,t,z)%5,CRACK);
        }
    }

    private void wall(Strip s, int cap, int wear) {
        s.bricks(s.ground+1,cap,wear);
        if (cap>court+3) s.put(court+3,PILLAR);
        if (cap>court+10) s.put(court+10,grain(s.x,court+10,s.z)<9 ? BASALT : BRICK);
        if (cap>court+20) s.put(court+20,PILLAR);
    }

    private void towers() {
        tower(13,8,5,54,true);
        tower(11,-9,4,40,false);
        tower(2,8,4,32,false);
        tower(-11,10,4,24,false);
        tower(-15,-7,4,11,false);
        tower(17,0,3,29,false);
        finial(15,7,36,62);
        finial(12,4,34,53);
        finial(10,-11,26,45);
        finial(3,7,23,35);
        finial(-12,11,9,26);
    }

    private void tower(int x, int z, int r, int cap, boolean tall) {
        for (int u=-r-1; u<=r+1; u++) for (int v=-r-1; v<=r+1; v++) {
            int d=Math.max(Math.abs(u),Math.abs(v)), tax=Math.abs(u)+Math.abs(v);
            if (tax>2*r-1) continue;
            int loss=Math.max(0, (tall ? v : 0)-u-1)*2;
            int h=court+cap-loss-(d>1 ? grain(u,x,v)%3 : 1);
            var s=ruin(x+u,z+v);
            if (d>r || tax>r+2) {
                if ((u+v)%3==0 && h>=court+26) {
                    s.stack(court+9,BASALT);
                    s.fill(court+10,h-6,PILLAR);
                    s.put(h-5,BRICK);
                }
                continue;
            }
            wall(s,h,16);
            if (d!=r && tax!=r+2) continue;
            for (int y=court+7; y<h; y+=8) {
                if ((u+v)%3==0) s.put(y,BRICK);
                else s.bricks(y,y,10);
            }
            if (u==0 || v==0) {
                for (int y=court+11; y<h-4; y+=9) s.fill(y,y+4,BASALT);
            } else if (Math.abs(u)==r && Math.abs(v)==2 || Math.abs(v)==r && Math.abs(u)==2) {
                s.fill(court+1,h+(tall ? 5 : 2),PILLAR);
            }
        }
    }

    private void finial(int x, int z, int bottom, int tip) {
        for (int a=x-1; a<=x+1; a++) for (int b=z-1; b<=z+1; b++)
            ruin(a,b).bricks(court+bottom,court+tip-5,16);
        var s=ruin(x,z);
        s.fill(court+tip-3,court+tip,PILLAR);
        s.put(court+tip-4,BRICK);
    }

    private void gallery() {
        for (int x : new int[]{7,9}) for (int z=4; z<=8; z++) {
            var s=ruin(x,z);
            s.bricks(s.ground+1,court+29,16);
            s.fill(court+30,court+34,PILLAR);
            s.put(court+35,BRICK);
        }
        for (int x=3; x<=12; x++) for (int z=5; z<=7; z++) {
            var s=ruin(x,z);
            s.bricks(court+31,court+34,10);
            s.put(court+35,PILLAR);
        }
        for (int x=12; x<=13; x++) for (int z=-6; z<=5; z++)
            ruin(x,z).bricks(court+24,court+29,10);
        for (int x : new int[]{6,10,14}) {
            var s=ruin(x,-13);
            s.fill(court+12,court+(x==10 ? 32 : 30),PILLAR);
            ruin(x-1,-13).bricks(court+28,court+30,10);
            s.fill(court+27,court+28,BRICK);
            if (x!=10) s.bricks(s.ground+1,court+12,10);
        }
        for (int x : new int[]{-19,-13,-6,1,8,15}) for (int z=-16; z<=-12; z++) {
            var s=ruin(x,z);
            int h=court+5+Math.min(4, Math.floorDiv(x,4)+3);
            s.bricks(s.ground+1,h,10);
            s.put(h+1,CRACK);
        }
        for (int j=0; j<9; j++) for (int x : new int[]{-7,1,6}) {
            var s=ruin(x,-8+j);
            int h=court+Math.max(2,15-Math.abs(j-4)*2+Math.floorDiv(x,3));
            s.bricks(s.ground+1,h,16);
            if (j%3==0) s.put(h+1,BRICK);
        }
        // Three small surviving apertures. The remaining lancets are completely dark.
        ruin(9,-13).put(court+38,WINDOW);
        ruin(8,4).put(court+42,WINDOW);
        ruin(13,2).put(court+46,WINDOW);
    }

    /** Flood whole vertical intervals through shared faces. A lintel is allowed to
     * span air, a lone rock detached by the aperture cut must not survive. */
    private void removeDetachedFragments() {
        var queue = new ArrayDeque<Span>();
        for (var strip : survey.values()) strip.visit(strip.ground+1,strip.ground+1,queue);
        while (!queue.isEmpty()) {
            var span = queue.removeFirst();
            var s = span.strip;
            connect(s.x-1,s.z,span,queue);
            connect(s.x+1,s.z,span,queue);
            connect(s.x,s.z-1,span,queue);
            connect(s.x,s.z+1,span,queue);
        }
        for (var s : survey.values()) for (int i=0; i<s.blocks.length; i++)
            if (!s.connected[i]) s.blocks[i]=null;
    }

    private void connect(int x, int z, Span span, ArrayDeque<Span> queue) {
        var neighbour = survey.get(key(x,z));
        if (neighbour!=null) neighbour.visit(span.low,span.high,queue);
    }

    private record Span(Strip strip, int low, int high) {}

    /** Scratch data released once columns have been packed into immutable material runs. */
    private final class Strip {
        final int x, z, ground, owner;
        final Material[] blocks;
        final boolean[] connected;
        Strip(int x, int z, int ground, int owner) {
            this.x=x;
            this.z=z;
            this.ground=ground;
            this.owner=owner;
            // The scree fans follow the local shoulder even above the pass skyline.
            // A fan has radius 4.5 and at most ten layers on top of that natural ridge.
            int max = owner==RikarisuLayout.GATE ? Math.max(lip+44,ground+10) : court+64;
            blocks = new Material[Math.max(0,max-ground)];
            connected = new boolean[blocks.length];
        }

        Material get(int y) { return y<=ground || y>ground+blocks.length ? null : blocks[y-ground-1]; }
        void put(int y, Material value) {
            if (y>ground) blocks[y-ground-1]=value;
        }
        void stack(int hi, Material value) { fill(ground+1,hi,value); }
        void fill(int lo, int hi, Material value) {
            for (int y=Math.max(lo,ground+1); y<=hi; y++) put(y,value);
        }
        void bricks(int lo, int hi, int wear) {
            for (int y=Math.max(lo,ground+1); y<=hi; y++) put(y,grain(x,y,z)<wear ? CRACK : BRICK);
        }
        void visit(int low, int high, ArrayDeque<Span> queue) {
            for (int i=Math.max(0,low-ground-1); i<Math.min(blocks.length,high-ground); i++) {
                if (blocks[i]==null || connected[i]) continue;
                int start=i;
                while (start>0 && blocks[start-1]!=null) start--;
                while (i+1<blocks.length && blocks[i+1]!=null) i++;
                java.util.Arrays.fill(connected,start,i+1,true);
                queue.addLast(new Span(this,ground+1+start,ground+1+i));
            }
        }
        Column bake(Direction facing) {
            var runs = new ArrayList<Run>();
            for (int i=0; i<blocks.length; i++) {
                Material material=blocks[i];
                if (material==null) continue;
                int start=i;
                while (i+1<blocks.length && blocks[i+1]==material) i++;
                runs.add(new Run(ground+1+start,ground+1+i,material.id,material==LAMP ? facing : null));
            }
            return new Column(x,z,ground,runs,owner);
        }
    }
}
