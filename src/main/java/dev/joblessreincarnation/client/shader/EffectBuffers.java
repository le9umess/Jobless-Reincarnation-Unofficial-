package dev.joblessreincarnation.client.shader;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import org.jetbrains.annotations.Nullable;

/**
 * The buffer for effects drawn from a level stage event. While Iris is installed, with or without a pack on, the game's own
 * {@code renderBuffers().bufferSource()} keeps everything until a later point of its choosing and ignores
 * {@code endBatch(type)}; a sky drawn through it lands on top of the terrain. This one draws when it is told to.
 */
public final class EffectBuffers {
    private static @Nullable MultiBufferSource.BufferSource immediate;

    /** Shared by every effect, so end each batch before returning. Render thread only; lives as long as the game. */
    public static MultiBufferSource.BufferSource immediate() {
        RenderSystem.assertOnRenderThread();
        if (immediate == null) immediate = MultiBufferSource.immediate(new ByteBufferBuilder(256 * 1024));
        return immediate;
    }

    private EffectBuffers() {}
}
