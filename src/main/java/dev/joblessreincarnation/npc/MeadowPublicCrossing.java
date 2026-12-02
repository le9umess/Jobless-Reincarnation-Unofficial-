package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A blind scout can take a public cross street when the road beyond its square leads into
 * a protected plot. These geographic marks still require the ordinary teacher and horse walks. */
final class MeadowPublicCrossing {
    private record Street(int side,List<BlockPos> marks) {
        BlockPos mouth() { return marks.getFirst(); }
        BlockPos end() { return marks.getLast(); }
    }

    private final List<Street> streets=new ArrayList<>(2);
    private final List<AABB> privatePlots;
    private final AABB junction,neighbourhood;
    private final Vec3 centre;
    @Nullable private Street active;
    @Nullable private BlockPos intent;
    private int stage,refused;
    private boolean crossedThisVisit;

    MeadowPublicCrossing(BuenaVillagePlan plan,BuenaVillageLayout layout,BuenaVillageLayout.Rect square,List<AABB> privatePlots) {
        this.privatePlots=privatePlots;
        int x0=plan.originX+square.x0(), x1=plan.originX+square.x1(), z0=plan.originZ+square.z0(), z1=plan.originZ+square.z1();
        centre=new Vec3((x0+x1+1)*.5,0,(z0+z1+1)*.5);
        // Include the incoming stretch of the south road, before its next 48-block projection
        // can land inside a house. Beyond this junction there is no general sideways exemption.
        junction=new AABB(x0-4,-1,z0-4,x1+5,1,z1+25);
        findStreet(plan,layout,square,-1);
        findStreet(plan,layout,square,1);
        AABB area=junction;
        for(var street:streets) area=area.minmax(new AABB(street.end().atY(0)));
        neighbourhood=area.inflate(8,0,8);
    }

    private void findStreet(BuenaVillagePlan plan,BuenaVillageLayout layout,BuenaVillageLayout.Rect square,int side) {
        int edge=side<0 ? square.x0() : square.x1(), mid=(square.z0()+square.z1())/2;
        int z=mid, nearest=Integer.MAX_VALUE;
        for(int row=square.z0();row<=square.z1();row++) {
            if (Math.abs(row-mid)<nearest && streetCell(plan,layout,edge+side,row)) { z=row; nearest=Math.abs(row-mid); }
        }
        if (nearest==Integer.MAX_VALUE) return;
        var line=new ArrayList<BlockPos>();
        for(int i=0;i<=64;i++) {
            int x=edge+i*side;
            if(!streetCell(plan,layout,x,z)) {
                if(streetCell(plan,layout,x,z-1)) z--;
                else if(streetCell(plan,layout,x,z+1)) z++;
                else break;
            }
            line.add(new BlockPos(plan.originX+x,plan.height(x,z)+1,plan.originZ+z));
        }
        // Door spurs are not exits. Leave the wide body one road cell before the far border.
        if (line.size()<14) return;
        var end=line.get(line.size()-2);
        var marks=line.size()>42 ? List.of(line.getFirst(),line.get(line.size()/2),end) : List.of(line.getFirst(),end);
        streets.add(new Street(side<0 ? 1 : 2,marks));
    }

    private boolean streetCell(BuenaVillagePlan plan,BuenaVillageLayout layout,int x,int z) {
        if (!layout.road(x,z) || !(layout.road(x,z-1) || layout.road(x,z+1))) return false;
        for(var plot:privatePlots) if(plot.contains(plan.originX+x+.5,0,plan.originZ+z+.5)) return false;
        return true;
    }

    @Nullable BlockPos current(BlockPos goal) {
        return active!=null && goal.equals(intent) ? active.marks().get(stage) : null;
    }

    boolean isMark(BlockPos mark) { return active!=null && active.marks().get(stage).equals(mark); }

    void observe(BlockPos from) {
        if ((intent!=null || crossedThisVisit) && !neighbourhood.contains(from.getX()+.5,0,from.getZ()+.5)) {
            active=null; intent=null; refused=0; crossedThisVisit=false;
        }
    }

    boolean refuse(BlockPos goal) {
        if(active==null || !goal.equals(intent)) return false;
        refused|=active.side();
        active=null;
        return streets.stream().anyMatch(s->(refused&s.side())==0);
    }

    @Nullable BlockPos heading(BlockPos from,BlockPos goal,Predicate<BlockPos> usable,Predicate<BlockPos> missing) {
        if (crossedThisVisit || streets.isEmpty()) return null;
        Vec3 feet=new Vec3(from.getX()+.5,0,from.getZ()+.5);
        if (active==null) {
            // One refused arm can be exchanged once near this same junction. A new compass label
            // cannot cause the party to cross back and forth on streets it has already attempted.
            boolean retry=goal.equals(intent) && refused!=0 && feet.distanceToSqr(centre)<=48*48;
            if (!junction.contains(feet) && !retry) return null;
            Vec3 direction=new Vec3(goal.getX()+.5,0,goal.getZ()+.5).subtract(centre);
            Vec3 ahead=centre.add(direction.scale(Math.min(1,48/Math.max(1,direction.length()))));
            if (privatePlots.stream().noneMatch(p->p.clip(centre,ahead).isPresent())) return null;
            double best=Double.POSITIVE_INFINITY;
            for(var street:streets) {
                if ((refused&street.side())!=0 || missing.test(street.mouth()) || !usable.test(street.mouth())) continue;
                boolean cold=missing.test(street.end());
                if (!cold && !usable.test(street.end())) continue;
                double cost=distance(from,street.mouth())+distance(street.mouth(),street.end())+distance(street.end(),goal)+(cold ? 96 : 0);
                if (cost<best) { best=cost; active=street; }
            }
            if (active==null) return null;
            stage=0;
        }
        // A fresh compass label can use the physically selected street. Only a real refusal
        // marks its side as blocked; arrival suppresses a reversal on this visit to the square.
        intent=goal.immutable();
        while(GraduationField.horizontalDistanceSquared(from,active.marks().get(stage))<=4*4) {
            if(++stage==active.marks().size()) { crossedThisVisit=true; active=null; return null; }
        }
        return active.marks().get(stage);
    }

    private static double distance(BlockPos a,BlockPos b) { return Math.sqrt(GraduationField.horizontalDistanceSquared(a,b)); }
}
