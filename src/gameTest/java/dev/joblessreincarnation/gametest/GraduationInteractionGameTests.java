package dev.joblessreincarnation.gametest;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.magic.IcicleFieldEntity;
import dev.joblessreincarnation.magic.ManaData;
import dev.joblessreincarnation.magic.SpellCatalog;
import dev.joblessreincarnation.magic.SpellTraining;
import dev.joblessreincarnation.network.CourseRecordsRequestPayload;
import dev.joblessreincarnation.network.CourseRecordsResponsePayload;
import dev.joblessreincarnation.network.GraduationAnswerPayload;
import dev.joblessreincarnation.network.GraduationAnswerPayload.Action;
import dev.joblessreincarnation.network.OpenGraduationInvitePayload;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.NpcDialogueChoicePayload;
import dev.joblessreincarnation.npc.GraduationExam;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.GraduationExamData.GiftResult;
import dev.joblessreincarnation.npc.GraduationJourney;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.npc.GraduationView.Stage;
import dev.joblessreincarnation.npc.IcicleCourse;
import dev.joblessreincarnation.npc.IcicleLesson;
import dev.joblessreincarnation.npc.RoxyTutorEntity;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.training.TrainingTrials;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GraduationInteractionGameTests {
    private static final String GRAD = "message.jobless_reincarnation.graduation.";
    private static final String WATER = "message.jobless_reincarnation.tutor.dialogue.";
    private static final String FIRE = "message.jobless_reincarnation.fire_tutor.dialogue.learn";
    private static final String ICE = "message.jobless_reincarnation.icicle.lesson.";
    private static final String CALENDAR = "jobless_graduation_exam";
    private static final String DAY_LABEL = "screen.jobless_reincarnation.journal.courses.graduation.day.";
    private static final TicketType<UUID> GATE_TICKET = TicketType.create("jr_graduation_gate_test", UUID::compareTo);
    private static int remoteTest;

    private static <T> T wire(StreamCodec<FriendlyByteBuf, T> codec, T payload) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buffer, payload);
            return codec.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    private static String dayKey(GraduationView view) {
        return ((TranslatableContents) view.dayLabel().getContents()).getKey();
    }

    private static final class Reader extends SwordLessonGameTests.Actor {
        final List<OpenGraduationInvitePayload> invites = new ArrayList<>();
        final List<NpcDialoguePayload> talks = new ArrayList<>();
        final List<NpcDialoguePayload> hud = new ArrayList<>();
        final List<CourseRecordsResponsePayload> pages = new ArrayList<>();
        final EmbeddedChannel channel;

        Reader(GameTestHelper helper, GameProfile profile) {
            super(helper, profile);
            Connection link = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(link);
            NetworkRegistry.configureMockConnection(link);
            var previous = connection;
            connection = new ServerGamePacketListenerImpl(server, link, this, CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {
                    captureGraduation(packet);
                    previous.send(packet);
                }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    captureGraduation(packet);
                    previous.send(packet, listener);
                }
            };
        }

        private void captureGraduation(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket custom)) return;
            if (custom.payload() instanceof NpcDialoguePayload talk && talk.mode() == NpcDialoguePayload.Mode.TALK) {
                talks.add(talk);
            } else if (custom.payload() instanceof NpcDialoguePayload line && line.mode() == NpcDialoguePayload.Mode.NARRATION) {
                hud.add(line);
            } else if (custom.payload() instanceof OpenGraduationInvitePayload invite) {
                invites.add(wire(OpenGraduationInvitePayload.STREAM_CODEC, invite));
            } else if (custom.payload() instanceof CourseRecordsResponsePayload page) {
                pages.add(wire(CourseRecordsResponsePayload.STREAM_CODEC, page));
            }
        }

        GraduationView notes() {
            int next = pages.size() + 1;
            var request = wire(CourseRecordsRequestPayload.STREAM_CODEC, new CourseRecordsRequestPayload(next));
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
            if (pages.size() != next || pages.getLast().nonce() != next) {
                throw new AssertionError("One journal request must return its private matching nonce");
            }
            return pages.getLast().graduation();
        }

        void answer(Action action, long revision) {
            answer(action, revision, 0);
        }

        void answer(Action action, long revision, int requestId) {
            var reply = wire(GraduationAnswerPayload.STREAM_CODEC, new GraduationAnswerPayload(action, revision, requestId));
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(reply));
        }

        void click(RoxyTutorEntity tutor) {
            connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(tutor, isShiftKeyDown(),
                    InteractionHand.MAIN_HAND, new Vec3(0, 1, 0)));
        }

        void choose(NpcDialoguePayload talk, int choice) {
            var answer = new NpcDialogueChoicePayload(talk.sessionId(), talk.revision(), choice);
            connection.handleCustomPayload(new ServerboundCustomPayloadPacket(answer));
        }

        long hudCount(String key) {
            return hud.stream().filter(line -> DialogueChannelChecks.hasPage(line, key)).count();
        }

        List<String> keys() {
            var keys = new ArrayList<String>();
            for (var talk : talks) for (var page : talk.pages()) {
                if (page.getContents() instanceof TranslatableContents t) keys.add(t.getKey());
            }
            for (var packet : messages) {
                if (packet.content().getContents() instanceof TranslatableContents t) {
                    if (t.getKey().equals("dialogue.jobless_reincarnation.roxy.chat")
                            && t.getArgs()[1] instanceof net.minecraft.network.chat.Component body
                            && body.getContents() instanceof TranslatableContents line) keys.add(line.getKey());
                    else keys.add(t.getKey());
                }
            }
            return keys;
        }

        void ice(int stage, boolean knowsSpell) {
            setData(ModAttachments.ICICLE_COURSE, new IcicleCourse(stage, stage >= 2 ? 6 : 0));
            if (knowsSpell) getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.ICICLE_FIELD.id());
            setData(ModAttachments.MANA, ManaData.full(100));
        }

        @Override public void close() {
            if (closed) return;
            try { super.close(); } finally { channel.finishAndReleaseAll(); }
        }
    }

    /** All substitutions live strictly within a single server-thread invocation, including failures. */
    private static final class Fixture implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel world;
        final BuenaVillageData priorVillage;
        final GraduationExamData priorCalendar;
        final long priorTime;
        final BuenaVillagePlan plan;
        final BlockPos gate;
        final BlockState priorFloor;
        final List<Reader> readers = new ArrayList<>();
        final List<RoxyTutorEntity> tutors = new ArrayList<>();

        Fixture(GameTestHelper helper) {
            this(helper, helper.absolutePos(new BlockPos(8, 2, 8)));
        }

        Fixture(GameTestHelper helper, BlockPos middle) {
            h = helper;
            world = helper.getLevel();
            priorVillage = BuenaVillageData.get(world);
            priorCalendar = GraduationExamData.existing(world);
            priorTime = world.getDayTime();
            int ground = Math.max(middle.getY() - 1, world.getMinBuildHeight() + 12);
            var layout = BuenaVillageLayout.load(world.getServer().getResourceManager(), world.getStructureManager());
            plan = BuenaVillagePlan.assess(317, middle.getX() - 88, middle.getZ() - 175, BlockPos.ZERO,
                    layout, (x, z) -> new BuenaVillagePlan.Column(ground, true), world.getMinBuildHeight(), world.getMaxBuildHeight());
            if (plan == null) throw new IllegalStateException("Flat fixture must permit a village");
            gate = new BlockPos(middle.getX(), plan.height(88, 175) + 1, middle.getZ());
            priorFloor = world.getBlockState(gate.below());
            world.getDataStorage().set(BuenaVillageData.NAME, null);
            world.getDataStorage().set(CALENDAR, null);
            world.setDayTime(6_000);
        }

        void installVillage() {
            BuenaVillageData village = BuenaVillageData.fresh(world);
            village.reserve(plan, 1, 0);
            village.residentSeen(plan.id, "roxy_tutor", plan.residentUuid("roxy_tutor"));
            world.setBlockAndUpdate(gate.below(), Blocks.STONE.defaultBlockState());
        }

        RoxyTutorEntity tutor(boolean planned) {
            var teacher = ModContent.ROXY_TUTOR.get().create(world);
            if (teacher == null) throw new IllegalStateException("Missing Roxy entity type");
            tutors.add(teacher);
            if (planned) teacher.setUUID(plan.residentUuid("roxy_tutor"));
            teacher.setNoAi(true);
            teacher.setNoGravity(true);
            teacher.setPos(Vec3.atBottomCenterOf(gate));
            teacher.setOnGround(true);
            h.assertTrue(world.addFreshEntity(teacher), "Teacher admitted to the actual level");
            return teacher;
        }

        Reader reader(GameProfile profile) {
            return reader(profile, Vec3.atBottomCenterOf(gate).add(0, 0, -2));
        }

        Reader reader(GameProfile profile, Vec3 location) {
            Reader reader = new Reader(h, profile);
            readers.add(reader);
            reader.connect();
            reader.setPos(location);
            return reader;
        }

        Reader reader() {
            UUID id = UUID.randomUUID();
            return reader(new GameProfile(id, "G01" + id.toString().substring(0, 8)));
        }

        Reader reconnectGraduate(Reader old) {
            old.close();
            Reader replacement = reader(old.getGameProfile());
            replacement.ice(4, true);
            return replacement;
        }

        void postTick(long dayTime) {
            world.setDayTime(dayTime);
            GraduationExam.tick(new ServerTickEvent.Post(() -> true, world.getServer()));
        }

        @Override public void close() {
            try {
                for (var tutor : tutors) {
                    world.getEntitiesOfClass(IcicleFieldEntity.class, tutor.getBoundingBox().inflate(5),
                            field -> field.demonstration() && field.sourceId() == tutor.getId()).forEach(Entity::discard);
                    tutor.discard();
                }
                readers.forEach(Reader::close);
            } finally {
                world.getDataStorage().set(BuenaVillageData.NAME, priorVillage);
                world.getDataStorage().set(CALENDAR, priorCalendar);
                world.setDayTime(priorTime);
                world.setBlockAndUpdate(gate.below(), priorFloor);
            }
        }
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void oldWorldKeepsItsLessonsAndOnlyPlannedRoxyInvitesGraduates(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            var teacher = f.tutor(true);
            var graduate = f.reader();
            graduate.ice(3, true);
            graduate.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            graduate.click(teacher);
            h.assertTrue(graduate.keys().contains(ICE + "complete") && IcicleLesson.qualified(graduate),
                    "The final staff report still completes the ice course in a world without a village");
            h.assertTrue(graduate.notes().stage() == Stage.UNAVAILABLE && graduate.invites.isEmpty()
                    && GraduationExamData.existing(f.world) == null, "A missing plan consumes no first invitation");
            f.installVillage();
            var impostor = f.tutor(false);
            graduate.setItemInHand(InteractionHand.MAIN_HAND, ModContent.FIRE_TOME.get().getDefaultInstance());
            graduate.click(impostor);
            h.assertTrue(graduate.keys().contains(FIRE) && graduate.invites.isEmpty(),
                    "An unrelated Roxy in the right world teaches fire without issuing this invitation");
            impostor.discard();
            graduate = f.reconnectGraduate(graduate);
            h.assertTrue(graduate.notes().stage() == Stage.READY, "A returning 0.2.0 graduate can consult the natural teacher");
            graduate.answer(Action.ACCEPT, 0);
            h.assertTrue(graduate.notes().stage() == Stage.READY, "The journal cannot manufacture the first offer");
            graduate.click(teacher);
            h.assertValueEqual(graduate.keys(), List.of(GRAD + "invite"),
                    "A returning graduate receives the first invitation without the old default water lesson");
            h.assertTrue(graduate.invites.isEmpty() && graduate.talks.getLast().choices().size() == 2 && graduate.notes().stage() == Stage.INVITED,
                    "A qualified returning graduate privately receives the choice screen");
            Reader onlySpell = f.reader(), onlyCourse = f.reader();
            onlySpell.ice(2, true);
            onlyCourse.ice(4, false);
            for (Reader student : List.of(onlySpell, onlyCourse)) {
                student.click(teacher);
                student.choose(graduate.talks.getLast(), 0);
                h.assertTrue(student.notes().stage() == Stage.LOCKED && student.invites.isEmpty() && student.keys().contains(WATER + "learn"),
                        "Each missing prerequisite leaves the ordinary lesson available and the examination locked");
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationConversationCooldown", timeoutTicks = 75)
    public static void nativeClicksWithAnyMainHandOnlyDiscussTheGraduatesOwnBooking(GameTestHelper h) {
        var f = new Fixture(h);
        try {
            f.installVillage();
            var teacher = f.tutor(true);
            List<Reader> students = List.of(f.reader(), f.reader(), f.reader(), f.reader());
            List<ItemStack> held = List.of(ItemStack.EMPTY, ModContent.TRAINING_STAFF.get().getDefaultInstance(),
                    ModContent.FIRE_TOME.get().getDefaultInstance(), Items.STICK.getDefaultInstance());
            for (int i = 0; i < students.size(); i++) {
                var student = students.get(i);
                student.setNoGravity(true);
                student.ice(4, true);
                student.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.MIRE.id());
                student.getData(ModAttachments.CASTING).select(SpellCatalog.MIRE.id());
                student.setItemInHand(InteractionHand.MAIN_HAND, held.get(i));
                student.click(teacher);
                h.assertValueEqual(student.keys(), List.of(GRAD + "invite"), "Every hand gets only the initial exam topic");
                student.choose(student.talks.getLast(), 0);
                student.messages.clear();
                student.talks.clear();
            }
            h.runAfterDelay(21, () -> {
                try {
                    for (Reader student : students) {
                        student.click(teacher);
                        student.click(teacher);
                        h.assertValueEqual(student.keys(), List.of(GRAD + "booked"), "Duplicate native click gives one booking reply");
                    }
                } catch (RuntimeException | Error failure) { f.close(); throw failure; }
            });
            h.runAfterDelay(42, () -> {
                try (f) {
                    for (Reader student : students) {
                        student.click(teacher);
                        h.assertValueEqual(student.keys(), List.of(GRAD + "booked", GRAD + "booked"),
                                "Two accepted clicks do not leak water, mire, textbook or idle guidance");
                        h.assertTrue(student.invites.isEmpty() && student.notes().stage() == Stage.BOOKED,
                                "Repeated conversation does not reopen or change the appointment");
                    }
                    h.succeed();
                }
            });
        } catch (RuntimeException | Error failure) { f.close(); throw failure; }
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void ordinaryConsultationPreservesUnclaimedAndExplicitLessons(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            var teacher = f.tutor(false);
            Reader pending = f.reader(), claimed = f.reader(), book = f.reader(), beginner = f.reader(), expert = f.reader();
            var water = pending.getData(ModAttachments.KNOWLEDGE);
            water.learn(SpellCatalog.WATER_BOLT.id());
            for (int i = 0; i < TrainingTrials.CAST_GOAL; i++) water.practice(SpellCatalog.WATER_BOLT.id());
            var practice = pending.getData(ModAttachments.TRAINING);
            for (int i = 0; i < TrainingTrials.HIT_GOAL; i++) practice.recordTargetHit(true);
            pending.click(teacher);
            h.assertValueEqual(pending.keys(), List.of(WATER + "claim_at_board"), "Empty hand keeps the unclaimed water lesson");
            pending.choose(pending.talks.getLast(), 0);
            h.assertTrue(pending.keys().contains("message.jobless_reincarnation.tutor.rule.claim_at_board"), "Asking how to practice directs the student to the board");
            h.assertFalse(practice.claimed(), "Talking does not award the card");
            claimed.getData(ModAttachments.TRAINING).claim();
            claimed.setItemInHand(InteractionHand.MAIN_HAND, Items.STICK.getDefaultInstance());
            claimed.click(teacher);
            h.assertValueEqual(claimed.keys(), List.of("message.jobless_reincarnation.tutor.idle_greeting"),
                    "An unrelated item after receiving the card gets the idle line");
            book.getData(ModAttachments.TRAINING).claim();
            book.setItemInHand(InteractionHand.MAIN_HAND, ModContent.WATER_TOME.get().getDefaultInstance());
            book.click(teacher);
            h.assertValueEqual(book.keys(), List.of(WATER + "complete"), "The held water textbook can still ask about a finished course");
            for (Reader student : List.of(beginner, expert)) {
                student.ice(1, true);
                student.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.MIRE.id());
                student.getData(ModAttachments.CASTING).select(SpellCatalog.MIRE.id());
                student.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            }
            for (int i = 0; i < SpellTraining.adeptAt(); i++) expert.getData(ModAttachments.KNOWLEDGE).practice(SpellCatalog.MIRE.id());
            beginner.click(teacher);
            expert.click(teacher);
            h.assertValueEqual(beginner.keys(), List.of("message.jobless_reincarnation.basic_tutor.mire.dialogue.novice"),
                    "An unfinished selected mire course still has its own single topic");
            h.assertValueEqual(expert.keys(), List.of("message.jobless_reincarnation.tutor.idle_greeting"),
                    "A selected adept technique no longer repeats its guidance");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void savedAppointmentsOnlyOfferRebookingWhenCourseNotesCanDoIt(GameTestHelper h) {
        for (Stage expected : List.of(Stage.POSTPONED, Stage.LAPSED, Stage.TEACHER_LATE, Stage.MET_REBOOK, Stage.DEMONSTRATION_SEEN)) {
            try (var f = new Fixture(h)) {
                f.installVillage();
                var teacher = f.tutor(true);
                Reader student = f.reader();
                student.ice(4, true);
                student.getData(ModAttachments.TRAINING).claim();
                var saved = new net.minecraft.nbt.CompoundTag();
                var person = new net.minecraft.nbt.CompoundTag();
                person.putUUID("player", student.getUUID());
                boolean met = expected == Stage.MET_REBOOK || expected == Stage.DEMONSTRATION_SEEN;
                person.putString("stage", met ? "MET" : expected.name());
                person.putLong("revision", 7);
                if (met) person.putLong("day", -1);
                if (expected == Stage.DEMONSTRATION_SEEN) person.putBoolean("demonstration_seen", true);
                var people = new net.minecraft.nbt.ListTag();
                people.add(person);
                saved.putInt("format", 2);
                saved.put("players", people);
                f.world.getDataStorage().set(CALENDAR, GraduationExamData.load(saved, f.world.registryAccess()));
                h.assertValueEqual(student.notes().stage(), expected, "The saved exam exposes its expected Course Notes state");
                student.click(teacher);
                h.assertValueEqual(student.keys(), List.of("dialogue.jobless_reincarnation.roxy.rebook_question"),
                        "Eligible students, including those who saw the demonstration in the old save, can book here");
                student.choose(student.talks.getLast(), 0);
                h.assertValueEqual(student.notes().stage(), Stage.BOOKED, "The local choice books the actual appointment");
                h.assertTrue(student.invites.isEmpty(), "A reminder does not send the one-time invite screen");
            }
        }
        h.succeed();
    }

    private static long departAndWatch(Fixture f, GraduationExamData exam, Reader student) {
        UUID who = student.getUUID();
        student.ice(4, true);
        f.h.assertTrue(exam.inviteOnce(who) && exam.accept(who, exam.entry(who).revision(), f.world.getDayTime()),
                "The student has a genuine appointment");
        f.world.setDayTime(exam.entry(who).day() * 24_000);
        f.h.assertTrue(exam.meet(who, f.world.getDayTime(), true), "The original meeting issues a permit");
        long token = exam.consumeDeparture(who, f.world.getDayTime());
        f.h.assertTrue(token > 0 && !exam.markPassed(student, token) && exam.finishDemonstration(who, token),
                "A consumed permit alone cannot graduate the student before the demonstration");
        return token;
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void theExamOwnerGraduatesAndReceivesOneCeremonyGift(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            var copy = f.tutor(false);
            var student = f.reader();
            var witness = f.reader();
            UUID who = student.getUUID();
            var exam = GraduationExamData.get(f.world);
            long token = departAndWatch(f, exam, student);
            h.assertTrue(!exam.markPassed(witness, token) && !exam.markPassed(student, token - 1),
                    "An onlooker and a stale trip receipt cannot pass");
            h.assertTrue(exam.markPassed(student, token) && !exam.markPassed(student, token)
                            && exam.passed(who) && exam.giftPending(who) && !exam.giftClaimed(who),
                    "Passing commits the result and pending gift together before the ceremony");
            h.assertTrue(student.getData(ModAttachments.KNOWLEDGE).knows(GraduationExamData.CUMULONIMBUS)
                            && StoryAdvancements.hasCompleted(student, StoryAdvancements.CUMULONIMBUS)
                            && !witness.getData(ModAttachments.KNOWLEDGE).knows(GraduationExamData.CUMULONIMBUS)
                            && !StoryAdvancements.hasCompleted(witness, StoryAdvancements.CUMULONIMBUS),
                    "The spell page and native story progress belong only to the graduate");
            h.assertTrue(exam.tryGiveGift(student, copy, token) == GiftResult.UNAVAILABLE
                            && exam.tryGiveGift(student, teacher, token - 1) == GiftResult.UNAVAILABLE
                            && exam.tryGiveGift(student, teacher) == GiftResult.UNAVAILABLE,
                    "A second Roxy, an old cue and a premature conversation cannot give the gift");
            var registries = f.world.registryAccess();
            var pendingSave = exam.save(new CompoundTag(), registries);
            h.assertTrue(exam.tryGiveGift(student, teacher, token) == GiftResult.GIVEN
                            && exam.tryGiveGift(student, teacher, token) == GiftResult.UNAVAILABLE
                            && student.getInventory().countItem(ModContent.MIGURD_AMULET.get()) == 1,
                    "Only the first valid ceremony cue places an amulet in the inventory");
            exam.endDeparture(who, token);
            student.getInventory().clearContent();
            h.assertTrue(exam.giftClaimed(who) && !exam.giftPending(who) && !exam.canRebook(who, f.world.getDayTime())
                            && exam.tryGiveGift(student, teacher) == GiftResult.UNAVAILABLE,
                    "Finishing the trip and losing the amulet leave the single receipt spent");
            var earlierCalendar = GraduationExamData.load(pendingSave, registries);
            f.world.getDataStorage().set(CALENDAR, earlierCalendar);
            GraduationExamData.syncGraduation(student);
            h.assertTrue(earlierCalendar.giftClaimed(who) && earlierCalendar.tryGiveGift(student, teacher) == GiftResult.UNAVAILABLE,
                    "When a disconnect saves the player first, the inventory's receipt settles the older world snapshot");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void aFullInventoryLeavesOneGiftForTheOriginalTeacherAfterReload(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            var copy = f.tutor(false);
            var student = f.reader();
            UUID who = student.getUUID();
            var exam = GraduationExamData.get(f.world);
            long token = departAndWatch(f, exam, student);
            h.assertTrue(exam.markPassed(student, token), "The student passes before any inventory operation");
            var inventory = student.getInventory();
            for (int slot = 0; slot < inventory.items.size(); slot++) inventory.setItem(slot, new ItemStack(Items.STONE));
            student.getAbilities().instabuild = true;
            h.assertTrue(exam.tryGiveGift(student, teacher, token) == GiftResult.FULL && exam.giftPending(who)
                            && inventory.countItem(ModContent.MIGURD_AMULET.get()) == 0
                            && f.world.getEntitiesOfClass(ItemEntity.class, student.getBoundingBox().inflate(5),
                                    item -> item.getItem().is(ModContent.MIGURD_AMULET.get())).isEmpty(),
                    "A full inventory, even with infinite materials, preserves the receipt and drops no amulet");
            var registries = f.world.registryAccess();
            var restored = GraduationExamData.load(exam.save(new CompoundTag(), registries), registries);
            f.world.getDataStorage().set(CALENDAR, restored);
            var returning = f.reconnectGraduate(student);
            h.assertTrue(restored.passed(who) && restored.giftPending(who) && !restored.markPassed(returning, token)
                            && restored.tryGiveGift(returning, teacher, token) == GiftResult.UNAVAILABLE
                            && exam.tryGiveGift(returning, teacher, token) == GiftResult.UNAVAILABLE,
                    "Reloading preserves the pass and pending gift and rejects the old scene on both calendars");
            h.assertTrue(returning.getData(ModAttachments.KNOWLEDGE).knows(GraduationExamData.CUMULONIMBUS)
                            && StoryAdvancements.hasCompleted(returning, StoryAdvancements.CUMULONIMBUS)
                            && restored.tryGiveGift(returning, copy) == GiftResult.UNAVAILABLE,
                    "The fresh player recovers mastery and story progress, and a copy of Roxy cannot release the gift");
            returning.click(teacher);
            h.assertTrue(returning.keys().contains("dialogue.jobless_reincarnation.roxy.gift_claim_question"),
                    "The original tutor offers the graduate the pending gift");
            var offer = returning.talks.getLast();
            returning.choose(offer, 0);
            returning.choose(offer, 0);
            h.assertTrue(returning.getInventory().countItem(ModContent.MIGURD_AMULET.get()) == 1 && restored.giftClaimed(who),
                    "Duplicating the native dialogue choice delivers exactly one amulet");
            returning.getInventory().clearContent();
            var claimed = GraduationExamData.load(restored.save(new CompoundTag(), registries), registries);
            f.world.getDataStorage().set(CALENDAR, claimed);
            h.assertTrue(claimed.giftClaimed(who) && !claimed.giftPending(who)
                            && claimed.tryGiveGift(returning, teacher) == GiftResult.UNAVAILABLE,
                    "The saved receipt prevents replacement after the player discards their gift");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void completingTheCourseOpensAnInvitationAndJournalActionsUseTheOwnersRevision(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            Reader student = f.reader(), neighbor = f.reader();
            student.ice(3, true);
            student.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            student.click(teacher);
            h.assertValueEqual(student.keys(), List.of(ICE + "complete", GRAD + "invite"),
                    "The stage-three report offers the exam immediately after the completion line at ordinary mana capacity");
            h.assertTrue(student.talks.size() == 1 && student.invites.isEmpty() && neighbor.talks.isEmpty() && student.messages.isEmpty(),
                    "The graduate alone receives one two-page conversation, without duplicate chat or the remote screen");
            var firstTalk = student.talks.getFirst();
            long first = student.notes().revision();
            neighbor.choose(firstTalk, 0);
            student.choose(firstTalk, 18);
            h.assertTrue(student.notes().stage() == Stage.INVITED, "Other players and unoffered choices cannot accept the invitation");
            student.choose(firstTalk, NpcDialogueChoicePayload.CLOSE);
            student.choose(firstTalk, 0);
            h.assertTrue(student.notes().stage() == Stage.INVITED && student.notes().revision() == first,
                    "Closing leaves the date untouched and a delayed acceptance of the closed conversation is ignored");
            student = f.reconnectGraduate(student);
            var unanswered = student.notes();
            h.assertTrue(unanswered.stage() == Stage.INVITED && unanswered.revision() == first && student.invites.isEmpty(),
                    "After disconnect the unanswered offer is in the journal without an automatic second popup");
            student.answer(Action.REINVITE, unanswered.revision(), 0);
            h.assertTrue(student.invites.isEmpty(), "A journal response cannot masquerade as the first automatic invitation");
            student.answer(Action.REINVITE, unanswered.revision(), 19);
            long reopened = student.invites.getFirst().revision();
            h.assertTrue(student.invites.getFirst().requestId() == 19 && reopened > first,
                    "The matching journal request returns its own token and the authoritative new revision");
            student.answer(Action.POSTPONE, reopened);
            h.assertTrue(student.notes().stage() == Stage.POSTPONED && student.keys().contains(GRAD + "postpone"), "Deferral is private and rebookable");
            student.answer(Action.ACCEPT, student.notes().revision());
            var booked = student.notes();
            h.assertTrue(booked.stage() == Stage.BOOKED && booked.appointmentDay() == 1 && student.keys().contains(GRAD + "accept"),
                    "The server's next-morning date reaches Course Notes through the response codec");
            student.answer(Action.CANCEL, booked.revision());
            var cancelled = student.notes();
            h.assertTrue(cancelled.stage() == Stage.POSTPONED && student.keys().contains(GRAD + "cancel"), "The journal confirms cancellation");
            student.answer(Action.ACCEPT, cancelled.revision());
            student.answer(Action.CANCEL, booked.revision());
            h.assertTrue(student.notes().stage() == Stage.BOOKED, "An old cancel packet cannot remove the fresh booking");
            neighbor.setItemInHand(InteractionHand.MAIN_HAND, ModContent.FIRE_TOME.get().getDefaultInstance());
            neighbor.click(teacher);
            h.assertTrue(neighbor.keys().contains(FIRE) && neighbor.invites.isEmpty() && neighbor.pages.isEmpty(),
                    "The neighbor can study fire throughout and receives none of the owner's private journal packets");
            teacher.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            f.world.setDayTime(24_001);
            h.assertTrue(student.notes().stage() == Stage.AT_HOME, "An unloaded teacher is not reported as already walking");
            f.world.setDayTime(27_000);
            var dimension = new PlayerEvent.PlayerChangedDimensionEvent(student, Level.NETHER, Level.OVERWORLD);
            GraduationExam.changedDimension(dimension);
            GraduationExam.changedDimension(dimension);
            h.assertTrue(student.notes().stage() == Stage.TEACHER_LATE
                            && student.hudCount(GRAD + "teacher_late") == 1
                            && DialogueChannelChecks.chatCount(student.messages, GRAD + "teacher_late") == 0
                            && neighbor.hudCount(GRAD + "teacher_late") == 0,
                    "Changing dimensions reconciles the absent teacher and delivers one private expiry notice");
            h.assertFalse(neighbor.keys().stream().anyMatch(key -> key.startsWith(GRAD)), "The neighbor receives no personal appointment messages");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void confirmedTeacherDepartureDisablesBookingUntilSheReturns(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            var student = f.reader();
            student.ice(4, true);
            student.click(teacher);
            long revision = student.notes().revision();
            teacher.remove(Entity.RemovalReason.KILLED);
            student.answer(Action.ACCEPT, revision);
            h.assertTrue(student.notes().stage() == Stage.NO_TEACHER
                    && GraduationExamData.get(f.world).entry(student.getUUID()).stage() == GraduationExamData.Stage.INVITED,
                    "A historical resident receipt cannot book an explicitly removed teacher");
            f.tutor(true);
            h.assertTrue(student.notes().stage() == Stage.INVITED, "The planned resident's actual return restores the invitation");
            student.answer(Action.ACCEPT, student.notes().revision());
            h.assertTrue(student.notes().stage() == Stage.BOOKED, "The player can book the returned teacher");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void missingTeacherBeforeFirstInvitationAndUnreadableRecordsHaveDistinctNotes(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var student = f.reader();
            student.ice(4, true);
            var teacher = f.tutor(true);
            h.assertTrue(GraduationExamData.existing(f.world) == null, "No invitation or calendar yet");
            teacher.remove(Entity.RemovalReason.KILLED);
            h.assertTrue(student.notes().stage() == Stage.NO_TEACHER, "A previous resident receipt cannot hide a missing teacher");
            f.tutor(true);
            h.assertTrue(student.notes().stage() == Stage.READY, "Returning resident makes the first invitation possible again");
            var invalid = new net.minecraft.nbt.CompoundTag();
            invalid.putInt("format", 431);
            f.world.getDataStorage().set(CALENDAR, GraduationExamData.load(invalid, f.world.registryAccess()));
            h.assertTrue(student.notes().stage() == Stage.CALENDAR_UNAVAILABLE,
                    "An unknown saved calendar cannot be presented as a ready first invitation");
            var farDate = new GraduationView(Stage.BOOKED, 1, 1004, 1000);
            var translated = (TranslatableContents) farDate.dayLabel().getContents();
            h.assertValueEqual(((Number) translated.getArgs()[0]).longValue(), 1004L, "The displayed day agrees with F3");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void gateTalkBeforeDawnKeepsTheOwnersMorningSeparateFromLaterBookings(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            Reader first = f.reader(), second = f.reader();
            for (Reader student : List.of(first, second)) {
                student.ice(4, true);
                student.click(teacher);
                student.answer(Action.ACCEPT, student.notes().revision());
            }
            f.postTick(21_999);
            var evening = first.notes();
            h.assertTrue(evening.stage() == Stage.BOOKED && dayKey(evening).equals(DAY_LABEL + "tomorrow")
                            && !GraduationExam.shouldWaitAtGate(teacher),
                    "Before departure time a tutor currently standing at the gate still has a future appointment");
            first = f.reconnectGraduate(first);
            f.postTick(22_000);
            var dawn = first.notes();
            h.assertTrue(dawn.stage() == Stage.WAIT_DAWN && dayKey(dawn).equals(DAY_LABEL + "at_dawn")
                            && GraduationExam.shouldWaitAtGate(teacher),
                    "Tick 22000 changes this coming morning's row when Roxy is already at the gate");
            f.postTick(23_999);
            first.click(teacher);
            h.assertTrue(first.keys().contains(GRAD + "before_dawn") && !first.keys().contains(GRAD + "met")
                    && first.notes().stage() == Stage.WAIT_DAWN, "The last night click tells the owner to wait until dawn");
            var laterAppointment = second.notes();
            h.assertTrue(laterAppointment.stage() == Stage.BOOKED && laterAppointment.appointmentDay() == 2
                    && dayKey(laterAppointment).equals(DAY_LABEL + "day_after")
                    && !second.keys().contains(GRAD + "before_dawn"), "The later student keeps a different appointment and private reply");
            first = f.reconnectGraduate(first);
            f.postTick(24_000);
            h.assertTrue(first.notes().stage() == Stage.AT_GATE, "At tick zero the teacher can receive today's owner");
            first.click(teacher);
            h.assertTrue(first.notes().stage() == Stage.MET && first.keys().contains(GRAD + "met"),
                    "The first click at dawn completes the same booking");
            f.postTick(26_999);
            h.assertTrue(GraduationExam.shouldWaitAtGate(teacher), "The teacher remains for the rest of the met morning");
            f.postTick(27_000);
            h.assertFalse(GraduationExam.shouldWaitAtGate(teacher), "The later student's reservation does not extend today's window");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationTrackedGate", timeoutTicks = 20_100)
    public static void loadedGateWithoutEntityTicksCountsActualDawnArrival(GameTestHelper h) {
        var remote = new ChunkPos(65_700 + remoteTest++ * 32, -65_700);
        UUID ticket = UUID.randomUUID();
        h.getLevel().getChunkSource().addRegionTicket(GATE_TICKET, remote, 0, ticket);
        awaitTrackedGate(h, remote, ticket);
    }

    private static void awaitTrackedGate(GameTestHelper h, ChunkPos chunk, UUID ticket) {
        var world = h.getLevel();
        boolean waiting = false;
        try {
            var holder = world.getChunkSource().chunkMap.getVisibleChunkIfPresent(chunk.toLong());
            if (holder == null || !(holder.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk)
                    || !world.areEntitiesLoaded(chunk.toLong())) {
                h.assertTrue(h.getTick() < 20_000, "The distant FULL-only ticket must admit entities before the test deadline");
                h.runAfterDelay(1, () -> awaitTrackedGate(h, chunk, ticket));
                waiting = true;
                return;
            }
            try (var f = new Fixture(h, chunk.getMiddleBlockPosition(96))) {
                f.installVillage();
                var teacher = f.tutor(true);
                var owner = f.reader(new GameProfile(UUID.randomUUID(), "G01Dawn"), h.absoluteVec(new Vec3(5.5, 2, 2.5)));
                owner.ice(4, true);
                UUID first = owner.getUUID(), later = UUID.randomUUID();
                var calendar = GraduationExamData.get(world);
                for (UUID student : List.of(first, later)) {
                    h.assertTrue(calendar.inviteOnce(student) && calendar.accept(student, calendar.entry(student).revision(), 6_000),
                            "Two separate mornings are reserved before dawn");
                }
                int entityTicks = teacher.tickCount;
                h.assertTrue(world.getEntity(teacher.getUUID()) == teacher && GraduationJourney.atGate(teacher)
                                && !world.isPositionEntityTicking(f.gate),
                        "Roxy stands at the planned gate in a tracked FULL chunk outside entity ticking range");
                for (long night : new long[]{22_000, 23_999}) {
                    f.postTick(night);
                    h.assertTrue(owner.notes().stage() == Stage.WAIT_DAWN && !calendar.entry(first).teacherArrived(),
                            "Standing at the gate before dawn is visible without certifying an in-window arrival");
                }
                f.postTick(24_000);
                h.assertTrue(calendar.entry(first).teacherArrived() && owner.notes().stage() == Stage.AT_GATE,
                        "The Overworld tick itself records the loaded teacher at dawn before the first journal request");
                f.postTick(26_999);
                h.assertTrue(world.getEntity(teacher.getUUID()) == teacher && teacher.tickCount == entityTicks
                                && !world.isPositionEntityTicking(f.gate),
                        "Observing the teacher neither ticks her nor promotes the FULL-only gate to entity ticking");
                f.postTick(27_000);
                var returned = new PlayerEvent.PlayerChangedDimensionEvent(owner, Level.NETHER, Level.OVERWORLD);
                GraduationExam.changedDimension(returned);
                GraduationExam.changedDimension(returned);
                h.assertTrue(owner.notes().stage() == Stage.LAPSED && owner.hudCount(GRAD + "lapsed") == 1
                                && DialogueChannelChecks.chatCount(owner.messages, GRAD + "lapsed") == 0
                                && owner.hudCount(GRAD + "teacher_late") == 0 && !owner.keys().contains(GRAD + "teacher_late"),
                        "The unclaimed visit produces exactly one owner-absence notice for the teacher shown at the gate");

                var yard = new ChunkPos(new BlockPos(f.plan.originX + 84, f.gate.getY(), f.plan.originZ + 50));
                h.assertFalse(world.getChunkSource().hasChunk(yard.x, yard.z), "The planned distant yard has no FULL ticket");
                teacher.setPos(Vec3.atBottomCenterOf(f.gate).add(1, 0, 0));
                f.postTick(48_000);
                h.assertFalse(calendar.entry(later).teacherArrived(), "Loading the planned teacher one block short is insufficient");
                teacher.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                f.postTick(48_001);
                h.assertFalse(calendar.entry(later).teacherArrived(), "A resident receipt cannot substitute for an unloaded teacher");
                var bystander = f.tutor(false);
                h.assertTrue(world.getEntity(bystander.getUUID()) == bystander, "A different Roxy remains loaded at the gate");
                f.postTick(50_999);
                h.assertFalse(calendar.entry(later).teacherArrived(), "A substitute teacher cannot produce arrival evidence");
                h.assertFalse(world.getChunkSource().hasChunk(yard.x, yard.z), "Looking for an absent Roxy cannot load her yard");
                bystander.discard();
                world.setDayTime(51_000);
                var lateTeacher = f.tutor(true);
                h.assertTrue(GraduationJourney.atGate(lateTeacher), "The planned teacher is physically present for the cutoff check");
                f.postTick(51_000);
                h.assertTrue(calendar.takeExpiryNotice(later) == GraduationExamData.Stage.TEACHER_LATE,
                        "The correct teacher first observed at tick 3000 cannot be credited for the expired window");
            }
            h.succeed();
        } finally {
            if (!waiting) world.getChunkSource().removeRegionTicket(GATE_TICKET, chunk, 0, ticket);
        }
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void oldMetJournalCanReserveOnlyASeparateContinuationMorning(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            var graduate = f.reader();
            var nextStudent = f.reader();
            graduate.ice(4, true);
            nextStudent.ice(4, true);
            // Actual S1 format, with no S2 grant. The record belongs only to the returning student.
            var tag = new net.minecraft.nbt.CompoundTag();
            var person = new net.minecraft.nbt.CompoundTag();
            person.putUUID("player", graduate.getUUID());
            person.putString("stage", "MET");
            person.putLong("day", -1);
            person.putLong("revision", 7);
            var people = new net.minecraft.nbt.ListTag();
            people.add(person);
            tag.putInt("format", 1);
            tag.put("players", people);
            f.world.getDataStorage().set(CALENDAR, GraduationExamData.load(tag, f.world.registryAccess()));
            var savedHistory = graduate.notes();
            h.assertTrue(savedHistory.stage() == Stage.MET_REBOOK && savedHistory.revision() == 7,
                    "The personal journal offers a first-section graduate a continuation rather than a free departure");
            nextStudent.click(teacher);
            nextStudent.answer(Action.ACCEPT, nextStudent.notes().revision());
            graduate.answer(Action.REBOOK, savedHistory.revision());
            graduate.answer(Action.REBOOK, savedHistory.revision());
            var booked = graduate.notes();
            h.assertTrue(booked.stage() == Stage.BOOKED && booked.appointmentDay() == 2 && nextStudent.notes().appointmentDay() == 1,
                    "Repeated real C2S requests cannot duplicate the continuation or move the other student's date");
            f.postTick(24_000);
            graduate.click(teacher);
            h.assertFalse(graduate.keys().contains(GRAD + "met") || GraduationExam.canDepart(graduate, teacher),
                    "Historical MET cannot take over the other student's physical teacher");
            nextStudent = f.reconnectGraduate(nextStudent);
            f.postTick(26_999);
            nextStudent.click(teacher);
            nextStudent.click(teacher);
            h.assertTrue(nextStudent.notes().stage() == Stage.MET && GraduationExam.canDepart(nextStudent, teacher),
                    "Meeting and its duplicate native click leave the one-use departure permit unspent");
            f.postTick(27_000);
            h.assertTrue(nextStudent.notes().stage() == Stage.MET_REBOOK && !GraduationExam.canDepart(nextStudent, teacher),
                    "The final-tick meeting is remembered when its second-click opportunity expires");
            graduate = f.reconnectGraduate(graduate);
            f.postTick(48_000);
            graduate.click(teacher);
            h.assertTrue(GraduationExam.canDepart(graduate, teacher) && graduate.notes().stage() == Stage.MET
                            && GraduationExamData.get(f.world).entry(graduate.getUUID()).day() == -1,
                    "The returning student meets on their own day and keeps the original saved meeting");
            Vec3 near = graduate.position();
            graduate.setPos(near.add(12, 0, 0));
            h.assertTrue(GraduationExam.consumeDeparture(graduate, teacher) == 0,
                    "A valid permit cannot start a trip from outside native conversation reach");
            graduate.setPos(near);
            h.assertTrue(GraduationExam.canDepart(graduate, teacher), "An out-of-range attempt did not spend the permit");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "graduationInteraction")
    public static void physicalMeetingRespectsTheOtherStudentsActiveDemonstration(GameTestHelper h) {
        try (var f = new Fixture(h)) {
            f.installVillage();
            var teacher = f.tutor(true);
            Reader owner = f.reader(), learner = f.reader();
            owner.ice(4, true);
            owner.click(teacher);
            owner.choose(owner.talks.getLast(), 0);
            f.world.setDayTime(24_000);
            teacher.setPos(Vec3.atBottomCenterOf(f.gate).add(1, 0, 0));
            owner = f.reconnectGraduate(owner);
            owner.click(teacher);
            h.assertTrue(owner.notes().stage() == Stage.AT_HOME && !owner.keys().contains(GRAD + "met"),
                    "An idle teacher short of the gate does not claim to be travelling or mark the owner as met");
            owner = f.reconnectGraduate(owner);
            teacher.setPos(Vec3.atBottomCenterOf(f.gate));
            teacher.setOnGround(true);
            teacher.setDeltaMovement(0.06, 0, 0);
            h.assertTrue(GraduationJourney.atGate(teacher) && owner.notes().stage() == Stage.AT_GATE,
                    "The actual admitted teacher stands on the planned gate's loaded supporting block");
            learner.getData(ModAttachments.KNOWLEDGE).learn(SpellCatalog.WATER_BOLT.id());
            learner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            learner.setShiftKeyDown(true);
            learner.click(teacher);
            h.assertTrue(IcicleLesson.isDemonstrating(teacher) && teacher.conversationPlayer() == learner
                    && learner.keys().contains(ICE + "watch"), "Stage-zero staff interaction starts the other student's real demonstration");
            owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.TRAINING_STAFF.get().getDefaultInstance());
            owner.setShiftKeyDown(true);
            owner.click(teacher);
            int messageCount = owner.talks.size();
            owner.click(teacher);
            h.assertTrue(owner.notes().stage() == Stage.MET && owner.keys().contains(GRAD + "met") && !owner.keys().contains(ICE + "done"),
                    "The owner's physical click takes the meeting branch ahead of ice teaching");
            h.assertTrue(owner.talks.size() == messageCount, "The successful meeting consumes the ordinary interaction cooldown");
            h.assertTrue(IcicleLesson.isDemonstrating(teacher) && teacher.conversationPlayer() == learner
                            && !learner.keys().contains(GRAD + "met") && learner.notes().stage() == Stage.LOCKED,
                    "Meeting and releasing the morning keeps the learner's demonstration, gaze, and private course state");
            h.assertTrue(GraduationExam.shouldWaitAtGate(teacher), "Roxy stays during the rest of the scheduled morning after meeting");
            f.world.setDayTime(27_000);
            h.assertFalse(GraduationExam.shouldWaitAtGate(teacher), "Roxy can return when the morning ends");
            teacher.remove(Entity.RemovalReason.KILLED);
            h.assertTrue(owner.notes().stage() == Stage.MET_UNAVAILABLE, "A completed meeting remains visible if the teacher later leaves");
        }
        h.succeed();
    }
}
