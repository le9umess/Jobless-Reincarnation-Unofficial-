package dev.joblessreincarnation.worldgen.demon.caves;

import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.block.DemonBlocks;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSites;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** One immutable survey per island. Call from the island's FEATURES pass after its base columns. */
public final class IslandCaves {
    private final DemonAtlas atlas;
    private final IslandTerrain terrain;
    private final IslandSites occupied;
    private volatile Optional<CavePlan> survey;
    private volatile Optional<MaintenanceChest> maintenance;

    public IslandCaves(DemonAtlas atlas, IslandTerrain terrain) {
        this(atlas,terrain,null);
    }

    public IslandCaves(DemonAtlas atlas, IslandTerrain terrain, IslandSites sites) {
        this.atlas=atlas;
        this.terrain=terrain;
        this.occupied=sites;
    }

    private Optional<CavePlan> plan() {
        var result=survey;
        if (result!=null) return result;
        synchronized (this) {
            if (survey==null) {
                try {
                    IslandSites sites=occupied==null ? new IslandSites(atlas,terrain) : occupied;
                    survey=Optional.of(new CavePlan(atlas,terrain,sites));
                } catch (CavePlan.NoRoom saturated) {
                    survey=Optional.empty();
                }
            }
            return survey;
        }
    }

    // A chunk centre is at most 12 blocks from its corners. Include both
    // the rounded ring location and the entire rotated 128 x 48 footprint.
    private boolean near(int x, int z) {
        var island=terrain.island();
        double dx=(double)x-island.x(), dz=(double)z-island.z(), d2=dx*dx+dz*dz;
        double inner=.54*island.radius()-84, outer=.57*island.radius()+84;
        return inner*inner<=d2 && d2<=outer*outer;
    }

    public boolean reserved(int x,int z) {
        if (!near(x,z)) return false;
        CavePlan p=plan().orElse(null);
        return p!=null && p.inside(p.site.u(x,z),p.site.v(x,z));
    }

    /** Four cardinal orientations only. Snapshot the exact horizontal survey rectangle on a
     * worker, including when the cave is cut without constructed features. */
    public record Footprint(int minX, int minZ, int maxX, int maxZ) {
        public boolean near(int x, int z, int gap) {
            return x >= minX-gap && x <= maxX+gap && z >= minZ-gap && z <= maxZ+gap;
        }
    }

    public Optional<Footprint> surveyBounds() {
        return plan().map(p -> {
            int x0 = p.site.x(-CavePlan.U,-CavePlan.V), z0 = p.site.z(-CavePlan.U,-CavePlan.V);
            int x1 = p.site.x(CavePlan.U-1,CavePlan.V-1), z1 = p.site.z(CavePlan.U-1,CavePlan.V-1);
            return new Footprint(Math.min(x0,x1), Math.min(z0,z1), Math.max(x0,x1), Math.max(z0,z1));
        });
    }

    /** Feet, not floor blocks. Both exits are usable without constructed features. */
    public List<BlockPos> entrances() {
        return plan().map(p -> List.of(lip(p,p.entry),lip(p,p.spur))).orElseGet(List::of);
    }

    /** A planned block in the original drift. The block state must be matched in its own loaded chunk. */
    public record MineWitness(BlockPos pos, BlockState state) {}

    /** Unique site for this island. Witnesses exclude the box itself so they also apply after placement. */
    public record MaintenanceChest(BlockPos box, Direction facing, BlockPos feet, List<MineWitness> witnesses) {
        public MaintenanceChest {
            witnesses=List.copyOf(witnesses);
        }
    }

    /**
     * Query the original geometry. The caller must check the live witnesses and the vacant box on
     * initial generation before placing anything. Missing or changed cells do not authorize repairs.
     */
    public Optional<MaintenanceChest> maintenanceChest(boolean structures) {
        if (!structures) return Optional.empty();
        var result=maintenance;
        if (result!=null) return result;
        synchronized (this) {
            if (maintenance==null) {
                maintenance=plan().flatMap(p -> new CaveCut(p,true).maintenanceNiche(terrain)
                        .map(niche -> describe(p,niche)));
            }
            return maintenance;
        }
    }

    private static MaintenanceChest describe(CavePlan p, CaveCut.Niche niche) {
        var box=new BlockPos(niche.x(),niche.y(),niche.z());
        var facing=along(p.site).getClockWise();
        var witnesses=niche.cells().stream()
                .filter(cell -> cell.x()!=box.getX() || cell.y()!=box.getY() || cell.z()!=box.getZ())
                .map(cell -> new MineWitness(new BlockPos(cell.x(),cell.y(),cell.z()),material(p.site,cell.tile())))
                .toList();
        return new MaintenanceChest(box,facing,box.relative(facing),witnesses);
    }

    private static BlockPos lip(CavePlan p, CavePlan.Lane lane) {
        int u=lane.from,v=lane.v+p.bend(u);
        return new BlockPos(p.site.x(u,v),lane.y(u)+1,p.site.z(u,v));
    }

    public void place(WorldGenLevel world, ProtoChunk chunk) {
        place(chunk,world.getLevel().getServer().getWorldData().worldGenOptions().generateStructures());
    }

    public void place(ProtoChunk chunk, boolean structures) {
        var pos=chunk.getPos();
        if (chunk instanceof ImposterProtoChunk || chunk.isUpgrading()
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)
                || !near(pos.getMiddleBlockX(),pos.getMiddleBlockZ())) return;
        CavePlan plan=plan().orElse(null);
        if (plan==null) return;
        int du=plan.site.u(pos.getMiddleBlockX(),pos.getMiddleBlockZ());
        int dv=plan.site.v(pos.getMiddleBlockX(),pos.getMiddleBlockZ());
        if (Math.abs(du)>CavePlan.U+8 || Math.abs(dv)>CavePlan.V+8) return;
        var cursor=new BlockPos.MutableBlockPos();
        var palette=new EnumMap<CaveCut.Tile,BlockState>(CaveCut.Tile.class);
        new CaveCut(plan,structures).chunk(terrain,pos.getMinBlockX(),pos.getMinBlockZ(),(x,y,z,tile)->{
            cursor.set(x,y,z);
            if (chunk.isOutsideBuildHeight(y) || y<chunk.getMinBuildHeight()+5) return;
            var old=chunk.getBlockState(cursor);
            if (old.is(Blocks.BEDROCK) || old.hasBlockEntity() || chunk.getBlockEntityNbt(cursor)!=null) return;
            BlockState state=palette.get(tile);
            if (state==null) {
                state=material(plan.site,tile);
                palette.put(tile,state);
            }
            if (old!=state) chunk.setBlockState(cursor,state,false);
        });
    }

    private static Direction along(CavePlan.Site site) {
        return site.dx()==0 ? (site.dz()>0?Direction.SOUTH:Direction.NORTH)
                            : (site.dx()>0?Direction.EAST:Direction.WEST);
    }

    private static BlockState material(CavePlan.Site site,CaveCut.Tile tile) {
        Direction along=along(site);
        Direction across=along.getClockWise();
        return switch (tile) {
            case AIR -> Blocks.AIR.defaultBlockState();
            case SHALE -> block("ochre_shale");
            case HARDPAN -> block("sunbaked_earth");
            case SALT -> block("dry_salt_crust");
            case HALITE -> block("halite_stone");
            case CHALK -> block("chalkstone");
            case BASALT -> block("charcoal_basalt");
            case GRAVEL -> block("gravel_wash_stone");
            case VIOLET -> block("stagnant_violetstone");
            case DUST -> block("crystal_dust_earth");
            case SALT_ORE -> block("coarse_salt_ore");
            case FOSSIL -> block("spiral_fossil").setValue(BlockStateProperties.AXIS,across.getAxis());
            case IRON -> block("ochre_iron_ore");
            case GLOW -> block("afterglow_schist");
            case PLANK -> block("stonebark_planks");
            case POST -> block("stonebark_log");
            case BEAM -> block("stripped_stonebark_log").setValue(BlockStateProperties.AXIS,across.getAxis());
            case BRACE_LEFT,BRACE_RIGHT -> block("trestle_support").setValue(BlockStateProperties.HORIZONTAL_FACING,
                    tile==CaveCut.Tile.BRACE_LEFT?across.getOpposite():across);
            case LAMP_LEFT,LAMP_RIGHT -> block("directional_mine_lamp")
                    .setValue(BlockStateProperties.ATTACH_FACE,AttachFace.CEILING)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING,tile==CaveCut.Tile.LAMP_LEFT?along.getOpposite():along)
                    .setValue(BlockStateProperties.LIT,true);
            case LADDER -> block("ochre_iron_ladder").setValue(BlockStateProperties.HORIZONTAL_FACING,across.getOpposite());
        };
    }

    private static BlockState block(String id) { return DemonBlocks.get(id).defaultBlockState(); }
}
