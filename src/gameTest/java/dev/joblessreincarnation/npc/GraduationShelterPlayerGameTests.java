package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.magic.GraduationStormCasting;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationShelterPlayerGameTests {
    private enum Case { SHORT, HORSE_LANE, DESTINATION, ROOF, EXPIRED, ANIMAL }
    private enum Stage { PICKUP, WALK, TIE, ENTER }

    @GameTest(template="graduation_road", batch="shelterShortPlayerWait", skyAccess=true, timeoutTicks=1600)
    public static void shortPlayerWaitThenRealWalk(GameTestHelper test) { run(test, Case.SHORT); }

    @GameTest(template="graduation_road", batch="shelterLocalHorseShift", skyAccess=true, timeoutTicks=1600)
    public static void persistentHorseLaneOnlyPlacesTheOriginalHorse(GameTestHelper test) { run(test, Case.HORSE_LANE); }

    @GameTest(template="graduation_road", batch="shelterOccupiedLanding", skyAccess=true, timeoutTicks=2000)
    public static void playerOnHorseMarkOutlastsOldWalkingBudgets(GameTestHelper test) { run(test, Case.DESTINATION); }

    @GameTest(template="graduation_road", batch="shelterChangedTerrain", skyAccess=true, timeoutTicks=1600)
    public static void changedDomeStopsPlayerRecovery(GameTestHelper test) { run(test, Case.ROOF); }

    @GameTest(template="graduation_road", batch="shelterOccupiedDeadline", skyAccess=true, timeoutTicks=1600)
    public static void permanentlyOccupiedLandingHasAFiniteHandoff(GameTestHelper test) { run(test, Case.EXPIRED); }

    @GameTest(template="graduation_road", batch="shelterAnimalWait", skyAccess=true, timeoutTicks=2000)
    public static void aSheepOnTheHorseMarkCanLeaveAfterTheOldDeadline(GameTestHelper test) { run(test, Case.ANIMAL); }

    private static class Observer extends FakePlayer {
        int hints, occupiedHints;

        Observer(ServerLevel world, String name) {
            super(world, new GameProfile(UUID.randomUUID(), name));
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener listener) { capture(packet); }
            };
        }

        void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket message && message.payload() instanceof NpcDialoguePayload dialogue
                    && dialogue.mode() == NpcDialoguePayload.Mode.NARRATION) {
                if (DialogueChannelChecks.hasPage(dialogue, "message.jobless_reincarnation.graduation.trip.step_aside")) hints++;
                if (DialogueChannelChecks.hasPage(dialogue, "message.jobless_reincarnation.graduation.trip.shelter_occupied")) occupiedHints++;
            }
        }
    }

    private static void run(GameTestHelper test, Case variant) {
        var f = new ExcursionTestVillage(test);
        var spectator = new Observer(f.world, "ShelterBystander");
        try {
            f.install();
            var owner = new Observer(f.world, "ShelterStudent");
            f.viewer = owner;
            owner.moveTo(Vec3.atBottomCenterOf(f.home));
            spectator.moveTo(Vec3.atBottomCenterOf(f.home.west(2)));
            f.world.addNewPlayer(owner);
            f.world.addNewPlayer(spectator);
            var blocker = variant == Case.DESTINATION ? spectator : owner;
            var clearPlayer = blocker == owner ? spectator : owner;
            var centre = f.gate.south(13);
            var root = centre.east(2);
            GraduationFieldGameTests.meadow(f.world, centre);
            GraduationFieldGameTests.oak(f.world, root);
            var site = GraduationField.inspect(f.world, owner, centre, root);
            test.assertTrue(site != null, "Real open tree, surveyed dome and both marks");
            var id = UUID.randomUUID();
            test.assertTrue(ExcursionTravel.begin(f.world,id,f.teacher,f.horse), "The originals own this trip");
            var mark = site.shelter();
            var sheep = variant == Case.ANIMAL ? test.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.SHEEP, new BlockPos(2,2,2)) : null;
            Vec3 tutorFeet = Vec3.atBottomCenterOf(mark.teacherFeet()), horseFeet = Vec3.atBottomCenterOf(mark.horseFeet());
            var director = new GraduationExcursion.Session(f.world, GraduationJourney.villagePlan(f.world), id, owner.getUUID(), 1);
            director.site = site;

            class Visit implements Runnable {
                Stage stage = Stage.PICKUP;
                int waiting;
                boolean introduced, released, placed;
                ExcursionTravelData.RescueBreak earlierCrossing;

                @Override public void run() {
                    if (f.closed) return;
                    try {
                        switch (stage) {
                            case PICKUP -> advance(ExcursionTravel.pickup(f.world,id), Stage.WALK);
                            case WALK -> advance(ExcursionTravel.walk(f.world,id,site.approach(),site.horse()), Stage.TIE);
                            case TIE -> {
                                advance(ExcursionTravel.stageTether(f.world,id,site), Stage.ENTER);
                                if (stage == Stage.ENTER) director.phase(Phase.HANDOFF, f.world.getGameTime());
                            }
                            case ENTER -> enter();
                        }
                    } catch (RuntimeException | Error failure) {
                        spectator.discard();
                        f.close();
                        throw failure;
                    }
                }

                void advance(ExcursionTravel.Motion motion, Stage next) {
                    test.assertTrue(motion != ExcursionTravel.Motion.BLOCKED, "Unobstructed setup reaches " + next);
                    if (motion == ExcursionTravel.Motion.ARRIVED) stage = next;
                }

                void enter() {
                    boolean lane = variant == Case.HORSE_LANE || variant == Case.SHORT;
                    if (!introduced && (!lane || f.horse.leaderId() == f.teacher.getId())) {
                        if (lane) {
                            // Start a reproducible obstruction just after the real release from the knot.
                            // The teacher has her own short, clear approach, separate from the horse.
                            f.teacher.moveTo(tutorFeet.add(Vec3.atLowerCornerOf(mark.teacherSide().getNormal()).scale(.7)));
                            f.teacher.setOnGround(true);
                            if (variant == Case.HORSE_LANE) {
                                // A separate long crossing already belongs to this outbound trip.
                                earlierCrossing = new ExcursionTravelData.RescueBreak(f.teacher.position().add(-32,0,0),
                                        f.horse.position().add(-32,0,0), f.teacher.position(), f.horse.position());
                                ExcursionTravelData.existing(f.world).outboundBreak = earlierCrossing;
                            }
                            test.assertTrue(!GraduationShelterGround.constructionOccupied(f.world,mark,f.teacher,f.horse),
                                    "No body occupies the construction footprint");
                        } else {
                            if (sheep == null) blocker.moveTo(horseFeet);
                            else sheep.moveTo(horseFeet);
                        }
                        introduced = true;
                    }
                    if (introduced && !released && lane && !placed) {
                        // Keep a real player on the horse's outside shoulder throughout the wait.
                        Vec3 away = f.horse.position().subtract(horseFeet).multiply(1,0,1).normalize();
                        blocker.moveTo(f.horse.position().add(away.scale(.85)));
                        test.assertTrue(!GraduationShelterGround.constructionOccupied(f.world,mark,f.teacher,f.horse),
                                "Only the horse lane is occupied");
                    }
                    if (introduced && !released && (variant == Case.SHORT && waiting == 24
                            || (variant == Case.DESTINATION || variant == Case.ANIMAL) && waiting == 510)) {
                        if (sheep == null) blocker.moveTo(Vec3.atBottomCenterOf(f.home));
                        else sheep.moveTo(Vec3.atBottomCenterOf(f.home.west(3)));
                        released = true;
                    }
                    boolean roof = variant == Case.ROOF && waiting == 24;
                    if (roof) f.world.setBlock(mark.ground().above(2), Blocks.GLASS.defaultBlockState(), 2);
                    boolean deadline = variant == Case.EXPIRED && waiting == 24;
                    if (deadline) director.phaseStart = f.world.getGameTime() - GraduationStormCasting.TURN_TICKS;
                    Vec3 p = blocker.position(), t = f.teacher.position(), h = f.horse.position();
                    int before = ExcursionTravel.shelterWaitTicks(f.world,id);
                    director.performStudent(f.world, owner, f.teacher, f.horse, f.world.getGameTime());
                    int after = ExcursionTravel.shelterWaitTicks(f.world,id);
                    var data = ExcursionTravelData.existing(f.world);
                    test.assertTrue(p.equals(blocker.position()) && t.equals(f.teacher.position()) && clearPlayer.hints == 0,
                            "Only the obstructing player is prompted and the director never relocates the teacher or player");
                    if (roof || deadline) {
                        test.assertTrue(director.phase == Phase.RETURNING && data.shelterHorseBreak == null
                                && h.equals(f.horse.position()), "Changed terrain or the absolute handoff deadline ends the visit without a shift");
                        if (roof) f.world.removeBlock(mark.ground().above(2), false);
                        spectator.discard(); f.close(); test.succeed(); return;
                    }
                    test.assertTrue(director.phase == Phase.HANDOFF || director.phase == Phase.SHELTER,
                            "A player wait cannot become a terrain failure or exhaust the handoff budget");
                    if (after != before) {
                        waiting++;
                        if (sheep != null) test.assertTrue(owner.occupiedHints == 1 + (waiting-1)/200 && spectator.occupiedHints == 0,
                                "Only the examinee hears the throttled shelter obstruction notice");
                        test.assertTrue(after == before + 1 && blocker.hints == (sheep == null ? 1 + (waiting-1)/200 : 0),
                                "Only actual occupied ticks pause the budget and the blocker gets a throttled private notice");
                    }
                    if (!released && !lane && introduced && director.handoffSpoken) {
                        if (sheep != null) test.assertTrue(f.world.getEntity(sheep.getUUID()) == sheep
                                && sheep.getBoundingBox().contains(horseFeet.add(0,.3,0)), "The live sheep still occupies the landing");
                        test.assertTrue(after == before+1 && h.equals(f.horse.position()) && data.shelterHorseBreak == null,
                                "An occupied final mark cannot grant a shift or consume a walking tick");
                    }
                    if (!h.equals(f.horse.position())) {
                        test.assertTrue(variant == Case.HORSE_LANE && !placed && waiting >= 60 && f.horse.position().equals(horseFeet)
                                && f.world.getEntity(data.horse) == f.horse && data.shelterHorseBreak != null
                                && data.shelterHorseBreak.from().equals(h) && data.shelterHorseBreak.to().equals(horseFeet)
                                && earlierCrossing.equals(data.outboundBreak) && data.returnBreak == null
                                && !blocker.getBoundingBox().intersects(f.horse.getBoundingBox())
                                && director.phase == Phase.HANDOFF,
                                "The single local shift moves only the original horse, journals its endpoints, and cannot finish the lesson");
                        placed = true;
                        released = true;
                    }
                    if (director.phase == Phase.SHELTER) {
                        test.assertTrue(released && placed == (variant == Case.HORSE_LANE) && f.horse.position().distanceTo(horseFeet) <= .16
                                && f.teacher.position().distanceTo(tutorFeet) <= .16 && f.horse.leaderId() < 0,
                                "Both originals must settle after the obstruction clears");
                        spectator.discard(); f.close(); test.succeed();
                    }
                }
            }
            test.onEachTick(new Visit());
            test.runAfterDelay(1540, () -> {
                if (!f.closed) { spectator.discard(); f.close(); test.fail("Shelter obstruction fixture did not finish " + variant); }
            });
        } catch (RuntimeException | Error failure) {
            spectator.discard();
            f.close();
            throw failure;
        }
    }

    private GraduationShelterPlayerGameTests() {}
}
