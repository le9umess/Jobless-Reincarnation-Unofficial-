package dev.joblessreincarnation.roa;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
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
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Real dialogue sessions with distinct in-memory connections. No changes to the test world's real era or op list. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaVoteGameTests {
    private static final String ASK = "dialogue.jobless_reincarnation.roa_timeskip.";
    private static final String MSG = "message.jobless_reincarnation.roa_timeskip.";

    private static final class Reader extends ServerPlayer implements AutoCloseable {
        private final List<NpcDialoguePayload> events = new ArrayList<>();
        private final EmbeddedChannel wire;
        boolean watching;

        Reader(ServerLevel level, UUID uuid, Vec3 feet) {
            super(level.getServer(), level, new GameProfile(uuid, "Vote" + uuid.toString().substring(0, 8)),
                    ClientInformation.createDefault());
            var link = new Connection(PacketFlow.SERVERBOUND);
            wire = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(level.getServer(), link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
            setPos(feet);
            setNoGravity(true);
            level.addNewPlayer(this);
            UUID id = UUID.randomUUID();
            var story = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(id, RoaProgress.Line.ESCORT))
                    .readLetter(id).arrive(id).admit().challenge().showMagic().appoint();
            for (int bit : List.of(1, 2, 4, 8, 16)) story = story.finish(bit);
            setData(ModAttachments.ROA, story);
            setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.ledger(story).dance().give(true).give(false));
        }

        @Override public boolean isSpectator() { return watching || super.isSpectator(); }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket c && c.payload() instanceof NpcDialoguePayload d) events.add(d);
        }

        boolean saw(String key) {
            return events.stream().anyMatch(m -> DialogueChannelChecks.hasPage(m, key));
        }

        NpcDialoguePayload question() {
            var message = events.getLast();
            if (message.mode() != NpcDialoguePayload.Mode.TALK) throw new AssertionError("Expected a question, got " + message);
            return message;
        }

        void answer(NpcDialoguePayload turn, int index) {
            NpcDialogues.answer(this, new NpcDialogueChoicePayload(turn.sessionId(), turn.revision(), index));
        }

        void choose(String key) {
            var turn = question();
            for (int i = 0; i < turn.choices().size(); i++) {
                if (DialogueChannelChecks.contains(turn.choices().get(i), ASK + key)) {
                    answer(turn, i);
                    return;
                }
            }
            throw new AssertionError("Missing " + key + " in " + turn);
        }

        @Override public void close() {
            NpcDialogues.logout(new PlayerEvent.PlayerLoggedOutEvent(this));
            serverLevel().removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
            getAdvancements().stopListening();
            wire.finishAndReleaseAll();
        }
    }

    private static final class Scene implements RoaVote.Context, AutoCloseable {
        final List<ServerPlayer> roster = new ArrayList<>();
        final Reader owner;
        final RoaActor eris;
        final ServerLevel level;
        int commits;
        boolean admin, forced, after, invalid;
        long time;

        Scene(GameTestHelper h) {
            level = h.getLevel();
            var spot = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(3, 2, 3)));
            eris = ModContent.ROA_ERIS.get().create(level);
            eris.setPos(spot);
            eris.setNoAi(true);
            h.assertTrue(level.addFreshEntity(eris), "Live estate speaker");
            owner = add(UUID.randomUUID(), spot.add(0, 0, 2));
        }

        Reader add(UUID id, Vec3 where) {
            var player = new Reader(level, id, where);
            roster.add(player);
            return player;
        }

        Reader remote() { return add(UUID.randomUUID(), eris.position().add(10, 0, 6)); }
        public List<ServerPlayer> online() { return roster; }
        public boolean available() { return !invalid; }
        public boolean after() { return after; }
        public boolean authorized(ServerPlayer p) { return admin && p == owner; }
        public long now() { return time; }
        public boolean advance(ServerPlayer p, boolean force) {
            if (p != owner || after || invalid) throw new AssertionError("Invalid era commit");
            commits++;
            after = true;
            forced = force;
            return true;
        }
        void open() { RoaVote.begin(owner, eris, this); poll(); }
        void poll() { RoaVote.tick(new ServerTickEvent.Post(() -> true, level.getServer())); }

        @Override public void close() {
            RoaVote.logout(new PlayerEvent.PlayerLoggedOutEvent(owner));
            for (var p : roster) if (p instanceof Reader r) r.close();
            eris.discard();
        }
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void quorumAndPermissionRules(GameTestHelper h) {
        h.assertTrue(RoaVote.mode(0, 0, true) == RoaVote.Mode.WAIT && RoaVote.mode(1, 0, true) == RoaVote.Mode.SOLO
                && RoaVote.mode(3, 0, false) == RoaVote.Mode.VOTE && RoaVote.mode(3, 1, false) == RoaVote.Mode.WAIT
                && RoaVote.mode(3, 1, true) == RoaVote.Mode.OFFER_FORCE, "Only ready players get a normal vote");
        h.assertTrue(RoaVote.privileged(true, 0) && RoaVote.privileged(false, 2)
                && !RoaVote.privileged(false, 1) && !RoaVote.privileged(false, 0), "Owner or explicit operator");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void soloStillConfirmsAndOldConfirmationCannotReplay(GameTestHelper h) {
        try (var s = new Scene(h)) {
            s.roster.add(new FakePlayer(s.level, new GameProfile(UUID.randomUUID(), "NotAVoter")));
            s.open();
            var old = s.owner.question();
            h.assertTrue(s.owner.saw(ASK + "confirm") && s.commits == 0, "One human, one confirmation");
            s.owner.choose("no");
            s.open();
            s.owner.answer(old, 0);
            h.assertTrue(s.commits == 0 && NpcDialogues.reading(s.owner), "A retired yes has no effect");
            var live = s.owner.question();
            s.owner.choose("yes");
            s.owner.answer(live, 0);
            s.open();
            h.assertTrue(s.commits == 1 && !s.forced && !NpcDialogues.reading(s.owner), "One ordinary commit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void everyConnectionVotesIncludingDistantSpectatorsWithoutTakingTheirOtherTurn(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var guest = s.add(UUID.randomUUID(), s.eris.position().add(1, 0, 2));
            var nether = s.level.getServer().getLevel(Level.NETHER);
            h.assertTrue(nether != null && nether != s.level, "A second dimension for the remote voter");
            var watcher = new Reader(nether, UUID.randomUUID(), new Vec3(.5, 80, .5));
            s.roster.add(watcher);
            watcher.watching = true;
            NpcDialogues.say(guest, s.eris, Component.literal("other"));
            var unrelated = guest.question();
            s.open();
            var first = s.owner.question();
            var remote = watcher.question();
            h.assertTrue(guest.question() == unrelated && remote.npcUuid().equals(watcher.getUUID())
                    && remote.dimension().equals(watcher.level().dimension().location())
                    && !first.sessionId().equals(remote.sessionId()), "Local anchors and independent sessions");
            watcher.answer(first, 0);
            s.owner.choose("agree");
            s.owner.answer(first, 0);
            guest.answer(unrelated, NpcDialogueChoicePayload.CLOSE);
            s.poll();
            guest.choose("agree");
            h.assertTrue(s.commits == 0 && NpcDialogues.reading(watcher), "Two out of three cannot decide");
            watcher.choose("agree");
            h.assertTrue(s.commits == 1 && !s.forced && !NpcDialogues.reading(watcher), "Last explicit consent decides");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void closeVetoExpiryAndReadinessChangeRetireTheWholeRound(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var guest = s.remote();
            s.open();
            guest.answer(guest.question(), NpcDialogueChoicePayload.CLOSE);
            s.owner.choose("agree");
            h.assertTrue(s.commits == 0 && s.owner.saw(MSG + "cancelled"), "ESC vetoes even before the next poll");
            s.open();
            guest.choose("decline");
            h.assertFalse(NpcDialogues.reading(s.owner), "Decline dismisses the peer's matching prompt");
            s.open();
            s.owner.choose("agree");
            s.time += RoaVote.TIMEOUT;
            guest.choose("agree");
            h.assertTrue(s.commits == 0 && s.owner.saw(MSG + "expired"), "Deadline is checked on the last answer");
            s.open();
            s.owner.choose("agree");
            s.owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            guest.choose("agree");
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(guest), "An earlier yes cannot freeze eligibility");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void joiningDyingOrReconnectingWithSameUuidVoidsPreviousVotes(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var original = s.remote();
            s.open();
            original.choose("agree");
            var id = original.getUUID();
            var spot = original.position();
            s.roster.remove(original);
            original.close();
            var rejoined = s.add(id, spot);
            s.owner.choose("agree");
            h.assertTrue(s.commits == 0 && s.owner.saw(MSG + "roster_changed"), "Same UUID, new entity and link");
            s.open();
            rejoined.choose("agree");
            var newcomer = s.remote();
            s.owner.choose("agree");
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(newcomer), "Join before the last vote");
            s.open();
            s.owner.choose("agree");
            rejoined.choose("agree");
            RoaVote.death(new LivingDeathEvent(s.owner, s.owner.damageSources().generic()));
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(newcomer), "Death revokes earlier consent");
            s.open();
            RoaVote.logout(new PlayerEvent.PlayerLoggedOutEvent(newcomer));
            h.assertFalse(NpcDialogues.reading(s.owner), "Logout before roster removal still invalidates the vote");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void forceRequiresTwoPrivateTurnsAndLiveAuthority(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var guest = s.remote();
            guest.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            s.open();
            h.assertTrue(s.owner.saw(MSG + "waiting") && !NpcDialogues.reading(s.owner)
                    && !NpcDialogues.reading(guest), "No public vote or force control before everybody is ready");
            s.admin = true;
            s.open();
            var first = s.owner.question();
            guest.answer(first, 1);
            s.owner.choose("force");
            s.poll();
            var second = s.owner.question();
            h.assertTrue(s.commits == 0 && !first.sessionId().equals(second.sessionId()) && !guest.saw(ASK + "vote"),
                    "Force is a private second confirmation");
            s.owner.answer(first, 1);
            guest.answer(second, 1);
            s.admin = false;
            s.owner.choose("force_yes");
            h.assertTrue(s.commits == 0, "Removed authority cannot commit");
            s.admin = true;
            s.open();
            s.owner.choose("force");
            s.poll();
            s.owner.choose("force_yes");
            s.owner.answer(second, 1);
            h.assertTrue(s.commits == 1 && s.forced && guest.saw(MSG + "forced")
                    && RoaStudy.read(guest).equals(RoaStudy.EMPTY), "Only the era owner handles personal catch-up");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void worldUnavailableAndUnrelatedReplacementNeverConsumeAConversation(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var guest = s.add(UUID.randomUUID(), s.eris.position().add(1, 0, 2));
            s.invalid = true;
            s.open();
            h.assertTrue(s.owner.saw(MSG + "unavailable") && !NpcDialogues.reading(guest), "Guard unknown era records");
            s.invalid = false;
            s.open();
            var retired = guest.question();
            var receipts = new java.util.concurrent.atomic.AtomicInteger();
            NpcDialogues.say(guest, s.eris, Component.literal("independent"),
                    new NpcDialogues.Option(Component.literal("complete"), receipts::incrementAndGet));
            var replacement = guest.question();
            s.owner.choose("agree");
            guest.answer(retired, 0);
            // The cancellation is a narration, not a replacement TALK. Prove the independent
            // session is still actionable by answering its original revision, even after the notice.
            h.assertTrue(guest.saw(MSG + "cancelled") && NpcDialogues.reading(guest)
                            && receipts.get() == 0 && s.commits == 0,
                    "Revoking a ballot never closes or accepts a newer conversation");
            guest.answer(replacement, 0);
            h.assertTrue(receipts.get() == 1 && !NpcDialogues.reading(guest) && s.commits == 0,
                    "Only the answer to the replacement session is accepted");
            s.open();
            s.owner.choose("agree");
            s.invalid = true;
            guest.choose("agree");
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(guest), "A late world change blocks commit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void lateAdministratorNeedsAtLeastOneRealReadyPlayerAndTwoConfirmations(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var speaker = Component.literal("Diary");
            s.owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            s.admin = true;
            RoaVote.request(s.owner, speaker, s, true);
            s.poll();
            h.assertTrue(s.owner.saw(MSG + "nobody_ready") && !NpcDialogues.reading(s.owner)
                    && s.commits == 0, "No operator skips the whole arc in an untouched world");
            var ready = s.remote();
            s.admin = false;
            RoaVote.request(s.owner, speaker, s, true);
            s.poll();
            h.assertFalse(NpcDialogues.reading(s.owner), "The command cannot promote an unprivileged guest");
            s.admin = true;
            RoaVote.request(s.owner, speaker, s, true);
            s.poll();
            s.owner.choose("force");
            s.poll();
            h.assertTrue(s.owner.saw(MSG + "force_count") && !NpcDialogues.reading(ready) && s.commits == 0,
                    "The second private confirmation must explain the number of affected players");
            ready.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            s.owner.choose("force_yes");
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(s.owner), "Recheck the qualifying player at commit");
            var history = RoaStory.read(ready);
            ready.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY.ledger(history).dance().give(true).give(false));
            RoaVote.request(s.owner, speaker, s, true);
            s.poll();
            s.owner.choose("force");
            s.poll();
            s.owner.choose("force_yes");
            h.assertTrue(s.commits == 1 && s.forced, "A late operator can help a ready group");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaVote")
    public static void aReadyGroupDoesNotGetAZeroWaitingWarningOrAForcedPublicPoll(GameTestHelper h) {
        try (var s = new Scene(h)) {
            var peer = s.remote();
            s.admin = true;
            RoaVote.request(s.owner, s.eris.getName(), s, true);
            s.poll();
            h.assertTrue(s.owner.saw(ASK + "confirm") && !s.owner.saw(MSG + "waiting")
                    && !NpcDialogues.reading(peer), "All ready: keep the command private with an accurate preface");
            s.owner.choose("force");
            s.poll();
            h.assertTrue(s.owner.saw(ASK + "force_confirm") && !s.owner.saw(MSG + "force_count")
                    && s.commits == 0, "Second confirmation has no invented group left behind");
            peer.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            s.owner.choose("force_yes");
            h.assertTrue(s.commits == 0 && !NpcDialogues.reading(s.owner),
                    "Never advance on a warning that missed a newly affected player");
        }
        try (var s = new Scene(h)) {
            var peer = s.remote();
            s.admin = true;
            s.open();
            s.owner.choose("force");
            s.poll();
            h.assertTrue(!s.owner.saw(MSG + "force_count") && !NpcDialogues.reading(peer),
                    "The normal vote's override also avoids a zero warning");
            s.owner.choose("force_yes");
            h.assertTrue(s.commits == 1 && s.forced, "A fresh confirmation still works");
        }
        h.succeed();
    }

    private RoaVoteGameTests() {}
}
