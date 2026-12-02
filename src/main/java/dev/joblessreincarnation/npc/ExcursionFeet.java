package dev.joblessreincarnation.npc;

import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Every collision/fluid query is preceded by a non-loading FULL check for that actor's actual width. */
final class ExcursionFeet {
    static BlockPos feet(Mob mob) { return BlockPos.containing(mob.getX(), mob.getY() + 0.5, mob.getZ()); }
    static boolean ticking(Mob mob) {
        return mob.isAlive() && !mob.isRemoved() && !mob.isNoAi() && !mob.isPassenger() && mob.level() instanceof ServerLevel level
                && level.getEntity(mob.getUUID()) == mob && level.isPositionEntityTicking(mob.blockPosition());
    }
    static boolean safe(Mob mob, BlockPos pos) { return surface((ServerLevel)mob.level(), mob, pos) != null; }
    static @Nullable Vec3 surface(ServerLevel level, Mob mob, BlockPos pos) {
        return surface(level,mob,Vec3.atBottomCenterOf(pos));
    }
    static @Nullable Vec3 surface(ServerLevel level, Mob mob, Vec3 nominal) {
        BlockPos pos = BlockPos.containing(nominal);
        AABB box = mob.getDimensions(mob.getPose()).makeBoundingBox(nominal);
        if (!NpcLoadedChunks.ready(level, box) || !level.getWorldBorder().isWithinBounds(box)
                || level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())) return null;
        // A vanilla horse node is centred on an integer X/Z. Up to four ground columns
        // support its 1.396-wide body. The central column alone is not the standing surface.
        double top = Double.NEGATIVE_INFINITY;
        for (int x=(int)Math.floor(box.minX+1e-6);x<=(int)Math.floor(box.maxX-1e-6);x++) {
            for (int z=(int)Math.floor(box.minZ+1e-6);z<=(int)Math.floor(box.maxZ-1e-6);z++) {
                var ground = new BlockPos(x,pos.getY()-1,z);
                var floor = level.getBlockState(ground);
                if (!floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CACTUS)
                        || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE) || floor.is(Blocks.POWDER_SNOW)) return null;
                for (AABB shape : floor.getCollisionShape(level,ground).toAabbs()) {
                    if (x+shape.maxX > box.minX+1e-6 && x+shape.minX < box.maxX-1e-6
                            && z+shape.maxZ > box.minZ+1e-6 && z+shape.minZ < box.maxZ-1e-6)
                        top = Math.max(top,shape.maxY);
                }
            }
        }
        if (top < .5 || top > 1) return null;
        box = box.move(0, top - 1, 0);
        if (level.containsAnyLiquid(box) || level.getBlockCollisions(mob, box).iterator().hasNext()
                || !level.getBlockCollisions(mob,box.move(0,-0.04,0)).iterator().hasNext()) return null;
        return nominal.add(0, top-1, 0);
    }
    static boolean loadedPath(Mob mob, @Nullable Path path) {
        if (path == null) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            Vec3 point = path.getEntityPosAtNode(mob, i);
            if (!NpcLoadedChunks.ready(mob.level(), mob.getDimensions(mob.getPose()).makeBoundingBox(point).inflate(.1))) return false;
        }
        return true;
    }
    static boolean safePath(Mob mob, @Nullable Path path) {
        return safePath(mob, path, null);
    }
    static boolean safePath(Mob mob, @Nullable Path path, @Nullable BiConsumer<Vec3, Vec3> firstVillageRefusal) {
        if (path == null || !path.canReach() || !loadedPath(mob, path)) return false;
        var level=(ServerLevel)mob.level();
        boolean outbound=ExcursionTravel.protectsOutboundCrops(level,mob);
        Vec3 from=mob.position();
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            Vec3 node = path.getEntityPosAtNode(mob,i);
            boolean actualStart = i == 0 && mob.position().distanceToSqr(node) <= 2.25 && standing(mob);
            if (!actualStart && surface(level, mob, node) == null) return false;
            if (outbound && !(i==path.getNextNodeIndex() && i+1<path.getNodeCount() && reachedNativeNode(mob,node))) {
                if (!outboundStep(level,mob,from,node,firstVillageRefusal)) return false;
                from=node;
                firstVillageRefusal=null;
            }
            switch (path.getNode(i).type) {
                case WATER, LAVA, DANGER_FIRE, DAMAGE_FIRE, DAMAGE_OTHER, DANGER_OTHER, POWDER_SNOW -> { return false; }
                default -> { }
            }
        }
        return true;
    }
    static boolean cropFreeNext(Mob mob,Path path) {
        var level=(ServerLevel)mob.level();
        if (!ExcursionTravel.protectsOutboundCrops(level,mob) || path.isDone()) return true;
        int i=path.getNextNodeIndex();
        Vec3 next=path.getEntityPosAtNode(mob,i);
        if (i+1<path.getNodeCount() && reachedNativeNode(mob,next)) next=path.getEntityPosAtNode(mob,i+1);
        return outboundStep(level,mob,mob.position(),next);
    }
    // Ground navigation advances a reached node before it moves. Sweep the direct next leg
    // from the live hoofprint instead of inventing a turn into the rounded starting cell.
    private static boolean reachedNativeNode(Mob mob,Vec3 node) {
        float width=mob.getBbWidth();
        double reach=width>.75F ? width*.5F : .75F-width*.5F;
        return mob.onGround() && Math.abs(mob.getY()-node.y)<1
                && Math.abs(mob.getX()-node.x)<=reach && Math.abs(mob.getZ()-node.z)<=reach;
    }
    static void stop(Mob mob) {
        mob.getNavigation().stop();
        mob.getMoveControl().setWantedPosition(mob.getX(), mob.getY(), mob.getZ(), 0);
        mob.setZza(0);
        mob.setXxa(0);
    }
    static boolean near(Mob mob, BlockPos target) {
        return mob.onGround() && Math.abs(mob.getY()-target.getY()) < .72
                && Math.hypot(mob.getX()-target.getX()-.5, mob.getZ()-target.getZ()-.5) <= 1.18;
    }
    static boolean standing(Mob mob) {
        if (!mob.onGround() || mob.isPassenger()) return false;
        Vec3 actual = surface((ServerLevel)mob.level(),mob,new Vec3(mob.getX(),feet(mob).getY(),mob.getZ()));
        return actual != null && Math.abs(actual.y-mob.getY()) < .18;
    }
    /** Vanilla can finish a wide-node path on the diagonal edge of a required mark. For the
     * last short walk, check every swept body box, the whole hoofprint, and the support height. */
    static @Nullable Vec3 shortApproach(Mob mob, BlockPos mark) {
        return shortApproach(mob, Vec3.atBottomCenterOf(mark));
    }
    static @Nullable Vec3 shortApproach(Mob mob, Vec3 mark) {
        if (!(mob.level() instanceof ServerLevel level) || !standing(mob)) return null;
        Vec3 end=surface(level,mob,mark);
        if (end==null) return null;
        Vec3 start=mob.position(), delta=end.subtract(start);
        double horizontal=delta.horizontalDistance();
        if (horizontal>1.9 || horizontal<.01 || Math.abs(delta.y)>.6) return null;
        int samples=(int)Math.ceil(horizontal/.2);
        Vec3 previous=start;
        for (int i=1;i<=samples;i++) {
            Vec3 p=start.add(delta.scale((double)i/samples));
            Vec3 stand=surface(level,mob,new Vec3(p.x,Math.floor(p.y+.5),p.z));
            if (stand==null || Math.abs(stand.y-previous.y)>.6) return null;
            Vec3 corner=stand.y>previous.y ? new Vec3(previous.x,stand.y,previous.z) : new Vec3(stand.x,previous.y,stand.z);
            if (!clearSweep(level,mob,previous,corner) || !clearSweep(level,mob,corner,stand)) return null;
            previous=stand;
        }
        return end;
    }
    private static boolean clearSweep(ServerLevel level,Mob mob,Vec3 from,Vec3 to) {
        AABB swept=mob.getDimensions(mob.getPose()).makeBoundingBox(from).expandTowards(to.subtract(from));
        return NpcLoadedChunks.ready(level,swept) && level.getWorldBorder().isWithinBounds(swept)
                && !level.containsAnyLiquid(swept) && level.noCollision(mob,swept)
                && (from.equals(to) || !ExcursionTravel.protectsOutboundCrops(level,mob) || outboundStep(level,mob,from,to));
    }
    private static boolean outboundStep(ServerLevel level,Mob actor,Vec3 from,Vec3 to) {
        return outboundStep(level,actor,from,to,null);
    }
    private static boolean outboundStep(ServerLevel level,Mob actor,Vec3 from,Vec3 to,
            @Nullable BiConsumer<Vec3, Vec3> firstVillageRefusal) {
        var size=actor.getDimensions(actor.getPose());
        var village=ExcursionTravel.villageWalk(level);
        if (!cropFreeTravel(level,size.makeBoundingBox(from),to.subtract(from))) return false;
        if (village==null || village.physical(level,size,from,to)) return true;
        if (firstVillageRefusal!=null && !from.equals(to)) firstVillageRefusal.accept(from,to);
        return false;
    }
    /** Intersect the actual foot-centre segment with each cultivated column enlarged by the hoof width.
     * The bounding rectangle selects columns only. A clean diagonal on the other side of a crop stays usable. */
    static boolean cropFreeTravel(ServerLevel level,AABB body,Vec3 delta) {
        AABB swept=body.expandTowards(delta);
        if (delta.lengthSqr()>16*16 || !NpcLoadedChunks.ready(level,swept)) return false;
        Vec3 from=new Vec3((body.minX+body.maxX)*.5,body.minY,(body.minZ+body.maxZ)*.5), to=from.add(delta);
        double halfX=body.getXsize()*.5-1e-7, halfZ=body.getZsize()*.5-1e-7;
        int bottom=(int)Math.floor(Math.min(from.y,to.y)+.5), top=(int)Math.floor(Math.max(from.y,to.y)+.5);
        for (int x=(int)Math.floor(swept.minX); x<=(int)Math.floor(Math.nextDown(swept.maxX)); x++)
            for (int z=(int)Math.floor(swept.minZ); z<=(int)Math.floor(Math.nextDown(swept.maxZ)); z++)
                for(int y=bottom;y<=top;y++){
                    var feet=new BlockPos(x,y,z);
                    if (!level.getBlockState(feet.below()).is(Blocks.FARMLAND) && !level.getBlockState(feet).is(BlockTags.CROPS)) continue;
                    AABB column=new AABB(x-halfX,y-.5,z-halfZ,x+1+halfX,y+.5,z+1+halfZ);
                    if ((column.contains(from) || column.contains(to) || column.clip(from,to).isPresent())
                            && !retreatsFrom(column,from,to)) return false;
            }
        return true;
    }
    /** Only an existing contact can shrink. Neither axis may gain overlap on the way to the exit. */
    static boolean retreatsFrom(AABB column,Vec3 from,Vec3 to) {
        if (!column.contains(from)) return false;
        double x=from.x-(column.minX+column.maxX)*.5, z=from.z-(column.minZ+column.maxZ)*.5;
        double dx=to.x-from.x, dz=to.z-from.z;
        // Depth of the overlap between the unit block and the actor on each axis.
        double rx=column.getXsize()*.5, rz=column.getZsize()*.5;
        double widthX=Math.min(1,2*rx-1), widthZ=Math.min(1,2*rz-1);
        double overlapX=rx-Math.abs(x), overlapZ=rz-Math.abs(z);
        boolean inwardX=x*dx<0, inwardZ=z*dz<0;
        if (inwardX && overlapX<widthX || inwardZ && overlapZ<widthZ) return false;
        return !inwardX && rx-Math.abs(x+dx)<Math.min(widthX,overlapX)-1e-7
                || !inwardZ && rz-Math.abs(z+dz)<Math.min(widthZ,overlapZ)-1e-7;
    }
    private ExcursionFeet() {}
}
