package dev.joblessreincarnation.roa;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.advancement.StoryAdvancements;
import dev.joblessreincarnation.gametest.DialogueChannelChecks;
import dev.joblessreincarnation.network.NpcDialoguePayload;
import dev.joblessreincarnation.network.RoaWaypointPayload;
import dev.joblessreincarnation.npc.NpcDialogues;
import dev.joblessreincarnation.registry.ModAttachments;
import dev.joblessreincarnation.registry.ModContent;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageData;
import dev.joblessreincarnation.worldgen.buena.BuenaVillageLayout;
import dev.joblessreincarnation.worldgen.buena.BuenaVillagePlan;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironment;
import dev.joblessreincarnation.worldgen.roa.RoaEnvironmentData;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real Sunday choices and packets. Supply controlled feet to the server arrival gate on a loaded, flat stage. */
@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SundayArrivalGameTests {
    private static final String ERA_NAME = "jobless_roa_era";
    private static final SavedData.Factory<RoaEra> ERA = new SavedData.Factory<>(() -> new RoaEra(new CompoundTag()),
            (tag, lookup) -> new RoaEra(tag));
    private static final String DIALOGUE = "dialogue.jobless_reincarnation.roa_";
    private static final String RETURNED = "message.jobless_reincarnation.roa_event.returned";

    @GameTest(template = "graduation_road", rotationSteps = 1, skyAccess = true, batch = "roaSundayArrival")
    public static void bookshopWaitsForMovingOwnerAndTheLedgerSurvivesReload(GameTestHelper h) throws ReflectiveOperationException {
        try (var f = new Outing(h)) {
            f.install();
            f.headToBooks();
            Vec3 start = f.books.add(-2.55, 0, 1);
            // In the failed take both companions were already reachable as the player kept moving.
            for (int i = 0; i < 8; ++i) {
                f.owner.stand(start.add(.215 * i, 0, 0));
                h.assertTrue(f.canSpeak(), "The stop remains in range throughout the moving sample");
                f.sample();
                h.assertTrue(f.count(DIALOGUE + "sunday.bookshop.notice") == 0 && RoaEvent.attending(f.owner),
                        "No bookshop TALK or cancellation while the player is still walking");
            }

            // A short pause interrupted by another step counts from the new position.
            for (int i = 0; i < 3; ++i) f.sample();
            f.owner.stand(f.books.add(-.55, 0, 1));
            f.holdUntilTalk("sunday.bookshop.notice");
            h.assertTrue(f.count(DIALOGUE + "sunday.bookshop.notice") == 1
                    && f.owner.turns.getLast().npcUuid().equals(f.eris.getUUID()), "The original Eris opens one shop turn");
            f.tickDirector();
            h.assertTrue(NpcDialogues.reading(f.owner) && RoaEvent.attending(f.owner),
                    "The stopped player keeps the real turn");
            h.assertValueEqual(f.reopenedStudy(), RoaStudy.EMPTY, "Saving at the shop does not record the outing as complete");

            f.owner.choose("sunday.bookshop.choice_salary");
            f.owner.choose("event.next");
            h.assertTrue(f.owner.received.stream().anyMatch(p -> p instanceof RoaWaypointPayload route && !route.clear()
                    && route.target().equals(SceneSite.STUDY.destination(f.city))), "The bookshop opens the real return leg");
            f.standAt(SceneSite.STUDY);
            h.assertTrue(f.books.distanceTo(f.study) > 64, "The return really crosses the narration distance");
            f.holdUntilTalk("sunday.ledger.eris");
            f.owner.choose("event.read_ledger");
            var read = f.owner.turns.getLast();
            int finish = read.choices().indexOf(RoaEvent.say("sunday.ledger.choice_finish"));
            h.assertTrue(finish >= 0, "The actual book pages offer the final receipt");
            f.owner.choose("sunday.ledger.choice_finish");
            f.owner.send(read, finish);
            h.assertTrue(f.count("message.jobless_reincarnation.roa_sunday.done") == 1 && !RoaEvent.reserved(f.world)
                    && StoryAdvancements.hasCompleted(f.owner, StoryAdvancements.ROA_SUNDAY), "One accepted ledger and one receipt");
            h.assertValueEqual(f.reopenedStudy().checkpoint(), RoaStudy.Checkpoint.LEDGER,
                    "Reload from the saved player NBT preserves the completed outing");
            var next = RoaEvent.invitation(f.owner, f.eris);
            h.assertTrue(next != null && DialogueChannelChecks.contains(next.label(), DIALOGUE + "banquet.offer.choice"),
                    "A finished ledger cannot be booked as another Sunday");
        }
        h.succeed();
    }

    @GameTest(template = "graduation_road", rotationSteps = 1, skyAccess = true, batch = "roaSundayCancel")
    public static void leavingRangeOrLoggingOutDoesNotCompleteSunday(GameTestHelper h) throws ReflectiveOperationException {
        try (var f = new Outing(h)) {
            f.install();
            f.headToBooks();
            // Arrive already stopped. Check that ordinary reach and CLOSE still govern an open menu.
            f.holdUntilTalk("sunday.bookshop.notice");
            var closed = f.owner.turns.getLast();
            f.owner.stand(f.books.add(6, 0, 0));
            h.assertFalse(NpcDialogues.validSpeaker(f.owner, f.eris), "The player has actually left conversation reach");
            NpcDialogues.tick(f.tickEvent());
            f.tickDirector();
            f.owner.send(closed, 0);
            h.assertTrue(f.owner.received.stream().anyMatch(p -> p instanceof NpcDialoguePayload frame
                    && frame.mode() == NpcDialoguePayload.Mode.CLOSE && frame.sessionId().equals(closed.sessionId())),
                    "The real turn was closed and a late reply cannot reopen it");
            f.returned(1);
            h.assertTrue(RoaEstate.actor(f.world, true) == f.eris && RoaEstate.actor(f.world, false) == f.guide
                    && SceneSite.STUDY.near(f.city, f.eris.position(), 4.5) && SceneSite.STUDY.near(f.city, f.guide.position(), 4.5)
                    && f.guide.distanceTo(f.owner) > 64 && f.eris.distanceTo(f.owner) > 64,
                    "Both original actors have returned to the distant study");
            h.assertValueEqual(f.reopenedStudy(), RoaStudy.EMPTY, "No receipt when the player leaves the open conversation");

            f.headToBooks();
            f.sample();
            f.owner.stand(Vec3.atBottomCenterOf(f.city.offset(85, 4, 72)).add(160, 0, 0));
            f.tickDirector();
            f.returned(2);
            h.assertValueEqual(f.count(DIALOGUE + "sunday.bookshop.notice"), 1L,
                    "Leaving the broader outing boundary before opening does not send a late menu");

            f.headToBooks();
            f.sample();
            var logout = new PlayerEvent.PlayerLoggedOutEvent(f.owner);
            f.owner.disconnect();
            RoaEvent.logout(logout);
            NpcDialogues.logout(logout);
            f.tickDirector();
            h.assertFalse(RoaEvent.reserved(f.world), "Logging out during the settle releases the pair");
            h.assertValueEqual(f.count(RETURNED), 2L, "No stale return notice is sent to a disconnected player");
            h.assertFalse(StoryAdvancements.hasCompleted(f.owner, StoryAdvancements.ROA_SUNDAY),
                    "No interrupted path unlocks the advancement");
            h.assertValueEqual(f.reopenedStudy(), RoaStudy.EMPTY, "Reopen has no live outing or invented ledger");
        }
        h.succeed();
    }

    private static final class Outing implements AutoCloseable {
        final GameTestHelper h;
        final ServerLevel world;
        final BlockPos city;
        final Vec3 study, books;
        final Map<RandomState, RoaEnvironment> admitted;
        final RandomState generator;
        final RoaEnvironment previousEnvironment;
        final BuenaVillageData previousVillage;
        final RoaEra previousEra;
        final BuenaVillagePlan village;
        final RoaEnvironment environment;
        BanquetGameTests.Guest owner;
        RoaActor eris, guide;
        RoaEvent event;
        long now;

        @SuppressWarnings("unchecked")
        Outing(GameTestHelper h) throws ReflectiveOperationException {
            this.h = h;
            world = h.getLevel();
            h.assertTrue(world.getServer() instanceof GameTestServer && !RoaEvent.reserved(world)
                    && RoaEstate.actor(world, true) == null && RoaEstate.actor(world, false) == null,
                    "This disposable fixture needs its own pair");
            // The rotated 42 by 161 graduation template keeps all three stops in ticking chunks.
            var classroom = h.absolutePos(new BlockPos(13, 5, 130));
            city = classroom.offset(-62, -4, -58);
            study = Vec3.atBottomCenterOf(classroom);
            books = Vec3.atBottomCenterOf(SceneSite.BOOKSHOP.destination(city));
            var sample = RoaRoutesGameTests.sample(city.subtract(new BlockPos(177, 72, -651)));
            var layout = BuenaVillageLayout.forNewWorld(world.getServer().getResourceManager(), world.getStructureManager());
            village = BuenaVillagePlan.assess(world.getSeed(), sample.villageOriginX(), sample.villageOriginZ(),
                    classroom, layout, (x,z) -> new BuenaVillagePlan.Column(classroom.getY() - 1, true),
                    world.getMinBuildHeight(), world.getMaxBuildHeight());
            h.assertTrue(village != null && village.matches(layout), "A valid saved village for the isolated city");
            environment = new RoaEnvironment(1, world.getSeed(), village.id, village.originX, village.originZ,
                    village.layoutVersion.key, village.layoutHash, sample.landmarks());
            // The flat test dimension is not generated with Fittoa. Substitute only its admitted environment
            // while running synchronously, as in RoaBiomeGameTests. No generated chunk or saved file is imported.
            var field = RoaEnvironmentData.class.getDeclaredField("ACTIVE");
            field.setAccessible(true);
            admitted = (Map<RandomState, RoaEnvironment>) field.get(null);
            generator = world.getChunkSource().randomState();
            previousEnvironment = admitted.get(generator);
            previousVillage = BuenaVillageData.get(world);
            previousEra = world.getDataStorage().get(ERA, ERA_NAME);
            now = world.getGameTime();
        }

        void install() {
            for (var site : List.of(SceneSite.STUDY, SceneSite.MARKET, SceneSite.BOOKSHOP)) {
                var mark = site.destination(city);
                for (var cell : BlockPos.betweenClosed(mark.offset(-4, 0, -3), mark.offset(7, 0, 3))) {
                    world.setBlock(cell.below(), Blocks.STONE.defaultBlockState(), 2);
                    world.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
                    world.setBlock(cell.above(), Blocks.AIR.defaultBlockState(), 2);
                }
            }
            var tag = new CompoundTag();
            tag.putInt("format", BuenaVillageData.FORMAT);
            tag.putBoolean("eligible", true);
            tag.put("plan", village.save());
            world.getDataStorage().set(BuenaVillageData.NAME, BuenaVillageData.load(tag, world.registryAccess()));
            world.getDataStorage().set(ERA_NAME, RoaEra.initial(village.id));
            admitted.put(generator, environment);

            owner = new BanquetGameTests.Guest(world, study);
            owner.setGameMode(GameType.SURVIVAL);
            owner.setData(ModAttachments.ROA_STUDY, RoaStudy.EMPTY);
            eris = actor(true);
            guide = actor(false);
        }

        private RoaActor actor(boolean student) {
            var type = student ? ModContent.ROA_ERIS : ModContent.ROA_GHISLAINE;
            var actor = type.get().create(world);
            actor.setNoAi(true);
            actor.setUUID(UUID.nameUUIDFromBytes(("jobless_reincarnation:estate/" + world.getSeed()
                    + "/" + (student ? "student" : "guide")).getBytes(StandardCharsets.UTF_8)));
            SceneSite.place(actor, SceneSite.STUDY.mark(city, student));
            h.assertTrue(world.addFreshEntity(actor), "Original estate actor added");
            return actor;
        }

        void standAt(SceneSite site) {
            Vec3 feet = Vec3.atBottomCenterOf(site.destination(city));
            owner.stand(feet);
            SceneSite.place(eris, site.mark(city, true));
            SceneSite.place(guide, site.mark(city, false));
            if (site == SceneSite.BOOKSHOP) {
                // Keep the guide clear of the path used for the moving arrival.
                SceneSite.place(guide, site.destination(city).offset(-1, 0, -1));
            }
        }

        void headToBooks() {
            standAt(SceneSite.STUDY);
            var offer = RoaEvent.invitation(owner, eris);
            h.assertTrue(offer != null && DialogueChannelChecks.contains(offer.label(), DIALOGUE + "sunday.offer.choice"),
                    "The pre-ledger resident can start a fresh Sunday");
            event = null;
            RoaEvent.reserve(owner, eris, RoaStudy.read(owner), (p, origin, e, g) -> event = new Sunday(p, origin, e, g));
            h.assertTrue(event != null && RoaEvent.attending(owner), "Reserve with the real Sunday director");
            owner.choose("sunday.start.choice_go");
            standAt(SceneSite.MARKET);
            holdUntilTalk("sunday.market.prompt");
            owner.choose("event.next");
            owner.choose("sunday.market.choice_hint");
            owner.choose("event.next");
            standAt(SceneSite.BOOKSHOP);
        }

        boolean canSpeak() {
            return NpcDialogues.validSpeaker(owner, eris) && NpcDialogues.validSpeaker(owner, guide)
                    && owner.canInteractWithEntity(eris, -.2) && owner.canInteractWithEntity(guide, -.2);
        }

        void sample() { event.walk(++now, null); }

        void holdUntilTalk(String key) {
            long before = count(DIALOGUE + key);
            h.assertTrue(canSpeak(), "Two stationary companions within reach for " + key);
            for (int i = 0; i < 5; ++i) {
                sample();
                h.assertTrue(count(DIALOGUE + key) == before, "No early dialogue for " + key);
            }
            sample();
            h.assertTrue(count(DIALOGUE + key) == before + 1 && NpcDialogues.reading(owner), "A real dialogue for " + key);
        }

        ServerTickEvent.Post tickEvent() { return new ServerTickEvent.Post(() -> true, world.getServer()); }
        void tickDirector() { RoaEvent.tickEvents(tickEvent()); }

        long count(String key) {
            return owner.received.stream().filter(NpcDialoguePayload.class::isInstance).map(NpcDialoguePayload.class::cast)
                    .filter(p -> DialogueChannelChecks.hasPage(p, key)).count();
        }

        void returned(long expected) {
            h.assertFalse(RoaEvent.reserved(world), "The interrupted outing releases the pair");
            var messages = owner.received.stream().filter(NpcDialoguePayload.class::isInstance).map(NpcDialoguePayload.class::cast)
                    .filter(p -> DialogueChannelChecks.hasPage(p, RETURNED)).toList();
            h.assertTrue(messages.size() == expected && messages.getLast().mode() == NpcDialoguePayload.Mode.NARRATION
                    && messages.getLast().npcId() == -1 && messages.getLast().choices().isEmpty(),
                    "The cancellation notice remains readable without a tracked companion");
        }

        RoaStudy reopenedStudy() {
            // Exercise native attachment serialization on a fresh player object with the original profile.
            var saved = owner.saveWithoutId(new CompoundTag());
            var clone = new ServerPlayer(world.getServer(), world, owner.getGameProfile(), ClientInformation.createDefault());
            try {
                clone.load(saved);
                h.assertTrue(clone.getUUID().equals(owner.getUUID()) && RoaStory.read(clone).equals(RoaStory.read(owner))
                        && !RoaEvent.attending(clone) && !NpcDialogues.reading(clone), "Only durable receipts survive load");
                return RoaStudy.read(clone);
            } finally {
                // PlayerList caches the advancement tracker per profile; restore its bound recipient.
                clone.getAdvancements().setPlayer(owner);
            }
        }

        @Override public void close() {
            try {
                if (event != null) event.end(false);
            } finally {
                if (eris != null) eris.discard();
                if (guide != null) guide.discard();
                if (owner != null) owner.close();
                if (previousEnvironment == null) admitted.remove(generator);
                else admitted.put(generator, previousEnvironment);
                world.getDataStorage().set(BuenaVillageData.NAME, previousVillage);
                world.getDataStorage().set(ERA_NAME, previousEra);
            }
        }
    }

    private SundayArrivalGameTests() {}
}
