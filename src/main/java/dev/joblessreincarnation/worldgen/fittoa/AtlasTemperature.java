package dev.joblessreincarnation.worldgen.fittoa;

import com.mojang.serialization.MapCodec;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandSurface;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.RandomState;
import org.jetbrains.annotations.Nullable;

/**
 * Carries per-RandomState biome context through both vanilla climate samplers.
 * The unseeded settings template never owns a link: the first wiring pass creates
 * one, and sampler / per-chunk mapAll passes retain only their world's link.
 * Temperature values (and all vanilla noise streams) are untouched.
 */
final class AtlasTemperature implements DensityFunction {
    static final MapCodec<AtlasTemperature> TYPE = DensityFunction.HOLDER_HELPER_CODEC.fieldOf("vanilla")
            .xmap(AtlasTemperature::new, t -> t.vanilla);
    private static final KeyDispatchDataCodec<AtlasTemperature> CODEC = KeyDispatchDataCodec.of(TYPE);
    private static final class Link { volatile @Nullable IslandSurface surface; }
    private final DensityFunction vanilla;
    private final @Nullable Link link;

    AtlasTemperature(DensityFunction vanilla) { this(vanilla,null); }
    private AtlasTemperature(DensityFunction vanilla, @Nullable Link link) {
        this.vanilla = vanilla;
        this.link = link;
    }

    static void bind(RandomState state, IslandSurface surface) {
        if (!(state.router().temperature() instanceof AtlasTemperature root) || root.link == null
                || !(state.sampler().temperature() instanceof AtlasTemperature sampler) || root.link != sampler.link)
            throw new IllegalStateException("Atlas climate carrier missing after world wiring");
        if (root.link.surface != null && root.link.surface.atlas().seed() != surface.atlas().seed())
            throw new IllegalStateException("A climate sampler belongs to one world");
        root.link.surface = surface;
    }

    static @Nullable IslandSurface surface(DensityFunction temperature) {
        return temperature instanceof AtlasTemperature t && t.link != null ? t.link.surface : null;
    }

    @Override public double compute(FunctionContext at) { return vanilla.compute(at); }
    @Override public void fillArray(double[] values, ContextProvider context) { vanilla.fillArray(values,context); }
    @Override public DensityFunction mapAll(Visitor visitor) {
        return visitor.apply(new AtlasTemperature(vanilla.mapAll(visitor),link == null ? new Link() : link));
    }
    @Override public double minValue() { return vanilla.minValue(); }
    @Override public double maxValue() { return vanilla.maxValue(); }
    @Override public KeyDispatchDataCodec<AtlasTemperature> codec() { return CODEC; }
}
