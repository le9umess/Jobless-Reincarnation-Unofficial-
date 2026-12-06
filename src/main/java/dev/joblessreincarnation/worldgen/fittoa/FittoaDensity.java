package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/** Minecraft wires the keyed noise holder to this particular world's RandomState. The initial
 * and final density functions therefore describe precisely the same landscape as the actors. */
public final class FittoaDensity implements DensityFunction {
    public static final MapCodec<FittoaDensity> TYPE=RecordCodecBuilder.mapCodec(i->i.group(
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("exterior").forGetter(d->d.exterior),
            FittoaRegion.CODEC.fieldOf("region").forGetter(d->d.region),
            NoiseHolder.CODEC.optionalFieldOf("landscape_noise").forGetter(d->d.variation),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("native_transition",false).forGetter(d->d.nativeTransition),
            com.mojang.serialization.Codec.BOOL.optionalFieldOf("planned_start",false).forGetter(d->d.plannedStart)
    ).apply(i,FittoaDensity::new));
    private static final KeyDispatchDataCodec<FittoaDensity> CODEC=KeyDispatchDataCodec.of(TYPE);
    private final DensityFunction exterior;
    private final FittoaRegion region;
    private final Optional<NoiseHolder> variation;
    private volatile FittoaLayout layout;
    private final boolean nativeTransition;
    private final boolean plannedStart;
    public FittoaDensity(DensityFunction exterior,FittoaRegion region,Optional<NoiseHolder> variation,boolean nativeTransition) {
        this(exterior,region,variation,nativeTransition,false);
    }
    private FittoaDensity(DensityFunction exterior,FittoaRegion region,Optional<NoiseHolder> variation,boolean nativeTransition,boolean plannedStart,FittoaLayout layout) {
        this.exterior=exterior; this.region=region; this.variation=variation; this.nativeTransition=nativeTransition;
        this.plannedStart=plannedStart; this.layout=layout;
    }
    FittoaDensity(DensityFunction exterior,FittoaRegion region,Optional<NoiseHolder> variation,boolean nativeTransition,boolean plannedStart) {
        this(exterior,region,variation,nativeTransition,plannedStart,realize(region,variation,plannedStart));
    }
    private static FittoaLayout realize(FittoaRegion region,Optional<NoiseHolder> variation,boolean plannedStart) {
        var seed=variation.map(NoiseHolder::noise)
                .map(noise->dev.joblessreincarnation.worldgen.region.RegionSeed.sample(FittoaLayout.ID,noise)).orElse(null);
        // An unwired noise holder is only a codec template. RandomState wires it before terrain queries.
        return new FittoaLayout(region,seed,plannedStart && (seed!=null || variation.isEmpty()));
    }
    public FittoaLayout layout(){return layout;}
    void restore(FittoaLayout recorded){layout=recorded;}
    @Override public double compute(FunctionContext at) {
        double weight=region.weight(at.blockX(),at.blockZ());
        if(weight==0 || nativeTransition && weight<1) return exterior.compute(at);
        int grade=layout.height(at.blockX(),at.blockZ());
        double depth=Math.clamp((at.blockY()-grade+48)/24.0,0,1);
        weight*=depth*depth*(3-2*depth);
        if(weight==0) return exterior.compute(at);
        double shaped=Math.clamp((grade+.5-at.blockY())/18.0,-1,1);
        if(weight==1) return shaped;
        double natural=exterior.compute(at);
        return natural+weight*(shaped-natural);
    }
    @Override public void fillArray(double[] values,ContextProvider context){context.fillAllDirectly(values,this);}
    @Override public DensityFunction mapAll(Visitor visitor) {
        var wired=variation.map(visitor::visitNoise);
        var realization=wired.equals(variation) ? layout : realize(region,wired,plannedStart);
        return visitor.apply(new FittoaDensity(exterior.mapAll(visitor),region,wired,nativeTransition,plannedStart,realization));
    }
    @Override public double minValue(){return Math.min(-1,exterior.minValue());}
    @Override public double maxValue(){return Math.max(1,exterior.maxValue());}
    @Override public KeyDispatchDataCodec<FittoaDensity> codec(){return CODEC;}
}
