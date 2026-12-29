package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.MigurdParty.Role;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.JourneyProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdProgress;
import dev.joblessreincarnation.worldgen.demon.MigurdVisitAdmission;
import dev.joblessreincarnation.worldgen.demon.VoyageService;
import dev.joblessreincarnation.worldgen.demon.terrain.JourneyRoute;
import dev.joblessreincarnation.worldgen.demon.terrain.MigurdMeeting;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Exercise both directors in the same open-world admission. The flat test world supplies
 * no village or path planner, so only the two plans and elapsed director times are supplied.
 * The production readers, option callbacks, reward store, actual actor leases and queues run.
 * A and B never need to be present in the real player list beyond the one fixture tick.
 */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JourneyHandoffGameTests {
    private static final TicketType<UUID> PAD = TicketType.create("jr_test_cross_handoff", UUID::compareTo, 2380);
    private static final String V = "dialogue.jobless_reincarnation.migurd.";
    private static final String ROAD_MESSAGE = "message.jobless_reincarnation.journey.";
    private static final String VILLAGE_MESSAGE = "message.jobless_reincarnation.migurd.";
    private static final String NEXT = "dialogue.jobless_reincarnation.roa_event.next";
    private static final Class<?> OLD = MigurdDirectorGameTests.class;

    private JourneyHandoffGameTests() {}

    @GameTest(template = "empty", batch = "jrCrossGift", timeoutTicks = 2400)
    public static void pendingFarewellBlocksTheRoadButAnUnclaimedBladeDoesNot(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.admitRoad(f.a);
            h.assertFalse(f.readers().containsKey(f.a) || f.failedReads().containsKey(f.a),
                    "A village reader must not create an early road reader or a 200-tick read penalty");
            for (int i = 0; i < f.a.getInventory().items.size(); i++)
                f.a.getInventory().items.set(i, new ItemStack(Items.STONE, 64));
            var reply = f.offer();
            f.admitRoad(f.a);
            h.assertTrue(MigurdVisit.pending(f.a) && f.readers().isEmpty() && !IslandJourney.busy(f.w),
                    "Still reading the final page is not a departure");
            f.a.answer(reply, 0);
            f.checkTravel(false);
            h.assertTrue(f.a.getInventory().countItem(Items.STONE) == 64 * f.a.getInventory().items.size(),
                    "The full bag must stay intact");
            f.villageAt(f.now + 10);
            f.admitRoad(f.a);
            f.roadAt(f.now + 10);
            f.samePair();
            h.assertTrue(MigurdVisit.guiding(f.a) && !IslandJourney.guiding(f.a),
                    "The pending blade marker wins, but it must not block actor admission");
            f.a.getInventory().items.set(13, ItemStack.EMPTY);
            f.reclaim(reply);
            h.assertTrue(f.a.getInventory().getItem(13).is(ModContent.ROWIN_CURVED_BLADE.get()),
                    "Only the freed slot received the deferred blade");
            f.roadAt(f.now + 20);
            h.assertTrue(!MigurdVisit.guiding(f.a) && IslandJourney.guiding(f.a),
                    "The travel route should take over after a real claim");
            f.samePair();
            MigurdVisit.depart(f.a);
            h.assertTrue(f.father.isRemoved() && !MigurdVisit.pending(f.a),
                    "The local family is gone once its last visitor leaves");
            f.samePair();
            f.owner.logout();
            f.bothGone();
            h.assertFalse(IslandJourney.busy(f.w) || IslandJourney.guiding(f.a), "Released after logout");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossDeadline", timeoutTicks = 2400)
    public static void expiredHandoffReleasesExactlyOnceAndReadmissionCanReclaim(GameTestHelper h) {
        run(h, f -> {
            // Same-tick pre-village miss. The real farewell must invalidate it before its retry deadline.
            f.admitRoad(f.a);
            h.assertTrue(f.failedReads().containsKey(f.a), "Expected a real pre-TRAVEL negative read");
            f.memberAtGate();
            var finalTurn = f.offer();
            f.a.answer(finalTurn, 1);
            f.checkTravel(false);
            h.assertFalse(f.failedReads().containsKey(f.a), "An old negative read must not suppress the handoff");
            f.villageAt(f.now + 99);
            h.assertTrue(f.villageOwns() && !MigurdVisit.borrowed(f.w), "Hold through the last grace tick");
            f.villageAt(f.now + 100);
            f.bothGone();
            h.assertTrue(f.family.actor(Role.GATEKEEPER) == f.father && !f.father.isRemoved(),
                    "Expired borrowed companions must not remove the local family");
            f.admitRoad(f.a);
            f.roadAt(f.now + 110);
            var replacement = f.pair();
            h.assertTrue(replacement != null && replacement.guide() != null && replacement.eris() != null
                    && replacement.guide() != f.man && replacement.eris() != f.girl,
                    "Resume with a newly admitted pair after expiry");
            var newGuide = replacement.guide();
            var newGirl = replacement.eris();
            h.assertTrue(newGuide.getUUID().equals(f.man.getUUID()) && newGirl.getUUID().equals(f.girl.getUUID()),
                    "No extra persistent identities on replacement");
            f.reclaim(finalTurn);
            MigurdVisit.depart(f.a);
            h.assertTrue(replacement.owns(newGuide) && replacement.owns(newGirl),
                    "Old village cleanup must not delete new actors with the same UUIDs");
            f.owner.logout();
            h.assertTrue(newGuide.isRemoved() && newGirl.isRemoved(), "Road cleanup owns the replacement");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossWait", timeoutTicks = 2400)
    public static void realVillageWaiterTimesOutRoadOwnerThenOldLogoutCannotDropNewPair(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.a.answer(f.offer(), 0);
            f.checkTravel(true);
            f.admitRoad(f.a);
            f.roadAt(f.now);
            f.samePair();
            // Removing the old scene means B cannot rely on A's earlier village admission
            // or an actor left behind by that visit. The gatekeeper must be created afresh.
            var oldGatekeeper = f.father;
            MigurdVisit.depart(f.a);
            h.assertTrue(oldGatekeeper.isRemoved() && !f.visits.containsKey(f.w), "Old gate is empty");
            f.samePair();
            f.installVillage(f.b);
            h.assertTrue(MigurdVisit.pending(f.b) && f.father != oldGatekeeper
                    && f.family.actor(Role.RUIJERD) == null && f.family.actor(Role.ERIS) == null,
                    "B has a local gatekeeper even while both companions are away");
            f.roadAt(f.now + 4000);
            f.samePair();
            h.assertFalse(MigurdVisit.waiting(f.w), "Walking up to the gate does not start a lease timeout");
            f.requestAtOccupiedGate();
            f.roadAt(f.now + 4010);
            f.roadAt(f.now + 7600);
            f.samePair();
            f.a.stand(f.gate.north(3).getBottomCenter(), 0);
            f.roadAt(f.now + 7610);
            f.roadAt(f.now + 11200);
            f.samePair();
            f.roadAt(f.now + 11210);
            h.assertFalse(IslandJourney.busy(f.w), "A real waiting village reader finally receives a turn");
            f.bothGone();
            f.villageAt(f.now + 11220);
            Mob newGuide = f.family.actor(Role.RUIJERD);
            Mob newGirl = f.family.actor(Role.ERIS);
            h.assertTrue(MigurdVisit.borrowed(f.w) && !MigurdVisit.waiting(f.w) && newGuide != null && newGirl != null
                    && newGuide != f.man && newGirl != f.girl, "The gate promotes its own reader");
            f.owner.logout();
            h.assertTrue(f.family.roleOf(newGuide) == Role.RUIJERD && f.family.roleOf(newGirl) == Role.ERIS,
                    "Late logout from the old road party cannot touch the newly promoted pair");
            h.assertTrue(MigurdProgress.read(f.b).step() == MigurdProgress.Step.GATE && f.blades(f.b) == 0,
                    "B cannot inherit A's visit or gift");
            f.peer.logout();
            h.assertTrue(newGuide.isRemoved() && newGirl.isRemoved() && f.father.isRemoved(),
                    "No actor survives the final owner");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossAbort", timeoutTicks = 2400)
    public static void departedVillageWaiterAndFailedRoadLeaseLeaveNoOrphans(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            var reply = f.offer();
            f.a.answer(reply, 1);
            f.admitRoad(f.a);
            f.roadAt(f.now);
            f.samePair();
            f.admitVillage(f.b);
            f.requestAtOccupiedGate();
            f.roadAt(f.now + 10);
            f.peer.logout();
            h.assertFalse(MigurdVisit.waiting(f.w), "Logout withdraws the live competing request");
            f.roadAt(f.now + 3610);
            f.samePair();
            // Exercise the actual recovery branch after ownership has changed.
            invoke(IslandJourney.class, null, "backOff",
                    new Class<?>[]{ServerLevel.class, IslandJourney.class, long.class}, f.w, f.road, f.now + 3620);
            f.bothGone();
            h.assertTrue(!IslandJourney.busy(f.w) && !f.trips.containsKey(f.w)
                    && IslandJourney.retryPending(f.w, f.now + 3819)
                    && !IslandJourney.retryPending(f.w, f.now + 3820), "Exact road retry boundary");
            f.reclaim(reply);
            h.assertTrue(f.family.actor(Role.GATEKEEPER) == f.father, "Recovery did not discard the giver");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossMember", timeoutTicks = 2400)
    public static void aRemainingGateMemberKeepsBothActorsWhenTheFirstTravellerFinishes(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.admitVillage(f.b);
            var reply = f.offer();
            // An invitation to B does not change which named dialogue belongs to A.
            f.touch(f.b);
            var invite = f.choice(f.b, V+"party.choice.join", 0);
            f.b.answer(invite, 0);
            h.assertTrue(NpcDialogues.reading(f.a) && !MigurdVisit.waiting(f.w), "B joined during A's last page");
            f.a.answer(reply, 0);
            f.checkTravel(true);
            f.admitRoad(f.a);
            f.admitRoad(f.b);
            f.roadAt(f.now + 10);
            h.assertTrue(f.readers().containsKey(f.a) && !f.readers().containsKey(f.b)
                    && !IslandJourney.busy(f.w) && MigurdVisit.borrowed(f.w) && f.villageOwns(),
                    "A road reader cannot take the actors while B remains in the village party");
            f.owner.logout();
            h.assertTrue(f.villageOwns() && MigurdVisit.pending(f.b) && f.blades(f.b) == 0,
                    "A logging out must not clear B's group or move A's reward to B");
            f.peer.logout();
            f.bothGone();
        });
    }

    @GameTest(template = "empty", batch = "jrCrossGateNames", timeoutTicks = 2400)
    public static void villageNamesTheGateReaderWhenTheLeaderIsReadyToLeave(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.admitVillage(f.b);
            f.touch(f.b);
            f.b.answer(f.choice(f.b, V+"party.choice.join", 0), 0);
            f.villageAt(f.now + 10);
            f.touch(f.a);
            var notices = f.overlays(f.a, ROAD_MESSAGE+"wait_teammate");
            h.assertTrue(notices.size() == 1 && notices.getFirst().getArgs().length == 1
                    && f.b.getDisplayName().equals(notices.getFirst().getArgs()[0])
                    && f.overlays(f.b, ROAD_MESSAGE+"wait_teammate").isEmpty()
                    && !NpcDialogues.reading(f.a) && !NpcDialogues.reading(f.b),
                    "Only the reader ahead sees a hint naming the gate reader, never themselves");
            h.assertTrue(MigurdProgress.read(f.a).step() == MigurdProgress.Step.FAREWELL
                    && MigurdProgress.read(f.b).step() == MigurdProgress.Step.GATE
                    && f.blades(f.a) == 0 && f.blades(f.b) == 0, "Waiting cannot confirm either reader's page");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossGroupFarewell", timeoutTicks = 2400)
    public static void firstSpeakerKeepsThePairWhenTheSecondFinishes(GameTestHelper h) {
        checkGroupFarewell(h, false);
    }

    @GameTest(template = "empty", batch = "jrCrossGroupFarewellReverse", timeoutTicks = 2400)
    public static void secondSpeakerKeepsThePairWhenTheFirstFinishes(GameTestHelper h) {
        checkGroupFarewell(h, true);
    }

    private static void checkGroupFarewell(GameTestHelper h, boolean peerFirst) {
        run(h, MigurdProgress.Step.TRAVEL, f -> {
            f.groupAtFarewell();

            var first = peerFirst ? f.b : f.a;
            var second = peerFirst ? f.a : f.b;
            var firstTurn = f.offer(first);
            var secondTurn = f.offer(second);
            h.assertTrue(NpcDialogues.reading(first) && NpcDialogues.reading(second),
                    "Two private final pages are open for the same village group");

            var guideFeet = f.man.position();
            var erisFeet = f.girl.position();
            var removals = new ArrayList<Integer>();
            Consumer<EntityLeaveLevelEvent> watch = event -> {
                if (event.getLevel() == f.w && (event.getEntity() == f.man || event.getEntity() == f.girl))
                    removals.add(event.getEntity().getId());
            };
            NeoForge.EVENT_BUS.addListener(watch);
            try {
                first.answer(firstTurn, 0);
                f.admitRoad(first);
                f.villageAt(f.now + 10);
                f.roadAt(f.now + 10);
                h.assertTrue(NpcDialogues.reading(second) && !NpcDialogues.reading(first)
                        && MigurdProgress.read(first).step() == MigurdProgress.Step.TRAVEL
                        && MigurdProgress.read(second).step() == MigurdProgress.Step.FAREWELL
                        && f.blades(first) == 1 && f.blades(second) == 0,
                        "The first choice grants only its owner's blade and keeps the other final page open");
                f.sameFeet(guideFeet, erisFeet, "While the other visitor reads");

                var waiting = f.overlays(first, ROAD_MESSAGE+"wait_farewell");
                h.assertTrue(!waiting.isEmpty() && waiting.stream().allMatch(line -> line.getArgs().length == 0),
                        "The first visitor sees the short farewell wait hint, without a player name");
                h.assertTrue(f.overlays(second, ROAD_MESSAGE+"wait_farewell").isEmpty(),
                        "The visitor still reading does not receive the farewell wait hint");

                second.answer(secondTurn, 0);
                f.checkRoadReceipt(f.a, true);
                f.checkRoadReceipt(f.b, true);
                f.sameFeet(guideFeet, erisFeet, "On accepting the last page");
                // The 10-tick party scan can run before the next 20-tick reader scan.
                f.roadBeat(f.now + 20);
                f.samePair();
                f.sameFeet(guideFeet, erisFeet, "At the village-to-road handoff");

                // Cross another reminder interval without answering an invitation or changing teams.
                f.roadBeat(f.now + 230);
                f.samePair();
                h.assertTrue(removals.isEmpty(), "Original companions left the level during handoff: " + removals);
                h.assertTrue(f.overlays(first, ROAD_MESSAGE+"wait_farewell").size() == waiting.size()
                        && f.overlays(second, ROAD_MESSAGE+"wait_farewell").isEmpty(),
                        "Finishing the last page stops the group's farewell wait hints");
                f.noRoadWaitOrRejoin(f.a, f.b);

                // The ordinary sneak-interaction offers Stay/Leave only to a real road member.
                f.a.answer(f.roadMenu(f.a), 0);
                f.b.answer(f.roadMenu(f.b), 1);
                h.assertTrue(f.b.notices(VILLAGE_MESSAGE+"party.left") == 1
                        && f.a.getDisplayName().equals(IslandJourney.escort(f.w)),
                        "Explicit departure still removes B alone");
                f.samePair();
            } finally {
                NeoForge.EVENT_BUS.unregister(watch);
            }
        });
    }

    @GameTest(template = "empty", batch = "jrCrossFarewellRecovery", timeoutTicks = 2400)
    public static void aTemporarilyUnavailableVisitorContinuesWithTheSameParty(GameTestHelper h) {
        run(h, MigurdProgress.Step.TRAVEL, f -> {
            f.finishGroupFarewell(0);
            var guide = f.man.position();
            var eris = f.girl.position();
            int priorFarewellHints = f.overlays(f.a, ROAD_MESSAGE+"wait_farewell").size();
            f.a.setOnGround(false);
            try {
                h.assertTrue(!VoyageService.safeActivity(f.a, false) && VoyageService.safeActivity(f.b, false),
                        "Only A is temporarily unavailable for the first road scan");
                f.roadBeat(f.now + 20);
                f.sameFeet(guide, eris, "First road scan while A is unavailable");
            } finally {
                f.a.setOnGround(true);
            }
            h.assertTrue(VoyageService.safeActivity(f.a, false), "A is ready again at the same spot");

            // Give the director its normal 10-tick scans through the 100-tick recovery deadline.
            long recoveredAt = f.now + 30;
            for (long time = recoveredAt; time <= recoveredAt + 100; time += 10) {
                f.roadBeat(time);
                if (IslandJourney.busy(f.w)) f.samePair();
                else f.sameFeet(guide, eris, "While the ready pair waits for the road");
            }
            f.samePair();
            h.assertTrue(f.overlays(f.a, ROAD_MESSAGE+"wait_farewell").size() == priorFarewellHints
                    && f.overlays(f.b, ROAD_MESSAGE+"wait_farewell").isEmpty(),
                    "Temporary unavailability must not reopen an already completed farewell");
            f.noRoadWaitOrRejoin(f.a, f.b);
            f.a.answer(f.roadMenu(f.a), 0);
            f.b.answer(f.roadMenu(f.b), 0);
        });
    }

    @GameTest(template = "empty", batch = "jrCrossFarewellDisconnect", timeoutTicks = 2400)
    public static void theLastFinisherDisconnectsBeforeHandoffAndOnlyTheOtherContinues(GameTestHelper h) {
        run(h, MigurdProgress.Step.TRAVEL, f -> {
            f.finishGroupFarewell(0);
            f.admitRoad(f.b);
            h.assertTrue(f.readers().containsKey(f.a) && f.readers().containsKey(f.b)
                    && f.villageOwns() && !IslandJourney.busy(f.w),
                    "Both readers have finished, but the road has not yet acquired the pair");
            var guide = f.man.position();
            var eris = f.girl.position();
            f.peer.close(); // Tear down the embedded connection and remove B from both player indexes.
            h.assertTrue(f.b.isRemoved() && f.w.getEntity(f.b.getUUID()) == null
                    && f.w.getServer().getPlayerList().getPlayer(f.b.getUUID()) == null
                    && !f.readers().containsKey(f.b), "B's connection and live road reader are gone");
            f.sameFeet(guide, eris, "The village keeps the pair for the connected traveller");

            f.roadBeat(f.now + 20);
            f.samePair();
            f.sameFeet(guide, eris, "A alone takes the original companions");
            h.assertTrue(f.a.getDisplayName().equals(IslandJourney.escort(f.w))
                    && !f.readers().containsKey(f.b) && !IslandJourney.waiting(f.w),
                    "B's persisted farewell neither carries the party nor leaves a live request");
            f.a.answer(f.roadMenu(f.a), 0);
            f.owner.logout(); // Keep A registered until the admission scope verifies A's voyage receipt.
            f.bothGone();
            h.assertFalse(IslandJourney.busy(f.w), "There is no disconnected member holding the road open");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossUnreadFarewellDisconnect", timeoutTicks = 2400)
    public static void anUnreadFarewellDisconnectKeepsTheOriginalPairForTheFinisher(GameTestHelper h) {
        run(h, MigurdProgress.Step.FAREWELL, f -> {
            f.groupAtFarewell();
            var aTurn = f.offer(f.a);
            var bTurn = f.offer(f.b);
            var guide = f.man.position();
            var eris = f.girl.position();

            f.a.answer(aTurn, 0);
            f.admitRoad(f.a);
            f.roadBeat(f.now + 10);
            f.checkRoadReceipt(f.a, true);
            h.assertTrue(NpcDialogues.reading(f.b) && f.b.lastTurn() == bTurn
                    && MigurdProgress.read(f.b).step() == MigurdProgress.Step.FAREWELL && f.blades(f.b) == 0
                    && f.villageOwns() && !IslandJourney.busy(f.w),
                    "A has finished, while B still holds the original final page and neither actor has been transferred");

            f.peer.close();
            h.assertTrue(f.b.isRemoved() && f.w.getEntity(f.b.getUUID()) == null
                    && f.w.getServer().getPlayerList().getPlayer(f.b.getUUID()) == null
                    && !NpcDialogues.reading(f.b) && f.blades(f.b) == 0,
                    "Disconnecting closes B's unconfirmed page without granting a blade");
            f.sameFeet(guide, eris, "B disconnects with their farewell unanswered");

            f.roadBeat(f.now + 20);
            f.samePair();
            f.sameFeet(guide, eris, "A takes the original companions while B remains offline");
            h.assertTrue(f.a.getDisplayName().equals(IslandJourney.escort(f.w))
                    && !f.readers().containsKey(f.b) && !IslandJourney.waiting(f.w),
                    "The disconnected reader neither boards the road party nor blocks it");
            f.a.answer(f.roadMenu(f.a), 0);
            // The admission scope also reads B's on-disk FAREWELL receipt after both readers are cleaned up.
        });
    }

    @GameTest(template = "empty", batch = "jrCrossGroupDeferredBlade", timeoutTicks = 2400)
    public static void aDeferredBladeDoesNotSplitTheFarewellParty(GameTestHelper h) {
        run(h, MigurdProgress.Step.TRAVEL, f -> {
            f.finishGroupFarewell(1);
            f.roadBeat(f.now + 20);
            f.samePair();
            f.checkRoadReceipt(f.a, false);
            f.checkRoadReceipt(f.b, true);
            f.noRoadWaitOrRejoin(f.a, f.b);
            f.a.answer(f.roadMenu(f.a), 0);
            f.b.answer(f.roadMenu(f.b), 0);

            f.touch(f.a);
            var claim = f.choice(f.a, V+"farewell.choice.reclaim_blade", 0);
            f.b.answer(claim, 0);
            h.assertTrue(NpcDialogues.reading(f.a) && f.a.lastTurn() == claim && f.blades(f.a) == 0,
                    "A still owns the private deferred claim");
            f.a.answer(claim, 0);
            f.a.answer(claim, 0);
            f.checkRoadReceipt(f.a, true);
            f.checkRoadReceipt(f.b, true);
            f.roadBeat(f.now + 30);
            f.samePair();
        });
    }

    @GameTest(template = "empty", batch = "jrCrossFarewellPasserby", timeoutTicks = 2400)
    public static void aReadyUnqueuedPasserbyHasToAcceptAnInvitation(GameTestHelper h) {
        run(h, MigurdProgress.Step.TRAVEL, f -> {
            // Earn B's TRAVEL receipt in a different solo visit. B never joins A's group.
            f.farewellReady(f.b);
            f.installVillage(f.b);
            f.b.answer(f.offer(f.b), 0);
            f.checkRoadReceipt(f.b, true);
            MigurdVisit.depart(f.b);
            h.assertFalse(MigurdVisit.holdsCompanions(f.w), "B's earlier visit relinquished its lease");

            if (f.visits.get(f.w) == f.village) {
                f.admitVillage(f.a);
                f.rememberVillagePair();
            } else f.memberAtGate();

            f.admitRoad(f.b);
            h.assertTrue(VoyageService.safeActivity(f.b, false) && f.readers().containsKey(f.b)
                    && !IslandJourney.busy(f.w) && !IslandJourney.waiting(f.w) && !MigurdVisit.waiting(f.w),
                    "B is a ready road reader with a real personal receipt and no queue entry");
            f.a.answer(f.offer(), 0);
            f.checkRoadReceipt(f.a, true);
            f.roadBeat(f.now + 10);
            f.samePair();
            h.assertTrue(f.a.getDisplayName().equals(IslandJourney.escort(f.w)),
                    "The earlier unqueued road reader cannot take A's departure");
            f.a.answer(f.roadMenu(f.a), 0);

            f.touchRoad(f.b);
            var invitation = f.choice(f.b, V+"party.choice.join", 0);
            h.assertTrue(DialogueChannelChecks.hasPage(invitation, "dialogue.jobless_reincarnation.journey.party.invite"),
                    "The nearby outsider receives an invitation instead of the membership menu");
            f.b.answer(invitation, NpcDialogueChoicePayload.CLOSE);
            h.assertFalse(IslandJourney.waiting(f.w) || NpcDialogues.reading(f.b),
                    "Closing the invitation neither joins nor queues the passerby");
            f.samePair();
        });
    }

    @GameTest(template = "empty", batch = "jrCrossNoSpeaker", timeoutTicks = 2400)
    public static void readyTravellerCanTakeOverWhenAnIdleGateMemberOwnsBothSpeakers(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.admitVillage(f.b);
            var farewell = f.offer();
            f.touch(f.b);
            f.b.answer(f.choice(f.b, V+"party.choice.join", 0), 0);
            f.a.answer(farewell, 0);
            f.checkTravel(true);
            f.admitRoad(f.a);
            f.roadAt(f.now + 10);
            h.assertTrue(f.readers().containsKey(f.a) && f.villageOwns() && MigurdVisit.pending(f.b)
                    && !NpcDialogues.reading(f.b) && !MigurdVisit.waiting(f.w)
                    && !IslandJourney.busy(f.w) && f.pair() == null,
                    "A really finished, B still owns both speakers, and no road invite can be clicked");
            h.assertTrue(MigurdProgress.read(f.b).step() == MigurdProgress.Step.GATE,
                    "B has not reached the farewell");
            for (var key : List.of(ROAD_MESSAGE+"wait_farewell", ROAD_MESSAGE+"waiting", ROAD_MESSAGE+"wait_teammate",
                    ROAD_MESSAGE+"resume", VILLAGE_MESSAGE+"party.waiting", VILLAGE_MESSAGE+"party.rejoined")) {
                h.assertTrue(f.overlays(f.a, key).isEmpty() && f.a.notices(key) == 0,
                        "Unexpected notice while B is still at the gate: " + key);
            }
            var busyKey = VILLAGE_MESSAGE+"companion_busy_named";
            var busy = f.overlays(f.a, busyKey);
            h.assertTrue(busy.size() == 1 && busy.getFirst().getArgs().length == 1
                    && f.b.getDisplayName().equals(busy.getFirst().getArgs()[0]) && f.a.notices(busyKey) == 0,
                    "A gets one private busy action-bar hint naming the player still at the gate");
            // B stays at the gate. Nobody clicks a second time or injects a wait request.
            f.villageAt(f.now + 10);
            f.roadAt(f.now + 2400);
            f.villageAt(f.now + 2409);
            h.assertTrue(f.villageOwns() && MigurdVisit.borrowed(f.w) && f.pair() == null,
                    "Do not take B's actors before 2,400 contested idle ticks");
            f.villageAt(f.now + 2410);
            h.assertFalse(MigurdVisit.borrowed(f.w), "A cannot request a turn from a missing road speaker");
            f.roadAt(f.now + 2420);
            var pair = f.pair();
            h.assertTrue(IslandJourney.busy(f.w) && f.a.getDisplayName().equals(IslandJourney.escort(f.w))
                    && pair != null && pair.guide() != null && pair.eris() != null
                    && f.family.actor(Role.RUIJERD) == null && f.family.actor(Role.ERIS) == null
                    && !IslandJourney.waiting(f.w), "A receives one complete road party without another invitation");
            var guide = pair.guide();
            var girl = pair.eris();
            h.assertTrue(f.w.getEntity(guide.getUUID()) == guide && f.w.getEntity(girl.getUUID()) == girl
                    && (guide == f.man || f.man.isRemoved()) && (girl == f.girl || f.girl.isRemoved()),
                    "No orphaned bodies after the timeout");
            h.assertTrue(MigurdVisit.pending(f.b) && MigurdProgress.read(f.b).step() == MigurdProgress.Step.GATE
                    && f.blades(f.b) == 0, "Idle release cannot sign the gate reader's farewell");
            f.checkTravel(true);
            f.peer.logout();
            h.assertTrue(pair.owns(guide) && pair.owns(girl), "B cannot remove the new road party");
            f.owner.logout();
            h.assertTrue(guide.isRemoved() && girl.isRemoved(), "A releases the last pair");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossRejoin", timeoutTicks = 2400)
    public static void gateTimeoutDoesNotTurnAnUnfinishedFarewellIntoRoadAdmission(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            f.admitVillage(f.b);
            f.touch(f.b);
            f.b.answer(f.choice(f.b, V+"party.choice.wait", 1), 1);
            h.assertTrue(MigurdVisit.waiting(f.w), "A genuine village queue");
            f.villageAt(f.now + 10);
            f.a.stand(f.gate.north(2).east().getBottomCenter(), 0);
            f.villageAt(f.now + 2400);
            f.villageAt(f.now + 2410);
            f.villageAt(f.now + 4799);
            h.assertTrue(f.villageOwns() && MigurdVisit.borrowed(f.w), "One real step resets the village clock");
            f.villageAt(f.now + 4800);
            f.bothGone();
            f.admitRoad(f.a);
            h.assertTrue(MigurdVisit.pending(f.a) && f.readers().isEmpty() && f.failedReads().isEmpty()
                    && MigurdProgress.read(f.a).step() == MigurdProgress.Step.FAREWELL && f.blades(f.a) == 0,
                    "A timeout releases the bodies, never the personal farewell or a blade");
            f.villageAt(f.now + 4810);
            h.assertTrue(MigurdVisit.borrowed(f.w) && !MigurdVisit.waiting(f.w)
                    && f.family.actor(Role.RUIJERD) != null && f.family.actor(Role.ERIS) != null,
                    "The waiting reader is promoted");
            f.peer.logout();
            h.assertFalse(MigurdVisit.borrowed(f.w), "A must explicitly rejoin");
            f.touch(f.a);
            f.villageAt(f.now + 4820);
            f.rememberVillagePair();
            f.a.answer(f.offer(), 0);
            f.checkTravel(true);
            f.admitRoad(f.a);
            f.roadAt(f.now + 4830);
            f.samePair();
            f.owner.logout();
            f.bothGone();
        });
    }

    @GameTest(template = "empty", batch = "jrCrossReturn", timeoutTicks = 2400)
    public static void departureDuringGraceKeepsOneClaimOnARealReturn(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            var last = f.offer();
            f.a.answer(last, 1);
            f.checkTravel(false);
            f.villageAt(f.now + 40);
            h.assertTrue(f.villageOwns(), "Before leaving, both bodies must still be held");
            // Use the actual departure/return hooks with the test's existing confirmed pass.
            // No second voyage or replacement ticket is synthesized here.
            FirstFire.left(f.a);
            f.bothGone();
            h.assertTrue(f.father.isRemoved() && !f.visits.containsKey(f.w) && !FirstFire.canVisitVillage(f.a),
                    "Leaving during grace releases the village immediately");
            FirstFire.arrived(f.a);
            f.admitRoad(f.a);
            f.roadAt(f.now + 50);
            var replacement = f.pair();
            h.assertTrue(replacement != null && replacement.guide() != null && replacement.eris() != null,
                    "Newly admitted companions at the gate");
            var man = replacement.guide();
            var girl = replacement.eris();
            var firstRoute = f.a.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(!firstRoute.clear() && IslandJourney.guiding(f.a), "Original road marker");
            f.installVillage(f.a);
            var giftMarker = f.a.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(!giftMarker.clear() && !giftMarker.sessionId().equals(firstRoute.sessionId()),
                    "Reclaim displaced the still-visible road marker");
            f.roadAt(f.now + 60);
            h.assertTrue(!IslandJourney.guiding(f.a), "Village takes over the HUD");
            h.assertTrue(!MigurdVisit.pending(f.a) && MigurdVisit.guiding(f.a) && !MigurdVisit.borrowed(f.w),
                    "The saved deferred claim survives loss of the old village reader");
            f.reclaim(last);
            f.roadAt(f.now + 70);
            var resumed = f.a.received(RoaWaypointPayload.class).getLast();
            h.assertTrue(!resumed.clear() && resumed.target().equals(firstRoute.target())
                    && !resumed.sessionId().equals(giftMarker.sessionId())
                    && !resumed.sessionId().equals(firstRoute.sessionId()),
                    "The old road session was retired permanently by the incoming village marker");
            h.assertTrue(replacement.owns(man) && replacement.owns(girl), "Reclaim cannot steal the road party");
            f.owner.logout();
            h.assertTrue(man.isRemoved() && girl.isRemoved() && f.father.isRemoved(), "No return-scene leak");
        });
    }

    @GameTest(template = "empty", batch = "jrCrossLost", timeoutTicks = 2400)
    public static void actorLossDuringGraceReleasesTheOtherBodyAndPreservesTheBlade(GameTestHelper h) {
        run(h, f -> {
            f.memberAtGate();
            var reply = f.offer();
            f.a.answer(reply, 1);
            f.checkTravel(false);
            f.girl.discard();
            f.villageAt(f.now);
            f.bothGone();
            h.assertTrue(!f.visits.containsKey(f.w) && !MigurdVisit.pending(f.a)
                    && f.father.isRemoved(), "A broken village scene cannot keep its family or wait marker");
            f.admitRoad(f.a);
            f.roadAt(f.now + 10);
            var current = f.pair();
            h.assertTrue(current != null && current.guide() != null && current.eris() != null
                    && current.guide() != f.man && current.eris() != f.girl,
                    "The road must recover after village cleanup, not borrow half a pair");
            f.a.answer(reply, 0);
            f.checkTravel(false);
            f.owner.logout();
            h.assertFalse(IslandJourney.busy(f.w), "Recovered pair survived the only owner's logout");
        });
    }

    @FunctionalInterface
    private interface Case { void exercise(Fixture f) throws Exception; }

    private static void run(GameTestHelper h, Case test) {
        run(h, MigurdProgress.Step.GATE, test);
    }

    private static void run(GameTestHelper h, MigurdProgress.Step expectedPeer, Case test) {
        var w = h.getLevel();
        h.assertTrue(w.getServer() instanceof GameTestServer && w == w.getServer().overworld(),
                "Only the isolated GameTest overworld is allowed");
        var atlas = new DemonAtlas(w.getSeed());
        var point = atlas.marks().get(1);
        var chunk = new ChunkPos(point.x() >> 4, point.z() >> 4);
        var gate = chunk.getMiddleBlockPosition(220);
        var source = w.getChunkSource();
        var ticket = UUID.randomUUID();
        source.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        source.addRegionTicket(PAD, chunk, 3, ticket, false);
        boolean[] started = {false};
        h.runAtTickTime(2300, () -> {
            if (!started[0]) {
                source.removeRegionTicket(PAD, chunk, 3, ticket, false);
                h.fail("No ticking village pad for the handoff");
            }
        });
        h.onEachTick(() -> {
            if (started[0] || w.getGameTime() < 70 || w.getGameTime() % 20 != 10
                    || source.getChunkNow(chunk.x, chunk.z) == null || !w.areEntitiesLoaded(chunk.toLong())
                    || !w.isPositionEntityTicking(gate)) return;
            started[0] = true;
            var floor = new ArrayList<BlockPos>();
            try {
                h.assertTrue(w.getEntities((Entity)null, new AABB(gate).inflate(7)).isEmpty(), "Vacant handoff pad");
                for (var at : BlockPos.betweenClosed(gate.offset(-6,-1,-6), gate.offset(6,-1,6))) {
                    h.assertTrue(w.getBlockState(at).is(Blocks.AIR), "Do not replace existing blocks");
                    floor.add(at.immutable());
                    w.setBlock(at, Blocks.STONE.defaultBlockState(), 2);
                }
                try (var owner = new Visitor(w, gate.north(2)); var peer = new Visitor(w, gate.west(2).north())) {
                    MigurdVisitAdmission.check(w, atlas, owner.p, peer.p, expectedPeer, () -> {
                        try (var f = new Fixture(h, gate, owner, peer)) {
                            f.prepare();
                            test.exercise(f);
                        }
                    });
                }
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception | AssertionError e) {
                throw new IllegalStateException("Village to road: " + e.getMessage(), e);
            } finally {
                try {
                    for (var at : floor) w.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
                } finally {
                    source.removeRegionTicket(PAD, chunk, 3, ticket, false);
                }
            }
            h.succeed();
        });
    }

    private static Object field(Class<?> type, Object target, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static Object invoke(Class<?> type, Object target, String method, Class<?>[] args, Object... values)
            throws Exception {
        var m = type.getDeclaredMethod(method, args);
        m.setAccessible(true);
        try {
            return m.invoke(target, values);
        } catch (InvocationTargetException wrapped) {
            if (wrapped.getCause() instanceof Exception e) throw e;
            if (wrapped.getCause() instanceof Error e) throw e;
            throw wrapped;
        }
    }

    /** Retain the real test connection until MigurdVisitAdmission checks its unchanged voyage receipts. */
    private static final class Visitor implements AutoCloseable {
        final AutoCloseable seat;
        final CampLessonProbe p;
        Visitor(ServerLevel w, BlockPos at) throws Exception {
            var type = Class.forName(OLD.getName() + "$Visitor");
            var ctor = type.getDeclaredConstructor(ServerLevel.class, BlockPos.class);
            ctor.setAccessible(true);
            seat = (AutoCloseable) ctor.newInstance(w, at);
            p = (CampLessonProbe) field(type, seat, "p");
        }
        void logout() throws Exception { invoke(seat.getClass(), seat, "leave", new Class<?>[0]); }
        @Override public void close() throws Exception { seat.close(); }
    }

    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel w;
        final Visitor owner, peer;
        final CampLessonProbe a, b;
        final BlockPos gate;
        final long now;
        final Map<ServerLevel, MigurdVisit> visits;
        final Map<ServerLevel, IslandJourney> trips;
        final Map<ServerLevel, Long> roadRetry, villageRetry;
        final IslandJourney road;
        MigurdVisit village;
        MigurdParty family;
        Mob father, man, girl;

        @SuppressWarnings("unchecked")
        Fixture(GameTestHelper h, BlockPos gate, Visitor owner, Visitor peer) throws Exception {
            this.h = h;
            this.gate = gate;
            this.w = h.getLevel();
            this.owner = owner;
            this.peer = peer;
            a = owner.p;
            b = peer.p;
            now = w.getGameTime();
            trips = (Map<ServerLevel, IslandJourney>) field(IslandJourney.class, null, "TRIPS");
            visits = (Map<ServerLevel, MigurdVisit>) field(MigurdVisit.class, null, "VISITS");
            roadRetry = (Map<ServerLevel, Long>) field(IslandJourney.class, null, "RETRY");
            villageRetry = (Map<ServerLevel, Long>) field(MigurdVisit.class, null, "RETRY_AFTER");
            h.assertFalse(trips.containsKey(w) || visits.containsKey(w)
                    || roadRetry.containsKey(w) || villageRetry.containsKey(w), "Refuse to replace another scene");
            // Place the destination beyond the staging radius. Normal follow(), never a test tree.
            var route = new JourneyRoute(gate.north(40), gate.north(45), gate.south(40),
                    gate.south(43), gate.south(43).east(3), gate.south(70), gate.south(84));
            var ctor = IslandJourney.class.getDeclaredConstructor(ServerLevel.class, JourneyRoute.class);
            ctor.setAccessible(true);
            road = ctor.newInstance(w, route);
        }

        void prepare() throws Exception {
            for (var p : List.of(a,b)) {
                invoke(OLD, null, "route", new Class<?>[]{GameTestHelper.class, CampLessonProbe.class}, h, p);
            }
            // Only fixture setup uses the public saved-state transitions. Do not seed TRAVEL or a gift.
            farewellReady(a);
            h.assertTrue(trips.putIfAbsent(w, road) == null, "Existing journey");
        }

        void farewellReady(CampLessonProbe player) throws Exception {
            var initial = MigurdProgress.read(player).introduce(player, MigurdProgress.Introduction.GUARANTOR);
            initial.advance(player, MigurdProgress.Step.OVERNIGHT).advance(player, MigurdProgress.Step.FAREWELL);
        }

        void groupAtFarewell() throws Exception {
            memberAtGate();
            farewellReady(b);
            admitVillage(b);
            touch(b);
            b.answer(choice(b, V+"party.choice.join", 0), 0);
        }

        void finishGroupFarewell(int ownerChoice) throws Exception {
            groupAtFarewell();
            var left = offer(a);
            var right = offer(b);
            a.answer(left, ownerChoice);
            admitRoad(a);
            h.assertTrue(NpcDialogues.reading(b) && MigurdProgress.read(b).step() == MigurdProgress.Step.FAREWELL,
                    "The second visitor still has their own final page");
            b.answer(right, 0);
            checkRoadReceipt(a, ownerChoice == 0);
            checkRoadReceipt(b, true);
        }

        void installVillage(CampLessonProbe player) throws Exception {
            var site = new MigurdMeeting.Plan(gate.south(3), gate, gate.south(3), gate.south(4));
            village = (MigurdVisit) invoke(OLD, null, "install",
                    new Class<?>[]{ServerLevel.class, MigurdMeeting.Plan.class}, w, site);
            family = (MigurdParty) field(MigurdVisit.class, village, "actors");
            admitVillage(player);
            father = family.actor(Role.GATEKEEPER);
            h.assertTrue(father != null && family.settled(Role.GATEKEEPER), "A local speaker at the gate");
        }

        void memberAtGate() throws Exception {
            installVillage(a);
            rememberVillagePair();
        }

        void rememberVillagePair() {
            man = family.actor(Role.RUIJERD);
            girl = family.actor(Role.ERIS);
            h.assertTrue(father != null && man != null && girl != null && family.settled(Role.MOTHER)
                    && villageOwns() && MigurdVisit.borrowed(w) && MigurdVisit.pending(a), "A real farewell party");
        }

        void admitVillage(CampLessonProbe p) throws Exception {
            invoke(OLD, null, "admit", new Class<?>[]{GameTestHelper.class, MigurdVisit.class, ServerPlayer.class},
                    h, village, p);
        }

        void admitRoad(CampLessonProbe p) throws Exception {
            var sig = new Class<?>[]{ServerPlayer.class};
            h.assertTrue(Boolean.TRUE.equals(invoke(IslandJourney.class, null, "eligible", sig, p))
                    && Boolean.TRUE.equals(invoke(IslandJourney.class, null, "onRoad", sig, p)),
                    "Expected an otherwise eligible reader on the actual island route");
            invoke(IslandJourney.class, road, "admit", sig, p);
        }

        void roadBeat(long time) throws Exception {
            if (visits.get(w) == village) villageAt(time);
            roadAt(time);
        }

        void roadAt(long time) throws Exception {
            h.assertTrue(trips.get(w) == road, "Do not tick a discarded journey");
            if (time == now) IslandJourney.tick(new ServerTickEvent.Post(() -> true, w.getServer()));
            else invoke(IslandJourney.class, road, "update", new Class<?>[]{long.class}, time);
        }

        void villageAt(long time) throws Exception {
            h.assertTrue(visits.get(w) == village, "Do not tick a discarded village");
            if (time == now) MigurdVisit.tick(new ServerTickEvent.Post(() -> true, w.getServer()));
            else invoke(MigurdVisit.class, village, "update", new Class<?>[]{long.class}, time);
        }

        Map<?, ?> readers() throws Exception { return (Map<?, ?>) field(IslandJourney.class, road, "reading"); }
        Map<?, ?> failedReads() throws Exception { return (Map<?, ?>) field(IslandJourney.class, road, "failedReads"); }
        JourneyParty pair() throws Exception { return (JourneyParty) field(IslandJourney.class, road, "pair"); }

        boolean villageOwns() {
            return family.roleOf(man) == Role.RUIJERD && family.roleOf(girl) == Role.ERIS
                    && w.getEntity(man.getUUID()) == man && w.getEntity(girl.getUUID()) == girl;
        }

        void samePair() throws Exception {
            var pair = pair();
            h.assertTrue(IslandJourney.busy(w) && !MigurdVisit.borrowed(w) && pair != null
                    && pair.guide() == man && pair.eris() == girl && pair.owns(man) && pair.owns(girl)
                    && family.roleOf(man) == null && family.roleOf(girl) == null
                    && w.getEntity(man.getUUID()) == man && w.getEntity(girl.getUUID()) == girl,
                    "Expected sole ownership of both original actors on the road");
        }

        void sameFeet(Vec3 guide, Vec3 eris, String phase) {
            h.assertTrue(!man.isRemoved() && !girl.isRemoved()
                    && w.getEntity(man.getUUID()) == man && w.getEntity(girl.getUUID()) == girl
                    && man.position().equals(guide) && girl.position().equals(eris),
                    phase + ": expected the same actors in their original places, guide=" + man.position()
                            + " (was " + guide + "), Eris=" + girl.position() + " (was " + eris + ")");
        }

        List<TranslatableContents> overlays(CampLessonProbe p, String key) throws ReflectiveOperationException {
            // The existing in-memory connection keeps action-bar packets separate from chat.
            var packets = (List<?>) field(CampLessonProbe.class, p, "hints");
            return packets.stream().map(ClientboundSystemChatPacket.class::cast)
                    .map(packet -> packet.content().getContents())
                    .filter(TranslatableContents.class::isInstance).map(TranslatableContents.class::cast)
                    .filter(line -> line.getKey().equals(key)).toList();
        }

        void noRoadWaitOrRejoin(CampLessonProbe... visitors) throws ReflectiveOperationException {
            for (var key : List.of(ROAD_MESSAGE+"waiting", ROAD_MESSAGE+"wait_teammate", ROAD_MESSAGE+"resume",
                    VILLAGE_MESSAGE+"companion_busy_named", VILLAGE_MESSAGE+"party.waiting",
                    VILLAGE_MESSAGE+"party.rejoined")) {
                for (var visitor : visitors) {
                    h.assertTrue(overlays(visitor, key).isEmpty() && visitor.notices(key) == 0,
                            "Unexpected wait or rejoin notice for " + (visitor == a ? "A" : "B") + ": " + key);
                }
            }
        }

        void touchRoad(CampLessonProbe p) {
            if (!NpcDialogues.validSpeaker(p, man))
                p.stand(man.blockPosition().east(2).offset(0, 0, p == a ? 0 : -1).getBottomCenter(), 0);
            h.assertTrue(NpcDialogues.validSpeaker(p, man) && IslandJourney.interact(p, man),
                    "Use the original road speaker in reach");
        }

        NpcDialoguePayload roadMenu(CampLessonProbe p) {
            p.setShiftKeyDown(true);
            try {
                touchRoad(p);
                var turn = choice(p, "dialogue.jobless_reincarnation.journey.party.choice.stay", 0);
                h.assertTrue(choice(p, V+"party.choice.leave", 1) == turn,
                        "The returning visitor is already a member of the road party");
                return turn;
            } finally {
                p.setShiftKeyDown(false);
            }
        }

        void bothGone() {
            h.assertTrue(man.isRemoved() && girl.isRemoved() && w.getEntity(man.getUUID()) == null
                    && w.getEntity(girl.getUUID()) == null, "Both departed bodies must leave the entity index");
        }

        void touch(CampLessonProbe p) {
            // Rowin stands inside the village. Approach the real post rather than the escort stop.
            if (!NpcDialogues.validSpeaker(p,father))
                p.stand(father.blockPosition().north(2).offset(p==a ? 0 : -1,0,0).getBottomCenter(),0);
            h.assertTrue(NpcDialogues.validSpeaker(p, father) && MigurdVisit.interact(p, father),
                    "Use the actual local gatekeeper in range");
        }

        NpcDialoguePayload choice(CampLessonProbe p, String key, int index) {
            var turn = p.lastTurn();
            h.assertTrue(NpcDialogues.reading(p) && turn.mode() == NpcDialoguePayload.Mode.TALK
                    && turn.choices().size() > index && DialogueChannelChecks.contains(turn.choices().get(index), key),
                    "Missing private turn " + key);
            return turn;
        }

        NpcDialoguePayload offer() { return offer(a); }

        NpcDialoguePayload offer(CampLessonProbe p) {
            touch(p);
            p.answer(choice(p, NEXT, 0), 0);
            p.answer(choice(p, NEXT, 0), 0);
            var turn = choice(p, V+"farewell.choice.accept_blade", 0);
            h.assertTrue(choice(p, V+"farewell.choice.claim_later", 1) == turn, "Both gift options on one turn");
            return turn;
        }

        int blades(CampLessonProbe p) { return p.getInventory().countItem(ModContent.ROWIN_CURVED_BLADE.get()); }

        void checkRoadReceipt(CampLessonProbe p, boolean claimed) throws Exception {
            var saved = MigurdProgress.read(p);
            h.assertTrue(saved.step() == MigurdProgress.Step.TRAVEL && saved.canClaimBlade() != claimed
                    && saved.bladeClaimed() == claimed && blades(p) == (claimed ? 1 : 0)
                    && JourneyProgress.read(p).step() == JourneyProgress.Step.SCOUT && !NpcDialogues.reading(p),
                    "Expected a personal farewell, correct blade receipt and unadvanced road checkpoint for "
                            + (p == a ? "A" : "B"));
        }

        void checkTravel(boolean claimed) throws Exception {
            var saved = MigurdProgress.read(a);
            h.assertTrue(saved.step() == MigurdProgress.Step.TRAVEL && saved.canClaimBlade() != claimed
                    && saved.bladeClaimed() == claimed && blades(a) == (claimed ? 1 : 0) && blades(b) == 0
                    && !MigurdVisit.pending(a) && JourneyProgress.read(a).step() == JourneyProgress.Step.SCOUT,
                    "Keep A's real gift, personal departure and unstarted road checkpoint separate");
        }

        void reclaim(NpcDialoguePayload stale) throws Exception {
            touch(a);
            var claim = choice(a, V+"farewell.choice.reclaim_blade", 0);
            if (FirstFire.canVisitVillage(b)) b.answer(claim, 0);
            a.answer(stale, 0);
            h.assertTrue(a.lastTurn() == claim && NpcDialogues.reading(a), "Wrong reader or stale farewell");
            a.answer(claim, 0);
            a.answer(claim, 0);
            checkTravel(true);
        }

        void requestAtOccupiedGate() {
            touch(b);
            h.assertTrue(MigurdVisit.waiting(w) && !MigurdVisit.borrowed(w) && !NpcDialogues.reading(b),
                    "Explicit contact at the occupied gate must enqueue B");
        }

        @Override public void close() throws Exception {
            try {
                try { owner.logout(); }
                finally { peer.logout(); }
                h.assertTrue(w.getEntities((Entity) null, new AABB(gate).inflate(7), e -> e instanceof Mob).isEmpty(),
                        "Both logout paths must release all actors before fixture cleanup");
            } finally {
                try {
                    if (village != null && visits.get(w) == village)
                        invoke(MigurdVisit.class, village, "close", new Class<?>[0]);
                } finally {
                    try {
                        if (trips.get(w) == road) invoke(IslandJourney.class, road, "close", new Class<?>[0]);
                    } finally {
                        roadRetry.remove(w);
                        villageRetry.remove(w);
                    }
                }
            }
            h.assertFalse(visits.containsKey(w) || trips.containsKey(w) || MigurdVisit.waiting(w)
                    || IslandJourney.waiting(w) || MigurdVisit.borrowed(w) || IslandJourney.busy(w),
                    "No cross-director state may leak to the next case");
        }
    }
}
