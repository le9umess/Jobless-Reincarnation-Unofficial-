package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.network.RoaWaypointPayload.Kind;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RoaGuidanceGameTests {
    @GameTest(template = "empty", batch = "roaMeet")
    public static void travelUsesOneStablePrivateRevisionUntilArrival(GameTestHelper h) {
        var city = new BlockPos(177, 72, -651);
        var frames = new ArrayList<RoaWaypointPayload>();
        var signal = new RoaGuidance(h.getLevel().dimension().location(), city, frames::add);
        signal.hide();
        for (int tick = 0; tick < 201; tick++) signal.show(SceneSite.MARKET, tick);
        h.assertValueEqual(frames.size(), 6, "One update and five heartbeats in 201 ticks");
        var start = frames.getFirst();
        h.assertTrue(frames.stream().allMatch(start::equals) && !start.clear() && start.kind() == Kind.ROUTE
                        && start.target().equals(new BlockPos(297, 76, -569)),
                "The destination never switches to either companion's position");
        signal.hide();
        signal.hide();
        h.assertTrue(frames.size() == 7 && frames.getLast().clear(), "Arrival and dialogue share one clear");
        signal.show(SceneSite.BOOKSHOP, 295);
        h.assertTrue(!frames.getLast().clear() && frames.getLast().revision() > frames.get(6).revision()
                && frames.getLast().target().equals(SceneSite.BOOKSHOP.destination(city)), "Next leg succeeds clear");
        signal.hide();
        var next = new RoaGuidance(h.getLevel().dimension().location(), city, frames::add);
        next.show(SceneSite.STUDY, 309);
        h.assertFalse(frames.getLast().sessionId().equals(start.sessionId()), "A new outing has a fresh identity");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMeet")
    public static void danceHasNoDirectionsStripAndStandingOnTheMarkClearsIt(GameTestHelper h) {
        var city = new BlockPos(-400, 60, 900);
        var frames = new ArrayList<RoaWaypointPayload>();
        var signal = new RoaGuidance(h.getLevel().dimension().location(), city, frames::add);
        var at = SceneSite.HALL.destination(city);
        signal.show(SceneSite.HALL, 0);
        signal.hide();
        signal.dance(at, true, false, 47);
        signal.dance(at, true, true, 48);
        signal.dance(at, true, true, 49);
        BlockPos.MutableBlockPos step = at.north().mutable();
        signal.dance(step, false, false, 50);
        step.move(0, 0, 1);
        signal.dance(step, false, false, 55);
        signal.hide();
        signal.hide();
        h.assertValueEqual(frames.size(), 7, "Route, clear, start, clear, two steps, clear");
        h.assertTrue(frames.get(2).kind() == Kind.START && frames.get(3).clear()
                && frames.get(4).kind() == Kind.STEP && frames.get(4).target().equals(at.north())
                && frames.get(5).target().equals(at) && frames.getLast().clear(), "Keep exact immutable dance marks");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            for (int i = 0; i < frames.size(); ++i) {
                var f = frames.get(i);
                h.assertTrue(f.sessionId().equals(frames.getFirst().sessionId()) && f.revision() == i + 1
                        && (i == 0 || f.label().getString().isEmpty()), "Only the travel leg carries text");
                RoaWaypointPayload.STREAM_CODEC.encode(buf, f);
                h.assertValueEqual(RoaWaypointPayload.STREAM_CODEC.decode(buf), f, "Round trip on protocol 46");
                h.assertFalse(buf.isReadable(), "No trailing data");
                buf.clear();
            }
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaRecovery")
    public static void aBlockedGuideLeavesOnePrivateRouteUntilTheAdmittedPlayerArrives(GameTestHelper h) {
        var origin = h.absolutePos(new BlockPos(5, 2, 5)).subtract(new BlockPos(78, 4, 62));
        var approach = Vec3.atBottomCenterOf(origin.offset(78, 4, 62));
        var ride = java.util.UUID.randomUUID();
        var admitted = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(ride, RoaProgress.Line.ESCORT))
                .readLetter(ride).arrive(ride).admit();
        try (var owner = new BanquetGameTests.Guest(h.getLevel(), approach);
             var visitor = new BanquetGameTests.Guest(h.getLevel(), approach.add(1, 0, 0))) {
            owner.setData(ModAttachments.ROA, admitted);
            RoaEstate.guideAfterRecovery(owner, origin);
            RoaEstate.guideAfterRecovery(owner, origin);
            RoaEstate.updateRecovery(owner);
            var notices = owner.received.stream().filter(NpcDialoguePayload.class::isInstance)
                    .map(NpcDialoguePayload.class::cast).toList();
            h.assertTrue(notices.size() == 1 && notices.getFirst().speaker().getString().isEmpty()
                    && notices.getFirst().pages().equals(java.util.List.of(
                    net.minecraft.network.chat.Component.translatable("message.jobless_reincarnation.roa_tutor.ghislaine.stuck_teleport"))),
                    "One no-coordinate narration for the affected visitor");
            var room = SceneSite.STUDY.destination(origin);
            owner.stand(Vec3.atBottomCenterOf(room));
            RoaEstate.updateRecovery(owner);
            RoaEstate.updateRecovery(owner);
            var routes = owner.received.stream().filter(RoaWaypointPayload.class::isInstance)
                    .map(RoaWaypointPayload.class::cast).toList();
            h.assertTrue(routes.size() == 2 && routes.getFirst().kind() == Kind.ROUTE
                    && routes.getFirst().target().equals(room) && !routes.getFirst().clear()
                    && routes.getLast().clear(), "Only one leg to the classroom and its final clear");
            h.assertTrue(visitor.received.stream().noneMatch(x -> x instanceof RoaWaypointPayload
                    || x instanceof NpcDialoguePayload), "No recovery hint or marker for bystanders");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMeet")
    public static void arrivalWaitsForBothActorsAndRequiresConsecutiveTicks(GameTestHelper h) {
        var stable = new RoaEvent.Arrival();
        var at = new Vec3(297.41, 76, -568.50);
        var other = at.add(-1, 0, 0);
        for (int i = 0; i < 10; ++i)
            h.assertFalse(stable.ready(i, at, other, at.add(-3.6 + i * .21, 0, 1)), "Walking is not an arrival");
        for (int i = 12; i < 17; ++i) {
            h.assertFalse(stable.ready(i, at, other, at), "No skipped tick or early arrival");
            h.assertFalse(stable.ready(i, at, other, at), "The same server tick cannot count twice");
        }
        h.assertFalse(stable.ready(17, at, other.add(.22, 0, 0), at), "The other actor can invalidate the hold");
        stable.reset();
        for (int i = 0; i < 5; ++i) h.assertFalse(stable.ready(i, at, other, at), "Independent new leg");
        h.assertTrue(stable.ready(5, at, other, at), "All three held still for six validated ticks");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaMeet")
    public static void evenSlowPlayerMovementDelaysAnAutomaticExchange(GameTestHelper h) {
        var stable = new RoaEvent.Arrival();
        var owner = new Vec3(310.915, 76, -598.510);
        var eris = new Vec3(308.371, 76, -598.503);
        var guide = eris.add(0, 0, 1);
        for (int tick = 0; tick < 12; ++tick) {
            h.assertFalse(stable.ready(tick, owner.add(tick * .019, 0, 0), eris, guide),
                    "Small walking steps cannot accumulate into a settled window");
        }
        var stopped = owner.add(.5, 0, 0);
        for (int tick = 12; tick < 17; ++tick)
            h.assertFalse(stable.ready(tick, stopped, eris, guide), "The last step starts a fresh hold");
        h.assertTrue(stable.ready(17, stopped, eris, guide), "Stationary owner and companions open on the sixth tick");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "roaNotice")
    public static void travelAsideCanBeReplacedAndWithdrawnWithoutTouchingTalk(GameTestHelper h) {
        var spot = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 4)));
        var world = h.getLevel();
        try (var owner = new BanquetGameTests.Guest(world, spot);
             var visitor = new BanquetGameTests.Guest(world, spot.add(1, 0, 0))) {
            var guide = dev.joblessreincarnation.registry.ModContent.ROA_GHISLAINE.get().create(world);
            guide.moveTo(spot.add(0, 0, 2));
            h.assertTrue(world.addFreshEntity(guide), "The original actor is present");
            try {
                var stream = JourneyNotice.of(owner);
                stream.dismiss(owner);
                dev.joblessreincarnation.npc.NpcDialogues.say(owner, guide, RoaEvent.say("sunday.start.ghislaine"));
                stream.replace(owner, guide, RoaEvent.say("sunday.start.ghislaine"));
                stream.replace(owner, null, RoaEvent.msg("event.returned"));
                stream.dismiss(owner);
                stream.dismiss(owner);
                JourneyNotice.of(owner).replace(owner, guide, RoaEvent.say("sunday.bookshop.ghislaine"));
                var all = owner.received.stream().filter(NpcDialoguePayload.class::isInstance)
                        .map(NpcDialoguePayload.class::cast).toList();
                h.assertValueEqual(all.size(), 5, "One real conversation, two notices, one clear and one new leg");
                var id = all.get(1).sessionId();
                h.assertTrue(all.getFirst().mode() == NpcDialoguePayload.Mode.TALK
                        && !all.getFirst().sessionId().equals(id)
                        && dev.joblessreincarnation.npc.NpcDialogues.reading(owner), "TALK is independent");
                for (int i = 1; i < 5; i++)
                    h.assertTrue(all.get(i).sessionId().equals(id) && all.get(i).revision() == i,
                            "The next revision supersedes the previous aside");
                h.assertTrue(all.get(2).npcId() == -1 && all.get(2).speaker().getString().isEmpty()
                        && all.get(3).mode() == NpcDialoguePayload.Mode.CLOSE && all.get(3).pages().isEmpty()
                        && all.get(4).npcId() == guide.getId(), "One passive cancellation and a legal CLOSE");
                h.assertTrue(visitor.received.stream().noneMatch(NpcDialoguePayload.class::isInstance),
                        "No companion notice for a bystander");
            } finally {
                guide.discard();
            }
        }
        h.succeed();
    }

    private RoaGuidanceGameTests() {}
}
