package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.OmenGesturePayload;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OmenGestureGameTests {
    private static final class Viewer extends ServerPlayer implements AutoCloseable {
        private final EmbeddedChannel channel;
        private final List<OmenGesturePayload.Mode> cues = new ArrayList<>();

        Viewer(ServerLevel level, Vec3 feet, String name) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), name), ClientInformation.createDefault());
            var link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener callback) { capture(packet); }
            };
            setPos(feet);
            setNoGravity(true);
            level.addNewPlayer(this);
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof OmenGesturePayload cue) {
                cues.add(cue.mode());
            }
        }

        @Override
        public void close() {
            discard();
            getAdvancements().stopListening();
            channel.finishAndReleaseAll();
        }
    }

    @GameTest(template = "empty", batch = "roaOmenGesture")
    public static void cuesOnlyChangeTheOwnersViewWithEitherStaffForm(GameTestHelper h) {
        Vec3 feet = h.absoluteVec(new Vec3(3.5, 2, 3.5));
        try (var owner = new Viewer(h.getLevel(), feet, "OmenOwner");
             var peer = new Viewer(h.getLevel(), feet.add(1, 0, 0), "OmenPeer")) {
            var real = Items.STICK.getDefaultInstance();
            var offhand = Items.SHIELD.getDefaultInstance();
            owner.setItemInHand(InteractionHand.MAIN_HAND, real);
            owner.setItemInHand(InteractionHand.OFF_HAND, offhand);
            var dry = new ManaData(0, 100, 0, 0);
            owner.setData(ModAttachments.MANA, dry);
            boolean rain = h.getLevel().isRaining();
            float health = owner.getHealth();

            h.assertFalse(OmenGesture.start(owner, false), "The held view requires the real birthday staff");
            h.assertTrue(OmenGesture.start(owner, true), "The borrowed view needs neither the staff nor learned magic");
            h.assertTrue(owner.getMainHandItem() == real && owner.getOffhandItem() == offhand
                            && owner.getInventory().countItem(ModContent.AQUA_HEARTIA.get()) == 0,
                    "The borrowed performance leaves both hands and the inventory alone");
            OmenGesture.stop(owner);

            var staff = ModContent.AQUA_HEARTIA.get().getDefaultInstance();
            owner.setItemInHand(InteractionHand.MAIN_HAND, staff);
            h.assertTrue(OmenGesture.start(owner, false), "A real staff can be presented with no mana");
            OmenGesture.stop(owner);
            h.assertTrue(OmenGesture.years(owner), "A transition is independent of the staff in hand");
            h.assertTrue(owner.cues.equals(List.of(OmenGesturePayload.Mode.BORROWED, OmenGesturePayload.Mode.STOP,
                            OmenGesturePayload.Mode.HELD, OmenGesturePayload.Mode.STOP, OmenGesturePayload.Mode.YEARS))
                            && peer.cues.isEmpty(),
                    "Start and early stop deliver only to this player's own connection");
            h.assertTrue(owner.getMainHandItem() == staff && owner.getOffhandItem() == offhand
                            && staff.getCount() == 1 && owner.getInventory().countItem(ModContent.AQUA_HEARTIA.get()) == 1
                            && !owner.isUsingItem() && SpellCatalog.active(owner) == null
                            && owner.getData(ModAttachments.MANA) == dry && dry.mana() == 0
                            && owner.getHealth() == health && h.getLevel().isRaining() == rain,
                    "The cue never starts a cast or changes the item, mana, weather or health");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaOmenGesture")
    public static void gestureModesUseOneByteAndReturnToRestAtSixtyTicks(GameTestHelper h) {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var mode : OmenGesturePayload.Mode.values()) {
                bytes.clear();
                var cue = new OmenGesturePayload(mode);
                OmenGesturePayload.STREAM_CODEC.encode(bytes, cue);
                h.assertValueEqual(bytes.readableBytes(), 1, "One byte marks each visual state");
                h.assertValueEqual(OmenGesturePayload.STREAM_CODEC.decode(bytes), cue, "Mode round trip");
                h.assertFalse(bytes.isReadable(), "Only one byte belongs to this cue");
            }
            bytes.clear().writeByte(127);
            try {
                OmenGesturePayload.STREAM_CODEC.decode(bytes);
                h.fail("Unknown gesture mode accepted");
            } catch (DecoderException expected) {
                // Garbage cannot activate the performance.
            }
        } finally {
            bytes.release();
        }
        h.assertTrue(OmenGesture.DURATION_TICKS == 60 && OmenGesture.liftAt(-1) == 0.0F
                        && OmenGesture.liftAt(0) == 0.0F && OmenGesture.liftAt(4) > 0.0F
                        && OmenGesture.liftAt(8) == 1.0F && OmenGesture.liftAt(50) == 1.0F
                        && OmenGesture.liftAt(59) < 1.0F && OmenGesture.liftAt(60) == 0.0F,
                "The short raise and lower curves return to rest at the natural timeout");
        h.succeed();
    }

    private OmenGestureGameTests() {}
}
