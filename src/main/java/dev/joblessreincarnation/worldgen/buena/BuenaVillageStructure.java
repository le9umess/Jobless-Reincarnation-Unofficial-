package dev.joblessreincarnation.worldgen.buena;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.worldgen.ModStructures;
import java.util.Optional;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

/** A single reserved start, with ordinary per-chunk structure placement after vegetation. */
public final class BuenaVillageStructure extends Structure {
    public static final MapCodec<BuenaVillageStructure> CODEC=simpleCodec(BuenaVillageStructure::new);
    public BuenaVillageStructure(StructureSettings settings){super(settings);}
    @Override public Optional<GenerationStub> findGenerationPoint(GenerationContext context){
        var handle=BuenaVillageGeneration.active(context.randomState());
        if(handle==null||!handle.plan().anchor().equals(context.chunkPos()))return Optional.empty();
        return Optional.of(new GenerationStub(handle.plan().centre(),builder->pieces(handle,context.structureTemplateManager(),builder::addPiece)));
    }
    public static void pieces(BuenaVillageGeneration.Handle handle,
            net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager templates,
            java.util.function.Consumer<BuenaVillagePiece> add) {
        var plan=handle.plan(); var layout=handle.layout();
        add.accept(BuenaVillagePiece.terrain(BuenaVillagePiece.Step.GROUND,plan,layout));
        for(var part:layout.parts) if(plan.hasPart(part.key())) add.accept(BuenaVillagePiece.template(plan,part,templates));
        add.accept(BuenaVillagePiece.terrain(BuenaVillagePiece.Step.SURFACE,plan,layout));
        for(var person:layout.residents) add.accept(BuenaVillagePiece.resident(plan,layout,person));
        add.accept(BuenaVillagePiece.terrain(BuenaVillagePiece.Step.FINISH,plan,layout));
    }
    @Override public StructureType<?> type(){return ModStructures.BUENA_VILLAGE.get();}
}
