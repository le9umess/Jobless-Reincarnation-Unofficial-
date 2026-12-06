package dev.joblessreincarnation.worldgen.fittoa;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.Map;
import dev.joblessreincarnation.worldgen.region.RegionSeed;
import dev.joblessreincarnation.worldgen.region.RegionLandmarks;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Immutable realization of one world's V1 start landscape. Nothing here uses chunk arrival order. */
public final class FittoaLayout {
    public static final ResourceLocation ID=BuenaVillageLayout.id("fittoa_start_v1");
    private static final ResourceLocation FLAT_PREVIEW=BuenaVillageLayout.id("fittoa_flat_preview");
    private final FittoaRegion frame;
    private final RegionLandmarks landmarks;
    private final boolean legacy;
    private final FittoaStartPlan draft;
    private final BlockPos draftJunction;
    private final int spawnGrade, approachX, approachZ;
    private final long fingerprint;
    private final int base, bendX, bendZ, spawnX, spawnZ, fieldZ, fieldSide, fieldOffset, bench;
    private final double phaseX, phaseZ, waveX, waveZ, amplitudeX, amplitudeZ;
    private final List<BlockPos> fields, oaks;
    private final BlockPos spawn, tree;
    private final short[] surfaces;
    private final int xMin,zMin,width;

    FittoaLayout(FittoaRegion frame, NormalNoise noise) {
        this(frame,noise==null ? null : RegionSeed.sample(ID,noise));
    }
    FittoaLayout(FittoaRegion frame,RegionSeed seed) {
        this(frame, seed, false);
    }

    FittoaLayout(FittoaRegion frame, RegionSeed seed, boolean plannedStart) {
        this.frame=frame;
        legacy=seed==null && !plannedStart;
        fingerprint=seed==null ? 0 : seed.value();
        var material=seed==null ? new RegionSeed(0) : seed;
        draft=plannedStart ? FittoaStartPlan.choose(material,seed==null ? 0 : FittoaStartPlan.MAX_ATTEMPTS) : null;
        var random=material.stream("relief");
        base=legacy ? frame.grade() : frame.grade()+random.nextInt(9)-3;
        random=material.stream("southern_road");
        if (draft==null) {
            bendX=88+(random.nextBoolean()?1:-1)*(13+random.nextInt(14));
            bendZ=226+random.nextInt(35);
            spawnX=legacy ? 88 : 67+random.nextInt(43);
            spawnZ=legacy ? 352 : 340+random.nextInt(31);
            random=material.stream("exam_meadow");
            fieldZ=legacy ? 279 : 266+random.nextInt(39);
            fieldSide=random.nextInt(4)==0 ? -1 : 1;
            fieldOffset=32+random.nextInt(17);
        } else {
            bendX=draft.bendX(); bendZ=draft.bendZ();
            spawnX=draft.spawnX(); spawnZ=draft.spawnZ(); fieldZ=draft.meadowZ();
            fieldSide=Integer.signum(draft.meadowX()-88);
            fieldOffset=Math.abs(draft.meadowX()-88);
        }
        random=material.stream("hills");
        phaseX=random.nextDouble()*2*Math.PI; phaseZ=random.nextDouble()*2*Math.PI;
        waveX=34+random.nextInt(35); waveZ=38+random.nextInt(42);
        amplitudeX=3+random.nextDouble()*3; amplitudeZ=3+random.nextDouble()*4;
        bench=draft!=null ? base+draft.rise() : legacy ? base : dry(raw(fieldX(fieldZ),fieldZ));
        spawnGrade=dry(base+Math.clamp(raw(spawnX,spawnZ)-base,-2.0,2.0));
        draftJunction=draft==null ? null : draft.junction(draft.meadowX()+2,fieldZ);
        // The contract puts the road at least 32 columns away; the main field faces across it.
        approachX=draft==null ? 0 : draft.meadowX()+2-fieldSide;
        approachZ=fieldZ+fieldSide;
        xMin=-32-frame.transition(); zMin=-32-frame.transition();
        width=240+2*frame.transition();
        surfaces=legacy ? null : new short[width*(416+2*frame.transition())];
        if(surfaces!=null) {
            for(int i=0;i<surfaces.length;i++)
                surfaces[i]=(short)shape(xMin+i%width,zMin+i/width);
        }
        spawn=point(spawnX,spawnZ);
        fields=legacy ? frame.fieldCandidates() : List.of(point(fieldX(fieldZ),fieldZ),
                point(fieldX(fieldZ+reserveStep()),fieldZ+reserveStep()),point(fieldX(fieldZ+2*reserveStep()),fieldZ+2*reserveStep()));
        tree=fields.getFirst().east(2);
        if(legacy) oaks=frame.oaks();
        else if(draft!=null) {
            var grove=new ArrayList<BlockPos>();
            grove.add(tree);
            var timber=material.stream("draft3/starter_timber");
            int count=3+timber.nextInt(2);
            int[][] offsets={{11,3},{19,4},{10,12},{17,12}};
            for(int i=0;i<count;i++) {
                int x=spawnX-fieldSide*(offsets[i][0]+timber.nextInt(2));
                grove.add(point(x,spawnZ+offsets[i][1]));
            }
            oaks=List.copyOf(grove);
        } else {
            random=material.stream("starter_timber");
            var trees=new ArrayList<BlockPos>(); trees.add(tree);
            // The southern timber trees stay clear of every examination circle and of the walking strip.
            for(int dz:new int[]{-12,9,-20,3}) for(int side:new int[]{-1,1}) {
                int z=spawnZ+dz, x=roadX(z)+side*(12+random.nextInt(15));
                var p=point(x,z);
                if(trees.size()<5 && fields.stream().allMatch(f->horizontal(f,p)>=19)
                        && trees.stream().allMatch(t->horizontal(t,p)>=8)) trees.add(p);
            }
            oaks=List.copyOf(trees);
        }
        landmarks=new RegionLandmarks(legacy ? FLAT_PREVIEW : ID,fingerprint,Map.of(
                "spawn",spawn,"south_gate",point(88,175),"road_bend",draft==null ? point(roadX(bendZ),bendZ) : point(88,FittoaStartPlan.STRAIGHT_END),
                "meadow",fields.get(0),"tree",tree,"reserve_one",fields.get(1),"reserve_two",fields.get(2)));
    }
    public RegionLandmarks landmarks(){return landmarks;}

    private static double horizontal(BlockPos a,BlockPos b){return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());}
    private static double smooth(double t){t=Math.clamp(t,0,1);return t*t*(3-2*t);}
    private static double distance(double v,double lo,double hi){return Math.max(0,Math.max(lo-v,v-hi));}
    private static double lerp(double a,double b,double t){return a+(b-a)*t;}
    private int dry(double h){return Math.max(66,(int)Math.round(h));}

    private double raw(int x,int z){
        // The original settlement pads keep one chosen foundation grade. Broad outdoor relief
        // gradually emerges past the V01 perimeter; the waves vary in direction, size and phase.
        double d=Math.hypot(distance(x,-8,183),distance(z,-8,183));
        double relief=amplitudeX*Math.sin((x+.35*z)/waveX+phaseX)
                +amplitudeZ*Math.cos((z-.28*x)/waveZ+phaseZ)
                +1.8*Math.sin((x+z)/27.0+phaseZ-phaseX);
        return base+smooth(d/54)*relief;
    }
    public int roadX(int localZ){
        if(draft!=null) return draft.roadX(localZ);
        if(legacy) return 88;
        double x=localZ<=bendZ ? lerp(88,bendX,smooth((localZ-183.0)/(bendZ-183)))
                : lerp(bendX,spawnX,smooth((localZ-bendZ)/(double)(spawnZ-bendZ)));
        return (int)Math.round(x);
    }
    private int reserveStep(){return draft==null ? 28 : FittoaStartPlan.RESERVE_STEP;}
    private int fieldX(int z){return draft==null ? roadX(z)+fieldSide*fieldOffset : draft.meadowX();}

    private double roadGrade(int z) {
        return lerp(base,spawnGrade,smooth((z-FittoaStartPlan.STRAIGHT_END)/(double)(spawnZ-3-FittoaStartPlan.STRAIGHT_END)));
    }

    private double clearView(double land,int x,int z,int fromX,int fromZ,double fromGrade) {
        int dx=draft.meadowX()+2-fromX, dz=fieldZ-fromZ;
        double t=Math.clamp(((x-fromX)*dx+(z-fromZ)*dz)/(double)(dx*dx+dz*dz),0,1);
        double side=Math.hypot(x-fromX-t*dx,z-fromZ-t*dz);
        // Keep ground below the line from player eye level to the upper half of the trunk.
        double ceiling=lerp(fromGrade+1,bench+3,t);
        return lerp(Math.min(ceiling,land),land,smooth((side-8)/12));
    }

    private int plannedHeight(int x,int z) {
        double land=raw(x,z);
        if(z>=-8 && z<=183 && x>=-8 && x<=183) return base;
        // Let each feature fade to raw relief at its own radius, including the outer reserve meadow.
        int cx=draft.meadowX();
        double nearest=Math.min(Math.abs(z-fieldZ),Math.min(Math.abs(z-fieldZ-reserveStep()),Math.abs(z-fieldZ-2*reserveStep())));
        double radius=Math.hypot(x-cx,nearest);
        // A two-to-four-block rise over a 24-block shoulder; beyond it the natural relief resumes.
        double slope=Math.clamp((radius-FittoaStartPlan.PLATEAU)/(FittoaStartPlan.OUTER_SLOPE-FittoaStartPlan.PLATEAU),0,1);
        double hill=lerp(bench,base,slope);
        land=lerp(hill,land,smooth((radius-FittoaStartPlan.OUTER_SLOPE)/24));
        if(z>=175 && z<=spawnZ+draft.roadTail()+8){
            double roadBlend=smooth((Math.abs(x-roadX(z))-3)/11.0);
            double end=smooth((z-spawnZ-draft.roadTail())/8.0);
            land=lerp(roadGrade(z),land,Math.max(roadBlend,end));
        }
        // Off-road continuation of the teacher and horse route; enter the flat meadow before reaching the trunk.
        int turn=FittoaStartPlan.TEACHER_TURN;
        int dx=approachX-88,dz=approachZ-turn;
        double len=Math.hypot(dx,dz);
        double t=Math.clamp(((x-88)*dx+(z-turn)*dz)/(len*len),0,1);
        double side=Math.hypot(x-88-t*dx,z-turn-t*dz);
        double grade=lerp(base,bench,smooth(t*len/(len-FittoaStartPlan.PLATEAU-3)));
        land=lerp(grade,land,smooth((side-4)/11));
        land=clearView(land,x,z,spawnX,spawnZ,spawnGrade);
        land=clearView(land,x,z,draftJunction.getX(),draftJunction.getZ(),roadGrade(draftJunction.getZ()));
        if(radius<=FittoaStartPlan.PLATEAU) return bench;
        return dry(land);
    }
    private int shape(int x,int z) {
        if(draft!=null) return plannedHeight(x,z);
        double land=raw(x,z);
        double shoulder=1-smooth((Math.abs(x-roadX(z))-3)/11.0);
        if(z>=176 && z<=spawnZ+20) land=lerp(land,raw(roadX(z),z),shoulder);
        // One dry grass bench covers all three possible marks, each with its full tree, horse
        // and dome sweep. The slope continues around it without a one-column rim.
        int along=Math.clamp(z,fieldZ,fieldZ+56);
        double d=Math.hypot(x-fieldX(along),z-along);
        land=lerp(bench,land,smooth((d-17)/22.0));
        // Keep a horse-width dry approach from the authored gate to the first clearing.
        // This is natural grass outside the existing south road; the procedural hills fade at its shoulders.
        int endX=fieldX(fieldZ), endZ=fieldZ;
        double vx=endX-88, vz=endZ-175;
        double t=Math.clamp(((x-88)*vx+(z-175)*vz)/(vx*vx+vz*vz),0,1);
        double side=Math.hypot(x-88-t*vx,z-175-t*vz);
        double pathGrade=lerp(base,bench,smooth(t));
        land=lerp(pathGrade,land,smooth((side-5)/16.0));
        return dry(land);
    }
    public int height(int worldX,int worldZ){
        if(legacy)return frame.grade();
        int x=worldX-frame.originX()-xMin, z=worldZ-frame.originZ()-zMin;
        return x<0 || z<0 || x>=width || z>=surfaces.length/width ? base : surfaces[z*width+x];
    }
    private BlockPos point(int x,int z){
        int wx=frame.originX()+x,wz=frame.originZ()+z;
        return new BlockPos(wx,height(wx,wz)+1,wz);
    }
    public boolean road(int x,int z){
        if(legacy) return frame.road(x,z);
        int lz=z-frame.originZ();
        return lz>=176 && lz<=spawnZ+(draft==null ? 8 : draft.roadTail()) && Math.abs(x-frame.originX()-roadX(lz))<=(draft==null ? 2 : 1);
    }
    /** A nominated field branches from the road at its own z. For a newly discovered clearing,
     * choose the closest point of this world's actual south-road centreline. No chunk reads. */
    public BlockPos roadJunction(BlockPos centre,BlockPos root) {
        if(draft!=null) {
            var p=draft.junction(root.getX()-frame.originX(),root.getZ()-frame.originZ());
            return point(p.getX(),p.getZ());
        }
        for (BlockPos mark:fields) {
            if (mark.getX()==centre.getX() && mark.getZ()==centre.getZ()) {
                int z=mark.getZ()-frame.originZ();
                return point(roadX(z),z);
            }
        }
        int last=legacy ? 363 : spawnZ+8;
        int selected=175;
        long best=Long.MAX_VALUE;
        for(int z=175;z<=last;z++) {
            long dx=(long)frame.originX()+roadX(z)-root.getX(), dz=(long)frame.originZ()+z-root.getZ();
            long d=dx*dx+dz*dz;
            if(d<best){best=d;selected=z;}
        }
        return point(roadX(selected),selected);
    }
    public Direction preferredExamFace(BlockPos centre,BlockPos root) {
        var road=roadJunction(centre,root);
        long dx=(long)road.getX()-root.getX(), dz=(long)road.getZ()-root.getZ();
        if(Math.abs(dx)>=Math.abs(dz)) return dx<0 ? Direction.WEST : Direction.EAST;
        return dz<0 ? Direction.NORTH : Direction.SOUTH;
    }

    private final Map<Integer,List<FittoaFarmsteadPlan>> farmPlans = new HashMap<>();

    /** The original unversioned entry remains an R1 replay for existing offline callers. */
    public List<FittoaFarmsteadPlan> farmsteads() {
        return farmsteads(1);
    }

    public synchronized List<FittoaFarmsteadPlan> farmsteads(int version) {
        if (version == 0) return List.of();
        if (version != 1 && version != 2) throw new IllegalArgumentException("Unknown farmstead version: " + version);
        return farmPlans.computeIfAbsent(version, v -> FittoaFarmsteadPlan.choose(frame, this, v));
    }

    public long fingerprint(){return fingerprint;}
    public BlockPos spawn(){return spawn;}
    public BlockPos field(){return fields.getFirst();}
    public BlockPos tree(){return tree;}
    public List<BlockPos> fieldCandidates(){return fields;}
    public List<BlockPos> oaks(){return oaks;}
}
