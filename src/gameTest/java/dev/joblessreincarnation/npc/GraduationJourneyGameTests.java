package dev.joblessreincarnation.npc;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import java.util.EnumSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationJourneyGameTests {
    @GameTest(template = "graduation_road", batch = "graduationJourney", timeoutTicks = 6200)
    public static void naturalYardToSouthGateAndBack(GameTestHelper helper) {
        run(helper, Scenario.YARD);
    }

    @GameTest(template = "graduation_road", batch = "graduationStall", timeoutTicks = 5000)
    public static void reroutesAfterAnAzaleaStopsTheLivePath(GameTestHelper helper) {
        run(helper, Scenario.STALL);
    }

    @GameTest(template = "graduation_road", batch = "graduationReanchor", timeoutTicks = 5000)
    public static void administrativeReanchorSurvivesTheRemainingJourney(GameTestHelper helper) {
        run(helper, Scenario.REANCHOR);
    }

    @GameTest(template = "graduation_road", batch = "graduationBadLayout", timeoutTicks = 5000)
    public static void invalidatedLayoutAndEntityReloadReturnToSafeHomeRadius(GameTestHelper helper) {
        run(helper, Scenario.INVALID_LAYOUT);
    }

    @GameTest(template = "graduation_road", batch = "graduationBlockedGate", timeoutTicks = 6200)
    public static void blockedGateRetriesAndRecoversWhenCleared(GameTestHelper helper) {
        run(helper, Scenario.BLOCKED_GATE);
    }

    @GameTest(template = "graduation_road", batch = "graduationGateRoadShoulder", timeoutTicks = 100)
    public static void recordedSouthGateRoadShoulderAllowsTheBookedStudentToDepart(GameTestHelper h) {
        run(h, Scenario.GATE_ROAD_SHOULDER);
    }

    @GameTest(template = "graduation_road", batch = "graduationGateShoulderDeparture", timeoutTicks = 100)
    public static void choosingDepartureFromTheRaisedRoadShoulderStartsTheOriginalHorseAndTutor(GameTestHelper h) {
        run(h, Scenario.GATE_SHOULDER_DEPARTURE);
    }

    @GameTest(template = "graduation_road", batch = "graduationOvernight", timeoutTicks = 8500)
    public static void overnightWalkPausesForItsOwnerThenWaitsThroughMorning(GameTestHelper helper) {
        run(helper, Scenario.OVERNIGHT);
    }

    @GameTest(template = "graduation_road", batch = "graduationIdleHome", timeoutTicks = 2000)
    public static void idleTutorReturnsAfterANudgeWithHerAnchorSealed(GameTestHelper helper) {
        run(helper, Scenario.PUSHED);
    }

    @GameTest(template = "graduation_road", batch = "graduationLegacyHome", timeoutTicks = 2500)
    public static void idleTutorOnTheOldFieldReturnsThroughTheEastOpening(GameTestHelper helper) {
        run(helper, Scenario.OLD_FIELD);
    }

    @GameTest(template = "graduation_road", batch = "graduationPorch", timeoutTicks = 3000)
    public static void realHousePorchIsAlreadyInsideTheYard(GameTestHelper h) {
        run(h, Scenario.PORCH);
    }

    @GameTest(template = "graduation_road", batch = "graduationWest", timeoutTicks = 3500)
    public static void ordinaryReturnFromWestOfTheFence(GameTestHelper h) {
        run(h, Scenario.WEST);
    }

    @GameTest(template = "graduation_road", batch = "graduationBehind", timeoutTicks = 3500)
    public static void ordinaryReturnFromBehindTheHouse(GameTestHelper h) {
        run(h, Scenario.BEHIND);
    }

    @GameTest(template = "graduation_road", batch = "graduationSouthReturn", timeoutTicks = 8500)
    public static void realReturnUsesOpenSouthGateAgainAfterAShove(GameTestHelper h) {
        run(h, Scenario.SOUTH_RETURN);
    }

    @GameTest(template = "graduation_road", batch = "graduationSealedReturn", timeoutTicks = 8500)
    public static void trappedJourneyYieldsMovementThenWalksHomeWhenFreed(GameTestHelper h) {
        run(h, Scenario.TRAPPED_RETURN);
    }

    @GameTest(template = "graduation_road", batch = "graduationSealedIdle", timeoutTicks = 4000)
    public static void freshBookingCanInterruptIdleYardRecoveryCooldown(GameTestHelper h) {
        run(h, Scenario.TRAPPED_IDLE);
    }

    @GameTest(template = "empty")
    public static void courtyardAndEastOpeningRotateWithTheHomeTemplate(GameTestHelper h) {
        BlockPos origin = new BlockPos(-20, 80, 120);
        // Local (12,28) is the teacher's anchor, (30,27) is the mouth, and (11,35) is the old wheat-field stop.
        int[][] cases = {{12,28,30,27,11,35}, {-28,12,-27,30,-35,11},
                {-12,-28,-30,-27,-11,-35}, {28,-12,27,-30,35,-11}};
        // Local (16,17) is the porch floor; (4,17) and (28,17) are on the fence wings.
        int[][] fronts = {{16,17,4,17,28,17}, {-17,16,-17,4,-17,28},
                {-16,-17,-4,-17,-28,-17}, {17,-16,17,-4,17,-28}};
        Rotation[] rotations = {Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90};
        for (int i = 0; i < rotations.length; i++) {
            var court = new TutorCourtyard(origin, rotations[i]);
            var points = cases[i];
            var anchor = origin.offset(points[0], 1, points[1]);
            var mouth = origin.offset(points[2], 1, points[3]);
            var wheat = origin.offset(points[4], 1, points[5]);
            h.assertValueEqual(court.feet(12, 28), anchor, "Anchor transformed around template origin for " + rotations[i]);
            h.assertTrue(court.contains(anchor) && !court.contains(wheat) && !court.contains(mouth),
                    "Fence interior excludes both the opening and the nearby exterior field for " + rotations[i]);
            h.assertTrue(court.mouth(mouth) && !court.mouth(anchor) && !court.mouth(wheat),
                    "The east opening marker rotates with the template for " + rotations[i]);
            // The porch row (village z39) is inside the walls only across the house frontage.
            int[] f = fronts[i];
            h.assertTrue(court.contains(origin.offset(f[0], 1, f[1]))
                            && !court.contains(origin.offset(f[2], 1, f[3])) && !court.contains(origin.offset(f[4], 1, f[5])),
                    "The rotated porch floor is inside while its two flanking fence sections are outside");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationTestCleanup")
    public static void failedOvernightSetupRemovesItsAdmittedFakePlayer(GameTestHelper h) {
        var road = new Road(h, Scenario.OVERNIGHT);
        // No booking or admitted tutor for this setup: the first post-admission assertion must fail.
        road.teacher = ModContent.ROXY_TUTOR.get().create(road.level);
        boolean expectedFailure = false;
        try {
            road.level.getDataStorage().set("jobless_graduation_exam", road.calendar);
            road.overnight = new Overnight(road, road.oldTime);
            road.overnight.start();
        } catch (GameTestAssertException rejected) {
            expectedFailure = road.level.getEntity(road.owner) instanceof Traveller
                    && rejected.getMessage().contains("At 22000");
        } finally {
            road.close();
        }
        h.assertTrue(expectedFailure, "The setup assertion fired after the fake owner entered the entity index");
        h.assertTrue(road.level.getEntity(road.owner) == null, "Failed setup removes the admitted fake owner");
        h.succeed();
    }

    private enum Scenario { YARD, STALL, REANCHOR, INVALID_LAYOUT, BLOCKED_GATE, OVERNIGHT, PUSHED, OLD_FIELD,
        PORCH, WEST, BEHIND, SOUTH_RETURN, TRAPPED_RETURN, TRAPPED_IDLE, GATE_ROAD_SHOULDER, GATE_SHOULDER_DEPARTURE;

        boolean usesGateShoulder() { return this == GATE_ROAD_SHOULDER || this == GATE_SHOULDER_DEPARTURE; }
    }

    private static void run(GameTestHelper helper, Scenario scenario) {
        var fixture = new Road(helper, scenario);
        try {
            fixture.start();
        } catch (RuntimeException | Error failure) {
            fixture.close();
            throw failure;
        }
    }

    private static final class Road {
        final GameTestHelper h;
        final Scenario scenario;
        final ServerLevel level;
        final BuenaVillageData oldVillage;
        final GraduationExamData oldCalendar;
        final long oldTime;
        final UUID owner = UUID.randomUUID();
        final UUID secondOwner = UUID.randomUUID();
        final GraduationExamData calendar = new GraduationExamData();
        final BuenaVillageLayout layout;
        final BuenaVillagePlan plan;
        final int floor;
        final BlockPos home, gate;
        BlockPos expectedHome, shrub;
        final ChunkPos absent;
        RoxyTutorEntity teacher;
        Vec3 previous;
        boolean reloaded, waitingReload, passedWell, cancelled, closed, observedWalking, detoured, cleared;
        int waiting, stationary, blockedWait;
        long clearedAt;
        boolean resumed, sawDelay, leftDelay, returnedViaEast, secondTrip, departedAgain;
        BlockPos secondExit;
        Overnight overnight;
        Traveller delayReader;
        CourtyardRecovery recovery;
        ExcursionTravelData oldTravel;
        boolean isolatedTravel;

        Road(GameTestHelper h, Scenario scenario) {
            this.h = h;
            this.scenario = scenario;
            level = h.getLevel();
            oldTime = level.getDayTime();
            oldVillage = BuenaVillageData.get(level);
            oldCalendar = GraduationExamData.existing(level);
            layout = BuenaVillageLayout.load(level.getServer().getResourceManager(), level.getStructureManager());
            BlockPos base = h.absolutePos(BlockPos.ZERO);
            floor = base.getY();
            int originX = base.getX() - 69, originZ = base.getZ() - 19;
            boolean shoulder = scenario.usesGateShoulder();
            plan = BuenaVillagePlan.assess(shoulder ? 4508302059668896650L : 17L, originX, originZ, BlockPos.ZERO,
                    layout, (x,z) -> new BuenaVillagePlan.Column(shoulder && z == originZ + 174 ? floor + 1 : floor, true),
                    level.getMinBuildHeight(), level.getMaxBuildHeight());
            h.assertTrue(plan != null, "The real V01 layout fits the dry road fixture");
            home = local(84,50).above();
            expectedHome = home;
            gate = local(88,175).above();
            absent = new ChunkPos(gate.offset(1_000_000, 0, -1_000_000));
        }

        BlockPos local(int x, int z) { return new BlockPos(plan.originX + x, floor, plan.originZ + z); }

        void start() {
            if (scenario == Scenario.GATE_SHOULDER_DEPARTURE) {
                h.assertFalse(GraduationExcursion.occupiesTeacher(level), "The isolated gate has no active excursion");
                oldTravel = ExcursionTravelData.existing(level);
                level.getDataStorage().set(ExcursionTravelData.NAME, null);
                isolatedTravel = true;
            }
            CompoundTag villageTag = new CompoundTag();
            villageTag.putInt("format", BuenaVillageData.FORMAT);
            villageTag.putBoolean("eligible", true);
            villageTag.put("plan", plan.save());
            var village = BuenaVillageData.load(villageTag, level.registryAccess());
            village.residentSeen(plan.id, "roxy_tutor", plan.residentUuid("roxy_tutor"));
            level.getDataStorage().set(BuenaVillageData.NAME, village);
            level.getDataStorage().set("jobless_graduation_exam", calendar);
            for (int x = 80; x <= 106; x++) {
                for (int z = 45; z <= 177; z++) level.setBlock(local(x,z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            }
            if (scenario == Scenario.WEST || scenario == Scenario.BEHIND) {
                for (int x = 69; x <= 106; x++) for (int z = 19; z <= 64; z++)
                    level.setBlock(local(x,z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            }
            place("greyrat_home");
            place("village_square");
            level.setBlock(gate.below(), Blocks.DIRT_PATH.defaultBlockState(), 2);
            teacher = ModContent.ROXY_TUTOR.get().create(level);
            teacher.setUUID(plan.residentUuid("roxy_tutor"));
            teacher.moveTo(Vec3.atBottomCenterOf(home));
            h.assertTrue(level.addFreshEntity(teacher), "The original village resident is in the entity index");
            h.assertTrue(GraduationJourney.isVillageTutor(teacher), "The planned resident qualifies");
            var other = ModContent.ROXY_TUTOR.get().create(level);
            other.moveTo(Vec3.atBottomCenterOf(home.east()));
            try {
                h.assertTrue(level.addFreshEntity(other), "Ordinary tutor is indexed too");
                h.assertFalse(GraduationJourney.isVillageTutor(other), "An egg tutor next to the planned teacher cannot take her place");
            } finally { other.discard(); }
            checkGround();
            h.assertFalse(GraduationJourney.atGate(teacher), "The supported courtyard is not the south gate");
            h.assertFalse(GraduationJourney.departing(teacher), "A loaded teacher who has not started walking is not en route");
            if (switch (scenario) {
                case PORCH, WEST, BEHIND, SOUTH_RETURN, TRAPPED_RETURN, TRAPPED_IDLE -> true;
                default -> false;
            }) {
                recovery = new CourtyardRecovery(this);
                if (recovery.isIdleScenario()) {
                    recovery.prepareIdle();
                    previous = teacher.position();
                    h.onEachTick(this::observe);
                    int deadline = scenario == Scenario.PORCH ? 2950 : scenario == Scenario.TRAPPED_IDLE ? 3950 : 3450;
                    h.runAfterDelay(deadline, recovery::timeout);
                    return;
                }
            }
            if (scenario == Scenario.PUSHED || scenario == Scenario.OLD_FIELD) {
                startIdleReturn();
                previous = teacher.position();
                h.onEachTick(this::observe);
                h.runAfterDelay(scenario == Scenario.PUSHED ? 1900 : 2400, () -> {
                    if (closed) return;
                    String state = scenario + " at " + teacher.position() + ", crossedEast=" + returnedViaEast;
                    close();
                    h.fail("The tutor never recovered her ordinary yard patrol: " + state);
                });
                return;
            }
            if (scenario == Scenario.BLOCKED_GATE) {
                level.setBlock(gate.above(), Blocks.STONE.defaultBlockState(), 2);
                // Read the owner's server-side journal snapshot without introducing a player beside the blocked teacher.
                delayReader = new Traveller(level, new GameProfile(owner, "G01Delay"));
                delayReader.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
                delayReader.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            }
            if (scenario.usesGateShoulder()) {
                level.setBlock(gate.north().below(), Blocks.DIRT.defaultBlockState(), 2);
                level.setBlock(gate.north(), Blocks.DIRT_PATH.defaultBlockState(), 2);
                if (scenario == Scenario.GATE_ROAD_SHOULDER) checkMountedGateBeforeBooking();
            }
            calendar.inviteOnce(owner);
            calendar.accept(owner, calendar.entry(owner).revision(), oldTime);
            long dawn = calendar.entry(owner).day() * 24_000L;
            if (scenario == Scenario.OVERNIGHT || scenario.usesGateShoulder()) {
                // A village player can leave the existing courtyard gate open. This shorter natural
                // walk leaves enough of the actual night for a full roadside conversation.
                BlockPos yardGate = local(88, 55).above();
                var state = level.getBlockState(yardGate);
                h.assertTrue(state.getBlock() instanceof FenceGateBlock, "The authored courtyard has its south fence gate");
                level.setBlock(yardGate, state.setValue(FenceGateBlock.OPEN, true), 2);
                level.setDayTime(dawn - 2000);
                overnight = new Overnight(this, dawn);
                overnight.start();
                if (scenario.usesGateShoulder()) {
                    h.runAfterDelay(22, () -> {
                        try {
                            if (scenario == Scenario.GATE_SHOULDER_DEPARTURE) {
                                startShoulderDeparture(dawn);
                            } else {
                                checkGateRoadShoulder(dawn);
                                close();
                                h.succeed();
                            }
                        } catch (RuntimeException | Error failure) {
                            close();
                            throw failure;
                        }
                    });
                    return;
                }
            } else level.setDayTime(scenario == Scenario.BLOCKED_GATE ? dawn - 1000 : dawn);
            previous = teacher.position();
            h.onEachTick(this::observe);
            int deadline = switch (scenario) {
                case OVERNIGHT, SOUTH_RETURN, TRAPPED_RETURN -> 8450;
                case YARD, BLOCKED_GATE -> 6150;
                default -> 4975;
            };
            h.runAfterDelay(deadline, () -> {
                if (!closed) {
                    if (recovery != null) {
                        recovery.timeout();
                        return;
                    }
                    String state = scenario + ", position=" + teacher.position() + ", home=" + expectedHome + ", gate=" + gate
                            + ", reloaded=" + reloaded + ", arrived=" + calendar.entry(owner).teacherArrived()
                            + ", shrub=" + shrub + ", stallTicks=" + stationary + ", detour=" + detoured;
                    close();
                    h.assertTrue(false, "The live round trip timed out: " + state);
                }
            });
        }

        void place(String key) {
            var part = layout.byKey.get(key);
            var template = level.getStructureManager().get(part.template()).orElseThrow();
            BlockPos origin = local(part.x(), part.z()).offset(part.offset());
            var settings = new StructurePlaceSettings().setRotation(part.rotation()).setIgnoreEntities(true).setKnownShape(true);
            h.assertTrue(template.placeInWorld(level, origin, origin, settings, level.random, 2), "Placed " + key);
        }

        void checkGround() {
            var yardGate = level.getBlockState(local(88,55).above());
            h.assertTrue(yardGate.getBlock() instanceof FenceGateBlock && !yardGate.getValue(FenceGateBlock.OPEN),
                    "The real V01 home starts with the south fence gate shut");
            h.assertTrue(level.getBlockState(local(83,55).above()).is(Blocks.OAK_FENCE)
                    && level.getBlockState(local(83,57)).is(Blocks.FARMLAND) && level.getBlockState(local(83,57).above()).is(Blocks.WHEAT),
                    "The live third build's bad stop is a wheat field on the outside of the south fence");
            h.assertTrue(level.getBlockState(local(102,47).above()).is(Blocks.OAK_FENCE)
                    && level.getBlockState(local(102,51).above()).is(Blocks.OAK_FENCE)
                    && level.getBlockState(local(102,49).above()).isAir(), "The eastern wall has its authored opening");
            var feet = GraduationJourney.gateFeet(teacher, plan);
            h.assertTrue(feet != null && Math.abs(feet.y - (gate.getY() - 1.0 / 16)) < 0.001,
                    "Dirt path has a walkable surface at its actual height");
            level.setBlock(gate.above(), Blocks.STONE.defaultBlockState(), 2);
            h.assertTrue(GraduationJourney.gateFeet(teacher, plan) == null, "A low roof blocks the real teacher's head");
            level.setBlock(gate.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(gate.below(), Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(GraduationJourney.gateFeet(teacher, plan) == null, "A plan height alone supplies no support");
            level.setBlock(gate.below(), Blocks.DIRT_PATH.defaultBlockState(), 2);
            h.assertTrue(level.getChunkSource().getChunkNow(absent.x, absent.z) == null, "Remote control chunk starts absent");
            var remote = plan.save();
            remote.putInt("x", plan.originX + 1_000_000);
            remote.putInt("z", plan.originZ - 1_000_000);
            h.assertTrue(GraduationJourney.gateFeet(teacher, BuenaVillagePlan.load(remote)) == null,
                    "Inspecting an unloaded gate returns no standing surface");
        }

        void checkMountedGateBeforeBooking() {
            landAtGate(.5, .2358);
            h.assertTrue(!GraduationExam.shouldWaitAtGate(teacher) && GraduationJourney.atGate(teacher),
                    "The idle tutor stands on the qualifying shoulder before the student books");
            Vec3 feet = teacher.position();
            var cart = EntityType.MINECART.create(level);
            cart.moveTo(feet);
            try {
                h.assertTrue(level.addFreshEntity(cart) && teacher.startRiding(cart, true)
                                && teacher.getVehicle() == cart && cart.hasPassenger(teacher),
                        "The idle tutor and the live minecart have a real passenger link");
                h.assertTrue(feet.equals(teacher.position()) && !GraduationJourney.atGate(teacher),
                        "At the same gate coordinates the mounted tutor cannot count as standing");
            } finally {
                teacher.stopRiding();
                cart.discard();
                teacher.moveTo(Vec3.atBottomCenterOf(home));
            }
        }

        void checkGateRoadShoulder(long dawn) {
            var saved = BuenaVillageData.get(level).plan();
            h.assertTrue(layout.road(88, 174) && layout.road(88, 175) && layout.road(89, 175)
                            && saved.height(88, 174) == floor + 1 && saved.height(88, 175) == floor && saved.height(89, 175) == floor,
                    "The persisted three-wide main road steps down one block from the north into the gate");
            BlockPos north = gate.north(), east = gate.east();
            double gateTop = gate.getY() - 1.0 / 16, shoulderTop = gateTop + 1;
            h.assertTrue(Vec3.atBottomCenterOf(gate).add(0, -1.0 / 16, 0).equals(GraduationJourney.gateFeet(teacher, saved)),
                    "The nominal destination stays at the lower gate centre");
            // QA 08: the actor first crossed the cell boundary by .047 and was .2358 inside it at 2999.
            teacher.getNavigation().stop();
            landAtGate(.5, .047);
            h.assertTrue(teacher.getY() == shoulderTop && teacher.getBlockZ() == gate.getZ()
                            && teacher.getBoundingBox().minZ < gate.getZ() && GraduationJourney.atGate(teacher),
                    "With her centre in the gate, the planned tutor stands on the higher northern path");
            level.setDayTime(dawn - 1);
            h.assertTrue(GraduationExam.view(overnight.owner).stage() == GraduationView.Stage.WAIT_DAWN
                            && !calendar.scheduledEntry(owner).teacherArrived(),
                    "The real shoulder position still has to wait for the booked morning");

            level.setDayTime(dawn + 50);
            teacher.moveTo(gate.getX() + .5, shoulderTop, gate.getZ() + .5);
            h.assertTrue(teacher.onGround() && teacher.getBoundingBox().minZ > gate.getZ(),
                    "The centred control carries the previous ground flag but its feet clear the shoulder");
            rejectGatePosition("A one-block height difference without any horizontal overlap");
            landAtGate(.5, .2358);
            level.setBlock(north, Blocks.AIR.defaultBlockState(), 2);
            rejectGatePosition("The stored slope with its actual supporting path removed");
            level.setBlock(north, Blocks.STONE.defaultBlockState(), 2);
            landAtGate(.5, .2358);
            rejectGatePosition("A player-built stone surface at the saved road height");
            level.setBlock(north, Blocks.COARSE_DIRT.defaultBlockState(), 2);
            landAtGate(.5, .2358);
            h.assertTrue(teacher.getY() == gate.getY() + 1 && GraduationJourney.atGate(teacher),
                    "The coarse-dirt variant of the saved main road supports her at its full block top");
            level.setBlock(north, Blocks.DIRT_PATH.defaultBlockState(), 2);
            landAtGate(.5, -.05);
            h.assertTrue(teacher.getBlockZ() == north.getZ() && teacher.getBoundingBox().maxZ > gate.getZ(),
                    "The wrong-cell control touches the gate while its centre is still north of it");
            rejectGatePosition("A teacher centred in the adjacent cell");
            level.setBlock(east, Blocks.DIRT_PATH.defaultBlockState(), 2);
            landAtGate(.95, .5);
            h.assertTrue(teacher.getY() == shoulderTop && teacher.getBoundingBox().maxX > east.getX(),
                    "The player-built pad physically supports her at the same height and uses the same path block");
            rejectGatePosition("An extra path block above the eastern road's persisted elevation");
            level.setBlock(east, Blocks.AIR.defaultBlockState(), 2);
            landAtGate(.5, .2358);
            level.setBlock(gate.above(2), Blocks.STONE.defaultBlockState(), 2);
            rejectGatePosition("A roof intersecting the raised teacher's head");
            level.setBlock(gate.above(2), Blocks.WATER.defaultBlockState(), 2);
            rejectGatePosition("Water intersecting the raised teacher above the nominal gate's headroom");
            level.setBlock(gate.above(2), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(gate, Blocks.WATER.defaultBlockState(), 2);
            rejectGatePosition("A flooded gate beside an otherwise valid shoulder");
            level.setBlock(gate, Blocks.AIR.defaultBlockState(), 2);
            landAtGate(.4995, .2358);
            h.assertTrue(teacher.getY() == shoulderTop && teacher.getBlockX() == gate.getX()
                            && teacher.getBlockZ() == gate.getZ() && teacher.getBoundingBox().minZ < gate.getZ(),
                    "At the last recorded position her real footprint still rests on the north path");
            GraduationExam.reachedGate(teacher);
            h.assertTrue(calendar.scheduledEntry(owner).teacherArrived()
                            && GraduationExam.view(overnight.owner).stage() == GraduationView.Stage.AT_GATE,
                    "The original tutor records arrival for the booked student at the sloped gate");
            level.setDayTime(dawn + 2999);
            overnight.click();
            h.assertTrue(overnight.owner.heard("met") && calendar.entry(owner).stage() == GraduationExamData.Stage.MET
                            && GraduationExam.canDepart(overnight.owner, teacher),
                    "The native interaction on the final morning tick grants the student departure");
            level.setDayTime(dawn + 3000);
            h.assertFalse(GraduationExam.canDepart(overnight.owner, teacher), "The unconsumed permit expires at 3000");
        }

        void startShoulderDeparture(long dawn) {
            level.setDayTime(dawn + 50);
            teacher.getNavigation().stop();
            landAtGate(.4995, .2358);
            var saved = BuenaVillageData.get(level).plan();
            h.assertTrue(saved.height(88, 174) == saved.height(88, 175) + 1
                            && teacher.getY() == gate.getY() + 15.0 / 16 && GraduationJourney.atGate(teacher)
                            && ExcursionFeet.standing(teacher) && !ExcursionFeet.safe(teacher, ExcursionFeet.feet(teacher)),
                    "The original tutor's heels are supported at the gate while the projected cell centre is unsupported");
            var horse = ExcursionTravel.availableHorse(level);
            h.assertTrue(horse != null && horse.getUUID().equals(plan.residentUuid("caravaggio"))
                            && ExcursionFeet.standing(horse), "The original pasture horse is available on its actual feet");
            overnight.click();
            var student = overnight.owner;
            var prompt = student.lastTalk;
            h.assertTrue(student.heard("met") && GraduationExam.canDepart(student, teacher) && prompt != null
                            && !prompt.choices().isEmpty() && prompt.choices().getFirst().getContents() instanceof TranslatableContents choice
                            && choice.getKey().equals(RoxyDialogues.PREFIX + "choice.depart") && ExcursionTravel.sessionId(level) == null,
                    "The booked student received the real departure choice while both actors still wait at the gate");
            RoxyDialogues.answer(student, new NpcDialogueChoicePayload(prompt.sessionId(), prompt.revision(), 0));
            var session = ExcursionTravel.sessionId(level);
            h.assertTrue(session != null && student.heard("trip.depart") && !calendar.canDepart(owner, level.getDayTime())
                            && !ExcursionTravel.returning(level) && GraduationExcursion.viewStage(student) == GraduationView.Stage.EXCURSION,
                    "Selecting departure consumes the permit and opens a live outbound trip from the shoulder");
            h.runAfterDelay(1, () -> {
                try {
                    var leading = student.firstLeading;
                    h.assertTrue(leading != null && session.equals(leading.session()) && session.equals(ExcursionTravel.sessionId(level))
                                    && leading.tutorUuid().equals(teacher.getUUID()) && leading.horseUuid().equals(horse.getUUID())
                                    && ExcursionTravel.teacher(level) == teacher && ExcursionTravel.horse(level) == horse,
                            "The server sends LEADING for this trip with the original tutor and horse");
                } finally { close(); }
                h.succeed();
            });
        }

        void landAtGate(double x, double z) {
            teacher.moveTo(gate.getX() + x, gate.getY() + 3, gate.getZ() + z);
            teacher.move(MoverType.SELF, new Vec3(0, -4, 0));
            h.assertTrue(teacher.onGround(), "Vanilla collision settles the tutor onto the fixture surface");
        }

        void rejectGatePosition(String reason) {
            h.assertFalse(GraduationJourney.atGate(teacher), reason);
            GraduationExam.reachedGate(teacher);
            h.assertFalse(calendar.scheduledEntry(owner).teacherArrived(), reason + " cannot mark the teacher present");
        }

        // These predicates use the authored fence coordinates, independent of the production home/route predicates.
        boolean onEastOpening() {
            int x = teacher.getBlockX() - plan.originX, z = teacher.getBlockZ() - plan.originZ;
            return x == 102 && z >= 48 && z <= 50;
        }

        boolean inAuthoredYard() {
            int x = teacher.getBlockX() - plan.originX, z = teacher.getBlockZ() - plan.originZ;
            return (x > 74 && x < 102 && z > 39 && z < 55) || (z == 39 && x >= 79 && x <= 97);
        }

        void sealAnchor() {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (Math.abs(dx) != 3 && Math.abs(dz) != 3) continue;
                    for (int dy = 0; dy < 3; dy++) level.setBlock(home.offset(dx, dy, dz), Blocks.STONE.defaultBlockState(), 2);
                }
            }
        }

        void startIdleReturn() {
            if (scenario == Scenario.PUSHED) {
                sealAnchor();
                teacher.moveTo(Vec3.atBottomCenterOf(home.east(8)));
                teacher.setOnGround(true);
                h.assertTrue(inAuthoredYard() && teacher.insideHome(teacher.position()), "The tutor begins at the edge of her radius inside the yard");
                teacher.move(MoverType.PISTON, new Vec3(0.45, 0, 0));
                h.assertFalse(teacher.insideHome(teacher.position()), "A small physical displacement pushes her past the eight-block radius");
            } else {
                // Recreate the persisted 22ddee19 stop: still within eight blocks, beyond the closed fence, on farmland.
                var field = local(83,57);
                teacher.moveTo(field.getX() + 0.15, field.getY() + 15.0 / 16, field.getZ() + 0.01);
                teacher.setOnGround(true);
                h.assertTrue(Vec3.atBottomCenterOf(home).distanceToSqr(teacher.position()) <= 64 && !inAuthoredYard(),
                        "A radius-only test would falsely call the wheat field home");
            }
            h.assertFalse(GraduationExam.shouldWaitAtGate(teacher), "The normal return goal must work without a graduation appointment");
        }

        void observe() {
            if (closed || waitingReload) return;
            try {
                h.assertValueEqual(teacher.getTutorAnchor(), GlobalPos.of(level.dimension(), expectedHome), "The permanent anchor survives travel");
                h.assertTrue(teacher.position().distanceToSqr(previous) < 2.25, "Every step follows normal movement");
                boolean still = teacher.position().distanceToSqr(previous) < 0.0001;
                int z = teacher.getBlockZ() - plan.originZ;
                previous = teacher.position();
                observedWalking |= GraduationJourney.departing(teacher);
                if (z == 92 && Math.abs(teacher.getBlockX() - plan.originX - 88) >= 2) passedWell = true;
                if (recovery != null && (recovery.isIdleScenario() || cancelled)) {
                    recovery.observe();
                    return;
                }
                if (scenario == Scenario.PUSHED || scenario == Scenario.OLD_FIELD) {
                    returnedViaEast |= onEastOpening();
                    if (inAuthoredYard() && teacher.insideHome(teacher.position()) && teacher.onGround()) {
                        if (scenario == Scenario.OLD_FIELD)
                            h.assertTrue(returnedViaEast, "The ordinary tutor reaches the courtyard through its open eastern wall");
                        h.assertValueEqual(teacher.getTutorAnchor(), GlobalPos.of(level.dimension(), home), "The original home anchor survives recovery");
                        close();
                        h.succeed();
                    }
                    return;
                }
                if (secondTrip) {
                    if (secondExit == null && !inAuthoredYard()) {
                        secondExit = teacher.blockPosition().subtract(local(0,0));
                        var saved = new CompoundTag();
                        teacher.addAdditionalSaveData(saved);
                        h.assertTrue(teacher.graduationJourney().away() && saved.getBoolean("JR_GraduationJourney"),
                                "The next booking must re-arm the live and persisted journey by the time she exits the courtyard at "
                                        + secondExit + "; away=" + teacher.graduationJourney().away()
                                        + ", savedAway=" + saved.getBoolean("JR_GraduationJourney"));
                    }
                    departedAgain |= GraduationJourney.departing(teacher);
                    if (z >= 64) {
                        boolean waiting = GraduationExam.shouldWaitAtGate(teacher);
                        h.assertTrue(departedAgain && secondExit != null && waiting,
                                "The same resident physically departs her restored courtyard on the second student's appointment; exit="
                                        + secondExit + ", position=" + teacher.position() + ", departed=" + departedAgain
                                        + ", waiting=" + waiting + ", dayTime=" + level.getDayTime() + ", booking=" + calendar.entry(secondOwner)
                                        + ", clockTravel=" + calendar.journeyShouldTravel(level.getDayTime())
                                        + ", planned=" + GraduationJourney.isVillageTutor(teacher) + ", ticking=" + level.isPositionEntityTicking(teacher.blockPosition())
                                        + ", calendarInstalled=" + (calendar == GraduationExamData.existing(level)));
                        JoblessReincarnation.LOGGER.info("G01 second departure from the fenced courtyard: first exterior cell {}, main road z={}",
                                secondExit, z);
                        close();
                        h.succeed();
                    }
                    return;
                }
                if (cancelled || (overnight != null && overnight.met)) returnedViaEast |= onEastOpening();
                if (overnight != null) {
                    overnight.observe();
                    return;
                }
                if (scenario == Scenario.STALL && !cancelled) observeObstacle(z, still);
                if (scenario == Scenario.BLOCKED_GATE && z >= 164 && !cleared) {
                    h.assertFalse(calendar.entry(owner).teacherArrived(), "The actual blocked gate has never counted as reached");
                    if (!sawDelay && GraduationJourney.delayed(teacher)) {
                        delayReader.moveTo(teacher.position().add(1.5, 0, 0));
                        level.addNewPlayer(delayReader);
                        NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(delayReader, InteractionHand.MAIN_HAND, teacher));
                        h.assertTrue(delayReader.heard("delayed") && GraduationExam.view(delayReader).stage() == GraduationView.Stage.DELAYED
                                        && calendar.entry(owner).stage() == GraduationExamData.Stage.BOOKED,
                                "The booked player gets the delayed journal and private reply at the blockage without meeting");
                        delayReader.moveTo(Vec3.atBottomCenterOf(home.east(2)));
                        sawDelay = true;
                    }
                    if (still && teacher.getNavigation().isDone()) {
                        h.assertTrue(GraduationJourney.departing(teacher), "Waiting to retry a blocked gate is still part of the outward trip");
                        if (++blockedWait == 560) {
                            h.assertTrue(sawDelay && GraduationJourney.delayed(teacher)
                                            && GraduationExam.view(delayReader).stage() == GraduationView.Stage.DELAYED,
                                    "A tutor who really set out and then made no progress for over 400 active ticks is delayed");
                            level.setBlock(gate.above(), Blocks.AIR.defaultBlockState(), 2);
                            cleared = true;
                            clearedAt = h.getTick();
                        }
                    }
                }
                if (cleared && !resumed && !still) {
                    long delay = h.getTick() - clearedAt;
                    h.assertTrue(delay >= 20 && delay <= 175,
                            "An inaccessible final leg backs off, then retries within the bounded interval: " + delay);
                    resumed = true;
                }
                if (resumed && !leftDelay && GraduationJourney.departing(teacher) && !GraduationJourney.delayed(teacher)) {
                    leftDelay = GraduationExam.view(delayReader).stage() == GraduationView.Stage.EN_ROUTE;
                }
                if (z >= 112 && !reloaded) {
                    if (scenario == Scenario.REANCHOR) {
                        h.assertTrue(teacher.reanchor(), "The same operation as /jr_tutor anchor succeeds on the road");
                        expectedHome = teacher.getTutorAnchor().pos();
                    }
                    if (scenario == Scenario.INVALID_LAYOUT) {
                        CompoundTag changed = BuenaVillageData.get(level).save(new CompoundTag(), level.registryAccess());
                        changed.getCompound("plan").putString("layout_hash", "unreadable-after-reload");
                        level.getDataStorage().set(BuenaVillageData.NAME, BuenaVillageData.load(changed, level.registryAccess()));
                        h.assertFalse(GraduationJourney.isVillageTutor(teacher), "A changed layout no longer permits an outbound trip");
                        level.setBlock(home, Blocks.CHEST.defaultBlockState(), 2);
                        cancelled = true;
                    }
                    reloadOnRoad();
                } else if (!cancelled && calendar.entry(owner).teacherArrived()) {
                    h.assertTrue(reloaded && passedWell && observedWalking, "The journal observed a real walk through the authored square");
                    h.assertFalse(GraduationJourney.departing(teacher), "The waiting teacher is no longer en route");
                    if (scenario == Scenario.STALL) h.assertTrue(stationary >= 15 && detoured, "The body stalled at the shrub and then took a different physical route");
                    if (scenario == Scenario.BLOCKED_GATE) h.assertTrue(resumed && leftDelay,
                            "Fresh progress clears the long-stall status on the road before she is recorded as waiting");
                    h.assertTrue(GraduationJourney.atGate(teacher), "She stands at the marked south end, including fractional support height");
                    if (waiting == 0) {
                        var listener = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "G01Contact"));
                        listener.moveTo(teacher.position().add(0.45, 0, 0));
                        level.addNewPlayer(listener);
                        try {
                            teacher.push(listener);
                            listener.push(teacher);
                            h.assertTrue(teacher.getDeltaMovement().horizontalDistanceSqr() > 0.0025, "Vanilla entity contact produces the reported impulse");
                            h.assertTrue(GraduationJourney.atGate(teacher), "The real listener and contact velocity do not invalidate the stopped teacher");
                        } finally { listener.discard(); }
                    }
                    if (++waiting == 20) {
                        h.assertTrue(calendar.cancel(owner, calendar.entry(owner).revision(), level.getDayTime()), "Cancellation releases the morning");
                        if (recovery != null) recovery.prepareReturn();
                        else if (scenario != Scenario.YARD) level.setBlock(expectedHome, Blocks.CHEST.defaultBlockState(), 2);
                        cancelled = true;
                    }
                } else if (cancelled && teacher.hasRestriction() && teacher.insideHome(teacher.position())) {
                    h.assertValueEqual(teacher.getRestrictCenter(), expectedHome, "The safe home radius is restored around the original anchor");
                    if (scenario == Scenario.YARD || scenario == Scenario.STALL || scenario == Scenario.BLOCKED_GATE) {
                        h.assertTrue(returnedViaEast && inAuthoredYard(),
                                "Coming within eight blocks on the exterior wheat field is not a completed return to the fenced yard");
                    }
                    h.assertTrue(level.getChunkSource().getChunkNow(absent.x, absent.z) == null, "Gate checks never loaded the distant chunk");
                    JoblessReincarnation.LOGGER.info("G01 village journey passed through the square to the gate and back in {} ticks", h.getTick());
                    if (scenario == Scenario.YARD) {
                        h.assertFalse(level.getBlockState(local(88,55).above()).getValue(FenceGateBlock.OPEN),
                                "The authored south gate is still closed before the second trip");
                        h.assertTrue(calendar.inviteOnce(secondOwner) && calendar.accept(secondOwner, calendar.entry(secondOwner).revision(), level.getDayTime()),
                                "The second student reserves the following morning");
                        secondTrip = true;
                        level.setDayTime(calendar.entry(secondOwner).day() * 24_000L - 2_000);
                        h.assertTrue(GraduationExam.shouldWaitAtGate(teacher), "The installed main-world calendar requests the next departure at 22000");
                        return;
                    }
                    close();
                    h.succeed();
                }
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void observeObstacle(int z, boolean still) {
            var path = teacher.getNavigation().getPath();
            if (shrub == null && z >= 120 && path != null && path.getNodeCount() - path.getNextNodeIndex() >= 4) {
                // The planner has already selected this ordinary flat cell. Azaleas can be classified
                // as walkable even though the collision box stops the live mob on the preceding block.
                shrub = path.getNodePos(path.getNextNodeIndex() + 2);
                level.setBlock(shrub, Blocks.FLOWERING_AZALEA.defaultBlockState(), 2);
            }
            if (shrub != null && Math.abs(teacher.getZ() - shrub.getZ() - 0.5) < 1.1) {
                if (still) stationary++;
                if (Math.abs(teacher.getX() - shrub.getX() - 0.5) > 0.8) detoured = true;
            }
        }

        void reloadOnRoad() {
            CompoundTag saved = new CompoundTag();
            h.assertTrue(teacher.save(saved), "The travelling resident can be saved");
            h.assertTrue(saved.getBoolean("JR_GraduationJourney"), "The active journey is already persisted before this entity unloads");
            teacher.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            waitingReload = true;
            h.runAfterDelay(2, () -> {
                try {
                    teacher = (RoxyTutorEntity)EntityType.loadEntityRecursive(saved, level, entity -> entity);
                    h.assertTrue(teacher != null && level.addFreshEntity(teacher), "The same resident rejoins from saved NBT");
                    h.assertTrue(teacher.position().distanceToSqr(previous) < 0.001, "Reload keeps her place on the road");
                    reloaded = true;
                    waitingReload = false;
                } catch (RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
            });
        }

        void close() {
            if (closed) return;
            closed = true;
            if (isolatedTravel) {
                var horse = ExcursionTravel.horse(level);
                GraduationExcursion.stopped(new ServerStoppedEvent(level.getServer()));
                ExcursionTravel.unload(level);
                if (horse != null && horse.getUUID().equals(plan.residentUuid("caravaggio"))) horse.discard();
                level.getDataStorage().set(ExcursionTravelData.NAME, oldTravel);
            }
            if (overnight != null) overnight.owner.discard();
            if (delayReader != null) delayReader.discard();
            if (teacher != null) teacher.discard();
            level.getDataStorage().set(BuenaVillageData.NAME, oldVillage);
            level.getDataStorage().set("jobless_graduation_exam", oldCalendar);
            level.setDayTime(oldTime);
        }
    }

    /** Additional courtyard cases use the same real template and world clock as the regular round trip. */
    private static final class CourtyardRecovery {
        final Road r;
        BlockPos trap;
        long trappedAt, releasedAt = -1;
        boolean ownedMove, sawLowerMove, reloadedDuringCooldown, unblocked, freshBooking, crossedSouth, shoved;

        CourtyardRecovery(Road r) { this.r = r; }

        boolean isIdleScenario() {
            return r.scenario != Scenario.SOUTH_RETURN && r.scenario != Scenario.TRAPPED_RETURN;
        }

        void prepareIdle() {
            BlockPos feet = switch (r.scenario) {
                case PORCH -> r.local(88,39).above();
                case WEST -> r.local(70,48).above();
                case BEHIND -> r.local(88,20).above();
                case TRAPPED_IDLE -> r.local(105,49).above();
                default -> throw new IllegalStateException("Unexpected ordinary recovery case");
            };
            r.teacher.moveTo(Vec3.atBottomCenterOf(feet));
            r.teacher.setOnGround(true);
            if (r.scenario == Scenario.PORCH) {
                r.h.assertTrue(r.level.getBlockState(feet.below()).is(Blocks.SPRUCE_PLANKS) && r.level.getBlockState(feet).isAir(),
                        "The teacher stands on the real house-front porch floor at village z39");
                r.h.assertFalse(r.teacher.graduationJourney().canUse(), "The porch does not start an outside-yard rescue");
            } else if (r.scenario == Scenario.WEST) {
                southGate(true);
            } else if (r.scenario == Scenario.TRAPPED_IDLE) {
                imprison(feet);
            }
            r.h.assertFalse(GraduationExam.shouldWaitAtGate(r.teacher), "An ordinary yard recovery begins with no appointment");
        }

        void prepareReturn() {
            for (int z = 48; z <= 50; z++) {
                for (int y = 1; y <= 3; y++)
                    r.level.setBlock(r.local(102,z).above(y), Blocks.OAK_PLANKS.defaultBlockState(), 2);
            }
            southGate(r.scenario == Scenario.SOUTH_RETURN);
            if (r.scenario == Scenario.TRAPPED_RETURN) imprison(r.gate);
        }

        void southGate(boolean open) {
            var pos = r.local(88,55).above();
            r.level.setBlock(pos, r.level.getBlockState(pos).setValue(FenceGateBlock.OPEN, open), 2);
        }

        void imprison(BlockPos centre) {
            trap = centre;
            trappedAt = r.h.getTick();
            // The three-block walls leave one body-sized cell. Opening a single face later allows a real escape.
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                for (int y = 0; y < 3; y++) r.level.setBlock(trap.offset(x,y,z), Blocks.STONE.defaultBlockState(), 2);
            }
            addLowerMoveGoal();
        }

        void addLowerMoveGoal() {
            // A real, lower-priority MOVE candidate proves the selector released its movement lock.
            // It stays passive, and cannot compete until after the blocked graduation goal has actually yielded.
            r.teacher.goalSelector.addGoal(99, new Goal() {
                { setFlags(EnumSet.of(Flag.MOVE)); }
                @Override public boolean canUse() { return releasedAt >= 0 && !unblocked && !freshBooking; }
            });
        }

        boolean runningJourney() {
            return r.teacher.goalSelector.getAvailableGoals().stream()
                    .anyMatch(goal -> goal.isRunning() && goal.getGoal() == r.teacher.graduationJourney());
        }

        void observe() {
            if (trap != null && !unblocked) {
                observeTrap();
                return;
            }
            if (freshBooking) {
                if (r.teacher.blockPosition().distManhattan(trap) >= 6 && GraduationJourney.departing(r.teacher)) succeed();
                return;
            }
            if (r.scenario == Scenario.PORCH) {
                r.h.assertTrue(r.inAuthoredYard() && !r.teacher.graduationJourney().away(),
                        "Returning from the porch stays in the yard and leaves ordinary movement in control");
            }
            if (r.teacher.getBlockX() == r.plan.originX + 88 && r.teacher.getBlockZ() == r.plan.originZ + 55) crossedSouth = true;
            if (r.scenario == Scenario.SOUTH_RETURN && crossedSouth && !shoved && r.inAuthoredYard()) {
                // Push her straight back through the open gate. The entity's real collision code resolves the move.
                double centreX = r.plan.originX + 88.5;
                r.teacher.move(MoverType.PLAYER, new Vec3(centreX - r.teacher.getX(), 0, 0));
                r.teacher.move(MoverType.PLAYER, new Vec3(0, 0, 2.35));
                r.h.assertTrue(r.teacher.getBlockZ() >= r.plan.originZ + 56,
                        "The returning tutor was actually pushed out through the open south gate: " + r.teacher.position());
                shoved = true;
                crossedSouth = false;
                r.previous = r.teacher.position();
                return;
            }
            if (r.inAuthoredYard() && r.teacher.hasRestriction() && !r.teacher.graduationJourney().away()
                    && r.teacher.onGround() && r.teacher.position().distanceToSqr(Vec3.atBottomCenterOf(r.home)) <= 64) {
                if (r.scenario == Scenario.SOUTH_RETURN)
                    r.h.assertTrue(shoved && crossedSouth, "The blocked east entrance forces an actual second crossing of the open south gate");
                if (r.scenario == Scenario.TRAPPED_RETURN)
                    r.h.assertTrue(crossedSouth && sawLowerMove, "The released teacher walks home through the reopened south gate");
                succeed();
            }
        }

        void observeTrap() {
            long tick = r.h.getTick();
            boolean running = runningJourney(), away = r.teacher.graduationJourney().away();
            if (freshBooking) {
                r.h.assertTrue(tick - releasedAt < 200, "The new appointment takes over before ordinary return cooldown expires");
                if (running && away) openTrap();
                return;
            }
            if (releasedAt < 0) {
                ownedMove |= running && away;
                r.h.assertFalse(r.inAuthoredYard(), "Giving up on an unreachable yard must not claim that the tutor got home");
                if (ownedMove && !running && !away && r.teacher.hasRestriction()) releasedAt = tick;
                r.h.assertTrue(tick - trappedAt < 1900, "A completely blocked return must give up the real MOVE goal in bounded time");
                return;
            }
            r.h.assertTrue(!running && !away && r.teacher.hasRestriction(),
                    "The failed recovery stays disarmed during cooldown, including after entity reload");
            sawLowerMove |= r.teacher.goalSelector.getAvailableGoals().stream().anyMatch(goal -> goal.isRunning()
                    && goal.getPriority() > 2 && goal.getGoal().getFlags().contains(Goal.Flag.MOVE));
            long sinceRelease = tick - releasedAt;
            if (r.scenario == Scenario.TRAPPED_IDLE && !reloadedDuringCooldown && sinceRelease >= 25) {
                reloadReleasedTeacher();
            } else if (r.scenario == Scenario.TRAPPED_IDLE && reloadedDuringCooldown && sinceRelease >= 100) {
                r.h.assertTrue(sawLowerMove, "The reloaded resident can actually run a lower-priority MOVE goal during cooldown");
                r.h.assertTrue(r.calendar.inviteOnce(r.secondOwner)
                                && r.calendar.accept(r.secondOwner, r.calendar.entry(r.secondOwner).revision(), r.level.getDayTime()),
                        "A real second student's reservation is available during ordinary recovery cooldown");
                r.level.setDayTime(r.calendar.entry(r.secondOwner).day() * 24_000L - 2_000);
                freshBooking = true;
            } else if (r.scenario == Scenario.TRAPPED_RETURN && sinceRelease >= 200) {
                r.h.assertTrue(sawLowerMove, "A lower priority MOVE candidate really ran instead of a per-tick graduation retry");
                southGate(true);
                openTrap();
            }
        }

        void reloadReleasedTeacher() {
            CompoundTag saved = new CompoundTag();
            r.h.assertTrue(r.teacher.save(saved) && !saved.getBoolean("JR_GraduationJourney"),
                    "A tutor saved after yielding is an ordinary, released resident");
            r.teacher.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            r.waitingReload = true;
            r.h.runAfterDelay(2, () -> {
                try {
                    r.teacher = (RoxyTutorEntity) EntityType.loadEntityRecursive(saved, r.level, entity -> entity);
                    r.h.assertTrue(r.teacher != null && r.level.addFreshEntity(r.teacher)
                                    && r.teacher.getUUID().equals(r.plan.residentUuid("roxy_tutor")),
                            "The same released village resident rejoins from entity NBT");
                    addLowerMoveGoal();
                    sawLowerMove = false;
                    reloadedDuringCooldown = true;
                    r.waitingReload = false;
                } catch (RuntimeException | Error failure) {
                    r.close();
                    throw failure;
                }
            });
        }

        void openTrap() {
            BlockPos door = freshBooking ? trap.south() : trap.north();
            for (int y = 0; y < 3; y++) r.level.setBlock(door.above(y), Blocks.AIR.defaultBlockState(), 2);
            unblocked = true;
        }

        void succeed() {
            r.h.assertValueEqual(r.teacher.getTutorAnchor(), GlobalPos.of(r.level.dimension(), r.home), "The original home anchor survives yard recovery");
            r.close();
            r.h.succeed();
        }

        void timeout() {
            if (r.closed) return;
            var pos = r.teacher.blockPosition().subtract(r.local(0,0));
            r.close();
            r.h.fail("The courtyard case timed out: " + r.scenario + ", village position=" + pos + ", releasedAt=" + releasedAt
                    + ", south=" + crossedSouth + ", shoved=" + shoved + ", lowerMove=" + sawLowerMove + ", cooldownReload=" + reloadedDuringCooldown);
        }
    }

    private static final class Overnight {
        final Road r;
        final long dawn;
        final Traveller owner;
        long spokeOnRoad = -1, spokeAtGate = -1;
        long earlyArrivalTime, meetingTime, returnTime;
        boolean met, waitedUntil2999, walkedBack;

        Overnight(Road r, long dawn) {
            this.r = r;
            this.dawn = dawn;
            owner = new Traveller(r.level, new GameProfile(r.owner, "G01Traveller"));
        }

        void start() {
            owner.moveTo(Vec3.atBottomCenterOf(r.home.east(2)));
            r.level.addNewPlayer(owner);
            owner.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
            owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            r.h.assertTrue(GraduationExam.shouldWaitAtGate(r.teacher) && !GraduationJourney.departing(r.teacher),
                    "At 22000 the appointment permits departure but the teacher has not yet taken a step");
        }

        void observe() {
            var t = r.teacher;
            var h = r.h;
            long time = r.level.getDayTime() - dawn;
            // Stand beside the unobstructed road beyond the yard; near the wall its fence post can
            // separate the mock listener from the teacher even while the centres are 1.5 blocks apart.
            if (spokeOnRoad < 0 && t.getBlockZ() - r.plan.originZ >= 65 && GraduationJourney.departing(t)) {
                h.assertTrue(time < 0, "She actually leaves the yard the night before");
                click();
                h.assertTrue(owner.heard("on_way") && owner.onWayChat == 1 && owner.onWayDialogue == 0
                                && t.isConversing() && t.getNavigation().isDone(),
                        "The native right click pauses movement and privately confirms she is on her way; teacher=" + t.position()
                                + ", sight=" + owner.hasLineOfSight(t) + ", privateReply=" + owner.lastGraduationLine
                                + ", stage=" + GraduationExam.view(owner).stage());
                spokeOnRoad = h.getTick();
            }
            if (spokeOnRoad >= 0 && h.getTick() - spokeOnRoad < RoxyTutorEntity.CONVERSATION_TICKS - 1) {
                h.assertTrue(t.isConversing() && t.getNavigation().isDone() && GraduationJourney.departing(t)
                                && !GraduationJourney.delayed(t) && GraduationExam.view(owner).stage() == GraduationView.Stage.EN_ROUTE,
                        "The roadside conversation remains en route throughout its forty-tick movement pause");
            }
            if (time < 0 && spokeAtGate < 0 && GraduationJourney.atGate(t)) {
                h.assertTrue(spokeOnRoad >= 0 && r.passedWell, "She resumed her real walk through the square");
                click();
                h.assertTrue(owner.heard("before_dawn") && !r.calendar.entry(r.owner).teacherArrived()
                                && r.calendar.entry(r.owner).stage() == GraduationExamData.Stage.BOOKED,
                        "The real early gate click gives a dawn reminder and preserves the booking");
                spokeAtGate = h.getTick();
                earlyArrivalTime = r.level.getDayTime();
            }
            if (time >= 0 && !met) {
                h.assertTrue(spokeAtGate >= 0, "The unteleported teacher reached the gate before morning; position=" + t.position());
                h.assertTrue(GraduationJourney.atGate(t), "The early arrival is still at the gate at dawn");
                if (h.getTick() - spokeAtGate < TutorInteractions.REPLY_INTERVAL_TICKS) return;
                click();
                h.assertTrue(owner.heard("met") && r.calendar.entry(r.owner).stage() == GraduationExamData.Stage.MET,
                        "The same private right click actually completes the appointment during the morning window");
                met = true;
                meetingTime = time;
                BlockPos southGate = r.local(88,55).above();
                r.level.setBlock(southGate, r.level.getBlockState(southGate).setValue(FenceGateBlock.OPEN, false), 2);
                // Enclose the original anchor and every tile in its +/-2 neighbourhood. There is
                // still safe, reachable ground inside the normal eight-block home radius outside.
                r.sealAnchor();
            }
            if (met && time <= 2999) {
                h.assertTrue(GraduationJourney.atGate(t) && GraduationExam.shouldWaitAtGate(t),
                        "After meeting, the live teacher stays at the gate throughout the rest of the window");
                if (time == 2999) waitedUntil2999 = true;
            }
            if (time >= 3000) {
                h.assertTrue(waitedUntil2999 && !GraduationExam.shouldWaitAtGate(t),
                        "The real departure cannot start before the window closes at 3000");
                if (!walkedBack && t.getZ() < r.gate.getZ() - 1 && t.getNavigation().isInProgress()) {
                    walkedBack = true;
                    returnTime = time;
                }
                if (walkedBack && t.hasRestriction() && t.insideHome(t.position())) {
                    h.assertValueEqual(t.getRestrictCenter(), r.home, "Her original home restriction is restored outside the sealed room");
                    h.assertTrue(r.returnedViaEast && r.inAuthoredYard(),
                            "With the anchor enclosed and the south gate shut, the teacher still returns inside the real yard");
                    h.assertTrue(Math.max(Math.abs(t.getBlockX() - r.home.getX()), Math.abs(t.getBlockZ() - r.home.getZ())) >= 4,
                            "The enclosed centre and its immediate neighbours were never needed for her return");
                    JoblessReincarnation.LOGGER.info("G01 overnight walk: arrived at {}, met at {}, observed return at {}, home at {}",
                            Math.floorMod(earlyArrivalTime, 24_000L), meetingTime, returnTime, time);
                    r.close();
                    h.succeed();
                }
            }
        }

        void click() {
            owner.moveTo(r.teacher.position().add(1.5, 0, 0));
            owner.lastGraduationLine = "";
            NeoForge.EVENT_BUS.post(new PlayerInteractEvent.EntityInteract(owner, InteractionHand.MAIN_HAND, r.teacher));
        }
    }

    private static final class Traveller extends FakePlayer {
        static final String ON_WAY = "message.jobless_reincarnation.graduation.on_way";
        int onWayChat, onWayDialogue;
        String lastGraduationLine = "";
        NpcDialoguePayload lastTalk;
        GraduationScenePayload firstLeading;
        Traveller(ServerLevel level, GameProfile profile) {
            super(level, profile);
            connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, PacketSendListener callback) { capture(packet); }
            };
        }
        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof GraduationScenePayload scene
                    && scene.phase() == GraduationScenePayload.Phase.LEADING && firstLeading == null) firstLeading = scene;
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof NpcDialoguePayload d) {
                if (DialogueChannelChecks.hasPage(d, ON_WAY)) onWayDialogue++;
                if (d.mode() != NpcDialoguePayload.Mode.TALK) return;
                lastTalk = d;
                for (var page : d.pages()) if (page.getContents() instanceof TranslatableContents text
                        && text.getKey().startsWith("message.jobless_reincarnation.graduation.")) lastGraduationLine = text.getKey();
            }
        }
        @Override public void sendSystemMessage(Component message) {
            if (DialogueChannelChecks.contains(message, ON_WAY)) onWayChat++;
            if (message.getContents() instanceof TranslatableContents text && text.getKey().startsWith("message.jobless_reincarnation.graduation.")) {
                lastGraduationLine = text.getKey();
            }
        }
        boolean heard(String suffix) { return lastGraduationLine.equals("message.jobless_reincarnation.graduation." + suffix); }
    }

    private GraduationJourneyGameTests() {}
}
