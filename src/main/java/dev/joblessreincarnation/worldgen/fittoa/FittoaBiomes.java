package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import dev.joblessreincarnation.JoblessReincarnation;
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
    private final List<Holder<Biome>> islands;
    static final List<String> NAMES = List.of("demon_salt_coast","demon_salt_badlands","demon_ochre_mesa",
            "demon_rift_canyon","demon_blackridge_rim");
    static List<Holder<Biome>> islands(HolderGetter<Biome> getter) {
        return NAMES.stream().<Holder<Biome>>map(name -> getter.getOrThrow(ResourceKey.create(Registries.BIOME,
                ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID,name)))).toList();
    }
    public FittoaBiomes(BiomeSource exterior,Holder<Biome> meadow,FittoaRegion region) {
        this(exterior,meadow,region,List.of());
    }
    FittoaBiomes(BiomeSource exterior, Holder<Biome> meadow, FittoaRegion region, List<Holder<Biome>> islands) {
        this.exterior=exterior; this.meadow=meadow; this.region=region;
        this.islands=List.copyOf(islands);
    }
    @Override protected MapCodec<? extends BiomeSource> codec(){return CODEC;}
    @Override protected Stream<Holder<Biome>> collectPossibleBiomes(){return Stream.concat(Stream.concat(Stream.of(meadow),exterior.possibleBiomes().stream()),islands.stream());}
    @Override public Holder<Biome> getNoiseBiome(int x,int y,int z,Climate.Sampler sampler) {
        if (QuartPos.toBlock(y)>=region.grade()-24 && region.weight(QuartPos.toBlock(x),QuartPos.toBlock(z))>=.5) return meadow;
        if (!islands.isEmpty()) {
            var surface = AtlasTemperature.surface(sampler.temperature());
            if (surface != null) {
                var region = surface.region(QuartPos.toBlock(x),QuartPos.toBlock(z));
                if (region != null) return islands.get(region.ordinal());
            }
        }
        return exterior.getNoiseBiome(x,y,z,sampler);
    }
}
