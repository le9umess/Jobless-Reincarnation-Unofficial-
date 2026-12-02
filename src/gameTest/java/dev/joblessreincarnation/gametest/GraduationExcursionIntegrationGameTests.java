package dev.joblessreincarnation.gametest;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.magic.CastingData;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.ManaEvents;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.network.GraduationAnswerPayload;
import dev.joblessreincarnation.network.GraduationRecallPayload;
import dev.joblessreincarnation.network.GraduationScenePayload;
import dev.joblessreincarnation.network.GraduationSkyPayload;
import dev.joblessreincarnation.network.GraduationStudentPayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.network.GraduationScenePayload.Phase;
import dev.joblessreincarnation.npc.CaravaggioEntity;
import dev.joblessreincarnation.npc.ExcursionTravel;
import dev.joblessreincarnation.npc.GraduationExam;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.GraduationExcursion;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.npc.IcicleCourse;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.npc.TutorInteractions;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

/** Native gate interaction, real horse pickup/pathfinding, and the server's complete timed performance. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationExcursionIntegrationGameTests {
    private static final int ROAD_TIMEOUT = 1600;
    private static final int SEARCH_BUDGET = 12_000;
    private static final int BUDGET_TIMEOUT = SEARCH_BUDGET + 500;

    private enum Scenario {
        COMPLETE, LOGOUT, SKIP_TO_NEXT_MORNING, DEATH_ON_HEAL, RESPAWN_ON_HEAL,
        LEAVE_RADIUS, CHANGE_DIMENSION, ROAD_DUSK, ROAD_ROLLBACK, ROAD_BUDGET,
        CONTACT_NUDGE, CONTACT_BLOCKED, CONTACT_WAIT, READY_DUSK, RETURNING_STUDENT, HORSE_MARK_BLOCKED,
        CLEVER_FULL_INVENTORY;

        boolean passesTrial() {
            return this == COMPLETE || this == CLEVER_FULL_INVENTORY;
        }

        boolean takesFullTrial() {
            return passesTrial() || this == HORSE_MARK_BLOCKED;
        }

        boolean testsRoadBoundary() {
            return switch (this) {
                case LEAVE_RADIUS, CHANGE_DIMENSION, ROAD_DUSK, ROAD_ROLLBACK, ROAD_BUDGET -> true;
                default -> false;
            };
        }
    }

    @GameTest(template = "graduation_road", batch = "graduationExcursionComplete", skyAccess = true, timeoutTicks = 8000)
    public static void gateToFieldHealingAndReturnUseTheSameTeacherHorseAndStudent(GameTestHelper h) {
        run(h, Scenario.COMPLETE);
    }

    @GameTest(template = "graduation_road", batch = "graduationCleverReturn", skyAccess = true, timeoutTicks = 8000)
    public static void aCleverGraduateWithAFullInventoryHearsTheFarewellAndKeepsTheGiftPending(GameTestHelper h) {
        run(h, Scenario.CLEVER_FULL_INVENTORY);
    }

    @GameTest(template = "graduation_road", batch = "graduationReturningStudentTrial", skyAccess = true, timeoutTicks = 8000)
    public static void aStudentFromTheDemonstrationSaveStartsTheirOwnTurnAndCanLeave(GameTestHelper h) {
        run(h, Scenario.RETURNING_STUDENT);
    }

    @GameTest(template = "graduation_road", batch = "graduationShelterHorseBlocked", skyAccess = true, timeoutTicks = 8000)
    public static void aBystanderOnTheShelteredHorsesMarkEndsTheTrialWithoutAPass(GameTestHelper h) {
        run(h, Scenario.HORSE_MARK_BLOCKED);
    }

    @GameTest(template = "graduation_road", batch = "graduationExcursionDisconnect", skyAccess = true, timeoutTicks = 8000)
    public static void logoutOnTheLastHealingBeatReturnsTheActorsWithoutAwardingCompletion(GameTestHelper h) {
        run(h, Scenario.LOGOUT);
    }

    @GameTest(template = "graduation_road", batch = "graduationExcursionDaySkip", skyAccess = true, timeoutTicks = 8000)
    public static void skippingToTheNextStudentsMorningStopsTheFirstStudentsRain(GameTestHelper h) {
        run(h, Scenario.SKIP_TO_NEXT_MORNING);
    }

    @GameTest(template = "graduation_road", batch = "graduationExcursionDeath", skyAccess = true, timeoutTicks = 8000)
    public static void deathOnTheExactFinalHealingTickWinsOverCompletion(GameTestHelper h) {
        run(h, Scenario.DEATH_ON_HEAL);
    }

    @GameTest(template = "graduation_road", batch = "graduationRoadRadius", skyAccess = true, timeoutTicks = ROAD_TIMEOUT)
    public static void walkingOutsideTheOwnerRadiusStopsTheActiveTrip(GameTestHelper h) {
        run(h, Scenario.LEAVE_RADIUS);
    }

    @GameTest(template = "graduation_road", batch = "graduationRoadDimension", skyAccess = true, timeoutTicks = ROAD_TIMEOUT)
    public static void changingDimensionEndsTheTripEvenIfTheOwnerComesRightBack(GameTestHelper h) {
        run(h, Scenario.CHANGE_DIMENSION);
    }

    @GameTest(template = "graduation_road", batch = "graduationRoadDusk", skyAccess = true, timeoutTicks = ROAD_TIMEOUT)
    public static void theSameTripCanWalkAt11999ButMustReturnAt12000(GameTestHelper h) {
        run(h, Scenario.ROAD_DUSK);
    }

    @GameTest(template = "graduation_road", batch = "graduationRoadRollback", skyAccess = true, timeoutTicks = ROAD_TIMEOUT)
    public static void rollingBackOneDaylightTickWithinTheBookedDayStopsTheTrip(GameTestHelper h) {
        run(h, Scenario.ROAD_ROLLBACK);
    }

    @GameTest(template = "graduation_road", batch = "graduationRoadBudget", skyAccess = true, timeoutTicks = BUDGET_TIMEOUT)
    public static void aStationarySunDoesNotExtendTheOutboundGameTickBudget(GameTestHelper h) {
        run(h, Scenario.ROAD_BUDGET);
    }

    @GameTest(template = "graduation_road", batch = "graduationImmediateRespawn", skyAccess = true, timeoutTicks = 8000)
    public static void anImmediatelyRespawnedOwnerCannotCollectTheOldFinalHealingBeat(GameTestHelper h) {
        run(h, Scenario.RESPAWN_ON_HEAL);
    }

    @GameTest(template = "graduation_road", batch = "graduationContactShove", skyAccess = true, timeoutTicks = 8000)
    public static void smallShovesAtTheKnotAndTheFinalHealWalkBackBeforeCreditingTheOwner(GameTestHelper h) {
        run(h, Scenario.CONTACT_NUDGE);
    }

    @GameTest(template = "graduation_road", batch = "graduationContactBlocked", skyAccess = true, timeoutTicks = 8000)
    public static void obstructedContactGetsABoundedRetryThenCanBeRebooked(GameTestHelper h) {
        run(h, Scenario.CONTACT_BLOCKED);
    }

    @GameTest(template = "graduation_road", batch = "graduationContactWait", skyAccess = true, timeoutTicks = 8000)
    public static void anOwnerMayWaitOverTwoHundredTicksDuringTheFinalApproachAndStillWatch(GameTestHelper h) {
        run(h, Scenario.CONTACT_WAIT);
    }

    @GameTest(template = "graduation_road", batch = "graduationAwaitingDusk", skyAccess = true, timeoutTicks = 8000)
    public static void anUnconfirmedDemonstrationTimesOutAndCanBeRebookedAtDusk(GameTestHelper h) {
        run(h, Scenario.READY_DUSK);
    }

    private static void run(GameTestHelper h, Scenario scenario) {
        Fixture f = new Fixture(h, scenario);
        try {
            f.start();
            int timeout = scenario == Scenario.ROAD_BUDGET ? BUDGET_TIMEOUT : scenario.testsRoadBoundary() ? ROAD_TIMEOUT : 8000;
            Runnable observe = () -> {
                if (f.closed) return;
                try { f.observe(); }
                catch (RuntimeException | Error failed) { f.close(); throw failed; }
            };
            // One sequence event avoids scheduling 12,500 separate callbacks for the budget case.
            if (scenario == Scenario.ROAD_BUDGET) h.startSequence().thenExecuteFor(timeout, observe);
            else h.onEachTick(observe);
            h.runAfterDelay(timeout - 50, () -> {
                if (f.closed) return;
                String state;
                try { state = f.state(); } finally { f.close(); }
                h.fail("Excursion did not finish: " + state);
            });
        } catch (RuntimeException | Error failed) {
            f.close();
            throw failed;
        }
    }

    private static final class Participant extends SwordLessonGameTests.Actor {
        static final String TRIP = "message.jobless_reincarnation.graduation.trip.";
        final Map<Phase, GraduationScenePayload> first = new EnumMap<>(Phase.class);
        final Map<String, Long> firstCue = new HashMap<>();
        final ArrayList<String> spoken = new ArrayList<>();
        record HudCue(long tick, NpcDialoguePayload packet) {}
        final ArrayList<HudCue> hud = new ArrayList<>();
        int closePackets;
        NpcDialoguePayload question;
        record Pose(Vec3 tutor, float yaw, Vec3 horse, boolean settled) {
            Vec3 facing() { return Vec3.directionFromRotation(0, yaw); }
        }
        final Map<Phase, Pose> poses = new EnumMap<>(Phase.class);
        final EmbeddedChannel channel;
        GraduationScenePayload last;
        GraduationSkyPayload sky;
        GraduationStudentPayload progress;

        Participant(GameTestHelper h, String name) {
            this(h, new GameProfile(UUID.randomUUID(), name));
        }

        Participant(GameTestHelper h, GameProfile profile) {
            super(h, profile);
            var previous = connection;
            Connection link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            connection = new ServerGamePacketListenerImpl(server, link, this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {
                    scene(packet);
                    previous.send(packet);
                }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    scene(packet);
                    previous.send(packet, listener);
                }
            };
        }

        private void scene(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket custom)) return;
            if (custom.payload() instanceof NpcDialoguePayload dialogue) {
                if (dialogue.mode() == NpcDialoguePayload.Mode.NARRATION) hud.add(new HudCue(serverLevel().getGameTime(), dialogue));
                if (dialogue.mode() == NpcDialoguePayload.Mode.CLOSE) closePackets++;
                if (dialogue.mode() == NpcDialoguePayload.Mode.TALK) question = dialogue;
                if (dialogue.mode() == NpcDialoguePayload.Mode.CLOSE && question != null
                        && question.sessionId().equals(dialogue.sessionId())) question = null;
                for (var page : dialogue.pages()) {
                    if (page.getContents() instanceof TranslatableContents t) {
                        spoken.add(t.getKey());
                        if (t.getKey().startsWith(TRIP)) firstCue.putIfAbsent(t.getKey().substring(TRIP.length()), serverLevel().getGameTime());
                    }
                }
            }
            if (custom.payload() instanceof GraduationSkyPayload distant) sky = distant;
            if (custom.payload() instanceof GraduationStudentPayload privateTick) progress = privateTick;
            if (!(custom.payload() instanceof GraduationScenePayload scene)) return;
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                GraduationScenePayload.STREAM_CODEC.encode(buf, scene);
                last = GraduationScenePayload.STREAM_CODEC.decode(buf);
                first.putIfAbsent(last.phase(), last);
                if (!poses.containsKey(last.phase()) && serverLevel().getEntity(last.tutorUuid()) instanceof RoxyTutorEntity t
                        && serverLevel().getEntity(last.horseUuid()) instanceof CaravaggioEntity h) {
                    poses.put(last.phase(), new Pose(t.position(),t.yBodyRot,h.position(),t.onGround() && h.onGround()
                            && t.getNavigation().isDone() && h.getNavigation().isDone()));
                }
            } finally { buf.release(); }
        }

        void tickStaffInput() {
            // The fixture supplies positions in place of movement packets from a real client.
            if (isUsingItem()) updateUsingItem(getUseItem());
            getCooldowns().tick();
            ManaEvents.onPlayerTick(new PlayerTickEvent.Post(this));
        }

        void click(RoxyTutorEntity teacher) {
            connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(teacher, false, InteractionHand.MAIN_HAND, new Vec3(0, 1, 0)));
        }

        void choose(int index) {
            if (question == null || index >= question.choices().size()) throw new AssertionError("Expected an offered conversation choice");
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                    new NpcDialogueChoicePayload(question.sessionId(), question.revision(), index)));
        }

        @Override public void close() {
            if (closed) return;
            try { super.close(); } finally { channel.finishAndReleaseAll(); }
        }

        boolean heard(String suffix) {
            return heardKey(TRIP + suffix);
        }

        long cueCount(String suffix) {
            return spoken.stream().filter((TRIP + suffix)::equals).count();
        }

        long hudCount(String suffix) {
            return hud.stream().filter(cue -> DialogueChannelChecks.hasPage(cue.packet(), TRIP + suffix)).count();
        }

        long chatCount(String suffix) {
            return DialogueChannelChecks.chatCount(messages, TRIP + suffix);
        }

        boolean heardKey(String key) {
            return spoken.contains(key);
        }
    }

    /** Swap only this batch's four world records, preserving both cached and still-unread disk records. */
    private static final class WorldRecords {
        static final String[] NAMES = {BuenaVillageData.NAME, "jobless_graduation_exam", "jobless_excursion_travel", "jobless_graduation_field"};
        final Map<String, SavedData> cache;
        final Map<String, SavedData> previous = new HashMap<>();
        final Map<String, byte[]> originalFiles = new HashMap<>();
        final Path dataDirectory;

        @SuppressWarnings("unchecked")
        WorldRecords(ServerLevel world) {
            if (!(world.getServer() instanceof GameTestServer))
                throw new IllegalStateException("World record substitution requires the disposable GameTest server");
            dataDirectory = world.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().resolve("data");
            try {
                var field = DimensionDataStorage.class.getDeclaredField("cache");
                field.setAccessible(true);
                cache = (Map<String, SavedData>) field.get(world.getDataStorage());
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Unexpected world storage cache", failure);
            }
            for (String name : NAMES) {
                if (cache.containsKey(name)) previous.put(name, cache.get(name));
                try {
                    Path path = dataDirectory.resolve(name + ".dat");
                    if (Files.exists(path)) originalFiles.put(name, Files.readAllBytes(path));
                } catch (IOException failure) { throw new UncheckedIOException(failure); }
            }
            for (String name : NAMES) world.getDataStorage().set(name, null);
        }

        void restore() {
            for (String name : NAMES) {
                if (previous.containsKey(name)) cache.put(name, previous.get(name));
                else cache.remove(name);
            }
            // Long-running and intentionally failing controls can cross the vanilla autosave interval.
            // Restore existing evidence byte-for-byte; delete only a test-created file absent on entry.
            try {
                for (String name : NAMES) {
                    var path = dataDirectory.resolve(name + ".dat");
                    var original = originalFiles.get(name);
                    if (original == null) Files.deleteIfExists(path);
                    else if (!Files.exists(path) || !Arrays.equals(Files.readAllBytes(path), original)) Files.write(path, original);
                }
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
        }
    }

    private static final class Fixture {
        final GameTestHelper h;
        final ServerLevel world;
        final Scenario scenario;
        final BlockPos gate, tree;
        final long originalTime;
        Participant owner, witness;
        RoxyTutorEntity teacher;
        CaravaggioEntity horse;
        GraduationExamData calendar;
        WorldRecords records;
        FinalBeatDeath finalBeat;
        UUID session;
        float horseHealth;
        Vec3 pasture;
        boolean met, started, joinedRain, changedClock, verifiedShow, closed;
        boolean checkedFollow, usedStaff, observedPass;
        boolean earlyReadyClick, checkedOtherClicks;
        long readyClickAt = -1;
        long roadControlAt = -1, roadEdgeAt = -1, roadControlDayTime;
        Boolean previousDaylightCycle;
        ServerPlayer respawnedOwner;
        SwordLessonGameTests.Fixture respawnFiles;
        long clockChangeAt;
        Vec3 previousTeacher, previousHorse;
        Vec3 occupiedHorseMark;
        long horseBlockedAt;
        final ContactTrial contact;

        Fixture(GameTestHelper h, Scenario scenario) {
            this.h = h;
            world = h.getLevel();
            this.scenario = scenario;
            originalTime = world.getDayTime();
            gate = h.absolutePos(new BlockPos(19, 1, 15));
            tree = gate.south(82);
            contact = switch (scenario) {
                case CONTACT_NUDGE, CONTACT_BLOCKED, CONTACT_WAIT -> new ContactTrial(this);
                default -> null;
            };
        }

        void start() {
            records = new WorldRecords(world);
            ExcursionTravel.unload(world);
            h.assertFalse(GraduationExcursion.occupiesTeacher(world), "The isolated scene batch begins with no active excursion");
            // The test structure spans 42 by 161 blocks. The first natural tree and its entire meadow lie inside it.
            for (int x = -17; x <= 17; x++) for (int z = -8; z <= 104; z++)
                world.setBlock(gate.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            for (int y = 0; y < 4; y++) world.setBlock(tree.above(y), Blocks.OAK_LOG.defaultBlockState(), 2);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                world.setBlock(tree.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true), 2);
            var layout = BuenaVillageLayout.load(world.getServer().getResourceManager(), world.getStructureManager());
            var plan = BuenaVillagePlan.assess(803, gate.getX()-88, gate.getZ()-175, BlockPos.ZERO, layout,
                    (x,z) -> new BuenaVillagePlan.Column(gate.getY()-1, true), world.getMinBuildHeight(), world.getMaxBuildHeight());
            h.assertTrue(plan != null && plan.height(88,175) == gate.getY()-1, "The gate uses the actual saved plan's elevation");
            var village = BuenaVillageData.fresh(world);
            village.reserve(plan, 1, 0);
            village.residentSeen(plan.id, "roxy_tutor", plan.residentUuid("roxy_tutor"));
            world.setDayTime(6000);
            teacher = ModContent.ROXY_TUTOR.get().create(world);
            teacher.setUUID(plan.residentUuid("roxy_tutor"));
            teacher.moveTo(Vec3.atBottomCenterOf(gate));
            teacher.setOnGround(true);
            h.assertTrue(world.addFreshEntity(teacher), "Real planned Roxy admitted with a legal permanent anchor");
            owner = new Participant(h, "G01TripStudent");
            witness = new Participant(h, "G01TripWitness");
            if (scenario == Scenario.RESPAWN_ON_HEAL) {
                // Native respawn registers a real replacement in PlayerList, whose removal saves these files.
                respawnFiles = new SwordLessonGameTests.Fixture(h);
                String id = owner.getUUID().toString();
                respawnFiles.freshFile(LevelResource.PLAYER_DATA_DIR, id + ".dat");
                respawnFiles.freshFile(LevelResource.PLAYER_DATA_DIR, id + ".dat_old");
                respawnFiles.freshFile(LevelResource.PLAYER_STATS_DIR, id + ".json");
                respawnFiles.freshFile(LevelResource.PLAYER_ADVANCEMENTS_DIR, id + ".json");
            }
            owner.connect();
            witness.connect();
            if (scenario == Scenario.DEATH_ON_HEAL) {
                finalBeat = new FinalBeatDeath(this);
                NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ServerTickEvent.Post.class, finalBeat);
            }
            owner.setPos(teacher.position().add(0,0,-2));
            witness.setPos(teacher.position().add(2,0,0));
            owner.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4,6));
            owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            if (scenario == Scenario.CLEVER_FULL_INVENTORY) {
                owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.FIRE_BALL.id());
                owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.AIR_BURST.id());
            }
            owner.setData(ModAttachments.MANA, ManaData.full(100));
            owner.click(teacher);
            var invite = GraduationExam.view(owner);
            h.assertTrue(invite.stage() == GraduationView.Stage.INVITED, "The real teacher handed the owner the private invitation");
            GraduationExam.answer(owner, new GraduationAnswerPayload(GraduationAnswerPayload.Action.ACCEPT, invite.revision()));
            calendar = GraduationExamData.get(world);
            h.assertTrue(calendar.entry(owner.getUUID()).day() == 1, "The real answer handler books tomorrow");
            if (scenario == Scenario.RETURNING_STUDENT) {
                // The pre-trial version persisted this milestone and returned the original horse and teacher.
                long firstMorning = 24_500;
                UUID who = owner.getUUID();
                world.setDayTime(firstMorning);
                calendar.markTeacherArrived(who, firstMorning);
                h.assertTrue(calendar.meet(who, firstMorning, true), "The returning student met the teacher on day one");
                long oldTrip = calendar.consumeDeparture(who, firstMorning);
                h.assertTrue(calendar.finishDemonstration(who, oldTrip), "Credit the historical demonstration");
                calendar.endDeparture(who, oldTrip);
                var oldNotes = GraduationExam.view(owner);
                GraduationExam.answer(owner, new GraduationAnswerPayload(GraduationAnswerPayload.Action.REBOOK, oldNotes.revision()));
                h.assertTrue(calendar.scheduledEntry(who).day() == 2, "Course Notes can reserve a new morning after the old ending");
            }
            if (scenario == Scenario.SKIP_TO_NEXT_MORNING) {
                witness.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4,6));
                witness.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
                witness.click(teacher);
                GraduationExam.answer(witness, new GraduationAnswerPayload(GraduationAnswerPayload.Action.ACCEPT,
                        GraduationExam.view(witness).revision()));
                h.assertTrue(calendar.scheduledEntry(witness.getUUID()).day() == 2, "A second qualified observer already owns the following morning");
            }
            world.setDayTime((scenario == Scenario.RETURNING_STUDENT ? 48_000 : 24_000) + 2930);
            ExcursionTravel.availableHorse(world);
            horse = ExcursionTravel.horse(world);
            BlockPos grass = gate.offset(-3, 0, -1);
            h.assertTrue(horse != null && horse.getUUID().equals(plan.residentUuid("caravaggio")),
                    "Caravaggio is the actual registered pasture horse; grass=" + world.getBlockState(grass.below())
                            + ", sky=" + world.canSeeSky(grass) + ", ticking=" + world.isPositionEntityTicking(grass));
            horseHealth = horse.getHealth();
            pasture = horse.position();
        }

        void observe() {
            long tick = h.getTick();
            if (!met && tick >= 22) {
                witness.click(teacher);
                owner.click(teacher);
                owner.click(teacher);
                h.assertTrue(GraduationExam.canDepart(owner, teacher) && !GraduationExam.canDepart(witness, teacher)
                                && !GraduationExcursion.occupiesTeacher(world),
                        "The native meeting grants only the owner's right and even the repeated click does not launch it");
                met = true;
            }
            if (met && !started && tick >= 45) {
                owner.click(teacher);
                h.assertTrue(!GraduationExcursion.occupiesTeacher(world), "Opening the departure choices keeps the party at the gate");
                owner.choose(0);
                session = ExcursionTravel.sessionId(world);
                h.assertTrue(session != null && owner.heard("depart") && !GraduationExam.canDepart(owner, teacher),
                        "Choosing departure starts the owner's excursion and consumes exactly one right");
                witness.click(teacher);
                h.assertTrue(witness.heard("busy") && !witness.heard("depart"), "The nearby learner gets the private busy reply only");
                started = true;
                previousTeacher = teacher.position();
                previousHorse = horse.position();
            }
            if (!started) return;
            h.assertTrue(previousTeacher.distanceToSqr(teacher.position()) < 2.25 && previousHorse.distanceToSqr(horse.position()) < 2.25,
                    "Teacher and horse traverse the loaded road without teleporting");
            previousTeacher = teacher.position();
            previousHorse = horse.position();
            GraduationScenePayload now = owner.last;
            if (!owner.closed && owner.isAlive() && roadControlAt < 0
                    && !(usedStaff && now != null && now.phase() == Phase.STUDENT_TURN)) {
                owner.setPos(teacher.position().add(-3, 0, 0));
            }
            if (occupiedHorseMark != null) {
                observeOccupiedHorseMark(now);
                return;
            }
            var leading = owner.first.get(Phase.LEADING);
            if (!checkedFollow && leading != null && world.getGameTime() - leading.phaseStart() >= TutorInteractions.REPLY_INTERVAL_TICKS) {
                h.assertTrue(now.phase() == Phase.LEADING && session.equals(now.session()),
                        "The candidate asks again on the same outbound trip after the normal reply cooldown");
                owner.setPos(teacher.position().add(-2, 0, 0));
                owner.click(teacher);
                h.assertTrue(owner.heard("owner_follow") && !owner.heard("busy") && !witness.heard("owner_follow"),
                        "Only the exam candidate gets the current instruction on the repeat click");
                checkedFollow = true;
            }
            if (scenario.testsRoadBoundary()) {
                if (checkedFollow) observeRoadBoundary(leading);
                return;
            }
            if (now != null && now.phase() == Phase.AWAITING_READY) checkReadiness(now);
            if (scenario == Scenario.RETURNING_STUDENT) {
                if (roadControlAt < 0) h.assertFalse(ExcursionTravel.returning(world),
                        "A returning student was sent home before the private turn. Last cue: " + owner.spoken.getLast());
                if (roadControlAt < 0 && owner.progress != null && owner.progress.phase() == GraduationStudentPayload.Phase.READY) {
                    h.assertTrue(owner.first.containsKey(Phase.SHELTER) && !owner.first.containsKey(Phase.CHANT)
                                    && !owner.first.containsKey(Phase.RAIN) && !owner.first.containsKey(Phase.HEALING)
                                    && owner.heardKey("message.jobless_reincarnation.graduation.exam.rebook_direct")
                                    && witness.progress == null,
                            "The returning student gets a sheltered private turn straight after tying up the horse");
                    owner.setPos(now.centre().add(51, 0, 0));
                    roadControlAt = world.getGameTime();
                } else if (roadControlAt >= 0 && ExcursionTravel.returning(world)) {
                    h.assertTrue(!calendar.passed(owner.getUUID()) && calendar.canRebook(owner.getUUID(), world.getDayTime())
                                    && owner.progress.phase() == GraduationStudentPayload.Phase.END,
                            "Leaving closes private input and preserves the original demonstration and the right to rebook");
                    close();
                    h.succeed();
                }
                return;
            }
            if (scenario == Scenario.READY_DUSK) {
                if (ExcursionTravel.returning(world)) {
                    h.assertTrue(readyClickAt >= 0 && !owner.first.containsKey(Phase.CHANT) && !calendar.demonstrationSeen(owner.getUUID())
                                    && calendar.canRebook(owner.getUUID(), world.getDayTime()) && owner.heard("aborted"),
                            "Even a last-moment ready click cannot open the show at dusk; the owner keeps rebooking");
                    close();
                    h.succeed();
                }
                return;
            }
            if (contact != null) {
                contact.observe(now);
                return;
            }
            if (!verifiedShow && now != null && now.phase().tethered()) {
                h.assertTrue(session.equals(now.session()) && teacher.getUUID().equals(now.tutorUuid()) && horse.getUUID().equals(now.horseUuid()),
                        "The presentation references the exact original teacher and living horse");
                double radius = Math.hypot(now.centre().x - gate.getX() - .5, now.centre().z - gate.getZ() - .5);
                h.assertTrue(now.tree() != null && now.tree().strikeBlock().equals(tree.above(2)) && radius >= 80 && radius <= 200,
                        "The selected meadow centre is within the search band and the strike is on the actual fixture tree");
                var tie = owner.poses.get(Phase.TETHERED);
                var faceCentre = Vec3.atBottomCenterOf(tree).relative(now.tree().strikeFace(), .505);
                var towardFace = faceCentre.subtract(tie.tutor()).multiply(1, 0, 1).normalize();
                h.assertTrue(tie.settled() && tie.facing().dot(towardFace) > .9999,
                        "The settled teacher faces the centre of the trunk face independently of the knot offset");
                // Actual left-palm reference points from the author's 60 fps tether clip, in skeleton pixels.
                checkPalm(tie, now.tree().tiePoint(), 27, -2.864856, 15.794004, -7.014310);
                checkPalm(tie, now.tree().tiePoint(), 40, -2.108670, 16.952122, -7.481696);
                checkPalm(tie, now.tree().tiePoint(), 52, -2.447908, 15.748447, -6.537218);
                if (owner.first.containsKey(Phase.CHANT)) {
                    var show = owner.poses.get(Phase.CHANT);
                    var towardsTree = tree.getCenter().subtract(show.tutor()).multiply(1,0,1).normalize();
                    h.assertTrue(show.settled() && show.tutor().subtract(tie.tutor()).horizontalDistance() >= 2.7
                                    && show.facing().dot(towardsTree) > .96
                                    && owner.first.get(Phase.CHANT).phaseStart() - owner.first.get(Phase.TETHERED).phaseStart() > 30,
                            "After tying once, Roxy really walks clear of the tree and faces the scene before the chant clock starts: " + show);
                }
                h.assertTrue(horse.isAlive() && horse.getHealth() == horseHealth && !world.getBlockState(tree).isAir(),
                        "Lightning is a presentation: both the live horse and the natural tree survive");
            }
            var rain = owner.first.get(Phase.RAIN);
            if (rain != null && !joinedRain && world.getGameTime() - rain.phaseStart() >= 30) {
                owner.click(teacher);
                h.assertTrue(owner.heard("owner_watch") && !witness.heard("owner_watch"),
                        "Only the candidate gets the private demonstration reminder");
                var vicinity = new net.minecraft.world.phys.AABB(tree).inflate(12);
                h.assertTrue(world.getEntitiesOfClass(net.minecraft.world.entity.decoration.LeashFenceKnotEntity.class, vicinity).isEmpty()
                                && world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, vicinity,
                                    item -> item.getItem().is(net.minecraft.world.item.Items.LEAD)).isEmpty(),
                        "The scene creates neither a persistent leash knot nor collectible leads");
                h.assertTrue(witness.sky != null && witness.sky.session().equals(rain.session())
                                && witness.sky.phase() == GraduationSkyPayload.SkyPhase.RAIN
                                && witness.sky.phaseStart() == rain.phaseStart() && witness.sky.centre().equals(rain.centre())
                                && !witness.first.containsKey(Phase.RAIN),
                        "Before entering the near field, the village bystander receives just the storm on the same clock");
                witness.setPos(Vec3.atBottomCenterOf(tree).add(-6, 0, 0));
                h.assertFalse(witness.first.containsKey(Phase.CHANT), "At the village the bystander did not receive the distant chant");
                joinedRain = true;
            }
            if (!changedClock && rain != null && world.getGameTime() - rain.phaseStart() >= 60) {
                if (scenario.takesFullTrial()) world.setDayTime(24_000 + 12_000);
                if (scenario == Scenario.SKIP_TO_NEXT_MORNING) world.setDayTime(48_000 + 500);
                clockChangeAt = world.getGameTime();
                changedClock = true;
            }
            if (scenario == Scenario.SKIP_TO_NEXT_MORNING && changedClock && !verifiedShow && world.getGameTime()-clockChangeAt >= 2) {
                h.assertTrue(ExcursionTravel.returning(world), "An already-playing scene must release the next student's morning immediately");
            }
            if (scenario == Scenario.SKIP_TO_NEXT_MORNING && changedClock && !verifiedShow && ExcursionTravel.returning(world)) {
                var ownAppointment = calendar.scheduledEntry(witness.getUUID());
                h.assertTrue(!owner.first.containsKey(Phase.RESCUE) && !calendar.demonstrationSeen(owner.getUUID())
                                && !calendar.demonstrationSeen(witness.getUUID()) && !ownAppointment.teacherArrived()
                                && ownAppointment.stage() == GraduationExamData.Stage.BOOKED && ownAppointment.day() == 2,
                        "Jumping from the first student's rain into the next booked morning stops the show without releasing or blaming the second student");
                var witnessView = GraduationExam.view(witness);
                h.assertTrue(witnessView.stage() == GraduationView.Stage.BOOKED && witnessView.teacherReturning(),
                        "The next student still has a cancellable personal booking while the teacher returns");
                var retry = GraduationExam.view(owner);
                h.assertTrue(retry.stage() == GraduationView.Stage.MET_REBOOK && retry.teacherReturning(),
                        "An interrupted owner can reserve a future slot from the returning-teacher journal");
                GraduationExam.answer(owner, new GraduationAnswerPayload(GraduationAnswerPayload.Action.REBOOK, retry.revision()));
                h.assertTrue(calendar.scheduledEntry(owner.getUUID()).day() == 3 && calendar.scheduledEntry(witness.getUUID()).day() == 2,
                        "Rebooking during return keeps both students' independent dates");
                verifiedShow = true;
            }
            var heal = owner.first.get(Phase.HEALING);
            if (heal != null && !verifiedShow) {
                var chant = owner.first.get(Phase.CHANT);
                var rescue = owner.first.get(Phase.RESCUE);
                var lateRain = witness.first.get(Phase.RAIN);
                var alarm = owner.poses.get(Phase.RESCUE);
                var kneel = owner.poses.get(Phase.HEALING);
                var toHorse = kneel.horse().subtract(kneel.tutor()).multiply(1,0,1);
                h.assertTrue(kneel.settled() && kneel.tutor().subtract(alarm.tutor()).horizontalDistance() >= 1.8
                                && toHorse.length() >= .99 && toHorse.length() <= 1.15 && Math.abs(kneel.tutor().y - kneel.horse().y) < .35
                                && kneel.facing().dot(toHorse.normalize()) > .98,
                        "After the alarm she really crosses the meadow to kneel facing the living horse's near flank: start="
                                + alarm + ", heal=" + kneel);
                h.assertTrue(chant != null && rain != null && rescue != null && lateRain != null && world.getDayTime() >= 27_000,
                        "The field trip continues after the morning cutoff and reaches the rescue and healing stages");
                h.assertTrue(readyClickAt == chant.phaseStart() && rain.phaseStart()-chant.phaseStart() == GraduationScenePayload.CHANT_TICKS
                                && rescue.phaseStart()-rain.phaseStart() == GraduationScenePayload.RAIN_TICKS
                                && heal.phaseStart()-rescue.phaseStart() >= GraduationScenePayload.APPROACH_TICKS,
                        "The actual server phase clock supplies the full chant and rain durations");
                h.assertTrue(session.equals(lateRain.session()) && lateRain.phaseStart() == rain.phaseStart()
                                && !witness.heard("explain") && !witness.heard("alarm") && owner.heard("alarm") && owner.heard("heal"),
                        "A late witness receives the same current rain phase, with all exam dialogue still private");
                long elapsed = world.getGameTime() - heal.phaseStart();
                int healTicks = GraduationScenePayload.HEAL_TICKS;
                if (elapsed < healTicks) h.assertFalse(calendar.demonstrationSeen(owner.getUUID()), "Beginning to heal cannot complete the demonstration");
                if (scenario == Scenario.LOGOUT && elapsed == healTicks - 1) {
                    owner.close();
                    h.assertTrue(ExcursionTravel.returning(world) && !calendar.demonstrationSeen(owner.getUUID()),
                            "Logging out one tick before healing finishes begins return without granting completion");
                    verifiedShow = true;
                } else if (scenario == Scenario.DEATH_ON_HEAL && finalBeat.at >= 0 && ExcursionTravel.returning(world)) {
                    h.assertTrue(finalBeat.at == heal.phaseStart() + healTicks && !owner.isAlive()
                                    && !calendar.demonstrationSeen(owner.getUUID()) && !owner.heard("secret"),
                            "When death and the final heal are due on the same server tick, completion is not recorded");
                    verifiedShow = true;
                } else if (scenario == Scenario.RESPAWN_ON_HEAL) {
                    if (elapsed == healTicks && respawnedOwner == null) respawnOnFinalBeat();
                    if (elapsed == healTicks + 1) {
                        h.assertTrue(respawnedOwner != null && world.getEntity(owner.getUUID()) == respawnedOwner
                                        && respawnedOwner.isAlive() && session.equals(ExcursionTravel.sessionId(world))
                                        && ExcursionTravel.returning(world) && !owner.heard("secret")
                                        && !calendar.demonstrationSeen(respawnedOwner.getUUID())
                                        && calendar.canRebook(respawnedOwner.getUUID(), world.getDayTime()),
                                "The final healing tick ran with a living replacement nearby and awarded no demonstration");
                        verifiedShow = true;
                    }
                } else if (scenario.takesFullTrial() && calendar.demonstrationSeen(owner.getUUID())) {
                    var journal = GraduationExam.view(owner);
                    h.assertTrue(journal.stage() == GraduationView.Stage.EXAMINING && !journal.teacherReturning()
                                    && !calendar.passed(owner.getUUID()),
                            "Seeing the demonstration hands the field to its owner without graduating or returning early");
                    h.assertTrue(changedClock && world.getDayTime() >= 36_000 && elapsed >= healTicks
                                    && world.getGameTime()-chant.phaseStart() >= GraduationScenePayload.CHANT_TICKS
                                        + GraduationScenePayload.RAIN_TICKS + GraduationScenePayload.RESCUE_TICKS && owner.heard("secret")
                                    && !witness.heard("secret") && owner.getData(ModAttachments.MANA).mana() == 100,
                            "Only the present owner is credited on the final healing beat, with no mana cost");
                    verifiedShow = true;
                }
            }
            if (scenario.takesFullTrial() && owner.progress != null && !usedStaff
                    && owner.progress.phase() == GraduationStudentPayload.Phase.READY) {
                usedStaff = true;
                h.assertTrue(witness.progress == null && owner.progress.trialSlot() >= 0,
                        "Only the actual examinee receives the borrowed recall slot");
                // Visit the raised, walk-through dome and ask for a hint beside the tutor.
                // The endurance student can keep channeling here, clear of both actual body marks.
                Vec3 base = Vec3.atBottomCenterOf(now.studentField().shelter().ground().above());
                Vec3 side = teacher.position().subtract(base).multiply(1,0,1).normalize();
                owner.setPos(teacher.position().add(-1.6*side.z,0,1.6*side.x));
                h.assertTrue(owner.position().subtract(base).horizontalDistanceSqr() < 9
                                && !owner.getBoundingBox().intersects(teacher.getBoundingBox())
                                && !owner.getBoundingBox().intersects(horse.getBoundingBox()),
                        "The examinee is inside the visual rim and clear of the two actors");
                owner.click(teacher);
                owner.choose(1);
                h.assertTrue(owner.heardKey("message.jobless_reincarnation.graduation.exam.hint1")
                                && !witness.heardKey("message.jobless_reincarnation.graduation.exam.hint1"),
                        "The examinee can speak to the sheltered teacher privately");
                owner.choose(NpcDialogueChoicePayload.CLOSE);
                if (scenario == Scenario.HORSE_MARK_BLOCKED) {
                    occupiedHorseMark = Vec3.atBottomCenterOf(horse.blockPosition());
                    horseBlockedAt = world.getGameTime();
                    witness.setPos(occupiedHorseMark);
                    h.assertTrue(witness.getBoundingBox().intersects(horse.getBoundingBox())
                                    && !witness.getBoundingBox().intersects(teacher.getBoundingBox()),
                            "The bystander occupies the settled horse's foot position and leaves the teacher clear");
                }
                owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
                owner.gameMode.useItem(owner, world, owner.getMainHandItem(), InteractionHand.MAIN_HAND);
            }
            if (scenario == Scenario.CLEVER_FULL_INVENTORY && usedStaff && now.phase() == Phase.STUDENT_TURN)
                castCombination(now);
            if (scenario.passesTrial() && !observedPass && calendar.passed(owner.getUUID())) {
                observedPass = true;
                h.assertTrue(usedStaff && calendar.giftPending(owner.getUUID()) && witness.progress == null,
                        "The student's casting qualifies them and records the private gift entitlement");
                if (scenario == Scenario.COMPLETE) {
                    h.assertValueEqual(owner.getData(ModAttachments.MANA).mana(), 10, "1,000 held ticks leave ten mana");
                } else {
                    var inventory = owner.getInventory();
                    for (int slot = 0; slot < inventory.items.size(); slot++)
                        if (inventory.getItem(slot).isEmpty()) inventory.setItem(slot, Items.STONE.getDefaultInstance());
                }
            }
            if (verifiedShow && !GraduationExcursion.occupiesTeacher(world)) {
                var publicReturn = witness.first.get(Phase.RETURNING);
                h.assertTrue(publicReturn != null && session.equals(publicReturn.session())
                                && (publicReturn.tree() != null) == scenario.passesTrial(),
                        "Only a passed trial keeps its tree on the public return snapshot");
                checkReturnDialogue(publicReturn);
                h.assertTrue(world.getEntity(teacher.getUUID()) == teacher && world.getEntity(horse.getUUID()) == horse
                                && teacher.position().distanceToSqr(Vec3.atBottomCenterOf(gate)) <= 64
                                && horse.position().distanceToSqr(pasture) < 36 && horse.leaderId() < 0,
                        "The same teacher and released horse return to the village before the next lesson");
                h.assertTrue(!calendar.demonstrationSeen(witness.getUUID())
                                && calendar.demonstrationSeen(owner.getUUID()) == scenario.takesFullTrial(),
                        "The participant's durable result survives return, with no bystander progression");
                if (scenario == Scenario.LOGOUT || scenario == Scenario.DEATH_ON_HEAL) {
                    GameProfile identity = owner.getGameProfile();
                    owner.close();
                    owner = new Participant(h, identity);
                    owner.connect();
                    owner.setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(4, 6));
                    owner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
                    var retry = GraduationExam.view(owner);
                    h.assertTrue(retry.stage() == GraduationView.Stage.MET_REBOOK,
                            "The rejoined participant keeps the old meeting and has no demonstration completion or reusable permit");
                    GraduationExam.answer(owner, new GraduationAnswerPayload(GraduationAnswerPayload.Action.REBOOK, retry.revision()));
                    h.assertTrue(GraduationExam.view(owner).stage() == GraduationView.Stage.BOOKED,
                            "The rejoined participant can reserve another free morning");
                } else if (scenario.passesTrial()) {
                    String exam = "message.jobless_reincarnation.graduation.exam.";
                    var stage = GraduationExam.view(owner).stage();
                    int amulets = owner.getInventory().countItem(ModContent.MIGURD_AMULET.get());
                    h.assertTrue(observedPass && !calendar.passed(witness.getUUID()), "Only the examinee graduates");
                    if (scenario == Scenario.COMPLETE) {
                        h.assertTrue(owner.heardKey(exam + "pass_sustain") && owner.heardKey(exam + "gift_given")
                                        && stage == GraduationView.Stage.PASSED && calendar.giftClaimed(owner.getUUID()) && amulets == 1,
                                "The endurance graduate returns with their amulet");
                    } else {
                        h.assertTrue(owner.heardKey(exam + "pass_clever") && owner.heardKey(exam + "gift_full")
                                        && stage == GraduationView.Stage.GIFT_PENDING && calendar.giftPending(owner.getUUID())
                                        && !calendar.giftClaimed(owner.getUUID()) && amulets == 0,
                                "The clever graduate with a full inventory returns with the amulet still owed");
                    }
                }
                if (scenario != Scenario.SKIP_TO_NEXT_MORNING) {
                    witness.spoken.clear();
                    witness.setPos(teacher.position().add(1.5,0,0));
                    witness.click(teacher);
                    h.assertTrue(witness.heardKey("message.jobless_reincarnation.tutor.dialogue.learn") && !witness.heard("busy"),
                            "The actual returned tutor resumes ordinary private water lessons for another player");
                }
                close();
                h.succeed();
            }
        }

        void castCombination(GraduationScenePayload scene) {
            var phase = owner.progress.phase();
            BlockPos castingFeet = tree.north(12);
            if (phase == GraduationStudentPayload.Phase.FEEDING) {
                // The student stands still over open grass. Vanilla adds their last client movement to the shot.
                owner.setPos(Vec3.atBottomCenterOf(castingFeet));
                owner.setDeltaMovement(Vec3.ZERO);
                owner.setKnownMovement(Vec3.ZERO);
                beginExamSpell(SpellCatalog.FIRE_BALL, 90);
            } else if (phase == GraduationStudentPayload.Phase.GRACE) {
                owner.tickStaffInput();
                h.assertValueEqual(owner.blockPosition(), castingFeet, "The caster stays over the target grass");
                var active = SpellCatalog.active(owner);
                if (active != null && owner.getTicksUsingItem() >= active.chantTicks(owner)) {
                    owner.releaseUsingItem();
                } else if (active == null && SpellCatalog.FIRE_BALL.id().equals(owner.progress.selected())
                        && scene.studentField().hotspot() != null && owner.getData(ModAttachments.MANA).cooldown() == 0
                        && !owner.getCooldowns().isOnCooldown(ModContent.TRAINING_STAFF.get())) {
                    h.assertValueEqual(scene.studentField().hotspot().ground(), castingFeet.below(),
                            "The paid fireball hit the top face of the open grass under the caster");
                    beginExamSpell(SpellCatalog.AIR_BURST, -90);
                }
            } else if (phase == GraduationStudentPayload.Phase.READY && owner.progress.attempt() > 0) {
                h.fail("The fireball and upward air burst did not finish their cloud attempt");
            }
        }

        void beginExamSpell(SpellCatalog spell, float pitch) {
            var binding = owner.getData(ModAttachments.CASTING);
            for (int slot = 0; slot < CastingData.SLOT_COUNT; slot++) {
                if (binding.spellAt(owner, slot) != spell) continue;
                owner.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                        new GraduationRecallPayload(session, owner.progress.selectionRevision(), slot, spell.id(), slot + 1)));
                owner.setXRot(pitch);
                owner.gameMode.useItem(owner, world, owner.getMainHandItem(), InteractionHand.MAIN_HAND);
                h.assertTrue(spell.id().equals(owner.progress.selected()) && SpellCatalog.active(owner) == spell && owner.isUsingItem(),
                        "The owner's recall and staff input started " + spell);
                return;
            }
            h.fail("Missing recall binding for " + spell);
        }

        void checkReturnDialogue(GraduationScenePayload returning) {
            h.assertTrue(world.getGameTime() > returning.phaseStart() + 60,
                    "The trip was observed beyond the tick at which a farewell would be sent");
            long expected = scenario.passesTrial() ? 1 : 0;
            h.assertTrue(owner.cueCount("go_home_passed") == expected && owner.hudCount("go_home_passed") == expected
                            && owner.chatCount("go_home_passed") == 0 && witness.cueCount("go_home_passed") == 0
                            && witness.chatCount("go_home_passed") == 0,
                    "Only a graduate receives one private return narration, with both chats clear");
            h.assertTrue(owner.cueCount("go_home") == 0 && witness.cueCount("go_home") == 0
                            && owner.chatCount("go_home") == 0 && witness.chatCount("go_home") == 0,
                    "Neither player receives the old demonstration farewell");
            if (scenario.passesTrial())
                h.assertValueEqual(owner.firstCue.get("go_home_passed") - returning.phaseStart(), 60L,
                        "The farewell arrives exactly sixty ticks after RETURNING starts");
        }

        void observeOccupiedHorseMark(GraduationScenePayload now) {
            long blocked = world.getGameTime() - horseBlockedAt;
            if (!ExcursionTravel.returning(world)) {
                h.assertTrue(blocked <= 62 && !calendar.passed(owner.getUUID()), "Waiting for the occupied hoofprint");
                witness.setPos(occupiedHorseMark);
                return;
            }
            h.assertTrue(blocked >= 60 && blocked <= 62 && session.equals(now.session())
                            && world.getEntity(teacher.getUUID()) == teacher && world.getEntity(horse.getUUID()) == horse,
                    "A persistent obstruction sends the same party home after sixty ticks, elapsed=" + blocked);
            h.assertTrue(owner.heard("field_blocked") && owner.progress.phase() == GraduationStudentPayload.Phase.END
                            && !calendar.passed(owner.getUUID()) && !calendar.giftPending(owner.getUUID())
                            && calendar.canRebook(owner.getUUID(),world.getDayTime()) && owner.cueCount("go_home") == 0,
                    "A blocked trial closes private casting and leaves the student eligible to rebook");
            witness.setPos(Vec3.atBottomCenterOf(tree).add(-6, 0, 0));
            occupiedHorseMark = null; // Follow the failed trial home through the delayed dialogue window.
        }

        void checkReadiness(GraduationScenePayload waiting) {
            long now = world.getGameTime();
            h.assertFalse(owner.first.containsKey(Phase.CHANT) || calendar.demonstrationSeen(owner.getUUID()),
                    "Waiting and opening the journal cannot start the chant or award progress");
            if (!owner.heard("ready_prompt")) {
                if (!earlyReadyClick && scenario.takesFullTrial()) {
                    owner.setPos(teacher.position().add(-1.5, 0, 0));
                    owner.click(teacher);
                    earlyReadyClick = true;
                }
                return;
            }
            long promptedAt = owner.firstCue.get("ready_prompt");
            h.assertTrue(promptedAt - waiting.phaseStart() >= 60
                            && owner.firstCue.get("explain") - owner.firstCue.get("arrive") >= 60
                            && GraduationExam.view(owner).stage() == GraduationView.Stage.READY_TO_DEMO
                            && GraduationExam.view(witness).stage() != GraduationView.Stage.READY_TO_DEMO
                            && !witness.heard("ready_prompt") && !witness.heard("ready_remind"),
                    "Only the student receives the ready prompt after a full reading beat");
            if (scenario.takesFullTrial()) {
                if (!checkedOtherClicks) {
                    Vec3 oldWitness = witness.position();
                    long previousBusyReplies = witness.cueCount("busy");
                    witness.setPos(teacher.position().add(-1.5, 0, 0));
                    witness.click(teacher);
                    witness.setPos(oldWitness);
                    owner.setPos(teacher.position().add(-12, 0, 0));
                    owner.click(teacher);
                    h.assertTrue(earlyReadyClick && witness.cueCount("busy") == previousBusyReplies + 1,
                            "A valid bystander click still receives only the busy reply");
                    checkedOtherClicks = true;
                    return;
                }
                // Wait through two reminder intervals to catch auto-start and repeating reminders.
                if (now - promptedAt < 1201) return;
                h.assertTrue(owner.hudCount("ready_prompt") == 1 && owner.hudCount("ready_remind") == 1
                                && owner.cueCount("ready_prompt") == 1 && owner.cueCount("ready_remind") == 1
                                && owner.chatCount("ready_prompt") == 0 && owner.chatCount("ready_remind") == 0
                                && witness.cueCount("ready_prompt") == 0 && witness.cueCount("ready_remind") == 0
                                && witness.chatCount("ready_prompt") == 0 && witness.chatCount("ready_remind") == 0
                                && owner.firstCue.get("ready_remind") - promptedAt >= 600,
                        "Each automatic cue appears once on the owner's private HUD and neither player receives a chat copy");
            }
            if (readyClickAt >= 0) return;
            owner.setPos(teacher.position().add(-1.5, 0, 0));
            if (scenario == Scenario.READY_DUSK) world.setDayTime(calendar.entry(owner.getUUID()).day() * 24_000L + 12_000);
            owner.click(teacher);
            owner.click(teacher);
            h.assertFalse(owner.first.containsKey(Phase.CHANT), "Opening or repeating the ready question does not start chanting");
            var offered = owner.question;
            int closes = owner.closePackets;
            owner.choose(0);
            if (scenario.takesFullTrial()) {
                owner.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                        new NpcDialogueChoicePayload(offered.sessionId(), offered.revision(), 0)));
                h.assertTrue(owner.question == null && owner.closePackets == closes + 1,
                        "Selecting and replaying the same ready option consumes and closes its turn exactly once");
            }
            readyClickAt = now;
        }

        /** GameTest callbacks run after the level tick and before the production ServerTickEvent.Post. */
        void observeRoadBoundary(GraduationScenePayload leading) {
            long now = world.getGameTime();
            UUID student = owner.getUUID();
            if (roadEdgeAt >= 0) {
                h.assertTrue(now == roadEdgeAt + 1 && session.equals(ExcursionTravel.sessionId(world))
                                && ExcursionTravel.returning(world),
                        scenario + ": the same outbound session must enter return on the boundary tick");
                h.assertTrue(world.getEntity(teacher.getUUID()) == teacher && world.getEntity(horse.getUUID()) == horse
                                && calendar.entry(student).stage() == GraduationExamData.Stage.MET && calendar.entry(student).day() == 1
                                && calendar.canRebook(student, world.getDayTime()) && !calendar.canDepart(student, world.getDayTime())
                                && !calendar.demonstrationSeen(student) && !calendar.demonstrationSeen(witness.getUUID())
                                && !owner.first.containsKey(Phase.TETHERED) && !owner.heard("secret"),
                        scenario + ": interruption preserves the original meeting and permits rebooking before any field performance");
                close();
                h.succeed();
                return;
            }

            h.assertTrue(leading != null && leading.session().equals(session) && session.equals(ExcursionTravel.sessionId(world))
                            && owner.last.phase() == Phase.LEADING && !ExcursionTravel.returning(world),
                    scenario + ": the original owner and both actors must still be outbound before the trigger");
            if (roadControlAt < 0) {
                if (horse.leaderId() != teacher.getId() || teacher.position().distanceToSqr(Vec3.atBottomCenterOf(gate)) < 16 * 16) return;
                roadControlAt = now;
                long dayStart = calendar.entry(student).day() * 24_000L;
                switch (scenario) {
                    case LEAVE_RADIUS -> owner.setPos(teacher.position().add(0, 0, -47.99));
                    case ROAD_DUSK -> world.setDayTime(dayStart + 11_999);
                    case ROAD_ROLLBACK -> world.setDayTime(dayStart + 6_000);
                    case ROAD_BUDGET -> {
                        previousDaylightCycle = world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
                        world.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, world.getServer());
                        // The owner really is on the road, close enough to keep the session but behind the group.
                        owner.setPos(teacher.position().add(0, 0, -24));
                    }
                    case CHANGE_DIMENSION -> { /* Let the owner spend one more tick in the Overworld. */ }
                    default -> throw new IllegalStateException("Unexpected road scenario " + scenario);
                }
                roadControlDayTime = world.getDayTime();
                return;
            }

            switch (scenario) {
                case LEAVE_RADIUS -> owner.setPos(teacher.position().add(0, 0, -48.01));
                case CHANGE_DIMENSION -> {
                    var away = world.getServer().getLevel(Level.NETHER);
                    h.assertTrue(away != null, "The temporary server has a Nether for the dimension-change case");
                    Vec3 near = owner.position();
                    owner.teleportTo(away, .5, 128, .5, 0, 0);
                    h.assertTrue(owner.serverLevel() == away && away.getEntity(student) == owner && ExcursionTravel.returning(world),
                            "The native dimension transition ends the excursion before another director tick");
                    owner.teleportTo(world, near.x, near.y, near.z, 0, 0);
                    h.assertTrue(world.getEntity(student) == owner && owner.distanceToSqr(teacher) < 48 * 48,
                            "The owner is already back in range when the next excursion tick runs");
                }
                case ROAD_DUSK -> world.setDayTime(roadControlDayTime + 1);
                case ROAD_ROLLBACK -> world.setDayTime(roadControlDayTime - 1);
                case ROAD_BUDGET -> {
                    owner.setPos(teacher.position().add(0, 0, -24));
                    h.assertTrue(world.getDayTime() == roadControlDayTime && world.getDayTime() % 24_000 < 12_000,
                            "The test stays on the booked day before dusk while natural game ticks advance");
                    long elapsed = now - leading.phaseStart();
                    if (elapsed < SEARCH_BUDGET) return;
                    h.assertTrue(elapsed == SEARCH_BUDGET && owner.heard("wait_player"),
                            "The same session waited on the road through tick 11999 and is checked at tick 12000");
                }
                default -> throw new IllegalStateException("Unexpected road scenario " + scenario);
            }
            roadEdgeAt = now;
        }

        void respawnOnFinalBeat() {
            long at = world.getGameTime();
            h.assertTrue(owner.isAlive() && !calendar.demonstrationSeen(owner.getUUID()) && !ExcursionTravel.returning(world),
                    "The final healing beat is still pending for the living owner");
            owner.setRespawnPosition(Level.OVERWORLD, tree.west(6), 0, true, false);
            owner.hurt(owner.damageSources().genericKill(), Float.MAX_VALUE);
            h.assertTrue(owner.isDeadOrDying(), "Native damage killed the original participant");
            owner.connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
            respawnedOwner = owner.connection.player;
            h.assertTrue(world.getGameTime() == at && respawnedOwner != owner && owner.isRemoved() && respawnedOwner.isAlive()
                            && respawnedOwner.getUUID().equals(owner.getUUID()) && world.getEntity(owner.getUUID()) == respawnedOwner
                            && respawnedOwner.distanceToSqr(teacher) < 48 * 48 && ExcursionTravel.returning(world),
                    "Native respawn replaces the owner beside the scene and invalidates the old trip in the very same tick");
        }

        String state() {
            var storage = records == null ? null : records.cache.get("jobless_excursion_travel");
            var ledger = storage == null ? new CompoundTag() : storage.save(new CompoundTag(), world.registryAccess());
            long[] trail = ledger.getLongArray("trail");
            BlockPos tutorGoal = trail.length < 2 ? null : BlockPos.of(trail[trail.length - 2]);
            BlockPos horseGoal = trail.length < 2 ? null : BlockPos.of(trail[trail.length - 1]);
            return "met=" + met + ", started=" + started + ", phase=" + (owner == null || owner.last == null ? null : owner.last.phase())
                    + ", seen=" + (owner != null && calendar != null && calendar.demonstrationSeen(owner.getUUID()))
                    + ", returning=" + ExcursionTravel.returning(world) + ", teacher=" + (teacher == null ? null : teacher.position())
                    + ", horse=" + (horse == null ? null : horse.position()) + ", savedSteps=" + trail.length / 2
                    + ", nextTutor=" + tutorGoal + ", nextHorse=" + horseGoal + ", returnTicks=" + ledger.getInt("return_ticks")
                    + ", horseHome=" + ledger.getBoolean("horse_home") + ", tutorNav=" + (teacher != null && teacher.getNavigation().isInProgress())
                    + ", horseNav=" + (horse != null && horse.getNavigation().isInProgress());
        }

        void checkPalm(Participant.Pose pose, Vec3 knot, int frame, double x, double y, double z) {
            double scale = .79 / 16;
            Vec3 forward = pose.facing();
            Vec3 right = new Vec3(-forward.z, 0, forward.x);
            Vec3 palm = pose.tutor().add(right.scale(x * scale)).add(0, y * scale, 0).add(forward.scale(-z * scale));
            h.assertTrue(palm.distanceTo(knot) <= .085, "Tether frame " + frame + ": left palm=" + palm
                    + ", knot=" + knot + ", gap=" + palm.distanceTo(knot));
        }


        void close() {
            if (closed) return;
            closed = true;
            if (records == null) return;
            cleanAll(
                    () -> { if (contact != null) contact.restore(); },
                    () -> { if (finalBeat != null) NeoForge.EVENT_BUS.unregister(finalBeat); },
                    () -> {
                        if (respawnFiles != null && owner != null) {
                            var players = world.getServer().getPlayerList();
                            var registered = players.getPlayer(owner.getUUID());
                            if (registered != null && registered != owner) players.remove(registered);
                        }
                    },
                    () -> { if (owner != null) owner.close(); },
                    () -> { if (witness != null) witness.close(); },
                    () -> { if (respawnFiles != null) respawnFiles.close(); },
                    () -> GraduationExcursion.stopped(new ServerStoppedEvent(world.getServer())),
                    () -> ExcursionTravel.unload(world),
                    () -> world.getDataStorage().set("jobless_excursion_travel", null),
                    () -> { if (teacher != null) teacher.discard(); },
                    () -> { if (horse != null) horse.discard(); },
                    records::restore,
                    () -> { if (previousDaylightCycle != null) world.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(previousDaylightCycle, world.getServer()); },
                    () -> world.setDayTime(originalTime));
        }
    }

    /** Contact disturbances are applied through vanilla collision, never by moving an actor to the desired pose. */
    private static final class ContactTrial {
        final Fixture f;
        long waited = -1, nudged = -1, healNudged = -1;
        boolean resumed, tiedAgain, healedAgain;
        Vec3 previousT, previousH;
        BlockPos obstruction;
        net.minecraft.world.level.block.state.BlockState replaced;

        ContactTrial(Fixture f) { this.f = f; }

        void observe(@Nullable GraduationScenePayload snapshot) {
            if (snapshot == null) return;
            long now = f.world.getGameTime();
            if (f.scenario == Scenario.CONTACT_WAIT && !resumed) waitOnFinalApproach(snapshot,now);
            var tie = f.owner.first.get(Phase.TETHERED);
            if (tie != null && snapshot.phase() == Phase.TETHERED && f.scenario != Scenario.CONTACT_WAIT) {
                if (nudged < 0 && now - tie.phaseStart() >= 5) {
                    var pose = f.owner.poses.get(Phase.TETHERED);
                    var face = tie.tree().strikeFace();
                    if (f.scenario == Scenario.CONTACT_BLOCKED) {
                        obstruction = BlockPos.containing(pose.tutor());
                        shove(f.teacher,Vec3.atLowerCornerOf(face.getCounterClockWise().getNormal()).scale(1.28));
                        f.h.assertFalse(f.teacher.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(obstruction)),
                                "The knot is obstructed only after the original body has left that cell");
                        replaced = f.world.getBlockState(obstruction);
                        f.world.setBlock(obstruction,Blocks.STONE.defaultBlockState(),2);
                    } else {
                        var outward = Vec3.atLowerCornerOf(face.getNormal());
                        shove(f.teacher,outward.scale(.48).add(0,.20,0));
                        shove(f.horse,outward.scale(.52).add(0,.22,0));
                        f.h.assertTrue(!f.horse.onGround() && f.horse.position().distanceTo(pose.horse()) > .45
                                        && f.teacher.position().distanceTo(pose.tutor()) > .18,
                                "Real airborne/displaced actors exceed the former immediate-abort thresholds");
                    }
                    nudged = now;
                    rememberPositions();
                } else if (nudged >= 0 && !tiedAgain) {
                    checkSteps();
                    var place = Vec3.atBottomCenterOf(f.tree).relative(tie.tree().strikeFace(),.85);
                    var horseMark = Vec3.atBottomCenterOf(f.tree.relative(tie.tree().strikeFace(),2)
                            .relative(tie.tree().strikeFace().getClockWise()));
                    if (f.scenario == Scenario.CONTACT_NUDGE && f.teacher.onGround() && f.horse.onGround()
                            && f.teacher.position().distanceTo(place)<.05 && f.horse.position().distanceTo(horseMark)<.15
                            && f.teacher.getNavigation().isDone() && f.horse.getNavigation().isDone()) tiedAgain = true;
                }
                f.h.assertTrue(snapshot.phaseStart()==tie.phaseStart() && snapshot.revision()==tie.revision(),
                        "Recovering the contact cannot replay the tether cue");
            }
            if (f.scenario == Scenario.CONTACT_BLOCKED && nudged >= 0) {
                f.h.assertFalse(f.calendar.demonstrationSeen(f.owner.getUUID()) || f.owner.first.containsKey(Phase.CHANT),
                        "The impassable knot cannot advance into the demonstration");
                if (ExcursionTravel.returning(f.world)) {
                    f.h.assertTrue(now-nudged >= 40 && now-nudged <= 62 && f.owner.heard("field_blocked")
                                    && f.calendar.canRebook(f.owner.getUUID(), f.world.getDayTime()),
                            "The same blocked visit allows physical retries, then returns and preserves rebooking");
                    finish();
                } else f.h.assertTrue(now-nudged<=62,"Permanent contact obstruction has a finite retry budget");
                return;
            }
            var healing = f.owner.first.get(Phase.HEALING);
            if (healing != null && f.scenario == Scenario.CONTACT_NUDGE) {
                f.h.assertTrue(tiedAgain,"Both actors physically reacquired the original knot and horse marks before chanting");
                long elapsed = now - healing.phaseStart();
                if (healNudged < 0 && elapsed == GraduationScenePayload.HEAL_TICKS - 1) {
                    var away = f.teacher.position().subtract(f.horse.position()).multiply(1,0,1).normalize();
                    shove(f.teacher,away.scale(.60).add(0,.22,0));
                    shove(f.horse,away.scale(-.32).add(0,.18,0));
                    healNudged = now;
                    rememberPositions();
                } else if (healNudged >= 0 && !healedAgain) {
                    checkSteps();
                    var direction = tie.tree().strikeFace().getCounterClockWise();
                    Vec3 flank = f.horse.position().relative(direction,(f.horse.getBbWidth()+f.teacher.getBbWidth())*.5+.062);
                    if(f.teacher.onGround() && f.horse.onGround() && f.teacher.position().distanceTo(flank)<.06
                            && f.teacher.getNavigation().isDone() && f.horse.getNavigation().isDone()) healedAgain = true;
                    if (!healedAgain) f.h.assertFalse(f.calendar.demonstrationSeen(f.owner.getUUID()) || f.owner.heard("secret"),
                            "The scheduled final healing tick cannot credit an airborne or displaced student scene");
                }
                if (elapsed == GraduationScenePayload.HEAL_TICKS) f.h.assertFalse(f.calendar.demonstrationSeen(f.owner.getUUID()),
                        "Elapsed time alone does not grant the interrupted final heal");
            }
            if (f.calendar.demonstrationSeen(f.owner.getUUID())) {
                f.h.assertTrue(f.scenario == Scenario.CONTACT_WAIT ? resumed && tie != null : tiedAgain && healedAgain,
                        "Completion follows real resumption of the original visit, without another booking");
                f.h.assertTrue(f.owner.heard("secret") && f.owner.first.get(Phase.CHANT).session().equals(snapshot.session()),
                        "The same session finishes normally");
                finish();
            } else if(f.scenario != Scenario.CONTACT_BLOCKED) {
                f.h.assertFalse(ExcursionTravel.returning(f.world), "A brief shove or a deliberate wait cannot abort a recoverable visit");
            }
        }

        void waitOnFinalApproach(GraduationScenePayload snapshot,long now) {
            if (waited < 0 && snapshot.phase() == Phase.LEADING) {
                var move = f.teacher.getMoveControl();
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var mark=Vec3.atBottomCenterOf(f.tree).relative(side,.85);
                    if (Math.hypot(move.getWantedX()-mark.x,move.getWantedZ()-mark.z) < .005
                            && f.teacher.position().distanceTo(mark) > .04) {
                        waited = now;
                        break;
                    }
                }
            }
            if (waited >= 0 && now-waited < 235) {
                f.owner.setPos(Vec3.atBottomCenterOf(f.tree.north(24)));
                f.h.assertTrue(snapshot.phase()==Phase.LEADING && !f.calendar.demonstrationSeen(f.owner.getUUID()),
                        "Waiting for the actual owner leaves the halfway-finished contact and short-lived scene unconsumed");
            } else if (waited >= 0) {
                long hintCount = f.owner.hudCount("wait_player");
                long hintTicks = f.owner.hud.stream().filter(cue -> DialogueChannelChecks.hasPage(cue.packet(), Participant.TRIP + "wait_player"))
                        .map(Participant.HudCue::tick).distinct().count();
                f.h.assertTrue(hintCount > 0 && hintCount == hintTicks && f.owner.cueCount("wait_player") == hintCount
                                && f.owner.chatCount("wait_player") == 0 && !f.witness.heard("wait_player") && f.witness.chatCount("wait_player") == 0,
                        "Each distance warning appears once on the owner's private HUD; both chats and the bystander's HUD stay clear");
                resumed = true;
            } else f.h.assertFalse(snapshot.phase().tethered(),"The fixture must exercise a precision walk already in progress");
        }

        void shove(net.minecraft.world.entity.Mob actor,Vec3 displacement) {
            actor.move(net.minecraft.world.entity.MoverType.PLAYER,displacement);
            actor.setDeltaMovement(0,displacement.y>0?.10:0,0);
            if(displacement.y>0)actor.setOnGround(false);
            f.previousTeacher=f.teacher.position();
            f.previousHorse=f.horse.position();
        }
        void rememberPositions() { previousT=f.teacher.position(); previousH=f.horse.position(); }
        void checkSteps() {
            f.h.assertTrue(f.teacher.position().subtract(previousT).horizontalDistance()<.38
                            && f.horse.position().subtract(previousH).horizontalDistance()<.38,
                    "The displaced actors physically take steps back without snapping to the mark");
            rememberPositions();
        }
        void restore() { if (replaced != null) { f.world.setBlock(obstruction,replaced,2); replaced=null; } }
        void finish() { f.close(); f.h.succeed(); }
    }

    /** Inject only this test participant's death immediately before the production director runs. */
    private static final class FinalBeatDeath implements Consumer<ServerTickEvent.Post> {
        final Fixture f;
        long at = -1;

        FinalBeatDeath(Fixture f) { this.f = f; }

        @Override public void accept(ServerTickEvent.Post event) {
            if (f.closed || at >= 0 || event.getServer() != f.world.getServer()) return;
            var healing = f.owner.first.get(Phase.HEALING);
            if (healing != null && f.world.getGameTime() == healing.phaseStart() + GraduationScenePayload.HEAL_TICKS) {
                at = f.world.getGameTime();
                f.owner.setHealth(0);
            }
        }
    }

    private static void cleanAll(Runnable... steps) {
        Throwable first = null;
        for (Runnable step : steps) {
            try { step.run(); }
            catch (RuntimeException | Error failure) {
                if (first == null) first = failure;
                else first.addSuppressed(failure);
            }
        }
        if (first instanceof Error error) throw error;
        if (first instanceof RuntimeException error) throw error;
    }
}
