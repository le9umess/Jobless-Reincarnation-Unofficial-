package dev.joblessreincarnation.worldgen.buena;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.BitSet;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** A conservative light pass after V02's templates and final ground are present, before the surface receipt.
 * Protochunks have no final block-light engine yet. Count only light that can propagate inside this chunk. */
final class BuenaVillageLighting {
    private final int minX, minZ, minY, stride, layer;
    private final int[] offsets;
    private final byte[] light;
    private final BitSet transparent, freeAir, targets;
    private final IntArrayFIFOQueue queue = new IntArrayFIFOQueue();

    private BuenaVillageLighting(int x0,int z0,int y0,int width,int depth,int height) {
        minX=x0; minZ=z0; minY=y0;
        // The unmarked one-cell border stops the flood without querying adjacent chunks.
        stride=width+2; layer=stride*(depth+2);
        offsets=new int[]{1,-1,stride,-stride,layer,-layer};
        light=new byte[layer*(height+2)];
        transparent=new BitSet(light.length); freeAir=new BitSet(light.length); targets=new BitSet(light.length);
    }

    static void finish(WorldGenLevel world, ChunkAccess chunk, BoundingBox clip, BuenaVillagePlan plan, BuenaVillageLayout layout) {
        int x0=Math.max(plan.originX,Math.max(clip.minX(),chunk.getPos().getMinBlockX()));
        int z0=Math.max(plan.originZ,Math.max(clip.minZ(),chunk.getPos().getMinBlockZ()));
        int x1=Math.min(plan.originX+175,Math.min(clip.maxX(),chunk.getPos().getMaxBlockX()));
        int z1=Math.min(plan.originZ+175,Math.min(clip.maxZ(),chunk.getPos().getMaxBlockZ()));
        if(x0>x1 || z0>z1)return;
        var bounds=plan.bounds();
        int y0=Math.max(Math.max(world.getMinBuildHeight()+1,clip.minY()),bounds.minY());
        int y1=Math.min(Math.min(world.getMaxBuildHeight()-2,clip.maxY()),bounds.maxY());
        if(y0>y1)return;
        var pass=new BuenaVillageLighting(x0,z0,y0,x1-x0+1,z1-z0+1,y1-y0+1);
        var pos=new BlockPos.MutableBlockPos();
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++){
            int lx=x-plan.originX,lz=z-plan.originZ;
            // The pre-decoration heightmap can still describe the old slope below a new roof or raised path.
            int top=y1;
            while(top>y0 && chunk.getBlockState(pos.set(x,top,z)).isAir())top--;
            int floor=top;
            // Follow the exposed terrain under foliage; never descend through a natural ceiling to illuminate a cave.
            while(floor>y0) {
                var state=chunk.getBlockState(pos.set(x,floor,z));
                if(!state.getFluidState().isEmpty() || state.blocksMotion() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS))break;
                floor--;
            }
            for(var part:layout.parts) {
                if(part.kind()==BuenaVillageLayout.Kind.TREE || !part.rect().contains(lx,lz) || !plan.hasPart(part.key()))continue;
                floor=Math.min(floor,plan.partHeight(part.key()));
                break;
            }
            boolean falling=false;
            for(int y=Math.min(y1,top+3);y>=Math.max(floor,y0);y--){
                pos.set(x,y,z);
                var state=chunk.getBlockState(pos);
                int idx=pass.index(x,y,z);
                if(state.isAir() || !state.useShapeForLightOcclusion() && state.getLightBlock(world,pos)<=1)pass.transparent.set(idx);
                if(!FallingBlock.isFree(state))falling=state.getBlock() instanceof FallingBlock;
                var below=chunk.getBlockState(pos.below());
                if(state.isAir() && !falling && !below.hasBlockEntity() && !below.is(BlockTags.SAPLINGS) && !below.is(BlockTags.CROPS))pass.freeAir.set(idx);
                int emission=state.getLightEmission(world,pos);
                if(emission>0 && !state.useShapeForLightOcclusion()){
                    pass.light[idx]=(byte)emission;
                    pass.queue.enqueue(idx);
                }
                if(below.isAir() || !pass.transparent.get(idx) || !state.getFluidState().isEmpty())continue;
                if(SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(world,pos,EntityType.ZOMBIE)
                        || SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(world,pos,EntityType.CREEPER)
                        || SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(world,pos,EntityType.SPIDER))pass.targets.set(idx);
            }
        }
        pass.propagate();
        for(int i=pass.targets.nextSetBit(0);i>=0;i=pass.targets.nextSetBit(i+1)){
            if(pass.light[i]>0)continue;
            int lamp=pass.airNear(i);
            if(lamp<0)continue;
            int level=7;
            BlockPos at=pass.position(lamp);
            if(!world.getBlockState(at).isAir())continue;
            world.setBlock(at,Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL,level),2);
            pass.freeAir.clear(lamp);
            pass.light[lamp]=(byte)level;
            pass.queue.enqueue(lamp);
            pass.propagate();
        }
    }

    private int index(int x,int y,int z){return (y-minY+1)*layer+(z-minZ+1)*stride+x-minX+1;}
    private BlockPos position(int i){return new BlockPos(minX+i%stride-1,minY+i/layer-1,minZ+i%layer/stride-1);}

    private int airNear(int i){
        // Keep the foot cell and headroom intact whenever a higher or adjacent source can illuminate them.
        if(transparent.get(i+layer) && freeAir.get(i+2*layer))return i+2*layer;
        for(int offset:offsets)if(freeAir.get(i+offset) && !targets.get(i+offset))return i+offset;
        for(int offset:offsets){
            int neighbour=i+offset;
            if(transparent.get(neighbour)){
                for(int step:offsets)if(freeAir.get(neighbour+step) && !targets.get(neighbour+step))return neighbour+step;
            }
        }
        return -1;
    }

    private void propagate(){
        while(!queue.isEmpty()){
            int i=queue.dequeueInt(),next=light[i]-1;
            if(next<=0)continue;
            for(int d:offsets){
                int n=i+d;
                if(transparent.get(n) && light[n]<next){
                    light[n]=(byte)next;
                    queue.enqueue(n);
                }
            }
        }
    }
}
