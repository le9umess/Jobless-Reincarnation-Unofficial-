package dev.joblessreincarnation.encounter.coyote;

import dev.joblessreincarnation.encounter.StoneTreantSpawns;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;

/** Read-only, server-thread sample. The caller owns the den identity, live roster and grace clocks. */
public final class DenReach {
    private static final int R = 18, H = 7, SIDE = 2 * R + 1;
    private static final double EPS = 1e-6;

    private DenReach() {}

    public static Set<UUID> reachable(ServerLevel level, BlockPos centre, List<PaxCoyoteEntity> wolves,
                                      List<ServerPlayer> fighters) {
        if (!level.getServer().isSameThread() || !level.isInWorldBounds(centre)
                || wolves.isEmpty() || fighters.isEmpty()) return Set.of();
        var fightersHere = new ArrayList<ServerPlayer>();
        for (var p : fighters) {
            if (p != null && p.level() == level && inside(centre, p.position())
                    && level.getEntity(p.getUUID()) == p && StoneTreantSpawns.traveler(p)
                    && level.isPositionEntityTicking(p.blockPosition())) fightersHere.add(p);
        }
        if (fightersHere.isEmpty()) return Set.of();
        var groups = new HashMap<Body, List<Start>>();
        for (var wolf : wolves) {
            if (wolf == null || wolf.level() != level || !wolf.isAlive() || wolf.isRemoved()
                    || wolf.isPassenger() || wolf.isVehicle() || !inside(centre, wolf.position())
                    || level.getEntity(wolf.getUUID()) != wolf || !level.isPositionEntityTicking(wolf.blockPosition()))
                continue;
            var goals = new ArrayList<Goal>();
            for (var p : fightersHere) {
                if (!wolf.isAlliedTo(p) && wolf.canAttack(p)) goals.add(new Goal(p.getBoundingBox(), p.getEyePosition()));
            }
            if (goals.isEmpty()) continue;
            var body = new Body(wolf.getBbWidth() / 2, wolf.getBbHeight(), wolf.getEyeHeight(),
                    Math.clamp(wolf.maxUpStep(), 0, 1), List.copyOf(goals));
            groups.computeIfAbsent(body, b -> new ArrayList<>()).add(new Start(wolf.getUUID(), wolf.position()));
        }
        if (groups.isEmpty()) return Set.of();
        var world = new HotBlocks(level, centre);
        var result = new HashSet<UUID>();
        groups.forEach((body, starts) -> new Search(centre, world, body).solve(starts, result));
        return Set.copyOf(result);
    }

    static boolean inside(BlockPos c, Vec3 pos) {
        double x = pos.x - c.getX() - .5, z = pos.z - c.getZ() - .5;
        return x*x + z*z <= R*R && Math.abs(pos.y - c.getY()) <= H;
    }

    // Use the loaded chunk's state directly. Neither shape queries nor rays get a Level to load through.
    // A missing chunk is a closed boundary for this sample only, not a veto on the whole den.
    private static final class HotBlocks implements BlockGetter, Terrain {
        private final ServerLevel level;
        private final BlockPos centre;
        private static final AABB[][] COLD = {};
        private final Map<Long, LevelChunk> chunks = new HashMap<>();
        private final AABB[][][] cells = new AABB[SIDE * SIDE][][];

        HotBlocks(ServerLevel level, BlockPos centre) {
            this.level = level;
            this.centre = centre;
        }

        private @Nullable LevelChunk hot(BlockPos p) {
            if (!level.isInWorldBounds(p) || !level.getWorldBorder().isWithinBounds(p)) return null;
            long key = ChunkPos.asLong(p);
            if (!chunks.containsKey(key)) {
                var owner = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(key);
                chunks.put(key, owner != null && owner.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk part
                        && level.areEntitiesLoaded(key) && level.isPositionEntityTicking(p) ? part : null);
            }
            return chunks.get(key);
        }

        @Override public int getHeight() { return level.getHeight(); }
        @Override public int getMinBuildHeight() { return level.getMinBuildHeight(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos p) {
            var chunk = hot(p);
            return chunk == null ? null : chunk.getBlockEntities().get(p);
        }
        @Override public BlockState getBlockState(BlockPos p) {
            var chunk = hot(p);
            return chunk == null ? Blocks.BARRIER.defaultBlockState() : chunk.getBlockState(p);
        }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }

        @Override public AABB[] cell(int x, int y, int z) {
            int dx = x - centre.getX(), dz = z - centre.getZ(), dy = y - centre.getY();
            if (dx*dx + dz*dz > R*R || dy < -H-1 || dy > H+3) return CLOSED;
            int column = (dz + R) * SIDE + dx + R;
            var cache = cells[column];
            int i = dy + H + 1;
            if (cache == COLD) return CLOSED;
            if (cache != null && cache[i] != null) return cache[i];
            var pos = new BlockPos(x, y, z);
            var chunk = hot(pos);
            if (chunk == null || cache == null && !NpcLoadedChunks.ready(level, new AABB(pos))) {
                cells[column] = COLD;
                return CLOSED;
            }
            if (cache == null) cells[column] = cache = new AABB[2 * H + 5][];
            var state = chunk.getBlockState(pos);
            if (state.isAir()) return cache[i] = EMPTY;
            if (!state.getFluidState().isEmpty() || ModContent.PAX_COYOTE.get().isBlockDangerous(state))
                return cache[i] = CLOSED;
            var shape = state.getCollisionShape(this, pos);
            return cache[i] = shape.isEmpty() ? EMPTY : shape == Shapes.block() ? FULL : shape.toAabbs().toArray(AABB[]::new);
        }

        @Override public boolean clear(Vec3 from, Vec3 to) {
            return clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                    CollisionContext.empty())).getType() == HitResult.Type.MISS;
        }
    }

    // A Terrain is a single invocation's immutable geometric view. Boxes are block-local.
    interface Terrain {
        AABB[] cell(int x, int y, int z);
        boolean clear(Vec3 from, Vec3 to);
    }
    static final AABB[] EMPTY = {}, FULL = {new AABB(0, 0, 0, 1, 1, 1)}, CLOSED = {};
    record Goal(AABB box, Vec3 eyes) {}
    record Body(double half, double height, double eye, double step, List<Goal> goals) {}
    record Start(UUID id, Vec3 feet) {}

    /** One reverse search per distinct body and target set. No path or entity survives this sample. */
    static final class Search {
        private static final Vec3 BAD = new Vec3(0, Double.NaN, 0);
        private final BlockPos c;
        private final Terrain terrain;
        private final Body body;
        private final ArrayDeque<Vec3> queue = new ArrayDeque<>();
        private final BitSet seen = new BitSet();
        private final double offset;
        private Vec3[] nodes;

        Search(BlockPos centre, Terrain terrain, Body body) {
            this.c = centre;
            this.terrain = terrain;
            this.body = body;
            // A 1.078-wide founder fits a two-cell aisle only when centred between its columns.
            this.offset = body.half > .5 ? 0 : .5;
        }

        void solve(List<Start> starts, Set<UUID> result) {
            var left = new ArrayList<Start>();
            for (var start : starts) {
                var feet = anchor(start.feet);
                if (feet == null) continue;
                if (quick(feet)) result.add(start.id);
                else left.add(new Start(start.id, feet));
            }
            if (left.isEmpty()) return;
            nodes = new Vec3[SIDE * SIDE * (2 * H + 1)];
            for (var g : body.goals) {
                int x = Mth.floor(g.eyes.x), y = Mth.floor(g.box.minY), z = Mth.floor(g.eyes.z);
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                    for (int dy = -1; dy <= 2; dy++) visit(x+dx, y+dy, z+dz, null, g);
            }
            while (!left.isEmpty() && !queue.isEmpty()) {
                var to = queue.removeFirst();
                for (int i = left.size() - 1; i >= 0; --i) {
                    var start = left.get(i);
                    double dx = start.feet.x-to.x, dz = start.feet.z-to.z;
                    if (dx*dx + dz*dz <= 1 + EPS && edge(start.feet, to)) {
                        result.add(start.id);
                        left.remove(i);
                    }
                }
                if (left.isEmpty()) break;
                int x = Mth.floor(to.x), y = Mth.floor(to.y), z = Mth.floor(to.z);
                for (int k = 0; k < 4; k++) {
                    int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0), nz = z + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    visit(nx, y, nz, to, null);
                    visit(nx, y - 1, nz, to, null);
                    visit(nx, y + 1, nz, to, null);
                }
            }
        }

        // A short level approach can prove contact without expanding a disc. Each individual step
        // is checked, so visibility alone cannot bridge a trench. Failure falls back to the flood.
        private boolean quick(Vec3 at) {
            Goal nearest = null;
            double best = Double.POSITIVE_INFINITY;
            for (var g : body.goals) {
                if (contact(at, g)) return true;
                double d = at.distanceToSqr(g.eyes);
                if (d < best) { best = d; nearest = g; }
            }
            if (nearest == null || Math.abs(nearest.box.minY - at.y) > 1.15) return false;
            for (int i = 0; i < 2 * R; i++) {
                double x = nearest.eyes.x-at.x, z = nearest.eyes.z-at.z;
                if (Math.max(Math.abs(x),Math.abs(z)) < .51) return false;
                boolean eastWest = Math.abs(x) > Math.abs(z);
                var next = floor(at.x + (eastWest ? Math.signum(x) : 0), Mth.floor(at.y),
                        at.z + (eastWest ? 0 : Math.signum(z)));
                if (next == BAD || Math.abs(next.y-at.y) > EPS || !edge(at,next)
                        || body.half <= .5 && !supportedBetween(at,next)) return false;
                if (contact(next, nearest)) return true;
                at = next;
            }
            return false;
        }

        private void visit(int x, int y, int z, Vec3 to, Goal goal) {
            int dx = x-c.getX(), dz = z-c.getZ(), dy = y-c.getY();
            if (dx*dx + dz*dz > R*R || Math.abs(dy) > H) return;
            int i = ((dy+H)*SIDE + dz+R)*SIDE + dx+R;
            if (seen.get(i)) return;
            Vec3 feet = nodes[i];
            if (feet == null) feet = nodes[i] = floor(x+offset, y, z+offset);
            if (feet == BAD || !(to == null ? contact(feet, goal) : edge(feet, to))) return;
            seen.set(i);
            queue.addLast(feet);
        }

        /** Vertical short-lived leap poses are projected only onto a real floor just below them. */
        private @Nullable Vec3 anchor(Vec3 from) {
            int y = Mth.floor(from.y);
            for (int i = 0; i <= 1; i++) {
                var feet = floor(from.x, y-i, from.z);
                if (feet != BAD && from.y + EPS >= feet.y && from.y - feet.y <= 1 + EPS
                        && free(from.x, from.z, from.x, from.z, feet.y, from.y + body.height)) return feet;
            }
            return null;
        }

        private boolean contact(Vec3 feet, Goal goal) {
            var box = goal.box;
            double dx = goal.eyes.x - feet.x, dz = goal.eyes.z - feet.z;
            if (dx*dx + dz*dz > 4 || Math.abs(box.minY - feet.y) > 1.15
                    || !terrain.clear(feet.add(0, body.eye, 0), goal.eyes)) return false;
            float yaw = CoyoteHunt.bearing(feet, goal.eyes);
            for (int i = 0; i < 2; i++) {
                boolean high = i == 0;
                var jaw = feet.add(0, high ? .82 : .29, 0);
                if ((CoyoteHunt.contact(feet, yaw, high, box) || box.contains(jaw))
                        && terrain.clear(jaw, new Vec3(goal.eyes.x, Math.clamp(jaw.y, box.minY+.01, box.maxY-.01), goal.eyes.z)))
                    return true;
            }
            return false;
        }

        /** Lift in the lower column, then sweep at the higher surface. A stair needs real headroom. */
        private boolean edge(Vec3 from, Vec3 to) {
            if (to.y - from.y > body.step + EPS || from.y - to.y > 1 + EPS) return false;
            double high = Math.max(from.y, to.y);
            if (body.half > .5 && !supportedBetween(from, to)) return false;
            return free(from.x, from.z, to.x, to.z, high, high + body.height);
        }

        // A wide founder straddles both lips of a one-block pit. Its next stride still needs
        // ground under the centre line, as in CoyoteHunt.safeStep, not just on the far lip.
        private boolean supportedBetween(Vec3 a, Vec3 b) {
            double x = (a.x+b.x)/2, z = (a.z+b.z)/2;
            double low = Math.min(a.y,b.y)-EPS, high = Math.max(a.y,b.y)+EPS;
            for (int u = Mth.floor(x-EPS); u <= Mth.floor(x+EPS); u++)
                for (int v = Mth.floor(z-EPS); v <= Mth.floor(z+EPS); v++)
                    for (int j = Mth.floor(low); j <= Mth.floor(high); j++)
                        for (var shape : terrain.cell(u,j,v))
                            if (shape.maxY+j >= low && shape.maxY+j <= high
                                    && shape.minX+u <= x+EPS && shape.maxX+u >= x-EPS
                                    && shape.minZ+v <= z+EPS && shape.maxZ+v >= z-EPS) return true;
            return false;
        }

        private Vec3 floor(double x, int y, double z) {
            double r = body.half - EPS;
            double top = Double.NEGATIVE_INFINITY, centre = Double.NEGATIVE_INFINITY;
            for (int a = Mth.floor(x-r); a <= Mth.floor(x+r); a++) {
                for (int b = Mth.floor(z-r); b <= Mth.floor(z+r); b++) {
                    for (int j = y-1; j <= y; j++) {
                        var boxes = terrain.cell(a, j, b);
                        if (boxes == CLOSED) return BAD;
                        for (var box : boxes) {
                            if (box.maxX + a <= x-r || box.minX + a >= x+r
                                    || box.maxZ + b <= z-r || box.minZ + b >= z+r) continue;
                            double surface = j + box.maxY;
                            top = Math.max(top, surface);
                            if (Math.abs(a+.5-x) <= .5 + EPS && Math.abs(b+.5-z) <= .5 + EPS)
                                centre = Math.max(centre, surface);
                        }
                    }
                }
            }
            if (top < y || top >= y+1 || centre < top-1 || Math.abs(top-c.getY()) > H) return BAD;
            return free(x, z, x, z, top, top + body.height) ? new Vec3(x, top, z) : BAD;
        }

        private boolean free(double x, double z, double u, double v, double low, double high) {
            double x1 = Math.min(x,u)-body.half+EPS, x2 = Math.max(x,u)+body.half-EPS;
            double z1 = Math.min(z,v)-body.half+EPS, z2 = Math.max(z,v)+body.half-EPS;
            for (int a = Mth.floor(x1); a <= Mth.floor(x2); a++) {
                for (int b = Mth.floor(z1); b <= Mth.floor(z2); b++) {
                    for (int j = Mth.floor(low)-1; j <= Mth.floor(high-EPS); j++) {
                        var boxes = terrain.cell(a, j, b);
                        if (boxes == CLOSED) return false;
                        for (var box : boxes) {
                            if (box.maxY+j > low+EPS && box.minY+j < high-EPS && box.maxX+a > x1
                                    && box.minX+a < x2 && box.maxZ+b > z1 && box.minZ+b < z2) return false;
                        }
                    }
                }
            }
            return true;
        }
    }
}
