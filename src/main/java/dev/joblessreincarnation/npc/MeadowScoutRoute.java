package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/** Horizontal guidance only. The real teacher and horse validate and walk each short leg. */
final class MeadowScoutRoute {
    enum Bearing {
        SOUTH(0,1), SOUTH_EAST(1,1), SOUTH_WEST(-1,1), EAST(1,0),
        NORTH_EAST(1,-1), NORTH(0,-1), NORTH_WEST(-1,-1), WEST(-1,0);
        private static final Bearing[] ORDER = values();
        final double x, z;
        Bearing(int x, int z) { double n = Math.hypot(x,z); this.x=x/n; this.z=z/n; }
        static Bearing toward(BlockPos from, BlockPos to) {
            int dx=to.getX()-from.getX(), dz=to.getZ()-from.getZ();
            Bearing best=SOUTH;
            double score=Double.NEGATIVE_INFINITY;
            for (Bearing b : ORDER) {
                double dot=dx*b.x+dz*b.z;
                if (dot>score) { score=dot; best=b; }
            }
            return best;
        }
        BlockPos target(BlockPos gate, int distance) {
            return gate.offset((int)Math.round(distance*x),0,(int)Math.round(distance*z));
        }
    }

    private final AABB village;
    private final BlockPos[] corners;
    private final BlockPos gate,southExit;
    private final List<AABB> privatePlots=new ArrayList<>();
    @Nullable private MeadowPublicCrossing crossing;
    private boolean mapped;
    @Nullable private BlockPos bypass,bypassIntent;
    @Nullable private BlockPos choiceFrom;
    @Nullable private AABB choicePlot;
    private int chosenSide,refusedSides;
    private record Turn(BlockPos next,double length) {}

    /** The entry actually used, its failed end and the cells genuinely re-entered on one objective. */
    static final class Interior {
        private record Closure(BlockPos entry,BlockPos end,@Nullable BlockPos missing) {}
        private final List<Closure> closures=new ArrayList<>(3);
        private final LinkedHashMap<Long,Integer> visits=new LinkedHashMap<>();
        @Nullable private BlockPos entry,planStart;
        private boolean walkedPlan;
        private double nearest=Double.POSITIVE_INFINITY;

        void enter(BlockPos from) { if(entry==null) entry=from.immutable(); }
        void startPlan(BlockPos from) { planStart=from.immutable(); walkedPlan=false; }
        boolean walkedPlan() { return walkedPlan; }

        boolean available(BlockPos goal,BlockPos from,Predicate<BlockPos> missing) {
            closures.removeIf(c->c.missing()!=null && !missing.test(c.missing()));
            return closures.size()<3 && closures.stream().allMatch(c->differentEntrance(goal,c.entry(),from)
                    && differentEntrance(goal,c.end(),from));
        }

        void pause(BlockPos goal,BlockPos at,@Nullable BlockPos missing) {
            BlockPos start=entry==null ? at : entry;
            if(closures.size()<3 && closures.stream().allMatch(c->differentEntrance(goal,c.entry(),start)
                    && differentEntrance(goal,c.end(),at))) closures.add(new Closure(start.immutable(),at.immutable(),missing));
            entry=planStart=null; walkedPlan=false;
        }

        boolean pauseIncomplete(BlockPos goal,BlockPos at,@Nullable BlockPos edge,Predicate<BlockPos> missing) {
            if(walkedPlan || edge!=null && !missing.test(edge)) return false;
            pause(goal,at,edge);
            return true;
        }

        /** Only a newly arrived, issued walking leg enters this method. Planning and pauses have no receipts. */
        boolean arrived(BlockPos goal,BlockPos from,BlockPos at) {
            if (GraduationField.horizontalDistanceSquared(from,at)==0) return false;
            if (planStart!=null && GraduationField.horizontalDistanceSquared(planStart,at)>0) walkedPlan=true;
            if (GraduationField.horizontalDistanceSquared(from,at)<3*3) return false;
            long before=cell(from), after=cell(at);
            double distance=Math.sqrt(GraduationField.horizontalDistanceSquared(goal,at));
            if(distance<=nearest-12) { nearest=distance; visits.clear(); }
            visits.putIfAbsent(before,1);
            if(before==after) return false;
            int entries=visits.merge(after,1,Integer::sum);
            if(visits.size()>128) visits.pollFirstEntry();
            return entries>=4; // first arrival and three physical returns without fresh forward progress
        }
        private static long cell(BlockPos at) {
            return BlockPos.asLong(Math.floorDiv(at.getX(),6),0,Math.floorDiv(at.getZ(),6));
        }
    }

    static boolean differentEntrance(BlockPos target,BlockPos old,BlockPos from) {
        if(GraduationField.horizontalDistanceSquared(old,from)<24*24) return false;
        long ax=old.getX()-target.getX(),az=old.getZ()-target.getZ(),bx=from.getX()-target.getX(),bz=from.getZ()-target.getZ();
        return ax*bx+az*bz<=Math.abs(ax*bz-az*bx);
    }

    MeadowScoutRoute(BlockPos gate) {
        this.gate=gate.atY(0);
        int x=gate.getX()-88, z=gate.getZ()-175;
        int minX=x+BuenaVillageLayout.MIN, maxX=x+BuenaVillageLayout.MAX;
        int minZ=z+BuenaVillageLayout.MIN, maxZ=z+BuenaVillageLayout.MAX;
        village=new AABB(minX-1,-1,minZ-1,maxX+2,1,maxZ+2);
        corners=new BlockPos[]{new BlockPos(maxX+6,0,maxZ+6),new BlockPos(maxX+6,0,minZ-6),
                new BlockPos(minX-6,0,minZ-6),new BlockPos(minX-6,0,maxZ+6)};
        southExit=new BlockPos(gate.getX(),0,maxZ+6);
    }

    /** A geographic cue for an unobserved sector. On the south apron there is a real departure
     * road and an already walked way back to it. A ray toward a northern site can miss both. */
    BlockPos surveyHeading(BlockPos from,BlockPos target) {
        var bearing=Bearing.toward(gate,target);
        if (bearing.z>0) return target;
        boolean onApron=outside(from) && from.getZ()>gate.getZ() && Math.abs(from.getX()-gate.getX())>14
                && GraduationField.horizontalDistanceSquared(gate,from)<80*80;
        if (onApron && (bearing.z<0 || (from.getX()-gate.getX())*bearing.x<0)) return gate;
        if (bearing.z==0 && from.getZ()>village.getCenter().z && Math.abs(from.getX()-gate.getX())<32)
            return new BlockPos(gate.getX()+(int)(bearing.x*village.getXsize()/2),from.getY(),(int)village.getCenter().z);
        return target;
    }

    void mapLandmarks(BuenaVillagePlan plan,BuenaVillageLayout layout) {
        if(mapped) return;
        for (var part:layout.parts) {
            // The public square contains real usable paving. Its fixtures still get the usual
            // swept-body checks; only private building/field footprints are in this list.
            if (part.kind()!=BuenaVillageLayout.Kind.TREE && !part.key().equals("village_square") && plan.hasPart(part.key()))
                privatePlots.add(footprint(plan,part.rect()));
        }
        privatePlots.add(footprint(plan,layout.mud));
        var square=layout.byKey.get("village_square");
        if (square!=null && plan.hasPart(square.key())) crossing=new MeadowPublicCrossing(plan,layout,square.rect(),privatePlots);
        mapped=true;
    }

    private static AABB footprint(BuenaVillagePlan plan,BuenaVillageLayout.Rect r) {
        return new AABB(plan.originX+r.x0(),-1,plan.originZ+r.z0(),plan.originX+r.x1()+1,1,plan.originZ+r.z1()+1);
    }

    private @Nullable AABB privateAt(BlockPos point) {
        var p=flat(point);
        for(var plot:privatePlots) if(plot.contains(p)) return plot;
        return null;
    }

    BlockPos currentHeading(BlockPos from,BlockPos intent) {
        if (crossing!=null) crossing.observe(from);
        BlockPos street=crossing==null ? null : crossing.current(intent);
        if (street!=null) return street;
        return bypass!=null && intent.equals(bypassIntent) && GraduationField.horizontalDistanceSquared(from,bypass)>7*7
                && GraduationField.horizontalDistanceSquared(from,bypass)<=48*48
                ? bypass : surveyHeading(from,intent);
    }

    /** Called only by the unseen-sector scout. A confirmed site's approach keeps its existing routing. */
    @Nullable BlockPos publicCrossing(BlockPos from,BlockPos intent,Predicate<BlockPos> usable,Predicate<BlockPos> missing) {
        if (crossing==null) return null;
        crossing.observe(from);
        if (outside(from) || Bearing.toward(gate,intent).z>0) return null;
        return crossing.heading(from,intent,usable,missing);
    }

    boolean refusePublicCrossing(BlockPos intent) {
        return crossing!=null && crossing.refuse(intent);
    }

    boolean tryOtherShoulder(BlockPos from,BlockPos intent) {
        if(bypass==null || !intent.equals(bypassIntent) || choiceFrom==null
                || GraduationField.horizontalDistanceSquared(from,choiceFrom)>=4*4) return false;
        refusedSides|=chosenSide;
        bypass=null;
        return refusedSides!=3;
    }

    /** Do not make the interior of a private plot the end of a blind search. All proposed
     * shoulders stay within the ordinary 48-block leg and need the same real route checks. */
    @Nullable BlockPos surveyLandmark(BlockPos from,BlockPos intent,Predicate<BlockPos> usable) {
        var heading=surveyHeading(from,intent);
        if (bypass!=null && intent.equals(bypassIntent) && GraduationField.horizontalDistanceSquared(from,bypass)>7*7
                && GraduationField.horizontalDistanceSquared(from,bypass)<=48*48 && usable.test(bypass)) return bypass;
        bypass=null;
        int dx=heading.getX()-from.getX(), dz=heading.getZ()-from.getZ();
        double scale=48/Math.max(48,Math.hypot(dx,dz));
        var nominal=from.offset((int)Math.round(dx*scale),0,(int)Math.round(dz*scale));
        var plot=privateAt(nominal);
        if (plot==null) return heading;
        if(plot!=choicePlot || !intent.equals(bypassIntent) || choiceFrom==null || GraduationField.horizontalDistanceSquared(from,choiceFrom)>=4*4) {
            choicePlot=plot; choiceFrom=from.immutable(); refusedSides=0;
        }
        boolean alongZ=Math.abs(dz)>=Math.abs(dx);
        double best=Double.POSITIVE_INFINITY;
        for(int side:new int[]{-1,1}) for(int forward:new int[]{6,12,24,36}) {
            int sideMask=side<0 ? 1 : 2;
            if ((refusedSides&sideMask)!=0) continue;
            int x=alongZ ? (side<0 ? (int)plot.minX-3 : (int)plot.maxX+2) : from.getX()+Integer.signum(dx)*forward;
            int z=alongZ ? from.getZ()+Integer.signum(dz)*forward : (side<0 ? (int)plot.minZ-3 : (int)plot.maxZ+2);
            var p=new BlockPos(x,from.getY(),z);
            long distance=GraduationField.horizontalDistanceSquared(from,p);
            if(distance<=7*7 || distance>48*48 || privateAt(p)!=null || !usable.test(p)) continue;
            double score=Math.sqrt(distance)+.125*Math.sqrt(GraduationField.horizontalDistanceSquared(p,heading));
            // Prefer a clear approach when the nearest shoulder sits behind another private plot.
            for(var obstacle:privatePlots) if(!obstacle.contains(flat(from)) && obstacle.clip(flat(from),flat(p)).isPresent()) score+=48;
            if(score<best) { best=score; bypass=p; chosenSide=sideMask; }
        }
        bypassIntent=intent;
        return bypass;
    }

    /** Proposals only. The old footprints give heights on the tutor's approach. The layout
     * supplies at most 81 local road columns even without old footprints. Neither proves that a
     * present-day horse can pass; the caller validates each short leg with both actual navigators. */
    List<BlockPos> roadSteps(BuenaVillageLayout layout,BlockPos from,BlockPos heading,ExcursionTravelData data,boolean blind) {
        var options=new LinkedHashMap<Long,BlockPos>();
        if (blind && crossing!=null && crossing.isMark(heading)) options.put(heading.atY(0).asLong(),heading);
        for (int dx=-12;dx<=12;dx+=3) for (int dz=-12;dz<=12;dz+=3) {
            var p=from.offset(dx,0,dz);
            if (layout.road(p.getX()-gate.getX()+88,p.getZ()-gate.getZ()+175))
                options.put(p.atY(0).asLong(),p);
        }
        for (var p:data.yardRoad) options.put(p.atY(0).asLong(),p);
        if (heading.equals(gate)) {
            for (int i=Math.max(0,data.trail.size()-64);i<data.trail.size();i++) {
                var p=data.trail.get(i).teacher(); options.put(p.atY(0).asLong(),p);
            }
        }
        double remaining=Math.sqrt(GraduationField.horizontalDistanceSquared(from,heading))-4;
        var ordered=options.values().stream().filter(p->{
            long distance=GraduationField.horizontalDistanceSquared(from,p);
            return distance>=4*4 && distance<=12*12 && remaining>=0 && GraduationField.horizontalDistanceSquared(p,heading)<=remaining*remaining
                    && (!blind || privateAt(p)==null);
        }).sorted(Comparator.comparingLong(p->GraduationField.horizontalDistanceSquared(p,heading))).toList();
        var choices=new ArrayList<BlockPos>(6);
        for(var p:ordered) {
            if (choices.stream().noneMatch(q->GraduationField.horizontalDistanceSquared(p,q)<4)) choices.add(p);
            if (choices.size()==6) break;
        }
        return choices;
    }

    private static Vec3 flat(BlockPos p) { return new Vec3(p.getX()+.5,0,p.getZ()+.5); }
    boolean outside(BlockPos p) { return !village.contains(flat(p)); }
    boolean open(BlockPos from, BlockPos to) {
        return outside(from) && outside(to) && village.clip(flat(from),flat(to)).isEmpty();
    }

    boolean scoutLeg(BlockPos from, BlockPos to) {
        if (outside(from)) return open(from,to);
        // The party starts at the known south gate. Do not turn through the reserved farm or house
        // plots to reach a side field. A few blocks at the gate accommodate the pasture approach.
        return !needsExit(from) && to.getZ() >= from.getZ() && Math.abs(to.getX()-southExit.getX()) <= 7;
    }

    boolean needsExit(BlockPos at) {
        return !outside(at) && (Math.abs(at.getX()-southExit.getX())>7 || at.getZ()<southExit.getZ()-28);
    }

    /** Local targets only: each proposal still needs a real, presently walkable path for both actors. */
    List<BlockPos> exitSteps(BlockPos from) {
        var exits=new ArrayList<>(List.of(new BlockPos(corners[0].getX(),0,from.getZ()),
                new BlockPos(from.getX(),0,corners[0].getZ()),new BlockPos(corners[3].getX(),0,from.getZ()),
                new BlockPos(from.getX(),0,corners[1].getZ())));
        exits.sort(Comparator.comparingDouble(p->flat(from).distanceToSqr(flat(p))));
        List<BlockPos> steps=new ArrayList<>(12);
        for(int offset:new int[]{0,-3,3}) for(BlockPos exit:exits) {
            int dx=exit.getX()-from.getX(), dz=exit.getZ()-from.getZ();
            steps.add(from.offset(Math.clamp(dx,-10,10)+offset*Integer.signum(dz),0,
                    Math.clamp(dz,-10,10)-offset*Integer.signum(dx)));
        }
        return steps;
    }

    BlockPos toward(BlockPos from, BlockPos target) {
        if (!outside(from)) return southExit;
        return outsideRoute(from,target).next();
    }

    double estimatedLength(BlockPos from,BlockPos target) {
        if (outside(from)) return outsideRoute(from,target).length();
        return flat(from).distanceTo(flat(southExit))+outsideRoute(southExit,target).length();
    }

    static boolean advancedAlong(BlockPos start,BlockPos waypoint,BlockPos actual) {
        return Math.sqrt(GraduationField.horizontalDistanceSquared(start,waypoint))
                - Math.sqrt(GraduationField.horizontalDistanceSquared(actual,waypoint))>=4;
    }

    private Turn outsideRoute(BlockPos from,BlockPos target) {
        if (open(from,target)) return new Turn(target,flat(from).distanceTo(flat(target)));
        BlockPos next=null;
        double shortest=Double.POSITIVE_INFINITY;
        // Two visible corners, joined along the shorter perimeter. The margin lets a wide native
        // navigator finish shy of a corner without getting stuck on that same waypoint.
        for (int i=0;i<4;i++) {
            if (!open(from,corners[i])) continue;
            for (int j=0;j<4;j++) {
                if (!open(corners[j],target)) continue;
                int clockwise=(j-i+4)%4, reverse=(i-j+4)%4;
                int edges=Math.min(clockwise,reverse);
                double startDistance=flat(from).distanceTo(flat(corners[i]));
                double length=startDistance + edges*(corners[0].getX()-corners[3].getX())
                        + flat(corners[j]).distanceTo(flat(target));
                if (length >= shortest) continue;
                shortest=length;
                next=startDistance>2 ? corners[i] : edges==0 ? target : corners[(i+(clockwise<=reverse ? 1 : 3))%4];
            }
        }
        return new Turn(next==null ? southExit : next,shortest);
    }
}
