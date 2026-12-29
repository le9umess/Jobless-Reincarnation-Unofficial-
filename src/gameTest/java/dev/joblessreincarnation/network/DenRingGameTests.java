package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DenRingGameTests {
    private static final String BATCH = "denRing04";
    private static final int EDGE = 29_999_999;

    private DenRingGameTests() {}

    private static RegistryFriendlyByteBuf buffer(GameTestHelper h) {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denLeaseIsExactlyOneImmutablePositionAndAnUnsignedByte(GameTestHelper h) {
        var cursor = new BlockPos.MutableBlockPos();
        for (var pos : List.of(BlockPos.ZERO, new BlockPos(7234, 95, -2710),
                new BlockPos(-EDGE, -64, EDGE), new BlockPos(EDGE, 319, -EDGE))) {
            for (int lease : new int[]{0, 1, 60, 127, 128, 199, 200}) {
                cursor.set(pos);
                var sent = new DenRingPayload(cursor, lease);
                cursor.move(1, 0, 0);
                h.assertTrue(sent.centre().equals(pos) && sent.type() == DenRingPayload.TYPE
                        && sent.type().id().equals(ResourceLocation.fromNamespaceAndPath(
                                JoblessReincarnation.MOD_ID, "den_ring")), "Stable centre and packet id");
                var buf = buffer(h);
                try {
                    DenRingPayload.CODEC.encode(buf, sent);
                    h.assertTrue(buf.readableBytes() == 9 && buf.getLong(0) == pos.asLong()
                            && buf.getUnsignedByte(8) == lease, "Wire layout: position and unsigned lease");
                    var received = DenRingPayload.CODEC.decode(buf);
                    h.assertTrue(received.equals(sent) && !buf.isReadable(), "No tail or signed truncation");
                } finally {
                    buf.release();
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denPreviewRenewalAndClearAreDistinctFrames(GameTestHelper h) {
        var buf = buffer(h);
        try {
            var centre = new BlockPos(-123, 77, 8);
            for (int ticks : new int[]{200, 60, 60, 0}) {
                buf.writeBlockPos(centre);
                buf.writeByte(ticks);
            }
            for (int expected : new int[]{200, 60, 60, 0}) {
                var frame = DenRingPayload.CODEC.decode(buf);
                h.assertTrue(frame.centre().equals(centre) && frame.ticks() == expected, "Preview, renewal or clear");
            }
            h.assertFalse(buf.isReadable(), "Exactly four frames consumed");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void denLeaseRejectsInvalidConstructorsAndRawWireValues(GameTestHelper h) {
        for (int ticks : new int[]{Integer.MIN_VALUE, -1, 201, 255, 256, Integer.MAX_VALUE})
            invalid(() -> new DenRingPayload(BlockPos.ZERO, ticks));
        for (int ticks = 201; ticks <= 255; ticks++) badWire(h, BlockPos.ZERO, ticks);
        for (var pos : List.of(new BlockPos(0, -65, 0), new BlockPos(0, 320, 0),
                new BlockPos(30_000_000, 0, 0), new BlockPos(-30_000_000, 0, 0),
                new BlockPos(0, 0, 30_000_000), new BlockPos(0, 0, -30_000_000))) {
            invalid(() -> new DenRingPayload(pos, 60));
            badWire(h, pos, 0);
            badWire(h, pos, 200);
        }
        invalid(() -> new DenRingPayload(new BlockPos(Integer.MIN_VALUE, 0, 0), 1));
        invalid(() -> new DenRingPayload(new BlockPos(0, 0, Integer.MIN_VALUE), 1));
        for (int bytes = 0; bytes < 9; bytes++) {
            var buf = buffer(h);
            try {
                buf.writeZero(bytes);
                try {
                    DenRingPayload.CODEC.decode(buf);
                    h.fail("Incomplete den frame was accepted: " + bytes);
                } catch (IndexOutOfBoundsException expected) {
                    // Unpooled buffer is shorter than the fixed position + lease.
                }
            } finally {
                buf.release();
            }
        }
        h.succeed();
    }

    private static void badWire(GameTestHelper h, BlockPos pos, int ticks) {
        var buf = buffer(h);
        try {
            buf.writeBlockPos(pos);
            buf.writeByte(ticks);
            invalid(() -> DenRingPayload.CODEC.decode(buf));
        } finally {
            buf.release();
        }
    }

    private static void invalid(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Invalid den ring accepted");
    }
}
