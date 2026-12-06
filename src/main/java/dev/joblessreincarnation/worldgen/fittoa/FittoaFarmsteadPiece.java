package dev.joblessreincarnation.worldgen.fittoa;

import dev.joblessreincarnation.worldgen.ModStructures;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

/** The start saves the rotated template origin and every connector column's grade. No live-chunk placement or residents. */
public final class FittoaFarmsteadPiece extends StructurePiece {
    private static final net.minecraft.resources.ResourceLocation TEMPLATE = BuenaVillageLayout.id("fittoa/farmstead_v002");
    private final BlockPos origin;
    private final Rotation turn;
    private final List<BlockPos> paving;

    FittoaFarmsteadPiece(FittoaFarmsteadPlan plan) {
        super(ModStructures.FITTOA_FARM_PIECE.get(),0,plan.bounds());
        origin=plan.origin(); turn=plan.rotation(); paving=plan.paving();
    }
    public FittoaFarmsteadPiece(StructurePieceSerializationContext context,CompoundTag tag) {
        super(ModStructures.FITTOA_FARM_PIECE.get(),tag);
        if (tag.getInt("FarmVersion")!=1) throw new IllegalArgumentException("Unsupported farmstead layout");
        origin=BlockPos.of(tag.getLong("Origin"));
        turn=Rotation.valueOf(tag.getString("Turn"));
        paving=Arrays.stream(tag.getLongArray("Paving")).mapToObj(BlockPos::of).toList();
    }
    @Override protected void addAdditionalSaveData(StructurePieceSerializationContext context,CompoundTag tag) {
        tag.putInt("FarmVersion",1); tag.putLong("Origin",origin.asLong()); tag.putString("Turn",turn.name());
        tag.putLongArray("Paving",paving.stream().mapToLong(BlockPos::asLong).toArray());
    }
    @Override public void postProcess(WorldGenLevel level,StructureManager structures,ChunkGenerator generator,
                                      RandomSource random,BoundingBox clip,ChunkPos at,BlockPos pivot) {
        if (!(level instanceof WorldGenRegion) || !(generator instanceof FittoaChunkGenerator fixed) || !fixed.generatesFarmsteads()) return;
        var chunk=level.getChunk(at.x,at.z);
        if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FULL)) return;
        var template=level.getLevel().getStructureManager().get(TEMPLATE).orElseThrow();
        var settings=new StructurePlaceSettings().setRotation(turn).setBoundingBox(clip).setKnownShape(true).setIgnoreEntities(true);
        var box=template.getBoundingBox(settings,origin);
        if (box.intersects(clip)) {
            // V002 supplies the complete yard layer, including irrigation cells. One bearing layer below it
            // joins to the actual core terrain (each accepted surface differs from the datum by at most one).
            int y=origin.getY()-1;
            for (int z=Math.max(box.minZ(),clip.minZ());z<=Math.min(box.maxZ(),clip.maxZ());z++)
                for (int x=Math.max(box.minX(),clip.minX());x<=Math.min(box.maxX(),clip.maxX());x++)
                    level.setBlock(new BlockPos(x,y,z),Blocks.DIRT.defaultBlockState(),2);
            template.placeInWorld(level,origin,origin,settings,random,2);
        }
        for (var p:paving) {
            if (!clip.isInside(p)) continue;
            level.setBlock(p.below(),Blocks.DIRT.defaultBlockState(),2);
            level.setBlock(p.above(),Blocks.AIR.defaultBlockState(),2);
            level.setBlock(p,Blocks.DIRT_PATH.defaultBlockState(),2);
        }
    }
}
