package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.Dynamic;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import com.mojang.serialization.MapCodec;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageGeneration;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageStructure;
import dev.joblessreincarnation.worldgen.roa.RoaBuildStage;
import dev.joblessreincarnation.worldgen.roa.RoaCity;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironmentData;
import dev.joblessreincarnation.worldgen.roa.RoaRoadSigns;
import dev.joblessreincarnation.worldgen.roa.RoaTerrain;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import com.mojang.serialization.Codec;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.state.BlockState;
import java.util.function.IntFunction;
import java.util.function.ObjIntConsumer;
import net.minecraft.world.level.levelgen.DensityFunction.NoiseHolder;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockIgnoreProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.jetbrains.annotations.Nullable;

/** Only the opted-in Overworld serializes this generator. Vanilla retains its seeded delegates outside the start. */
public final class FittoaChunkGenerator extends NoiseBasedChunkGenerator {
    public static final MapCodec<FittoaChunkGenerator> TYPE=RecordCodecBuilder.mapCodec(i->i.group(
            BiomeSource.CODEC.fieldOf("exterior_biomes").forGetter(g->g.biomes.exterior),
            Biome.CODEC.fieldOf("meadow").forGetter(g->g.biomes.meadow),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(g->g.exteriorSettings),
            FittoaRegion.CODEC.fieldOf("region").forGetter(FittoaChunkGenerator::region),
            NormalNoise.NoiseParameters.CODEC.optionalFieldOf("landscape_noise").forGetter(g->g.variation),
            Codec.intRange(1,4).optionalFieldOf("surface_version",1).forGetter(g->g.surfaceVersion),
            Codec.intRange(0,2).optionalFieldOf("farmstead_version",0).forGetter(g->g.farmsteadVersion),
            Codec.intRange(0,Integer.MAX_VALUE).optionalFieldOf("roa_layout_version",0).forGetter(FittoaChunkGenerator::roaLayoutVersion),
            Codec.PASSTHROUGH.optionalFieldOf("demon_atlas").forGetter(g -> g.atlasField),
            RegistryOps.<Biome,FittoaChunkGenerator>retrieveGetter(Registries.BIOME)).apply(i,FittoaChunkGenerator::new));
    private final FittoaBiomes biomes;
    private final int surfaceVersion;
    private final int farmsteadVersion;
    private final int roaLayoutVersion;
    private final Optional<Dynamic<?>> atlasField;
    private final int atlasVersion;

    /** Missing means pre-atlas. Preserve unsupported values through encode/decode instead of dropping a dimension. */
    public int atlasVersion() { return atlasVersion; }
    // JsonOps promotes a small number to ByteTag on conversion. A known
    // preset must always write the same IntTag as the other layout versions.
    private static Dynamic<?> canonicalAtlas(Dynamic<?> raw) {
        if (raw.getValue() instanceof com.google.gson.JsonPrimitive p && !p.isNumber()) return raw;
        Tag value = raw.convert(NbtOps.INSTANCE).getValue();
        if (value instanceof NumericTag n && value.getId() <= Tag.TAG_LONG && n.getAsLong() == 1)
            return new Dynamic<>(NbtOps.INSTANCE,IntTag.valueOf(1));
        return raw;
    }

    private static int decodeAtlas(Optional<Dynamic<?>> raw) {
        if (raw.isEmpty()) return 0;
        if (raw.get().getValue() instanceof com.google.gson.JsonPrimitive p && !p.isNumber()) return -1;
        Tag tag = raw.get().convert(NbtOps.INSTANCE).getValue();
        if (tag instanceof NumericTag number && tag.getId() >= Tag.TAG_BYTE && tag.getId() <= Tag.TAG_LONG) {
            long value = number.getAsLong();
            if (value > 0 && value <= Integer.MAX_VALUE) return (int)value;
        }
        return -1;
    }

    /** Missing in every pre-Roa generator; the vanilla structure toggle is independent. */
    public int roaLayoutVersion() { return roaLayoutVersion; }
    private @Nullable RoaEnvironment roaEnvironment(RandomState state) {
        return roaLayoutVersion == RoaEnvironment.VERSION ? RoaEnvironmentData.active(state) : null;
    }
    private @Nullable RoaTerrain roaTerrain(RandomState state) {
        var env = roaEnvironment(state);
        return env == null ? null : RoaTerrain.of(env);
    }
    public boolean generatesFarmsteads() { return farmsteadVersion != 0; }
    public List<FittoaFarmsteadPlan> farmsteads(RandomState state) {
        return layout(state).farmsteads(farmsteadVersion);
    }
    private final Holder<NoiseGeneratorSettings> exteriorSettings;
    private final Optional<Holder<NormalNoise.NoiseParameters>> variation;
    private FittoaChunkGenerator(BiomeSource exterior,Holder<Biome> meadow,Holder<NoiseGeneratorSettings> settings,
            FittoaRegion region,Optional<Holder<NormalNoise.NoiseParameters>> variation,int version,int farmsteadVersion,int roaLayoutVersion,
            Optional<Dynamic<?>> atlasField, HolderGetter<Biome> registry) {
        this(new FittoaBiomes(exterior,meadow,region,decodeAtlas(atlasField) == DemonAtlas.VERSION
                ? FittoaBiomes.islands(registry) : List.of()),settings,variation,version,farmsteadVersion,roaLayoutVersion,atlasField);
    }
    private FittoaChunkGenerator(FittoaBiomes biomes,Holder<NoiseGeneratorSettings> settings,Optional<Holder<NormalNoise.NoiseParameters>> variation,int version,int farmsteadVersion,int roaLayoutVersion,
            Optional<Dynamic<?>> atlasField) {
        super(biomes,Holder.direct(shape(settings.value(),biomes.region,variation.map(NoiseHolder::new),version,
                decodeAtlas(atlasField) == DemonAtlas.VERSION)));
        this.surfaceVersion=version;
        this.farmsteadVersion=farmsteadVersion;
        this.roaLayoutVersion=roaLayoutVersion;
        this.atlasField=atlasField.map(FittoaChunkGenerator::canonicalAtlas);
        this.atlasVersion=decodeAtlas(this.atlasField);
        this.biomes=biomes; this.exteriorSettings=settings; this.variation=variation;
    }
    public FittoaRegion region(){return biomes.region;}
    public FittoaLayout layout(RandomState state) {
        if(state.router().finalDensity() instanceof FittoaDensity density) return density.layout();
        throw new IllegalStateException("Fittoa generation requires its own world noise router");
    }
    /** Only bind the two density instances already owned by this world's RandomState, before generation. */
    public void restoreLandmarks(RandomState state,dev.joblessreincarnation.worldgen.region.RegionLandmarks saved) {
        if(saved==null) return;
        var current=layout(state);
        if(current.landmarks().equals(saved)) return;
        if(!FittoaLayout.ID.equals(saved.kind())) throw new IllegalStateException("Unsupported saved Fittoa profile");
        var restored=new FittoaLayout(region(),new dev.joblessreincarnation.worldgen.region.RegionSeed(saved.fingerprint()),surfaceVersion>=4);
        if(!restored.landmarks().equals(saved)) throw new IllegalStateException("Saved Fittoa layout has a different geometry contract");
        ((FittoaDensity)state.router().finalDensity()).restore(restored);
        ((FittoaDensity)state.router().initialDensityWithoutJaggedness()).restore(restored);
    }
    public java.util.List<BlockPos> examinationFields(ServerLevel level) {
        var data=dev.joblessreincarnation.worldgen.buena.BuenaVillageData.get(level);
        var saved=data==null ? null : data.startLandmarks();
        return saved==null ? layout(level.getChunkSource().randomState()).fieldCandidates()
                : java.util.List.of(saved.at("meadow"),saved.at("reserve_one"),saved.at("reserve_two"));
    }
    public static boolean selected(ServerLevel level) {
        return level.dimension()==Level.OVERWORLD && level.getChunkSource().getGenerator() instanceof FittoaChunkGenerator;
    }
    @Override protected MapCodec<? extends ChunkGenerator> codec(){return TYPE;}
    public void bindContinent(RandomState random, IslandSurface surface) {
        if (atlasVersion != DemonAtlas.VERSION) throw new IllegalStateException("Not a continent world");
        AtlasTemperature.bind(random,surface);
    }

    public @Nullable IslandSurface islands(RandomState state) {
        return atlasVersion == DemonAtlas.VERSION ? AtlasTemperature.surface(state.router().temperature()) : null;
    }

    private static NoiseGeneratorSettings shape(NoiseGeneratorSettings s,FittoaRegion area,Optional<NoiseHolder> variation,int version,boolean islands) {
        NoiseRouter r=s.noiseRouter();
        var shaped=new NoiseRouter(r.barrierNoise(),r.fluidLevelFloodednessNoise(),r.fluidLevelSpreadNoise(),r.lavaNoise(),
                islands ? new AtlasTemperature(r.temperature()) : r.temperature(),r.vegetation(),r.continents(),r.erosion(),r.depth(),r.ridges(),
                new FittoaDensity(r.initialDensityWithoutJaggedness(),area,variation,version>=2,version>=4),new FittoaDensity(r.finalDensity(),area,variation,version>=2,version>=4),
                r.veinToggle(),r.veinRidged(),r.veinGap());
        return new NoiseGeneratorSettings(s.noiseSettings(),s.defaultBlock(),s.defaultFluid(),shaped,s.surfaceRule(),
                s.spawnTarget(),s.seaLevel(),s.disableMobGeneration(),s.isAquifersEnabled(),s.oreVeinsEnabled(),s.useLegacyRandomSource());
    }
    @Override
    public CompletableFuture<ChunkAccess> createBiomes(RandomState random, Blender blender, StructureManager structures, ChunkAccess chunk) {
        if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.BIOMES) || chunk.hasData(ModAttachments.ROA_CHUNK)) {
            return CompletableFuture.completedFuture(chunk);
        }
        var roa = roaTerrain(random);
        var filled = super.createBiomes(random, blender, structures, chunk);
        if (roa == null || !roa.touchesMeadow(chunk.getPos())) return filled;

        // BIOMES is marked after this future completes. ProtoChunk.getNoiseBiome would reject
        // these reads, so retain vanilla's blended palette until each section has been refilled.
        return filled.thenApply(generated -> {
            var height = generated.getHeightAccessorForGeneration();
            int qx = QuartPos.fromBlock(generated.getPos().getMinBlockX());
            int qz = QuartPos.fromBlock(generated.getPos().getMinBlockZ());
            for (int y = height.getMinSection(); y < height.getMaxSection(); y++) {
                var section = generated.getSection(generated.getSectionIndexFromSectionY(y));
                var original = section.getBiomes();
                section.fillBiomesFromNoise((xq, yq, zq, sampler) ->
                        roa.meadowAt(QuartPos.toBlock(xq), QuartPos.toBlock(yq), QuartPos.toBlock(zq))
                                ? biomes.meadow
                                : original.get(xq & QuartPos.MASK, yq & QuartPos.MASK, zq & QuartPos.MASK),
                        random.sampler(), qx, QuartPos.fromSection(y), qz);
            }
            return generated;
        });
    }

    @Override public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState state,
            StructureManager structures, ChunkAccess chunk) {
        var surface = islands(state);
        if (surface != null) {
            var owned = surface.fill(chunk);
            if (owned != null) return owned;
            if (surface.needsBlend(chunk.getPos())) {
                return super.fillFromNoise(blender,state,structures,chunk).thenApply(generated -> {
                    surface.blend(generated);
                    return generated;
                });
            }
        }
        return super.fillFromNoise(blender,state,structures,chunk);
    }

    @Override public void createStructures(RegistryAccess registry,ChunkGeneratorStructureState state,StructureManager manager,
            ChunkAccess chunk,StructureTemplateManager templates) {
        super.createStructures(registry,state,manager,chunk,templates);
        var roa = roaTerrain(state.randomState());
        var surface = islands(state.randomState());
        var starts=new HashMap<>(chunk.getAllStarts());
        if(starts.entrySet().removeIf(e->!(e.getKey() instanceof BuenaVillageStructure) && !(e.getKey() instanceof FittoaFarmsteadStructure) && e.getValue().isValid()
                && (region().touchesCore(e.getValue().getBoundingBox()) || roa != null && roa.touchesSurfaceStructure(e.getValue().getBoundingBox())
                    || surface != null && surface.protect(e.getValue().getBoundingBox())))) chunk.setAllStarts(starts);
    }
    @Override public void applyCarvers(WorldGenRegion level,long seed,RandomState random,BiomeManager biomes,
            StructureManager structures,ChunkAccess chunk,GenerationStep.Carving step) {
        var surface = islands(random);
        if (surface != null && surface.controlled(chunk.getPos())) return;
        if(!region().coreChunk(chunk.getPos())) super.applyCarvers(level,seed,random,biomes,structures,chunk,step);
    }
    private static int surfaceHeight(int natural,int authored,double weight) {
        return (int)Math.round(natural+(authored-natural)*weight);
    }

    /** Use the actual exterior floor, rather than mixing signed density at two different
     * elevations (which can leave a detached upper surface). Water keeps its original level. */
    private void moveCap(int natural,int target,int top,int minY,int maxY,BlockState filler,
            IntFunction<BlockState> read,ObjIntConsumer<BlockState> write,boolean meadow) {
        if(natural==target) return;
        BlockState water=top>natural ? read.apply(natural+1).getFluidState().createLegacyBlock() : Blocks.AIR.defaultBlockState();
        // The noise-stage floor excludes powder snow and other non-supporting surface blocks.
        // A cut must take those layers down with their ground as well. Keep liquid levels intact.
        BlockState[] soft=surfaceVersion>=3 && water.isAir() && top>natural ? new BlockState[top-natural] : null;
        if(soft!=null) for(int i=0;i<soft.length;i++){
            soft[i]=read.apply(natural+1+i);
            write.accept(Blocks.AIR.defaultBlockState(),natural+1+i);
        }
        var cover=new BlockState[4];
        for(int i=0;i<cover.length;i++) {
            var block=natural-i>=minY ? read.apply(natural-i) : filler;
            cover[i]=block.isAir() || !block.getFluidState().isEmpty() ? filler : block;
        }
        if(meadow) { cover[0]=Blocks.GRASS_BLOCK.defaultBlockState();java.util.Arrays.fill(cover,1,4,Blocks.DIRT.defaultBlockState()); }
        if(target>natural) {
            for(int y=Math.max(minY,natural+1);y<=target;y++) write.accept(filler,y);
        } else {
            for(int y=target+1;y<=natural;y++) write.accept(water,y);
        }
        for(int i=0;i<cover.length && target-i>=minY;i++) write.accept(cover[i],target-i);
        if(soft!=null && !meadow) for(int i=0;i<soft.length && target+1+i<maxY;i++)
            if(!soft[i].isAir() && soft[i].getFluidState().isEmpty()) write.accept(soft[i],target+1+i);
    }
    @Override public int getBaseHeight(int x,int z,Heightmap.Types type,LevelHeightAccessor level,RandomState random) {
        var surface = islands(random);
        if (surface != null) {
            var c = surface.sample(x,z);
            if (c != null) return surface.height(x,z,c,level,type,c.blend()<1 ? super.getBaseColumn(x,z,level,random) : null);
        }
        var roa = roaTerrain(random);
        var sample = roa == null ? null : roa.column(x, z);
        if (sample == null) return startBaseHeight(x, z, type, level, random);
        if (sample.level()) return Math.clamp(sample.grade(), level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 1) + 1;
        int floor = startBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random) - 1;
        int target = Math.clamp(sample.ground(floor, getSeaLevel()), level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 1);
        if (!type.isOpaque().test(exteriorSettings.value().defaultFluid())) return target + 1;
        int top = startBaseHeight(x, z, type, level, random) - 1;
        if (top <= floor) return target + 1;
        if (target == floor && !sample.dry(getSeaLevel())) return top + 1;
        // Dry cover (including powder snow) moves with the slope, clipped at the build ceiling.
        // A liquid cap outside the dry shoulder retains its original water level.
        boolean wet = !startBaseColumn(x, z, level, random).getBlock(floor + 1).getFluidState().isEmpty();
        if (!wet) return Math.min(level.getMaxBuildHeight(), target + 1 + top - floor);
        return 1 + (!sample.dry(getSeaLevel()) ? Math.max(top, target) : target);
    }
    private int startBaseHeight(int x,int z,Heightmap.Types type,LevelHeightAccessor level,RandomState random) {
        double w=region().weight(x,z);
        if(surfaceVersion<2 || w==0) return super.getBaseHeight(x,z,type,level,random);
        int authored=layout(random).height(x,z);
        if(w==1) return authored+1;
        int solid=super.getBaseHeight(x,z,Heightmap.Types.OCEAN_FLOOR_WG,level,random)-1;
        int target=surfaceHeight(solid,authored,w);
        if(!type.isOpaque().test(exteriorSettings.value().defaultFluid())) return target+1;
        int top=super.getBaseHeight(x,z,type,level,random)-1;
        return 1+Math.max(target,top>solid ? top : target);
    }
    @Override public NoiseColumn getBaseColumn(int x,int z,LevelHeightAccessor level,RandomState random) {
        var surface = islands(random);
        if (surface != null) {
            var c = surface.sample(x,z);
            if (c != null) return surface.column(x,z,c,level,c.blend()<1 ? super.getBaseColumn(x,z,level,random) : null);
        }
        var column = startBaseColumn(x, z, level, random);
        var roa = roaTerrain(random);
        var sample = roa == null ? null : roa.column(x, z);
        if (sample == null) return column;
        int min = level.getMinBuildHeight(), max = level.getMaxBuildHeight(), top = max - 1;
        while (top >= min && column.getBlock(top).isAir()) top--;
        int solid = top;
        while (solid >= min && !Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(column.getBlock(solid))) solid--;
        RoaTerrain.shapeColumn(sample, column, solid, top, min, max, getSeaLevel(), exteriorSettings.value().defaultBlock());
        return column;
    }
    private NoiseColumn startBaseColumn(int x,int z,LevelHeightAccessor level,RandomState random) {
        var column=super.getBaseColumn(x,z,level,random); double w=region().weight(x,z);
        if(surfaceVersion<2 || w==0 || w==1) return column;
        int min=level.getMinBuildHeight(),top=level.getMaxBuildHeight()-1;
        while(top>=min && column.getBlock(top).isAir()) top--;
        int solid=top;
        while(solid>=min && !Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(column.getBlock(solid))) solid--;
        moveCap(solid,surfaceHeight(solid,layout(random).height(x,z),w),top,min,level.getMaxBuildHeight(),exteriorSettings.value().defaultBlock(),
                column::getBlock,(b,y)->column.setBlock(y,b),false);
        return column;
    }
    @Override public void buildSurface(WorldGenRegion level,StructureManager structures,RandomState random,ChunkAccess chunk) {
        var roa = roaTerrain(random);
        if (roa != null && (chunk instanceof ImposterProtoChunk || !(chunk instanceof ProtoChunk)
                || chunk.getPersistedStatus().isOrAfter(ChunkStatus.SURFACE) || chunk.hasData(ModAttachments.ROA_CHUNK))) return;
        var surface = islands(random);
        if (surface != null && surface.controlled(chunk.getPos())) return;
        super.buildSurface(level,structures,random,chunk);
        var area=region(); var terrain=layout(random); var at=chunk.getPos();
        for(int x=at.getMinBlockX();x<=at.getMaxBlockX();x++) for(int z=at.getMinBlockZ();z<=at.getMaxBlockZ();z++) {
            double w=area.weight(x,z);
            if(w==0 || w<1 && surfaceVersion<2) continue;
            int grade=terrain.height(x,z), top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x&15,z&15);
            if(w<1) {
                int natural=chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x&15,z&15), target=surfaceHeight(natural,grade,w);
                final int wx=x,wz=z;
                moveCap(natural,target,top,chunk.getMinBuildHeight(),chunk.getMaxBuildHeight(),exteriorSettings.value().defaultBlock(),
                        y->chunk.getBlockState(new BlockPos(wx,y,wz)),(b,y)->chunk.setBlockState(new BlockPos(wx,y,wz),b,false),
                        w>=.5 && target>=getSeaLevel());
                continue;
            }
            for(int y=top;y>grade;y--) chunk.setBlockState(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState(),false);
            for(int y=grade-3;y<grade;y++) chunk.setBlockState(new BlockPos(x,y,z),Blocks.DIRT.defaultBlockState(),false);
            chunk.setBlockState(new BlockPos(x,grade,z),Blocks.GRASS_BLOCK.defaultBlockState(),false);
        }
        if (roa != null && chunk instanceof ProtoChunk proto)
            roa.buildSurface(proto, getSeaLevel(), exteriorSettings.value().defaultBlock());
    }
    @Override public void applyBiomeDecoration(WorldGenLevel level,ChunkAccess chunk,StructureManager manager) {
        var env = level instanceof WorldGenRegion ? roaEnvironment(level.getLevel().getChunkSource().randomState()) : null;
        if (env != null) {
            if (!(chunk instanceof ProtoChunk proto) || chunk instanceof ImposterProtoChunk
                    || chunk.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) return;
            // A recovered protochunk may already carry a city receipt. Replaying either vanilla
            // decoration or the final grade pass here would erase the assembled roofs and signs.
            if (proto.hasData(ModAttachments.ROA_CHUNK)) {
                RoaCity.place(level, proto, env);
                return;
            }
        }
        if (level instanceof WorldGenRegion && chunk instanceof ProtoChunk islandChunk) {
            var surface = islands(level.getLevel().getChunkSource().randomState());
            if (surface != null && surface.decorate(level,islandChunk)) return;
        }
        super.applyBiomeDecoration(level,chunk,manager);
        if(!(level instanceof WorldGenRegion) || !(chunk instanceof ProtoChunk proto) || chunk instanceof ImposterProtoChunk) return;
        if(region().coreChunk(chunk.getPos())) decorateStart(level,chunk,manager);
        if (env != null) {
            RoaTerrain.of(env).finishSurface(proto, exteriorSettings.value().defaultBlock());
            if (RoaBuildStage.OUTER_AND_ROAD) RoaRoadSigns.place(level, proto, env);
            RoaCity.place(level, proto, env);
        }
    }
    private void decorateStart(WorldGenLevel level,ChunkAccess chunk,StructureManager manager) {
        var at=chunk.getPos();
        var clip=new BoundingBox(at.getMinBlockX(),chunk.getMinBuildHeight()+1,at.getMinBlockZ(),
                at.getMaxBlockX(),chunk.getMaxBuildHeight()-1,at.getMaxBlockZ());
        var templates=level.getLevel().getStructureManager();
        var terrain=layout(level.getLevel().getChunkSource().randomState());
        var random=RandomSource.create(level.getSeed() ^ at.toLong());
        // Disabling vanilla structures still leaves the authored starting village of this preset.
        if(!manager.shouldGenerateStructures()) {
            var handle=BuenaVillageGeneration.active(level.getLevel().getChunkSource().randomState());
            if(handle!=null && handle.plan().ownsChunk(at))
                BuenaVillageStructure.pieces(handle,templates,piece->{
                    if(piece.getBoundingBox().intersects(clip)) piece.postProcess(level,manager,this,random,clip,at,handle.plan().centre());
                });
        }
        for(int x=at.getMinBlockX();x<=at.getMaxBlockX();x++) for(int z=at.getMinBlockZ();z<=at.getMaxBlockZ();z++)
            if(terrain.road(x,z)) {
                var ground=new BlockPos(x,terrain.height(x,z),z);
                var block=ground.above().equals(terrain.spawn()) ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH;
                level.setBlock(ground,block.defaultBlockState(),2);
            }
        for(var root:terrain.oaks()) {
            var origin=root.offset(-2,-1,-2);
            if(!clip.intersects(origin.getX(),origin.getZ(),origin.getX()+4,origin.getZ()+4)) continue;
            var template=templates.get(BuenaVillageLayout.id("buena_village/v01/tree_oak")).orElseThrow();
            var placement=new StructurePlaceSettings().setBoundingBox(clip).setIgnoreEntities(true).setKnownShape(true)
                    .addProcessor(BlockIgnoreProcessor.STRUCTURE_AND_AIR);
            template.placeInWorld(level,origin,origin,placement,random,2);
        }
    }
}
