package dev.joblessreincarnation.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

import javax.annotation.Nullable;

/**
 * A small, incremental overland route around water and cliffs. The two real navigators still
 * validate and walk every leg. No path search reads or requests an absent chunk.
 */
final class MeadowApproach {
    private static final int PER_TICK = 16;
    private static final int[][] DIRECTIONS = {
        {0, 1}, {1, 1}, {-1, 1}, {1, 0}, {-1, 0}, {1, -1}, {-1, -1}, {0, -1}
    };

    private record Node(BlockPos feet, Node previous, double cost, double estimate) {}
    private record Frontier(Node from, BlockPos missing) {}

    private final BlockPos start, target;
    private final Set<BlockPos> avoid;
    private int spacing=4, maxVisits=2600;
    @Nullable private MeadowVillageGround.Survey villageLane;
    private boolean chooseVillageLane;
    private final PriorityQueue<Node> pending =
            new PriorityQueue<>(Comparator.comparingDouble(Node::estimate));
    private final Map<Long, Double> costs = new HashMap<>();
    private final Map<Long, BlockPos> knownFloor = new HashMap<>();
    private final Set<Long> impassable = new HashSet<>();
    private final ArrayDeque<BlockPos> legs = new ArrayDeque<>();
    private int visits;
    private int nextPrefixVisit=96;
    @Nullable private Node advanced;
    private final Set<BlockPos> refusedPrefixes=new HashSet<>();
    private boolean finished, budgetLimited, triedBudgetPrefix;
    @Nullable private Frontier frontier;
    @Nullable private MeadowScoutRoute perimeter;

    MeadowApproach(BlockPos start, BlockPos target, Set<BlockPos> avoid) {
        this(start,target,avoid,null);
        chooseVillageLane=true;
    }

    MeadowApproach(BlockPos start, BlockPos target, Set<BlockPos> avoid,@Nullable MeadowVillageGround village) {
        this.start = start.immutable();
        this.target = target.immutable();
        this.avoid = Set.copyOf(avoid);
        // A three-block street can sit between two four-block coarse grid lines.
        // Only the confirmed village crossing uses a one-block local lattice.
        if(village!=null) useVillage(village);
        pending.add(new Node(start, null, 0, flat(start, target)));
    }

    MeadowApproach(BlockPos start, BlockPos target, Set<BlockPos> avoid, int visitLimit) {
        this(start, target, avoid, null);
        maxVisits = Math.clamp(visitLimit, 1, maxVisits);
    }

    private void useVillage(MeadowVillageGround village) {
        villageLane=village.new Survey();
        spacing=1;
        maxVisits=12000;
    }

    boolean failed() {
        return finished && legs.isEmpty();
    }

    /** The graph still had unexplored, reachable nodes when this planning budget ran out. */
    boolean budgetLimited() { return budgetLimited; }

    boolean needsExploration() {
        return explorationTarget() != null;
    }

    @Nullable BlockPos explorationTarget() {
        return frontier == null ? null : frontier.missing();
    }

    @Nullable
    BlockPos next() {
        return legs.pollFirst();
    }

    /** One usable prefix of a connected route. It is not a receipt for the missing or
     * unsearched remainder. Rate-limit native probes and never offer a one-node shuffle. */
    @Nullable BlockPos shortPrefix(Predicate<BlockPos> canWalk) {
        if (advanced==null || refusedPrefixes.size()>=12) return null;
        if (budgetLimited) {
            if (triedBudgetPrefix) return null;
            triedBudgetPrefix=true;
        } else {
            if (villageLane==null || visits<nextPrefixVisit) return null;
            nextPrefixVisit=visits+96;
        }
        if (flat(advanced.feet(),target)>flat(start,target)-5) return null;
        Node n=advanced;
        while(n.previous()!=null && n.cost()>14) n=n.previous();
        BlockPos probed=null;
        int attempts=0;
        for(;n.previous()!=null && attempts<3;n=n.previous()) {
            if (flat(start,n.feet())<3 || refusedPrefixes.contains(n.feet()) || probed!=null && flat(probed,n.feet())<2) continue;
            // Every accepted short prefix discards this plan. Its own endpoint must make progress
            // even after native arrival tolerance; a complete detour may initially walk away.
            if (flat(n.feet(),target)>flat(start,target)-3) continue;
            probed=n.feet(); attempts++;
            if (canWalk.test(probed)) return probed;
            refusedPrefixes.add(probed);
        }
        return null;
    }

    boolean lacksNativePrefix() { return visits>=512 && refusedPrefixes.size()>=6; }

    void survey(ServerLevel world) {
        if (finished) return;
        if (visits==0) {
            var plan=GraduationJourney.villagePlan(world);
            if (plan!=null) perimeter=new MeadowScoutRoute(new BlockPos(plan.originX+88,0,plan.originZ+175));
            if(chooseVillageLane) {
                var village=ExcursionTravel.villageWalk(world);
                if(village!=null && perimeter!=null && !perimeter.open(start,target)
                        && village.nearSideApproach(start,target)) useVillage(village);
                chooseVillageLane=false;
            }
            costs.put(nodeKey(start), 0.0);
        }
        for (int i = 0; i < PER_TICK; i++) {
            Node n = pending.poll();
            if (n == null) {
                if (frontier != null && frontier.from().previous() != null) assemble(frontier.from());
                finished = true;
                return;
            }
            if (n.cost() > costs.get(nodeKey(n.feet()))) continue;
            if (flat(n.feet(), target) <= 7 && Math.abs(n.feet().getY() - target.getY()) <= 4) {
                frontier = null;
                assemble(n);
                finished = true;
                return;
            }
            if (visits >= maxVisits) {
                // An incidental cold edge does not make exploration necessary while the known
                // graph still has an unexpanded node. The caller can verify one short prefix.
                frontier = null;
                budgetLimited = true;
                finished = true;
                return;
            }
            visits++;
            for (int[] dir : DIRECTIONS) {
                int x = n.feet().getX() + dir[0] * spacing, z = n.feet().getZ() + dir[1] * spacing;
                if (flat(x, z, start) + flat(x, z, target) > flat(start, target) + 130) continue;
                if (villageLane==null && perimeter!=null && !perimeter.scoutLeg(n.feet(),new BlockPos(x,0,z))) continue;
                double baseCost = n.cost() + Math.hypot(dir[0], dir[1]) * spacing;
                if (villageLane==null && baseCost >= costs.getOrDefault(BlockPos.asLong(x,0,z), Double.POSITIVE_INFINITY)) continue;
                BlockPos p = stepFloor(world, n, dir[0], dir[1]);
                if (p == null || avoid.stream().anyMatch(b -> flat(p, b) < (villageLane==null ? 5 : 2))) continue;
                double cost = baseCost + Math.abs(p.getY() - n.feet().getY());
                long key = nodeKey(p);
                if (cost >= costs.getOrDefault(key, Double.POSITIVE_INFINITY)) continue;
                if (villageLane!=null && !villageLane.passage(world,n.feet(),p)) continue;
                costs.put(key, cost);
                var next=new Node(p,n,cost,cost+flat(p,target));
                pending.add(next);
                if (advanced==null || GraduationField.horizontalDistanceSquared(p,target)<GraduationField.horizontalDistanceSquared(advanced.feet(),target)
                        || p.equals(advanced.feet()) && cost<advanced.cost()) advanced=next;
            }
        }
    }

    private @Nullable BlockPos stepFloor(ServerLevel world, Node from, int dx, int dz) {
        BlockPos previous = from.feet();
        BlockPos missing = null;
        for (int step = 1; step <= spacing; step++) {
            BlockPos column = from.feet().offset(step * dx, 0, step * dz);
            BlockPos cold = missingColumn(world, column);
            if (cold != null) {
                // The footprint can straddle a cold chunk while this very column is visibly water.
                var chunk = world.getChunkSource().getChunkNow(column.getX() >> 4, column.getZ() >> 4);
                if (villageLane == null && chunk != null) {
                    int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX() & 15, column.getZ() & 15);
                    if (!chunk.getBlockState(column.atY(y)).getFluidState().isEmpty()) return null;
                }
                if (missing == null) missing = cold;
                previous = null;
                continue;
            }
            BlockPos feet = villageLane == null ? floor(world, column.getX(), column.getZ())
                    : villageLane.floor(world, column.getX(), column.getZ(), previous == null ? from.feet().getY() : previous.getY());
            if (feet == null || previous != null && Math.abs(feet.getY() - previous.getY()) > 1) return null;
            previous = feet;
        }
        if (missing == null) return previous;
        // A known obstruction anywhere on the leg has already ruled it out. Any remaining cold
        // exit is evidence for exploration, including the only exit on the far side of a pond.
        if (frontier == null || flat(missing, target) < flat(frontier.missing(), target)
                || missing.equals(frontier.missing()) && from.cost() < frontier.from().cost()) {
            frontier = new Frontier(from, missing);
        }
        return null;
    }

    private @Nullable BlockPos missingColumn(ServerLevel world, BlockPos column) {
        int extra = villageLane == null ? 0 : 1;
        if (NpcLoadedChunks.ready(world, new AABB(column).inflate(extra, 0, extra)))
            return villageLane == null || world.isPositionEntityTicking(column) ? null : column;
        // NpcLoadedChunks includes the collision halo. Point into the absent chunk even when
        // the centre of the candidate column itself still belongs to the loaded side.
        int x = column.getX(), z = column.getZ(), margin = 2 + extra;
        for (int cx = (x - margin) >> 4; cx <= (x + margin) >> 4; cx++)
            for (int cz = (z - margin) >> 4; cz <= (z + margin) >> 4; cz++) {
                if (world.getChunkSource().getChunkNow(cx, cz) == null)
                    return new BlockPos(Math.clamp(x, cx << 4, (cx << 4) + 15), column.getY(),
                            Math.clamp(z, cz << 4, (cz << 4) + 15));
            }
        return column;
    }

    private void assemble(Node end) {
        ArrayDeque<BlockPos> steps = new ArrayDeque<>();
        for (Node n = end; n.previous() != null; n = n.previous()) steps.addFirst(n.feet());
        BlockPos previous = start;
        while (!steps.isEmpty()) {
            BlockPos p = steps.removeFirst();
            int dx = Integer.signum(p.getX() - previous.getX()),
                    dz = Integer.signum(p.getZ() - previous.getZ());
            // Keep straight stretches in normal short navigation legs; preserve corners.
            for (int k = 1; k < 12/spacing && !steps.isEmpty(); k++) {
                BlockPos next = steps.peekFirst();
                if (next.getX() - p.getX() != dx * spacing || next.getZ() - p.getZ() != dz * spacing)
                    break;
                p = steps.removeFirst();
            }
            legs.addLast(p);
            previous = p;
        }
    }

    private @Nullable BlockPos floor(ServerLevel w, int x, int z) {
        long k = BlockPos.asLong(x, 0, z);
        if (impassable.contains(k)) return null;
        BlockPos p = knownFloor.get(k);
        if (p == null) {
            p = GraduationField.surface(w, x, z);
            if (p == null) impassable.add(k);
            else knownFloor.put(k, p);
        }
        return p;
    }

    private static long column(BlockPos p) {
        return BlockPos.asLong(p.getX(), 0, p.getZ());
    }

    private long nodeKey(BlockPos p) {
        return villageLane == null ? column(p) : p.asLong();
    }

    private static double flat(BlockPos a, BlockPos b) {
        return flat(a.getX(), a.getZ(), b);
    }

    private static double flat(int x, int z, BlockPos p) {
        return Math.hypot(x - p.getX(), z - p.getZ());
    }
}
