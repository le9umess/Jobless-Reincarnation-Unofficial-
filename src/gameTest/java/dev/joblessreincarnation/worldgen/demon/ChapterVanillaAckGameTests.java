package dev.joblessreincarnation.worldgen.demon;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Recovery;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.Kind;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.Proof;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.TeleportState;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** The native packet handler and its transformed ACK mixin run without a socket, world admission, or a live party. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterVanillaAckGameTests {
    private static final String RECOVERY = "message.jobless_reincarnation.voyage.recovery";
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty", batch = "chapterVanillaAck03")
    public static void chapterArrivalFramesTheHearthWithoutMovingAnySeat(GameTestHelper h) {
        var centre = new BlockPos(7598, 75, -2952);
        var fire = centre.north(3).getBottomCenter();
        for (var site : List.of(centre, centre.east(3), centre.west(3), centre.south(7))) {
            var feet = site.getBottomCenter();
            var shot = ChapterTransit.arrivalView(centre, feet);
            h.assertValueEqual(shot.feet(), feet, "Keep the assigned seat");
            h.assertValueEqual(VoyagePass.Place.parse(shot.save()), shot, "Save precisely the same arrival");
            var ray = Vec3.directionFromRotation(shot.pitch(), shot.yaw());
            var eyes = feet.add(0, 1.62, 0);
            var look = fire.add(0, .70, 0);
            h.assertTrue(eyes.add(ray.scale(eyes.distanceTo(look))).distanceTo(look) < .001,
                    "Look at the fire from every lane");
            if (site.equals(centre)) h.assertTrue(Math.abs(shot.pitch() - 17) < .1, "First view tilt");
            else h.assertTrue(shot.pitch() > 0 && shot.pitch() < 17, "Less tilt in a distant lane");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVanillaAck03")
    public static void aSameTickAckUsesTheNewPositionButIsStillRequired(GameTestHelper h) throws ReflectiveOperationException {
        var from = spot(h, 2, 2, 2, 91, 0);
        var end = from.feet().add(7431, 1, -2373);
        try (var p = new Probe(h.getLevel(), UUID.randomUUID(), from); var wire = p.attach()) {
            p.connection.resetPosition();
            for (var where : List.of(end, from.feet())) {
                int old = wire.state().jr$chapterTeleportId();
                int sent = wire.positions.size();
                VoyageService.moveInLevel(p, where, 90, 0);
                int id = wire.state().jr$chapterTeleportId();
                h.assertTrue(id != old && wire.positions.size() == sent + 1 && wire.state().jr$chapterPending(),
                        "Exactly one native teleport, still pending");
                wire.accept(old);
                h.assertTrue(wire.state().jr$chapterPending(), "Reset does not acknowledge a stale ID");
                wire.accept(id);
                h.assertFalse(wire.state().jr$chapterPending(), "Current ID accepted by vanilla");
                for (var key : List.of("firstGood", "lastGood")) {
                    var expected = new Vec3(
                            PendingReturn.field(ServerGamePacketListenerImpl.class, key + "X").getDouble(p.connection),
                            PendingReturn.field(ServerGamePacketListenerImpl.class, key + "Y").getDouble(p.connection),
                            PendingReturn.field(ServerGamePacketListenerImpl.class, key + "Z").getDouble(p.connection));
                    h.assertValueEqual(expected, where, "Same tick position baseline " + key);
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVanillaAck03")
    public static void nativeAckConsumesOnlyItsCurrentReturnOperation(GameTestHelper h) throws ReflectiveOperationException {
        var level = h.getLevel();
        var field = spot(h, 2, 2, 2, 91, 0);
        var obsolete = spot(h, 3, 2, 2, 91, 0);
        var home = spot(h, 4, 2, 2, 91, 0);
        var shared = DemonWorlds.snapshot(level);
        try (var player = new Probe(level, UUID.randomUUID(), field); var link = player.attach()) {
            var sealed = sealedSnapshot();
            var intent = returnIntent(sealed, player, field, home);
            var data = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
            var store = new ChapterOrigin.Store(data, sealed, player.getUUID());
            var journal = new ChapterReturnService.Journal(store);
            h.assertTrue(Files.notExists(store.file(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(journal.file(intent), LinkOption.NOFOLLOW_LINKS),
                    "The unregistered probe starts without a durable origin or return proof");
            int staleId = link.teleport(obsolete).getId();
            int id = link.teleport(home).getId();
            h.assertTrue(id != staleId && !player.isFakePlayer() && link.state().jr$chapterPending(),
                    "Each native position packet opens a separate handshake");
            try (var returnTrip = new PendingReturn(player, intent, id)) {
                returnTrip.assertArmed(h);
                link.accept(staleId);
                h.assertTrue(link.state().jr$chapterPending() && link.state().jr$chapterTeleportId() == id,
                        "Vanilla leaves the current position pending after the previous id");
                h.assertTrue(ChapterReturnService.busy(player) && link.recoveryCount() == 0,
                        "The old ACK did not reach the return operation");
                link.accept(id);
                h.assertTrue(!link.state().jr$chapterPending() && link.state().jr$chapterTeleportId() == id && home.matches(player),
                        "Only the current id receives the native position confirmation");
                h.assertTrue(!ChapterReturnService.busy(player) && link.recoveryCount() == 1,
                        "The ACK mixin reached and consumed the exact return, which failed closed without a live plan");
                h.assertTrue(intent.classify(Spot.of(player)) == Recovery.AT_DESTINATION
                        && Files.notExists(store.file(), LinkOption.NOFOLLOW_LINKS)
                        && Files.notExists(journal.file(intent), LinkOption.NOFOLLOW_LINKS),
                        "An unregistered player in the right location does not get a durable HOME receipt");
            }
        }
        h.assertTrue(DemonWorlds.snapshot(level) == shared, "No change to the shared level admission");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVanillaAck03")
    public static void anOldLiveListenerCannotSettleTheReplacementListenersReturn(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var field = spot(h, 2, 2, 2, 91, 0);
        var oldTarget = spot(h, 3, 2, 2, 91, 0);
        var home = spot(h, 4, 2, 2, 91, 0);
        try (var player = new Probe(level, UUID.randomUUID(), field);
                var old = player.attach(); var replacement = player.attach()) {
            old.select();
            int oldId = old.teleport(oldTarget).getId();
            replacement.select();
            int newId = replacement.teleport(home).getId();
            h.assertValueEqual(newId, oldId, "Vanilla numbers are scoped to a listener, so a collision is possible");

            // Construct the narrow observation window after the replacement vanilla handler has cleared its id.
            // The owner guard, rather than a still-pending flag or mismatched number, must block the retired listener.
            old.select();
            replacement.accept(newId);
            replacement.select();
            h.assertTrue(!replacement.state().jr$chapterPending() && old.state().jr$chapterPending(),
                    "Replacement is already clear; the old listener is still waiting for the colliding id");

            var intent = returnIntent(sealedSnapshot(), player, field, home);
            try (var returnTrip = new PendingReturn(player, intent, newId)) {
                returnTrip.assertArmed(h);
                old.accept(oldId);
                h.assertTrue(!old.state().jr$chapterPending(), "The retired listener actually reached vanilla's accepted field write");
                h.assertTrue(ChapterReturnService.busy(player) && replacement.recoveryCount() == 0,
                        "An accepted ACK from a detached listener must not settle the current connection");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVanillaAck03")
    public static void disconnectedAckCannotConsumeASameAccountReconnect(GameTestHelper h)
            throws ReflectiveOperationException {
        var level = h.getLevel();
        var field = spot(h, 2, 2, 2, 91, 0);
        var home = spot(h, 4, 2, 2, 91, 0);
        var uuid = UUID.randomUUID();
        try (var departed = new Probe(level, uuid, field); var old = departed.attach()) {
            var intent = returnIntent(sealedSnapshot(), departed, field, home);
            int retiredId = old.teleport(home).getId();
            try (var interrupted = new PendingReturn(departed, intent, retiredId)) {
                interrupted.assertArmed(h);
                ChapterReturnService.logout(new PlayerEvent.PlayerLoggedOutEvent(departed));
                old.disconnectWire();
                h.assertTrue(!old.listener.isAcceptingMessages() && !ChapterReturnService.busy(departed),
                        "Logout removes only its live return operation");
            }
            try (var returning = new Probe(level, uuid, field); var fresh = returning.attach()) {
                int newId = fresh.teleport(home).getId();
                h.assertValueEqual(newId, retiredId, "Same account, same vanilla id, new connection and player object");
                try (var resumed = new PendingReturn(returning, intent, newId)) {
                    resumed.assertArmed(h);
                    old.accept(retiredId);
                    h.assertTrue(fresh.state().jr$chapterPending() && ChapterReturnService.busy(returning)
                            && old.recoveryCount() == 0 && fresh.recoveryCount() == 0,
                            "Even an already decoded packet on the closed listener can't complete the new return");
                    fresh.accept(newId);
                    h.assertTrue(!fresh.state().jr$chapterPending() && !ChapterReturnService.busy(returning)
                            && fresh.recoveryCount() == 1, "Only the reconnect's own ACK reaches its return operation");
                }
            }
        }
        h.succeed();
    }

    private static Spot spot(GameTestHelper h, int x, int y, int z, float yaw, float pitch) {
        return new Spot(h.getLevel().dimension(), h.absolutePos(new BlockPos(x, y, z)).getBottomCenter(), yaw, pitch);
    }

    private static DemonLedger.Snapshot sealedSnapshot() {
        var id = new DemonLedger.Identity(UUID.randomUUID(), SEED, UUID.randomUUID(), 1, 33L,
                new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
        var saved = new DemonLedger.Snapshot(id, new DemonAtlas(SEED), null).save();
        return DemonLedger.parse(saved, id);
    }

    private static ChapterOrigin returnIntent(DemonLedger.Snapshot sealed, Probe p, Spot field, Spot home) {
        if (sealed.open()) throw new AssertionError("The isolated record must be SEALED");
        return new ChapterOrigin(sealed.identity().world(), UUID.randomUUID(), p.getUUID(), Stage.RETURNING,
                home, home, field, field, home);
    }

    /** A constructed ServerPlayer, deliberately not enrolled in the live PlayerList or saved to the world. */
    private static final class Probe extends ServerPlayer implements AutoCloseable {
        Probe(ServerLevel level, UUID uuid, Spot start) {
            super(level.getServer(), level, new GameProfile(uuid, "ChapterAck" + uuid.toString().substring(0, 6)),
                    ClientInformation.createDefault());
            var at = start.feet();
            absMoveTo(at.x, at.y, at.z, start.yaw(), start.pitch());
        }

        PlayLink attach() { return new PlayLink(this); }

        @Override public void close() {
            ChapterReturnService.logout(new PlayerEvent.PlayerLoggedOutEvent(this));
            getAdvancements().stopListening();
        }
    }

    private static final class PlayLink implements AutoCloseable {
        private final Probe player;
        private final EmbeddedChannel wire;
        private final ServerGamePacketListenerImpl listener;
        private final List<ClientboundPlayerPositionPacket> positions = new ArrayList<>();
        private int recovery;

        PlayLink(Probe player) {
            this.player = player;
            var transport = new Connection(PacketFlow.SERVERBOUND);
            wire = new EmbeddedChannel(transport);
            NetworkRegistry.configureMockConnection(transport);
            var server = player.serverLevel().getServer();
            listener = new ServerGamePacketListenerImpl(server, transport, player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            select();
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundPlayerPositionPacket position) positions.add(position);
            if (packet instanceof ClientboundSystemChatPacket chat
                    && chat.content().getContents() instanceof TranslatableContents contents
                    && RECOVERY.equals(contents.getKey())) recovery++;
        }

        void select() { player.connection = listener; }
        int recoveryCount() { return recovery; }

        TeleportState state() {
            if (!(listener instanceof TeleportState state))
                throw new AssertionError("TravelAckMixin is missing on the vanilla listener");
            return state;
        }

        ClientboundPlayerPositionPacket teleport(Spot to) {
            if (player.connection != listener || !listener.isAcceptingMessages())
                throw new AssertionError("The wire must own this outbound packet");
            var p = to.feet();
            int before = positions.size();
            listener.teleport(p.x, p.y, p.z, to.yaw(), to.pitch());
            if (positions.size() != before + 1)
                throw new AssertionError("Expected exactly one native position packet");
            var sent = positions.getLast();
            if (sent.getId() != state().jr$chapterTeleportId())
                throw new AssertionError("The mixin must expose the id observed on the wire");
            return sent;
        }

        void accept(int id) {
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                var codec = ServerboundAcceptTeleportationPacket.STREAM_CODEC;
                codec.encode(buffer, new ServerboundAcceptTeleportationPacket(id));
                var packet = codec.decode(buffer);
                if (buffer.isReadable()) throw new AssertionError("Unexpected native ACK fields");
                packet.handle(listener);
            } finally {
                buffer.release();
            }
        }

        void disconnectWire() {
            wire.close();
            wire.runPendingTasks();
            if (wire.isOpen()) throw new AssertionError("Embedded play wire did not close");
        }

        @Override public void close() { wire.finishAndReleaseAll(); }
    }

    /**
     * Arms only the in-memory return slot of the test UUID. A null plan deliberately takes the
     * real service's recovery path after correct dispatch, before any level file access.
     */
    private static final class PendingReturn implements AutoCloseable {
        private final Probe player;
        private final Map<ServerPlayer, Object> trips;
        private final Object trip;

        PendingReturn(Probe player, ChapterOrigin intent, int id) throws ReflectiveOperationException {
            this.player = player;
            trips = trips();
            var type = Class.forName(ChapterReturnService.class.getName() + "$Trip");
            var create = type.getDeclaredConstructor(ServerPlayer.class, ChapterOrigin.class, Proof.class, VoyagePass.class);
            create.setAccessible(true);
            var op = UUID.randomUUID();
            trip = create.newInstance(player, intent, new Proof(Kind.ROLLBACK, op, null, null, null), null);
            field(type, "sent").set(trip, new Proof(Kind.ROLLBACK, op, null, intent.from(), intent.target()));
            field(type, "teleportId").setInt(trip, id);
            field(type, "deadline").setLong(trip, player.serverLevel().getServer().getTickCount() + 100L);
            if (trips.putIfAbsent(player, trip) != null)
                throw new AssertionError("A native ACK probe cannot replace a real return");
        }

        void assertArmed(GameTestHelper h) {
            h.assertTrue(ChapterReturnService.busy(player), "The fixture owns a scoped, in-memory return operation");
        }

        @SuppressWarnings("unchecked")
        private static Map<ServerPlayer, Object> trips() throws ReflectiveOperationException {
            return (Map<ServerPlayer, Object>) field(ChapterReturnService.class, "TRIPS").get(null);
        }

        private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        @Override public void close() { trips.remove(player, trip); }
    }

    private ChapterVanillaAckGameTests() {}
}
