package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import dev.joblessreincarnation.worldgen.region.RegionFootprint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** V1 calibration is serialized in the generator, so saved worlds retain their layout. Coordinates below are local. */
public record FittoaRegion(int originX, int originZ, int grade, RegionFootprint footprint) {
    public FittoaRegion(int x,int z,int grade,int transition) {
        this(x,z,grade,new RegionFootprint(x-32,z-32,x+207,z+383,transition));
    }
    public int transition(){return footprint.transition();}
    public static final Codec<FittoaRegion> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.intRange(-29000000,29000000).fieldOf("origin_x").forGetter(FittoaRegion::originX),
            Codec.intRange(-29000000,29000000).fieldOf("origin_z").forGetter(FittoaRegion::originZ),
            Codec.intRange(64,160).fieldOf("grade").forGetter(FittoaRegion::grade),
            Codec.intRange(32,512).fieldOf("transition").forGetter(FittoaRegion::transition)
    ).apply(i, FittoaRegion::new));

    public BlockPos feet(int x,int z) { return new BlockPos(originX+x,grade+1,originZ+z); }
    public BlockPos spawn() { return feet(88,352); }
    public BlockPos field() { return feet(112,279); }
    public BlockPos tree() { return field().east(2); }
    public List<BlockPos> fieldCandidates() { return List.of(field(), feet(116,309), feet(59,314)); }
    public List<BlockPos> oaks() { return List.of(tree(),feet(71,333),feet(104,365),feet(57,347)); }
    public boolean road(int x,int z) { return Math.abs(x-originX-88)<=1 && z>=originZ+176 && z<=originZ+363; }

    public double weight(int x,int z) {
        return footprint.weight(x,z);
    }

    boolean coreChunk(ChunkPos p) {
        return footprint.contains(p);
    }
    boolean touchesCore(BoundingBox b) {
        return footprint.intersects(b);
    }
}
