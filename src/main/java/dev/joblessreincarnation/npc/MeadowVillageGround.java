package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A bounded local walking check on a saved village. It grants no permission to establish a field. */
final class MeadowVillageGround {
    private record Column(double floor, double ceiling, boolean protectedGround) {}
    private static final double EPSILON=1e-6;
    private static final Column BLOCKED=new Column(Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,false);
    private final BuenaVillagePlan plan;
    private final BuenaVillageLayout layout;
    @Nullable private final BuenaVillageLayout.Rect square;
    private record Paving(BitSet floor,Map<Integer,Block> fixtures) {}
    @Nullable private Paving paving;
    private final boolean[] plot=new boolean[BuenaVillageLayout.WIDTH*BuenaVillageLayout.WIDTH];

    MeadowVillageGround(BuenaVillagePlan plan,BuenaVillageLayout layout) {
        this.plan=plan;
        this.layout=layout;
        var plaza=layout.byKey.get("village_square");
        square=plaza!=null && plan.hasPart(plaza.key()) ? plaza.rect() : null;
        for (var part:layout.parts)
            if (part!=plaza && part.kind()!=BuenaVillageLayout.Kind.TREE && plan.hasPart(part.key())) exclude(part.rect());
        exclude(layout.mud);
    }

    BuenaVillageLayout layout() { return layout; }

    private void exclude(BuenaVillageLayout.Rect rect) {
        for(int x=rect.x0();x<=rect.x1();x++) for(int z=rect.z0();z<=rect.z1();z++)
            if (BuenaVillageLayout.inside(x,z)) plot[BuenaVillageLayout.index(x,z)]=true;
    }

    /** Read the public paving and furniture once from the same small template used to build this
     * square. Its omitted corners and planted beds are distinct from the public stone/path surface. */
    private Paving squarePaving(ServerLevel w) {
        if (paving!=null) return paving;
        var result=new Paving(new BitSet(),new HashMap<>());
        var plaza=layout.byKey.get("village_square");
        w.getStructureManager().get(plaza.template()).ifPresent(template->{
            var tag=template.save(new CompoundTag());
            var palette=tag.getList("palette",Tag.TAG_COMPOUND);
            if (palette.isEmpty()) palette=tag.getList("palettes",Tag.TAG_LIST).getList(0);
            var registry=w.registryAccess().lookupOrThrow(Registries.BLOCK);
            BlockState[] states=new BlockState[palette.size()];
            for(int i=0;i<states.length;i++) states[i]=NbtUtils.readBlockState(registry,palette.getCompound(i));
            var rotation=new StructurePlaceSettings().setRotation(plaza.rotation());
            var blocks=tag.getList("blocks",Tag.TAG_COMPOUND);
            for(int i=0;i<blocks.size();i++) {
                var entry=blocks.getCompound(i);
                var pos=entry.getList("pos",Tag.TAG_INT);
                int y=pos.getInt(1);
                if(y>1) continue;
                var state=states[entry.getInt("state")];
                if(state.isAir() || state.is(Blocks.STRUCTURE_VOID)) continue;
                var local=StructureTemplate.calculateRelativePosition(rotation,new BlockPos(pos.getInt(0),y,pos.getInt(2))).offset(plaza.offset());
                int index=BuenaVillageLayout.index(plaza.x()+local.getX(),plaza.z()+local.getZ());
                if(y==1) result.fixtures().put(index,state.getBlock());
                if(y==0 && state.getFluidState().isEmpty() && !state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.FARMLAND)) result.floor().set(index);
            }
        });
        return paving=result;
    }

    private boolean intersects(AABB box) {
        return box.maxX>plan.originX+BuenaVillageLayout.MIN && box.minX<plan.originX+BuenaVillageLayout.MAX+1
                && box.maxZ>plan.originZ+BuenaVillageLayout.MIN && box.minZ<plan.originZ+BuenaVillageLayout.MAX+1;
    }
    enum PlotContact { CLEAR, EDGE, INSIDE }

    /** Only the registered village plots. Physical ground, crops and the whole sweep are checked separately. */
    PlotContact plotContact(AABB box) {
        if (!intersects(box)) return PlotContact.CLEAR;
        boolean saved = false, other = false;
        for (int x=(int)Math.floor(box.minX);x<=(int)Math.floor(Math.nextDown(box.maxX));x++)
            for (int z=(int)Math.floor(box.minZ);z<=(int)Math.floor(Math.nextDown(box.maxZ));z++) {
                int lx=x-plan.originX, lz=z-plan.originZ;
                if (BuenaVillageLayout.inside(lx,lz) && plot[BuenaVillageLayout.index(lx,lz)]) saved = true;
                else other = true;
            }
        return !saved ? PlotContact.CLEAR : other ? PlotContact.EDGE : PlotContact.INSIDE;
    }
    boolean nearSideApproach(BlockPos from,BlockPos to) {
        int dx=to.getX()-(plan.originX+88), dz=to.getZ()-(plan.originZ+175);
        if(dz>=Math.abs(dx) && from.getZ()>=plan.originZ+169) return false;
        AABB neighbourhood=new AABB(plan.originX+BuenaVillageLayout.MIN-20,-1,plan.originZ+BuenaVillageLayout.MIN-20,
                plan.originX+BuenaVillageLayout.MAX+21,1,plan.originZ+BuenaVillageLayout.MAX+21);
        Vec3 a=new Vec3(from.getX()+.5,0,from.getZ()+.5), b=new Vec3(to.getX()+.5,0,to.getZ()+.5);
        return neighbourhood.contains(a) || neighbourhood.contains(b) || neighbourhood.clip(a,b).isPresent();
    }

    /** One planner may remember height columns while finding its short legs. The actual native
     * walkers always recheck their own next node against today's blocks without this cache. */
    final class Survey {
        private final Map<Long,Column> columns=new HashMap<>();
        @Nullable BlockPos floor(ServerLevel w,int x,int z,int fromFeetY) {
            if (!BuenaVillageLayout.inside(x-plan.originX,z-plan.originZ)) return GraduationField.surface(w,x,z);
            BlockPos near=new BlockPos(x,fromFeetY,z);
            if (!NpcLoadedChunks.ready(w,new AABB(near)) || !w.getWorldBorder().isWithinBounds(near)) return null;
            Column c=column(w,x,z,fromFeetY,columns);
            if (!Double.isFinite(c.floor()) || c.ceiling()<c.floor()+ModContent.ROXY_TUTOR.get().getDimensions().height()-EPSILON) return null;
            return near.atY((int)Math.ceil(c.floor()));
        }
        boolean passage(ServerLevel w,BlockPos from,BlockPos to) {
            var horse=ModContent.CARAVAGGIO.get().getDimensions();
            var tutor=ModContent.ROXY_TUTOR.get().getDimensions();
            Vec3 a=Vec3.atBottomCenterOf(from), b=Vec3.atBottomCenterOf(to);
            // Use a single native wide-node alignment across all legs. A horse is centred on
            // integer X/Z, while the tutor follows the middle of her block, including at a turn.
            double offset=((int)(horse.width()+1))*.5-.5;
            return clear(w,horse,a.add(offset,0,offset),b.add(offset,0,offset),columns) && clear(w,tutor,a,b,columns);
        }
    }

    boolean physical(ServerLevel w,EntityDimensions size,Vec3 from,Vec3 to) { return clear(w,size,from,to,null); }

    private boolean clear(ServerLevel w,EntityDimensions size,Vec3 from,Vec3 to,@Nullable Map<Long,Column> cache) {
        Vec3 delta=to.subtract(from);
        AABB swept=size.makeBoundingBox(from).expandTowards(delta);
        if(!intersects(swept)) return true;
        if(!NpcLoadedChunks.ready(w,swept) || !w.getWorldBorder().isWithinBounds(swept)) return false;
        if (cache==null) cache=new HashMap<>();
        // The central half-width of the two footprints overlaps for the whole substep.
        double coreRadius=size.width()*.25, radius=size.width()*.5-1e-7;
        int samples=Math.max(1,(int)Math.ceil(delta.horizontalDistance()/Math.min(.5,coreRadius)));
        double previousFloor=Double.NaN;
        Vec3 a=from;
        for(int i=1;i<=samples;i++) {
            Vec3 b=from.lerp(to,(double)i/samples);
            AABB bounds=size.makeBoundingBox(a).minmax(size.makeBoundingBox(b));
            double high=Double.NEGATIVE_INFINITY, roof=Double.POSITIVE_INFINITY;
            int feetY=(int)Math.floor((a.y+b.y)*.5+.5);
            for(int x=(int)Math.floor(bounds.minX);x<=(int)Math.floor(Math.nextDown(bounds.maxX));x++) {
                for(int z=(int)Math.floor(bounds.minZ);z<=(int)Math.floor(Math.nextDown(bounds.maxZ));z++) {
                    AABB contact=new AABB(x-radius,swept.minY-1,z-radius,x+1+radius,swept.maxY+1,z+1+radius);
                    if(!contact.contains(a) && !contact.contains(b) && contact.clip(a,b).isEmpty()) continue;
                    Column c=column(w,x,z,feetY,cache);
                    if (c==BLOCKED || c.protectedGround() && !ExcursionFeet.retreatsFrom(contact,from,to)) return false;
                    high=Math.max(high,c.floor());
                    roof=Math.min(roof,c.ceiling());
                }
            }
            if(!Double.isFinite(high) || roof<high+size.height()-EPSILON || Math.abs(high-previousFloor)>1+EPSILON
                    || Math.min(a.y,b.y)<high-1.01 || Math.max(a.y,b.y)>high+1.01
                    || !supportedCore(w,a,b,coreRadius,feetY,high,cache)) return false;
            previousFloor=high;
            a=b;
        }
        return true;
    }

    /** At least half the common central footprint must have ground within one step of the standing
     * surface. This area stays under the body throughout the substep, even on diagonal terrain. */
    private boolean supportedCore(ServerLevel w,Vec3 a,Vec3 b,double radius,int feetY,double high,Map<Long,Column> cache) {
        double left=Math.max(a.x,b.x)-radius, right=Math.min(a.x,b.x)+radius;
        double front=Math.max(a.z,b.z)-radius, back=Math.min(a.z,b.z)+radius;
        double area=0;
        for (int x=(int)Math.floor(left);x<right;x++) for (int z=(int)Math.floor(front);z<back;z++) {
            if (column(w,x,z,feetY,cache).floor()>=high-1-EPSILON)
                area+=(Math.min(right,x+1)-Math.max(left,x))*(Math.min(back,z+1)-Math.max(front,z));
        }
        return area+EPSILON>=(right-left)*(back-front)*.5;
    }

    private Column column(ServerLevel w,int x,int z,int feetY,Map<Long,Column> cache) {
        long key=BlockPos.asLong(x,feetY,z);
        Column c=cache.get(key);
        if (c==null) {
            LevelChunk chunk=w.getChunkSource().getChunkNow(x>>4,z>>4);
            c=chunk==null ? BLOCKED : measure(w,chunk,x,z,feetY);
            cache.put(key,c);
        }
        return c;
    }

    private Column measure(ServerLevel w,LevelChunk chunk,int x,int z,int feetY) {
        int lx=x-plan.originX,lz=z-plan.originZ;
        boolean inside=BuenaVillageLayout.inside(lx,lz);
        boolean protectedGround=inside && plot[BuenaVillageLayout.index(lx,lz)];
        boolean plaza=square!=null && square.contains(lx,lz);
        int squareCell=plaza ? BuenaVillageLayout.index(lx,lz) : -1;
        if (plaza && !layout.road(lx,lz) && !squarePaving(w).floor().get(squareCell)) protectedGround=true;
        double floor=Double.NEGATIVE_INFINITY, ceiling=Double.POSITIVE_INFINITY;
        int y=feetY;
        for (;y>=feetY-2;y--) {
            BlockPos at=new BlockPos(x,y,z);
            if (w.isOutsideBuildHeight(at)) return BLOCKED;
            var state=chunk.getBlockState(at);
            if (hazardous(state)) return BLOCKED;
            var shape=state.getCollisionShape(w,at);
            if (shape.isEmpty()) continue;
            double support=shape.max(Direction.Axis.Y,.5,.5);
            if (support<.5 || support>1 || state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) return BLOCKED;
            if (plaza) {
                int grade=plan.partHeight("village_square");
                if (Math.abs(y-grade)>1 || y==grade+1 && squarePaving(w).fixtures().get(squareCell)==state.getBlock()) return BLOCKED;
            }
            // A raised road can be paved over the saved grade. An elevated roof with an open
            // space underneath is not the terrain, even if a native node points at its top.
            if (inside) for (int below=y-1;below>plan.height(lx,lz);below--) {
                BlockPos under=at.atY(below);
                var base=chunk.getBlockState(under);
                if (base.is(BlockTags.LEAVES) || base.is(BlockTags.LOGS) || base.getCollisionShape(w,under).isEmpty()) return BLOCKED;
            }
            floor=y+support;
            protectedGround|=state.is(Blocks.FARMLAND);
            break;
        }
        for (int head=y+1;head<=feetY+2;head++) {
            BlockPos at=new BlockPos(x,head,z);
            if (w.isOutsideBuildHeight(at)) return BLOCKED;
            var state=chunk.getBlockState(at);
            protectedGround|=state.is(BlockTags.CROPS);
            if (hazardous(state)) { ceiling=head; break; }
            var shape=state.getCollisionShape(w,at);
            if (!shape.isEmpty()) { ceiling=head+shape.min(Direction.Axis.Y); break; }
        }
        return new Column(floor,ceiling,protectedGround);
    }

    private static boolean hazardous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.POWDER_SNOW);
    }
}
