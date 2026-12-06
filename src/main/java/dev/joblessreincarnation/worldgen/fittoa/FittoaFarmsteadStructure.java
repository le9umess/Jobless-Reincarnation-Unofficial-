package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.worldgen.ModStructures;
import java.util.Optional;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

public final class FittoaFarmsteadStructure extends Structure {
    public static final MapCodec<FittoaFarmsteadStructure> CODEC = simpleCodec(FittoaFarmsteadStructure::new);

    public FittoaFarmsteadStructure(StructureSettings settings) { super(settings); }

    @Override public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        if (!(context.chunkGenerator() instanceof FittoaChunkGenerator generator) || !generator.generatesFarmsteads()
                || !generator.region().coreChunk(context.chunkPos())) return Optional.empty();
        for (var plot : generator.farmsteads(context.randomState())) {
            if (plot.anchor().equals(context.chunkPos())) {
                return Optional.of(new GenerationStub(plot.gate().above(), builder ->
                        builder.addPiece(new FittoaFarmsteadPiece(plot))));
            }
        }
        return Optional.empty();
    }
    @Override public StructureType<?> type() { return ModStructures.FITTOA_FARMSTEAD.get(); }
}
