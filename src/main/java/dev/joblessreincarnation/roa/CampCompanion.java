package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.roa.lesson.RoaLessons;
import dev.joblessreincarnation.worldgen.demon.DemonWorlds;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.terrain.IslandTerrain;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * A single camp slot shared by the party. A reservation belongs to a connection
 * and a specific actor instance. Losing either releases it without loading any
 * distant chunks, reconstructing a former estate resident, or awarding progress.
 */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID)
public final class CampCompanion {
    private static final Map<ServerLevel,Session> ACTIVE = new IdentityHashMap<>();
    private record Start(Session lease, Runnable action) {}
    private static final Map<ServerLevel, Start> WAITING = new IdentityHashMap<>();
    private static final int IDLE = 20 * 45;
    private CampCompanion() {}

    record Session(UUID world, UUID party, ServerPlayer player, ServerGamePacketListenerImpl connection,
                   RoaActor actor, BlockPos centre, long since) {
        boolean current(ServerLevel level) {
            return player.serverLevel() == level && player.connection == connection && !player.hasDisconnected()
                    && !player.isRemoved() && player.isAlive() && !player.isSpectator() && !player.isPassenger()
                    && level.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                    && actor.isAlive() && !actor.isRemoved() && actor.level() == level && !actor.inCoach()
                    && level.getEntity(actor.getUUID()) == actor && actor.isEris()
                    && DemonWorlds.identity(level).filter(world::equals).isPresent()
                    && centre.closerToCenterThan(player.position(),24)
                    && centre.closerToCenterThan(actor.position(),20);
        }
    }

    public static BlockPos centre(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        var atlas = DemonWorlds.active(level.getChunkSource().randomState());
        if (level.dimension() != Level.OVERWORLD || atlas == null || !VoyageEstate.departed(level))
            throw new IllegalStateException("No available camp");
        var at = atlas.marks().getFirst();
        int ground = new IslandTerrain(atlas,atlas.main()).sample(at.x(),at.z()).ground();
        return new BlockPos(at.x(),ground+1,at.z());
    }

    static UUID identity(UUID world) {
        return UUID.nameUUIDFromBytes(("jobless_reincarnation:travel_party/v1/"+world+"/companion")
                .getBytes(StandardCharsets.UTF_8));
    }

    static @Nullable BlockPos companionSpot(ServerLevel level, RoaActor actor, BlockPos centre) {
        // This entire 5x5 search stays in the lesson square and off all three landing spots.
        return SceneSite.safeSpot(level, actor, centre.offset(2, 0, 3), 2);
    }

    public static @Nullable RoaActor reserve(ServerPlayer p) {
        var level = p.serverLevel();
        if (!level.getServer().isSameThread() || !VoyageService.atCampReady(p)) return null;
        UUID world = DemonWorlds.identity(level).orElse(null);
        if (world == null) return null;
        var old = ACTIVE.get(level);
        if (old != null) {
            if (old.current(level)) return old.player == p ? old.actor : null;
            remove(level,old);
        }
        var centre = centre(p);
        var companion = FirstFire.borrowForLesson(p);
        if (companion == null) return null;
        var session = new Session(world,UUID.randomUUID(),p,p.connection,companion,centre,level.getGameTime());
        ACTIVE.put(level,session);
        if (!session.current(level)) {
            remove(level,session);
            return null;
        }
        return companion;
    }

    public static boolean held(ServerPlayer p, @Nullable RoaActor actor) {
        var level = p.serverLevel();
        var session = ACTIVE.get(level);
        return session != null && session.player == p && session.actor == actor && session.current(level);
    }

    static boolean teaching(ServerLevel level) { return ACTIVE.containsKey(level); }

    /** A stale reservation can block reuse until cleanup, but cannot identify a live learner. */
    static @Nullable ServerPlayer learner(ServerLevel level, RoaActor actor) {
        var session = ACTIVE.get(level);
        if (session == null || session.actor != actor || !session.current(level)) return null;
        var p = session.player;
        return session.connection.player == p && session.connection.isAcceptingMessages()
                && level.getEntity(p.getUUID()) == p && !p.isFakePlayer() ? p : null;
    }

    public static boolean occupied(ServerPlayer p) {
        var session = ACTIVE.get(p.serverLevel());
        return session != null && session.player == p && session.current(p.serverLevel()) || FirstFire.engaged(p);
    }

    /** Bind the release to the exact lesson, even if another lease later uses the same actor. */
    public static Runnable releaseAction(ServerPlayer p, RoaActor actor) {
        var level = p.serverLevel();
        var session = ACTIVE.get(level);
        return () -> {
            if (session != null && session.player == p && session.actor == actor) remove(level, session);
        };
    }

    /** Defer the lesson until the personal menu has closed and the full wake pose has finished. */
    public static void whenStanding(ServerPlayer p, RoaActor actor, Runnable action) {
        var level = p.serverLevel();
        var session = ACTIVE.get(level);
        if (session != null && session.player == p && session.actor == actor && session.current(level))
            WAITING.putIfAbsent(level, new Start(session, action));
    }

    private static void remove(ServerLevel level,Session session) {
        if (!ACTIVE.remove(level,session)) return;
        WAITING.remove(level);
        var actor = session.actor;
        if (!actor.isRemoved() && actor.level() == level && actor.getUUID().equals(identity(session.world))
                && actor.isEris() && !actor.inCoach()) FirstFire.endLesson(level, actor);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        var level = e.getServer().overworld();
        var session = ACTIVE.get(level);
        if (session == null) return;
        long elapsed = level.getGameTime() - session.since;
        if (!session.current(level) || elapsed < 0 || elapsed > IDLE && !RoaLessons.busy(session.actor)
                && !dev.joblessreincarnation.npc.NpcDialogues.reading(session.player)) {
            remove(level, session);
            return;
        }
        var start = WAITING.get(level);
        if (start == null || start.lease != session || elapsed == 0) return;
        if (session.actor.campPose().transitioning() && elapsed < CampPose.BLEND_TICKS + 4) return;
        WAITING.remove(level, start);
        if (FirstFire.moveToLesson(session.player, session.actor)) start.action.run();
        else remove(level, session);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var level = p.serverLevel().getServer().overworld();
        var session = ACTIVE.get(level);
        if (session != null && session.player == p) remove(level,session);
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent e) {
        var level = e.getServer().overworld();
        var session = ACTIVE.get(level);
        if (session != null) remove(level,session);
    }
}
