package dev.joblessreincarnation.worldgen.region;

import java.util.Random;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** The caller supplies its stable region key and world-bound noise. Each named purpose gets a
 * fresh deterministic stream; registering or evaluating a different region consumes nothing here. */
public record RegionSeed(long value) {
    public static RegionSeed sample(ResourceLocation region,NormalNoise noise) {
        long a=Double.doubleToLongBits(noise.getValue(37.25,13,-71.5));
        long b=Double.doubleToLongBits(noise.getValue(-193.75,29,83.125));
        var key=RandomSupport.seedFromHashOf(region.toString()).xor(a,b).mixed();
        return new RegionSeed(key.seedLo()^Long.rotateLeft(key.seedHi(),27));
    }
    public Random stream(String purpose) {
        var key=RandomSupport.seedFromHashOf(purpose).xor(value,~value).mixed();
        return new Random(key.seedLo()^key.seedHi());
    }
}
