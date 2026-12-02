package dev.joblessreincarnation.client.graduation;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.network.StudentField;

import io.netty.buffer.Unpooled;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Drives the same wire and playback code as the client without starting a graphics context. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationSceneGameTests {
    private static final UUID TEACHER = new UUID(1, 1), HORSE = new UUID(1, 2);
    private static final GraduationScenePayload.Tree TREE =
            new GraduationScenePayload.Tree(
                    new BlockPos(-9, 80, 17), Direction.EAST, 31, new Vec3(-7.99, 78.5, 17.5));

    private static GraduationScenePayload view(
            UUID session, long rev, Phase phase, long start, long now) {
        return new GraduationScenePayload(
                session,
                rev,
                ResourceLocation.withDefaultNamespace("overworld"),
                phase,
                start,
                now,
                TEACHER,
                4,
                HORSE,
                9,
                new Vec3(-10, 77, 15),
                phase.tethered() ? TREE : null);
    }

    @GameTest(template = "empty")
    public static void rainReachesTheOuterCloudAndStopsAtTheCircularEdge(GameTestHelper h) {
        var rain = view(UUID.randomUUID(), 4, Phase.RAIN, 400, 600);
        Vec3 centre = rain.centre();
        h.assertTrue(rain.coversRainColumn(centre.x + 28, centre.z)
                        && rain.coversRainColumn(centre.x - 24, centre.z + 32),
                "The outer part of the forty-block field receives rain in world coordinates");
        h.assertFalse(rain.coversRainColumn(centre.x - 24, centre.z + 32.1)
                        || rain.coversRainColumn(centre.x, centre.z - 41),
                "The wet footprint ends at the circle, including along diagonals");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void chantSubtitlesFollowThePublicClockWithoutRestarting(GameTestHelper h) {
        // A client arriving on this RAIN's preceding CHANT gets only the current verse and prefix.
        var late = view(UUID.randomUUID(), 3, Phase.CHANT, 1000, 1280);
        int age = (int) GraduationPlayback.age(late, 1278, 0);
        h.assertTrue(age == 280 && GraduationChant.verse(age) == 5 && GraduationChant.secondsLeft(age) == 6,
                "A late snapshot starts on the right line with the right countdown");
        String testLine = "风🌧雷起";
        h.assertTrue(GraduationChant.reveal(testLine, 50).equals("风")
                        && GraduationChant.reveal(testLine, 63).equals("风🌧")
                        && GraduationChant.reveal(testLine, 88).equals("风🌧雷")
                        && GraduationChant.reveal(testLine, 89).equals(testLine)
                        && GraduationChant.reveal(testLine, 99).equals(testLine),
                "Type-on uses whole code points, then holds the full verse");
        h.assertTrue(GraduationChant.secondsLeft(0) == 20 && GraduationChant.verse(49) == 0
                        && GraduationChant.verse(50) == 1 && GraduationChant.verse(350) == 7
                        && GraduationChant.verse(399) == 7 && GraduationChant.secondsLeft(399) == 0
                        && GraduationChant.verse(400) == -1,
                "Eight verses span the twenty-second chant, then the last line and countdown disappear");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void waitingSkyIsQuietAndTheStormBuildsThroughBothPhases(GameTestHelper h) {
        var id = UUID.randomUUID();
        var waiting = view(id, 2, Phase.AWAITING_READY, 500, 900);
        h.assertTrue(waiting.phase().tethered()
                        && GraduationSkyPayload.fromScene(waiting).phase() == GraduationSkyPayload.SkyPhase.END
                        && GraduationTutorMotion.timing(waiting.phase(), 400, 0, 0, -1) == null,
                "The horse stays tied while Roxy waits, without a weather snapshot or a chant animation");
        var chant = GraduationSkyPayload.fromScene(view(id, 3, Phase.CHANT, 900, 1060));
        float early = GraduationWeatherTiming.chantFraction(chant.stormTicks(1060, 0));
        float late = GraduationWeatherTiming.chantFraction(chant.stormTicks(1240, 0));
        h.assertTrue(GraduationWeatherTiming.crownRise(early) == 0 && GraduationWeatherTiming.crownRise(late) > 0
                        && GraduationWeatherTiming.crownRise(late) < 1
                        && GraduationWeatherTiming.crownRise(GraduationWeatherTiming.chantFraction(1299 - 900)) == 1,
                "The crown develops in the latter half and first matures near the end of the chant");
        var rain = GraduationSkyPayload.fromScene(view(id, 4, Phase.RAIN, 1300, 1300));
        h.assertTrue(rain.stormTicks(1300, 0) == chant.stormTicks(1300, 0)
                        && GraduationWeatherTiming.curtainStrength(0) > 0
                        && GraduationWeatherTiming.localRainStrength(0) == 0
                        && GraduationWeatherTiming.localRainStrength(60) > 0
                        && GraduationWeatherTiming.localRainStrength(60) < GraduationWeatherTiming.localRainStrength(120)
                        && GraduationWeatherTiming.localRainStrength(180) == 1,
                "Near and far clocks join at rain onset; visible curtains precede a gradual local downpour");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void publicSceneAnchorsAndBothActorIdentitiesRoundTrip(GameTestHelper h) {
        for (Phase phase : Phase.values()) {
            var packet = view(UUID.randomUUID(), 265, phase, 739101, 739151);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                GraduationScenePayload.STREAM_CODEC.encode(buffer, packet);
                h.assertTrue(
                        packet.equals(GraduationScenePayload.STREAM_CODEC.decode(buffer))
                                && buffer.readableBytes() == 0,
                        "Full scene, tree face, real participants, timing and framing survive "
                                + phase);
            } finally {
                buffer.release();
            }
        }
        h.assertTrue(
                TREE.hitPoint().x > TREE.strikeBlock().getX() + 1,
                "Flash and scar lie on the outward face");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void failedAndSuccessfulStudentCloudsClearOnTheirOwnServerTickBoundaries(GameTestHelper h) {
        long start = 4_030;
        for (var form : java.util.List.of(StudentField.CloudForm.DISSIPATING, StudentField.CloudForm.CLEARING)) {
            UUID id = UUID.randomUUID();
            var near = view(id, 17, Phase.GRADUATION, start, start + 2);
            var shelter = new StudentField.Shelter(new BlockPos(8, 73, -22), StudentField.ShelterForm.UP, start - 900);
            var cloud = new StudentField.Cloud(4, form, start - 800, start, start - 680);
            var field = new StudentField(shelter, cloud, null, null);
            var first = withField(near, field, start + 2);
            var playback = new GraduationSkyPlayback();
            var far = near.centre().add(120, 0, 0);
            int limit = form == StudentField.CloudForm.DISSIPATING ? 20 : 200;
            h.assertTrue(first.phase() == GraduationSkyPayload.SkyPhase.CLEARING && first.clearingTicks() == limit
                            && playback.accept(first, start + 2, true),
                    "The clearing packet retains its original start and its own lifetime " + form);
            if (limit == 200) {
                h.assertTrue(playback.distant(start + 2 + GraduationScenePayload.LEASE_TICKS, far, false) == null,
                        "The long clear still needs a valid network lease");
                var renewal = withField(near, field, start + 170);
                h.assertTrue(playback.accept(renewal, start + 170, true), "A later short snapshot renews the same clearing cloud");
            }
            h.assertTrue(playback.distant(start + limit - 1, far, false) != null
                            && playback.distant(start + limit, far, false) == null,
                    "The half-open lifetime is measured from the server's phase start, even after a renewal");
        }
        UUID demoId = UUID.randomUUID();
        var rescueAt11 = view(demoId, 7, Phase.RESCUE, start, start + 11);
        var old = GraduationSkyPayload.fromScene(rescueAt11);
        var playback = new GraduationSkyPlayback();
        var far = rescueAt11.centre().add(120, 0, 0);
        h.assertTrue(rescueAt11.studentField() == null && old.cloud() == null && old.clearingTicks() == 12
                        && old.phase() == GraduationSkyPayload.SkyPhase.CLEARING && playback.accept(old, start + 11, true)
                        && playback.distant(start + 11, far, false) == old && playback.distant(start + 12, far, false) == null
                        && GraduationSkyPayload.fromScene(view(demoId, 7, Phase.RESCUE, start, start + 12)).phase() == GraduationSkyPayload.SkyPhase.END,
                "The tutor's original rescue keeps its twelve-tick sky transition");
        h.succeed();
    }

    private static GraduationSkyPayload withField(GraduationScenePayload near, StudentField field, long sentAt) {
        return GraduationSkyPayload.fromScene(new GraduationScenePayload(near.session(), near.revision(), near.dimension(), near.phase(),
                near.phaseStart(), sentAt, near.tutorUuid(), near.tutorId(), near.horseUuid(), near.horseId(), near.centre(), near.tree(), field));
    }

    @GameTest(template = "empty")
    public static void distantSkySharesNearClockAndNeverOverlaysTheDetailedScene(GameTestHelper h) {
        UUID id = UUID.randomUUID();
        var near = view(id, 3, Phase.RAIN, 301, 411);
        var packet = GraduationSkyPayload.fromScene(near);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            GraduationSkyPayload.STREAM_CODEC.encode(buffer, packet);
            h.assertTrue(packet.equals(GraduationSkyPayload.STREAM_CODEC.decode(buffer)) && !buffer.isReadable(),
                    "The far sky carries the current storm and centre without tracking a tree or any actor");
        } finally { buffer.release(); }
        var playback = new GraduationSkyPlayback();
        Vec3 centre = near.centre(), far = centre.add(160, 0, 0);
        playback.accept(packet, 411, true);
        h.assertTrue(playback.distant(411, far, false) == packet && packet.stormTicks(411, .5f) == 510.5f,
                "A viewer arriving at 160 blocks sees the same mature rain phase as a nearby viewer");
        h.assertTrue(playback.distant(411, far.add(.01, 0, 0), false) == null
                        && playback.distant(411, centre, true) == null,
                "Outside the far radius or inside the detailed scene no second sky is drawn");
        var refresh = GraduationSkyPayload.fromScene(view(id, 3, Phase.RAIN, 301, 420));
        playback.accept(refresh, 420, false);
        h.assertTrue(playback.distant(421, centre, false) == null && playback.distant(421, far, false) == refresh,
                "An invalid near scene cannot leave a cloud over one's head; the near clock survives stepping outward");
        h.assertTrue(playback.distant(420 + GraduationScenePayload.LEASE_TICKS, far, false) == null,
                "A lost final packet cannot leave the far sky visible beyond its lease");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void distantSkyClearsOnAbortDepartureAndDimensionChange(GameTestHelper h) {
        UUID id = UUID.randomUUID();
        var weather = GraduationSkyPayload.fromScene(view(id, 3, Phase.RAIN, 301, 420));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        var stop = GraduationSkyPayload.end(id, 3, weather.dimension(), 430);
        try {
            GraduationSkyPayload.STREAM_CODEC.encode(buffer, stop);
            h.assertTrue(stop.equals(GraduationSkyPayload.STREAM_CODEC.decode(buffer)) && !buffer.isReadable(),
                    "Leaving the view sends a stop without a position");
        } finally { buffer.release(); }
        var playback = new GraduationSkyPlayback();
        Vec3 far = weather.centre().add(112, 0, 0);
        playback.accept(weather, 420, true);
        playback.accept(stop, 430, true);
        playback.accept(weather, 431, true);
        h.assertTrue(playback.distant(431, far, false) == null, "A stop wins over an older rain refresh");
        var reentry = GraduationSkyPayload.fromScene(view(id, 3, Phase.RAIN, 301, 435));
        playback.accept(reentry, 435, true);
        h.assertTrue(playback.distant(435, far, false) == reentry, "Reentry resumes the same scene with a newer timestamp");
        long strikeAt = weather.phaseStart() + GraduationScenePayload.RAIN_TICKS;
        var clearing = GraduationSkyPayload.fromScene(view(id, 4, Phase.RESCUE, strikeAt, strikeAt + 5));
        playback.accept(clearing, strikeAt + 5, true);
        h.assertTrue(playback.distant(strikeAt + 5, far, false) == clearing && clearing.stormTicks(strikeAt + 5, 0) == 725
                        && playback.distant(strikeAt + GraduationSkyPayload.CLEARING_TICKS, far, false) == null,
                "Late observers get only the remaining clearing, even if its final stop is lost");
        playback.clear();
        h.assertTrue(playback.distant(strikeAt + 5, far, false) == null, "Removing the client world releases the visible sky");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyPresentObserversSeeOneLightningCueAndFinishedScenesStayGone(
            GameTestHelper h) {
        UUID first = UUID.randomUUID(), next = UUID.randomUUID();
        var playback = new GraduationPlayback();
        var storm = view(first, 2, Phase.RAIN, 440 - GraduationScenePayload.RAIN_TICKS, 439);
        var strike = view(first, 3, Phase.RESCUE, 440, 440);
        playback.accept(storm, 439, 439);
        h.assertTrue(
                playback.accept(strike, 440, 440) == GraduationPlayback.Cue.STRIKE,
                "An observer of the live storm gets the strike");
        h.assertTrue(
                playback.accept(strike, 440, 440) == GraduationPlayback.Cue.IGNORED,
                "Duplicate packets never replay the strike");
        h.assertTrue(
                playback.accept(view(first, 3, Phase.RESCUE, 440, 480), 480, 480)
                        == GraduationPlayback.Cue.NONE,
                "Clock correction never replays the strike");
        h.assertTrue(
                playback.accept(storm, 480, 480) == GraduationPlayback.Cue.IGNORED,
                "A stale rain phase cannot revive rain after impact");
        var late = new GraduationPlayback();
        h.assertTrue(
                late.accept(strike, 441, 441) == GraduationPlayback.Cue.NONE,
                "First snapshot restores the current horse pose without thunder");
        playback.accept(view(first, 4, Phase.END, 490, 490), 490, 490);
        h.assertTrue(
                playback.current(490) == null
                        && playback.accept(strike, 491, 491) == GraduationPlayback.Cue.IGNORED,
                "End clears the stage and blocks a late resurrection");
        playback.accept(view(next, 1, Phase.LEADING, 500, 500), 500, 500);
        h.assertTrue(
                playback.current(500).session().equals(next),
                "A new excursion may start at revision one");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void authoredTutorActionsFollowTheSceneAndTheActualStride(GameTestHelper h) {
        var knot = GraduationTutorMotion.timing(Phase.TETHERED, 25, 0, 0, -1);
        h.assertTrue(knot.clip() == GraduationTutorMotion.Clip.TETHER
                        && GraduationTutorMotion.timing(Phase.TETHERED, 26, 0, 0, -1) == null,
                "The knot plays once and a late observer sees the current stance");
        var chant = GraduationTutorMotion.timing(Phase.CHANT, 8, 0, 0, -1);
        var rain = GraduationTutorMotion.timing(Phase.RAIN, 27, 0, 0, -1);
        h.assertTrue(chant.weight() == 1 && rain.clip() == GraduationTutorMotion.Clip.CHANT
                        && Math.abs(rain.seconds() - 1.35f) < .001f,
                "Both observers see the same phase of the raised-hands chant");
        var running = GraduationTutorMotion.timing(Phase.RESCUE, 40, .3f, 1.264f, -1);
        h.assertTrue(
                GraduationTutorMotion.timing(Phase.RESCUE, 40, 0, 0, -1) == null
                        && running.clip() == GraduationTutorMotion.Clip.PANIC_RUN
                        && Math.abs(running.seconds() - 1f / 3f) < .001f,
                "A stopped teacher does not jog; half of the authored stride samples the opposite"
                    + " foot");
        h.assertTrue(GraduationTutorMotion.timing(Phase.RETURNING, 1, 0, 0, -1) == null
                        && GraduationTutorMotion.timing(Phase.RETURNING, 3, 0, 0, .7f).weight() > 0
                        && GraduationTutorMotion.timing(Phase.RETURNING, 7, 0, 0, .7f) == null,
                "A witness sees her rise from healing; a new observer sees a returning teacher");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void cancelledTutorMotionSettlesOnlyForTheWitness(GameTestHelper h) {
        for (Phase outgoing : new Phase[] {Phase.TETHERED, Phase.CHANT, Phase.RAIN}) {
            for (Phase stop : new Phase[] {Phase.RETURNING, Phase.END}) {
                UUID id = UUID.randomUUID();
                var playback = new GraduationPlayback();
                var old = view(id, 1, outgoing, 100, 100);
                var halt = view(id, 2, stop, 104, 104);
                playback.accept(old, 100, 300);
                var before = playback.tutorPose(old, 104, 304, 0, 0, 0);
                playback.accept(halt, 104, 304);
                for (int elapsed = 0; elapsed < 6; elapsed++) {
                    var scene = playback.tutorScene(104 + elapsed, 304 + elapsed);
                    var sample = playback.tutorPose(scene, 104 + elapsed, 304 + elapsed, 0, 0, 0);
                    h.assertTrue(sample != null && sample.clip() == before.clip()
                                    && sample.seconds() == before.seconds()
                                    && (elapsed == 0 ? sample.weight() == before.weight() : sample.weight() < before.weight()),
                            "The witness lowers the interrupted " + outgoing + " pose from the displayed weight");
                }
                var expired = playback.tutorScene(110, 310);
                h.assertTrue(expired == null || playback.tutorPose(expired, 110, 310, 0, 0, 0) == null,
                        "The six-tick blend is over");
                var newcomer = new GraduationPlayback();
                newcomer.accept(halt, 105, 500);
                h.assertTrue(newcomer.tutorScene(105, 500) == null
                                || newcomer.tutorPose(halt, 105, 500, 0, 0, 0) == null,
                        "First tracking cannot replay an interruption");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void sceneLeaseWithdrawalAndHorsePoseRespectGameTicks(GameTestHelper h) {
        UUID id = UUID.randomUUID();
        var playback = new GraduationPlayback();
        playback.accept(view(id, 2, Phase.RAIN, 200, 240), 240, 240);
        playback.leave();
        h.assertTrue(playback.current(241) == null, "Leaving the range clears the current view");
        playback.accept(view(id, 2, Phase.RAIN, 200, 250), 250, 250);
        h.assertTrue(
                playback.current(409) != null && playback.current(410) == null,
                "Re-entry renews one bounded lease through tick 159");
        h.assertTrue(
                playback.accept(view(id, 2, Phase.RAIN, 200, 250), 411, 411)
                        == GraduationPlayback.Cue.IGNORED,
                "Expired network snapshots cannot renew a lease");
        var late = view(id, 3, Phase.RESCUE, 440, 492);
        h.assertTrue(
                GraduationPlayback.age(late, 492, .5f) == 52.5f,
                "Late viewers sample authoritative age, not receipt time");
        h.assertTrue(
                GraduationPlayback.prone(Phase.RAIN, 239) == 0
                        && GraduationPlayback.prone(Phase.RESCUE, 0) == 0
                        && GraduationPlayback.prone(Phase.RESCUE, 10) == 1
                        && GraduationPlayback.prone(Phase.RESCUE, 150) == 1,
                "Fall starts at the strike and the live horse stays down while the teacher"
                        + " approaches");
        h.assertTrue(
                GraduationPlayback.prone(Phase.HEALING, 0) == 1
                        && GraduationPlayback.prone(Phase.HEALING, 30) > .1
                        && GraduationPlayback.prone(Phase.HEALING, 48) == 0
                        && GraduationPlayback.prone(Phase.RETURNING, 0) == 0,
                "Only the server-confirmed healing phase brings the horse up");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void newlyPlantedTreeCanArriveAfterTheSceneButRemovalStaysVisible(
            GameTestHelper h) {
        var level = h.getLevel();
        BlockPos log = h.absolutePos(new BlockPos(1, 1, 1));
        var original = level.getBlockState(log);
        var playback = new GraduationPlayback();
        var tree =
                new GraduationScenePayload.Tree(
                        log,
                        Direction.EAST,
                        Block.getId(Blocks.OAK_LOG.defaultBlockState()),
                        Vec3.atCenterOf(log).relative(Direction.EAST, .51));
        var scene =
                new GraduationScenePayload(
                        UUID.randomUUID(),
                        1,
                        level.dimension().location(),
                        Phase.TETHERED,
                        100,
                        100,
                        TEACHER,
                        4,
                        HORSE,
                        9,
                        Vec3.atBottomCenterOf(log),
                        tree);
        playback.accept(scene, 100, 10);
        try {
            level.setBlock(log, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            h.assertFalse(
                    playback.observesTree(scene, Block.getId(level.getBlockState(log))),
                    "Scene packet arrived first: the tree is still pending");
            level.setBlock(log, Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            h.assertTrue(
                    playback.observesTree(scene, Block.getId(level.getBlockState(log))),
                    "The arriving block unlocks the tether, strike and scar");
            level.setBlock(log, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            h.assertFalse(
                    playback.observesTree(scene, Block.getId(level.getBlockState(log))),
                    "A confirmed trunk was removed");
            level.setBlock(log, Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            h.assertFalse(
                    playback.observesTree(scene, Block.getId(level.getBlockState(log))),
                    "Replacing the trunk cannot restore the old mark");
            var another =
                    new GraduationScenePayload(
                            UUID.randomUUID(),
                            1,
                            level.dimension().location(),
                            Phase.TETHERED,
                            120,
                            120,
                            TEACHER,
                            4,
                            HORSE,
                            9,
                            scene.centre(),
                            tree);
            playback.accept(another, 120, 30);
            h.assertTrue(
                    playback.observesTree(another, Block.getId(level.getBlockState(log))),
                    "A different session verifies its own tree");
        } finally {
            level.setBlock(log, original, Block.UPDATE_CLIENTS);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void lowServerTpsGivesOneVisibleAndAudibleStrikeOnlyToContinuousWitnesses(
            GameTestHelper h) {
        var id = UUID.randomUUID();
        var rain = view(id, 2, Phase.RAIN, 440 - GraduationScenePayload.RAIN_TICKS, 430);
        var strike = view(id, 3, Phase.RESCUE, 440, 440);
        var live = new GraduationPlayback();
        live.accept(rain, 443, 990);
        h.assertTrue(
                live.accept(strike, 457, 1000) == GraduationPlayback.Cue.STRIKE,
                "A witnessing client seventeen ticks ahead gets its one live thunder cue");
        for (int i = 0; i < 7; i++) {
            h.assertTrue(
                    live.strikeWindow(1000 + i)
                            && live.visualAge(strike, 457 + i, 1000 + i, .25f) == i + .25f,
                    "GPU flash sees each receipt-relative tick even before the next vanilla clock"
                        + " correction");
        }
        h.assertFalse(live.strikeWindow(1007), "Flash is over after seven presentation ticks");
        h.assertTrue(
                live.accept(strike, 441, 1010) == GraduationPlayback.Cue.IGNORED
                        && !live.strikeWindow(1010),
                "A vanilla clock rollback or a duplicate cannot relight the bolt");
        var late = new GraduationPlayback();
        late.accept(strike, 457, 1000);
        h.assertFalse(late.strikeWindow(1000), "A late join does not replay the bolt");
        late.clear();
        late.accept(rain, 443, 990);
        late.leave();
        h.assertTrue(
                late.accept(strike, 457, 1000) == GraduationPlayback.Cue.NONE
                        && !late.strikeWindow(1000),
                "A player who left in the rain does not reacquire a thunder cue upon return");
        late.clear();
        late.accept(rain, 443, 990);
        h.assertTrue(
                late.accept(view(id, 3, Phase.RESCUE, 440, 469), 470, 1020)
                        == GraduationPlayback.Cue.NONE,
                "A late correction to an old strike is not a live transition");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void abortingRescueEasesFromTheObservedHorsePose(GameTestHelper h) {
        for (Phase previous : new Phase[] {Phase.RESCUE, Phase.HEALING}) {
            UUID id = UUID.randomUUID();
            var playback = new GraduationPlayback();
            var stage = view(id, 4, previous, 500, 500);
            playback.accept(stage, 500, 300);
            float initial = playback.horseTilt(stage, 530, 330, 0);
            var returning = view(id, 5, Phase.RETURNING, 530, 530);
            playback.accept(returning, 530, 330);
            h.assertTrue(
                    initial > 0 && playback.horseTilt(returning, 530, 330, 0) == initial,
                    "At cancellation the horse retains the exact fall or partial healing pose");
            h.assertTrue(
                    Math.abs(playback.horseTilt(returning, 542, 342, 0) - initial * .5f) < .0001f,
                    "Halfway through its slow rise, the horse is half as far over");
            var correction = view(id, 5, Phase.RETURNING, 530, 545);
            playback.accept(correction, 545, 345);
            h.assertTrue(
                    playback.horseTilt(correction, 554, 354, 0) == 0,
                    "A refresh cannot restart the twenty-four tick rise");
            var newcomer = new GraduationPlayback();
            newcomer.accept(returning, 530, 330);
            h.assertTrue(
                    newcomer.horseTilt(returning, 530, 330, 0) == 0,
                    "A first return snapshot cannot invent an earlier fall");
        }
        h.succeed();
    }
}
