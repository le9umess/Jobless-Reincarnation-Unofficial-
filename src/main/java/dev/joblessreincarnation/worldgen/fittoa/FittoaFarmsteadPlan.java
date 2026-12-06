package dev.joblessreincarnation.worldgen.fittoa;

import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout.Rect;
import dev.joblessreincarnation.worldgen.region.RegionSeed;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** World columns use the enclosing rectangle after rotation. Template cells rotate about the original NBT origin. */
public record FittoaFarmsteadPlan(BlockPos origin, Rotation rotation, Rect plot, BlockPos gate, BlockPos junction,
                                  List<BlockPos> paving, BoundingBox bounds) {
    public static final int WIDTH = 34, DEPTH = 30, HEIGHT = 14;
    private record Candidate(int x, int z, Rotation turn) {}
    private record Ground(FittoaRegion frame, FittoaLayout terrain, BlockPos southGate, BlockPos tree,
                          BlockPos spur, Rect village, int version, Rect gatePassage, BlockPos turn, BlockPos approach) {}

    public BlockPos local(int x,int y,int z) {
        return new BlockPos(x,y,z).rotate(rotation).offset(origin);
    }
    public ChunkPos anchor() { return new ChunkPos(gate); }

    static List<FittoaFarmsteadPlan> choose(FittoaRegion region,FittoaLayout terrain,int version) {
        if (!FittoaLayout.ID.equals(terrain.landmarks().kind())) return List.of();
        int x=region.originX(), z=region.originZ();
        // Draft 3 turns the teacher toward the approach (one forward and one left of the tree).
        var face=terrain.preferredExamFace(terrain.field(),terrain.tree());
        var approach=terrain.tree().relative(face).relative(face.getCounterClockWise());
        var ground=new Ground(region,terrain,terrain.landmarks().at("south_gate"),terrain.tree(),
                terrain.roadJunction(terrain.field(),terrain.tree()),
                new Rect(x+BuenaVillageLayout.MIN,z+BuenaVillageLayout.MIN,x+BuenaVillageLayout.MAX,z+BuenaVillageLayout.MAX),
                version, new Rect(x+81,z+175,x+95,z+189), region.feet(88,263), approach);
        var result=new ArrayList<FittoaFarmsteadPlan>(2);
        var seed=new RegionSeed(terrain.fingerprint());
        for(int side : new int[]{-1,1}){
            var random=seed.stream(side<0 ? "fittoa_farmstead/v002/west" : "fittoa_farmstead/v002/east");
            if(random.nextInt(5)==0) continue;
            for(var candidate : candidates(ground,side,random)){
                var plan=assess(ground,candidate,side);
                if(plan!=null && result.stream().noneMatch(p -> p.bounds.intersects(plan.bounds))){
                    result.add(plan);
                    break;
                }
            }
        }
        return List.copyOf(result);
    }
    private static List<Candidate> candidates(Ground g,int side,Random random) {
        var list=new ArrayList<Candidate>();
        int ox=g.frame.originX(), oz=g.frame.originZ(), xOff=random.nextInt(6), zOff=random.nextInt(6);
        for(int z=oz+188+zOff;z<g.terrain.spawn().getZ()-13;z+=6){
            int road=ox+g.terrain.roadX(z-oz);
            for(int x=ox-29+xOff;x<=ox+172;x+=6){
                if(side<0 ? x+WIDTH>=road-5 : x<=road+5) continue;
                for(var turn:Rotation.values()){
                    if(turn.rotate(Direction.SOUTH).getStepX()==side) continue;
                    list.add(new Candidate(x,z,turn));
                }
            }
        }
        Collections.shuffle(list,random);
        return list;
    }
    private static FittoaFarmsteadPlan assess(Ground g,Candidate c,int side) {
        var t=g.terrain;
        var far=new BlockPos(WIDTH-1,0,DEPTH-1).rotate(c.turn);
        var rect=new Rect(c.x,c.z,c.x+Math.abs(far.getX()),c.z+Math.abs(far.getZ()));
        if(rect.distance(g.village)==0 || !inCore(g,rect.x0()-2,rect.z0()-2) || !inCore(g,rect.x1()+2,rect.z1()+2))
            return null;
        for(var f:t.fieldCandidates()) {
            int dx=Math.max(0,Math.max(rect.x0()-f.getX(),f.getX()-rect.x1()));
            int dz=Math.max(0,Math.max(rect.z0()-f.getZ(),f.getZ()-rect.z1()));
            int distanceSquared=dx*dx+dz*dz;
            if(g.version==1 ? distanceSquared<=40*40 : distanceSquared<48*48) return null;
        }
        int lo=Integer.MAX_VALUE, hi=Integer.MIN_VALUE;
        for(int z=rect.z0();z<=rect.z1();z++) for(int x=rect.x0();x<=rect.x1();x++){
            int y=t.height(x,z);
            lo=Math.min(y,lo); hi=Math.max(y,hi);
            if(hi-lo>2 || reserved(g,x,z,true)) return null;
        }
        int grade=(lo+hi+1)/2;
        var origin=new BlockPos(c.x-Math.min(0,far.getX()),grade,c.z-Math.min(0,far.getZ()));
        var gate=new BlockPos(21,0,29).rotate(c.turn).offset(origin);
        var out=c.turn.rotate(Direction.SOUTH);
        var elbow=gate.relative(out,5);
        int roadX=g.frame.originX()+t.roadX(elbow.getZ()-g.frame.originZ());
        if((elbow.getX()-roadX)*side<5 || Math.abs(elbow.getX()-roadX)>90) return null;
        var lane=new LinkedHashMap<Long,BlockPos>();
        // Straight, level freight apron. The five-wide outside bend stays level through the corner.
        for(int i=1;i<=5;i++) {
            var p=gate.relative(out,i);
            for(int w=-2;w<=2;w++) {
                var q=p.relative(out.getClockWise(),w);
                if(!groundCell(g,lane,q,grade)) return null;
            }
        }
        int joinZ=elbow.getZ(), joinY=t.height(roadX,joinZ), previous=grade;
        for(int x=elbow.getX();;x-=side){
            int row=Math.abs(x-elbow.getX())<=2 ? grade : t.height(x,joinZ);
            if(Math.abs(row-previous)>1) return null;
            for(int z=joinZ-2;z<=joinZ+2;z++){
                if(rect.contains(x,z)) return null;
                if(t.road(x,z)){
                    if(row!=t.height(x,z)) return null;
                    continue;
                }
                if(!groundCell(g,lane,new BlockPos(x,row,z),row)) return null;
            }
            previous=row;
            if(x==roadX) break;
        }
        // Use the side field port too. Two dry columns beyond each of the two open gate cells.
        for(int x=-2;x<=-1;x++) for(int z=18;z<=19;z++){
            var q=new BlockPos(x,0,z).rotate(c.turn).offset(origin);
            if(!groundCell(g,lane,q,grade) || t.road(q.getX(),q.getZ())) return null;
        }
        var box=new BoundingBox(rect.x0(),grade-1,rect.z0(),rect.x1(),grade+HEIGHT-1,rect.z1());
        for(var p:lane.values()){box.encapsulate(p.below());box.encapsulate(p.above(4));}
        for(var field:t.fieldCandidates())
            if(box.intersects(field.getX()-10,field.getZ()-10,field.getX()+10,field.getZ()+10)) return null;
        return new FittoaFarmsteadPlan(origin,c.turn,rect,gate,new BlockPos(roadX,joinY,joinZ),List.copyOf(lane.values()),box);
    }
    private static boolean groundCell(Ground g,LinkedHashMap<Long,BlockPos> lane,BlockPos p,int y){
        int x=p.getX(), z=p.getZ();
        if(!inCore(g,x,z) || reserved(g,x,z,false) || Math.abs(g.terrain.height(x,z)-y)>1) return false;
        var old=lane.putIfAbsent(p.atY(0).asLong(),p.atY(y));
        return old==null || old.getY()==y;
    }
    private static boolean inCore(Ground g,int x,int z) {return g.frame.weight(x,z)==1;}
    private static boolean reserved(Ground g,int x,int z,boolean building){
        var t=g.terrain;
        if(g.village.contains(x,z) || Math.max(Math.abs(x-t.spawn().getX()),Math.abs(z-t.spawn().getZ()))<=6) return true;
        if(building && (t.road(x,z) || t.road(x-2,z) || t.road(x+2,z))) return true;
        for(var f:t.fieldCandidates())
            if(Math.max(Math.abs(x-f.getX()),Math.abs(z-f.getZ()))<=12) return true;
        for(var oak:t.oaks()) if(Math.max(Math.abs(x-oak.getX()),Math.abs(z-oak.getZ()))<=4) return true;
        if(g.version==1) {
            return nearSegment(g.southGate,t.field(),x,z,5) || nearSegment(t.spawn(),g.tree,x,z,4)
                    || nearSegment(g.spur,g.tree,x,z,4);
        }
        return g.gatePassage.contains(x,z)
                || nearSegment(g.southGate,g.turn,x,z,4) || nearSegment(g.turn,g.approach,x,z,4)
                || nearSegment(t.spawn(),g.tree,x,z,8) || nearSegment(g.spur,g.tree,x,z,8);
    }
    private static boolean nearSegment(BlockPos a,BlockPos b,int x,int z,int radius){
        double dx=b.getX()-a.getX(), dz=b.getZ()-a.getZ();
        double f=Math.clamp(((x-a.getX())*dx+(z-a.getZ())*dz)/(dx*dx+dz*dz),0,1);
        double sx=x-a.getX()-f*dx, sz=z-a.getZ()-f*dz;
        return sx*sx+sz*sz<=radius*radius;
    }
}
