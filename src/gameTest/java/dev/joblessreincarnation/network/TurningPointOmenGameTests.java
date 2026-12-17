package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistration;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointOmenGameTests {
    private static final BlockPos FOCUS = new BlockPos(-12_345_678, -57, -9_876_543);
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("jobless_reincarnation", "turning_point_omen");

    @GameTest(template = "empty")
    public static void boundedStartOwnsItsFocusAndStopDiscardsStaleValues(GameTestHelper h) {
        h.assertTrue(TurningPointOmenPayload.DEFAULT_HOLD_TICKS == 180
                && TurningPointOmenPayload.MIN_HOLD_TICKS == 40 && TurningPointOmenPayload.MAX_HOLD_TICKS == 600,
                "Hold bounds exclude the renderer's fade times");
        var cursor = FOCUS.mutable();
        var start = TurningPointOmenPayload.start(180, cursor);
        var direct = new TurningPointOmenPayload(true, 179, cursor);
        cursor.set(1, 2, 3);
        for (var packet : List.of(start, direct)) {
            h.assertTrue(packet.active() && packet.focalPos().equals(FOCUS)
                    && !(packet.focalPos() instanceof BlockPos.MutableBlockPos), "A mutable cursor cannot move the omen");
            h.assertValueEqual(packet.type().id(), ID, "Payload channel");
        }
        h.assertTrue(start.holdTicks() == 180 && direct.holdTicks() == 179, "Valid durations survive construction");
        for (int ticks : new int[]{Integer.MIN_VALUE, -1, 0, 39, 40, 41, 127, 128, 180, 599, 600, 601, Integer.MAX_VALUE}) {
            int expected = Math.max(40, Math.min(600, ticks));
            h.assertValueEqual(TurningPointOmenPayload.start(ticks, FOCUS).holdTicks(), expected, "Factory clamp " + ticks);
            h.assertValueEqual(new TurningPointOmenPayload(true, ticks, FOCUS).holdTicks(), expected, "Record clamp " + ticks);
        }
        rejectNull(h, () -> TurningPointOmenPayload.start(180, null));
        rejectNull(h, () -> new TurningPointOmenPayload(true, 180, null));
        var stop = TurningPointOmenPayload.stop();
        h.assertTrue(!stop.active() && stop.holdTicks() == 0 && BlockPos.ZERO.equals(stop.focalPos()), "Canonical stop fields");
        h.assertValueEqual(new TurningPointOmenPayload(false, 600, cursor), stop, "Stop discards both previous fields");
        h.succeed();
    }

    private static void rejectNull(GameTestHelper h, Runnable create) {
        try {
            create.run();
        } catch (NullPointerException | IllegalArgumentException expected) {
            return;
        }
        h.fail("An active omen needs a real position");
    }

    @GameTest(template = "empty")
    public static void wireUsesBooleanVarIntAndOnePackedPositionInThatOrder(GameTestHelper h) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var codec = TurningPointOmenPayload.STREAM_CODEC;
            codec.encode(buf, TurningPointOmenPayload.start(180, FOCUS));
            codec.encode(buf, TurningPointOmenPayload.stop());
            h.assertValueEqual(buf.readableBytes(), 21, "Eleven bytes for start followed by ten for stop");
            h.assertTrue(buf.readUnsignedByte() == 1 && buf.readUnsignedByte() == 0xb4 && buf.readUnsignedByte() == 1,
                    "Literal true then the two-byte VarInt 180");
            h.assertTrue(buf.readLong() == FOCUS.asLong(), "Signed XYZ use the vanilla packed BlockPos");
            h.assertTrue(buf.readUnsignedByte() == 0 && buf.readUnsignedByte() == 0 && buf.readLong() == 0L
                    && !buf.isReadable(), "A stop also carries the whole three-field layout");
            for (int raw : new int[]{-1, 0, 40, 128, 180, 600, Integer.MAX_VALUE}) {
                buf.clear();
                buf.writeBoolean(true);
                buf.writeVarInt(raw);
                buf.writeBlockPos(FOCUS);
                buf.writeBoolean(false);
                buf.writeVarInt(555);
                buf.writeBlockPos(new BlockPos(1, 319, -2));
                buf.writeByte(0x6d);
                var first = codec.decode(buf);
                h.assertTrue(first.active() && first.holdTicks() == Math.max(40, Math.min(600, raw))
                        && FOCUS.equals(first.focalPos()), "External wire values decode and clamp independently");
                h.assertValueEqual(codec.decode(buf), TurningPointOmenPayload.stop(), "Stop consumes even stale wire fields");
                h.assertTrue(buf.readUnsignedByte() == 0x6d && !buf.isReadable(), "No bytes consumed from the next frame");
            }
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void everyTruncatedStartAndStopIsRejected(GameTestHelper h) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var value : List.of(TurningPointOmenPayload.start(180, FOCUS), TurningPointOmenPayload.stop())) {
                buf.clear();
                TurningPointOmenPayload.STREAM_CODEC.encode(buf, value);
                int length = buf.readableBytes();
                for (int size = 0; size < length; size++) {
                    // A non-retained slice shares the parent's lifetime. Decoding it never advances the parent.
                    var prefix = new FriendlyByteBuf(buf.slice(0, size));
                    boolean failed = false;
                    try {
                        TurningPointOmenPayload.STREAM_CODEC.decode(prefix);
                    } catch (IndexOutOfBoundsException | DecoderException expected) {
                        failed = true;
                    }
                    h.assertTrue(failed, "Truncated frame accepted at " + size + " of " + length);
                }
                h.assertValueEqual(TurningPointOmenPayload.STREAM_CODEC.decode(buf), value, "Complete frame survives");
                h.assertFalse(buf.isReadable(), "Complete frame has no tail");
            }
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oneRequiredClientboundPlayChannelCarriesTheOmen(GameTestHelper h) {
        var registry = registrations();
        var matching = registry.entrySet().stream().filter(e -> e.getValue().containsKey(ID)).toList();
        h.assertTrue(matching.size() == 1 && matching.getFirst().getKey() == ConnectionProtocol.PLAY,
                "The omen must exist only in PLAY");
        var channel = matching.getFirst().getValue().get(ID);
        h.assertTrue(channel.type().equals(TurningPointOmenPayload.TYPE) && !channel.optional()
                        && channel.flow().equals(Optional.of(PacketFlow.CLIENTBOUND)) && "44".equals(channel.version()),
                "The actual registration requires 44 and permits only the server-to-client direction");
        var advertised = ModdedNetworkQueryPayload.fromRegistry(registry).queries().get(ConnectionProtocol.PLAY)
                .stream().filter(q -> q.id().equals(ID)).toList();
        h.assertTrue(advertised.size() == 1 && !advertised.getFirst().optional()
                        && advertised.getFirst().flow().equals(Optional.of(PacketFlow.CLIENTBOUND))
                        && "44".equals(advertised.getFirst().version()), "The actual peer query agrees with the registry");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            buf.writeBoolean(true);
            buf.writeVarInt(180);
            buf.writeBlockPos(FOCUS);
            h.assertTrue(TurningPointOmenPayload.start(180, FOCUS).equals(channel.codec().decode(buf))
                    && !buf.isReadable(), "The registered codec must actually decode this record");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @SuppressWarnings("unchecked")
    private static Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>> registrations() {
        try {
            var field = NetworkRegistry.class.getDeclaredField("PAYLOAD_REGISTRATIONS");
            field.setAccessible(true);
            return (Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>>) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot inspect the NeoForge registration table", e);
        }
    }

    private TurningPointOmenGameTests() {}
}
