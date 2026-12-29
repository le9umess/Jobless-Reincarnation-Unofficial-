package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites.Kind;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites.Site;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain.Region;
import java.util.EnumSet;
import java.util.List;

/** Run with plain Java 21. No mod boot or world access. */
public final class IslandSitesTest {
    private static void check(boolean value, String why) {
        if (!value) throw new AssertionError(why);
    }

    public static void main(String[] args) {
        for (long seed : new long[] {945601272413284209L,-7129175840844464482L,-42L,0,Long.MIN_VALUE,
                Long.MAX_VALUE,-121604403994119124L,8318378929448679369L}) {
            DemonAtlas atlas = new DemonAtlas(seed);
            var main = new IslandTerrain(atlas,atlas.main());
            var plan = new IslandSites(atlas,main);
            checkPlan(atlas,main,plan);
            check(plan.all().size()==6,"missing basic site");
            check(plan.all().equals(new IslandSites(atlas,main,true).all()),"repeat");
            var off = new IslandSites(atlas,main,false);
            check(off.all().equals(plan.all().subList(0,4)),"story pair changes with structures");
            var fallback = new IslandSites(atlas,main,true,0);
            checkPlatforms(atlas,main,fallback);
            checkPlan(atlas,main,fallback);
            checkModes(plan,off,true);
            var last = new IslandSites(atlas,main,true,0,0);
            checkSpurs(atlas,main,last,new IslandSites(atlas,main,false,0,0));
            check(!plan.reserved(Integer.MIN_VALUE,Integer.MAX_VALUE),"outside");
            for (int cell=-4; cell<=4; cell++) {
                var opt = atlas.wild(cell,0);
                if (opt.isEmpty()) continue;
                var t = new IslandTerrain(atlas,opt.get());
                var wild = new IslandSites(atlas,t);
                var hidden = new IslandSites(atlas,t,false);
                check(hidden.all().isEmpty(),"wild structures disabled");
                checkModes(wild,hidden,false);
                check(new IslandSites(atlas,t,true,0).all().isEmpty(),"optional exhaustion");
                checkPlan(atlas,t,wild);
            }
            if (seed==945601272413284209L) {
                check(off.all().subList(0,2).equals(List.of(new Site(Kind.RUINS,8763,86,-3080,14),
                        new Site(Kind.DEN,7234,95,-2710,18))),"atlas v1 terrain rev 2 pair drift");
            }
        }
        System.out.println("PASS IslandSitesTest");
    }

    public static void checkModes(IslandSites on, IslandSites off, boolean story) {
        for (Site s : on.all()) {
            boolean visible = story && s.kind()!=Kind.WRECK && s.kind()!=Kind.HUNTERS;
            check(off.all().contains(s)==visible,"structure filter");
            int r=s.radius();
            for (int u=-r; u<=r; u++) for (int v=-r; v<=r; v++) {
                int x=s.x()+u, z=s.z()+v;
                check(on.reservedFull(x,z) && off.reservedFull(x,z),"terrain changed by structure option");
                check(off.reserved(x,z)==visible,"construction reservation mismatch");
                check(on.ground(x,z,s.y())==off.ground(x,z,s.y()),"changing slope");
            }
            check(!off.reservedFull(s.x()+r+1,s.z()) && !on.reservedFull(s.x(),s.z()-r-1),"full boundary");
        }
    }

    /** No random candidates and no ordinary platforms, on either side of the structure option. */
    public static void checkSpurs(DemonAtlas atlas, IslandTerrain t, IslandSites plan, IslandSites off) {
        check(plan.all().size()==2 && plan.all().equals(off.all()),"fallback or mode mismatch");
        var first=plan.all().getFirst();
        var last=plan.all().getLast();
        check(first.kind()==Kind.RUINS && last.kind()==Kind.DEN,"one T3 and one T4");
        check(Math.max(Math.abs(first.x()-last.x()),Math.abs(first.z()-last.z()))>1300,"separated axes");
        for (Site s:plan.all()) {
            check(plan.platform(s) && off.platform(s),"emergency support");
            int ex=Integer.signum(s.x()-t.island().x()), ez=Integer.signum(s.z()-t.island().z());
            check(Math.abs(ex)+Math.abs(ez)==1,"axis");
            int r=s.radius(), core=s.kind()==Kind.DEN?10:7;
            int centerRadius=Math.max(Math.abs(s.x()-t.island().x()),Math.abs(s.z()-t.island().z()));
            check(centerRadius>=1391,"outside caves and the story envelope");
            for (var mark : atlas.marks()) check(Math.hypot(s.x()-mark.x(),s.z()-mark.z())>500,"near story");
            int[] row=new int[51];
            for (int u=-25; u<=165; u++) {
                int width=Math.min(25,165-u);
                int prev=0;
                for (int v=-width;v<=width;v++){
                    int x=s.x()+u*ex-v*ez,z=s.z()+u*ez+v*ex;
                    var raw=t.sample(x,z);
                    check(!raw.sea() && !raw.salt() && !raw.trail() && raw.blend()==1,"must be dry land");
                    int grade=plan.ground(x,z,raw.ground());
                    check(grade==off.ground(x,z,raw.ground()) && grade>=62 && grade<256,"grade and mode");
                    if (u<165) check(plan.reserved(x,z) && off.reservedFull(x,z),"unprotected approach");
                    int d=Math.max(Math.abs(u),Math.abs(v));
                    if (d<=r) check(raw.region()!=Region.COAST && raw.region()!=Region.BLACKRIDGE,"wrong interior");
                    if (d<=core) check(grade==s.y()-1,"unsupported floor");
                    if (u==-25 || Math.abs(v)==25) check(grade==raw.ground(),"outer shoulder must tie into ground");
                    if (d<=r+1 || (u>r && Math.abs(v)<=1)) {
                        if (u>-r-1) check(Math.abs(row[v+25]-grade)<=1,"step on approach");
                        if (d<=r+1 && v>-r-1) check(Math.abs(prev-grade)<=1,"step across pad");
                    }
                    if (u==165) check(grade==62 && raw.ground()==62,"beach exit");
                    prev=row[v+25]=grade;
                }
            }
            check(t.sample(s.x()+166*ex,s.z()+166*ez).sea(),"offshore");
        }
    }

    public static void checkPlatforms(DemonAtlas atlas, IslandTerrain t, IslandSites fallback) {
        check(fallback.all().size()==2,"optional exhaustion must only leave the required pair");
        check(fallback.all().get(0).kind()==Kind.RUINS && fallback.all().get(1).kind()==Kind.DEN,"fallback identity");
        for (Site s : fallback.all()) {
            check(fallback.platform(s),"missing platform");
            int r=s.radius(),core=s.kind()==Kind.DEN?10:7;
            int[] row=new int[2*r+1];
            for (int u=-r; u<=r; u++) {
                int prev=0;
                for (int v=-r; v<=r; v++) {
                    int x=s.x()+u,z=s.z()+v;
                    var c=t.sample(x,z);
                    int grade=fallback.ground(x,z,c.ground());
                    check(!c.trail() && !c.sea() && !c.salt() && c.region()!=Region.COAST,"platform support");
                    check(fallback.reserved(x,z),"missing platform skirt");
                    int d=Math.max(Math.abs(u),Math.abs(v));
                    if (d>=r-1) check(grade==c.ground(),"outer rings");
                    if (d<=core) check(grade==s.y()-1,"level floor");
                    if (u>-r) check(Math.abs(grade-row[v+r])<=1,"platform slope x");
                    if (v>-r) check(Math.abs(grade-prev)<=1,"platform slope z");
                    row[v+r]=prev=grade;
                }
            }
        }
        check(fallback.ground(Integer.MAX_VALUE,Integer.MIN_VALUE,77)==77,"far grade");
    }

    /** Bits 0/1 identify RUINS/DEN with only the sea-level approach verified here. */
    public static int checkPlan(DemonAtlas atlas, IslandTerrain terrain, IslandSites plan) {
        EnumSet<Kind> seen = EnumSet.noneOf(Kind.class);
        var island = terrain.island();
        int coastal = 0;
        for (Site s : plan.all()) {
            check(seen.add(s.kind()),"duplicate site");
            int r = s.radius(), x = s.x(), z = s.z();
            check(terrain.sample(x,z).ground()+1 == s.y(),"centre feet");
            for (Site other : plan.all()) {
                if (other!=s) check(Math.max(Math.abs(x-other.x()), Math.abs(z-other.z()))
                        > r+other.radius()+128,"separation");
            }
            check(!plan.reserved(x-r-1,z) && !plan.reserved(x,z+r+1),"radius overreach");
            if (island.story()) {
                for (var p : atlas.marks())
                    check(Math.max(Math.abs(x-p.x()),Math.abs(z-p.z()))>r+120,"anchor overlap");
                var m = atlas.marks().get(1);
                check(Math.abs(x-m.x())>r+110 || Math.abs(z-m.z())>r+96,"village overlap");
            }
            // Re-read in the opposite direction. Do not rely on corner or centre probes.
            int[] row = new int[r*2+1];
            for (int u=r; u>=-r; u--) {
                int last=0;
                for (int v=r; v>=-r; v--) {
                    var c=terrain.sample(x+u,z+v);
                    check(plan.reserved(x+u,z+v),"unprotected foundation");
                    check(!c.salt() && !c.trail() && !c.sea() && c.blend()==1,"bad support");
                    check((c.region()==Region.COAST)==(s.kind()==Kind.WRECK),"wrong coast");
                    if (u<r) check(Math.abs(row[v+r]-c.ground())<=1,"east step");
                    if (v<r) check(Math.abs(last-c.ground())<=1,"south step");
                    row[v+r]=last=c.ground();
                    int offset=Math.abs(c.ground()+1-s.y());
                    check(offset<=(s.kind()==Kind.SALT_FALL?10:5),"outer relief");
                    if (s.kind()!=Kind.SALT_FALL && Math.max(Math.abs(u),Math.abs(v))
                            <= (s.kind()==Kind.DEN?10:s.kind()==Kind.RUINS?7:5))
                        check(offset<=2 || plan.platform(s),"core relief");
                }
            }
            if (s.kind()==Kind.SALT_FALL) {
                boolean salt=false;
                for (int d : new int[]{-1,1}) {
                    int a=d*r,b=19*d;
                    salt |= terrain.sample(x+b,z).salt()
                            && terrain.sample(x-a,z).ground()-terrain.sample(x+a,z).ground()>=4;
                    salt |= terrain.sample(x,z+b).salt()
                            && terrain.sample(x,z-a).ground()-terrain.sample(x,z+a).ground()>=4;
                }
                check(salt,"missing lower wash or upper bank");
            }
            if (s.kind()!=Kind.RUINS && s.kind()!=Kind.DEN && s.kind()!=Kind.WRECK) continue;
            boolean land=false;
            if (island.story() && s.kind()!=Kind.WRECK) {
                for (var p : atlas.marks().subList(0,4)) {
                    if (line(terrain,x,z,p.x(),p.z(),false)
                            || line(terrain,x,z,p.x(),z,false) && line(terrain,p.x(),z,p.x(),p.z(),false)
                            || line(terrain,x,z,x,p.z(),false) && line(terrain,x,p.z(),p.x(),p.z(),false)) {
                        land=true;
                        break;
                    }
                }
            }
            if (!land) {
                int dx=x-island.x(), dz=z-island.z();
                double f=(island.radius()+2)/Math.sqrt((double)dx*dx+(double)dz*dz);
                check(line(terrain,x,z,island.x()+(int)Math.round(dx*f),island.z()+(int)Math.round(dz*f),true),
                        "missing route or landing");
                if (s.kind()!=Kind.WRECK) coastal |= s.kind()==Kind.DEN ? 2 : 1;
            }
        }
        if (island.story()) check(seen.containsAll(EnumSet.of(Kind.RUINS,Kind.DEN)),"missing mandatory pair");
        return coastal;
    }

    private static boolean line(IslandTerrain t,int x,int z,int xe,int ze,boolean beach) {
        int a=Math.abs(xe-x),b=Math.abs(ze-z),cx=0,cz=0;
        int ground=t.sample(x,z).ground();
        while (cx<a || cz<b) {
            if (cx<a && cx*b<=cz*a) {
                cx++;
                x+=Integer.signum(xe-x);
            } else {
                cz++;
                z+=Integer.signum(ze-z);
            }
            var next=t.sample(x,z);
            if (next.sea()) return beach && ground==62;
            if (Math.abs(next.ground()-ground)>1) return false;
            ground=next.ground();
        }
        return !beach;
    }
}
