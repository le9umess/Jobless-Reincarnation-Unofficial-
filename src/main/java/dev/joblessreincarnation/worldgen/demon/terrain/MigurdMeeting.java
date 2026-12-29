package dev.joblessreincarnation.worldgen.demon.terrain;

import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.fittoa.FittoaChunkGenerator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Read-only feet for the main island. A guide target is never permission to place an actor. */
public final class MigurdMeeting {
    private MigurdMeeting() {}

    public record Plan(BlockPos meeting, BlockPos gate, BlockPos door, BlockPos hearth) {
        public Plan {
            meeting = meeting.immutable();
            gate = gate.immutable();
            door = door.immutable();
            hearth = hearth.immutable();
        }

        public BlockPos farewell() { return gate; }

        /** Make room at the escort's arrival cell on the side facing the settlement. */
        public BlockPos gatekeeper() { return gateOffset(2, 0); }

        /** Near the entrance, on the door side of the circle, not in the centre aisle. */
        public BlockPos girl() { return hearth.west(2).south(2); }

        /** Resolve each participant's seat in the same entrance frame, including rotated villages. */
        public BlockPos gateOffset(int inward, int clockwise) {
            int dx = meeting.getX() - gate.getX(), dz = meeting.getZ() - gate.getZ();
            Direction toward;
            if (dx == 0 && dz == 0) toward = Direction.NORTH; // The cottages face south.
            else if (Math.abs(dx) >= Math.abs(dz)) toward = dx < 0 ? Direction.WEST : Direction.EAST;
            else toward = dz < 0 ? Direction.NORTH : Direction.SOUTH;
            return gate.relative(toward,inward).relative(toward.getClockWise(),clockwise);
        }

        private Plan square() { return new Plan(meeting,gate,meeting,meeting); }
    }

    // Immutable coordinates only. A finished value has no reference to the level, generator or atlas.
    private static final Map<IslandSurface,CompletableFuture<Plan>> PLANS = new WeakHashMap<>();

    /** Server thread. Cold saves return null while the same immutable layout as worldgen warms.
     * The gate is the existing escort milestone. Distant rooms stay nominal until locally loaded;
     * resolve again on approach and call safe/side immediately before using a standing cell. */
    public static @Nullable Plan resolve(ServerLevel level) {
        if (!level.getServer().isSameThread() || level.getServer().overworld()!=level
                || !(level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator fixed)) return null;
        var world = DemonWorlds.identity(level).orElse(null);
        var random = level.getChunkSource().randomState();
        var atlas = DemonWorlds.active(random);
        var surface = fixed.islands(random);
        if (atlas == null || atlas.seed()!=level.getSeed() || world == null || surface == null
                || !surface.treantWorld(atlas,world)) return null;
        var plan = prepared(surface);
        return plan == null ? null : inspect(plan, p -> block(level,p));
    }

    private static synchronized @Nullable Plan prepared(IslandSurface surface) {
        var task = PLANS.get(surface);
        if (task == null) {
            try {
                task = CompletableFuture.supplyAsync(() -> survey(surface), Util.backgroundExecutor());
                PLANS.put(surface,task);
            } catch (RejectedExecutionException stopped) {
                return null;
            }
        }
        return task.isDone() && !task.isCompletedExceptionally() ? task.getNow(null) : null;
    }

    /** Geometry only. No level, chunk access, structure stamp or second village builder. */
    static Plan survey(IslandSurface surface) {
        surface.prepareSettlement();
        var village = surface.preparedVillage();
        var atlas = surface.atlas();
        var road = FirstFireRoad.plan(atlas);
        var mark = atlas.marks().get(1);
        var meeting = village != null ? village.meeting() : road.path().isEmpty()
                ? new BlockPos(mark.x(),new IslandTerrain(atlas,atlas.main()).sample(mark.x(),mark.z()).ground()+1,mark.z())
                : road.path().getLast();
        return layout(road,meeting,village == null ? List.of() : village.doors(),
                village == null ? null : village.houseFire());
    }

    static Plan layout(FirstFireRoad.Plan road, BlockPos meeting, List<BlockPos> doors, @Nullable BlockPos fire) {
        var gate = road.path().isEmpty() ? meeting : road.path().get(road.villageIndex());
        if (doors.isEmpty() || fire == null) return new Plan(meeting,gate,meeting,meeting);
        // The first doorway always faces south, including a relocated plot or the single-house kit.
        // Aim beside the actual hearth, never at the block entity itself.
        return new Plan(meeting,gate,doors.getFirst(),fire.south(2));
    }

    /** Missing chunks are unknown. Only observed damage changes the story target; an occupant
     * cannot make the scene jump to the square by standing near the doorway. */
    static Plan inspect(Plan plan, Function<BlockPos,BlockState> read) {
        if (plan.door().equals(plan.meeting())) return plan;
        var fire = read.apply(plan.hearth().north(2));
        if (fire == null) return plan;
        if (!fire.is(DemonBlocks.get("camp_stone_hearth"))) return plan.square();
        // A hearth left standing on a stripped foundation is not an intact room.
        // Both first-house variants roof the centreline three cells inside the approach.
        var lintel = plan.door().north(3);
        var low = read.apply(lintel.above(2));
        var high = read.apply(lintel.above(3));
        if (low!=null && high!=null && low.isAir() && high.isAir()) return plan.square();
        for (var at : new BlockPos[]{plan.door(),plan.door().north(),plan.door().north(3),plan.hearth()}) {
            var floor = read.apply(at.below());
            var lower = read.apply(at);
            var upper = read.apply(at.above());
            if (floor == null || lower == null || upper == null) continue;
            if (!support(floor,at.below()) || !lower.isAir() || !upper.isAir()) return plan.square();
        }
        return plan;
    }

    /** Nearest dry feet for a standing actor. Null also covers unloaded or entirely blocked sites.
     * A null mover checks an unoccupied adult-sized space before a new actor exists. */
    public static @Nullable BlockPos safe(ServerLevel level, BlockPos feet, @Nullable Entity mover) {
        return find(level,feet,mover,0,at -> true);
    }

    /** Negative is west, positive is east. The two half-planes never share a candidate. */
    public static @Nullable BlockPos side(ServerLevel level, BlockPos at, @Nullable Entity mover, int sign) {
        if (sign != -1 && sign != 1) return null;
        return find(level,at,mover,sign,spot -> true);
    }

    /** A blocked sentry post can move along the village side of the opening, never into it. */
    public static @Nullable BlockPos safeGatekeeper(ServerLevel level, Plan plan, Entity mover) {
        var at = plan.gatekeeper();
        int x = at.getX() - plan.gate().getX(), z = at.getZ() - plan.gate().getZ();
        return find(level,at,mover,0,p -> (p.getX() - at.getX()) * x + (p.getZ() - at.getZ()) * z >= 0);
    }

    /** Never use the doorway, a traveller's seat or the other side of a wall as a fallback. */
    public static @Nullable BlockPos safeGirl(ServerLevel level, Plan plan, Entity mover,
                                              Predicate<BlockPos> available) {
        Function<BlockPos,BlockState> read = p -> block(level,p);
        Predicate<BlockPos> room = p -> available.test(p) && girlRoom(plan,p,read);
        var preferred = find(level,plan.girl(),mover,0,room);
        if (preferred != null) return preferred;
        // Try the old hearth-side neighbourhood only if the door-side seats are occupied.
        return find(level,plan.hearth().north(2).east(2),mover,0,room);
    }

    static boolean girlRoom(Plan plan, BlockPos feet, Function<BlockPos,BlockState> read) {
        var centre = plan.hearth();
        if (feet.getY() != centre.getY() || feet.distSqr(centre) > 20
                || feet.distSqr(centre) < 4 || feet.distSqr(centre.east(2)) < 4
                || feet.distSqr(centre.west(2).north()) < 4) return false;
        boolean square = centre.equals(plan.meeting());
        var door = plan.door();
        if (!square && Math.abs(feet.getX()-door.getX()) < 2) return false;
        var fire = square ? centre : centre.north(2);
        if (!sight(feet.above(),fire.above(),read)) return false;
        // The authored entrance opens south. Keep the chest- and eye-height rays
        // through the threshold open; in the square use the open side of the circle.
        var front = square ? centre.south(4) : door;
        if (!sight(feet.above(),front.above(),read)) return false;
        double dx = front.getX()-feet.getX(), dz = front.getZ()-feet.getZ();
        double distance = Math.hypot(dx,dz);
        if (distance < 2) return false;
        for (int i=1; i<=4; i++) {
            double t = i * .5 / distance;
            var at = BlockPos.containing(feet.getX()+.5+t*dx, feet.getY(), feet.getZ()+.5+t*dz);
            var low = read.apply(at);
            var high = read.apply(at.above());
            if (low==null || !low.isAir() || high==null || !high.isAir()) return false;
        }
        return true;
    }

    private static @Nullable BlockPos find(ServerLevel level,BlockPos feet,@Nullable Entity mover,int sign,
                                           Predicate<BlockPos> permitted) {
        if (!level.getServer().isSameThread() || !level.isInWorldBounds(feet)
                || (mover != null && (mover.level()!=level || mover.isRemoved()))) return null;
        double width = .84, height = 2.1;
        if (mover != null) {
            var size = mover.getDimensions(Pose.STANDING);
            width = Math.max(width,size.width());
            height = Math.max(height,size.height());
        }
        if (!(width<=1 && height<=3) || block(level,feet)==null) return null;
        final double half = width/2, high = height;
        return choose(feet,sign,p -> {
            if (!permitted.test(p)) return false;
            var centre = p.getBottomCenter();
            var box = new AABB(centre.x-half, centre.y, centre.z-half, centre.x+half, centre.y+high, centre.z+half);
            var border = level.getWorldBorder();
            if (box.minX<border.getMinX() || box.maxX>border.getMaxX() || box.minZ<border.getMinZ()
                    || box.maxZ>border.getMaxZ() || !level.isPositionEntityTicking(p)
                    || !NpcLoadedChunks.ready(level,box) || !clear(p,pos -> block(level,pos))) return false;
            if (sign!=0 && !sight(feet.above(),p.above(),pos -> block(level,pos))) return false;
            return level.noCollision(mover,box) && level.getEntities(mover,box,e -> e.isAlive()
                    && !e.isSpectator() && (e instanceof LivingEntity || e.blocksBuilding)).isEmpty();
        });
    }

    // A last-resort flank across an intervening wall is not a companion at the meeting.
    // Only the bounded side search calls here, never a level ray trace through unknown chunks.
    static boolean sight(BlockPos a, BlockPos b, Function<BlockPos,BlockState> read) {
        var delta = b.subtract(a);
        int steps = 2*Math.max(Math.abs(delta.getX()),Math.abs(delta.getZ()));
        for (int n=1;n<steps;n++) {
            double t=(double)n/steps;
            var p=BlockPos.containing(a.getX()+.5+delta.getX()*t,a.getY()+.5+delta.getY()*t,a.getZ()+.5+delta.getZ()*t);
            var state=read.apply(p);
            if (state==null || !state.isAir()) return false;
        }
        return true;
    }

    static @Nullable BlockPos choose(BlockPos at,int sign,Predicate<BlockPos> clear) {
        if (sign < -1 || sign > 1) return null;
        var centre = at.offset(2*sign,0,0);
        for (var p : BlockPos.withinManhattan(centre,sign==0 ? 3 : 1,1,3)) {
            if (clear.test(p)) return p.immutable();
        }
        return null;
    }

    private static @Nullable BlockState block(ServerLevel level,BlockPos pos) {
        if (!level.isInWorldBounds(pos)) return null;
        var chunk = level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    static boolean clear(BlockPos feet,Function<BlockPos,BlockState> read) {
        var under = feet.below();
        var floor = read.apply(under);
        if (floor == null || !support(floor,under)) return false;
        for (int y=0;y<3;y++) {
            var s=read.apply(feet.above(y));
            if (s == null || !s.isAir() || !s.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private static boolean support(BlockState floor,BlockPos pos) {
        return floor.getFluidState().isEmpty() && !floor.hasBlockEntity() && !floor.is(BlockTags.LEAVES)
                && !floor.is(Blocks.MAGMA_BLOCK) && !floor.is(Blocks.CACTUS) && !floor.is(Blocks.POWDER_SNOW)
                && !floor.is(Blocks.CAMPFIRE) && !floor.is(Blocks.SOUL_CAMPFIRE)
                && floor.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,pos);
    }
}
