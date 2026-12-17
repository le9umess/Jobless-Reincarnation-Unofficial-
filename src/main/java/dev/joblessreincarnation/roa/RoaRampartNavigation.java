package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.npc.TownsfolkEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The normal ground navigator, with one player-only walkway in an upgraded city. */
public final class RoaRampartNavigation extends GroundPathNavigation {
    private final RoaRampart wall;

    public static GroundPathNavigation create(Mob mob, Level level) {
        var wall = RoaRampart.active(level);
        return wall == null ? new GroundPathNavigation(mob, level) : new RoaRampartNavigation(mob, level, wall);
    }

    RoaRampartNavigation(Mob mob, Level level, RoaRampart wall) {
        super(mob, level);
        this.wall = wall;
    }

    // The placement/escort identity is assigned after the Mob constructor creates its navigation.
    private boolean restricted() {
        return mob instanceof RoaActor actor ? !actor.inCoach()
                : mob instanceof TownsfolkEntity resident && resident.roaResident();
    }

    public boolean blocks(AABB body) {
        return restricted() && wall.blocks(body);
    }

    @Override protected PathFinder createPathFinder(int limit) {
        nodeEvaluator = new WalkNodeEvaluator() {
            @Override public int getNeighbors(Node[] out, Node from) {
                int count = super.getNeighbors(out, from);
                if (!restricted()) return count;
                int kept = 0;
                var start = Vec3.atBottomCenterOf(from.asBlockPos());
                for (int i = 0; i < count; ++i) {
                    var end = Vec3.atBottomCenterOf(out[i].asBlockPos());
                    if (!wall.crosses(start, end, mob.getBbWidth())) out[kept++] = out[i];
                }
                return kept;
            }
        };
        nodeEvaluator.setCanPassDoors(true);
        return new PathFinder(nodeEvaluator, limit);
    }

    // Delayed recomputation uses createPath directly. Do not accept a partial route to a prohibited goal.
    @Override public @Nullable Path createPath(BlockPos pos, int accuracy) {
        if (restricted() && prohibited(pos)) return null;
        return super.createPath(pos, accuracy);
    }

    private boolean prohibited(BlockPos pos) {
        var centre = Vec3.atBottomCenterOf(pos);
        return wall.crosses(centre, centre, mob.getBbWidth());
    }

    @Override public boolean moveTo(@Nullable Path route, double speed) {
        if (restricted()) {
            if (route == null || prohibited(route.getTarget())) return reject();
            Vec3 last = mob.position();
            for (int i = route.getNextNodeIndex(); i < route.getNodeCount(); ++i) {
                Vec3 to = route.getEntityPosAtNode(mob, i);
                if (wall.crosses(last, to, mob.getBbWidth())) return reject();
                last = to;
            }
        }
        return super.moveTo(route, speed);
    }

    @Override public void tick() {
        super.tick();
        // Vanilla can skip a node on a turn. Check the actual leg before MoveControl consumes it.
        var control = mob.getMoveControl();
        if (restricted() && control.hasWanted() && wall.crosses(mob.position(),
                new Vec3(control.getWantedX(), control.getWantedY(), control.getWantedZ()), mob.getBbWidth())) {
            reject();
        }
    }

    private boolean reject() {
        stop();
        if (mob.getMoveControl().hasWanted()) mob.getMoveControl().setWantedPosition(mob.getX(), mob.getY(), mob.getZ(), 0);
        mob.setSpeed(0);
        mob.setXxa(0);
        return false;
    }

    @Override public void stop() {
        super.stop();
        if (restricted()) hasDelayedRecomputation = false;
    }
}
