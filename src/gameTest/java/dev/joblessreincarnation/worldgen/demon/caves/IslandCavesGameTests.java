package dev.joblessreincarnation.worldgen.demon.caves;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IslandCavesGameTests {
    private static final long MAIN=945601272413284209L;

    @GameTest(template="empty")
    public static void originalFossilGorgeHasTwoUnassistedExits(GameTestHelper h) {
        exercise(h,MAIN,0,0);
    }

    @GameTest(template="empty")
    public static void easternRiftCrossesTheBrokenTrussInBothDirections(GameTestHelper h) {
        exercise(h,-7129175840844464482L,1,1);
    }

    @GameTest(template="empty")
    public static void westernSwitchbackReturnsUnderTheUpperMine(GameTestHelper h) {
        exercise(h,-42,-1,2);
    }

    private static BlockPos at(CavePlan p,CavePlan.Lane lane,int u,int w,int lift) {
        int v=lane.v+p.bend(u)+w;
        return new BlockPos(p.site.x(u,v),lane.y(u)+lift,p.site.z(u,v));
    }

    private static void exercise(GameTestHelper h,long seed,int col,int mode) {
        var atlas=new DemonAtlas(seed);
        var island=col==0?atlas.main():atlas.wild(col,0).orElseThrow();
        var terrain=new IslandTerrain(atlas,island);
        var sites=new IslandSites(atlas,terrain);
        var caves=new IslandCaves(atlas,terrain,sites);
        var p=new CavePlan(atlas,terrain,sites);
        h.assertTrue(p.mode==mode,"Seed selects a distinct mine topology");
        var lips=caves.entrances();
        h.assertTrue(lips.size()==2 && lips.getFirst().distSqr(lips.getLast())>=64,"Two distinct surface openings");
        var bounds=chunks(p);
        h.assertTrue(bounds.size()<=36,"Small bounded work area");
        for (int u=-64; u<64; u++) for (int v=-24; v<24; v++) {
            int x=p.site.x(u,v),z=p.site.z(u,v);
            var ground=terrain.sample(x,z);
            h.assertTrue(caves.reserved(x,z) && !sites.reservedFull(x,z) && ground.blend()==1
                    && !ground.trail() && !ground.sea(),"No overlap with sea, road or surface plot");
            if (island.story()) for (int k=0; k<atlas.marks().size(); k++) {
                var m=atlas.marks().get(k);
                int limit=k==1?220:180;
                h.assertTrue((long)(x-m.x())*(x-m.x())+(long)(z-m.z())*(z-m.z())>=limit*limit,"Story clearance");
            }
        }
        var open=readback(h,caves,bounds,true);
        var cache=caves.maintenanceChest(true).orElseThrow();
        verifyMaintenanceChest(h,p,cache,open);
        // A full solid block is a stricter obstruction than a chest. Evaluate it only in the readback.
        var empty=open.put(cache.box(),Blocks.STONE.defaultBlockState());
        try {
            verify(h,terrain,p,lips,open,true);
            h.assertTrue(flood(open,lips.getFirst()).contains(cache.feet()),"Reach and stand in front of the box");
        } finally {
            open.put(cache.box(),empty);
        }
        Collections.reverse(bounds);
        h.assertTrue(open.equals(readback(h,caves,bounds,true)),"Chunk order must not split or erase a support");
        h.assertValueEqual(caves.maintenanceChest(true),Optional.of(cache),"Same site after reversed chunk generation");
        var off=new IslandCaves(atlas,terrain,new IslandSites(atlas,terrain,false));
        h.assertTrue(off.entrances().equals(lips) && off.maintenanceChest(false).isEmpty()
                && caves.maintenanceChest(false).isEmpty(),"Natural entrances with no inspection box, even after a cached survey");
        verify(h,terrain,p,lips,readback(h,off,bounds,false),false);
        h.succeed();
    }

    private static void verifyMaintenanceChest(GameTestHelper h,CavePlan p,IslandCaves.MaintenanceChest site,
                                               Map<BlockPos,BlockState> open) {
        h.assertValueEqual(site.box(),at(p,p.span,p.bridge+4,-7,-5),"Use the surveyed shelf by the original bench");
        h.assertValueEqual(site.feet(),at(p,p.span,p.bridge+4,-6,-5),"Stand outside the through line at w=-5");
        h.assertValueEqual(site.box().relative(site.facing()),site.feet(),"Face the foot position at the same height");
        h.assertTrue(air(open,site.box()) && air(open,site.box().above()) && solid(open,site.box().below()),
                "The box and lid fit on the existing gravel shelf");
        h.assertTrue(site.witnesses().stream().allMatch(w -> open.get(w.pos())==w.state())
                && site.witnesses().stream().noneMatch(w -> w.pos().equals(site.box())),
                "Each plan witness matches the final native chunk output");
        var lamp=at(p,p.span,p.bridge+4,-5,-2);
        var post=site.box().relative(site.facing().getOpposite());
        h.assertTrue(open.get(lamp).is(DemonBlocks.get("directional_mine_lamp"))
                && open.get(lamp.above()).is(DemonBlocks.get("stripped_stonebark_log"))
                && open.get(post).is(DemonBlocks.get("stonebark_log")),"Keep the original working lamp, beam and rear post");
    }

    private static List<ChunkPos> chunks(CavePlan p) {
        int ax=p.site.x(-64,-24),bx=p.site.x(63,23),az=p.site.z(-64,-24),bz=p.site.z(63,23);
        List<ChunkPos> result=new ArrayList<>();
        for (int x=Math.min(ax,bx)>>4; x<=Math.max(ax,bx)>>4; x++) {
            for (int z=Math.min(az,bz)>>4; z<=Math.max(az,bz)>>4; z++) result.add(new ChunkPos(x,z));
        }
        return result;
    }

    /** Only actual ProtoChunk mutations enter the traversal. Unwritten space counts as rock. */
    private static Map<BlockPos,BlockState> readback(GameTestHelper h,IslandCaves caves,List<ChunkPos> chunks,boolean buildings) {
        var result=new HashMap<BlockPos,BlockState>();
        var level=h.getLevel();
        for (var owner:chunks) {
            var chunk=new ProtoChunk(owner,UpgradeData.EMPTY,level,level.registryAccess().registryOrThrow(Registries.BIOME),null) {
                @Override public BlockState setBlockState(BlockPos pos,BlockState state,boolean moving) {
                    if (!new ChunkPos(pos).equals(owner)) throw new AssertionError("Write outside the current protochunk");
                    var previous=super.setBlockState(pos,state,moving);
                    if (result.put(pos.immutable(),getBlockState(pos))!=null) throw new AssertionError("Duplicate write");
                    return previous;
                }
            };
            // A compact solid test substrate. Never write the running GameTest level.
            for (int y=-16; y<160; y++) {
                var section=chunk.getSection(chunk.getSectionIndex(y));
                for (int x=0;x<16;x++) for (int z=0;z<16;z++)
                    section.setBlockState(x,y&15,z,Blocks.STONE.defaultBlockState(),false);
            }
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            caves.place(chunk,buildings);
        }
        return result;
    }

    private static void verify(GameTestHelper h,IslandTerrain terrain,CavePlan p,List<BlockPos> lips,
                               Map<BlockPos,BlockState> map,boolean buildings) {
        int lights=0,ladders=0,braces=0,fossils=0,glow=0,salt=0,iron=0;
        for (var e : map.entrySet()) {
            var pos=e.getKey();
            var state=e.getValue();
            if (state.isAir()) continue;
            if (state.is(DemonBlocks.get("directional_mine_lamp"))) {
                lights++;
                h.assertTrue(state.getValue(BlockStateProperties.LIT)
                        && state.getValue(BlockStateProperties.ATTACH_FACE)==AttachFace.CEILING
                        && solid(map,pos.above()),"Lamp must hang from a real beam");
            } else if (state.is(DemonBlocks.get("ochre_iron_ladder"))) {
                ladders++;
                h.assertTrue(solid(map,pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite())),
                        "Every rung has face support, including on a chunk boundary");
            } else if (state.is(DemonBlocks.get("trestle_support"))) {
                braces++;
                h.assertTrue(solid(map,pos.above()),"Trestle is fixed to its crossbeam");
            } else if (state.is(DemonBlocks.get("spiral_fossil"))) fossils++;
            else if (state.is(DemonBlocks.get("afterglow_schist"))) glow++;
            else if (state.is(DemonBlocks.get("coarse_salt_ore"))) salt++;
            else if (state.is(DemonBlocks.get("ochre_iron_ore"))) iron++;
            if (!buildings) h.assertTrue(!state.is(DemonBlocks.get("stonebark_log"))
                    && !state.is(DemonBlocks.get("stripped_stonebark_log"))
                    && !state.is(DemonBlocks.get("stonebark_planks")),"No wood when structures are off");
        }
        h.assertTrue(fossils>0 && glow>0 && salt>0 && iron>0,"Natural geology present in both modes");
        h.assertTrue(buildings ? lights>=4 && ladders>=4 && braces>=4 : lights+ladders+braces==0,"Fixture switch");
        var gap=at(p,p.span,p.bridge,0,0);
        h.assertTrue(air(map,gap)&&air(map,gap.below()),"No hidden floor over the break");
        if (buildings) for (int side:new int[]{-3,3})
            h.assertTrue(solid(map,at(p,p.span,p.bridge+side,0,0)),"Bridge ends on both sides");
        var end=at(p,p.deep,p.deep.to,0,1);
        h.assertTrue(terrain.sample(end.getX(),end.getZ()).ground()-end.getY()+1>=55,"Deep rock cover");
        var fromEntry=flood(map,lips.getFirst());
        h.assertTrue(fromEntry.contains(lips.getLast()) && fromEntry.contains(end),"Continuous main line and two exits");
        h.assertTrue(fromEntry.equals(flood(map,end)),"The descent is reversible");
        for (int t=-10;t<=10;t++) {
            h.assertTrue(fromEntry.contains(at(p,p.span,p.bridge+t,5,1+Math.clamp(10-Math.abs(t),0,3))),"Higher bypass");
            h.assertTrue(fromEntry.contains(at(p,p.span,p.bridge+t,-5,1-Math.clamp(10-Math.abs(t),0,7))),"Lower drift");
        }
        for (int n=6;n<=19;n++) for (int w:new int[]{-4,4}) {
            h.assertTrue(fromEntry.contains(at(p,p.deep,p.deep.to-n*p.deep.sign,w,1)),"Both crystal ledges");
        }
        for (BlockPos lip:lips) {
            for (int y=lip.getY(); y<=terrain.sample(lip.getX(),lip.getZ()).ground(); y++)
                h.assertTrue(air(map,new BlockPos(lip.getX(),y,lip.getZ())),"Unobstructed opening");
        }
    }

    private static boolean solid(Map<BlockPos,BlockState> map,BlockPos p) {
        var s=map.get(p);
        return s!=null && s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,p);
    }
    private static boolean air(Map<BlockPos,BlockState> map,BlockPos p) {
        var s=map.get(p);
        return s!=null && s.isAir();
    }

    private static Set<BlockPos> flood(Map<BlockPos,BlockState> map,BlockPos start) {
        Set<BlockPos> visited=new HashSet<>();
        var queue=new ArrayDeque<BlockPos>();
        if (!solid(map,start.below())||!air(map,start)||!air(map,start.above())) throw new AssertionError("Blocked start");
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            var from=queue.removeFirst();
            for (Direction d:Direction.Plane.HORIZONTAL) for (int dy=-1;dy<=1;dy++) {
                BlockPos pos=from.relative(d).above(dy);
                if (visited.contains(pos)||!air(map,pos)||!air(map,pos.above())||!solid(map,pos.below())) continue;
                if (dy!=0 && !air(map,(dy<0?pos:from).above(2))) continue;
                if (visited.add(pos)) queue.addLast(pos);
            }
        }
        return visited;
    }

    @GameTest(template="empty")
    public static void anOptionalSurfacePlotCannotMoveCavesWhenDisabled(GameTestHelper h) {
        // Terrain rev 2 moves 171's first choice clear of the bones. Keep it as a no-reroute control.
        checkSurfacePlot(h,171L,false,0);
        checkSurfacePlot(h,80L,false,224); // wild bones
        checkSurfacePlot(h,314L,true,19);  // story hunters
        h.succeed();
    }

    private static void checkSurfacePlot(GameTestHelper h,long seed,boolean story,int expectedOverlap) {
        var atlas=new DemonAtlas(seed);
        var island=story?atlas.main():atlas.wild(1,-1).orElseThrow();
        var terrain=new IslandTerrain(atlas,island);
        var on=new IslandSites(atlas,terrain,true);
        var off=new IslandSites(atlas,terrain,false);
        var enabled=new IslandCaves(atlas,terrain,on);
        var disabled=new IslandCaves(atlas,terrain,off);
        var lips=enabled.entrances();
        h.assertTrue(lips.size()==2 && !lips.getFirst().equals(lips.getLast()) && lips.equals(disabled.entrances()),
                "Same two distinct entrances on both maps, seed "+seed);
        h.assertTrue(enabled.maintenanceChest(true).isPresent() && disabled.maintenanceChest(false).isEmpty(),
                "Only the natively built drift has a shelf, after either survey decision");
        var bare=new CavePlan(atlas,terrain,null);
        var chosen=new CavePlan(atlas,terrain,on);
        int overlap=0;
        for (int u=-CavePlan.U; u<CavePlan.U; u++) for (int v=-CavePlan.V; v<CavePlan.V; v++) {
            int x=bare.site.x(u,v), z=bare.site.z(u,v);
            h.assertTrue(!off.reserved(x,z) && off.reservedFull(x,z)==on.reserved(x,z),
                    "Only optional plots can block the first choice");
            if (off.reservedFull(x,z)) {
                overlap++;
                h.assertTrue(!enabled.reserved(x,z) && !disabled.reserved(x,z),"Leave the full surface reservation intact");
            }
            int cx=chosen.site.x(u,v), cz=chosen.site.z(u,v);
            h.assertTrue(enabled.reserved(cx,cz) && disabled.reserved(cx,cz)
                    && !on.reserved(cx,cz) && !off.reservedFull(cx,cz),"Same clear final footprint on both maps");
        }
        h.assertTrue(overlap==expectedOverlap,"Initial optional overlap at seed "+seed+" expected "+expectedOverlap+" got "+overlap);
        h.assertTrue(bare.site.equals(chosen.site)==(overlap==0),"Reroute only on a real conflict, seed "+seed);
    }

    @GameTest(template="empty")
    public static void postFeaturesBedrockAndExistingContainersStayUntouched(GameTestHelper h) {
        var atlas=new DemonAtlas(MAIN);
        var feature=new IslandCaves(atlas,new IslandTerrain(atlas,atlas.main()));
        var lip=feature.entrances().getFirst();
        var level=h.getLevel();
        var chunk=new ProtoChunk(new ChunkPos(lip),UpgradeData.EMPTY,level,level.registryAccess().registryOrThrow(Registries.BIOME),null);
        chunk.setBlockState(lip,Blocks.CHEST.defaultBlockState(),false);
        chunk.setBlockState(lip.below(),Blocks.BEDROCK.defaultBlockState(),false);
        feature.place(level,chunk);
        h.assertTrue(chunk.getBlockState(lip).is(Blocks.CHEST)&&chunk.getBlockState(lip.below()).is(Blocks.BEDROCK),"Existing blocks");
        chunk.setBlockState(lip,Blocks.DIAMOND_BLOCK.defaultBlockState(),false);
        chunk.setPersistedStatus(ChunkStatus.FEATURES);
        feature.place(level,chunk);
        h.assertTrue(chunk.getBlockState(lip).is(Blocks.DIAMOND_BLOCK),"No replay after FEATURES");

        var cache=feature.maintenanceChest(true).orElseThrow();
        var owner=new ProtoChunk(new ChunkPos(cache.box()),UpgradeData.EMPTY,level,level.registryAccess().registryOrThrow(Registries.BIOME),null);
        owner.setBlockState(cache.box(),Blocks.CHEST.defaultBlockState(),false);
        h.assertValueEqual(feature.maintenanceChest(true),Optional.of(cache),"A read-only plan does not touch an existing box");
        feature.place(owner,true);
        h.assertTrue(owner.getBlockState(cache.box()).is(Blocks.CHEST),"Cave generation keeps the existing container");
        h.succeed();
    }
}
