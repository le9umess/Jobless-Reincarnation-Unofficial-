package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad.Plan;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Two registered server players with in-memory connections on an isolated inland pad. The first escort has a single owner, even with a late visitor nearby.
 * Only the admission, straight road and original walking pair are staged. Server ticks own both AI and conversation. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FireEscortRoadGameTests {
    private static final String ROAD = FirstFire.LINE + "road_talk.";
    private static final String CONTINUE = "dialogue.jobless_reincarnation.journey.road.choice.continue";
    private static final String TOO_FAR = "message.jobless_reincarnation.migurd.move_closer";
    private static final TicketType<UUID> PAD = TicketType.create("jr_first_road_talk", UUID::compareTo, 2400);

    @GameTest(template = "empty", batch = "fireRoadGuideTalk", timeoutTicks = 2400)
    public static void guidePausesForOneReaderAndContinuesAfterFiveSeconds(GameTestHelper h) {
        new Round(h, Step.TRAVELLING).start();
    }

    @GameTest(template = "empty", batch = "fireRoadErisTalk", timeoutTicks = 2400)
    public static void erisCanBeDismissedAfterTheWarningWithoutChangingEitherVisit(GameTestHelper h) {
        new Round(h, Step.CLEARED).start();
    }

    private enum Phase { WARM, WALK, READ, RESUME }

    private static final class Round implements GameTestListener {
        final GameTestHelper h;
        final ServerLevel w;
        final Step step;
        final DemonAtlas atlas;
        final ChunkPos chunk;
        final BlockPos centre;
        final UUID ticket = UUID.randomUUID();
        final List<BlockPos> floor = new ArrayList<>();
        final List<Path> privateFiles = new ArrayList<>();
        final Map<ServerLevel,FirstFireParty> casts;
        final Map<ServerLevel,FireConversation> active;
        Phase phase = Phase.WARM;
        boolean held, closed;
        AutoCloseable first, second;
        MigurdVisitAdmission.Scope admission;
        CampLessonProbe owner, peer;
        FirstFireProgress before, late;
        FirstFireParty pair;
        FireConversation talk;
        RuijerdActor guide;
        RoaActor eris;
        Mob speaker;
        NpcDialoguePayload turn;
        long since;
        Vec3 man, girl;
        Vec3 settledMan, settledGirl;

        @SuppressWarnings("unchecked")
        Round(GameTestHelper h, Step step) {
            this.h = h;
            this.step = step;
            w = h.getLevel();
            h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld(),
                    "Only an isolated GameTest overworld");
            atlas = new DemonAtlas(w.getSeed());
            var mark = atlas.marks().get(1);
            chunk = new ChunkPos(mark.x() >> 4, mark.z() >> 4);
            centre = chunk.getMiddleBlockPosition(220);
            try {
                casts = (Map<ServerLevel,FirstFireParty>) field(FirstFire.class, "CAST").get(null);
                active = (Map<ServerLevel,FireConversation>) field(FirstFire.class, "ACTIVE").get(null);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }

        void start() {
            h.testInfo.addListener(this);
            var source = w.getChunkSource();
            source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, chunk, 4, ticket, false);
            held = true;
            h.onEachTick(this::tick);
        }

        private void tick() {
            if (closed) return;
            try {
                if (phase == Phase.WARM) {
                    h.assertTrue(h.getTick() < 2080, "First road did not warm");
                    if (w.areEntitiesLoaded(chunk.toLong()) && w.isPositionEntityTicking(centre)
                            && NpcLoadedChunks.ready(w, new AABB(centre).inflate(47, 0, 47))) stage();
                    return;
                }
                h.assertTrue(talk.present() && talk.progress().equals(before) && FirstFire.guiding(owner)
                        && !FirstFire.engaged(peer) && pair.guard() == guide && pair.eris() == eris
                        && !NpcDialogues.reading(peer), "The same first escort remains private and live");
                long elapsed = w.getGameTime() - since;
                if (phase == Phase.READ) {
                    reading(elapsed);
                    return;
                }
                h.assertTrue(elapsed < 70, "Both actors must make forward progress in " + phase);
                if (guide.getZ() - man.z <= .04 || eris.getZ() - girl.z <= .04) return;
                if (phase == Phase.WALK) {
                    beginReading();
                } else if (guide.getZ() - man.z > .35 && eris.getZ() - girl.z > .35) {
                    h.assertFalse(NpcDialogues.reading(owner), "No automatic reopening");
                    receipts();
                    close();
                    h.succeed();
                }
            } catch (Exception ex) {
                throw new IllegalStateException("First escort " + step + "/" + phase + " at " + w.getGameTime(), ex);
            }
        }

        private void stage() throws Exception {
            h.assertTrue(!casts.containsKey(w) && !active.containsKey(w)
                    && w.getEntities((Entity)null, new AABB(centre).inflate(6, 3, 16)).isEmpty(),
                    "Never replace an active outing or existing actors");
            for (var cell : BlockPos.betweenClosed(centre.offset(-4,-1,-6), centre.offset(4,-1,16))) {
                h.assertTrue(w.getBlockState(cell).is(Blocks.AIR), "Vacant isolated road");
                floor.add(cell.immutable());
                w.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            }
            // Use the registered CampLessonProbes and cleanup from the same fixture as FirstFireHandoffGameTests.
            var type = Class.forName(MigurdDirectorGameTests.class.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            var probe = field(type, "p");
            first = (AutoCloseable) ctor.newInstance(w, centre.west());
            owner = (CampLessonProbe) probe.get(first);
            track(owner);
            second = (AutoCloseable) ctor.newInstance(w, centre.east());
            peer = (CampLessonProbe) probe.get(second);
            track(peer);
            owner.stand(centre.west().getBottomCenter().add(0,0,.35), -90);
            peer.stand(centre.east().getBottomCenter().add(0,0,.35), 90);
            admission = MigurdVisitAdmission.open(w, atlas, owner, peer, MigurdProgress.Step.GATE);
            before = FirstFireProgress.read(owner);
            for (var s : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                                 Step.TRAVELLING, Step.WARNED, Step.CLEARED)) {
                before = before.advance(owner, s);
                if (s == step) break;
            }
            late = FirstFireProgress.read(peer);
            FirstFire.arrived(owner);
            FirstFire.arrived(peer);
            var path = IntStream.rangeClosed(-4, 15).mapToObj(z -> centre.offset(0,0,z)).toList();
            var route = new Plan(path, 16, 18);
            pair = new FirstFireParty(owner, CompletableFuture.completedFuture(route));
            guide = Objects.requireNonNull(ModContent.RUIJERD.get().create(w));
            eris = Objects.requireNonNull(ModContent.ROA_ERIS.get().create(w));
            guide.setUUID(pair.guardId);
            eris.setUUID(pair.erisId);
            eris.grow();
            guide.campPose(CampPose.WALK);
            eris.campPose(CampPose.WALK);
            FirstFireParty.face(guide, centre.south(2), 0);
            FirstFireParty.face(eris, centre.north(2), 0);
            field(FirstFireParty.class, "guard").set(pair, guide);
            field(FirstFireParty.class, "eris").set(pair, eris);
            field(FirstFireParty.class, "awake").setBoolean(pair, true);
            h.assertTrue(w.addFreshEntity(guide) && w.addFreshEntity(eris) && pair.live() && !pair.atCamp(),
                    "Live original actors on the road");
            h.assertTrue(casts.putIfAbsent(w, pair) == null, "Exclusive cast");
            talk = new FireConversation(owner, pair, before);
            h.assertTrue(active.putIfAbsent(w, talk) == null, "Exclusive escort");
            var road = new FireEscort(talk, route);
            field(FireConversation.class, "road").set(talk, road);
            road.start();
            speaker = step == Step.TRAVELLING ? guide : eris;
            receipts();
            watch(Phase.WALK);
        }

        private void watch(Phase next) {
            man = guide.position();
            girl = eris.position();
            since = w.getGameTime();
            phase = next;
        }

        private void click(CampLessonProbe p, Mob target) {
            h.assertTrue(NpcDialogues.validSpeaker(p, target), "Reach and sight before a real main-hand click");
            var hit = NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(
                    p, InteractionHand.MAIN_HAND, target, Vec3.ZERO));
            h.assertTrue(hit.isCanceled(), "Real actor interaction consumed");
        }

        private NpcDialoguePayload open(Mob target, int line) {
            var key = target == guide ? "ruijerd" : "eris";
            int count = owner.received(NpcDialoguePayload.class).size();
            click(owner, target);
            h.assertTrue(NpcDialogues.reading(owner) && owner.received(NpcDialoguePayload.class).size() == count + 1,
                    "Precise click must open the conversation without relying on a fallback");
            var fallback = NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(
                    owner, InteractionHand.MAIN_HAND, target));
            h.assertTrue(fallback.isCanceled() && NpcDialogues.reading(owner)
                    && owner.received(NpcDialoguePayload.class).size() == count + 1,
                    "One TALK through both right-click paths, expected " + key + "." + line);
            var message = owner.lastTurn();
            h.assertTrue(message.mode() == NpcDialoguePayload.Mode.TALK && message.npcId() == target.getId()
                    && message.npcUuid().equals(target.getUUID()) && NpcDialogues.hasReader(target)
                    && (DialogueChannelChecks.contains(message.speaker(), FirstFire.SPEAKER + key)
                        || message.speaker().equals(target.getName()))
                    && message.pages().size() == 1 && DialogueChannelChecks.hasPage(message, ROAD + key + "." + line)
                    && message.choices().size() == 1 && DialogueChannelChecks.contains(message.choices().getFirst(), CONTINUE),
                    "The clicked actor, matching private line and only Continue: " + message);
            return message;
        }

        private void answer(NpcDialoguePayload page, int choice) {
            owner.answer(page, choice);
            var last = owner.lastTurn();
            h.assertTrue(!NpcDialogues.reading(owner) && last.mode() == NpcDialoguePayload.Mode.CLOSE
                    && last.sessionId().equals(page.sessionId()), "Close only the selected road turn");
        }

        private void beginReading() throws Exception {
            owner.setShiftKeyDown(true);
            int count = owner.received(NpcDialoguePayload.class).size();
            try {
                click(owner, speaker);
                h.assertTrue(!NpcDialogues.reading(owner) && owner.received(NpcDialoguePayload.class).size() == count,
                        "Sneaking neither talks nor consumes a road line");
            } finally {
                owner.setShiftKeyDown(false);
            }
            turn = open(speaker, 1);
            click(peer, speaker);
            h.assertTrue(owner.lastTurn() == turn && !NpcDialogues.reading(peer)
                    && peer.received(NpcDialoguePayload.class).isEmpty()
                    && overlay(peer, FirstFire.MSG + "companion_busy"), "Late player cannot steal the reader's turn");
            receipts();
            watch(Phase.READ);
        }

        private void reading(long ticks) throws Exception {
            h.assertTrue(NpcDialogues.reading(owner) && owner.lastTurn() == turn && NpcDialogues.hasReader(speaker),
                    "Same private scene still open at " + ticks);
            h.assertTrue(owner.distanceToSqr(guide) <= 9 && owner.distanceToSqr(eris) <= 9,
                    "Both escorts must remain within three blocks throughout the five seconds");
            if (ticks >= 2) h.assertTrue(guide.getNavigation().isDone() && eris.getNavigation().isDone(),
                    "Both paths stop while reading");
            if (ticks >= 8 && settledMan == null) {
                settledMan = guide.position();
                settledGirl = eris.position();
            }
            if (ticks >= 8) h.assertTrue(guide.position().distanceToSqr(settledMan) < .0025
                    && eris.position().distanceToSqr(settledGirl) < .0025, "No drift after braking");
            if (ticks < 100) return;
            receipts();
            if (step == Step.TRAVELLING) {
                // Exercise independent alternation and a stale reply while still in reach.
                answer(turn, 0);
                var other = open(eris, 1);
                owner.answer(turn, 0);
                h.assertTrue(owner.lastTurn() == other && NpcDialogues.reading(owner), "Stale reply ignored");
                answer(other, 0);
                answer(open(guide, 2), 0);
                answer(open(eris, 2), 0);
                answer(open(guide, 1), 0);
            } else {
                answer(turn, NpcDialogueChoicePayload.CLOSE);
            }
            receipts();
            watch(Phase.RESUME);
        }

        private void receipts() throws Exception {
            // Scope.verify() is specific to an arrival at VILLAGE. This test must never reach that checkpoint.
            h.assertTrue(before.step() == step && before.equals(FirstFireProgress.read(owner))
                    && before.equals(talk.progress()) && before.equals(FirstFire.known(owner))
                    && late.equals(FirstFire.known(peer))
                    && late.equals(FirstFireProgress.read(peer)) && FirstFireProgress.visiting(owner)
                    && FirstFireProgress.visiting(peer) && !FirstFire.canVisitVillage(owner)
                    && !FirstFire.canVisitVillage(peer) && !FirstFire.engaged(peer)
                    && peer.received(NpcDialoguePayload.class).isEmpty(), "No personal milestone or ownership changes");
            for (var p : List.of(owner, peer)) {
                h.assertTrue(p.notices(TOO_FAR) == 0 && !overlay(p, TOO_FAR), "False move_closer message");
            }
        }

        @SuppressWarnings("unchecked")
        private static boolean overlay(CampLessonProbe p, String key) throws ReflectiveOperationException {
            var hints = (List<ClientboundSystemChatPacket>) field(CampLessonProbe.class, "hints").get(p);
            return DialogueChannelChecks.chatCount(hints, key) != 0;
        }

        private void track(CampLessonProbe p) {
            var root = w.getServer().getWorldPath(LevelResource.ROOT);
            var name = p.getUUID().toString();
            var files = List.of(root.resolve("playerdata").resolve(name + ".dat"),
                    root.resolve("playerdata").resolve(name + ".dat_old"), root.resolve("stats").resolve(name + ".json"),
                    root.resolve("advancements").resolve(name + ".json"));
            for (var path : files) h.assertTrue(!Files.isSymbolicLink(path.getParent())
                    && Files.notExists(path, LinkOption.NOFOLLOW_LINKS), "Only fresh GameTest accounts");
            privateFiles.addAll(files);
        }

        private void close() {
            if (closed) return;
            closed = true;
            try (var scope = admission; var a = first; var b = second) {
                if (talk != null && FirstFire.current(talk)) FirstFire.release(talk);
            } catch (Exception e) {
                throw new IllegalStateException("First road cleanup", e);
            } finally {
                if (pair != null) {
                    casts.remove(w, pair);
                    pair.discard();
                }
                for (var pos : floor) w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                if (held) w.getChunkSource().removeRegionTicket(PAD, chunk, 4, ticket, false);
                for (var path : privateFiles) {
                    try {
                        if (!Files.isSymbolicLink(path.getParent())) Files.deleteIfExists(path);
                    } catch (java.io.IOException ex) {
                        throw new IllegalStateException("GameTest file cleanup", ex);
                    }
                }
            }
        }

        @Override public void testStructureLoaded(GameTestInfo test) {}
        @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { close(); }
        @Override public void testFailed(GameTestInfo test, GameTestRunner runner) {
            try { close(); } catch (RuntimeException e) { test.getError().addSuppressed(e); }
        }
        @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) { close(); }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
