package dev.joblessreincarnation.client.epic;

import dev.joblessreincarnation.roa.BoreasHost;
import dev.joblessreincarnation.roa.MigurdActor;
import dev.joblessreincarnation.roa.RikarisuGuard;
import dev.joblessreincarnation.roa.RoaActor;
import dev.joblessreincarnation.roa.RuijerdActor;
import java.util.function.Function;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.PathfinderMob;
import yesman.epicfight.client.renderer.entity.NoopLivingEntityRenderer;

/** The Epic Fight entry point publishes the living pre-render event used by V02NpcRenderer. */
public final class RoaBaseRenderer<T extends PathfinderMob> extends NoopLivingEntityRenderer<T> {
    private final Function<T, ResourceLocation> texture;

    private RoaBaseRenderer(EntityRendererProvider.Context context, Function<T, ResourceLocation> texture) {
        super(context, .38F);
        this.texture = texture;
    }

    public static RoaBaseRenderer<RoaActor> actor(EntityRendererProvider.Context context) {
        return new RoaBaseRenderer<>(context, V02NpcRenderer::roaTexture);
    }

    public static RoaBaseRenderer<RuijerdActor> ruijerd(EntityRendererProvider.Context context) {
        return new RoaBaseRenderer<>(context, entity -> V02NpcRenderer.RUIJERD.texture());
    }

    public static RoaBaseRenderer<MigurdActor> migurd(EntityRendererProvider.Context context) {
        return new RoaBaseRenderer<>(context, actor -> V02NpcRenderer.migurd(actor).texture());
    }

    public static RoaBaseRenderer<RikarisuGuard> guard(EntityRendererProvider.Context context) {
        return new RoaBaseRenderer<>(context, guard -> (guard.snake()
                ? V02NpcRenderer.RIKARISU_GUARD_SNAKE : V02NpcRenderer.RIKARISU_GUARD_BOAR).texture());
    }

    public static RoaBaseRenderer<BoreasHost> host(EntityRendererProvider.Context context) {
        return new RoaBaseRenderer<>(context, V02NpcRenderer::hostTexture);
    }

    @Override public ResourceLocation getTextureLocation(T entity) {
        return texture.apply(entity);
    }
}
