package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Small drops from whoever the examination storm soaked, until the server's time for them runs out. Looks only. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class GraduationDrips {
    private static final int RANGE = 32;
    /** Over the last twenty seconds a drying body drips half as often. */
    private static final int DRYING_TICKS = 400;

    /** Ticks between two drops from one body. */
    private static int period(ParticleStatus particles) {
        return switch (particles) {
            case ALL -> 3;
            case DECREASED -> 6;
            case MINIMAL -> 15;
        };
    }

    @SubscribeEvent
    private static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null || client.player == null || client.isPaused()) return;
        int period = period(client.options.particles().get());
        long now = level.getGameTime();
        GraduationStudentClient.forEachWetActor(level, (actor, until) -> {
            if (actor.isInvisible() || actor.isSpectator()) return;
            int every = until - now < DRYING_TICKS ? period * 2 : period;
            // Staggered by entity, so people standing together do not drip in step.
            if (Math.floorMod(now + actor.getId() * 7L, every) == 0
                    && actor.distanceToSqr(client.gameRenderer.getMainCamera().getPosition()) <= RANGE * RANGE)
                drip(client, level, actor);
        });
    }

    private static void drip(Minecraft client, ClientLevel level, Entity actor) {
        var random = level.random;
        // In first person your own drops start well below the eyes, out of the way of the view.
        boolean ownEyes = actor == client.getCameraEntity() && client.options.getCameraType().isFirstPerson();
        double low = ownEyes ? 0.2 : 0.3, high = ownEyes ? 0.55 : 0.9;
        double angle = random.nextDouble() * Math.PI * 2;
        double radius = actor.getBbWidth() * (0.45 + random.nextDouble() * 0.15);
        // Forced, so minimal particles still shows a few; the range and rate are already limited here.
        level.addParticle(ParticleTypes.FALLING_WATER, true,
                actor.getX() + Math.cos(angle) * radius,
                actor.getY() + actor.getBbHeight() * (low + random.nextDouble() * (high - low)),
                actor.getZ() + Math.sin(angle) * radius, 0, 0, 0);
    }

    private GraduationDrips() {}
}
