package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Scratch ProtoChunks only. Real island coordinates must never cause a level chunk request. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdVillageGameTests {
    private static final long SEED=945601272413284209L;

    private static final class LocalChunk extends ProtoChunk {
        LocalChunk(ServerLevel level, ChunkPos pos) {
            super(pos,UpgradeData.EMPTY,level,level.registryAccess().registryOrThrow(Registries.BIOME),null);
        }
        private void check(BlockPos pos) {
            // Heightmap.primeHeightmaps uses a mutable 0..15 local cursor internally.
            if (pos instanceof BlockPos.MutableBlockPos && (pos.getX()|pos.getZ())>>>4==0) return;
            if ((pos.getX()>>4)!=getPos().x || (pos.getZ()>>4)!=getPos().z)
                throw new AssertionError("Neighbour access " + pos);
        }
        @Override public BlockState getBlockState(BlockPos pos) {
            check(pos);
            return super.getBlockState(pos);
        }
        @Override public BlockState setBlockState(BlockPos pos,BlockState state,boolean moving) {
            check(pos);
            return super.setBlockState(pos,state,moving);
        }
    }

    private static BlockState state(Map<ChunkPos,LocalChunk> chunks,BlockPos pos) {
        var chunk=chunks.get(new ChunkPos(pos));
        return chunk==null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    private static Set<BlockPos> walk(Map<ChunkPos,LocalChunk> chunks,BlockPos start) {
        var seen=new HashSet<BlockPos>();
        var open=new ArrayDeque<BlockPos>();
        seen.add(start);
        open.add(start);
        while (!open.isEmpty()) {
            BlockPos p=open.removeFirst();
            for (Direction dir:Direction.Plane.HORIZONTAL) for (int step=-1;step<=1;step++) {
                BlockPos v=p.relative(dir).above(step);
                if (seen.contains(v) || !state(chunks,v).isAir() || !state(chunks,v.above()).isAir()) continue;
                BlockState floor=state(chunks,v.below());
                if (!floor.is(DemonBlocks.get("windblown_sand")) && !floor.is(DemonBlocks.get("sunbaked_earth"))
                        && !floor.is(DemonBlocks.get("stonebark_planks")) && !floor.is(DemonBlocks.get("ochre_shale"))
                        && !floor.is(DemonBlocks.get("cracked_red_earth")) && !floor.is(DemonBlocks.get("ochre_rock_bricks"))) continue;
                if (step!=0 && !state(chunks,(step>0 ? p : v).above(2)).isAir()) continue;
                seen.add(v);
                open.add(v);
            }
        }
        return seen;
    }

    @GameTest(template="empty")
    public static void migurdTwelveFrontDoorsFromReversedChunks(GameTestHelper h) {
        var level=h.getLevel();
        var resources=level.getServer().getResourceManager();
        MigurdVillage.prepare(resources);
        var atlas=new DemonAtlas(SEED);
        var terrain=new IslandTerrain(atlas,atlas.main());
        var village=new MigurdVillage(atlas,terrain);
        var center=village.meeting();
        h.assertTrue(center.equals(new BlockPos(7988,97,-3047)),"Primary village footprint");
        h.assertTrue(village.reserved(center.getX()+110,center.getZ()-96)
                && !village.reserved(center.getX()+111,center.getZ()),"Inclusive reservation");
        VillageKit kit;
        try (var r=resources.openAsReader(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,"demon/village/kit.json"))) {
            kit=VillageKit.read(r);
        } catch (IOException e) { throw new UncheckedIOException(e); }
        var plan=new MigurdPlan(atlas,terrain,kit).plan();
        Map<ChunkPos,LocalChunk> chunks=new LinkedHashMap<>();
        Map<BlockPos,BlockState> placed=new HashMap<>();
        for (var e:plan.edits()) {
            var p=new BlockPos(e.pos().x(),e.pos().y(),e.pos().z());
            chunks.computeIfAbsent(new ChunkPos(p),k -> new LocalChunk(level,k));
        }
        var order=new ArrayList<>(chunks.values());
        Collections.reverse(order);
        for (var c:order) village.place(level,c);
        int lowLamps=0, posts=0, hearths=0, crops=0, flowers=0, racks=0, travel=0, warm=0;
        Set<BlockPos> rails=new HashSet<>(), timber=new HashSet<>();
        Direction[] compass={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
        for (var e:plan.edits()) {
            var p=new BlockPos(e.pos().x(),e.pos().y(),e.pos().z());
            var s=state(chunks,p);
            boolean hearth = e.code()=='f' && s.is(DemonBlocks.get("camp_stone_hearth"));
            var owner = chunks.get(new ChunkPos(p));
            h.assertTrue(s.hasBlockEntity()==hearth && s.isAir()==(e.code()=='.')
                    && owner.getBlockEntityNbt(p)==null && owner.getBlockEntity(p)==null,
                    "Village templates never carry food or inject an inventory at " + p);
            placed.put(p,s);
            h.assertTrue(!s.is(Blocks.LANTERN) && !s.is(Blocks.CHAIN) && !s.is(Blocks.YELLOW_STAINED_GLASS)
                    && !s.is(Blocks.YELLOW_WOOL) && !s.is(Blocks.RED_WOOL) && !s.is(Blocks.LIGHT_GRAY_WOOL),
                    "Bright placeholder leaked into the village at " + p);
            if (e.code()=='i') rails.add(p);
            if (e.code()=='o') timber.add(p);
            if ((e.code()=='p' || e.code()=='c' || e.code()=='x') && terrain.sample(p.getX(),p.getZ()).trail()) {
                travel++;
                if (e.code()!='p') warm++;
            }
            if (s.is(DemonBlocks.get("drying_rack"))) {
                racks++;
                h.assertTrue(!state(chunks,p.below()).isAir(),"Rack footing");
            }
            if (s.is(DemonBlocks.get("directional_mine_lamp"))) {
                h.assertTrue(s.getValue(BlockStateProperties.ATTACH_FACE)==AttachFace.CEILING
                        && s.getValue(BlockStateProperties.LIT)
                        && s.getValue(BlockStateProperties.HORIZONTAL_FACING)==compass[e.turn()]
                        && !state(chunks,p.above()).isAir(),"Aimed overhead lamp with backing");
                if (state(chunks,p.above()).is(DemonBlocks.get("windbent_log"))) posts++;
                else lowLamps++;
            }
            if (s.is(DemonBlocks.get("camp_stone_hearth"))) hearths++;
            if (s.is(DemonBlocks.get("droopleaf_crop"))) crops++;
            if (s.is(DemonBlocks.get("tooth_flower"))) flowers++;
        }
        h.assertTrue(posts==4 && lowLamps==30 && hearths==13 && crops==52 && flowers==2,"Four street lights, communal hearth and the sloping field");
        h.assertTrue(racks>=1 && travel>0 && warm*100>=travel*25 && warm*100<=travel*35,
                "Road shoulder mix and sheltered drying rack");
        verifyFence(h,chunks,rails,timber);
        var reachable=walk(chunks,center);
        h.assertTrue(placed.entrySet().stream().anyMatch(e -> e.getValue().is(DemonBlocks.get("tooth_flower"))
                && reachable.contains(e.getKey().east())),"Path through fence to field rim");
        h.assertTrue(village.doors().size()==12 && reachable.containsAll(village.doors()),"All twelve approaches");
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) {
            BlockPos p=center.offset(x,0,z);
            h.assertTrue(reachable.contains(p)&&state(chunks,p.above(2)).isAir(),"Clear reunion floor");
        }
        h.assertTrue(reachable.stream().anyMatch(p->Math.abs(p.getX()-center.getX())==110
                || Math.abs(p.getZ()-center.getZ())==96),"Connection to the island trail");
        for (var c:chunks.values()) village.place(level,c);
        placed.forEach((p,s)->h.assertTrue(state(chunks,p)==s,"Idempotent chunk clipping " + p));
        h.succeed();
    }

    private static void verifyFence(GameTestHelper h, Map<ChunkPos,LocalChunk> chunks,
                                    Set<BlockPos> rails,Set<BlockPos> timber) {
        h.assertTrue(rails.size()>=20,"The field has a real fence run");
        var open=new ArrayDeque<BlockPos>();
        var seen=new HashSet<BlockPos>();
        open.add(rails.iterator().next());
        while (!open.isEmpty()) {
            var p=open.remove();
            if (!seen.add(p)) continue;
            var block=state(chunks,p);
            int connections=0;
            for (Direction d:Direction.values()) {
                var q=p.relative(d);
                if (!rails.contains(q) && !timber.contains(q)) continue;
                if (d.getAxis().isVertical()) {
                    if (timber.contains(p) && timber.contains(q)) open.add(q);
                } else {
                    if (rails.contains(p)) {
                        var side=switch (d) {
                            case NORTH -> BlockStateProperties.NORTH;
                            case EAST -> BlockStateProperties.EAST;
                            case SOUTH -> BlockStateProperties.SOUTH;
                            case WEST -> BlockStateProperties.WEST;
                            default -> throw new IllegalArgumentException();
                        };
                        h.assertTrue(block.getValue(side),"Disconnected field rail " + p);
                    }
                    open.add(q);
                    connections++;
                }
            }
            if (rails.contains(p)) h.assertTrue(connections>=2,"Uncapped fence at " + p);
        }
        h.assertTrue(seen.containsAll(rails),"Continuous split-rail boundary across elevation breaks");
    }

    @GameTest(template="empty")
    public static void migurdNeverOverwritesForeignOrFinishedBlocks(GameTestHelper h) {
        var level=h.getLevel();
        MigurdVillage.prepare(level.getServer().getResourceManager());
        var atlas=new DemonAtlas(-42L);
        var village=new MigurdVillage(atlas,new IslandTerrain(atlas,atlas.main()));
        var floor=village.meeting().below();
        var c=new LocalChunk(level,new ChunkPos(floor));
        c.setBlockState(floor,Blocks.GOLD_BLOCK.defaultBlockState(),false);
        village.place(level,c);
        h.assertTrue(c.getBlockState(floor).is(Blocks.GOLD_BLOCK),"Non-terrain survives");
        c.setBlockState(floor,Blocks.AIR.defaultBlockState(),false);
        c.setPersistedStatus(ChunkStatus.FEATURES);
        village.place(level,c);
        h.assertTrue(c.getBlockState(floor).isAir(),"No replay after FEATURES");
        h.succeed();
    }
}
