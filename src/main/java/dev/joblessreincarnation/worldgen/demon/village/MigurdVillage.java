package dev.joblessreincarnation.worldgen.demon.village;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.block.DemonFlora;
import dev.joblessreincarnation.worldgen.demon.block.DemonFixtures;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import dev.joblessreincarnation.worldgen.demon.village.VillageKit.Point;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jetbrains.annotations.Nullable;

/** Main-island landmark. Instantiate once per new atlas, independent of the vanilla structures option. */
public final class MigurdVillage {
    private static final ResourceLocation KIT = ResourceLocation.fromNamespaceAndPath(
            "jobless_reincarnation", "demon/village/kit.json");
    private static final Direction[] COMPASS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private record Palette(VillageKit kit, Map<Character,BlockState> states, Set<Block> terrain) {}
    private record Write(BlockPos pos, BlockState state) {}

    private static volatile Palette prepared;
    private final Set<Block> terrainBlocks;
    private final Map<Long,List<Write>> byChunk;
    private final BlockPos meeting;
    private final List<BlockPos> doors;
    private final @Nullable BlockPos houseFire;

    /** Call on the server's resource-ready path. A running plan retains its own immutable snapshot. */
    public static void prepare(ResourceManager resources) {
        VillageKit kit;
        try (var reader=resources.openAsReader(KIT)) {
            kit=VillageKit.read(reader);
        } catch (IOException e) {
            throw new UncheckedIOException("Missing Migurd construction data " + KIT,e);
        }
        Map<Character,BlockState> states=new HashMap<>();
        kit.palette().forEach((symbol,name) -> {
            ResourceLocation key=ResourceLocation.parse(name);
            Block block=key.getNamespace().equals("jobless_reincarnation")
                    ? DemonBlocks.get(key.getPath())
                    : BuiltInRegistries.BLOCK.getOptional(key).orElseThrow(() -> new IllegalArgumentException(name));
            BlockState state=block.defaultBlockState();
            // The original hearth palette symbol now supports empty cooking slots. Schematic
            // placement writes the state alone, never an inventory or a block entity stamp.
            if (state.hasBlockEntity() && !(symbol == 'f' && block == DemonBlocks.get("camp_stone_hearth")))
                throw new IllegalArgumentException("Unsupported generated block entity: " + key);
            states.put(symbol,state);
        });
        states.put('*',DemonBlocks.get("tooth_flower").defaultBlockState());
        Set<Block> soil=new HashSet<>();
        for (String id:List.of("dry_red_earth","cracked_red_earth","sunbaked_earth","windblown_sand",
                "coarse_red_sand","gravel_wash_stone","ochre_shale","chalkstone","charcoal_basalt",
                "stagnant_violetstone","crystal_dust_earth","withered_tuft","rockfilm_lichen")) {
            soil.add(DemonBlocks.get(id));
        }
        prepared=new Palette(kit,Map.copyOf(states),Set.copyOf(soil));
    }

    public MigurdVillage(DemonAtlas atlas, IslandTerrain terrain) {
        Palette assets=prepared;
        if (assets==null) throw new IllegalStateException("Call MigurdVillage.prepare during server resource setup");
        var outcome = new MigurdPlan(atlas, terrain, assets.kit()).planWithFallback();
        var layout = outcome.layout();
        if (outcome.mode() != MigurdPlan.Mode.ORIGINAL) {
            dev.joblessreincarnation.JoblessReincarnation.LOGGER.warn(
                    "Migurd fallback {} at {} (atlas v{}, story cell {}/{}), {} doors. Causes: {}",
                    outcome.mode(), layout.meeting(), DemonAtlas.VERSION, atlas.main().col(), atlas.main().row(),
                    layout.doors().size(), outcome.reason());
        }
        meeting=pos(layout.meeting());
        doors=layout.doors().stream().map(MigurdVillage::pos).toList();
        houseFire=firstHearth(assets.kit(),doors);
        terrainBlocks=assets.terrain();
        Map<BlockPos,Direction> eaves=new HashMap<>();
        Set<BlockPos> rails=new HashSet<>();
        for (var e:layout.edits()) {
            if (e.code()=='E') eaves.put(pos(e.pos()),COMPASS[e.turn()]);
            if (e.code()=='i' || e.code()=='o') rails.add(pos(e.pos()));
        }
        Map<Long,List<Write>> batches=new HashMap<>();
        for (MigurdPlan.Edit edit:layout.edits()) {
            BlockPos at=pos(edit.pos());
            long chunk=ChunkPos.asLong(at.getX() >> 4,at.getZ() >> 4);
            BlockState state=state(assets.states(),edit,at,eaves,rails);
            batches.computeIfAbsent(chunk,k -> new ArrayList<>()).add(new Write(at,state));
        }
        batches.replaceAll((k,v) -> {
            v.sort(Comparator.comparingInt(write -> write.pos().getY()));
            return List.copyOf(v);
        });
        byChunk=Map.copyOf(batches);
    }

    private static BlockPos pos(Point p) { return new BlockPos(p.x(),p.y(),p.z()); }

    public boolean reserved(int x,int z) {
        return Math.abs((long)x-meeting.getX())<=MigurdPlan.RX && Math.abs((long)z-meeting.getZ())<=MigurdPlan.RZ;
    }

    public BlockPos meeting() { return meeting; }
    public List<BlockPos> doors() { return doors; }
    public @Nullable BlockPos houseFire() { return houseFire; }

    // Read the actual mirrored kit, not an offset from the original seed. Plot zero always
    // faces south and its approach is one cell outside the shell, at floor + 1.
    private static @Nullable BlockPos firstHearth(VillageKit kit,List<BlockPos> doors) {
        if (doors.isEmpty()) return null;
        var house = doors.size()==1 ? kit.houses().getLast() : kit.houses().getFirst();
        for (var cell : house.shell()) if (cell.material()=='f')
            return doors.getFirst().offset(cell.x(), cell.y()-1, cell.z()-house.rz()-1);
        return null;
    }

    /** Called during FEATURES, after native terrain. No WorldGenLevel reads or neighbour notifications. */
    public void place(WorldGenLevel world, ProtoChunk chunk) {
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return;
        ChunkPos owner=chunk.getPos();
        var writes=byChunk.get(owner.toLong());
        if (writes==null) return;
        for (Write write:writes) {
            BlockPos at=write.pos();
            if ((at.getX()>>4)!=owner.x || (at.getZ()>>4)!=owner.z || chunk.isOutsideBuildHeight(at)) continue;
            BlockState before=chunk.getBlockState(at);
            if (before==write.state() || before.hasBlockEntity() || chunk.getBlockEntityNbt(at) != null
                    || !before.getFluidState().isEmpty()) continue;
            if (before.isAir() || terrainBlocks.contains(before.getBlock())) {
                chunk.setBlockState(at,write.state(),false);
            }
        }
    }

    private static BlockState state(Map<Character,BlockState> states,MigurdPlan.Edit edit,BlockPos at,
                                    Map<BlockPos,Direction> eaves,Set<BlockPos> rails) {
        BlockState base=states.get(edit.code());
        if (base==null) throw new IllegalArgumentException("Unmapped village symbol " + edit.code());
        Direction face=COMPASS[edit.turn()];
        return switch (edit.code()) {
            case 'l' -> base.setValue(BlockStateProperties.ATTACH_FACE,AttachFace.CEILING)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING,face).setValue(BlockStateProperties.LIT,true);
            case 'F' -> base.setValue(BlockStateProperties.HORIZONTAL_FACING,face);
            case 'U' -> base.setValue(BlockStateProperties.AXIS,face.getClockWise().getAxis());
            case 'K' -> base.setValue(BlockStateProperties.HORIZONTAL_FACING,face)
                    .setValue(DemonFixtures.RACK_STATE,DemonFixtures.RackState.WOOD);
            case 'f' -> base.setValue(BlockStateProperties.HORIZONTAL_FACING,face.getOpposite())
                    .setValue(BlockStateProperties.LIT,true);
            case 'E' -> base.setValue(BlockStateProperties.HORIZONTAL_FACING,face)
                    .setValue(BlockStateProperties.STAIRS_SHAPE,corner(eaves,at,face));
            case 'H' -> base.setValue(BlockStateProperties.HORIZONTAL_AXIS,face.getAxis());
            case 'i' -> base.setValue(BlockStateProperties.EAST,rails.contains(at.east()))
                    .setValue(BlockStateProperties.WEST,rails.contains(at.west()))
                    .setValue(BlockStateProperties.NORTH,rails.contains(at.north()))
                    .setValue(BlockStateProperties.SOUTH,rails.contains(at.south()));
            case 'Y' -> base.setValue(DemonFlora.SEEDED,Math.floorMod(at.getX()+3*at.getZ(),5)==0);
            default -> base;
        };
    }

    // The adjacent eave may be in an ungenerated chunk. Resolve from the whole plan instead.
    private static StairsShape corner(Map<BlockPos,Direction> map,BlockPos pos,Direction low) {
        for (int pass=0;pass<2;pass++) {
            boolean outer=pass==0;
            Direction other=map.get(pos.relative(outer ? low.getOpposite() : low));
            if (other==null || other.getAxis()==low.getAxis()) continue;
            if (map.get(pos.relative(outer ? other : other.getOpposite()))==low) continue;
            boolean left=other==low.getClockWise();
            if (outer) return left ? StairsShape.OUTER_LEFT : StairsShape.OUTER_RIGHT;
            return left ? StairsShape.INNER_LEFT : StairsShape.INNER_RIGHT;
        }
        return StairsShape.STRAIGHT;
    }
}
