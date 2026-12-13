package dev.joblessreincarnation.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

/** The native mock is a plain Player and the NeoForge fake cannot mount. Use a real server
 * rider with a loopback channel, removing it before later tests inspect an empty world. */
public final class MountedTestPlayer extends ServerPlayer implements AutoCloseable {
    private final EmbeddedChannel channel;

    public MountedTestPlayer(ServerLevel level, Vec3 feet) {
        super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "Ride" + UUID.randomUUID().toString().substring(0, 8)),
                ClientInformation.createDefault());
        var link = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(link);
        NetworkRegistry.configureMockConnection(link);
        connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                CommonListenerCookie.createInitial(getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {}
        };
        setPos(feet);
        setNoGravity(true);
        level.addNewPlayer(this);
    }

    @Override public void close() {
        if (isPassenger()) stopRiding();
        serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
        getAdvancements().stopListening();
        channel.finishAndReleaseAll();
    }
}
