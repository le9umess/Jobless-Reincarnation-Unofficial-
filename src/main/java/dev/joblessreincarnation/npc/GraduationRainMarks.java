package dev.joblessreincarnation.npc;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationWetPayload;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Transient water droplets after the examination. They do not modify gameplay wetness. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
final class GraduationRainMarks {
    private static final Map<ServerLevel, Map<UUID, Long>> UNTIL = new IdentityHashMap<>();

    static void finishRain(ServerLevel w, Vec3 centre, BlockPos shelterGround, ServerPlayer student, RoxyTutorEntity tutor) {
        mark(w, tutor);
        mark(w, student);
        Vec3 dome = Vec3.atBottomCenterOf(shelterGround.above());
        for (ServerPlayer viewer : w.players()) {
            Vec3 inside = viewer.position().subtract(dome);
            boolean sheltered = inside.y >= 0 && inside.y < 3 && inside.horizontalDistanceSqr() <= 9;
            if (viewer != student && viewer.isAlive() && !viewer.isSpectator() && !sheltered && w.canSeeSky(viewer.blockPosition())
                    && viewer.position().subtract(centre).horizontalDistanceSqr()
                    <= GraduationScenePayload.RAIN_RADIUS * GraduationScenePayload.RAIN_RADIUS)
                mark(w, viewer);
        }
    }

    private static void mark(ServerLevel w, Entity actor) {
        long until = w.getGameTime() + 1200 + w.random.nextInt(1201);
        until = UNTIL.computeIfAbsent(w, unused -> new HashMap<>()).merge(actor.getUUID(), until, Math::max);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(actor, packet(w, actor, until));
    }

    private static GraduationWetPayload packet(ServerLevel w, Entity actor, long until) {
        return new GraduationWetPayload(w.dimension().location(), actor.getId(), actor.getUUID(), until);
    }

    @SubscribeEvent private static void tracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget().level() instanceof ServerLevel w)) return;
        var marks = UNTIL.get(w);
        if (marks == null) return;
        Long until = marks.get(event.getTarget().getUUID());
        if (until != null && until > w.getGameTime())
            PacketDistributor.sendToPlayer(viewer, packet(w, event.getTarget(), until));
    }

    @SubscribeEvent private static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel w) || w.getGameTime() % 40 != 0) return;
        var marks = UNTIL.get(w);
        if (marks == null) return;
        marks.values().removeIf(until -> until <= w.getGameTime());
        if (marks.isEmpty()) UNTIL.remove(w);
    }

    @SubscribeEvent private static void left(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel w && UNTIL.containsKey(w)) UNTIL.get(w).remove(event.getEntity().getUUID());
    }

    @SubscribeEvent private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel world) UNTIL.remove(world);
    }
    private GraduationRainMarks() {}
}
