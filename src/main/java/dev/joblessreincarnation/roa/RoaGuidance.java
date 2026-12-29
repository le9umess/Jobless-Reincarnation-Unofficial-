package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.network.RoaWaypointPayload.Kind;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** One replaceable marker per outing. Never enqueue navigation in the NPC speech queue. */
public final class RoaGuidance {
    private static final int REFRESH_TICKS = 40;
    private UUID session = UUID.randomUUID();
    private final ResourceLocation dimension;
    private final BlockPos city;
    private final Consumer<RoaWaypointPayload> send;
    private long revision;
    private long lastUpdate;
    private RoaWaypointPayload marker;

    RoaGuidance(ResourceLocation dimension, BlockPos city, Consumer<RoaWaypointPayload> send) {
        this.dimension = dimension;
        this.city = city.immutable();
        this.send = send;
    }

    public static RoaGuidance forPlayer(ServerPlayer player, BlockPos city) {
        var world = player.serverLevel();
        return new RoaGuidance(world.dimension().location(), city, payload -> {
            if (!player.hasDisconnected() && !player.isFakePlayer() && player.serverLevel() == world)
                PacketDistributor.sendToPlayer(player, payload);
        });
    }

    void show(SceneSite site, long now) {
        route(site.destination(city), RoaEvent.msg("event." + site.prompt), now);
    }

    public void route(BlockPos pos, Component label, long now) {
        if (!refresh(Kind.ROUTE, pos, now)) return;
        if (marker == null)
            marker = new RoaWaypointPayload(session, ++revision, dimension, pos, label, false);
        publish(now);
    }

    void dance(BlockPos pos, boolean first, boolean onMark, long now) {
        if (onMark) { hide(); return; }
        var kind = first ? Kind.START : Kind.STEP;
        if (!refresh(kind, pos, now)) return;
        if (marker == null)
            marker = new RoaWaypointPayload(session, ++revision, dimension, pos, Component.empty(), false, kind);
        publish(now);
    }

    private boolean refresh(Kind kind, BlockPos pos, long now) {
        if (marker != null && marker.kind() == kind && pos.equals(marker.target()))
            return now < lastUpdate || now - lastUpdate >= REFRESH_TICKS;
        marker = null;
        return true;
    }

    private void publish(long now) {
        lastUpdate = now;
        send.accept(marker);
    }

    /** A different director may already have published its new marker. The client
     * permanently retires a displaced session, even if our clear arrives later.
     * Resume with a fresh session. Normal same-outing revisions are unchanged. */
    void relinquish() {
        if (marker == null) return;
        hide();
        session = UUID.randomUUID();
    }

    public void hide() {
        if (marker == null) return;
        marker = null;
        send.accept(new RoaWaypointPayload(session, ++revision, dimension, BlockPos.ZERO, Component.empty(), true));
    }

}
