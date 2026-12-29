package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.VillageKit.Cell;
import dev.joblessreincarnation.worldgen.demon.village.VillageKit.House;
import dev.joblessreincarnation.worldgen.demon.village.VillageKit.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** One deterministic construction pass over the analytic terrain. Never queries a chunk. */
final class MigurdPlan {
    static final int RX = 110, RZ = 96;
    private static final int W = 2 * RX + 1, N = W * (2 * RZ + 1);
    private static final int[] BEARING={-W,1,W,-1};
    private static final int[] NEIGHBORS = {-W, -1, 1, W};
    // Desired floor centres, not world coordinates. Actual trail, grade and other plots win.
    private static final int[][] SITES = {
        {0,-20}, {-22,-9}, {21,-11}, {-4,-42}, {40,-19}, {-22,-29},
        {22,-29}, {13,-43}, {34,-39}, {-19,-48}, {15,9}, {32,5}
    };
    private static final int[][] LIGHTS = {{-6,3}, {11,-29}, {33,-14}, {18,14}};

    record Edit(Point pos, char code, int turn) {}
    record Result(Point meeting, List<Point> doors, List<Edit> edits) {}
    enum Mode { ORIGINAL, GRADED, RELOCATED, CORE, GATEHOUSE, NATURAL }
    record Outcome(Result layout, Mode mode, String reason) {
        boolean full() { return mode==Mode.ORIGINAL || mode==Mode.GRADED || mode==Mode.RELOCATED; }
    }

    private record Plot(int x, int z, int y, int turn, House house) {
        int cell(int u, int v) {
            return turn == 0 ? at(x+u,z+v) : at(x-v,z+u);
        }
    }
    private record Step(int i,int cost) {}
    private final int ox, oz;
    private final long seed;
    private final VillageKit kit;
    private final int[] raw = new int[N], grade = new int[N], locked = new int[N];
    private final boolean[] forbidden = new boolean[N], roof = new boolean[N];
    private final boolean[] mainTrail = new boolean[N], route = new boolean[N], street = new boolean[N], taken = new boolean[N];
    private final List<Plot> plots = new ArrayList<>();
    private final List<Point> doors = new ArrayList<>();
    private final Map<Point,Edit> edits = new LinkedHashMap<>();
    private int field;

    private static int at(int x,int z) { return (z + RZ)*W + x + RX; }
    private static int x(int i) { return i % W - RX; }
    private static int z(int i) { return i / W - RZ; }
    private Point point(int i,int y) { return new Point(ox+x(i),y,oz+z(i)); }
    private int jitter(int n) {
        long v = seed + n*0x9e3779b97f4a7c15L;
        v = (v ^ v >>> 30) * 0xbf58476d1ce4e5b9L;
        v = (v ^ v >>> 27) * 0x94d049bb133111ebL;
        return Math.floorMod(v ^ v >>> 31,5)-2;
    }

    MigurdPlan(DemonAtlas atlas, IslandTerrain terrain, VillageKit pieces) {
        if (!terrain.island().story() || !terrain.island().equals(atlas.main()))
            throw new IllegalArgumentException("Migurd village requires the story island");
        var center = atlas.marks().get(1);
        ox = center.x();
        oz = center.z();
        seed = atlas.seed();
        kit = pieces;
        for (int i=0; i<N; i++) {
            var c = terrain.sample(ox+x(i),oz+z(i));
            raw[i] = c.ground();
            route[i] = mainTrail[i] = c.trail();
            forbidden[i] = c.sea() || c.salt() || c.blend()<1 || c.trail();
        }
    }

    // A retry uses only immutable samples, never a previous attempt's edits or locks.
    private MigurdPlan(MigurdPlan original) {
        ox=original.ox;
        oz=original.oz;
        seed=original.seed;
        kit=original.kit;
        System.arraycopy(original.raw,0,raw,0,N);
        System.arraycopy(original.mainTrail,0,mainTrail,0,N);
        System.arraycopy(mainTrail,0,route,0,N);
        System.arraycopy(original.forbidden,0,forbidden,0,N);
    }

    Result plan() { return planWithFallback().layout(); }

    /** Caller may log reason once when this atlas is installed. NATURAL has no settlement. */
    Outcome planWithFallback() {
        var failures=new StringBuilder();
        for (Mode mode:Mode.values()) {
            if (mode==Mode.NATURAL) break;
            try {
                var attempt=new MigurdPlan(this);
                var result=attempt.build(mode);
                if (mode!=Mode.ORIGINAL && !attempt.connected(result))
                    throw new IllegalStateException("Disconnected replacement doors");
                return new Outcome(result, mode, failures.toString());
            } catch (RuntimeException failure) {
                if (!failures.isEmpty()) failures.append(" | ");
                failures.append(mode).append(": ").append(failure.getClass().getSimpleName())
                        .append(": ").append(failure.getMessage());
            }
        }
        int center=at(0,0);
        var empty=new Result(point(center,raw[center]+1),List.of(),List.of());
        return new Outcome(empty,Mode.NATURAL,failures.toString());
    }

    private Result build(Mode mode) {
        int center = at(0,0);
        for (int z=-7; z<=7; z++) for (int x=-7; x<=7; x++) {
            int i=at(x,z);
            forbidden[i]=true;
            if (x*x+z*z<=13) {
                route[i]=true;
                lock(i,raw[center]);
            }
        }
        int count=switch (mode) {
            case CORE -> 3;
            case GATEHOUSE -> 1;
            default -> SITES.length;
        };
        boolean full=count==SITES.length;
        if (kit.houses().size()<count) throw new IllegalStateException("Missing Migurd house for " + mode);
        // Relocation reserves two extra columns around the floor when choosing
        // each site. The actual protection, rotation and terrain tests stand.
        int margin=mode==Mode.RELOCATED ? 2 : 0;
        for (int i=0;i<count;i++) {
            House h=mode==Mode.GATEHOUSE ? kit.houses().getLast() : kit.houses().get(i);
            int turn=(i==8 || i==11) ? 1 : 0;
            int site=find(SITES[i][0]+jitter(i*2+1),SITES[i][1]+jitter(i*2+2),h.rx()+margin,h.rz()+margin);
            plots.add(lockPlot(new Plot(x(site),z(site),raw[site],turn,h),mode!=Mode.ORIGINAL));
            protect(site,h.rx(),h.rz());
        }
        if (full) {
            field=find(-15+jitter(31),14+jitter(32),7,6);
            protect(field,8,7);
            for (int dx=-3;dx<=-1;dx++) roof[field+dx-7*W]=false;
        }
        smooth();
        for (Plot p:plots) connect(p);
        // A bare rim cell between the two crops stays accessible through the uphill fence.
        if (full) connect(field-2-7*W,field-2-8*W);
        buildGround();
        for (Plot p:plots) house(p);
        if (full) plant();
        if (mode!=Mode.GATEHOUSE) square();
        if (full) {
            // Validate at the point of use. VM-generated bounds exceptions may lose their
            // messages on a hot path and must not define the outcome or its diagnostic.
            if (kit.lamps().size()<2) throw new IllegalStateException("Missing Migurd lamp kit");
            int[] toward=returnSteps();
            for (int n=0;n<LIGHTS.length;n++) lamp(LIGHTS[n][0],LIGHTS[n][1],n==3,toward);
            fences();
            yards();
        }
        return new Result(point(center,grade[center]+1),List.copyOf(doors),List.copyOf(edits.values()));
    }

    // A flat shell, its bank and its apron share a single height. Project the
    // raw centre onto the earlier locks' Manhattan cones before fixing this plot.
    // Every previously feasible layout already contains its raw height here.
    private Plot lockPlot(Plot p,boolean adjust) {
        House h=p.house();
        int[] cells=new int[h.shell().size()+h.bank().size()+6];
        int count=0;
        for (Cell b:h.shell()) if (b.y()==0) cells[count++]=p.cell(b.x(),b.z());
        for (Cell b:h.bank()) cells[count++]=p.cell(b.x(),b.z());
        for (int u=-1;u<=1;u++) for (int j=1;j<=2;j++) cells[count++]=p.cell(u,h.rz()+j);

        if (!adjust) {
            for (int j=0;j<count;j++) lock(cells[j],p.y());
            return p;
        }
        int reach=0;
        for (int j=0;j<count;j++)
            reach=Math.max(reach,Math.abs(x(cells[j])-p.x())+Math.abs(z(cells[j])-p.z()));
        int low=-4096, high=4096;
        for (int i=0;i<N;i++) if (locked[i]!=0) {
            // The entire remaining interval already fits a sufficiently distant lock.
            int minDistance=Math.abs(x(i)-p.x())+Math.abs(z(i)-p.z())-reach;
            if (minDistance>=Math.max(locked[i]-low,high-locked[i])) continue;
            int distance=Integer.MAX_VALUE;
            for (int j=0;j<count;j++) {
                int d=Math.abs(x(i)-x(cells[j]))+Math.abs(z(i)-z(cells[j]));
                distance=Math.min(distance,d);
            }
            low=Math.max(low,locked[i]-distance);
            high=Math.min(high,locked[i]+distance);
        }
        if (low>high) throw new IllegalStateException("No feasible flat Migurd floor");
        int y=Math.clamp(p.y(),low,high);
        for (int j=0;j<count;j++) lock(cells[j],y);
        return y==p.y() ? p : new Plot(p.x(),p.z(),y,p.turn(),h);
    }

    // Confirm a walk on actual planned paving, with headroom on both sides of steps.
    private boolean connected(Result result) {
        var seen=new HashSet<Point>();
        var queue=new ArrayDeque<Point>();
        Point start=result.meeting();
        if (!walkable(start)) return false;
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty()) {
            var p=queue.removeFirst();
            for (int dir:NEIGHBORS) for (int dy=-1;dy<=1;dy++) {
                var q=new Point(p.x()+dir%W,p.y()+dy,p.z()+dir/W);
                if (seen.contains(q) || !walkable(q)) continue;
                if (dy!=0 && material(dy>0 ? p : q,2)!='.') continue;
                seen.add(q);
                queue.add(q);
            }
        }
        return seen.containsAll(result.doors());
    }

    private boolean walkable(Point p) {
        return "xcpshBW".indexOf(material(p,-1))>=0 && material(p,0)=='.' && material(p,1)=='.';
    }

    private char material(Point p,int dy) {
        var edit=edits.get(new Point(p.x(),p.y()+dy,p.z()));
        return edit==null ? '.' : edit.code();
    }

    private void lock(int i,int y) {
        if (locked[i]!=0 && locked[i]!=y) throw new IllegalStateException("Conflicting floor heights");
        locked[i]=y;
    }

    private void protect(int i,int rx,int rz) {
        for (int z=-rz;z<=rz;z++) for (int x=-rx;x<=rx;x++) {
            int j=i+z*W+x;
            forbidden[j]=roof[j]=taken[j]=true;
        }
    }

    // Bounded search, no retried world seed and no placement over either incoming trail.
    private int find(int px,int pz,int rx,int rz) {
        for (int r=0;r<=120;r++) {
            for (int dz=-r;dz<=r;dz++) {
                for (int dx=-r;dx<=r;dx+=Math.abs(dz)==r ? 1 : 2*r) {
                    int cx=px+dx, cz=pz+dz;
                    if (Math.abs(cx)+rx>RX-18 || Math.abs(cz)+rz>RZ-18) continue;
                    if (vacant(cx,cz,rx+5,rz+5)) return at(cx,cz);
                }
            }
        }
        throw new IllegalStateException("No safe Migurd plot on the story terrace");
    }

    private boolean vacant(int cx,int cz,int rx,int rz) {
        for (int j=-rz;j<=rz;j++) {
            int a=at(cx-rx,cz+j);
            for (int i=a;i<=a+2*rx;i++) if (forbidden[i]) return false;
        }
        return true;
    }

    // Intersect the Manhattan grade cones of every locked footprint. This keeps
    // each door and its apron level without stamping a rectangular cliff.
    private void smooth() {
        int[] low=new int[N], high=new int[N];
        for (int i=0;i<N;i++) {
            low[i]=locked[i]==0 ? -4096 : locked[i];
            high[i]=locked[i]==0 ? 4096 : locked[i];
        }
        for (int i=0;i<N;i++) {
            if (i>=W) slope(low,high,i,i-W);
            if (i%W!=0) slope(low,high,i,i-1);
        }
        for (int i=N-1;i>=0;i--) {
            if (i+W<N) slope(low,high,i,i+W);
            if (i%W!=W-1) slope(low,high,i,i+1);
            if (low[i]>high[i]) throw new IllegalStateException("Overlapping village slopes");
            grade[i]=Math.clamp(raw[i],low[i],high[i]);
        }
    }

    private static void slope(int[] low,int[] high,int i,int j) {
        low[i]=Math.max(low[i],low[j]-1);
        high[i]=Math.min(high[i],high[j]+1);
    }

    private void connect(Plot plot) {
        int entrance=plot.house().rz();
        int first=plot.cell(0,entrance+1), start=plot.cell(0,entrance+2);
        doors.add(point(first,plot.y()+1));
        connect(first,start);
    }

    private void connect(int first,int start) {
        int[] score=new int[N], parent=new int[N];
        Arrays.fill(score,Integer.MAX_VALUE);
        var open=new PriorityQueue<>(Comparator.comparingInt(Step::cost).thenComparingInt(Step::i));
        open.add(new Step(start,0));
        score[start]=0;
        parent[start]=-1;
        while (!open.isEmpty()) {
            var next=open.remove();
            int i=next.i();
            if (score[i]!=next.cost()) continue;
            if (route[i]) {
                for (int j=i;j>=0;j=parent[j]) route[j]=true;
                route[first]=true;
                return;
            }
            for (int step:NEIGHBORS) {
                int j=i+step;
                if (roof[j] || Math.abs(x(j))>=RX-2 || Math.abs(z(j))>=RZ-2) continue;
                int rise=Math.abs(grade[i]-grade[j]);
                if (rise>1) continue;
                int cost=score[i]+6+rise*8+jitter(j+5000);
                if (cost<score[j]) {
                    score[j]=cost;
                    parent[j]=i;
                    open.add(new Step(j,cost));
                }
            }
        }
        throw new IllegalStateException("No walkable lane to Migurd doorway");
    }

    private void put(int i,int y,char code) { put(i,y,code,0); }
    private void put(int i,int y,char code,int turn) {
        Point pos=point(i,y);
        edits.put(pos,new Edit(pos,code,turn));
    }

    private void buildGround() {
        for (int i=0;i<N;i++) if (route[i]) {
            street[i]=true;
            if (Math.abs(x(i))<RX-1 && Math.abs(z(i))<RZ-1) {
                for (int step:NEIGHBORS) if (!roof[i+step]) street[i+step]=true;
            }
        }
        for (int i=0;i<N;i++) {
            int y=grade[i];
            if (raw[i]!=y) {
                for (int t=raw[i]+1;t<y;t++) put(i,t,'h');
                for (int t=y+1;t<=raw[i];t++) put(i,t,'.');
                put(i,y,'c');
            }
        }
        // Rank small patches separately on the main trail and the alleys.
        // A higher score near the verge softens both edges without a repeating diagonal grid.
        List<Integer> highway=new ArrayList<>(), lanes=new ArrayList<>();
        int[] wear=new int[N];
        for (int i=0;i<N;i++) if (street[i]) {
            int edge=0;
            for (int step:NEIGHBORS) {
                int j=i+step;
                if (j>=0 && j<N && Math.abs(x(j)-x(i))<=1 && !street[j]) edge++;
            }
            int tile=Math.floorDiv(x(i)+1,3)+101*Math.floorDiv(z(i),2);
            wear[i]=5*jitter(tile+71237)+3*jitter(Math.floorDiv(x(i),2)+131*Math.floorDiv(z(i)+1,3)+27103)
                    +jitter(i+99521)+Math.min(2,edge)*6;
            (mainTrail[i] ? highway : lanes).add(i);
        }
        for (List<Integer> path:List.of(highway,lanes)) {
            path.sort(Comparator.comparingInt((Integer i)->wear[i]).reversed().thenComparingInt(i->i));
            int warm=(path.size()*3+5)/10;
            for (int n=0;n<path.size();n++) {
                int i=path.get(n);
                int tile=Math.floorDiv(x(i),2)+89*Math.floorDiv(z(i),3);
                char paving=n>=warm ? 'p' : jitter(tile+391)<0 ? 'x' : 'c';
                put(i,grade[i],paving);
                for (int dy=1;dy<=3;dy++) put(i,grade[i]+dy,'.');
            }
        }
        for (Plot p:plots) {
            for (int u=-1;u<=1;u++) for (int j=1;j<=2;j++) {
                int i=p.cell(u,p.house().rz()+j);
                if (street[i]) put(i,grade[i],j==1 && u!=0 ? 'B' : 'c');
            }
        }
    }

    // Walk the graded street grid outward once. Each overhead street arrow
    // points along a real return step, not toward its mounting post.
    private int[] returnSteps() {
        int[] toward=new int[N];
        Arrays.fill(toward,-1);
        int center=at(0,0);
        int[] queue=new int[N];
        queue[0]=center;
        toward[center]=0;
        int end=1;
        for (int head=0;head<end;head++) {
            int i=queue[head];
            for (int q=0;q<4;q++) {
                int j=i+BEARING[q];
                if (j<0 || j>=N || Math.abs(x(j)-x(i))>1 || !street[j] || toward[j]>=0
                        || Math.abs(grade[j]-grade[i])>1) continue;
                toward[j]=(q+2)&3;
                queue[end++]=j;
            }
        }
        return toward;
    }

    private void house(Plot plot) {
        House house=plot.house();
        for (Cell c:house.shell()) {
            int i=plot.cell(c.x(),c.z());
            int facing=(c.material()=='l' || c.material()=='K') ? (plot.turn()+2)&3 : plot.turn();
            if (c.material()=='E') {
                // Low edge faces away from the crown. The authored doorway faces south.
                int local=Math.abs(c.x())*house.rz()>Math.abs(c.z())*house.rx()
                        ? (c.x()>0 ? 1 : 3) : (c.z()>0 ? 2 : 0);
                facing=(local+facing)&3;
            }
            put(i,plot.y()+c.y(),c.material(),facing);
        }
        for (Cell c:house.bank()) {
            // Only the approved outer air pockets accept the uphill earth course.
            put(plot.cell(c.x(),c.z()),plot.y()+c.y(),c.material());
        }
    }

    private void plant() {
        for (Cell c:kit.field()) {
            int i=field+c.x()+W*c.z();
            put(i,grade[i]+c.y(),c.material());
        }
        for (int offset:new int[] {-3-6*W,3+5*W}) {
            int i=field+offset;
            put(i,grade[i]+1,'*');
        }
    }

    private boolean free(int i) {
        return !taken[i] && !street[i] && x(i)*x(i)+z(i)*z(i)>16;
    }

    private void square() {
        // Keep the hearth facing the meeting floor. The low upwind wall and
        // split wood sit off the lane and do not take any reunion standing cell.
        int best=-1,score=Integer.MAX_VALUE,back=0;
        for (int dz=-11;dz<=11;dz++) for (int dx=-11;dx<=11;dx++) {
            int i=at(dx,dz);
            if (!free(i)) continue;
            int side=Math.abs(dx)>Math.abs(dz) ? (dx>0 ? 1 : 3) : (dz>0 ? 2 : 0);
            int away=BEARING[side], cross=BEARING[(side+1)&3];
            if (!street[i-away] || !free(i+away) || !free(i+away-cross) || !free(i+away+cross)) continue;
            int d=dx*dx+dz*dz+5*Math.abs(grade[i+away]-grade[i]);
            if (d<score) { best=i;score=d;back=side; }
        }
        if (best<0) throw new IllegalStateException("Missing village hearth");
        int rear=best+BEARING[back], cross=BEARING[(back+1)&3];
        taken[best]=true;
        put(best,grade[best],'h');
        put(best,grade[best]+1,'f',back);
        dress(rear-cross,'G',back);
        dress(rear,'B',back);
        dress(rear+cross,'U',back);
    }

    private void dress(int i,char material,int facing) {
        taken[i]=true;
        put(i,grade[i],material=='A' ? 'x' : 'h');
        put(i,grade[i]+1,material,facing);
    }

    private boolean nearDoor(int i) {
        for (Point p:doors) {
            if (Math.abs(ox+x(i)-p.x())+Math.abs(oz+z(i)-p.z())<5) return true;
        }
        return false;
    }

    private void lamp(int aimX,int aimZ,boolean flag,int[] toward) {
        int best=-1, angle=0, score=Integer.MAX_VALUE;
        for (int dz=-50;dz<=50;dz++) for (int dx=-50;dx<=50;dx++) {
            int i=at(aimX+dx,aimZ+dz);
            if (!free(i) || dx*dx+dz*dz>=score || nearDoor(i)) continue;
            for (int q=0;q<4;q++) {
                int direction=switch (q) {
                    case 0 -> 1;
                    case 1 -> W;
                    case 2 -> -1;
                    default -> -W;
                };
                if (toward[i+direction]<0 || taken[i+direction] || grade[i+direction]>grade[i]) continue;
                if (flag && (!free(i-direction) || grade[i-direction]>grade[i])) continue;
                best=i; angle=q; score=dx*dx+dz*dz;
                break;
            }
        }
        if (best<0) throw new IllegalStateException("Missing roadside lantern");
        int direction=switch (angle) {
            case 0 -> 1; case 1 -> W; case 2 -> -1; default -> -W;
        };
        for (Cell c:kit.lamps().get(flag ? 1 : 0)) {
            int i=best+direction*c.x();
            int turn=c.material()=='l' ? toward[i] : c.material()=='F' ? (angle+3)&3 : angle;
            put(i,grade[best]+c.y(),c.material(),turn);
            taken[i]=true;
        }
    }

    private void fences() {
        // These bends follow the 121-cell plot in the kit. The open end is a
        // three-wide uphill gate, centred on the branch added by connect().
        int[][] bends={
            {-4,-7},{-6,-7},{-6,-5},{-7,-5},{-7,-3},{-8,-3},{-8,2},{-7,2},
            {-7,4},{-6,4},{-6,5},{-2,5},{-2,6},{5,6},{5,5},{6,5},
            {6,3},{7,3},{7,1},{8,1},{8,-2},{7,-2},{7,-3},{6,-3},
            {6,-4},{5,-4},{5,-5},{3,-5},{3,-6},{1,-6},{1,-7},{0,-7}
        };
        List<Integer> line=new ArrayList<>();
        int last=field+bends[0][0]+bends[0][1]*W;
        line.add(last);
        for (int n=1;n<bends.length;n++) {
            int next=field+bends[n][0]+bends[n][1]*W;
            int step=Integer.signum(next-last)*(Math.abs(next-last)>=W ? W : 1);
            while (last!=next) {
                last+=step;
                line.add(last);
            }
        }
        for (int n=0;n<line.size();n++) {
            int i=line.get(n);
            // A timber riser on the lower cell connects both fence heights.
            int height=grade[i];
            if (n>0) height=Math.max(height,grade[line.get(n-1)]);
            if (n+1<line.size()) height=Math.max(height,grade[line.get(n+1)]);
            boolean post=n==0 || n==line.size()-1 || n%7==0 || height>grade[i];
            put(i,grade[i],'h');
            for (int y=grade[i]+1;y<=height+1;y++) put(i,y,post ? 'o' : 'i');
            taken[i]=true;
        }
    }

    private void yards() {
        // Three sheltered wood stations for twelve homes. Keep the frontage,
        // road shoulders, field and neighbouring roofs clear of props.
        for (int slot:new int[] {1,4,7}) {
            Plot p=plots.get(slot);
            int side=slot==4 ? -1 : 1;
            int target=p.cell(side*(p.house().rx()+2),p.house().rz()-2);
            int best=-1,score=Integer.MAX_VALUE;
            for (int dz=-5;dz<=5;dz++) for (int dx=-5;dx<=5;dx++) {
                int i=target+dx+dz*W;
                if (!free(i) || !free(i+side) || !free(i+W) || nearDoor(i) || nearDoor(i+side)) continue;
                int d=dx*dx+dz*dz+4*Math.abs(grade[i]-grade[i+side]);
                if (d<score) { score=d; best=i; }
            }
            if (best<0) continue;
            dress(best,slot==4 ? 'V' : 'K',2);
            dress(best+side,'U',2);
        }
        // Rare tuft pairs on cracked soil, always on an unoccupied, non-road column.
        for (int n=0;n<plots.size();n++) {
            Plot p=plots.get(n);
            int side=(n&1)==0 ? 1 : -1;
            int i=p.cell(side*(p.house().rx()+2),jitter(n+2001));
            if (free(i) && !nearDoor(i)) dress(i,'A',0);
            if (n%3==1 && free(i+W) && !nearDoor(i+W)) dress(i+W,'A',0);
        }
    }
}
