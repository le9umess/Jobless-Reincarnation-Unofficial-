package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.TurningPointActionPayload;
import dev.joblessreincarnation.network.TurningPointActionPayload.Action;
import dev.joblessreincarnation.network.TurningPointPayload;
import dev.joblessreincarnation.network.TurningPointPayload.Stage;
import dev.joblessreincarnation.npc.NpcDialogues;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistration;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TurningPointFlowGameTests {
    private static final String UI = "screen.jobless_reincarnation.tp1.";
    private static final String TEXT = "dialogue.jobless_reincarnation.tp1.";
    private static final UUID SESSION = UUID.fromString("8aa6fc7f-a4e1-41d5-bfb3-0cf6fc5300c1");
    private static final long REVISION = 0x1_0000_0081L;
    private static final long GAME_TIME = 7_400_000_125L;
    private static final BlockPos CENTRE = new BlockPos(-12_345_678, -57, 9_876_543);
    private static final BlockPos FOCUS = CENTRE.offset(137, 17, -20);
    private static final BlockPos COMPANION = CENTRE.offset(-2, 1, 2);
    private static final BlockPos GUARD = CENTRE.offset(2, 0, -2);
    private static final BlockPos PERFORMER = CENTRE.offset(0, 0, 3);

    @GameTest(template = "empty")
    public static void soloTurningPointPersonalTurnClosesDeclinesAndConfirmsOnlyOnce(GameTestHelper h) {
        try (var player = new CampLessonProbe(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(3, 2, 3))))) {
            h.assertFalse(player.isFakePlayer(), "Use an actual ServerPlayer and in-memory PLAY connection");
            var started = new AtomicInteger();
            var declined = new AtomicInteger();
            var closed = openChoice(h, player, started::incrementAndGet, declined::incrementAndGet);
            dismiss(player, closed, NpcDialogueChoicePayload.CLOSE);
            h.assertTrue(!NpcDialogues.reading(player) && player.lastTurn().mode() == NpcDialoguePayload.Mode.CLOSE
                    && started.get() == 0 && declined.get() == 0, "Closing releases the question without choosing an option");

            var cancelled = openChoice(h, player, started::incrementAndGet, declined::incrementAndGet);
            dismiss(player, closed, 0);
            send(player, new NpcDialogueChoicePayload(cancelled.sessionId(), cancelled.revision() + 1, 0));
            dismiss(player, cancelled, 2);
            h.assertTrue(NpcDialogues.reading(player) && started.get() == 0, "A stale answer cannot confirm a new question");
            dismiss(player, cancelled, 1);
            dismiss(player, cancelled, 1);
            h.assertTrue(!NpcDialogues.reading(player) && started.get() == 0 && declined.get() == 1,
                    "The second choice declines once and leaves the scene idle");

            var accepted = openChoice(h, player, started::incrementAndGet, declined::incrementAndGet);
            dismiss(player, accepted, 0);
            dismiss(player, accepted, 0);
            h.assertTrue(!NpcDialogues.reading(player) && started.get() == 1 && declined.get() == 1,
                    "Confirm has exactly one callback and frees its own dialogue turn");
        }
        h.succeed();
    }

    private static NpcDialoguePayload openChoice(GameTestHelper h, CampLessonProbe player, Runnable confirm, Runnable cancel) {
        var turn = NpcDialogues.personal(player, Component.translatable(UI + "title"),
                Component.translatable(UI + "single.body"),
                new NpcDialogues.Option(Component.translatable(UI + "single.confirm"), confirm),
                new NpcDialogues.Option(Component.translatable(UI + "single.cancel"), cancel));
        h.assertTrue(turn != null && turn.open(), "Open a real personal dialogue turn");
        var packet = player.lastTurn();
        h.assertTrue(packet.mode() == NpcDialoguePayload.Mode.TALK && packet.choices().size() == 2
                && DialogueChannelChecks.hasPage(packet, UI + "single.body")
                && DialogueChannelChecks.contains(packet.choices().get(0), UI + "single.confirm")
                && DialogueChannelChecks.contains(packet.choices().get(1), UI + "single.cancel"),
                "The owner receives the solo confirmation and decline choices");
        return packet;
    }

    private static void dismiss(CampLessonProbe player, NpcDialoguePayload turn, int choice) {
        send(player, new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), choice));
    }

    private static void send(CampLessonProbe player, CustomPacketPayload payload) {
        player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(payload));
    }

    @GameTest(template = "empty")
    public static void dreamSkipSurvivesAPageChangeButNeverCrossesStages(GameTestHelper h) {
        for (long first : new long[]{1, 2}) {
            for (long current = first; current <= first + 8; current++) {
                for (long received = 1; received <= current + 1; received++) {
                    for (var action : Action.values()) {
                        boolean expected = received == current || action == Action.SKIP
                                && received >= first && received < current;
                        h.assertTrue(TurningPointScene.accepts(action, received, first, current) == expected,
                                "Only same-stage SKIP tolerates a previous page");
                    }
                }
            }
        }
        h.assertFalse(TurningPointScene.accepts(Action.SKIP, 1, 2, 1), "No skip before stage cue");
        h.assertFalse(TurningPointScene.accepts(Action.SKIP, 1, 2, 3), "Outdoor skip cannot consume the dream");
        h.assertFalse(TurningPointScene.accepts(Action.REVEALED, 4, 5, 5), "Stale reveal");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void turningPointActionsCannotUseTheConfirmationTurnAsAScene(GameTestHelper h) {
        try (var player = new CampLessonProbe(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(3, 2, 3))))) {
            var started = new AtomicInteger();
            var declined = new AtomicInteger();
            var turn = openChoice(h, player, started::incrementAndGet, declined::incrementAndGet);
            var original = player.position();
            for (var action : Action.values()) {
                send(player, new TurningPointActionPayload(turn.sessionId(), turn.revision(), action));
                send(player, new TurningPointActionPayload(SESSION, REVISION, action));
            }
            h.assertTrue(NpcDialogues.reading(player) && player.lastTurn().equals(turn)
                    && started.get() == 0 && declined.get() == 0,
                    "Scene inputs cannot accept, cancel or replace a pending personal question");
            dismiss(player, turn, 1);
            for (var action : Action.values()) {
                send(player, new TurningPointActionPayload(turn.sessionId(), turn.revision(), action));
            }
            h.assertTrue(player.received(TurningPointPayload.class).isEmpty() && player.position().equals(original)
                    && player.connection.isAcceptingMessages() && started.get() == 0 && declined.get() == 1,
                    "Actions after declining neither enter a stage nor move the owner");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void turningPointStageLengthsAndDreamBoundariesMatchTheScript(GameTestHelper h) {
        int[] lengths = {572, 420, 20, 160, 0};
        h.assertValueEqual(Stage.values().length, lengths.length, "Five protocol stages");
        for (var stage : Stage.values()) {
            h.assertValueEqual(TurningPointScript.duration(stage), lengths[stage.ordinal()], "Duration of " + stage);
        }

        checkLine(h, Stage.OUTSIDE, 0, "line.0_1_ambush");
        checkLine(h, Stage.OUTSIDE, 45, "line.0_1_ambush");
        checkLine(h, Stage.OUTSIDE, 46, "line.1_1_who");
        checkLine(h, Stage.OUTSIDE, 209, "line.1_3_threat");
        checkLine(h, Stage.OUTSIDE, 224, "line.1_5_hiramune");
        for (int t = 0; t < 572; ++t) {
            boolean silent = t >= 210 && t < 224 || t >= 490 && t < 514;
            h.assertTrue((TurningPointScript.lineKey(Stage.OUTSIDE, t) == null) == silent,
                    "Only the two silent action beats have no subtitle at " + t);
            if (silent) h.assertTrue(TurningPointScript.speakerKey(Stage.OUTSIDE, t) == null, "No invented speech");
        }
        checkLine(h, Stage.OUTSIDE, 514, "line.2_4_shield_eris");
        checkLine(h, Stage.OUTSIDE, 571, "line.2_4_shield_eris");
        h.assertValueEqual(TurningPointScript.speakerKey(Stage.OUTSIDE, 0),
                "speaker.jobless_reincarnation.tp1.ghislaine", "The opening badge belongs to Ghislaine");
        h.assertTrue(TurningPointScript.lineKey(Stage.OUTSIDE, 572) == null
                && TurningPointScript.speakerKey(Stage.OUTSIDE, 431) == null
                && TurningPointScript.lineKey(Stage.CROSSING, 0) == null
                && TurningPointScript.lineKey(Stage.WAKE, 0) == null, "Caption and speaker have exclusive, stage-local bounds");

        int[] pages = {0, 84, 164, 248, 328, 420};
        String[] lines = {"3_1_hello", "3_2_name", "3_3_demon", "3_4_home", "3_5_advice"};
        h.assertValueEqual(TurningPointScript.CLICK_GUARD, 10, "A page has a small real-time input window before advancing");
        for (int i = 0; i < lines.length; i++) {
            int start = pages[i], end = pages[i + 1];
            h.assertValueEqual(TurningPointScript.dreamStart(i), start, "Camera and dialogue start together");
            checkLine(h, Stage.DREAM, start, "dream." + lines[i]);
            checkLine(h, Stage.DREAM, end - 1, "dream." + lines[i]);
            h.assertValueEqual(TurningPointScript.speakerKey(Stage.DREAM, start),
                    "speaker.jobless_reincarnation.tp1.hitogami", "Dream speaker at " + start);
            for (int age = start; age < end; age++) {
                h.assertValueEqual(TurningPointScript.dreamIndex(age), i, "Camera segment at tick " + age);
                h.assertValueEqual(TurningPointScript.nextDream(age), end, "NEXT advances just one dream page from " + age);
                h.assertValueEqual(TurningPointScript.canAdvance(age), age - start >= 10,
                        "A repeated NEXT cannot cross the next page during its first ten ticks");
            }
        }
        h.assertTrue(TurningPointScript.dreamIndex(-1) == -1 && TurningPointScript.dreamIndex(420) == -1
                        && TurningPointScript.nextDream(420) == 420 && !TurningPointScript.canAdvance(420),
                "End of dream is a boundary, not another page");
        h.succeed();
    }

    private static void checkLine(GameTestHelper h, Stage stage, int age, String key) {
        h.assertValueEqual(TurningPointScript.lineKey(stage, age), TEXT + key, "Caption at " + stage + " tick " + age);
    }

    @GameTest(template = "empty")
    public static void turningPointSceneAndActionRoundTripAtTheirWireBoundaries(GameTestHelper h) {
        var mutable = CENTRE.mutable();
        var outdoor = new TurningPointPayload(SESSION, REVISION, Stage.OUTSIDE, 571, 572, GAME_TIME,
                mutable, FOCUS, COMPANION, GUARD, PERFORMER);
        mutable.set(1, 2, 3);
        h.assertValueEqual(outdoor.centre(), CENTRE, "The queued absolute outdoor position is immutable");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var stage : Stage.values()) {
                int time = TurningPointScript.duration(stage);
                var cue = stage == Stage.OUTSIDE ? outdoor : new TurningPointPayload(SESSION, REVISION, stage,
                        Math.max(0, time - 1), time, GAME_TIME, CENTRE, FOCUS, COMPANION, GUARD, PERFORMER);
                buf.clear();
                TurningPointPayload.STREAM_CODEC.encode(buf, cue);
                buf.writeByte(0x79);
                h.assertTrue(buf.readUUID().equals(SESSION) && buf.readVarLong() == REVISION && buf.readEnum(Stage.class) == stage
                        && buf.readVarInt() == cue.elapsed() && buf.readVarInt() == time && buf.readVarLong() == GAME_TIME,
                        "Scene ID, revision, stage, elapsed, duration and game time stay in wire order");
                if (stage == Stage.OUTSIDE) {
                    for (var mark : List.of(CENTRE, FOCUS, COMPANION, GUARD, PERFORMER)) {
                        h.assertValueEqual(buf.readBlockPos(), mark, "Absolute outdoor mark in wire order");
                    }
                } else {
                    h.assertTrue(List.of(cue.centre(), cue.focus(), cue.companion(), cue.guard(), cue.performer())
                            .stream().allMatch(BlockPos.ZERO::equals), "Personal stages carry no location");
                }
                h.assertTrue(buf.readUnsignedByte() == 0x79 && !buf.isReadable(), "No extra scene fields");
                buf.readerIndex(0);
                h.assertValueEqual(TurningPointPayload.STREAM_CODEC.decode(buf), cue, "Round-trip of " + stage);
                h.assertTrue(buf.readUnsignedByte() == 0x79 && !buf.isReadable(), "Decoder leaves the next byte");
            }

            for (var action : Action.values()) {
                var payload = new TurningPointActionPayload(SESSION, REVISION, action);
                buf.clear();
                TurningPointActionPayload.STREAM_CODEC.encode(buf, payload);
                buf.writeByte(0x61);
                h.assertTrue(buf.readUUID().equals(SESSION) && buf.readVarLong() == REVISION && buf.readEnum(Action.class) == action
                        && buf.readUnsignedByte() == 0x61 && !buf.isReadable(), "An action carries no stage, clock or target");
                buf.readerIndex(0);
                h.assertValueEqual(TurningPointActionPayload.STREAM_CODEC.decode(buf), payload, "Round-trip of " + action);
                h.assertTrue(buf.readUnsignedByte() == 0x61 && !buf.isReadable(), "Decoder leaves the next byte");
            }

            buf.clear();
            TurningPointPayload.STREAM_CODEC.encode(buf, outdoor);
            var truncated = new FriendlyByteBuf(buf.slice(0, buf.writerIndex() - 1));
            rejects(h, () -> TurningPointPayload.STREAM_CODEC.decode(truncated), "Truncated position");
            buf.clear();
            buf.writeUUID(SESSION);
            buf.writeVarLong(REVISION);
            buf.writeVarInt(Action.values().length);
            rejects(h, () -> TurningPointActionPayload.STREAM_CODEC.decode(buf), "Unknown action");
            rejects(h, () -> new TurningPointPayload(SESSION, REVISION, Stage.DREAM, 0, 328, GAME_TIME,
                    BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO, BlockPos.ZERO), "Retired preview duration");
            rejects(h, () -> TurningPointPayload.personal(SESSION, REVISION, Stage.DREAM, 420, GAME_TIME), "Elapsed at the next-stage boundary");
            rejects(h, () -> TurningPointPayload.personal(SESSION, REVISION, Stage.CLEAR, 1, GAME_TIME), "A nonzero CLEAR age");
            rejects(h, () -> new TurningPointActionPayload(SESSION, 0, Action.NEXT), "Unissued revision");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    private static void rejects(GameTestHelper h, Runnable attempt, String message) {
        try {
            attempt.run();
        } catch (IllegalArgumentException | IndexOutOfBoundsException | DecoderException expected) {
            return;
        }
        h.fail("Accepted an invalid frame: " + message);
    }

    @GameTest(template = "empty")
    public static void turningPointRequiresBothDirectionalPlayChannelsAtCurrentProtocol(GameTestHelper h) {
        var registry = registrations();
        requireChannel(h, registry, TurningPointPayload.TYPE, PacketFlow.CLIENTBOUND);
        requireChannel(h, registry, TurningPointActionPayload.TYPE, PacketFlow.SERVERBOUND);

        var readBack = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            var cue = TurningPointPayload.personal(SESSION, REVISION, Stage.WAKE, 159, GAME_TIME);
            var action = new TurningPointActionPayload(SESSION, REVISION, Action.NEXT);
            TurningPointPayload.STREAM_CODEC.encode(readBack, cue);
            TurningPointActionPayload.STREAM_CODEC.encode(readBack, action);
            var play = registry.get(ConnectionProtocol.PLAY);
            h.assertValueEqual(play.get(cue.type().id()).codec().decode(readBack), cue, "The registered cue codec decodes its frame");
            h.assertValueEqual(play.get(action.type().id()).codec().decode(readBack), action, "The registered action codec decodes its frame");
            h.assertFalse(readBack.isReadable(), "The registered codecs consume both frames exactly");
        } finally {
            readBack.release();
        }
        h.succeed();
    }

    private static void requireChannel(GameTestHelper h, Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>> registry,
                                       CustomPacketPayload.Type<?> type, PacketFlow direction) {
        var matches = registry.entrySet().stream().filter(e -> e.getValue().containsKey(type.id())).toList();
        h.assertTrue(matches.size() == 1 && matches.getFirst().getKey() == ConnectionProtocol.PLAY, "PLAY-only channel " + type.id());
        var channel = matches.getFirst().getValue().get(type.id());
        h.assertTrue(channel.type().equals(type) && !channel.optional() && channel.flow().equals(Optional.of(direction))
                && channel.version().equals("50"), "Required registered direction and protocol for " + type.id());

        var advertised = ModdedNetworkQueryPayload.fromRegistry(registry).queries().get(ConnectionProtocol.PLAY)
                .stream().filter(query -> query.id().equals(type.id())).toList();
        h.assertTrue(advertised.size() == 1 && !advertised.getFirst().optional()
                && advertised.getFirst().flow().equals(Optional.of(direction))
                && advertised.getFirst().version().equals("50"), "The peer advertisement matches " + type.id());
    }

    @SuppressWarnings("unchecked")
    private static Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>> registrations() {
        try {
            var field = NetworkRegistry.class.getDeclaredField("PAYLOAD_REGISTRATIONS");
            field.setAccessible(true);
            return (Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>>) field.get(null);
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError("Cannot inspect the NeoForge PLAY registrations", failed);
        }
    }

    private TurningPointFlowGameTests() {}
}
