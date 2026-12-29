package dev.joblessreincarnation.network;

import dev.joblessreincarnation.JoblessReincarnation;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.negotiation.NegotiableNetworkComponent;
import net.neoforged.neoforge.network.negotiation.NetworkComponentNegotiator;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistration;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationProtocolGameTests {
    private static final String CURRENT_PROTOCOL = "50";
    private static final Set<ResourceLocation> REQUIRED_PLAY_CHANNELS = Set.of(GraduationAnswerPayload.TYPE.id(),
            OpenGraduationInvitePayload.TYPE.id(), CourseRecordsResponsePayload.TYPE.id(),
            GraduationScenePayload.TYPE.id(), GraduationSkyPayload.TYPE.id(),
            GraduationStudentPayload.TYPE.id(), GraduationWetPayload.TYPE.id(),
            NpcDialoguePayload.TYPE.id(), NpcDialogueChoicePayload.TYPE.id(), CoachUsePayload.TYPE.id(),
            TurningPointOmenPayload.TYPE.id(), RoaWaypointPayload.TYPE.id(),
            TurningPointPayload.TYPE.id(), TurningPointActionPayload.TYPE.id(), TurningPointCountdownPayload.TYPE.id());

    @GameTest(template = "empty")
    public static void registeredPlayChannelsNegotiateCurrentVersionAndRejectOlderPeers(GameTestHelper h) {
        var server = registeredPlayVersions(REQUIRED_PLAY_CHANNELS);
        h.assertValueEqual(server.size(), REQUIRED_PLAY_CHANNELS.size(),
                "All graduation, dialogue, coach and omen channels appear in the actual PLAY advertisement");
        var coachUse = CoachUsePayload.TYPE.id();
        var inputs = Set.of(GraduationAnswerPayload.TYPE.id(), NpcDialogueChoicePayload.TYPE.id(), coachUse,
                TurningPointActionPayload.TYPE.id());
        for (var channel : server) {
            var flow = inputs.contains(channel.id()) ? PacketFlow.SERVERBOUND : PacketFlow.CLIENTBOUND;
            h.assertTrue(channel.flow().equals(Optional.of(flow)) && !channel.optional(), "Required direction of " + channel.id());
        }

        var current = NetworkComponentNegotiator.negotiate(server, advertisingVersion(server, CURRENT_PROTOCOL));
        h.assertTrue(current.success() && current.components().size() == server.size()
                        && current.components().stream().allMatch(channel -> channel.version().equals(CURRENT_PROTOCOL)),
                "Both peers negotiated protocol " + CURRENT_PROTOCOL);
        var withoutCoach = server.stream().filter(channel -> !channel.id().equals(coachUse)).toList();
        var missingCoach = NetworkComponentNegotiator.negotiate(server, withoutCoach);
        h.assertTrue(!missingCoach.success() && missingCoach.failureReasons().keySet().equals(Set.of(coachUse)),
                "A matching peer must advertise the serverbound coach channel");

        var omen = TurningPointOmenPayload.TYPE.id();
        var withoutOmen = server.stream().filter(channel -> !channel.id().equals(omen)).toList();
        var missingOmen = NetworkComponentNegotiator.negotiate(server, withoutOmen);
        h.assertTrue(!missingOmen.success() && missingOmen.failureReasons().keySet().equals(Set.of(omen)),
                "The personal omen channel is required even when the version matches");
        h.assertFalse(NetworkComponentNegotiator.negotiate(server, advertisingVersion(withoutOmen, "42")).success(),
                "A 0.5.0 peer without the omen channel must be rejected");

        var waypoint = RoaWaypointPayload.TYPE.id();
        var dev1 = server.stream().filter(channel -> !channel.id().equals(waypoint)).toList();
        var missingMarker = NetworkComponentNegotiator.negotiate(server, dev1);
        h.assertTrue(!missingMarker.success() && missingMarker.failureReasons().keySet().equals(Set.of(waypoint)),
                "Travel and dance guidance are a required clientbound channel");
        h.assertFalse(NetworkComponentNegotiator.negotiate(server, advertisingVersion(dev1, "43")).success(),
                "Dev1 does not have the private waypoint protocol");

        for (String version : List.of("32", "33", "34", "35", "36", "37", "38", "39", "40", "41", "42", "43", "44", "45", "46", "47", "48", "49")) {
            var old = NetworkComponentNegotiator.negotiate(server, advertisingVersion(server, version));
            h.assertTrue(!old.success() && old.components().isEmpty() && old.failureReasons().keySet().equals(REQUIRED_PLAY_CHANNELS),
                    "The same channel IDs advertised by a protocol " + version + " peer are rejected");
        }
        var cues = Set.of(TurningPointPayload.TYPE.id(), TurningPointActionPayload.TYPE.id(), TurningPointCountdownPayload.TYPE.id());
        var dev3 = server.stream().filter(channel -> !cues.contains(channel.id())).toList();
        var missingScene = NetworkComponentNegotiator.negotiate(server, dev3);
        h.assertTrue(!missingScene.success() && missingScene.failureReasons().keySet().equals(cues),
                "A peer missing either scene direction cannot follow a transition");
        h.assertFalse(NetworkComponentNegotiator.negotiate(server, advertisingVersion(dev3, "45")).success(),
                "A protocol 45 peer cannot enter a protocol 50 world");
        var added = Set.of(GraduationStudentPayload.TYPE.id(), GraduationWetPayload.TYPE.id(), coachUse, omen, waypoint,
                TurningPointPayload.TYPE.id(), TurningPointActionPayload.TYPE.id(), TurningPointCountdownPayload.TYPE.id());
        var previousIds = server.stream().filter(channel -> !added.contains(channel.id())).toList();
        var actual39 = NetworkComponentNegotiator.negotiate(server, advertisingVersion(previousIds, "39"));
        h.assertTrue(!actual39.success() && actual39.failureReasons().keySet().containsAll(added),
                "The protocol 39 peer missing the student, wetness, coach and omen channels cannot negotiate");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void dialogueTurnPreservesTheNpcAndTranslatedChoicesOnTheWire(GameTestHelper h) {
        var talk = new NpcDialoguePayload(NpcDialoguePayload.Mode.TALK, UUID.randomUUID(), 3,
                h.getLevel().dimension().location(), 42, UUID.randomUUID(),
                Component.translatable("entity.jobless_reincarnation.roxy_tutor"),
                List.of(Component.translatable("message.jobless_reincarnation.graduation.booked",
                        Component.translatable("screen.jobless_reincarnation.journal.courses.graduation.day.tomorrow"))),
                List.of(Component.translatable("dialogue.jobless_reincarnation.roxy.choice.done")));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            NpcDialoguePayload.STREAM_CODEC.encode(buf, talk);
            h.assertTrue(NpcDialoguePayload.STREAM_CODEC.decode(buf).equals(talk) && !buf.isReadable(),
                    "NPC identity, the journal date argument and the ordered choices reach the recipient");
            var choice = new NpcDialogueChoicePayload(talk.sessionId(), talk.revision(), 0);
            NpcDialogueChoicePayload.STREAM_CODEC.encode(buf, choice);
            h.assertTrue(NpcDialogueChoicePayload.STREAM_CODEC.decode(buf).equals(choice) && !buf.isReadable(),
                    "The response identifies exactly one offered turn and index");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void nearbyStudentFieldAndAnonymousSkyPreserveTheCloudsOriginalFormation(GameTestHelper h) {
        var session = UUID.randomUUID();
        var world = h.getLevel().dimension().location();
        var ground = new BlockPos(-43, 73, 87);
        var shelter = new StudentField.Shelter(ground, StudentField.ShelterForm.UP, 840);
        var hotspot = new StudentField.Hotspot(ground.offset(3, -1, -2), 1280);
        var result = new StudentField.Outcome(StudentField.Result.CLEVER, 1240);
        long chantStart = 810, formedAt = 930;
        var forms = List.of(StudentField.CloudForm.CHANTING, StudentField.CloudForm.FEEDING, StudentField.CloudForm.GRACE,
                StudentField.CloudForm.FEEDING, StudentField.CloudForm.SUPERCELL, StudentField.CloudForm.CLEARING);
        long[] starts = {chantStart, formedAt, 1080, 1190, 1240, 1290};
        var skyPhases = List.of(GraduationSkyPayload.SkyPhase.CHANT, GraduationSkyPayload.SkyPhase.RAIN,
                GraduationSkyPayload.SkyPhase.RAIN, GraduationSkyPayload.SkyPhase.RAIN,
                GraduationSkyPayload.SkyPhase.RAIN, GraduationSkyPayload.SkyPhase.CLEARING);
        var tutor = UUID.randomUUID();
        var horse = UUID.randomUUID();
        for (int i = 0; i < forms.size(); i++) {
            long formation = i == 0 ? -1 : formedAt;
            var cloud = new StudentField.Cloud(3, forms.get(i), chantStart, starts[i], formation);
            var field = new StudentField(shelter, cloud, i == 2 ? hotspot : null, i >= 4 ? result : null);
            var phase = i < 4 ? GraduationScenePayload.Phase.STUDENT_TURN : GraduationScenePayload.Phase.GRADUATION;
            var near = new GraduationScenePayload(session, 40+i, world, phase, 800, starts[i]+4,
                    tutor, 309, horse, 771, Vec3.atCenterOf(ground.east(4)), null, field);
            var received = roundTrip(h, near);
            var far = roundTrip(h, GraduationSkyPayload.fromScene(received));
            h.assertTrue(received.studentField().cloud().attempt() == 3
                            && received.studentField().cloud().formedAt() == formation
                            && far.phase() == skyPhases.get(i) && far.phaseStart() == starts[i]
                            && far.cloud().form() == forms.get(i) && far.cloud().chantStart() == chantStart
                            && far.cloud().formedAt() == formation,
                    "Near and distant observers preserve the same original formation through release and resumption at " + forms.get(i));
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void distantWireCannotDiscloseActorsShelterHotspotOrExamResult(GameTestHelper h) {
        var session = UUID.randomUUID();
        var dim = h.getLevel().dimension().location();
        var centre = new Vec3(-301.25, 80.625, 407.75);
        var tree = new GraduationScenePayload.Tree(new BlockPos(-300, 83, 408), Direction.WEST, 71, centre);
        var cloud = new StudentField.Cloud(2, StudentField.CloudForm.GRACE, 400, 603, 520);
        var farCloud = new GraduationSkyPayload.SkyCloud(StudentField.CloudForm.GRACE, 400, 520);
        var a = new StudentField(new StudentField.Shelter(new BlockPos(-309, 79, 405), StudentField.ShelterForm.UP, 317),
                cloud, new StudentField.Hotspot(new BlockPos(-301, 78, 413), 695), new StudentField.Outcome(StudentField.Result.ENDURANCE, 600));
        var b = new StudentField(new StudentField.Shelter(new BlockPos(125, 63, -1842), StudentField.ShelterForm.COLLAPSING, 591),
                new StudentField.Cloud(17, cloud.form(), cloud.chantStart(), cloud.phaseStart(), cloud.formedAt()), null,
                new StudentField.Outcome(StudentField.Result.CLEVER, 605));
        var nearA = new GraduationScenePayload(session, 19, dim, GraduationScenePayload.Phase.STUDENT_TURN, 300, 608,
                UUID.randomUUID(), 258, UUID.randomUUID(), 513, centre, tree, a);
        var nearB = new GraduationScenePayload(session, 19, dim, GraduationScenePayload.Phase.GRADUATION, 590, 608,
                UUID.randomUUID(), 40, UUID.randomUUID(), 901, centre, null, b);
        var skyA = GraduationSkyPayload.fromScene(roundTrip(h, nearA));
        var skyB = GraduationSkyPayload.fromScene(roundTrip(h, nearB));
        assertPublicSceneLayout(h, nearA);
        byte[] bytes = encoded(h, skyA);
        h.assertTrue(Arrays.equals(bytes, encoded(h, skyB)), "Different detailed state and actor identities produce identical distant bytes");

        // Parse only the approved far fields with ordinary buffer primitives, independent of the production decoder.
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            h.assertTrue(buf.readUUID().equals(session) && buf.readVarLong() == 19 && buf.readResourceLocation().equals(dim)
                            && buf.readEnum(GraduationSkyPayload.SkyPhase.class) == GraduationSkyPayload.SkyPhase.RAIN
                            && buf.readVarLong() == 608 && buf.readVarLong() == 603 && buf.readVec3().equals(centre)
                            && buf.readBoolean() && buf.readEnum(StudentField.CloudForm.class) == farCloud.form()
                            && buf.readVarLong() == farCloud.chantStart() && buf.readVarLong() == farCloud.formedAt()
                            && !buf.isReadable(),
                    "The entire distant frame contains only the session, weather clock, storm centre and anonymous cloud");
        } finally { buf.release(); }
        var noCloud = new StudentField(b.shelter(), StudentField.Cloud.NONE, b.hotspot(), b.outcome());
        var shelterOnly = new GraduationScenePayload(session, 20, dim, GraduationScenePayload.Phase.SHELTER, 609, 610,
                nearB.tutorUuid(), 40, nearB.horseUuid(), 901, centre, null, noCloud);
        var end = roundTrip(h, GraduationSkyPayload.fromScene(roundTrip(h, shelterOnly)));
        var terminal = new FriendlyByteBuf(Unpooled.wrappedBuffer(encoded(h, end)));
        try {
            h.assertTrue(terminal.readUUID().equals(session) && terminal.readVarLong() == 20 && terminal.readResourceLocation().equals(dim)
                            && terminal.readEnum(GraduationSkyPayload.SkyPhase.class) == GraduationSkyPayload.SkyPhase.END
                            && terminal.readVarLong() == 610 && !terminal.isReadable() && end.centre().equals(Vec3.ZERO) && end.cloud() == null,
                    "Without a cloud the distant END frame omits even the storm centre");
        } finally { terminal.release(); }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void privateProgressAndWetActorUseSeparateRegisteredCodecs(GameTestHelper h) {
        var session = UUID.randomUUID();
        var dim = h.getLevel().dimension().location();
        var spell = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "exam_cloud");
        var prior = ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "fireball");
        long revision = 600, selectionRevision = 171;
        for (var phase : List.of(GraduationStudentPayload.Phase.READY, GraduationStudentPayload.Phase.CHANTING,
                GraduationStudentPayload.Phase.FEEDING, GraduationStudentPayload.Phase.GRACE, GraduationStudentPayload.Phase.FEEDING)) {
            boolean release = phase == GraduationStudentPayload.Phase.GRACE;
            var privateView = new GraduationStudentPayload(session, ++revision, dim, 4000+revision, phase, 3990+revision,
                    3, phase == GraduationStudentPayload.Phase.READY ? 0 : 97, phase == GraduationStudentPayload.Phase.CHANTING ? 120 : 1000,
                    release ? 4000+revision+160 : 0,
                    8037, 8, spell, phase == GraduationStudentPayload.Phase.READY ? null : prior, selectionRevision, 37);
            h.assertValueEqual(roundTrip(h, privateView).openingCost(), 37, "The owner receives the server's configured opening cost");
        }
        var end = roundTrip(h, GraduationStudentPayload.end(session, ++revision, dim, 5000));
        var header = new FriendlyByteBuf(Unpooled.wrappedBuffer(encoded(h, end)));
        try {
            h.assertTrue(header.readUUID().equals(session) && header.readVarLong() == revision && header.readResourceLocation().equals(dim)
                            && header.readVarLong() == 5000 && header.readEnum(GraduationStudentPayload.Phase.class) == GraduationStudentPayload.Phase.END
                            && !header.isReadable() && end.trialSlot() == -1 && end.selected() == null && end.previous() == null
                            && end.openingCost() == 0,
                    "The owner END frame retires the session without a spell override or private counters");
        } finally { header.release(); }
        roundTrip(h, new GraduationWetPayload(dim, 731, UUID.randomUUID(), 10711));
        h.succeed();
    }

    @SuppressWarnings("unchecked")
    private static <T extends CustomPacketPayload> StreamCodec<FriendlyByteBuf,T> registeredCodec(T packet) {
        var codec = NetworkRegistry.getCodec(packet.type().id(), ConnectionProtocol.PLAY, PacketFlow.CLIENTBOUND);
        if (codec == null) throw new AssertionError("Missing clientbound PLAY codec for " + packet.type().id());
        return (StreamCodec<FriendlyByteBuf,T>) codec;
    }

    private static void assertPublicSceneLayout(GameTestHelper h, GraduationScenePayload scene) {
        var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(encoded(h, scene)));
        try {
            h.assertTrue(buf.readUUID().equals(scene.session()) && buf.readVarLong() == scene.revision()
                            && buf.readResourceLocation().equals(scene.dimension()) && buf.readEnum(GraduationScenePayload.Phase.class) == scene.phase()
                            && buf.readVarLong() == scene.phaseStart() && buf.readVarLong() == scene.sentAt()
                            && buf.readUUID().equals(scene.tutorUuid()) && buf.readVarInt() == scene.tutorId()
                            && buf.readUUID().equals(scene.horseUuid()) && buf.readVarInt() == scene.horseId() && buf.readVec3().equals(scene.centre()),
                    "The detailed public frame starts with the scene clock and the two visible actors");
            var tree = scene.tree();
            h.assertTrue(buf.readBoolean() && buf.readBlockPos().equals(tree.strikeBlock()) && buf.readEnum(Direction.class) == tree.strikeFace()
                            && buf.readVarInt() == tree.expectedStateId() && buf.readVec3().equals(tree.tiePoint()), "The near tree layout is unchanged");
            var field = scene.studentField();
            var cloud = field.cloud();
            h.assertTrue(buf.readBoolean() && buf.readBlockPos().equals(field.shelter().ground())
                            && buf.readEnum(StudentField.ShelterForm.class) == field.shelter().form() && buf.readVarLong() == field.shelter().since()
                            && buf.readVarInt() == cloud.attempt() && buf.readEnum(StudentField.CloudForm.class) == cloud.form()
                            && buf.readVarLong() == cloud.chantStart() && buf.readVarLong() == cloud.phaseStart() && buf.readVarLong() == cloud.formedAt()
                            && buf.readBoolean() && buf.readBlockPos().equals(field.hotspot().ground()) && buf.readVarLong() == field.hotspot().expiresAt()
                            && buf.readBoolean() && buf.readEnum(StudentField.Result.class) == field.outcome().method()
                            && buf.readVarLong() == field.outcome().passedAt() && !buf.isReadable(),
                    "Only the field, hotspot and result follow the visible actors in the detailed public frame");
        } finally { buf.release(); }
    }

    private static <T extends CustomPacketPayload> byte[] encoded(GameTestHelper h, T packet) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            registeredCodec(packet).encode(buf, packet);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            return bytes;
        } finally { buf.release(); }
    }

    private static <T extends CustomPacketPayload> T roundTrip(GameTestHelper h, T packet) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(encoded(h, packet)), h.getLevel().registryAccess());
        try {
            T received = registeredCodec(packet).decode(buf);
            h.assertTrue(received.equals(packet) && !buf.isReadable(), "The full registered wire frame round-trips " + packet.type().id());
            return received;
        } finally { buf.release(); }
    }

    @SuppressWarnings("unchecked")
    private static List<NegotiableNetworkComponent> registeredPlayVersions(Set<ResourceLocation> wanted) {
        // NeoForge's negotiation reply is built from this actual map. Inspect it without
        // creating a ClientConfigurationPacketListener, whose inherited API needs Minecraft on the client.
        try {
            var table = NetworkRegistry.class.getDeclaredField("PAYLOAD_REGISTRATIONS");
            table.setAccessible(true);
            var registered = (Map<ConnectionProtocol, Map<ResourceLocation, PayloadRegistration<?>>>) table.get(null);
            var query = ModdedNetworkQueryPayload.fromRegistry(registered);
            return query.queries().get(ConnectionProtocol.PLAY).stream().filter(c -> wanted.contains(c.id()))
                    .map(NegotiableNetworkComponent::new).toList();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot inspect the NeoForge PLAY registration advertisement", e);
        }
    }

    private static List<NegotiableNetworkComponent> advertisingVersion(List<NegotiableNetworkComponent> channels, String version) {
        return channels.stream().map(c -> new NegotiableNetworkComponent(c.id(), version, c.flow(), c.optional())).toList();
    }

    @GameTest(template = "empty")
    public static void previewRequiresAllThreeChannelsOnCurrentProtocol(GameTestHelper h) {
        var ids = Set.of(DiarySnapshotPayload.TYPE.id(), FieldStormPayload.TYPE.id(), FieldStormStrikePayload.TYPE.id());
        var channels = registeredPlayVersions(ids);
        h.assertTrue(channels.size() == ids.size() && channels.stream().allMatch(c -> !c.optional()
                        && c.flow().equals(Optional.of(PacketFlow.CLIENTBOUND)) && c.version().equals(CURRENT_PROTOCOL)),
                "The three required clientbound preview payloads advertise protocol " + CURRENT_PROTOCOL);
        var matching = NetworkComponentNegotiator.negotiate(channels, advertisingVersion(channels, CURRENT_PROTOCOL));
        h.assertTrue(matching.success() && matching.components().size() == ids.size(),
                "A matching peer can receive all three preview payloads");
        var incomplete = channels.stream().filter(c -> !c.id().equals(FieldStormStrikePayload.TYPE.id())).toList();
        h.assertFalse(NetworkComponentNegotiator.negotiate(channels, incomplete).success(),
                "A matching peer missing the strike payload is rejected");
        for (String old : List.of("40", "41", "42", "43", "teaser-1")) {
            h.assertFalse(NetworkComponentNegotiator.negotiate(channels, advertisingVersion(channels, old)).success(),
                    "Preview channels reject " + old);
        }
        h.succeed();
    }

    private GraduationProtocolGameTests() {}
}
