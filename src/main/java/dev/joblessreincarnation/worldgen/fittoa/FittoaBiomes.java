package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

public final class FittoaBiomes extends BiomeSource {
    public static final MapCodec<FittoaBiomes> CODEC=RecordCodecBuilder.mapCodec(i->i.group(
            BiomeSource.CODEC.fieldOf("exterior").forGetter(v->v.exterior),
            Biome.CODEC.fieldOf("meadow").forGetter(v->v.meadow),
            FittoaRegion.CODEC.fieldOf("region").forGetter(v->v.region)).apply(i,FittoaBiomes::new));
    final BiomeSource exterior;
    final Holder<Biome> meadow;
    final FittoaRegion region;
    public FittoaBiomes(BiomeSource exterior,Holder<Biome> meadow,FittoaRegion region) {
        this.exterior=exterior; this.meadow=meadow; this.region=region;
    }
    @Override protected MapCodec<? extends BiomeSource> codec(){return CODEC;}
    @Override protected Stream<Holder<Biome>> collectPossibleBiomes(){return Stream.concat(Stream.of(meadow),exterior.possibleBiomes().stream());}
    @Override public Holder<Biome> getNoiseBiome(int x,int y,int z,Climate.Sampler sampler) {
        if (QuartPos.toBlock(y)>=region.grade()-24 && region.weight(QuartPos.toBlock(x),QuartPos.toBlock(z))>=.5) return meadow;
        return exterior.getNoiseBiome(x,y,z,sampler);
    }
}
