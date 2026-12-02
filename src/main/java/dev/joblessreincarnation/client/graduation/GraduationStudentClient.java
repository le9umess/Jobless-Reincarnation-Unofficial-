package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationScenePayload;
import net.minecraft.network.Connection;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.GraduationWetPayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ObjLongConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

/** Read-only client view of the owner's turn and the visible actors' cosmetic wetness. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class GraduationStudentClient {
    private static ClientLevel level;
    private static GraduationStudentPayload last;
    private static long receivedAt;
    private static final Map<UUID, Long> retired = new HashMap<>();
    private static final Map<Integer, GraduationWetPayload> wet = new HashMap<>();

    private static boolean matches(net.minecraft.resources.ResourceLocation dimension) {
        var client = Minecraft.getInstance();
        if (client.player == null || client.level == null || !client.level.dimension().location().equals(dimension))
            return false;
        if (level != client.level) {
            leaveLevel();
            level = client.level;
        }
        return true;
    }

    public static boolean isCurrentConnection(Connection source) {
        var active = Minecraft.getInstance().getConnection();
        return source.isConnected() && active != null && active.getConnection() == source;
    }

    public static void receive(GraduationStudentPayload next) {
        if (!matches(next.dimension())) return;
        long now = level.getGameTime();
        retired.values().removeIf(until -> until <= now);
        if (retired.containsKey(next.session()) || now - next.sentAt() >= GraduationScenePayload.LEASE_TICKS) return;
        boolean same = last != null && last.session().equals(next.session());
        if (last != null && (next.sentAt() < last.sentAt() || same && (next.revision() < last.revision()
                || next.revision() == last.revision() && next.sentAt() <= last.sentAt()))) return;
        if (next.phase() == GraduationStudentPayload.Phase.END) {
            retired.put(next.session(), now + GraduationScenePayload.LEASE_TICKS);
            if (!same) return;
        } else if (last != null && !same) {
            retired.put(last.session(), now + GraduationScenePayload.LEASE_TICKS);
        }
        last = next;
        receivedAt = now;
    }

    public static @Nullable GraduationStudentPayload current() {
        var client = Minecraft.getInstance();
        if (last == null || last.phase() == GraduationStudentPayload.Phase.END || client.player == null
                || client.level != level || level == null) return null;
        long now = level.getGameTime();
        long elapsed = Math.max(0, now - receivedAt);
        // A fast client clock still grants exactly the remaining time the server reported on this snapshot.
        return elapsed < GraduationScenePayload.LEASE_TICKS && now - last.sentAt() < GraduationScenePayload.LEASE_TICKS
                && elapsed < last.deadline() - last.sentAt() ? last : null;
    }

    public static void receiveWet(GraduationWetPayload status) {
        if (!matches(status.dimension()) || status.until() <= level.getGameTime()) return;
        wet.values().removeIf(entry -> entry.until() <= level.getGameTime());
        wet.merge(status.entityId(), status, (old, fresh) -> old.entityUuid().equals(fresh.entityUuid())
                && old.until() > fresh.until() ? old : fresh);
    }

    /** Zero if dry, unloaded, expired or the numeric ID has been reused. */
    public static long wetUntil(Entity actor) {
        if (level == null || actor.level() != level || level != Minecraft.getInstance().level) return 0;
        var state = wet.get(actor.getId());
        if (state == null || !actor.getUUID().equals(state.entityUuid())) return 0;
        if (state.until() <= level.getGameTime()) {
            wet.remove(actor.getId());
            return 0;
        }
        return state.until();
    }

    /** A tracking packet can reach the client before vanilla has inserted the named entity. */
    static void forEachWetActor(ClientLevel view, ObjLongConsumer<Entity> action) {
        if (view != level || wet.isEmpty()) return;
        long now = view.getGameTime();
        var marks = wet.values().iterator();
        while (marks.hasNext()) {
            var mark = marks.next();
            if (mark.until() <= now) {
                marks.remove();
                continue;
            }
            var actor = view.getEntity(mark.entityId());
            if (actor != null && mark.entityUuid().equals(actor.getUUID()))
                action.accept(actor, mark.until());
        }
    }

    @SubscribeEvent private static void entityLeft(EntityLeaveLevelEvent e) {
        if (e.getLevel() != level) return;
        var actor = e.getEntity();
        var state = wet.get(actor.getId());
        if (state != null && state.entityUuid().equals(actor.getUUID())) wet.remove(actor.getId());
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        leaveLevel();
        retired.clear();
    }
    @SubscribeEvent private static void clonePlayer(ClientPlayerNetworkEvent.Clone event) { leaveLevel(); }
    @SubscribeEvent private static void unload(LevelEvent.Unload event) { if (event.getLevel() == level) leaveLevel(); }

    private static void leaveLevel() {
        if (last != null && level != null)
            retired.put(last.session(), level.getGameTime() + GraduationScenePayload.LEASE_TICKS);
        level = null;
        last = null;
        wet.clear();
    }

    private GraduationStudentClient() {}
}
