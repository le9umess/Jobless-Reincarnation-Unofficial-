package dev.joblessreincarnation.client.storm;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.FieldStormPayload;
import dev.joblessreincarnation.network.FieldStormStrikePayload;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Public visual data for local field storms. Packet handling and rendering both use the client thread. */
@EventBusSubscriber(modid = JoblessReincarnation.MOD_ID, value = Dist.CLIENT)
public final class FieldStormClientData {
    private static final int FLASH_TICKS = 8;
    private static final Map<UUID, FieldStormPayload> snapshots = new LinkedHashMap<>();
    private static final Map<UUID, Long> lastFlash = new HashMap<>();
    private static final Map<UUID, FieldStormStrikePayload> pending = new LinkedHashMap<>();
    private static ClientLevel level;
    private static long serverAtSync = Long.MIN_VALUE, localAtSync;

    private static boolean accepts(Connection source, ResourceLocation dimension) {
        var client = Minecraft.getInstance();
        var listener = client.getConnection();
        if (listener == null || listener.getConnection() != source || !source.isConnected()
                || client.player == null || client.level == null || !client.level.dimension().location().equals(dimension))
            return false;
        if (level != client.level) {
            clear();
            level = client.level;
        }
        return true;
    }

    private static void syncClock(long sentAt) {
        if (sentAt <= serverAtSync) return;
        serverAtSync = sentAt;
        localAtSync = level.getGameTime();
    }

    public static void receive(Connection source, FieldStormPayload next) {
        if (!accepts(source, next.dimension())) return;
        syncClock(next.sentAt());
        prune();
        var previous = snapshots.get(next.id());
        if (previous != null && (next.sentAt() < previous.sentAt()
                || next.sentAt() == previous.sentAt() && next.phase().ordinal() <= previous.phase().ordinal())) return;
        if (next.phase() == FieldStormPayload.Phase.END) {
            pending.remove(next.id());
            lastFlash.remove(next.id());
        }
        // Keep a range-exit END until expiry. A newer entry snapshot may make this same storm visible again.
        if (serverTick() - next.startTick() < FieldStormPayload.LIFETIME_TICKS) snapshots.put(next.id(), next);
    }

    public static void receive(Connection source, FieldStormStrikePayload strike) {
        if (!accepts(source, strike.dimension())) return;
        var storm = snapshots.get(strike.id());
        if (storm == null || storm.phase() != FieldStormPayload.Phase.RAIN
                || strike.tick() < storm.sentAt() || strike.tick() <= lastFlash.getOrDefault(strike.id(), Long.MIN_VALUE)
                || serverTick() - strike.tick() >= FLASH_TICKS) return;
        syncClock(strike.tick());
        lastFlash.put(strike.id(), strike.tick());
        pending.put(strike.id(), strike);
    }

    /** Estimated server game time at the most recent local tick; add the render partial tick for interpolation. */
    public static long serverTick() {
        if (level == null || serverAtSync == Long.MIN_VALUE || level != Minecraft.getInstance().level) return 0;
        return serverAtSync + Math.max(0, level.getGameTime() - localAtSync);
    }

    private static void prune() {
        if (Minecraft.getInstance().level != level || Minecraft.getInstance().player == null) {
            clear();
            return;
        }
        long now = serverTick();
        snapshots.values().removeIf(storm -> now - storm.startTick() >= FieldStormPayload.LIFETIME_TICKS);
        lastFlash.keySet().retainAll(snapshots.keySet());
        pending.values().removeIf(strike -> !snapshots.containsKey(strike.id()) || now - strike.tick() >= FLASH_TICKS);
    }

    public static List<FieldStormPayload> active() {
        prune();
        return snapshots.values().stream().filter(storm -> storm.phase() != FieldStormPayload.Phase.END).toList();
    }

    /** Fresh strikes visible to this client. Each event is delivered to the renderer at most once. */
    public static List<FieldStormStrikePayload> drainStrikes() {
        prune();
        var result = List.copyOf(pending.values());
        pending.clear();
        return result;
    }

    private static void clear() {
        snapshots.clear();
        pending.clear();
        lastFlash.clear();
        level = null;
        serverAtSync = Long.MIN_VALUE;
    }

    @SubscribeEvent private static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }
    @SubscribeEvent private static void respawn(ClientPlayerNetworkEvent.Clone event) { clear(); }
    @SubscribeEvent private static void unload(LevelEvent.Unload event) { if (event.getLevel() == level) clear(); }

    private FieldStormClientData() {}
}
