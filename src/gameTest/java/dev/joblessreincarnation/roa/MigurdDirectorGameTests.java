package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.diary.PlayerDiary;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.naming.PlayerNaming;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.minecraft.world.item.Items;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.npc.NpcLoadedChunks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress;
import dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.supply.DemonSupplies;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Flat GameTestServer: real inland coordinates, personal stores and dialogue callbacks.
 * Only the meeting plan and the elapsed silent interval are supplied by this fixture. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigurdDirectorGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_migurd_test_pad", UUID::compareTo, 2380);
    private static final String LINE = "dialogue.jobless_reincarnation.migurd.";
    private static final String NEXT = "dialogue.jobless_reincarnation.roa_event.next";
    private static final String LEAVE_HINT = "message.jobless_reincarnation.journey.leave_hint";
    private static final String STAY = "dialogue.jobless_reincarnation.journey.party.choice.stay";

    @GameTest(template = "empty", batch = "migurdDirector", timeoutTicks = 2400)
    public static void soloVillageAdmissionPeerLogoutAndVouchResume(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, false, MigurdDirectorGameTests::run);
    }

    @GameTest(template = "empty", batch = "migurdFarewellVisual", timeoutTicks = 2400)
    public static void bladeStaysInHandWhileAnyFarewellReaderRemains(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.FAREWELL, false, MigurdDirectorGameTests::sharedFarewell);
    }

    @GameTest(template = "empty", batch = "migurdEarlyGate", timeoutTicks = 2400)
    public static void clearedTravellerSeesTheSameGuardBeforeTheVillageCheckpoint(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, true, MigurdDirectorGameTests::earlyGate);
    }

    @GameTest(template = "empty", batch = "migurdDetour", timeoutTicks = 2400)
    public static void chiefWalksAroundAStationaryGatekeeper(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, false, (test, gate, a, b) -> {
            var plan = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4));
            var start = gate.north(4);
            var finish = gate.south(3);
            route(h, a.p);
            var audience = List.of(a.p);
            a.p.stand(gate.west(4).getBottomCenter(), 0);
            try (var party = new MigurdParty(h.getLevel(), plan)) {
                h.assertTrue(party.show(Role.GATEKEEPER, gate, Component.literal("Rowin"))
                        && party.show(Role.CHIEF, start, Component.literal("Rokus")),
                        "Start with a sentry in the direct path");
                var guard = party.actor(Role.GATEKEEPER);
                var chief = party.actor(Role.CHIEF);
                var guardAt = guard.position();
                long t = h.getLevel().getGameTime();
                h.assertTrue(party.move(Role.CHIEF, finish), "Request the far side of the street");
                boolean detour = false;
                for (int i = 0; i < 120 && !party.settled(Role.CHIEF, finish); ++i) {
                    var before = chief.position();
                    h.assertTrue(party.tickAt(audience, t + i) && before.equals(chief.position()),
                            "The director may request steps, never move the chief itself");
                    h.getLevel().tickNonPassenger(chief);
                    detour |= Math.abs(chief.getX() - guardAt.x) > .65;
                    h.assertTrue(guard.position().equals(guardAt) && !guard.getBoundingBox().intersects(chief.getBoundingBox()),
                            "The chief may neither push nor pass through the guard");
                }
                h.assertTrue(detour && party.settled(Role.CHIEF, finish) && party.actor(Role.CHIEF) == chief,
                        "The same chief must walk around the guard and settle before rescue");
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdOuterBand", timeoutTicks = 2400)
    public static void returningFamilyHasAnEntryAndReleaseBand(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, true, (test, gate, a, b) -> {
            var p = a.p;
            var level = h.getLevel();
            route(h, p);
            MigurdProgress.read(p).introduce(p, MigurdProgress.Introduction.GUARANTOR)
                    .advance(p, MigurdProgress.Step.OVERNIGHT).advance(p, MigurdProgress.Step.FAREWELL);
            var plan = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4));
            var scene = install(level, plan);
            var cast = (MigurdParty) field(MigurdVisit.class,"actors").get(scene);
            try {
                p.stand(gate.north(64).getBottomCenter(), 0);
                view(scene,p);
                admit(h,scene,p);
                var rowin = cast.actor(Role.GATEKEEPER);
                var mother = cast.actor(Role.MOTHER);
                var guide = cast.actor(Role.RUIJERD);
                var eris = cast.actor(Role.ERIS);
                h.assertTrue(rowin!=null && mother!=null && guide!=null && eris!=null, "The family is present at 64");
                p.stand(gate.north(80).getBottomCenter(), 0);
                tick(level);
                h.assertTrue(rowin==cast.actor(Role.GATEKEEPER) && mother==cast.actor(Role.MOTHER)
                        && guide==cast.actor(Role.RUIJERD) && eris==cast.actor(Role.ERIS), "All four are retained at 80");
                p.stand(gate.north(80).getBottomCenter().add(0,0,-.1), 0);
                tick(level);
                h.assertTrue(!visits().containsKey(level) && !MigurdVisit.holdsCompanions(level) && rowin.isRemoved()
                        && mother.isRemoved() && guide.isRemoved() && eris.isRemoved(), "Release the last viewer outside 80");
            } finally {
                MigurdVisit.depart(p);
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdSiteRange", timeoutTicks = 2400)
    public static void unavailableGateOnlyWarnsNearbyReaders(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, true, (test, gate, a, b) -> {
            var level = h.getLevel();
            var p = a.p;
            route(h,p);
            // No supported feet anywhere near the inside post. Do not start the retry cooldown from afar.
            var plan = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4));
            var scene = install(level,plan);
            var warning = "message.jobless_reincarnation.migurd.site_unavailable";
            for (var pos : BlockPos.betweenClosed(gate.offset(-5, -1, 2), gate.offset(5, -1, 5)))
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            try {
                p.stand(gate.north(64).getBottomCenter(),0);
                admit(h,scene,p);
                p.stand(gate.north(20).getBottomCenter().add(0,0,-.1),0);
                tick(level);
                h.assertTrue(MigurdVisit.borrowed(level) && !hinted(p,warning), "Do not warn from outside twenty");
                p.stand(gate.north(20).getBottomCenter(),0);
                tick(level);
                h.assertTrue(hinted(p,warning) && !hinted(b.p,warning), "Warn only the nearby reader at twenty");
            } finally {
                MigurdVisit.depart(p);
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdColdGateNotice", timeoutTicks = 2400)
    @SuppressWarnings("unchecked")
    public static void brokenGateWaitsForBothVisitorAndGateToTick(GameTestHelper h) {
        atVillage(h, MigurdProgress.Step.GATE, false, (test, gate, a, b) -> {
            var level = h.getLevel();
            var p = a.p;
            route(h, p);
            var feet = gate.north(10);
            var warning = "message.jobless_reincarnation.migurd.site_unavailable";
            var manager = (net.minecraft.world.level.entity.PersistentEntitySectionManager<net.minecraft.world.entity.Entity>)
                    field(ServerLevel.class, "entityManager").get(level);
            h.assertTrue(!new ChunkPos(feet).equals(new ChunkPos(gate)) && level.getBlockState(feet.below()).isAir(),
                    "Separate vacant visitor pad inside the notice radius");
            var scene = install(level, new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4)));
            try {
                level.setBlock(feet.below(), Blocks.STONE.defaultBlockState(), 2);
                p.stand(feet.getBottomCenter(), 0);
                // Remove all legal support on Rowin's inward side, as in the range control.
                for (var pos : BlockPos.betweenClosed(gate.offset(-5, -1, 2), gate.offset(5, -1, 5)))
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                // Admit while the gate is cold, before there are any actors there to unload.
                for (var cold : List.of(gate, feet)) {
                    var cell = new ChunkPos(cold);
                    h.assertTrue(level.isPositionEntityTicking(gate) && level.isPositionEntityTicking(feet)
                            && level.areEntitiesLoaded(cell.toLong()), "Start with ticking cells");
                    try {
                        manager.updateChunkStatus(cell, net.minecraft.server.level.FullChunkStatus.FULL);
                        h.assertTrue(!level.isPositionEntityTicking(cold) && level.areEntitiesLoaded(cell.toLong())
                                && level.isPositionEntityTicking(cold.equals(gate) ? feet : gate),
                                "Only the tested cell is tracked but not ticking");
                        if (cold.equals(gate)) admit(h, scene, p);
                        else tick(level);
                        h.assertTrue(visits().get(level) == scene && MigurdVisit.borrowed(level) && !hinted(p, warning),
                                "Keep the same party without warning while cold at " + cold);
                    } finally {
                        manager.updateChunkStatus(cell, net.minecraft.server.level.FullChunkStatus.ENTITY_TICKING);
                    }
                }
                // No elapsed game ticks: an early cooldown would hide this real terrain failure.
                tick(level);
                h.assertTrue(level.isPositionEntityTicking(gate) && level.isPositionEntityTicking(feet)
                        && visits().get(level) == scene && MigurdVisit.borrowed(level)
                        && hinted(p, warning) && !hinted(b.p, warning), "Warn only the admitted visitor once hot");
            } finally {
                MigurdVisit.depart(p);
                level.setBlock(feet.below(), Blocks.AIR.defaultBlockState(), 2);
            }
        });
    }

    @GameTest(template = "empty", batch = "migurdHearthClock", timeoutTicks = 3000)
    public static void anOffsetSeatKeepsTheHearthConversationAcrossRealTicks(GameTestHelper h) {
        var visit = new HearthClock(h);
        h.testInfo.addListener(new GameTestListener() {
            @Override public void testStructureLoaded(GameTestInfo test) {}
            @Override public void testPassed(GameTestInfo test, GameTestRunner runner) { visit.close(); }
            @Override public void testFailed(GameTestInfo test, GameTestRunner runner) {
                try { visit.close(); }
                catch (RuntimeException cleanup) { test.getError().addSuppressed(cleanup); }
            }
            @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) {
                visit.close();
            }
        });
        visit.warmPad();
        h.onEachTick(visit::tick);
    }

    /**
     * This batch alone owns its temporary admission until cleanup. Minecraft ticks the actors;
     * the test neither advances world time itself nor runs an entity-tick loop.
     */
    private static final class HearthClock {
        private static final String WAIT = "hint.jobless_reincarnation.migurd.wait_chief";
        private static final String TELEPATHY = "gate.rowin_telepathy";
        private static final String EXPLANATION = "gate.ruijerd_explain_telepathy";
        private static final int OPEN_AT = 60, SEAT_TICKS = 124;
        private static final TicketType<UUID> TICKING_PAD =
                TicketType.create("jr_migurd_hearth_test_pad", UUID::compareTo, 3020);
        private enum Phase { LOADING, GATE_READY, CALLING, SEATING, SEATED, HAND_NOD, RECOVERING }

        private final GameTestHelper h;
        private final ServerLevel w;
        private final DemonAtlas atlas;
        private final BlockPos gate;
        private final ChunkPos chunk;
        private final UUID ticket = UUID.randomUUID();
        private final List<BlockPos> floor = new ArrayList<>();
        private final List<Path> personalFiles = new ArrayList<>();
        private final List<String> seatSamples = new ArrayList<>();
        private final MigurdMeeting.Plan plan;

        private Phase phase = Phase.LOADING;
        private boolean held, closed, sawLostFooting;
        private float autoPitch, manualPitch;
        private long greeted;
        private Visitor owner, peer;
        private MigurdVisitAdmission.Scope admission;
        private MigurdVisit scene;
        private MigurdParty cast;
        private CampLessonProbe p;
        private RuijerdActor guide;
        private Mob chief, eris;
        private MigurdActor rowin, girl;
        private BlockPos seat;
        private long admittedAt, called, hearthEntered, seated, lastSample, removed;
        private int guideEntityTick;
        private NpcDialoguePayload rest;

        HearthClock(GameTestHelper h) {
            this.h = h;
            w = h.getLevel();
            h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld(),
                    "Only the GameTest overworld may own this fixture");
            atlas = new DemonAtlas(w.getSeed());
            var village = atlas.marks().get(1);
            chunk = new ChunkPos(village.x() >> 4, village.z() >> 4);
            gate = chunk.getMiddleBlockPosition(220);
            plan = new MigurdMeeting.Plan(gate.south(6), gate, gate.south(12), gate.south(8));
        }

        void warmPad() {
            var source = w.getChunkSource();
            source.getChunk(chunk.x, chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(TICKING_PAD, chunk, 4, ticket, false);
            held = true;
        }

        void tick() {
            if (closed) return;
            try {
                switch (phase) {
                    case LOADING -> prepare();
                    case GATE_READY -> beginCallWhenGuided();
                    case CALLING -> awaitChief();
                    case SEATING -> awaitSeats();
                    case SEATED -> holdConversation();
                    case HAND_NOD -> watchHandNod();
                    case RECOVERING -> recover();
                }
            } catch (Exception e) {
                throw new IllegalStateException("Cross-tick village fixture failed in " + phase
                        + " at game time " + w.getGameTime(), e);
            }
        }

        private void prepare() throws Exception {
            h.assertTrue(h.getTick() < 2100, "The inland pad did not become ready");
            if (!w.areEntitiesLoaded(chunk.toLong()) || !w.isPositionEntityTicking(gate)
                    || !NpcLoadedChunks.ready(w, new AABB(gate).inflate(47, 0, 47))) return;
            for (var pos : BlockPos.betweenClosed(gate.offset(-7, -2, -5), gate.offset(7, -1, 13))) {
                h.assertTrue(w.getBlockState(pos).isAir(), "The two-level pad must be vacant");
                floor.add(pos.immutable());
                w.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            owner = new Visitor(w, gate);
            trackPlayerFiles(owner.p);
            peer = new Visitor(w, gate.east(3));
            trackPlayerFiles(peer.p);
            p = owner.p;
            admission = MigurdVisitAdmission.open(w, atlas, p, peer.p, MigurdProgress.Step.GATE);
            route(h, p);
            route(h, peer.p);
            scene = install(w, plan);
            cast = (MigurdParty) field(MigurdVisit.class, "actors").get(scene);
            admit(h, scene, p);
            admit(h, scene, peer.p);
            rowin = (MigurdActor) cast.actor(Role.GATEKEEPER);
            guide = (RuijerdActor) cast.actor(Role.RUIJERD);
            eris = cast.actor(Role.ERIS);
            h.assertTrue(rowin != null && guide != null && eris != null, "The original cast is present");
            admittedAt = w.getGameTime();
            phase = Phase.GATE_READY;
        }

        private boolean atGateAndReady() {
            return cast.actor(Role.GATEKEEPER) == rowin && cast.actor(Role.RUIJERD) == guide
                    && cast.actor(Role.ERIS) == eris && cast.settled(Role.GATEKEEPER)
                    && cast.settled(Role.RUIJERD) && cast.settled(Role.ERIS)
                    && VoyageService.safeActivity(p,false) && TurningPointGuard.ready(p);
        }

        private void beginCallWhenGuided() {
            // Reader.update publishes the approach marker on the next ten-tick boundary.
            // Admission can finish between those boundaries while the cast is already present.
            var markers = p.received(RoaWaypointPayload.class);
            var oldRoute = markers.isEmpty() ? null : markers.getLast();
            if (oldRoute == null || oldRoute.clear() || !oldRoute.target().equals(gate)
                    || !DialogueChannelChecks.contains(oldRoute.label(), "hint.jobless_reincarnation.migurd.enter_gate")) {
                h.assertTrue(w.getGameTime() - admittedAt < 20,
                        "Approach guidance must be published before calling the chief");
                return;
            }
            // A marker can arrive on the spawn tick. The next physics tick establishes
            // gravity, then the director settles the actors. Do not treat route UI as a seat.
            if (!atGateAndReady()) {
                h.assertTrue(w.getGameTime() - admittedAt < 20 && !NpcDialogues.reading(p),
                        "Gate party did not settle for the real halt");
                return;
            }
            contact(h, p, rowin);
            p.answer(turn(h, p, "gate.rowin_halt", NEXT), 0);
            p.answer(turn(h, p, "gate.ruijerd_defend", LINE + "gate.choice.call_chief"), 0);
            called = w.getGameTime();
            chief = cast.actor(Role.CHIEF);
            h.assertTrue(chief != null && rowin.calling(), "The real choice starts the call");
            var notes = narration(p, TELEPATHY);
            h.assertTrue(notes.size() == 1 && notes.getFirst().speaker().getString().isEmpty()
                    && notes.getFirst().npcId() == -1 && p.notices(LINE + TELEPATHY) == 0
                    && peer.p.notices(LINE + TELEPATHY) == 0 && narration(peer.p, TELEPATHY).isEmpty(),
                    "The call is a source-free private narration, never chat or a peer's packet");
            h.assertTrue(narration(p, EXPLANATION).isEmpty(), "The explanation must wait for the silence");
            h.assertTrue(p.received(RoaWaypointPayload.class).stream()
                    .anyMatch(marker -> !marker.clear() && marker.target().equals(gate)
                            && DialogueChannelChecks.contains(marker.label(), WAIT)),
                    "The caller sees the wait hint immediately without moving the target");
            h.assertTrue(peer.p.received(RoaWaypointPayload.class).stream()
                    .noneMatch(marker -> DialogueChannelChecks.contains(marker.label(), WAIT)),
                    "A nearby visitor cannot inherit the caller's wait hint");
            phase = Phase.CALLING;
        }

        private void awaitChief() throws Exception {
            long elapsed = w.getGameTime() - called;
            boolean atPost = cast.settled(Role.CHIEF, plan.gateOffset(1, 2));
            if (elapsed < 60) {
                h.assertTrue(narration(p, EXPLANATION).isEmpty() && rowin.calling()
                        && !NpcDialogues.reading(p), "No explanation or question before the sixty-tick silence");
                return;
            }
            if (elapsed >= 61) {
                h.assertTrue(narration(p, EXPLANATION).size() == 1
                        && narration(peer.p, EXPLANATION).isEmpty() && p.notices(LINE + EXPLANATION) == 0,
                        "One private Ruijerd explanation after three seconds");
            }
            h.assertTrue(elapsed < 230, "The same chief never reached the front post");
            if (elapsed < 61 || !atPost) return;
            h.assertTrue(cast.actor(Role.CHIEF) == chief && !rowin.calling(), "The chief arrived and the eyes reopened");
            if (!NpcDialogues.reading(p) && !atGateAndReady()) return;
            if (!NpcDialogues.reading(p)) contact(h, p, rowin);
            p.answer(turn(h, p, "gate.rokus_ask", LINE + "gate.choice.ruijerd_vouch"), 0);
            p.answer(turn(h, p, "gate.branch_c.ruijerd_vouch", NEXT), 0);
            p.answer(turn(h, p, "gate.branch_c.rokus_allow", NEXT), 0);
            h.assertValueEqual(MigurdProgress.read(p).step(), MigurdProgress.Step.HEARTH, "Actual introduction");
            h.assertTrue(guide.tickCount > 2 && guide.campPose() == CampPose.STAND,
                    "The original standing guide must have lived through real entity ticks");

            // The filmed body was 0.512 blocks off the centre of this seat, on the adjoining tile.
            seat = plan.hearth().west(2).north();
            guide.getNavigation().stop();
            guide.moveTo(seat.getBottomCenter().add(-.03548, 0, .51095));
            guide.setDeltaMovement(0, guide.getDeltaMovement().y, 0);
            h.assertTrue(cast.move(Role.RUIJERD, seat), "Stage the original body at the filmed offset");
            p.stand(plan.hearth().north(3).getBottomCenter(), 0);
            peer.p.stand(plan.hearth().east().south().getBottomCenter(), 0);
            hearthEntered = w.getGameTime();
            phase = Phase.SEATING;
            seatSamples.add(hearthState());
        }

        private void awaitSeats() throws ReflectiveOperationException {
            long elapsed = w.getGameTime() - hearthEntered;
            if (elapsed == 1 || elapsed == 2 || elapsed == 12 || elapsed == 60 || elapsed == 140) {
                seatSamples.add(hearthState());
            }
            if (visits().get(w) != scene || w.getGameTime() - called >= 500) {
                for (var sample : seatSamples) JoblessReincarnation.LOGGER.info("Hearth GameTest: {}", sample);
                h.fail("The initial hearth seats did not settle: " + hearthState());
            }
            observeAutomaticNod();
            if (cast.actor(Role.CHIEF) != chief || !cast.settled(Role.CHIEF) || !cast.settled(Role.ERIS)
                    || !cast.settled(Role.RUIJERD) || guide.campPose() != CampPose.SITTING) return;
            h.assertTrue(cast.actor(Role.RUIJERD) == guide && cast.actor(Role.ERIS) == eris
                    && Math.abs(guide.getY() - seat.getY()) < .001, "Seating keeps both original bodies and floor height");
            Vec3 offset = guide.position().subtract(seat.getBottomCenter());
            h.assertTrue(offset.horizontalDistanceSqr() > .16 && offset.horizontalDistanceSqr() < .65 * .65,
                    "The seat starts at a real off-centre position");
            seated = lastSample = w.getGameTime();
            guideEntityTick = guide.tickCount;
            phase = Phase.SEATED;
        }

        private String hearthState() throws ReflectiveOperationException {
            var readers = (Map<?, ?>) field(MigurdVisit.class, "readers").get(scene);
            var reader = readers.get(p);
            var progress = reader == null ? null : (MigurdProgress) field(reader.getClass(), "progress").get(reader);
            StringBuilder trace = new StringBuilder().append("time=").append(w.getGameTime())
                    .append(" hearth+").append(w.getGameTime() - hearthEntered)
                    .append(" testStage=").append(phase).append(" villageStage=")
                    .append(field(MigurdVisit.class, "deployed").get(scene)).append(" playerStep=")
                    .append(progress == null ? "absent" : progress.step())
                    .append(" sceneLive=").append(visits().get(w) == scene)
                    .append(" player=").append(p.position()).append(" peer=").append(peer.p.position());
            var roles = (Map<?, ?>) field(MigurdParty.class, "cast").get(cast);
            for (var role : List.of(Role.RUIJERD, Role.ERIS, Role.CHIEF, Role.GIRL, Role.GATEKEEPER)) {
                trace.append("; ").append(role).append(' ');
                var part = roles.get(role);
                var actor = cast.actor(role);
                if (part == null || actor == null) {
                    trace.append("absent");
                    continue;
                }
                var type = part.getClass();
                BlockPos requested = (BlockPos) field(type, "requested").get(part);
                BlockPos goal = (BlockPos) field(type, "goal").get(part);
                var below = actor.blockPosition().below();
                var holder = w.getChunkSource().getChunkNow(below.getX() >> 4, below.getZ() >> 4);
                var path = actor.getNavigation().getPath();
                var box = actor.getBoundingBox();
                var goalBox = box.move(goal.getBottomCenter().subtract(actor.position()));
                trace.append("feet=").append(actor.position()).append(" ground=").append(actor.onGround())
                        .append(" velocityY=").append(actor.getDeltaMovement().y)
                        .append(" floor=").append(holder == null ? "cold" : holder.getBlockState(below))
                        .append(" pose=").append(pose(actor))
                        .append(" yaw/head/body=").append(actor.getYRot()).append('/')
                        .append(actor.getYHeadRot()).append('/').append(actor.yBodyRot)
                        .append(" requested=").append(requested).append(" goal=").append(goal)
                        .append(" walking=").append(field(type, "walking").get(part))
                        .append(" progress=").append(field(type, "progress").get(part))
                        .append(" path=").append(path == null ? "none" : path.getTarget())
                        .append(" settled=").append(cast.settled(role))
                        .append(" overlaps=").append(occupants(actor, box))
                        .append(" goalOccupants=").append(occupants(actor, goalBox));
            }
            return trace.toString();
        }

        private List<String> occupants(Mob actor, AABB area) {
            return w.getEntities(actor, area, e -> e.isAlive() && !e.isSpectator()
                            && (e instanceof LivingEntity || e.blocksBuilding)).stream()
                    .map(entity -> entity == p ? "player" : entity == peer.p ? "peer"
                            : cast.roleOf(entity) != null ? cast.roleOf(entity).name() : entity.getType().toString())
                    .toList();
        }

        private void holdConversation() throws Exception {
            long now = w.getGameTime();
            h.assertTrue(now == lastSample + 1 && guide.tickCount > guideEntityTick,
                    "Sample one distinct world and entity tick at a time");
            lastSample = now;
            guideEntityTick = guide.tickCount;
            h.assertTrue(cast.actor(Role.RUIJERD) == guide && cast.actor(Role.ERIS) == eris
                    && guide.onGround() && cast.settled(Role.RUIJERD) && cast.settled(Role.ERIS)
                    && guide.campPose() == CampPose.SITTING && ((RoaActor) eris).campPose() == CampPose.STAND
                    && Math.abs(guide.getY() - seat.getY()) < .001,
                    "A seated, grounded companion must not restage on the next tick " + (now - seated));
            var fire = plan.hearth().north(2).getBottomCenter();
            facing(guide, fire, "Guide looks at the hearth");
            facing(eris, fire, "Eris looks at the hearth");
            long elapsed = now - seated;
            if (elapsed < OPEN_AT) {
                observeAutomaticNod();
                if (elapsed == OPEN_AT - 1) {
                    h.assertTrue(girl != null && cast.settled(Role.GIRL) && autoPitch > 5.9F
                            && !girl.nodding() && Math.abs(girl.getXRot()) < .001F,
                            "The silent automatic greeting reached its six-degree crest and returned to neutral");
                    facing(chief, peer.p.position(), "Idle chief faces the nearer visitor");
                }
                return;
            }
            if (elapsed == OPEN_AT) {
                contact(h, p, chief);
                for (var line : List.of("hearth.rokus_plan", "hearth.ruijerd_town_limit", "hearth.rokus_purpose"))
                    p.answer(turn(h, p, line, NEXT), 0);
                p.answer(turn(h, p, "hearth.ruijerd_past_1", LINE + "hearth.choice.promise_help"), 0);
                p.answer(turn(h, p, "hearth.ruijerd_accept", NEXT), 0);
                p.answer(turn(h, p, "hearth.eris_nod", NEXT), 0);
                rest = turn(h, p, "hearth.rokus_rest_offer", LINE + "hearth.choice.eat_and_sleep");
                h.assertTrue(rest.choices().size() == 2, "Both real rest choices are available");
                return;
            }
            h.assertTrue(NpcDialogues.reading(p) && p.lastTurn() == rest && !NpcDialogues.reading(peer.p),
                    "The same private offer must survive each intervening tick");
            facing(chief, p.position(), "An active reader takes priority over the nearer visitor");
            if (elapsed < SEAT_TICKS) return;
            p.answer(rest, 1);
            h.assertValueEqual(MigurdProgress.read(p).step(), MigurdProgress.Step.HEARTH, "Walk around keeps HEARTH");
            p.stand(girl.position().add(0, 0, 2), 0);
            peer.p.stand(girl.position().add(1.2, 0, 0), 0);
            h.assertTrue(NpcDialogues.validSpeaker(p, girl), "The player is within the girl's actual reach");
            int before = p.received(NpcDialoguePayload.class).size();
            var click = NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(
                    p, InteractionHand.MAIN_HAND, girl, Vec3.ZERO));
            h.assertTrue(click.isCanceled() && girl.nodding() && !NpcDialogues.reading(p)
                    && p.received(NpcDialoguePayload.class).size() == before,
                    "A manual greeting stays silent");
            facing(girl, p.position(), "The girl turns to the visitor who clicked before nodding");
            greeted = w.getGameTime();
            phase = Phase.HAND_NOD;
        }

        private void observeAutomaticNod() {
            if (cast.actor(Role.GIRL) instanceof MigurdActor local) {
                girl = local;
                if (girl.nodding()) {
                    double first = girl.distanceToSqr(p), second = girl.distanceToSqr(peer.p);
                    ServerPlayer nearer = first < second || first == second && p.getUUID().compareTo(peer.p.getUUID()) < 0
                            ? p : peer.p;
                    facing(girl, nearer.position(), "Automatic nod faces the nearer visitor");
                    autoPitch = Math.max(autoPitch, girl.getXRot());
                }
            }
        }

        private void watchHandNod() {
            long elapsed = w.getGameTime() - greeted;
            if (elapsed < 16) {
                h.assertTrue(girl.nodding(), "Maintain the complete manual nod interval");
                facing(girl, p.position(), "A nearer observer cannot turn an ongoing greeting");
                manualPitch = Math.max(manualPitch, girl.getXRot());
                return;
            }
            // The game-test callback samples no later than the next post-tick notification.
            if (elapsed == 16 && girl.nodding()) return;
            h.assertTrue(manualPitch > 5.9F && !girl.nodding() && Math.abs(girl.getXRot()) < .001F,
                    "The manual nod reaches its crest and releases the head");
            facing(girl, peer.p.position(), "Idle facing resumes toward the nearer visitor");
            p.stand(plan.hearth().north(3).getBottomCenter(), 0);
            peer.p.stand(plan.hearth().east().south().getBottomCenter(), 0);
            removeSupport();
        }

        private void removeSupport() {
            var box = guide.getBoundingBox().deflate(.00001);
            int y = seat.getY() - 1;
            var from = BlockPos.containing(box.minX, y, box.minZ);
            var to = BlockPos.containing(box.maxX, y, box.maxZ);
            for (var pos : BlockPos.betweenClosed(from, to)) {
                h.assertTrue(floor.contains(pos), "Only fixture-owned support cells may be removed");
                w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
            removed = w.getGameTime();
            phase = Phase.RECOVERING;
        }

        private void recover() throws Exception {
            h.assertTrue(w.getGameTime() - removed < 205 && cast.actor(Role.RUIJERD) == guide,
                    "The original companion must recover to checked support");
            if (!cast.settled(Role.RUIJERD)) {
                sawLostFooting = true;
                return;
            }
            if (!sawLostFooting) return;
            h.assertTrue(guide.onGround() && !guide.blockPosition().equals(seat)
                    && FireEscort.canStand(w, guide, guide.blockPosition())
                    && cast.settled(Role.CHIEF) && cast.settled(Role.ERIS), "Recovery needs a real replacement footing");
            p.answer(rest, 0);
            h.assertValueEqual(MigurdProgress.read(p).step(), MigurdProgress.Step.HEARTH, "An old rest reply cannot finish the visit");
            contact(h, p, chief);
            var resumed = turn(h, p, "hearth.rokus_rest_offer", LINE + "hearth.choice.eat_and_sleep");
            p.answer(resumed, 0);
            h.assertTrue(MigurdProgress.read(p).step() == MigurdProgress.Step.OVERNIGHT
                    && p.received(NpcDialoguePayload.class).stream().filter(
                        q -> DialogueChannelChecks.hasPage(q, "message.jobless_reincarnation.migurd.sleep_narration")).count() == 1,
                    "The current offer commits the overnight receipt once");
            admission.verify();
            close();
            h.succeed();
        }

        private static List<NpcDialoguePayload> narration(CampLessonProbe p, String key) {
            return p.received(NpcDialoguePayload.class).stream()
                    .filter(q -> q.mode() == NpcDialoguePayload.Mode.NARRATION
                            && DialogueChannelChecks.hasPage(q, LINE + key)).toList();
        }

        private static String pose(Mob actor) {
            if (actor instanceof RuijerdActor guard) return guard.campPose().name();
            if (actor instanceof RoaActor companion) return companion.campPose().name();
            return actor.getPose().name();
        }

        private void facing(Mob actor, Vec3 target, String label) {
            float yaw = (float) Math.toDegrees(Math.atan2(actor.getX() - target.x, target.z - actor.getZ()));
            float headError = net.minecraft.util.Mth.wrapDegrees(actor.getYHeadRot() - yaw);
            float bodyError = net.minecraft.util.Mth.wrapDegrees(actor.yBodyRot - yaw);
            if (Math.abs(headError) <= 3 && Math.abs(bodyError) <= 3) return;

            String detail;
            try {
                detail = " directorHearth=" + field(MigurdParty.class, "hearth").get(cast) + " " + hearthState();
            } catch (ReflectiveOperationException failure) {
                detail = " director state unavailable: " + failure;
            }
            h.fail(label + ": expectedYaw=" + yaw + " target=" + target + " headError=" + headError
                    + " bodyError=" + bodyError + " testTick=" + h.getTick() + " pos=" + actor.position() + detail);
        }

        private void trackPlayerFiles(ServerPlayer visitor) {
            var save = w.getServer().getWorldPath(LevelResource.ROOT);
            String player = visitor.getUUID().toString();
            var files = List.of(save.resolve("playerdata").resolve(player + ".dat"),
                    save.resolve("playerdata").resolve(player + ".dat_old"),
                    save.resolve("stats").resolve(player + ".json"),
                    save.resolve("advancements").resolve(player + ".json"));
            for (var file : files) h.assertTrue(Files.notExists(file, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isSymbolicLink(file.getParent()), "Expected an unissued GameTest account");
            personalFiles.addAll(files);
        }

        void close() {
            if (closed) return;
            closed = true;
            try (var ownedAdmission = admission; var first = owner; var second = peer) {
                if (owner != null) MigurdVisit.depart(owner.p);
                if (peer != null) MigurdVisit.depart(peer.p);
                if (scene != null && visits().get(w) == scene) {
                    var method = MigurdVisit.class.getDeclaredMethod("close");
                    method.setAccessible(true);
                    method.invoke(scene);
                }
            } catch (Exception e) {
                throw new IllegalStateException("Could not release the timed village fixture", e);
            } finally {
                try {
                    for (var pos : floor) w.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    if (held) w.getChunkSource().removeRegionTicket(TICKING_PAD, chunk, 4, ticket, false);
                    for (var file : personalFiles) {
                        try {
                            if (!Files.isSymbolicLink(file.getParent())) Files.deleteIfExists(file);
                        } catch (java.io.IOException e) {
                            throw new IllegalStateException("Could not remove a GameTest player file", e);
                        }
                    }
                }
            }
        }
    }

    @FunctionalInterface
    private interface VillageCase {
        void run(GameTestHelper h, BlockPos gate, Visitor a, Visitor b) throws Exception;
    }

    private static void atVillage(GameTestHelper h, MigurdProgress.Step expectedPeer, boolean farPreview,
                                  VillageCase script) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && level == level.getServer().overworld(),
                "Isolated GameTest overworld only");
        var atlas = new DemonAtlas(level.getSeed());
        var village = atlas.marks().get(1);
        var chunk = new ChunkPos(village.x() >> 4, village.z() >> 4);
        var gate = chunk.getMiddleBlockPosition(220);
        var ticket = UUID.randomUUID();
        var far = new ChunkPos(gate.north(65));
        var source = level.getChunkSource();
        // A flat GameTestServer can run hundreds of logical ticks before its background
        // workers generate a distant island. Prepare this one isolated test pad before
        // starting the timed assertions. Gameplay code still only observes loaded cells.
        source.getChunk(chunk.x, chunk.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
        // Rokus polls a loaded navigation neighbourhood before starting his walk.
        source.addRegionTicket(PAD, chunk, 4, ticket, false);
        if (farPreview) {
            source.getChunk(far.x, far.z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
            source.addRegionTicket(PAD, far, 2, ticket, false);
        }
        Runnable releaseTickets = () -> {
            source.removeRegionTicket(PAD, chunk, 4, ticket, false);
            if (farPreview) source.removeRegionTicket(PAD, far, 2, ticket, false);
        };
        boolean[] attempted = {false};
        h.runAtTickTime(2300, () -> {
            if (!attempted[0]) {
                releaseTickets.run();
                h.fail("No ticking inland pad for the director test");
            }
        });
        h.onEachTick(() -> {
            if (attempted[0] || level.getGameTime() < 70 || level.getGameTime() % 10 != 0
                    || source.getChunkNow(chunk.x, chunk.z) == null || !level.areEntitiesLoaded(chunk.toLong())
                    || !level.isPositionEntityTicking(gate)
                    || !NpcLoadedChunks.ready(level,new AABB(gate).inflate(47,0,47))
                    // VoyageService.safeActivity checks ENTITY_TICKING, which can lag entity load.
                    || farPreview && (!level.areEntitiesLoaded(far.toLong())
                    || !level.isPositionEntityTicking(gate.north(64)))) return;
            attempted[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                for (var pos : BlockPos.betweenClosed(gate.offset(-5, -1, -5), gate.offset(5, -1, 5))) {
                    h.assertTrue(level.getBlockState(pos).is(Blocks.AIR), "Test floor must be vacant");
                    floor.add(pos.immutable());
                    level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                }
                try (var a = new Visitor(level, gate); var b = new Visitor(level, gate.east(2))) {
                    MigurdVisitAdmission.check(level, atlas, a.p, b.p, expectedPeer, () -> script.run(h, gate, a, b));
                }
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Migurd test fixture failed: " + e.getMessage(), e);
            } finally {
                try {
                    for (var pos : floor) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    releaseTickets.run();
                }
            }
            h.succeed();
        });
    }

    private static FirstFireProgress clearedRoad(GameTestHelper h, CampLessonProbe p) throws Exception {
        var fire = FirstFireProgress.read(p);
        for (var step : List.of(Step.ASK_FIRST, Step.CALM_AFTER_ASK, Step.FRIENDS, Step.READY,
                Step.TRAVELLING, Step.WARNED, Step.CLEARED)) fire = fire.advance(p, step);
        FirstFire.arrived(p);
        h.assertFalse(FirstFire.canVisitVillage(p), "A cleared road is not a village receipt");
        h.assertFalse(accepts(p), "Director must reject a premature visitor");
        return fire;
    }

    private static void route(GameTestHelper h, CampLessonProbe p) throws Exception {
        clearedRoad(h,p).advance(p, Step.VILLAGE);
        FirstFire.arrived(p);
        h.assertTrue(FirstFire.canVisitVillage(p) && accepts(p), "A real VILLAGE visitor can approach");
        h.assertTrue(MigurdProgress.read(p).step() == MigurdProgress.Step.GATE, "Start at the gate");
    }

    private static void run(GameTestHelper h, BlockPos gate, Visitor a, Visitor b) throws Exception {
        var w = h.getLevel();
        var p = a.p;
        var peer = b.p;
        var visits = visits();
        h.assertFalse(visits.containsKey(w) || MigurdVisit.borrowed(w), "No live scene to replace");
        var plan = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4).west(2));
        try {
            route(h, p);
            route(h, peer);
            var scene = install(w, plan);
            var party = (MigurdParty) field(MigurdVisit.class, "actors").get(scene);
            admit(h, scene, p);
            h.assertTrue(MigurdVisit.borrowed(w) && MigurdVisit.guiding(p), "Director owns the pair and gate route");
            h.assertTrue(dev.joblessreincarnation.worldgen.demon.site.IslandChart.visible(p),
                    "The already unlocked island chart must survive village guidance");
            var gateGuide = p.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(!gateGuide.clear() && gateGuide.target().equals(gate), "Gate route sent");
            var rowin = (MigurdActor) party.actor(Role.GATEKEEPER);
            h.assertTrue(rowin != null && rowin.person() == MigurdActor.Person.ROWIN
                    && !rowin.calling() && !rowin.offering() && party.settled(Role.ERIS) && party.settled(Role.RUIJERD),
                    "Actual guard holds his post with both companions");
            villageCompanions(h, p, party);
            admit(h, scene, peer);
            h.assertTrue(messages(peer, LEAVE_HINT) == 0, "An unjoined visitor gets no party controls");
            h.assertFalse(MigurdVisit.waiting(w), "A passer-by near the gate has not asked to wait");
            contact(h, peer, rowin);
            peer.answer(turn(h, peer, "party.busy_prompt", LINE + "party.choice.join"), 1);
            h.assertTrue(MigurdVisit.waiting(w) && !NpcDialogues.reading(peer),
                    "A live, ready second reader explicitly waits");
            contact(h, peer, rowin);
            var invitation = turn(h, peer, "party.busy_prompt", LINE + "party.choice.join");
            contact(h, p, rowin);
            var halt = turn(h, p, "gate.rowin_halt", NEXT);
            peer.answer(halt, 0);
            h.assertTrue(NpcDialogues.reading(peer) && peer.lastTurn() == invitation && p.lastTurn() == halt,
                    "A different reader cannot acknowledge the owner's turn");
            peer.answer(invitation, 0);
            h.assertTrue(FirstFire.canVisitVillage(peer) && !NpcDialogues.reading(peer)
                    && !MigurdVisit.waiting(w), "Joining consumes just the peer's choice and queue slot");
            contact(h, peer, rowin);
            peer.answer(turn(h, peer, "gate.rowin_halt", NEXT), 0);
            peer.answer(turn(h, peer, "gate.ruijerd_defend", LINE + "gate.choice.call_chief"), 0);
            h.assertTrue(rowin.calling() && party.actor(Role.CHIEF) instanceof MigurdActor firstChief
                    && firstChief.blockPosition().equals(plan.hearth()),
                    "A real call closes Rowin's eyes and orders Rokus from his hearth");
            peer.setShiftKeyDown(true);
            try {
                contact(h, peer, party.actor(Role.ERIS));
            } finally {
                peer.setShiftKeyDown(false);
            }
            h.assertTrue(messages(peer, LEAVE_HINT) == 1 && messages(p, LEAVE_HINT) == 1,
                    "Automatic leader and explicit joiner each receive the hint exactly once");
            h.assertTrue(DialogueChannelChecks.hasPage(peer.lastTurn(),"dialogue.jobless_reincarnation.journey.party.manage")
                    && peer.lastTurn().choices().size()==2
                    && DialogueChannelChecks.contains(peer.lastTurn().choices().getFirst(),
                            "dialogue.jobless_reincarnation.journey.party.choice.stay")
                    && DialogueChannelChecks.contains(peer.lastTurn().choices().getLast(),LINE+"party.choice.leave"),
                    "Staying must be the default, leaving is a separate choice");
            b.close();
            h.assertTrue(!FirstFire.canVisitVillage(peer) && !NpcDialogues.reading(peer) && MigurdVisit.borrowed(w)
                    && NpcDialogues.reading(p) && party.actor(Role.GATEKEEPER) == rowin && !rowin.calling(),
                    "The caller logged out: Rowin opens his eyes, keeping the remaining reader's scene");

            p.answer(halt, 0);
            var call = turn(h, p, "gate.ruijerd_defend", LINE + "gate.choice.call_chief");
            p.answer(halt, 0);
            h.assertTrue(p.lastTurn() == call && NpcDialogues.reading(p), "Replay cannot consume a new turn");
            p.answer(call, 0);
            var chief = (MigurdActor) party.actor(Role.CHIEF);
            var chiefPost = plan.gateOffset(1,2);
            h.assertTrue(chief != null && chief.person() == MigurdActor.Person.ROKUS
                    && chief.blockPosition().equals(plan.hearth()) && chief.getMainHandItem().isEmpty()
                    && party.headingFor(Role.CHIEF,chiefPost), "The call starts at the hearth, with a gate destination");
            tick(w);
            h.assertTrue(rowin.calling() && !NpcDialogues.reading(p) && chief.walking()
                    && !party.settled(Role.CHIEF,chiefPost), "One live chief starts the checked navigation route");

            // This admission fixture runs in one tick. Drive the real wait predicate
            // with the elapsed call time and later supply the already-dispatched actor's arrival.
            var readers = (Map<?, ?>) field(MigurdVisit.class, "readers").get(scene);
            Object reader = readers.get(p);
            Field called = field(reader.getClass(), "called");
            long now = w.getGameTime();
            h.assertTrue(called.getLong(reader) == now, "The real call button started the silence");
            called.setLong(reader, now - 60);
            tick(w);
            h.assertTrue(party.actor(Role.CHIEF) == chief && rowin.calling() && !party.settled(Role.CHIEF,chiefPost),
                    "Waiting continues after sixty until this same chief arrives");
            quietGate(h,p,rowin);
            h.assertTrue(hinted(p,"message.jobless_reincarnation.migurd.still_walking"),
                    "The live interaction gives the wait hint during Rokus's walk");
            FirstFireParty.face(chief,chiefPost,chief.getYRot());
            called.setLong(reader, now - 59);
            tick(w);
            h.assertTrue(party.settled(Role.CHIEF,chiefPost) && rowin.calling(), "An early arrival cannot skip the silence");
            quietGate(h,p,rowin);
            called.setLong(reader, now - 60);
            tick(w);
            h.assertTrue(party.actor(Role.CHIEF) == chief && party.settled(Role.CHIEF,chiefPost) && !rowin.calling(),
                    "The same chief stands and opens the question after sixty ticks");
            contact(h, p, rowin);
            var ask = turn(h, p, "gate.rokus_ask", LINE + "gate.choice.ruijerd_vouch");
            h.assertTrue(ask.choices().size() == 1, "No borrowed lesson or amulet");
            p.answer(ask, 0);
            var vouch = turn(h, p, "gate.branch_c.ruijerd_vouch", NEXT);
            p.answer(vouch, 0);
            var allow = turn(h, p, "gate.branch_c.rokus_allow", NEXT);
            h.assertTrue(MigurdProgress.read(p).step() == MigurdProgress.Step.GATE,
                    "No durable admission before the final answer");
            p.answer(allow, 0);
            h.assertTrue(called.getLong(reader)<0, "A former gate call cannot summon the chief for a later party");
            var saved = MigurdProgress.read(p);
            h.assertTrue(saved.step() == MigurdProgress.Step.HEARTH
                    && saved.introduction() == MigurdProgress.Introduction.GUARANTOR
                    && !saved.recognized() && !saved.reported() && !saved.bladeClaimed(),
                    "Only the personal guarantee was recorded");
            p.answer(allow, 0);
            h.assertValueEqual(MigurdProgress.read(p), saved, "Final reply cannot advance the scene again");

            FirstFire.left(p);
            h.assertTrue(!FirstFire.canVisitVillage(p) && !MigurdVisit.borrowed(w)
                    && !MigurdVisit.guiding(p) && !visits.containsKey(w) && rowin.isRemoved(),
                    "The last departing reader releases the whole cast and route");
            var cleared = p.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(cleared.clear() && cleared.sessionId().equals(gateGuide.sessionId())
                    && cleared.revision() > gateGuide.revision(), "The original route was withdrawn");
            // Reopen a scene, not the server. The same current AT_CAMP receipt must be read again.
            FirstFire.arrived(p);
            retryAfterInterruptedCast(h,p,plan);
            var resumed = install(w, plan);
            admit(h, resumed, p);
            var newCast = (MigurdParty) field(MigurdVisit.class, "actors").get(resumed);
            var newRowin = (MigurdActor) newCast.actor(Role.GATEKEEPER);
            h.assertTrue(newRowin != null && newRowin != rowin && newRowin.getUUID().equals(rowin.getUUID())
                    && !newRowin.calling() && !newRowin.offering() && !newRowin.walking(),
                    "Reopening reuses the village identity with clean gestures");
            h.assertTrue(MigurdVisit.borrowed(w) && MigurdVisit.guiding(p), "Reopened personal guidance");
            var next = p.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(!next.clear() && !next.sessionId().equals(gateGuide.sessionId())
                    && next.target().equals(plan.hearth()), "New route leads to the hearth instead of replaying the gate");
            p.answer(allow, 0);
            h.assertValueEqual(MigurdProgress.read(p), saved, "An old reply cannot cross a scene boundary");
            String hearthHint = "hint.jobless_reincarnation.migurd.chief_hearth";
            long seen = messages(p, hearthHint);
            quietGate(h, p, newRowin);
            h.assertTrue(messages(p, hearthHint) == seen + 1 && MigurdProgress.read(p).equals(saved)
                    && MigurdVisit.guiding(p), "Clicking Rowin on the way to the hearth gives a fresh hint only");
            overnightAndFarewell(h, p, plan, resumed);
        } finally {
            try { a.leave(); }
            finally {
                try { b.leave(); }
                finally {
                    // A failed assertion can leave an installed but still empty director.
                    if (visits.containsKey(w)) {
                        var close = MigurdVisit.class.getDeclaredMethod("close");
                        close.setAccessible(true);
                        close.invoke(visits.get(w));
                    }
                }
            }
        }
    }

    /** Exercise the actual director's failed-actor exit without changing the world clock. */
    @SuppressWarnings("unchecked")
    private static void retryAfterInterruptedCast(GameTestHelper h, CampLessonProbe p, MigurdMeeting.Plan plan)
            throws ReflectiveOperationException {
        var w = p.serverLevel();
        var locks = (Map<ServerLevel, Long>) field(MigurdVisit.class, "RETRY_AFTER").get(null);
        h.assertFalse(locks.containsKey(w), "An earlier failure still owns this fixture");
        try {
            var failed = install(w, plan);
            admit(h, failed, p);
            var actors = (MigurdParty) field(MigurdVisit.class, "actors").get(failed);
            var speaker = actors.actor(Role.GATEKEEPER);
            h.assertTrue(speaker != null && MigurdVisit.borrowed(w), "Cast existed before the interruption");
            long start = w.getGameTime();
            speaker.discard();
            tick(w);
            h.assertTrue(!visits().containsKey(w) && !MigurdVisit.borrowed(w)
                    && Long.valueOf(start + 200).equals(locks.get(w)), "A new scene must inherit a full ten-second pause");
            var cooling = MigurdVisit.class.getDeclaredMethod("cooling", ServerLevel.class, long.class);
            cooling.setAccessible(true);
            h.assertTrue((boolean) cooling.invoke(null, w, start + 199)
                    && !(boolean) cooling.invoke(null, w, start + 200)
                    && !locks.containsKey(w), "One tick early must fail, the boundary must admit again");
        } finally {
            locks.remove(w);
        }
    }

    /** Walk a guest through both personal choices on the actual server dialogue channel. */
    private static void overnightAndFarewell(GameTestHelper h, CampLessonProbe p, MigurdMeeting.Plan plan,
                                              MigurdVisit resumed) throws Exception {
        var w=h.getLevel();
        var cast=(MigurdParty)field(MigurdVisit.class,"actors").get(resumed);
        p.stand(plan.hearth().north().getBottomCenter(),0);
        var chief=cast.actor(Role.CHIEF);
        h.assertTrue(chief!=null && cast.settled(Role.CHIEF), "The chief must actually be in the room");
        contact(h,p,chief);
        for (var line : List.of("hearth.rokus_plan","hearth.ruijerd_town_limit","hearth.rokus_purpose"))
            p.answer(turn(h,p,line,NEXT),0);
        p.answer(turn(h,p,"hearth.ruijerd_past_1",LINE+"hearth.choice.promise_help"),0);
        p.answer(turn(h,p,"hearth.ruijerd_accept",NEXT),0);
        p.answer(turn(h,p,"hearth.eris_nod",NEXT),0);
        var rest=turn(h,p,"hearth.rokus_rest_offer",LINE+"hearth.choice.eat_and_sleep");
        p.answer(rest,1);
        h.assertTrue(MigurdProgress.read(p).step()==MigurdProgress.Step.HEARTH, "A walk is not an overnight stay");
        contact(h,p,chief);
        long day=w.getDayTime();
        int meal=5;
        p.getFoodData().setFoodLevel(meal);
        var accepted=turn(h,p,"hearth.rokus_rest_offer",LINE+"hearth.choice.eat_and_sleep");
        p.answer(accepted,0);
        h.assertTrue(MigurdProgress.read(p).step()==MigurdProgress.Step.OVERNIGHT && w.getDayTime()==day
                && p.getFoodData().getFoodLevel()>meal, "Night is personal and the meal restores hunger");
        int after=p.getFoodData().getFoodLevel();
        p.answer(accepted,0);
        h.assertTrue(p.getFoodData().getFoodLevel()==after && p.received(NpcDialoguePayload.class).stream()
                .filter(q -> DialogueChannelChecks.hasPage(q,"message.jobless_reincarnation.migurd.sleep_narration")).count()==1,
                "Single meal and exactly one fade notice");
        FirstFire.left(p);
        FirstFire.arrived(p);
        p.stand(plan.gate().getBottomCenter(),0);
        var dawn=install(w,plan);
        admit(h,dawn,p);
        tick(w);
        tick(w);
        var family=(MigurdParty)field(MigurdVisit.class,"actors").get(dawn);
        var father=(MigurdActor) family.actor(Role.GATEKEEPER);
        var man=family.actor(Role.RUIJERD);
        var girl=family.actor(Role.ERIS);
        h.assertTrue(man != null && girl != null && MigurdVisit.takeForRoad(p)==null && MigurdVisit.pending(p),
                "The road must not prematurely take either party member");
        h.assertTrue(family.settled(Role.MOTHER) && father!=null && father.offering() && !father.calling()
                && MigurdProgress.read(p).step()==MigurdProgress.Step.FAREWELL,
                "Interrupted overnight resumes at a real farewell, never a second meal");
        for (int slot=0; slot<p.getInventory().items.size();slot++)
            p.getInventory().items.set(slot,new ItemStack(Items.STONE,64));
        contact(h,p,father);
        p.answer(turn(h,p,"farewell.vouch.rowin_call",NEXT),0);
        p.answer(turn(h,p,"farewell.vouch.rokari_greet",NEXT),0);
        p.answer(turn(h,p,"farewell.vouch.rowin_gift",LINE+"farewell.choice.accept_blade"),0);
        h.assertTrue(MigurdProgress.read(p).canClaimBlade() && !MigurdVisit.borrowed(w) && !father.offering()
                && father.getMainHandItem().isEmpty(), "A full bag leaves the gift pending and Rowin returns to his post");
        p.getInventory().items.set(13,ItemStack.EMPTY);
        contact(h,p,father);
        var claim=turn(h,p,"farewell.blade_reclaim_prompt",LINE+"farewell.choice.reclaim_blade");
        p.answer(claim,0);
        p.answer(claim,0);
        h.assertTrue(MigurdProgress.read(p).bladeClaimed()
                && p.getInventory().getItem(13).is(ModContent.ROWIN_CURVED_BLADE.get())
                && p.getInventory().countItem(ModContent.ROWIN_CURVED_BLADE.get())==1,
                "Exactly one real blade reaches the owner, even on replay");
        try {
            villageGifts(h, p, plan, family);
            h.assertTrue(!MigurdVisit.pending(p) && man.isAlive() && girl.isAlive(),
                    "Allow road admission without erasing the standing pair");
            var outgoing = MigurdVisit.takeForRoad(p);
            h.assertTrue(outgoing != null && outgoing.guide()==man && outgoing.eris()==girl
                    && family.roleOf(man)==null && family.roleOf(girl)==null
                    && MigurdVisit.takeForRoad(p)==null, "Once, in place, after a full-bag farewell");
            FirstFire.left(p);
            h.assertTrue(!father.isAlive() && man.isAlive() && girl.isAlive() && !visits().containsKey(w),
                    "The village relinquishes only its own actors");
        } finally {
            if (man != null && w.getEntity(man.getUUID()) == man) man.discard();
            if (girl != null && w.getEntity(girl.getUUID()) == girl) girl.discard();
        }
    }

    private static void villageCompanions(GameTestHelper h, CampLessonProbe p, MigurdParty party) throws Exception {
        var saved = MigurdProgress.read(p);
        h.assertTrue(messages(p, LEAVE_HINT) == 1, "First automatic village membership explains how to leave");
        for (int n : List.of(1, 2, 1)) {
            for (var role : List.of(Role.RUIJERD, Role.ERIS)) {
                var actor = party.actor(role);
                String name = role == Role.RUIJERD ? "ruijerd" : "eris";
                contact(h, p, actor);
                var reply = turn(h, p, "companion." + name + "." + n, STAY);
                h.assertTrue(reply.npcUuid().equals(actor.getUUID()) && reply.npcId() == actor.getId()
                        && reply.speaker().equals(actor.getName()) && reply.pages().size() == 1
                        && reply.choices().size() == 1, "Each companion speaks their own line and only offers Stay");
                p.answer(reply, 0);
                h.assertTrue(!NpcDialogues.reading(p) && MigurdVisit.borrowed(p.serverLevel())
                        && MigurdVisit.guiding(p) && saved.equals(MigurdProgress.read(p)),
                        "An ordinary reply preserves membership, the gate marker and the personal step");
            }
        }
        h.assertTrue(messages(p, LEAVE_HINT) == 1, "Repeated small talk never repeats the controls hint");
    }

    /** The interaction anchor validates range. The name belongs to the actual speaker, including Rowin on Rokari. */
    private static void villageReply(GameTestHelper h, CampLessonProbe p, Mob anchor, String speaker, String page) {
        contact(h, p, anchor);
        var reply = p.lastTurn();
        h.assertTrue(reply.mode() == NpcDialoguePayload.Mode.TALK && reply.npcId() == anchor.getId()
                && reply.npcUuid().equals(anchor.getUUID()) && NpcDialogues.hasReader(anchor)
                && DialogueChannelChecks.contains(reply.speaker(), "entity.jobless_reincarnation." + speaker)
                && reply.pages().size() == 1 && DialogueChannelChecks.hasPage(reply, LINE + page)
                && reply.choices().size() <= 1, "One private reply with correct anchor and speaker: " + page);
        int close = reply.choices().isEmpty() ? NpcDialogueChoicePayload.CLOSE : 0;
        p.answer(reply, close);
        p.answer(reply, close);
        h.assertTrue(!NpcDialogues.reading(p) && p.lastTurn().mode() == NpcDialoguePayload.Mode.CLOSE
                && p.lastTurn().sessionId().equals(reply.sessionId())
                && p.received(NpcDialoguePayload.class).stream().noneMatch(msg ->
                        msg.mode() == NpcDialoguePayload.Mode.NARRATION && DialogueChannelChecks.hasPage(msg, LINE + page)),
                "No narration copy, duplicate acknowledgement or lingering menu: " + page);
    }

    private static void villageGifts(GameTestHelper h, CampLessonProbe p, MigurdMeeting.Plan plan, MigurdParty cast)
            throws Exception {
        var w = p.serverLevel();
        var saved = MigurdProgress.read(p);
        var blade = ModContent.ROWIN_CURVED_BLADE.get();
        for (var role : List.of(Role.MOTHER, Role.GATEKEEPER)) {
            villageReply(h, p, cast.actor(role), "rowin_migurdia", "farewell.blade_already_claimed");
            h.assertTrue(saved.equals(MigurdProgress.read(p)) && p.getInventory().countItem(blade) == 1,
                    "Neither parent can issue a second blade");
        }

        var chief = cast.actor(Role.CHIEF);
        var meat = DemonSupplies.get("cooked_tortoise_meat");
        h.assertTrue(chief != null && cast.settled(Role.CHIEF) && w.players().size() == 1
                && w.players().contains(p), "Isolated single visitor with the real chief");
        var original = p.position();
        float yaw = p.getYRot();
        long day = w.getDayTime();
        try {
            p.stand(plan.hearth().north().getBottomCenter(), 0);
            villageReply(h, p, chief, "rokus_migurdia", "meal.already");
            h.assertTrue(saved.equals(MigurdProgress.read(p)) && p.getInventory().countItem(meat) == 0,
                    "The overnight meal already counts today");
            // No intervening world tick. Reuse the full inventory from the pending gift test.
            w.setDayTime(day + 24_000L);
            villageReply(h, p, chief, "rokus_migurdia", "meal.full");
            h.assertTrue(saved.equals(MigurdProgress.read(p)) && p.getInventory().countItem(meat) == 0,
                    "A full pack leaves tomorrow's receipt available");
            p.getInventory().items.set(14, ItemStack.EMPTY);
            villageReply(h, p, chief, "rokus_migurdia", "meal.give");
            var given = MigurdProgress.read(p);
            h.assertTrue(given.mealDay() == saved.mealDay() + 1 && given.step() == saved.step()
                    && given.bladeClaimed() && given.introduction() == saved.introduction()
                    && p.getInventory().getItem(14).is(meat) && p.getInventory().countItem(meat) == 1,
                    "One real serving, even if the acknowledgement is replayed");
            villageReply(h, p, chief, "rokus_migurdia", "meal.already");
            h.assertTrue(given.equals(MigurdProgress.read(p)) && p.getInventory().countItem(meat) == 1
                    && p.getInventory().countItem(blade) == 1, "Same-day repeat grants nothing");
        } finally {
            w.setDayTime(day);
            p.stand(original, yaw);
        }
    }

    private static void sharedFarewell(GameTestHelper h, BlockPos gate, Visitor a, Visitor b) throws Exception {
        var w = h.getLevel();
        var plan = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4));
        try {
            // Set only the two test readers' personal setup. The departure buttons and
            // the release of the second visitor go through the real server entry points.
            for (var p : List.of(a.p, b.p)) {
                route(h, p);
                MigurdProgress.read(p).introduce(p, MigurdProgress.Introduction.GUARANTOR)
                        .advance(p, MigurdProgress.Step.OVERNIGHT).advance(p, MigurdProgress.Step.FAREWELL);
            }
            var scene = install(w, plan);
            admit(h, scene, a.p);
            // Leave Rokari's flank free and stay within ordinary interaction reach.
            b.p.stand(gate.east(2).getBottomCenter(), 0);
            admit(h, scene, b.p);
            var party = (MigurdParty) field(MigurdVisit.class, "actors").get(scene);
            var rowin = (MigurdActor) party.actor(Role.GATEKEEPER);
            h.assertTrue(rowin != null && rowin.offering() && party.settled(Role.MOTHER), "Shared farewell");
            contact(h, b.p, rowin);
            b.p.answer(turn(h, b.p, "party.busy_prompt", LINE + "party.choice.join"), 0);
            contact(h, a.p, rowin);
            a.p.answer(turn(h, a.p, "farewell.vouch.rowin_call", NEXT), 0);
            a.p.answer(turn(h, a.p, "farewell.vouch.rokari_greet", NEXT), 0);
            a.p.answer(turn(h, a.p, "farewell.vouch.rowin_gift", LINE + "farewell.choice.accept_blade"), 0);
            var blade = ModContent.ROWIN_CURVED_BLADE.get();
            h.assertTrue(MigurdProgress.read(a.p).bladeClaimed() && a.p.getInventory().countItem(blade)==1
                    && MigurdProgress.read(b.p).step()==MigurdProgress.Step.FAREWELL
                    && b.p.getInventory().countItem(blade)==0 && rowin.offering() && MigurdVisit.borrowed(w),
                    "One collection leaves the shared posture and the other reader's story alone");
            h.assertTrue(MigurdVisit.takeForRoad(a.p)==null, "The companion lease still belongs to the village");
            b.close();
            h.assertTrue(rowin.isAlive() && !rowin.offering() && !rowin.calling() && !MigurdVisit.borrowed(w)
                    && rowin.getMainHandItem().isEmpty(), "The last farewell reader left: Rowin guards again");
        } finally {
            try { a.leave(); }
            finally {
                b.leave();
                var scene = visits().get(w);
                if (scene != null) {
                    var close = MigurdVisit.class.getDeclaredMethod("close");
                    close.setAccessible(true);
                    close.invoke(scene);
                }
            }
        }
    }

    private static void earlyGate(GameTestHelper h, BlockPos gate, Visitor a, Visitor b) throws Exception {
        var w = h.getLevel();
        var p = a.p;
        var receipt = clearedRoad(h,p);
        var plan = new MigurdMeeting.Plan(gate.south(4),gate,gate.south(4),gate.south(4).west(2));
        var scene = install(w, plan);
        var actors = (MigurdParty) field(MigurdVisit.class,"actors").get(scene);
        try (var stranger = new Visitor(w, gate.west(2))) {
            h.assertFalse(FirstFireProgress.visiting(stranger.p), "Walking up without a voyage grants no preview");
            view(scene,stranger.p);
            p.stand(gate.north(65).getBottomCenter(),0);
            view(scene,p);
            tick(w);
            h.assertTrue(actors.actor(Role.GATEKEEPER)==null, "A passport still needs the sixty-four-block radius");

            p.stand(gate.north(64).getBottomCenter(),0);
            view(scene,p);
            tick(w);
            var firstSight = actors.actor(Role.GATEKEEPER);
            h.assertTrue(firstSight != null, "A player at exactly sixty-four blocks sees Rowin");

            p.stand(gate.north(60).getBottomCenter(),0);
            view(scene,p);
            tick(w);
            var rowin = actors.actor(Role.GATEKEEPER);
            h.assertTrue(rowin instanceof MigurdActor && rowin==firstSight && rowin.blockPosition().equals(plan.gatekeeper())
                    && !MigurdVisit.borrowed(w) && !MigurdVisit.holdsCompanions(w) && !MigurdVisit.waiting(w)
                    && !MigurdVisit.pending(p) && !MigurdVisit.guiding(p)
                    && actors.actor(Role.RUIJERD)==null && actors.actor(Role.CHIEF)==null
                    && FirstFireProgress.read(p).equals(receipt), "Only Rowin is visible to the approaching CLEARED player");

            p.stand(gate.getBottomCenter(),0);
            quietGate(h,p,rowin);
            h.assertTrue(hinted(p,"message.jobless_reincarnation.migurd.still_walking")
                    && p.received(RoaWaypointPayload.class).isEmpty(), "A premature click is private and sets no route");
            quietGate(h,stranger.p,rowin);
            h.assertFalse(hinted(stranger.p,"message.jobless_reincarnation.migurd.still_walking"),
                    "Another person's live gate cannot confer a ticket");

            // Complete this fixture's personal milestone. The escort's original pair
            // and exact hand-off are tested by FirstFireHandoffGameTests.
            receipt.advance(p,Step.VILLAGE);
            FirstFire.arrived(p);
            p.stand(gate.north(65).getBottomCenter(),0);
            admit(h,scene,p);
            h.assertTrue(!MigurdVisit.borrowed(w) && actors.actor(Role.GATEKEEPER)==rowin,
                    "Only an existing preview is retained outside the entrance radius");
            p.stand(gate.north(64).getBottomCenter(),0);
            h.assertTrue(VoyageService.safeActivity(p,false),"The returning visitor must be in an active chunk");
            admit(h,scene,p);
            var guide = actors.actor(Role.RUIJERD);
            var eris = actors.actor(Role.ERIS);
            h.assertTrue(MigurdVisit.borrowed(w) && MigurdVisit.guiding(p) && guide!=null && eris!=null
                    && actors.actor(Role.GATEKEEPER)==rowin, "Returning at sixty-four shows the same guard and both companions");
            p.stand(gate.north(80).getBottomCenter(),0);
            tick(w);
            h.assertTrue(actors.actor(Role.GATEKEEPER)==rowin && actors.actor(Role.RUIJERD)==guide
                    && actors.actor(Role.ERIS)==eris, "A small retreat never replaces any of the three actors");

            p.stand(gate.getBottomCenter(),0);
            contact(h,p,rowin);
            turn(h,p,"gate.rowin_halt",NEXT);
        } finally {
            try { a.leave(); }
            finally {
                b.leave();
                if (visits().get(w)==scene) {
                    var close = MigurdVisit.class.getDeclaredMethod("close");
                    close.setAccessible(true);
                    close.invoke(scene);
                }
            }
        }
    }

    private static void view(MigurdVisit scene, ServerPlayer p) throws ReflectiveOperationException {
        var record = MigurdVisit.class.getDeclaredMethod("preview", ServerPlayer.class, long.class);
        record.setAccessible(true);
        record.invoke(scene,p,p.serverLevel().getGameTime());
    }

    @SuppressWarnings("unchecked")
    private static boolean hinted(CampLessonProbe p, String translation) throws ReflectiveOperationException {
        var packets = (List<ClientboundSystemChatPacket>) field(CampLessonProbe.class,"hints").get(p);
        return packets.stream().anyMatch(q -> DialogueChannelChecks.contains(q.content(),translation));
    }

    @SuppressWarnings("unchecked")
    private static long messages(CampLessonProbe p, String key) throws ReflectiveOperationException {
        var hints = (List<ClientboundSystemChatPacket>) field(CampLessonProbe.class, "hints").get(p);
        return p.notices(key) + DialogueChannelChecks.chatCount(hints, key);
    }

    private static void quietGate(GameTestHelper h, CampLessonProbe p, Mob rowin) {
        int before=p.received(NpcDialoguePayload.class).size();
        h.assertTrue(NpcDialogues.validSpeaker(p,rowin), "The wait hint must be tested in normal speaking range");
        var click=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(
                p,InteractionHand.MAIN_HAND,rowin,Vec3.ZERO));
        h.assertTrue(click.isCanceled() && !NpcDialogues.reading(p)
                && p.received(NpcDialoguePayload.class).size()==before, "The guard opened no premature dialogue");
    }

    private static void contact(GameTestHelper h, CampLessonProbe p, Mob mob) {
        h.assertTrue(NpcDialogues.validSpeaker(p,mob), "In reach of the live actor");
        var count=p.received(NpcDialoguePayload.class).size();
        var precise=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteractSpecific(
                p,InteractionHand.MAIN_HAND,mob,Vec3.ZERO));
        var fallback=NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(
                p,InteractionHand.MAIN_HAND,mob));
        h.assertTrue(precise.isCanceled() && fallback.isCanceled() && NpcDialogues.reading(p)
                && p.received(NpcDialoguePayload.class).size()==count+1,
                "One private turn through both actual interaction paths at " + p.serverLevel().getGameTime()
                        + " on " + mob.getType() + " (grounded=" + mob.onGround() + ", ticks=" + mob.tickCount
                        + ", active=" + VoyageService.safeActivity(p,false) + ")");
    }

    private static NpcDialoguePayload turn(GameTestHelper h, CampLessonProbe p, String page, String choice) {
        var turns = p.received(NpcDialoguePayload.class);
        h.assertTrue(!turns.isEmpty(), "No private dialogue for " + page);
        var turn = turns.getLast();
        String expectedKey = page.startsWith("dialogue.") ? page : LINE + page;
        h.assertTrue(turn.mode() == NpcDialoguePayload.Mode.TALK && DialogueChannelChecks.hasPage(turn, expectedKey)
                && !turn.choices().isEmpty() && DialogueChannelChecks.contains(turn.choices().getFirst(), choice),
                "Unexpected private dialogue for " + page);
        return turn;
    }

    private static void tick(ServerLevel w) {
        MigurdVisit.tick(new ServerTickEvent.Post(() -> true, w.getServer()));
    }

    private static boolean accepts(ServerPlayer p) throws ReflectiveOperationException {
        var method = MigurdVisit.class.getDeclaredMethod("candidate", ServerPlayer.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, p);
    }

    @SuppressWarnings("unchecked")
    private static Map<ServerLevel, MigurdVisit> visits() throws ReflectiveOperationException {
        return (Map<ServerLevel, MigurdVisit>) field(MigurdVisit.class, "VISITS").get(null);
    }

    private static MigurdVisit install(ServerLevel w, MigurdMeeting.Plan plan) throws ReflectiveOperationException {
        var constructor = MigurdVisit.class.getDeclaredConstructor(ServerLevel.class, MigurdMeeting.Plan.class);
        constructor.setAccessible(true);
        var scene = constructor.newInstance(w, plan);
        if (visits().putIfAbsent(w, scene) != null) throw new AssertionError("Another scene owns the level");
        return scene;
    }

    private static void admit(GameTestHelper h, MigurdVisit scene, ServerPlayer p) throws ReflectiveOperationException {
        h.assertTrue(accepts(p), "Director rejects visitor");
        var near = MigurdVisit.class.getDeclaredMethod("nearVillage", ServerPlayer.class);
        near.setAccessible(true);
        h.assertTrue((boolean) near.invoke(null, p), "The atlas village must be near the physical visitor");
        var welcome = MigurdVisit.class.getDeclaredMethod("welcome", ServerPlayer.class);
        welcome.setAccessible(true);
        welcome.invoke(scene, p);
        tick(p.serverLevel());
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** CampLessonProbe supplies the configured channel. Register it like StoneTreantParty for a single tick. */
    private static final class Visitor implements AutoCloseable {
        final CampLessonProbe p;
        final List<ServerPlayer> players;
        final Map<UUID, ServerPlayer> ids;
        final Map<?, ?> stats, advancements;
        boolean closed;

        @SuppressWarnings("unchecked")
        Visitor(ServerLevel level, BlockPos where) throws ReflectiveOperationException {
            var list = level.getServer().getPlayerList();
            players = (List<ServerPlayer>) field(PlayerList.class, "players").get(list);
            ids = (Map<UUID, ServerPlayer>) field(PlayerList.class, "playersByUUID").get(list);
            stats = (Map<?, ?>) field(PlayerList.class, "stats").get(list);
            advancements = (Map<?, ?>) field(PlayerList.class, "advancements").get(list);
            p = new CampLessonProbe(level, where.getBottomCenter());
            try {
                if (ids.putIfAbsent(p.getUUID(), p) != null) throw new AssertionError("Duplicate probe UUID");
                players.add(p);
                p.setData(ModAttachments.NAMING, PlayerNaming.UNKNOWN);
            } catch (RuntimeException | Error error) {
                close();
                throw error;
            }
        }

        void leave() {
            if (closed) return;
            var event = new PlayerEvent.PlayerLoggedOutEvent(p);
            FirstFire.logout(event);
            NpcDialogues.logout(event);
            PlayerDiary.logout(event);
        }

        @Override public void close() {
            if (closed) return;
            try {
                leave();
            } finally {
                closed = true;
                try {
                    p.close();
                } finally {
                    players.removeIf(player -> player == p);
                    ids.remove(p.getUUID(), p);
                    stats.remove(p.getUUID());
                    advancements.remove(p.getUUID());
                }
            }
        }
    }

    // Insert inside MigurdDirectorGameTests, immediately before its final brace. No additional imports.
    // Separate batches: only one fixture may own the temporary admission and daylight rule at a time.
    @GameTest(template = "empty", batch = "migurdRestBoth", timeoutTicks = 2400)
    public static void villageRestWaitsForBothActualAnswersAndOnlyOneMorning(GameTestHelper h) {
        RestRound.begin(h, RestCase.BOTH, RestCase.MIXED);
    }

    @GameTest(template = "empty", batch = "migurdRestReverse", timeoutTicks = 2400)
    public static void villagePeerCanConfirmFirstAndBothReceiveTheNightCueTogether(GameTestHelper h) {
        RestRound.begin(h, RestCase.REVERSE);
    }

    @GameTest(template = "empty", batch = "migurdRestDisconnect", timeoutTicks = 2400)
    public static void villageRestDisconnectReleasesOnlyTheConfirmedVisitor(GameTestHelper h) {
        RestRound.begin(h, RestCase.DISCONNECT);
    }

    @GameTest(template = "empty", batch = "migurdRestFadeDisconnect", timeoutTicks = 2400)
    public static void villageDisconnectDuringTheSharedFadeDoesNotReplayTheCue(GameTestHelper h) {
        RestRound.begin(h, RestCase.DISCONNECT_WHILE_HOLDING);
    }

    @GameTest(template = "empty", batch = "migurdRestOutsider", timeoutTicks = 2400)
    public static void villageRestDoesNotSkipAnUnrelatedPlayersDay(GameTestHelper h) {
        RestRound.begin(h, RestCase.OUTSIDER);
    }

    @GameTest(template = "empty", batch = "migurdRestFrozen", timeoutTicks = 2400)
    public static void villageRestFinishesWithoutChangingAFrozenDay(GameTestHelper h) {
        RestRound.begin(h, RestCase.FROZEN);
    }

    @GameTest(template = "empty", batch = "migurdRestGate", timeoutTicks = 2800)
    public static void firstSleeperCanWalkToTheGateWhileTheOtherFinishesTheMeal(GameTestHelper h) {
        RestRound.begin(h, RestCase.GATE);
    }

    private enum RestCase { BOTH, REVERSE, DISCONNECT, DISCONNECT_WHILE_HOLDING, MIXED, OUTSIDER, FROZEN, GATE }

    private static final class RestRound {
        private static final String NARRATION = "message.jobless_reincarnation.migurd.sleep_narration";
        private static final String WAIT = "hint.jobless_reincarnation.migurd.wait_rest";
        private static final long MORNING = 24_000L;
        private final RestCase scenario;
        private final HearthClock f;
        private final GameTestHelper h;
        private final ServerLevel w;
        private final boolean outsider, cycle, passive;
        private final MigurdMeeting.Plan plan;
        private final List<BlockPos> gatePath;
        private int leg;
        private long gateAt = -1;
        private Visitor third;
        private boolean closed, clockOwned, previousCycle, joined, watchingPackets;
        private long previousDay, first = -1, second = -1, last = -1, dayAtFirst, disconnectAt = -1;
        private long packetTick = -1, postDay, earlyAtPost, lateAtPost;
        private final java.util.function.Consumer<ServerTickEvent.Post> packetsAfter = this::afterPackets;
        private int initialAge;

        RestRound(GameTestHelper helper, RestCase variant) {
            scenario = variant;
            f = new HearthClock(helper);
            h = helper;
            w = f.w;
            outsider = variant == RestCase.OUTSIDER;
            cycle = variant != RestCase.FROZEN;
            passive = variant == RestCase.MIXED;
            // Retain the original room. Only this case needs an exit beyond the old 14-block veto.
            plan = variant == RestCase.GATE ? new MigurdMeeting.Plan(f.plan.meeting(),f.gate.north(10),
                    f.plan.door(),f.plan.hearth()) : f.plan;
            gatePath = variant == RestCase.GATE ? List.of(plan.hearth().north().east(3),
                    plan.farewell().east(3),plan.farewell()) : List.of();
        }

        static void begin(GameTestHelper h, RestCase... scenarios) {
            // No second admission or pad while its predecessor is live. The mixed-control
            // round gets fresh identities and a loaded FAREWELL peer, not a reused confirmation.
            class Batch implements GameTestListener {
                RestRound current;
                int next;
                void release() {
                    if (current != null) current.close();
                }
                @Override public void testStructureLoaded(GameTestInfo info) {}
                @Override public void testPassed(GameTestInfo info, GameTestRunner runner) { release(); }
                @Override public void testFailed(GameTestInfo info, GameTestRunner runner) {
                    try { release(); }
                    catch (RuntimeException e) { info.getError().addSuppressed(e); }
                }
                @Override public void testAddedForRerun(GameTestInfo old, GameTestInfo newer, GameTestRunner runner) {
                    release();
                }
                void sample() {
                    try {
                        if (current == null || current.closed) {
                            if (next == scenarios.length) { h.succeed(); return; }
                            current = new RestRound(h,scenarios[next++]);
                            current.f.warmPad();
                        }
                        current.observe();
                    } catch (Exception | AssertionError e) {
                        throw new IllegalStateException("Rest group "+scenarios[next-1]+" at "
                                +h.getLevel().getGameTime()+", day="+h.getLevel().getDayTime(),e);
                    }
                }
            }
            var batch = new Batch();
            h.testInfo.addListener(batch);
            h.onEachTick(batch::sample);
        }

        private void prepare() throws Exception {
            h.assertTrue(h.getTick() < 2260, "Unloaded hearth fixture");
            if (!w.areEntitiesLoaded(f.chunk.toLong()) || !w.isPositionEntityTicking(f.gate)
                    || !NpcLoadedChunks.ready(w, new AABB(f.gate).inflate(47,0,47))) return;
            h.assertTrue(w.getServer().getPlayerList().getPlayers().isEmpty() && w.players().isEmpty()
                    && !visits().containsKey(w), "Only the isolated GameTest visitors may share this clock");
            for (var pos : BlockPos.betweenClosed(f.gate.offset(-7,-2,gatePath.isEmpty() ? -5 : -13), f.gate.offset(7,-1,13))) {
                h.assertTrue(w.getBlockState(pos).isAir(), "Never overwrite a live floor");
                f.floor.add(pos.immutable());
                w.setBlock(pos,Blocks.STONE.defaultBlockState(),2);
            }
            f.owner = new Visitor(w,f.gate);
            f.trackPlayerFiles(f.owner.p);
            f.peer = new Visitor(w,f.gate.east(3));
            f.trackPlayerFiles(f.peer.p);
            f.p = f.owner.p;
            var expectedPeer = switch (scenario) {
                case DISCONNECT -> MigurdProgress.Step.HEARTH;
                case DISCONNECT_WHILE_HOLDING -> MigurdProgress.Step.OVERNIGHT;
                default -> MigurdProgress.Step.FAREWELL;
            };
            f.admission = MigurdVisitAdmission.open(w,f.atlas,f.p,f.peer.p,expectedPeer);
            for (var p : List.of(f.p,f.peer.p)) {
                route(h,p);
                var checkpoint = MigurdProgress.read(p).introduce(p,MigurdProgress.Introduction.GUARANTOR);
                h.assertTrue(checkpoint.step() == MigurdProgress.Step.HEARTH, "Setup stops before the meal");
                if (passive && p == f.peer.p) {
                    // Reopening after a meal in another visit must not count as consent today.
                    checkpoint.advance(p,MigurdProgress.Step.OVERNIGHT).advance(p,MigurdProgress.Step.FAREWELL);
                }
            }
            f.p.stand(f.plan.hearth().north().getBottomCenter(),0);
            f.peer.p.stand(f.plan.hearth().east().south().getBottomCenter(),0);
            f.scene = install(w,plan);
            f.cast = (MigurdParty) field(MigurdVisit.class,"actors").get(f.scene);
            admit(h,f.scene,f.p);
            admit(h,f.scene,f.peer.p);
            f.chief = f.cast.actor(Role.CHIEF);
            f.guide = (RuijerdActor) f.cast.actor(Role.RUIJERD);
            f.eris = f.cast.actor(Role.ERIS);
            h.assertTrue(f.chief != null && f.guide != null && f.eris instanceof RoaActor, "Loaded hearth cast");
            f.admittedAt = w.getGameTime();
        }

        private void observe() throws Exception {
            if (f.scene == null) { prepare(); return; }
            long now = w.getGameTime();
            h.assertTrue(visits().get(w) == f.scene && f.cast.actor(Role.RUIJERD) == f.guide
                    && f.cast.actor(Role.ERIS) == f.eris, "No replacement actors or scene");
            if (!joined) {
                h.assertTrue(now-f.admittedAt < 100, "No stable personal rest offers");
                if (now-f.admittedAt < 3 || !f.cast.settled(Role.CHIEF)
                        || !f.cast.settled(Role.RUIJERD) || !f.cast.settled(Role.ERIS)
                        || f.guide.campPose() != CampPose.SITTING) return;
                // A returning FAREWELL visitor would get the meal action on Rokus.
                contact(h,f.peer.p,passive ? f.eris : f.chief);
                var invitation = turn(h, f.peer.p, passive
                        ? "dialogue.jobless_reincarnation.journey.party.invite" : "party.busy_prompt",
                        LINE+"party.choice.join");
                f.peer.p.answer(invitation,0);
                joined = true;
                return;
            }
            var early = early();
            var late = late();
            var group = (MigurdGroup<?>) field(MigurdVisit.class,"group").get(f.scene);
            h.assertTrue(group.members().size() == (disconnectAt < 0 ? 2 : 1),
                    "Keep the original village roster apart from the deliberate disconnect");
            if (first < 0) {
                if (outsider) {
                    third = new Visitor(w,f.gate.west(5));
                    f.trackPlayerFiles(third.p);
                    h.assertTrue(!third.p.isSpectator() && w.getServer().getPlayerList().getPlayer(third.p.getUUID()) == third.p,
                            "A separate live non-spectator with no village ticket");
                }
                var rule = w.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
                previousCycle = w.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
                previousDay = w.getDayTime();
                clockOwned = true;
                rule.set(cycle,w.getServer());
                // Village rest advances to the next dawn even when today's time is already morning.
                dayAtFirst = 1_000L;
                w.setDayTime(dayAtFirst);
                first = last = now;
                initialAge = f.guide.tickCount;
                NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                        ServerTickEvent.Post.class, packetsAfter);
                watchingPackets = true;
                confirm(early);
                stillAtHearth();
                h.assertTrue(w.getDayTime() == dayAtFirst && notices(early) == (passive ? 1 : 0)
                        && notices(late) == 0,
                        "Shared rest only waits, while an independent rest sends its own cue immediately");
                return;
            }
            h.assertTrue(now == last+1 && packetTick == last && f.guide.tickCount > initialAge,
                    "Observe every real Post and keep actor ticks live");
            last = now;
            initialAge = f.guide.tickCount;
            int players = disconnectAt >= 0 ? 1 : outsider ? 3 : 2;
            h.assertTrue(w.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DAYLIGHT) == cycle
                    && w.players().size() == players, "Unexpected clock rule or roster");
            long natural = dayAtFirst + (cycle ? now-first : 0);
            long naturalPost = dayAtFirst + (cycle ? packetTick-first : 0);
            if (passive) {
                h.assertTrue(w.getDayTime() == natural && notices(late) == 0 && notices(early) == 1
                        && !waitNotice(early) && MigurdProgress.read(late).step() == MigurdProgress.Step.FAREWELL,
                        "A saved farewell neither consents to today's rest nor delays the independent cue");
                if (now-first >= 48) {
                    h.assertTrue(MigurdProgress.read(early).step() == MigurdProgress.Step.FAREWELL,
                            "Personal progression does not require replaying the passive visitor's meal");
                    verifyAndClose();
                }
                return;
            }
            if (disconnectAt >= 0) {
                int lateCues = second < 0 ? 0 : 1;
                h.assertTrue(earlyAtPost == 1 && lateAtPost == lateCues
                        && notices(early) == 1 && notices(late) == lateCues
                        && postDay == naturalPost && w.getDayTime() == natural,
                        "Flush only an unsent cue, without replaying the shared fade or jumping time");
                // Reader.update runs on multiples of five, at ServerTick.Post. This test
                // observes the previous Post, not the one at the end of the current tick.
                long cueAt = second < 0 ? disconnectAt : second;
                long eligible = cueAt + 24;
                long farewellAt = eligible + Math.floorMod(-eligible, 5L);
                var expectedStep = packetTick < farewellAt
                        ? MigurdProgress.Step.OVERNIGHT : MigurdProgress.Step.FAREWELL;
                h.assertTrue(MigurdProgress.read(early).step() == expectedStep,
                        "Personal farewell after cancellation: cue " + cueAt + ", Post " + packetTick
                                + ", due " + farewellAt + ", expected " + expectedStep);
                if (packetTick >= farewellAt && packetTick-disconnectAt >= 28) {
                    h.assertTrue(station() == MigurdGroup.Station.FAREWELL,
                            "The surviving pair must be at farewell after the personal cut");
                    verifyAndClose();
                }
                return;
            }
            if (second < 0) {
                stillAtHearth();
                h.assertTrue(w.getDayTime() == natural && postDay == naturalPost
                        && earlyAtPost == 0 && lateAtPost == 0 && notices(early) == 0 && notices(late) == 0
                        && MigurdProgress.read(late).step() == MigurdProgress.Step.HEARTH && !waitNotice(late),
                        "One confirmation leaves both fade queues empty and the second visitor uncommitted");
                if (now-first >= 12) {
                    h.assertTrue(waitNotice(early), "Only the first reader receives the village wait hint");
                    h.assertTrue(MigurdProgress.read(early).step()==MigurdProgress.Step.OVERNIGHT
                            && early.received(RoaWaypointPayload.class).stream().noneMatch(marker ->
                                    !marker.clear() && DialogueChannelChecks.contains(marker.label(),
                                            "hint.jobless_reincarnation.migurd.farewell_gate")),
                            "Do not send the first reader to the gate before both have rested");
                }
                if (now-first < 32) return;
                if (!gatePath.isEmpty() && !waitAtGate(now)) return;
                if (scenario == RestCase.DISCONNECT) {
                    // Reproduce the longest scheduling delay: +24 falls just after a
                    // five-tick update. Post +28, not Pre +28, must advance the reader.
                    if (Math.floorMod(now, 5L) != 2) return;
                    restOffer(late);
                    h.assertTrue(NpcDialogues.reading(late) && MigurdProgress.read(late).step() == MigurdProgress.Step.HEARTH,
                            "Leave the second meal confirmation open and unanswered");
                    disconnect(late, now, natural);
                    return;
                }
                // More than the old personal interval has elapsed. Both are still at the same stop.
                second = now;
                confirm(late);
                stillAtHearth();
                h.assertTrue(w.getDayTime() == natural, "Do not jump or move on the last answer");
                return;
            }
            if (!gatePath.isEmpty()) checkGate();
            long age = now-second;
            h.assertTrue(packetTick >= second && earlyAtPost == 1 && lateAtPost == 1
                    && notices(early) == 1 && notices(late) == 1,
                    "The final answer's Post contains both private cues, and neither is repeated");
            if (age <= 10) {
                // This GameTest callback still sees Post age - 1.
                stillAtHearth();
                h.assertTrue(postDay == naturalPost && w.getDayTime() == natural, "Early dawn at "+age);
                if (scenario == RestCase.DISCONNECT_WHILE_HOLDING && age == 3) {
                    var rest = (JourneyClock.Rest)field(MigurdVisit.class, "rest").get(f.scene);
                    h.assertTrue(rest.holding() && MigurdProgress.read(late).step() == MigurdProgress.Step.OVERNIGHT,
                            "Abort inside the shared fade with both personal meals already accepted");
                    disconnect(late, now, natural);
                }
                return;
            }
            long expected = cycle && !outsider ? MORNING + (age-11) : naturalPost;
            h.assertTrue(postDay == expected, "Expected one dawn or natural time only at Post "+packetTick
                    + ", expected="+expected+" actual="+postDay);
            h.assertTrue(station() == MigurdGroup.Station.FAREWELL && f.guide.campPose() != CampPose.SITTING
                    && !f.cast.headingFor(Role.ERIS,f.plan.hearth().east(2)),
                    "The original pair leaves the hearth on the tenth Post even when time cannot advance");
            if (age < 40) return;
            for (var p : List.of(early,late)) {
                h.assertTrue(MigurdProgress.read(p).step() == MigurdProgress.Step.FAREWELL && notices(p) == 1,
                        "Each visitor committed one personal meal and reached farewell");
            }
            if (third != null) h.assertTrue(notices(third.p) == 0, "Outsider must not receive a rest notice");
            verifyAndClose();
        }

        private CampLessonProbe early() { return scenario == RestCase.REVERSE ? f.peer.p : f.p; }
        private CampLessonProbe late() { return scenario == RestCase.REVERSE ? f.p : f.peer.p; }

        private void afterPackets(ServerTickEvent.Post event) {
            if (closed || first < 0 || event.getServer() != w.getServer()) return;
            packetTick = w.getGameTime();
            postDay = w.getDayTime();
            earlyAtPost = notices(early());
            lateAtPost = notices(late());
        }

        private void disconnect(CampLessonProbe late, long now, long day) throws Exception {
            disconnectAt = now;
            f.peer.close();
            h.assertTrue(late.isRemoved() && w.getEntity(late.getUUID()) == null
                    && w.getServer().getPlayerList().getPlayer(late.getUUID()) == null
                    && !NpcDialogues.reading(late) && w.getDayTime() == day,
                    "The second reader really disconnected without advancing time");
        }

        private void verifyAndClose() throws Exception {
            // Re-read the offline peer's expected personal checkpoint after a disconnect.
            f.admission.verify();
            close();
        }

        /** A reader can walk to the gate independently, even while the marker still asks them to wait. */
        private boolean waitAtGate(long now) throws Exception {
            h.assertTrue(now-first < 260, "First reader never reached the gate: "+f.p.position());
            if (leg < gatePath.size()) {
                var start = f.p.position();
                var target = gatePath.get(leg).getBottomCenter();
                var delta = target.subtract(start);
                if (delta.length() > .2) delta = delta.normalize().scale(.2);
                f.p.move(net.minecraft.world.entity.MoverType.PLAYER,delta.add(0,-.08,0));
                f.p.connection.resetPosition();
                h.assertTrue(f.p.onGround() && w.noCollision(f.p) && f.p.position().distanceToSqr(start) <= .201*.201,
                        "Only ordinary grounded steps to the village gate");
                if (target.distanceToSqr(f.p.position()) < .001) {
                    leg++;
                    if (leg == gatePath.size()) gateAt = now;
                }
                return false;
            }
            checkGate();
            return now-gateAt >= 12;
        }

        private void checkGate() {
            h.assertTrue(gateAt >= 0 && f.p.position().distanceToSqr(plan.farewell().getBottomCenter()) < .01
                    && !plan.hearth().closerToCenterThan(f.p.position(),14)
                    && plan.hearth().closerToCenterThan(f.peer.p.position(),3)
                    && w.getServer().getPlayerList().getPlayer(f.p.getUUID()) == f.p && f.p.level()==w,
                    "The original first reader waits beyond 14 blocks while the second stays at the hearth");
        }

        private MigurdGroup.Station station() throws ReflectiveOperationException {
            return (MigurdGroup.Station) field(MigurdVisit.class,"deployed").get(f.scene);
        }

        private void stillAtHearth() throws ReflectiveOperationException {
            h.assertTrue(station()==MigurdGroup.Station.HEARTH && f.cast.settled(Role.RUIJERD)
                    && f.cast.settled(Role.ERIS) && f.guide.campPose()==CampPose.SITTING
                    && ((RoaActor)f.eris).campPose()==CampPose.STAND
                    && f.cast.headingFor(Role.ERIS,f.plan.hearth().east(2)),
                    "The pair must remain seated/standing at the hearth until the deadline");
        }

        private long notices(CampLessonProbe p) {
            var sleep = p.received(NpcDialoguePayload.class).stream()
                    .filter(turn -> DialogueChannelChecks.hasPage(turn,NARRATION)).toList();
            h.assertTrue(sleep.stream().allMatch(m -> m.mode() == NpcDialoguePayload.Mode.NARRATION
                    && m.npcId() == -1 && m.revision() == 0 && m.npcUuid().equals(new UUID(0, 0))
                    && m.dimension().equals(w.dimension().location()) && m.speaker().equals(Component.empty())
                    && m.pages().size() == 1 && m.choices().isEmpty()), "Use the real village rest-fade packet route");
            return sleep.size();
        }

        private boolean waitNotice(CampLessonProbe p) throws ReflectiveOperationException {
            return hinted(p, WAIT) || p.received(RoaWaypointPayload.class).stream()
                    .anyMatch(m -> !m.clear() && DialogueChannelChecks.contains(m.label(), WAIT));
        }

        private NpcDialoguePayload restOffer(CampLessonProbe p) {
            contact(h,p,f.chief);
            for (var line : List.of("hearth.rokus_plan","hearth.ruijerd_town_limit","hearth.rokus_purpose"))
                p.answer(turn(h,p,line,NEXT),0);
            p.answer(turn(h,p,"hearth.ruijerd_past_1",LINE+"hearth.choice.promise_help"),0);
            p.answer(turn(h,p,"hearth.ruijerd_accept",NEXT),0);
            p.answer(turn(h,p,"hearth.eris_nod",NEXT),0);
            return turn(h,p,"hearth.rokus_rest_offer",LINE+"hearth.choice.eat_and_sleep");
        }

        private void confirm(CampLessonProbe p) throws Exception {
            var offer = restOffer(p);
            h.assertTrue(notices(p) == 0, "Do not narrate while the choice is open");
            p.getFoodData().setFoodLevel(5);
            p.answer(offer,0);
            h.assertTrue(MigurdProgress.read(p).step() == MigurdProgress.Step.OVERNIGHT
                    && p.getFoodData().getFoodLevel() > 5 && !NpcDialogues.reading(p), "Genuine personal meal and sleep");
            int food = p.getFoodData().getFoodLevel();
            long sent = notices(p);
            p.answer(offer,0);
            h.assertTrue(p.getFoodData().getFoodLevel() == food && notices(p) == sent, "Reject replay of the last answer");
        }

        void close() {
            if (closed) return;
            closed = true;
            try {
                if (watchingPackets) NeoForge.EVENT_BUS.unregister(packetsAfter);
            } finally {
                closeFixture();
            }
        }

        private void closeFixture() {
            try {
                if (third != null) third.close();
            } finally {
                try { f.close(); }
                finally {
                    if (clockOwned) {
                        w.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(previousCycle,w.getServer());
                        w.setDayTime(previousDay);
                    }
                }
            }
        }
    }
}
