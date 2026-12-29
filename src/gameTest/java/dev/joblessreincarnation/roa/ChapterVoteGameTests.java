package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.naming.PlayerNaming;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.TurningPointCountdownPayload;
import dev.joblessreincarnation.network.TurningPointCountdownPayload.Stage;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterVoteGameTests {
    private static final String ASK = "dialogue.jobless_reincarnation.tp1.";
    private static final String MSG = "message.jobless_reincarnation.tp1.";

    private static final class Reader extends ServerPlayer implements AutoCloseable {
        private final EmbeddedChannel wire;
        final List<NpcDialoguePayload> turns = new ArrayList<>();
        final List<TurningPointCountdownPayload> banners = new ArrayList<>();
        final List<Component> notices = new ArrayList<>();
        boolean watching;

        Reader(ServerLevel world, UUID id, Vec3 feet) {
            super(world.getServer(), world, new GameProfile(id, "Chapter" + id.toString().substring(0, 8)),
                    ClientInformation.createDefault());
            var link = new Connection(PacketFlow.SERVERBOUND);
            wire = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(world.getServer(), link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            setPos(feet);
            setNoGravity(true);
            world.addNewPlayer(this);
            setData(ModAttachments.NAMING, PlayerNaming.UNKNOWN);
        }

        @Override public boolean isSpectator() { return watching || super.isSpectator(); }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket c) {
                if (c.payload() instanceof NpcDialoguePayload turn) turns.add(turn);
                if (c.payload() instanceof TurningPointCountdownPayload banner) banners.add(banner);
            } else if (packet instanceof ClientboundSystemChatPacket chat) notices.add(chat.content());
        }

        NpcDialoguePayload question() {
            var turn = turns.getLast();
            if (turn.mode() != NpcDialoguePayload.Mode.TALK) throw new AssertionError("Expected a voting dialogue");
            return turn;
        }

        void choose(String key) {
            var turn = question();
            for (int i = 0; i < turn.choices().size(); i++) {
                if (DialogueChannelChecks.contains(turn.choices().get(i), ASK + key)) {
                    answer(turn, i);
                    return;
                }
            }
            throw new AssertionError("No option " + key + " in " + turn);
        }

        void answer(NpcDialoguePayload prompt, int index) {
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                    new NpcDialogueChoicePayload(prompt.sessionId(), prompt.revision(), index)));
        }

        boolean saw(String key) { return notices.stream().anyMatch(c -> DialogueChannelChecks.contains(c, MSG + key)); }

        @Override public void close() {
            NpcDialogues.logout(new PlayerEvent.PlayerLoggedOutEvent(this));
            serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
            getAdvancements().stopListening();
            wire.finishAndReleaseAll();
        }
    }

    private static final class Run implements ChapterVote.Context, AutoCloseable {
        final ServerLevel level;
        final Reader owner;
        final Reader peer;
        final TurningPointSite site;
        final List<ServerPlayer> roster = new ArrayList<>();
        final Set<UUID> unsafe = new HashSet<>();
        long clock;
        boolean force, reject, gathering, sealed = true, after = true;
        int begins;
        List<UUID> travellers = List.of();

        Run(GameTestHelper h) {
            this(h, h.getLevel());
        }

        Run(GameTestHelper h, ServerLevel peerLevel) {
            level = h.getLevel();
            if (peerLevel == null) throw new AssertionError("Expected the requested voter dimension");
            var city = h.absolutePos(BlockPos.ZERO);
            var meadow = SceneSite.NORTH.destination(city);
            site = TurningPointSite.plan(city, Vec3.atBottomCenterOf(meadow), SceneSite.NORTH, pos -> true);
            if (site == null) throw new AssertionError("Expected a meadow reservation");
            owner = reader(h.absolutePos(new BlockPos(3, 2, 3)), UUID.randomUUID());
            var peerFeet = peerLevel == level ? Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 3))) : new Vec3(.5, 80, .5);
            peer = new Reader(peerLevel, UUID.randomUUID(), peerFeet);
            roster.add(peer);
            completeOmen(owner);
        }

        private Reader reader(BlockPos at, UUID uuid) {
            var reader = new Reader(level, uuid, Vec3.atBottomCenterOf(at));
            roster.add(reader);
            return reader;
        }

        Reader login(UUID uuid) {
            var reader = reader(owner.blockPosition().east(2), uuid);
            ChapterVote.login(new PlayerEvent.PlayerLoggedInEvent(reader));
            return reader;
        }

        void logout(Reader reader) {
            ChapterVote.logout(new PlayerEvent.PlayerLoggedOutEvent(reader));
            roster.remove(reader);
            reader.close();
        }

        boolean offer(boolean forceShortcut) { return ChapterVote.offer(owner, site, forceShortcut, this); }

        void start() {
            if (!offer(false)) throw new AssertionError("Could not offer the chapter");
            owner.choose("vote.start_choice");
        }

        void tick(long at) {
            clock = at;
            ChapterVote.tick(new ServerTickEvent.Post(() -> true, level.getServer()));
        }

        @Override public List<ServerPlayer> online() { return roster; }
        @Override public long now() { return clock; }
        @Override public boolean eligible(ServerPlayer caller, TurningPointSite site) {
            return caller == owner && site == this.site && sealed && after
                    && LegacyOmenNotice.completed(RoaStory.read(caller), RoaStudy.read(caller));
        }
        @Override public boolean atMeadow(ServerPlayer caller, TurningPointSite site) { return eligible(caller, site); }
        @Override public boolean siteReady(ServerPlayer caller, TurningPointSite site) { return eligible(caller, site); }
        @Override public boolean mayForce(ServerPlayer caller) { return caller == owner && force; }
        @Override public boolean ready(ServerPlayer p) {
            return p.isAlive() && !unsafe.contains(p.getUUID()) && RoaStory.read(p).ride().isEmpty();
        }
        @Override public boolean journeyActive() { return gathering; }
        @Override public boolean begin(ServerPlayer caller, TurningPointSite site, UUID session, ChapterBallot ballot) {
            if (caller != owner || site != this.site || ballot.phase() != ChapterBallot.Phase.READY
                    || ChapterVote.active(level.getServer())) throw new AssertionError("Handoff owns only a ready batch");
            begins++;
            travellers = ballot.travellers();
            for (UUID id : travellers) {
                var reader = (Reader) roster.stream().filter(p -> p.getUUID().equals(id)).findFirst().orElseThrow();
                var clear = reader.banners.getLast();
                if (!clear.session().equals(session) || clear.stage() != Stage.CLEAR)
                    throw new AssertionError("Countdown must clear before handoff");
            }
            gathering = !reject;
            return gathering;
        }

        @Override public void close() {
            ChapterVote.logout(new PlayerEvent.PlayerLoggedOutEvent(owner));
            ChapterVote.tick(new ServerTickEvent.Post(() -> true, level.getServer()));
            for (var player : List.copyOf(roster)) {
                if (player instanceof Reader reader) reader.close();
            }
        }
    }

    private static void completeOmen(ServerPlayer player) {
        var journey = UUID.randomUUID();
        var progress = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(journey, RoaProgress.Line.ESCORT))
                .readLetter(journey).arrive(journey).admit().challenge().showMagic().appoint();
        for (int course : List.of(1, 2, 4, 8, 16)) progress = progress.finish(course);
        player.setData(ModAttachments.ROA, progress);
        player.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.ledger(progress).dance().give(true).give(false)
                .align().birthday().claim().omen());
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void acceptsLiveVotesFromUnqualifiedSpectatorsAndWaitsForAnOccupiedReader(GameTestHelper h) {
        try (var run = new Run(h, h.getLevel().getServer().getLevel(Level.NETHER))) {
            run.peer.watching = true;
            run.peer.setData(ModAttachments.NAMING, PlayerNaming.NEW);
            run.start();
            h.assertTrue(run.peer.turns.isEmpty() && !LegacyOmenNotice.completed(RoaStory.read(run.peer), RoaStudy.read(run.peer)),
                    "A naming screen defers this unqualified spectator's question");
            var opener = run.owner.question();
            run.owner.choose("vote.agree");
            h.assertTrue(run.owner.banners.isEmpty(), "The owner's yes does not replace the spectator's vote");

            run.peer.setData(ModAttachments.NAMING, PlayerNaming.UNKNOWN);
            run.tick(100);
            var remote = run.peer.question();
            h.assertTrue(remote.dimension().equals(Level.NETHER.location()) && remote.npcUuid().equals(run.peer.getUUID())
                    && !remote.sessionId().equals(opener.sessionId()), "A remote spectator receives their own bound turn");
            run.peer.answer(opener, 0);
            h.assertTrue(NpcDialogues.reading(run.peer) && run.peer.banners.isEmpty(),
                    "A real connection cannot answer another reader's turn");
            run.peer.choose("vote.agree");
            h.assertValueEqual(run.peer.banners.getFirst().remainingTicks(), 300, "Full countdown starts at the last real yes");
            run.tick(399);
            h.assertValueEqual(run.begins, 0, "No gathering before the deadline");
            run.tick(400);
            h.assertValueEqual(run.begins, 1, "Gather exactly once");
            h.assertValueEqual(run.travellers, List.of(run.owner.getUUID(), run.peer.getUUID()),
                    "Attendance preserves the order of the consenting accounts");
            h.assertTrue(RoaStory.read(run.peer).equals(RoaProgress.EMPTY) && RoaStudy.read(run.peer).equals(RoaStudy.EMPTY),
                    "An unqualified spectator can travel without acquiring anyone's story flags");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void closedAndExpiredVotesDeterAnyCountdown(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.start();
            run.peer.answer(run.peer.question(), NpcDialogueChoicePayload.CLOSE);
            run.tick(1);
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && run.owner.banners.isEmpty(),
                    "Closing a displayed vote cancels the entire ballot");
        }
        try (var run = new Run(h)) {
            run.start();
            run.owner.choose("vote.agree");
            run.peer.choose("vote.disagree");
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && run.owner.saw("vote.disagreed")
                    && run.owner.banners.isEmpty(), "A different voter's refusal vetoes the entire ballot");
        }
        try (var run = new Run(h)) {
            run.start();
            run.owner.choose("vote.agree");
            run.clock = 1200;
            run.peer.choose("vote.agree");
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && run.owner.saw("vote.expired") && run.begins == 0,
                    "A final response exactly at tick 1200 is too late");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void ordinaryLateAndReconnectedReadersAreNotPulledAndGetPrivateNotice(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.start();
            run.owner.choose("vote.agree");
            run.peer.choose("vote.agree");
            run.tick(40);
            var late = run.login(UUID.randomUUID());
            var originalPeerId = run.peer.getUUID();
            run.logout(run.peer);
            var reconnected = run.login(originalPeerId);
            h.assertTrue(late.saw("sync_late_joined") && reconnected.saw("sync_late_joined")
                    && !run.owner.saw("sync_late_joined"), "The early late notice is private to those connections");
            run.tick(300);
            h.assertTrue(late.banners.isEmpty() && reconnected.banners.isEmpty(),
                    "Neither an unvoted newcomer nor a replacement connection gets a countdown");
            h.assertValueEqual(run.travellers, List.of(run.owner.getUUID()), "Approve once and keep the original live attendees");
            h.assertTrue(RoaStudy.read(late).equals(RoaStudy.EMPTY) && RoaStudy.read(reconnected).equals(RoaStudy.EMPTY),
                    "The late notice does not mark an omen or an arrival");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void forceNeedsANewConfirmationForARosterChangeAndWarnsNewcomersForFifteenSeconds(GameTestHelper h) {
        try (var run = new Run(h)) {
            h.assertFalse(run.offer(true), "Ordinary players cannot use the force shortcut");
            run.force = true;
            h.assertTrue(run.offer(true), "An authorized player can open the force proposal");
            run.owner.choose("force.choice");
            var previous = run.owner.question();
            run.peer.answer(previous, 0);
            h.assertTrue(run.owner.banners.isEmpty() && NpcDialogues.reading(run.owner) && !NpcDialogues.reading(run.peer),
                    "The force confirmation belongs exclusively to the initiator's turn");
            run.login(UUID.randomUUID());
            run.owner.choose("force.confirm_yes");
            h.assertTrue(run.owner.banners.isEmpty() && !run.owner.question().sessionId().equals(previous.sessionId()),
                    "The first confirmation is stale after the roster changes");
            run.owner.answer(previous, 0);
            run.owner.choose("force.confirm_yes");
            run.unsafe.add(run.peer.getUUID());
            run.tick(300);
            h.assertValueEqual(run.owner.banners.getLast().stage(), Stage.WAITING, "An unsafe peer keeps the forced run waiting");
            run.tick(600);

            var warned = run.login(UUID.randomUUID());
            h.assertValueEqual(warned.banners.getFirst().remainingTicks(), 300,
                    "A tick-600 login receives its first full notice immediately");
            run.tick(601);
            var tooLate = run.login(UUID.randomUUID());
            h.assertTrue(tooLate.banners.isEmpty(), "A tick-601 login cannot receive the full notice before the cap");
            run.tick(899);
            h.assertValueEqual(run.begins, 0, "The deadline guest is still waiting for the last tick");
            run.tick(900);
            h.assertTrue(run.travellers.contains(warned.getUUID()) && !run.travellers.contains(tooLate.getUUID())
                    && !run.travellers.contains(run.peer.getUUID()), "Gather only warned and safe players at the deadline");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void initiatorCanRecoverDuringTheWaitButAnUnsafeForcedInitiatorCancels(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.start();
            run.owner.choose("vote.agree");
            run.peer.choose("vote.agree");
            run.owner.setHealth(0);
            ChapterVote.death(new LivingDeathEvent(run.owner, run.owner.damageSources().generic()));
            run.tick(300);
            h.assertTrue(ChapterVote.active(run.level.getServer()) && run.owner.banners.getLast().waiting() == 1,
                    "An initiator awaiting respawn retains the approved run");
            run.owner.setHealth(run.owner.getMaxHealth());
            ChapterVote.respawn(new PlayerEvent.PlayerRespawnEvent(run.owner, false));
            run.tick(900);
            h.assertValueEqual(run.begins, 1, "Recovery on the last safe tick still gathers everyone");
        }
        try (var run = new Run(h)) {
            run.force = true;
            run.offer(true);
            run.owner.choose("force.choice");
            run.owner.choose("force.confirm_yes");
            run.unsafe.add(run.owner.getUUID());
            run.tick(900);
            h.assertTrue(run.begins == 0 && run.peer.banners.getLast().stage() == Stage.CLEAR
                    && run.owner.saw("gather.cancelled_unsafe"), "Force cannot leave without a safe initiator");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void aFailedHandoffReleasesTheChapterAndStaleVotesCannotReachTheNextBatch(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.reject = true;
            run.start();
            var stale = run.owner.question();
            run.owner.choose("vote.agree");
            run.peer.choose("vote.agree");
            run.tick(300);
            h.assertTrue(run.begins == 1 && !ChapterVote.active(run.level.getServer())
                    && run.owner.saw("gather.cancelled_site"), "Rejected gathering released its own batch");

            run.reject = false;
            run.start();
            var current = run.owner.question();
            run.owner.answer(stale, 0);
            run.owner.answer(stale, NpcDialogueChoicePayload.CLOSE);
            h.assertTrue(!stale.sessionId().equals(current.sessionId()) && run.owner.question().equals(current),
                    "A replayed yes or close cannot change a replacement vote");
            run.peer.choose("vote.agree");
            h.assertValueEqual(run.owner.banners.getLast().stage(), Stage.CLEAR, "The current initiator still needs to vote");
            run.owner.choose("vote.agree");
            run.tick(600);
            run.tick(601);
            h.assertValueEqual(run.begins, 2, "Exactly one handoff per authorized batch");
            h.assertFalse(run.offer(false), "The journey's reservation blocks another proposal after a successful handoff");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void restartingTheVoteServiceClosesOnlyItsOwnQuestion(GameTestHelper h) {
        try (var run = new Run(h)) {
            var unrelated = NpcDialogues.personal(run.peer, Component.literal("Lesson"), Component.literal("Independent turn"),
                    new NpcDialogues.Option(Component.literal("Close lesson"), () -> {}));
            run.start();
            var previous = run.owner.question();
            h.assertTrue(unrelated != null && unrelated.open(), "The vote cannot take a busy reader's dialogue");
            ChapterVote.stopping(new ServerStoppingEvent(run.level.getServer()));
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && !NpcDialogues.reading(run.owner) && unrelated.open(),
                    "Stopping the service dismisses only its own turn");
            unrelated.dismiss();

            run.start();
            run.owner.answer(previous, 0);
            run.peer.choose("vote.agree");
            h.assertTrue(run.owner.banners.isEmpty() && NpcDialogues.reading(run.owner),
                    "Consent before service restart is never restored");
            run.owner.choose("vote.agree");
            run.tick(300);
            h.assertValueEqual(run.begins, 1, "A freshly approved vote still runs");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void aSameAccountReconnectBeforeApprovalRevokesTheOriginalVote(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.start();
            run.owner.choose("vote.agree");
            var previous = run.peer.question();
            var uuid = run.peer.getUUID();
            run.logout(run.peer);
            var replacement = run.login(uuid);
            run.tick(1);
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && run.owner.saw("vote.roster_changed")
                    && run.begins == 0, "The original votes cannot survive a connection change before approval");

            run.start();
            var next = replacement.question();
            replacement.answer(previous, 0);
            run.owner.choose("vote.agree");
            h.assertTrue(replacement.question().equals(next) && replacement.banners.isEmpty(),
                    "The replacement connection must answer its new dialogue");
            replacement.choose("vote.agree");
            run.tick(301);
            h.assertValueEqual(run.travellers, List.of(run.owner.getUUID(), uuid),
                    "The replacement can participate after responding to a fresh ballot");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void forceCannotBorrowAnotherPlayersOmenOrAnExpiredPermission(GameTestHelper h) {
        try (var run = new Run(h)) {
            run.force = true;
            completeOmen(run.peer);
            run.owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.align());
            h.assertFalse(run.offer(true), "An authorized host cannot borrow another account's omen");
            completeOmen(run.owner);

            h.assertTrue(run.offer(true), "A qualified host can open the force proposal");
            run.owner.choose("force.choice");
            run.force = false;
            run.owner.choose("force.confirm_yes");
            h.assertTrue(!ChapterVote.active(run.level.getServer()) && run.owner.banners.isEmpty(),
                    "Authority lost while reading the second confirmation never starts countdown");

            run.force = true;
            run.offer(true);
            run.owner.choose("force.choice");
            run.owner.choose("force.confirm_yes");
            run.force = false;
            run.tick(300);
            h.assertTrue(run.begins == 0 && run.owner.banners.getLast().stage() == Stage.CLEAR
                    && !ChapterVote.active(run.level.getServer()), "Authority lost before gathering invalidates a forced run");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void fakePlayersNeitherOpenNorFillASlotEvenWhenTheInitiatorHasOmen(GameTestHelper h) {
        try (var run = new Run(h)) {
            var fake = new FakePlayer(run.level, new GameProfile(UUID.randomUUID(), "NotAChapterVoter"));
            run.roster.add(fake);
            h.assertFalse(ChapterVote.offer(fake, run.site, false, run), "A test fake is not a voting initiator");
            run.start();
            run.owner.choose("vote.agree");
            run.peer.choose("vote.agree");
            run.tick(300);
            h.assertValueEqual(run.travellers, List.of(run.owner.getUUID(), run.peer.getUUID()),
                    "The actual connected voters need no answer or attendance from the fake");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void losingWorldOrInitiatorEligibilityAfterApprovalCancelsBeforeHandoff(GameTestHelper h) {
        for (int changed = 0; changed < 3; changed++) {
            try (var run = new Run(h)) {
                run.start();
                run.owner.choose("vote.agree");
                run.peer.choose("vote.agree");
                switch (changed) {
                    case 0 -> run.sealed = false;
                    case 1 -> run.after = false;
                    case 2 -> run.owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.align());
                    default -> throw new AssertionError();
                }
                run.tick(300);
                h.assertTrue(run.begins == 0 && !ChapterVote.active(run.level.getServer())
                        && run.owner.banners.getLast().stage() == Stage.CLEAR,
                        "Ready participants cannot bypass the world, era or initiator's witness check: " + changed);
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterVote")
    public static void forcedRunWaitsForACoachPassengerWithoutChangingTheirRideOrProgress(GameTestHelper h) {
        try (var run = new Run(h)) {
            completeOmen(run.peer);
            var ride = new RoaProgress.Ride(UUID.randomUUID(), RoaProgress.Line.TO_BUENA);
            var riding = RoaStory.read(run.peer).board(ride);
            var study = RoaStudy.read(run.peer);
            h.assertTrue(riding.ride().isPresent(), "The remote participant has an active coach receipt");
            run.peer.setData(ModAttachments.ROA, riding);

            run.force = true;
            run.offer(true);
            run.owner.choose("force.choice");
            run.owner.choose("force.confirm_yes");
            run.tick(300);
            h.assertTrue(run.begins == 0 && run.owner.banners.getLast().stage() == Stage.WAITING,
                    "An unsafe ride gets the normal window to finish");
            run.tick(900);
            h.assertValueEqual(run.travellers, List.of(run.owner.getUUID()), "The unsafe passenger stays behind");
            h.assertTrue(RoaStory.read(run.peer).equals(riding) && RoaStudy.read(run.peer).equals(study)
                    && run.peer.banners.getLast().stage() == Stage.CLEAR,
                    "The vote did not dismount the passenger or change their existing record");
        }
        h.succeed();
    }

    private ChapterVoteGameTests() {}
}
