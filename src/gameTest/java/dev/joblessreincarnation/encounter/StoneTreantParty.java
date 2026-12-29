package dev.joblessreincarnation.encounter;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Use in one try-with-resources block on the GameTest server tick. */
public final class StoneTreantParty implements AutoCloseable {
    private final ServerLevel level;
    private final MinecraftServer server;
    private final int tick;
    private final Field spawnImmunity;
    private final List<ServerPlayer> online;
    private final Map<UUID, ServerPlayer> byId;
    private final Map<UUID, ServerStatsCounter> stats;
    private final Map<UUID, PlayerAdvancements> advancements;
    private final List<Actor> actors = new ArrayList<>();
    private boolean closed;

    public StoneTreantParty(GameTestHelper h) throws ReflectiveOperationException {
        level = h.getLevel();
        server = level.getServer();
        requireTestThread();
        tick = server.getTickCount();
        PlayerList list = server.getPlayerList();
        online = readPlayerListField(list, "players");
        byId = readPlayerListField(list, "playersByUUID");
        stats = readPlayerListField(list, "stats");
        advancements = readPlayerListField(list, "advancements");
        spawnImmunity = ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
        spawnImmunity.setAccessible(true);
    }

    public ServerPlayer add(Vec3 absolute) throws ReflectiveOperationException {
        requireOpen();
        if (!Double.isFinite(absolute.x) || !Double.isFinite(absolute.y) || !Double.isFinite(absolute.z)) {
            throw new IllegalArgumentException("Expected finite absolute coordinates");
        }
        BlockPos feet = BlockPos.containing(absolute);
        if (!level.isInWorldBounds(feet) || level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4) == null) {
            throw new IllegalArgumentException("Actor feet must be in a loaded test chunk: " + feet);
        }

        UUID id = UUID.randomUUID();
        String name = "Treant" + id.toString().substring(0, 8);
        if (byId.containsKey(id) || stats.containsKey(id) || advancements.containsKey(id)
                || level.getEntity(id) != null || server.getPlayerList().getPlayerByName(name) != null) {
            throw new IllegalStateException("Actor identity is already in use");
        }

        // The ServerPlayer constructor can create advancement and stat entries before returning.
        Actor actor = new Actor(id);
        actors.add(actor);
        try {
            GameProfile profile = new GameProfile(id, name);
            ServerPlayer player = actor.player = new TestPlayer(profile);
            Connection link = new Connection(PacketFlow.SERVERBOUND);
            actor.channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            player.connection = new ServerGamePacketListenerImpl(server, link, player, CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };

            spawnImmunity.setInt(player, 0);
            player.moveTo(absolute);
            player.setOnGround(true);
            if (byId.putIfAbsent(id, player) != null) throw new IllegalStateException("Actor UUID was claimed");
            online.add(player);
            level.addNewPlayer(player);

            if (server.getPlayerList().getPlayer(id) != player || level.getEntity(id) != player
                    || !level.players().contains(player) || !player.connection.isAcceptingMessages()
                    || !player.isAlive() || player.isFakePlayer() || player.getAbilities().invulnerable
                    || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
                throw new IllegalStateException("Expected a live, registered survival actor with an open test connection");
            }
            return player;
        } catch (ReflectiveOperationException | RuntimeException | Error failure) {
            try {
                remove(actor);
                actors.removeLast();
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    @Override public void close() {
        requireTestThread();
        if (closed) return;
        closed = true;
        IllegalStateException failure = server.getTickCount() == tick ? null
                : new IllegalStateException("Stone Treant actors must be released in their creation tick");
        for (Actor actor : actors.reversed()) {
            try {
                remove(actor);
            } catch (RuntimeException | Error cleanupFailure) {
                if (failure == null) failure = new IllegalStateException("Stone Treant actor cleanup failed");
                failure.addSuppressed(cleanupFailure);
            }
        }
        actors.clear();
        if (failure != null) throw failure;
    }

    private void remove(Actor actor) {
        ServerPlayer player = actor.player;
        try {
            if (player != null && !player.isRemoved()) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
        } finally {
            try {
                if (player != null) {
                    online.removeIf(p -> p == player);
                    if (byId.get(actor.id) == player) byId.remove(actor.id);
                }
                stats.remove(actor.id);
                PlayerAdvancements reader = advancements.remove(actor.id);
                if (reader != null) reader.stopListening();
            } finally {
                // This channel never enters the server's connection list or runs a login.
                if (actor.channel != null) actor.channel.finishAndReleaseAll();
            }
        }
    }

    private void requireOpen() {
        requireTestThread();
        if (closed || server.getTickCount() != tick) {
            throw new IllegalStateException("Stone Treant actors are scoped to their creation tick");
        }
    }

    private void requireTestThread() {
        if (!(server instanceof GameTestServer) || !server.isSameThread()) {
            throw new IllegalStateException("Stone Treant actors require the GameTest server thread");
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T readPlayerListField(PlayerList list, String name) throws ReflectiveOperationException {
        Field field = PlayerList.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(list);
    }

    private static final class Actor {
        private final UUID id;
        private ServerPlayer player;
        private EmbeddedChannel channel;

        private Actor(UUID id) {
            this.id = id;
        }
    }

    private final class TestPlayer extends ServerPlayer {
        private TestPlayer(GameProfile profile) {
            super(StoneTreantParty.this.server, StoneTreantParty.this.level, profile, ClientInformation.createDefault());
        }

        @Override public BlockPos adjustSpawnLocation(ServerLevel world, BlockPos pos) {
            return pos;
        }

        @Override public boolean hurt(DamageSource source, float amount) {
            requireOpen();
            // A same-tick extra hit must be observable through the ordinary damage path.
            invulnerableTime = 0;
            try {
                return super.hurt(source, amount);
            } finally {
                invulnerableTime = 0;
            }
        }
    }
}
