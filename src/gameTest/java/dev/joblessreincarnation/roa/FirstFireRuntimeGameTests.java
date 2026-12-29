package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.demon.DemonAtlas;
import dev.joblessreincarnation.worldgen.demon.terrain.FirstFireRoad;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstFireRuntimeGameTests {
    @GameTest(template = "empty", batch = "storyCamp")
    public static void afterClearingTheRoadTheNextBeaconWaitsForTheFirstRealStep(GameTestHelper h) {
        var cue = new FireEscort.Signals();
        var stop = new BlockPos(7752, 82, -2999).getBottomCenter();
        h.assertFalse(cue.holdsMarker(), "Normal walking and rejoining have no pending speech");
        cue.cleared(100, stop);
        for (int t = 100; t < 180; t++) {
            h.assertTrue(cue.speaking(t) && cue.holdsMarker(), "Keep the entire line free of a route prompt");
            h.assertFalse(cue.resumed(t, stop.add(1, 0, 0), true, false), "No early departure");
        }
        h.assertFalse(cue.speaking(180), "No change to speech duration");
        h.assertFalse(cue.resumed(180, stop.add(1, 0, 0), false, false), "A shove is not a step");
        h.assertFalse(cue.resumed(181, stop.add(0, 1, 0), true, false), "No progress by vertical motion");
        h.assertFalse(cue.resumed(182, stop.add(.05, 0, 0), true, false), "No stationary jitter");
        h.assertTrue(cue.holdsMarker() && cue.resumed(183, stop.add(.25, 0, 0), true, false),
                "Forward motion releases the marker");
        h.assertFalse(cue.holdsMarker() || cue.resumed(184, stop.add(.5, 0, 0), true, false), "One reveal");
        cue.cleared(200, stop);
        h.assertTrue(cue.resumed(400, stop.add(16, 2, -2), false, true), "Show fixed rendezvous after fallback");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void separatedWalkersGetOnePersonalHintPerGap(GameTestHelper h) {
        var a = new FireEscort.Signals();
        var b = new FireEscort.Signals();
        h.assertFalse(a.hint(144) || FireEscort.Signals.apart(144), "Twelve blocks may keep walking");
        h.assertTrue(a.hint(144.001) && FireEscort.Signals.apart(144.001), "Hint on first separation");
        for (int t = 0; t < 2400; t++) h.assertFalse(a.hint(145 + t % 2100), "No repeating hint");
        h.assertTrue(b.hint(2304) && !FireEscort.Signals.left(2304), "Forty-eight is included, independent owner");
        h.assertFalse(a.hint(144), "Returning inside clears the reminder without a message");
        h.assertTrue(a.hint(169), "Next departure gets a new hint");
        h.assertTrue(FireEscort.Signals.left(2304.01) && !new FireEscort.Signals().hint(2304.01),
                "Cancel instead of waiting beyond forty-eight");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void travellerShapesAndIdentitiesAreIndependent(GameTestHelper h) {
        var world = UUID.randomUUID();
        UUID a = FirstFireParty.identity(world), b = CampCompanion.identity(world);
        h.assertTrue(!a.equals(b) && !a.equals(FirstFireParty.identity(UUID.randomUUID())), "Separate camp identities");
        var eris = ModContent.ROA_ERIS.get().create(h.getLevel());
        var man = ModContent.RUIJERD.get().create(h.getLevel());
        h.assertTrue(man != null && eris != null && !eris.campTraveller(), "Estate clothing remains local");
        eris.grow();
        h.assertFalse(eris.campTraveller(), "Age alone cannot switch clothes");
        eris.campPose(CampPose.ASLEEP);
        man.campPose(CampPose.SITTING);
        h.assertTrue(eris.campTraveller() && !eris.travelCloak() && eris.getBbHeight() < .8f
                && man.getBbHeight() < 1.5f && !man.shouldBeSaved() && !eris.shouldBeSaved(), "True floor poses");
        eris.campPose(CampPose.WAKING);
        man.campPose(CampPose.RISING);
        h.assertTrue(!eris.travelCloak() && eris.getBbHeight() > 1.6 && man.getBbHeight() > 1.9, "Reserve standing room");
        eris.campPose(CampPose.WALK);
        man.campPose(CampPose.WALK);
        h.assertTrue(eris.travelCloak() && man.getMainHandItem().isEmpty()
                && eris.getMainHandItem().isEmpty(), "Visual travel equipment grants no items");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void bothCampSpeakersBecomeReachableAfterOneStep(GameTestHelper h) {
        var level = h.getLevel();
        var centre = h.absolutePos(new BlockPos(4,2,5)).getBottomCenter();
        var eris = ModContent.ROA_ERIS.get().create(level);
        var guard = ModContent.RUIJERD.get().create(level);
        eris.grow();
        eris.moveTo(centre.add(-2,0,-3));
        guard.moveTo(centre.add(2,0,-3));
        eris.campPose(CampPose.ASLEEP);
        guard.campPose(CampPose.SITTING);
        try (var reader = new CampLessonProbe(level, centre)) {
            h.assertFalse(reader.canInteractWithEntity(guard, 0), "No enlarged reach from the spawn lane");
            reader.stand(centre.add(0,0,-1),180);
            h.assertTrue(reader.canInteractWithEntity(eris,0) && reader.canInteractWithEntity(guard,0),
                    "Both real speakers in survival reach from the fire approach");
            eris.campPose(CampPose.WAKING);
            h.assertTrue(reader.canInteractWithEntity(eris,0) && !eris.travelCloak(),
                    "Standing collision keeps reach through waking");
            reader.stand(centre.add(2,0,-1.5),180);
            h.assertTrue(reader.canInteractWithEntity(guard,0) && !reader.canInteractWithEntity(eris,0),
                    "The guard cannot authorize remote interaction with the sleeper");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void onlyAnActualEscortMayBeResumedOnTheRoad(GameTestHelper h) {
        for (var step : dev.joblessreincarnation.worldgen.demon.FirstFireProgress.Step.values()) {
            boolean road = switch (step) {
                case TRAVELLING, WARNED, CLEARED -> true;
                default -> false;
            };
            h.assertTrue(FirstFire.roadContact(step, 9) == road, "Personal route required");
            h.assertFalse(FirstFire.roadContact(step, 101), "Distant guide not owned");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void removedHearthAndDaylightDoNotInventFire(GameTestHelper h) {
        for (var key : Set.of("entry.opening", "entry.opening_sleeping", "r_campfire_idle")) {
            String old = FirstFire.LINE + key;
            h.assertValueEqual(FireConversation.localKey(old, true), old, "Lit line");
            h.assertTrue(FireConversation.localKey(old, false).endsWith("_no_hearth"), "Neutral line");
        }
        h.assertFalse(FireConversation.localKey(FirstFire.LINE + "choice.talk_ruijerd", false)
                .equals(FirstFire.LINE + "choice.talk_ruijerd"), "No imaginary hearth in the offered choice");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "storyCamp")
    public static void guidanceNeverSkipsTheWarningOrCountsTheWrongHeight(GameTestHelper h) {
        for (long seed : new long[]{945601272413284209L, 115L, -42L, 0L}) {
            var route = FirstFireRoad.plan(new DemonAtlas(seed));
            h.assertTrue(!route.path().isEmpty(), "Expected route");
            int at = 0;
            while (at < route.villageIndex()) {
                int next = FireEscort.nextMark(route, at, at >= route.warningIndex());
                h.assertTrue(next > at && next - at <= 18, "Bounded marker advance");
                if (at < route.warningIndex()) h.assertTrue(next <= route.warningIndex(), "No skipped warning");
                at = next;
            }
            h.assertTrue(at == route.villageIndex() && at < route.path().size() - 1, "Reach the village entrance");
            var goal = route.path().get(at);
            h.assertFalse(FireEscort.within(goal.getBottomCenter().add(0, 3, 0), goal, 6), "Wrong altitude");
            h.assertFalse(FireEscort.within(goal.getBottomCenter().add(5, 0, 5), goal, 6), "Outside approach");
        }
        h.assertValueEqual(FireEscort.direction(BlockPos.ZERO, BlockPos.ZERO.west(4)), "west", "Negative X");
        h.assertValueEqual(FireEscort.direction(BlockPos.ZERO, BlockPos.ZERO.north(9)), "north", "Negative Z");
        h.succeed();
    }
}
