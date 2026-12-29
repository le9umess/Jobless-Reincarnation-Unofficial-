package dev.joblessreincarnation.worldgen.demon.wood;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** A survival actor for server-side item interactions, outside the online player list. */
final class DemonWoodTestPlayer extends ServerPlayer implements AutoCloseable {
    DemonWoodTestPlayer(ServerLevel level) {
        super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "DemonWoodQA"), ClientInformation.createDefault());
        var cookie = CommonListenerCookie.createInitial(getGameProfile(), false);
        connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
    }

    @Override
    public BlockPos adjustSpawnLocation(ServerLevel level, BlockPos pos) {
        return pos;
    }

    @Override
    public void close() {
        stopRiding();
        getAdvancements().stopListening();
    }
}
