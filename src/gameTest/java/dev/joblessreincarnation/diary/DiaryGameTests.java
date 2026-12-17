package dev.joblessreincarnation.diary;

import com.mojang.authlib.GameProfile;
import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.encounter.PaulDuelProgress;
import dev.joblessreincarnation.naming.NamingChoice;
import dev.joblessreincarnation.naming.PlayerNaming;
import dev.joblessreincarnation.network.DiarySnapshotPayload;
import dev.joblessreincarnation.npc.GraduationExam;
import dev.joblessreincarnation.npc.GraduationExamData;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.roa.RoaProgress;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DiaryGameTests {
    private static final String BATCH = "personal_diary";
    private static final String HINT = "diary.jobless_reincarnation.hint.";

    private static final class Reader extends ServerPlayer implements AutoCloseable {
        final List<DiarySnapshotPayload> delivered = new ArrayList<>();

        Reader(GameTestHelper h) {
            super(h.getLevel().getServer(), h.getLevel(), new GameProfile(UUID.randomUUID(), "DiaryReader"),
                    ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { capture(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { capture(packet); }
            };
        }

        private void capture(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof DiarySnapshotPayload diary) {
                var buf = new FriendlyByteBuf(Unpooled.buffer());
                try {
                    DiarySnapshotPayload.STREAM_CODEC.encode(buf, diary);
                    delivered.add(DiarySnapshotPayload.STREAM_CODEC.decode(buf));
                } finally { buf.release(); }
            }
        }

        void name() { setData(ModAttachments.NAMING, new PlayerNaming(NamingChoice.DEFAULT, true)); }
        void login() {
            var event = new PlayerEvent.PlayerLoggedInEvent(this);
            StoryAdvancements.onLogin(event);
            PlayerDiary.login(event);
        }
        DiarySnapshotPayload last() { return delivered.getLast(); }
        List<String> ids() { return last().pages().stream().map(DiarySnapshotPayload.Page::id).toList(); }

        @Override public void close() {
            PlayerDiary.logout(new PlayerEvent.PlayerLoggedOutEvent(this));
            getAdvancements().stopListening();
            discard();
            removeFixture("advancements", getAdvancements());
            removeFixture("stats", getStats());
        }
        private void removeFixture(String name, Object expected) {
            try {
                var field = PlayerList.class.getDeclaredField(name);
                field.setAccessible(true);
                if (field.get(server.getPlayerList()) instanceof Map<?, ?> map && map.get(getUUID()) == expected) map.remove(getUUID());
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void bookWaitsForARealSlotAndItsReceiptSurvivesLossAndDeath(GameTestHelper h) {
        try (var reader = new Reader(h); var respawned = new Reader(h)) {
            var inventory = reader.getInventory();
            var tick = new PlayerTickEvent.Post(reader);
            PlayerDiary.tick(tick);
            h.assertTrue(inventory.getFreeSlot() == 0 && !reader.getData(ModAttachments.DIARY).issued(), "Naming precedes the first book");
            reader.name();
            reader.getAbilities().instabuild = true;
            for (int i = 0; i < inventory.items.size(); i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
            PlayerDiary.tick(tick);
            h.assertFalse(reader.getData(ModAttachments.DIARY).issued(), "A full creative bag never consumes the receipt");
            inventory.setItem(17, ItemStack.EMPTY);
            PlayerDiary.tick(tick);
            h.assertTrue(inventory.getItem(17).is(ModContent.DIARY.get()) && reader.getData(ModAttachments.DIARY).issued(), "First free slot gets one diary");
            inventory.setItem(17, ItemStack.EMPTY);
            PlayerDiary.tick(tick);
            h.assertTrue(inventory.getItem(17).isEmpty(), "Discarding the diary never replaces it");
            respawned.copyAttachmentsFrom(reader, true);
            PlayerDiary.tick(new PlayerTickEvent.Post(respawned));
            var receipt = respawned.getData(ModAttachments.DIARY);
            h.assertTrue(receipt.issued() && respawned.getInventory().getFreeSlot() == 0, "Actual death-copy keeps only the receipt");
            var saved = DiaryHistory.CODEC.encodeStart(NbtOps.INSTANCE, receipt).getOrThrow();
            h.assertValueEqual(DiaryHistory.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow(), receipt, "Receipt persists through NBT");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void futureMemoryIdsSurviveViewingWritingAndBookIssuance(GameTestHelper h) {
        var ids = new ArrayList<String>();
        ids.add("future:first");
        ids.add("first_spell");
        ids.add("future:first");
        for (int i = 0; i < DiaryFacts.Fact.values().length; i++) ids.add("future:page_" + i);
        var savedNames = new net.minecraft.nbt.ListTag();
        for (String id : ids) savedNames.add(net.minecraft.nbt.StringTag.valueOf(id));
        var tag = new CompoundTag();
        tag.put("memories", savedNames);
        tag.putBoolean("issued", true);
        var restored = DiaryHistory.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        h.assertTrue(restored.issued() && restored.memoryIds().equals(ids), "Keep every original name, its order and the issue receipt");
        var nodes = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var facts = new DiaryFacts(Set.of(DiaryFacts.Fact.FIRST_SPELL, DiaryFacts.Fact.WATER_COURSE), Set.of());
        var extended = nodes.remember(restored, facts);
        var expected = new ArrayList<>(ids);
        expected.add("water_course");
        h.assertValueEqual(extended.memoryIds(), expected, "New known facts append after all saved IDs");
        h.assertValueEqual(nodes.view(extended, facts).pages().stream().map(DiarySnapshotPayload.Page::id).toList(),
                List.of("first_spell", "water_course"), "Only currently defined pages go to the player");
        var encoded = DiaryHistory.CODEC.encodeStart(NbtOps.INSTANCE, extended).getOrThrow();
        h.assertValueEqual(DiaryHistory.CODEC.parse(NbtOps.INSTANCE, encoded).getOrThrow(), extended, "Round trip includes unknown entries");
        try (var owner = new Reader(h)) {
            owner.name();
            owner.setData(ModAttachments.DIARY, extended);
            PlayerDiary.tryIssue(owner);
            h.assertValueEqual(owner.getInventory().getFreeSlot(), 0, "An issued book is not issued again");
            owner.setData(ModAttachments.DIARY, new DiaryHistory(expected, false));
            PlayerDiary.tryIssue(owner);
            h.assertTrue(owner.getData(ModAttachments.DIARY).issued() && owner.getData(ModAttachments.DIARY).memoryIds().equals(expected),
                    "Issuing a first book also preserves opaque IDs");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void privateMemoriesBackfillQuietlyAndBothEntrancesAgree(GameTestHelper h) {
        try (var owner = new Reader(h); var peer = new Reader(h)) {
            peer.name();
            StoryAdvancements.onSylphietteConversation(owner);
            owner.login();
            h.assertValueEqual(owner.ids(), List.of("meet_sylphiette"), "An older save can remember an actual meeting before answering the naming screen");
            h.assertValueEqual(owner.last().advice().orElseThrow().textKey(), HINT + "quiet", "A late reader has a location-free fallback");
            owner.name();
            PlayerDiary.sync(owner);
            peer.login();
            h.assertValueEqual(owner.ids(), List.of("birth", "meet_sylphiette"), "An older personal milestone quietly backfills");
            h.assertFalse(owner.last().announce(), "Backfill is quiet");
            h.assertValueEqual(peer.ids(), List.of("birth"), "The other player starts with only their own entry");
            int peerPackets = peer.delivered.size();
            var sword = owner.server.getAdvancements().get(StoryAdvancements.FIRST_SWORD_LESSON);
            owner.getAdvancements().award(sword, "recognized");
            PlayerDiary.sync(owner);
            h.assertValueEqual(owner.ids(), List.of("birth", "meet_sylphiette", "first_sword_lesson"), "A late side branch appends without its earlier magic nodes");
            h.assertTrue(owner.last().announce(), "A live addition announces once");
            owner.getAdvancements().revoke(sword, "recognized");
            PlayerDiary.sync(owner);
            var journal = owner.last();
            h.assertFalse(journal.announce() || journal.openBook(), "Journal refresh sends no repeated event");
            h.assertTrue(owner.ids().contains("first_sword_lesson"), "An observed memory survives loss of the source fact");
            owner.setItemInHand(InteractionHand.MAIN_HAND, ModContent.DIARY.get().getDefaultInstance());
            ModContent.DIARY.get().use(owner.level(), owner, InteractionHand.MAIN_HAND);
            h.assertTrue(owner.last().openBook() && !owner.last().announce() && owner.last().revision() > journal.revision(),
                    "Book click requests one open on a fresh revision");
            h.assertValueEqual(owner.last().pages(), journal.pages(), "Both entrances return the same pages");
            h.assertValueEqual(owner.last().advice(), journal.advice(), "Both entrances return the same advice");
            h.assertValueEqual(peer.delivered.size(), peerPackets, "The other connection receives no owner update or open request");
            PlayerDiary.logout(new PlayerEvent.PlayerLoggedOutEvent(owner));
            StoryAdvancements.onSylphietteFirstLesson(owner);
            owner.login();
            h.assertTrue(owner.ids().contains("sylphiette_first_lesson") && !owner.last().announce(), "Reconnect quietly reconciles all existing facts");
        }
        h.succeed();
    }

    private static DiaryFacts roaFacts(RoaProgress progress) {
        var earned = EnumSet.noneOf(DiaryFacts.Fact.class);
        DiaryFacts.addRoaFacts(earned, progress);
        return new DiaryFacts(earned, Set.of());
    }

    private static void checkRouteHint(GameTestHelper h, RoaProgress progress, boolean ready, boolean aboard, String expected) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var earned = EnumSet.of(DiaryFacts.Fact.PAUL_DUEL, DiaryFacts.Fact.GRADUATION);
        DiaryFacts.addRoaFacts(earned, progress);
        var base = Set.of(DiaryFacts.When.ALWAYS, DiaryFacts.When.GRADUATED);
        var now = new DiaryFacts(earned, DiaryFacts.journeyAdvice(base, progress, true, ready, aboard));
        var history = table.remember(DiaryHistory.EMPTY, now);
        var snapshot = table.view(history, now);
        h.assertTrue(table.remember(history, now) == history, "Route hints cannot add duplicate memories");
        if (expected.isEmpty()) {
            h.assertTrue(snapshot.advice().isEmpty(), "No unrelated tasks while riding or waiting to board");
        } else {
            h.assertValueEqual(snapshot.advice().orElseThrow(),
                    new DiarySnapshotPayload.Advice(snapshot.pages().getLast().id(), HINT + expected), "Route advice for " + progress.stage());
        }
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void theJourneySuggestsOnlyTheReadersNextAction(GameTestHelper h) {
        var trip = UUID.randomUUID();
        var invited = RoaProgress.EMPTY;
        checkRouteHint(h, invited, false, false, "roa_prepare");
        checkRouteHint(h, invited.visit(), true, false, "roa_paul");
        checkRouteHint(h, invited.depart(), true, false, "");
        var coach = invited.depart().board(new RoaProgress.Ride(trip, RoaProgress.Line.ESCORT));
        checkRouteHint(h, coach, true, false, "");
        checkRouteHint(h, coach, true, true, "roa_letter");
        checkRouteHint(h, coach.interrupt(trip), true, false, "roa_retry");
        checkRouteHint(h, coach.visit().interrupt(trip), true, false, "roa_retry");
        var moving = coach.readLetter(trip);
        checkRouteHint(h, moving, true, true, "");
        checkRouteHint(h, moving.interrupt(trip), true, false, "roa_retry");
        checkRouteHint(h, moving.visit().interrupt(trip), true, false, "roa_retry_city");
        var gate = moving.arrive(trip);
        checkRouteHint(h, gate, true, false, "roa_gate");
        checkRouteHint(h, gate.admit(), true, false, "roa_meet");
        var challenge = gate.admit().challenge();
        checkRouteHint(h, challenge, true, false, "roa_magic");
        checkRouteHint(h, challenge.showMagic(), true, false, "roa_accept");
        var tutor = challenge.showMagic().appoint();
        checkRouteHint(h, tutor, true, false, "roa_lesson");
        var partial = tutor;
        for (int n = 1; n <= 5; n++) {
            partial = partial.finish(1 << (n - 1));
            checkRouteHint(h, partial, true, false, n < 5 ? "roa_basic_" + n : "roa_sunday");
        }
        checkRouteHint(h, tutor.board(new RoaProgress.Ride(trip, RoaProgress.Line.TO_BUENA)), true, false, "");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void aVisitIsNotAnInvitationAndTheExamKeepsPriority(GameTestHelper h) {
        var old = Set.of(DiaryFacts.When.ALWAYS, DiaryFacts.When.PRACTICE);
        h.assertValueEqual(DiaryFacts.journeyAdvice(old, RoaProgress.EMPTY.visit(), false, true, false), old,
                "Neither a visit nor a book entry is a victory receipt");
        for (var when : List.of(DiaryFacts.When.BOOKED, DiaryFacts.When.BEFORE_DAWN, DiaryFacts.When.AT_GATE,
                DiaryFacts.When.DEPART, DiaryFacts.When.DEMONSTRATING, DiaryFacts.When.EXAMINING,
                DiaryFacts.When.GIFT_PENDING, DiaryFacts.When.TEACHER_RETURNING)) {
            var exam = Set.of(DiaryFacts.When.ALWAYS, when);
            h.assertValueEqual(DiaryFacts.journeyAdvice(exam, RoaProgress.EMPTY, true, true, false), exam, "Preserve " + when);
        }
        try (var legacy = new Reader(h)) {
            legacy.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
            legacy.login();
            h.assertFalse(legacy.last().advice().map(a -> a.textKey().startsWith(HINT + "roa_")).orElse(false),
                    "No invitation in a world without an admitted city");
            h.assertFalse(legacy.hasData(ModAttachments.ROA), "No journey is created by reading");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void visitingRoaFirstKeepsItsPlaceAcrossSaveAndLaterDeparture(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        h.assertTrue(roaFacts(RoaProgress.EMPTY).earned().isEmpty(), "Missing progress earns no page");
        h.assertValueEqual(roaFacts(RoaProgress.EMPTY.depart()).earned(), Set.of(DiaryFacts.Fact.ROA_DEPARTURE),
                "Leaving home does not prove arrival");
        var walk = RoaProgress.EMPTY.visit();
        var arrival = roaFacts(walk);
        var visited = table.remember(DiaryHistory.EMPTY, arrival);
        h.assertValueEqual(visited.memoryIds(), List.of("roa_arrival"), "Walking to the city earns only arrival");
        h.assertTrue(table.view(visited, arrival).advice().isEmpty(), "Arrival supplies no hint of its own");
        var saved = DiaryHistory.CODEC.encodeStart(NbtOps.INSTANCE, visited).getOrThrow();
        var restored = DiaryHistory.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
        var trip = UUID.randomUUID();
        var coach = walk.depart().board(new RoaProgress.Ride(trip, RoaProgress.Line.ESCORT));
        var left = table.remember(restored, roaFacts(coach));
        h.assertValueEqual(left.memoryIds(), List.of("roa_arrival", "roa_departure"), "The invitation remains possible after visiting");
        var admitted = coach.readLetter(trip).arrive(trip).admit();
        h.assertTrue(table.remember(left, roaFacts(admitted)) == left, "Reading the letter and entering the estate do not confer employment");
        var challenge = admitted.challenge();
        var shown = challenge.showMagic();
        h.assertTrue(table.remember(left, roaFacts(challenge)) == left && table.remember(left, roaFacts(shown)) == left,
                "The challenge and magic demonstration precede the appointment");
        var tutor = shown.appoint();
        var hired = table.remember(left, roaFacts(tutor));
        h.assertValueEqual(hired.memoryIds(), List.of("roa_arrival", "roa_departure", "roa_tutor"), "Appointment alone grants no lesson");
        var history = table.remember(hired, roaFacts(tutor.finish(1)));
        h.assertTrue(table.remember(history, roaFacts(tutor.finish(1).finish(2))) == history, "Later lessons do not duplicate the first");
        h.assertValueEqual(history.memoryIds(), List.of("roa_arrival", "roa_departure", "roa_tutor", "roa_first_lesson"),
                "A later escort cannot move or repeat the earlier arrival");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void roaPagesPreserveTheOldDiaryAndItsPersonalAdvice(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var prior = EnumSet.range(DiaryFacts.Fact.BIRTH, DiaryFacts.Fact.GRADUATION);
        var old = new DiaryFacts(prior, Set.of(DiaryFacts.When.GRADUATED));
        var history = table.remember(DiaryHistory.EMPTY, old);
        var pages = table.view(history, old).pages();
        h.assertValueEqual(pages.size(), 16, "The previous diary has sixteen pages");
        var all = new DiaryFacts(EnumSet.range(DiaryFacts.Fact.BIRTH, DiaryFacts.Fact.ROA_FIRST_LESSON), old.conditions());
        var extended = table.remember(history, all);
        var view = table.view(extended, all);
        h.assertValueEqual(view.pages().subList(0, 16), pages, "The existing pages keep their order and text");
        var ids = List.of("roa_departure", "roa_arrival", "roa_tutor", "roa_first_lesson");
        var expected = ids.stream().map(id -> {
            String key = "diary.jobless_reincarnation." + id + ".";
            return new DiarySnapshotPayload.Page(id, key + "title", List.of(key + "line1", key + "line2"));
        }).toList();
        h.assertValueEqual(view.pages().subList(16, view.pages().size()), expected, "Simultaneous discoveries use table order");
        h.assertValueEqual(view.advice().orElseThrow(), new DiarySnapshotPayload.Advice("roa_first_lesson", HINT + "after_graduation"),
                "Existing graduation advice follows the last page");
        try (var owner = new Reader(h); var peer = new Reader(h)) {
            peer.setData(ModAttachments.PAUL_DUEL_PROGRESS, new PaulDuelProgress(true));
            peer.login();
            h.assertTrue(peer.ids().contains("paul_duel") && peer.ids().stream().noneMatch(ids::contains),
                    "A previous duel victory alone grants no Roa memory");
            h.assertFalse(peer.hasData(ModAttachments.ROA), "Reading an older diary never creates a journey receipt");
            int before = peer.delivered.size();
            owner.setData(ModAttachments.DIARY, history);
            var trip = UUID.randomUUID();
            var taught = RoaProgress.EMPTY.depart().board(new RoaProgress.Ride(trip, RoaProgress.Line.ESCORT))
                    .readLetter(trip).arrive(trip).admit().challenge().showMagic().appoint().finish(1);
            owner.setData(ModAttachments.ROA, taught);
            owner.login();
            h.assertValueEqual(owner.last().pages(), view.pages(), "The private snapshot carries all twenty saved pages");
            h.assertValueEqual(owner.getData(ModAttachments.DIARY).memoryIds(), extended.memoryIds(), "The owner's milestones append once");
            h.assertFalse(owner.last().announce(), "Restoring a diary is quiet");
            PlayerDiary.openBook(owner);
            h.assertTrue(owner.last().openBook() && owner.last().pages().equals(view.pages()), "Both entrances show the same memories");
            h.assertValueEqual(peer.delivered.size(), before, "A peer never receives the owner's book");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void observingAnExpiredBookingLeavesTheCalendarForItsOwner(GameTestHelper h) {
        var world = h.getLevel().getServer().overworld();
        var previous = GraduationExamData.existing(world);
        var calendar = new GraduationExamData();
        try (var reader = new Reader(h)) {
            var id = reader.getUUID();
            calendar.inviteOnce(id);
            calendar.accept(id, calendar.entry(id).revision(), world.getDayTime() - 72_000);
            world.getDataStorage().set("jobless_graduation_exam", calendar);
            var before = calendar.save(new CompoundTag(), world.registryAccess());
            PlayerDiary.sync(reader);
            h.assertTrue(reader.ids().contains("exam_invitation"), "Diary reads the personal invitation even with an unusable destination");
            h.assertValueEqual(calendar.save(new CompoundTag(), world.registryAccess()), before, "Reading leaves the overdue appointment and all receipts intact");
            h.assertTrue(calendar.takeExpiryNotice(id) == null, "Reading never creates a story notice");
            GraduationExam.view(reader);
            h.assertTrue(calendar.entry(id).stage() == GraduationExamData.Stage.TEACHER_LATE, "The ordinary exam view still settles the overdue booking");
        } finally { world.getDataStorage().set("jobless_graduation_exam", previous); }
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void latestAdviceFollowsTheGateAndReturnWithoutInventingAPage(GameTestHelper h) {
        var table = DiaryNodes.current(h.getLevel().getServer().getResourceManager());
        var facts = Set.of(DiaryFacts.Fact.BIRTH, DiaryFacts.Fact.FIRST_SPELL, DiaryFacts.Fact.EXAM_INVITATION);
        var exam = new GraduationView(GraduationView.Stage.AT_GATE, 4, 8, 8);
        var now = new DiaryFacts(facts, DiaryFacts.suggestions(facts, exam, true, true));
        var history = table.remember(DiaryHistory.EMPTY, now);
        // A new out-of-order memory becomes the physical last page, even during a current appointment.
        var more = Set.of(DiaryFacts.Fact.MIRE_SLOW);
        history = table.remember(history, new DiaryFacts(more, Set.of()));
        var gate = table.view(history, now);
        h.assertValueEqual(gate.advice().orElseThrow(), new DiarySnapshotPayload.Advice("mire_slow", HINT + "gate"), "Advice is attached to the newest page");
        var returning = new GraduationView(GraduationView.Stage.BOOKED, 4, 8, 7, true, true);
        var revised = table.view(history, new DiaryFacts(facts, DiaryFacts.suggestions(facts, returning, true, true)));
        h.assertValueEqual(revised.pages(), gate.pages(), "A teacher's return never creates a memory");
        h.assertValueEqual(revised.advice().orElseThrow().textKey(), HINT + "returning", "Current return supersedes the meeting suggestion");
        var missing = table.view(history, new DiaryFacts(facts, DiaryFacts.suggestions(facts, exam, false, false)));
        h.assertValueEqual(missing.advice().orElseThrow().textKey(), HINT + "practice", "A missing village cannot point to its gate, yard or tree");
        h.succeed();
    }

    @GameTest(template = "empty", batch = BATCH)
    public static void tableAndWireRejectUnknownOrOversizedData(GameTestHelper h) throws IOException {
        String row = """
                {"id":"birth","order":1,"fact":"birth","title":"diary.jobless_reincarnation.birth.title",
                "lines":["diary.jobless_reincarnation.birth.line1"],"hints":[{"when":"always","text":"diary.jobless_reincarnation.hint.quiet"}]}
                """;
        String data = "{\"version\":1,\"nodes\":[" + row + "]}";
        DiaryNodes.parse(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
        for (String invalid : List.of(data.replace("\"version\":1", "\"version\":2"), data.replace("\"always\"", "\"run_command\""),
                data.replace("\"fact\":\"birth\"", "\"fact\":\"any_player\""), data.replace(row, row + "," + row), data + " ".repeat(65_536))) {
            boolean rejected = false;
            try { DiaryNodes.parse(new ByteArrayInputStream(invalid.getBytes(StandardCharsets.UTF_8))); }
            catch (IllegalArgumentException expected) { rejected = true; }
            h.assertTrue(rejected, "Malformed or oversized node table is rejected as a unit");
        }
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            wire.writeVarLong(1);
            wire.writeVarInt(DiarySnapshotPayload.MAX_PAGES + 1);
            boolean rejected = false;
            try { DiarySnapshotPayload.STREAM_CODEC.decode(wire); }
            catch (IllegalArgumentException expected) { rejected = true; }
            h.assertTrue(rejected, "Oversized wire collection is rejected before allocating or reading page elements");
        } finally { wire.release(); }
        h.succeed();
    }

    private DiaryGameTests() {}
}
