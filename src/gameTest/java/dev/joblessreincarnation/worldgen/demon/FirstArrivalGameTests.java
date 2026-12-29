package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.FirstArrival.Stage;
import dev.joblessreincarnation.worldgen.demon.FirstArrival.Store;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FirstArrivalGameTests {
    private static final long SEED = 945601272413284209L;

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void firstArrivalResumesEachStageFromDisk(GameTestHelper test) throws IOException {
        var fixture = Fixture.open(test);
        var first = fixture.reopen().recordCurtain(fixture.sealed(), fixture.departure());
        checkStage(test, first, Stage.DREAM_PENDING);
        test.assertValueEqual(fixture.reopen().read(), first, "Reload the curtain receipt from disk");
        checkStage(test, fixture.reopen().reconcileArrival(() -> {
            throw new AssertionError("Cannot settle the first arrival while its dream is pending");
        }), Stage.DREAM_PENDING);
        checkStage(test, fixture.reopen().recordDreamComplete(), Stage.DEPARTURE_PENDING);
        checkStage(test, fixture.reopen().read(), Stage.DEPARTURE_PENDING);
        checkStage(test, fixture.reopen().reconcileArrival(fixture::readPass), Stage.DEPARTURE_PENDING);

        var intent = fixture.outbound();
        fixture.publishPass(null, intent);
        checkStage(test, fixture.reopen().reconcileArrival(fixture::readPass), Stage.DEPARTURE_PENDING);
        fixture.publishPass(intent, intent.arrive());
        var voyageBytes = Files.readAllBytes(fixture.voyageFile());
        // The voyage receipt may reach disk just before the server stops.
        checkStage(test, fixture.reopen().read(), Stage.DEPARTURE_PENDING);
        checkStage(test, fixture.reopen().reconcileArrival(fixture::readPass), Stage.ARRIVED);
        checkStage(test, fixture.reopen().read(), Stage.ARRIVED);
        test.assertTrue(Arrays.equals(voyageBytes, Files.readAllBytes(fixture.voyageFile())),
                "Reconciliation did not modify the outbound receipt");
        var checkpointBytes = Files.readAllBytes(fixture.checkpointFile());
        checkStage(test, fixture.reopen().recordCurtain(fixture.sealed(), fixture.departure()), Stage.ARRIVED);
        checkStage(test, fixture.reopen().recordDreamComplete(), Stage.ARRIVED);
        checkStage(test, fixture.reopen().reconcileArrival(() -> {
            throw new AssertionError("A settled checkpoint does not require a second receipt");
        }), Stage.ARRIVED);
        test.assertTrue(Arrays.equals(checkpointBytes, Files.readAllBytes(fixture.checkpointFile())),
                "Replayed callbacks left the final checkpoint bytes unchanged");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void oldOpenSaveDoesNotInferAnExperienceForItsFirstTraveller(GameTestHelper test) throws IOException {
        var fixture = Fixture.open(test);
        fixture.publishPass(null, fixture.outbound().arrive());
        test.assertTrue(fixture.reopen().read() == null, "A historical roster is not a curtain receipt");
        test.assertTrue(fixture.reopen().reconcileArrival(() -> {
            throw new AssertionError("Do not read the travel receipt to infer personal scenes in an old save");
        }) == null, "A historical first visit is not evidence of the dream");
        refuses(test, () -> fixture.reopen().recordDreamComplete(), "An absent curtain cannot be skipped");
        test.assertTrue(Files.notExists(fixture.checkpointFile()), "An old save did not get a new checkpoint");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void curtainRequiresTheExactCommittedOpeningAndItsPlayer(GameTestHelper test) throws IOException {
        var fixture = Fixture.open(test);
        var opened = fixture.reopen().opened();
        var batch = fixture.departure();
        var other = UUID.randomUUID();
        var outsider = new Store(fixture.data(), opened, other);

        refuses(test, () -> outsider.recordCurtain(fixture.sealed(), batch), "A player outside this roster was accepted");
        refuses(test, () -> fixture.reopen().recordCurtain(opened, batch), "An already open origin was accepted");
        var otherWorld = new DemonLedger.Snapshot(identity(UUID.randomUUID()), opened.atlas(), null);
        refuses(test, () -> fixture.reopen().recordCurtain(otherWorld, batch), "A different same-seed world was accepted");
        var altered = new DemonLedger.Departure(batch.id(), batch.witness(), batch.forced(),
                List.of(fixture.player(), other), batch.landing());
        refuses(test, () -> fixture.reopen().recordCurtain(fixture.sealed(), altered),
                "The right departure id with a different roster was accepted");
        var uncommitted = new DemonLedger.Departure(UUID.randomUUID(), batch.witness(), batch.forced(),
                batch.roster(), batch.landing());
        refuses(test, () -> fixture.reopen().recordCurtain(fixture.sealed(), uncommitted),
                "An unpublished batch was accepted");

        var ledgerPath = fixture.data().resolve(DemonLedger.FILE);
        var differentDisk = new DemonLedger.Snapshot(opened.identity(), opened.atlas(), altered);
        DemonLedger.publish(ledgerPath, opened.save(), differentDisk.save());
        var stale = new Store(fixture.data(), opened, fixture.player());
        refuses(test, () -> stale.recordCurtain(fixture.sealed(), batch),
                "An in-memory opening that differed from the durable ledger was accepted");
        test.assertTrue(Files.notExists(fixture.checkpointFile()) && outsider.read() == null,
                "Rejected callbacks did not create checkpoints");
        test.assertValueEqual(DemonLedger.read(ledgerPath), differentDisk.save(), "The ledger bytes were left in place");
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void onlyThisTravellersFirstVisitCanCompleteTheCheckpoint(GameTestHelper test) throws IOException {
        var fixture = Fixture.open(test);
        fixture.reopen().recordCurtain(fixture.sealed(), fixture.departure());
        fixture.reopen().recordDreamComplete();
        var intent = fixture.outbound();
        var home = intent.from();
        var rescued = intent.retry(home, home, true).arrive();
        fixture.publishPass(null, rescued);
        checkStage(test, fixture.reopen().reconcileArrival(fixture::readPass), Stage.DEPARTURE_PENDING);

        var opened = fixture.reopen().opened();
        var foreign = VoyagePass.intent(opened, UUID.randomUUID(), null, home, intent.to(), true).arrive();
        refuses(test, () -> fixture.reopen().reconcileArrival(() -> foreign),
                "A different player's real arrival must not finish this player's checkpoint");
        checkStage(test, fixture.reopen().read(), Stage.DEPARTURE_PENDING);
        test.succeed();
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void invalidOrForeignCheckpointIsPreserved(GameTestHelper test) throws IOException {
        var fixture = Fixture.open(test);
        fixture.reopen().recordCurtain(fixture.sealed(), fixture.departure());
        var file = fixture.checkpointFile();
        var valid = DemonLedger.read(file);
        var onDisk = valid;
        for (String key : List.of("world", "batch", "player", "format", "stage")) {
            var wrong = valid.copy();
            switch (key) {
                case "format" -> wrong.putInt("format", 2);
                case "stage" -> wrong.putString("stage", "OTHER");
                default -> wrong.putUUID(key, UUID.randomUUID());
            }
            DemonLedger.publish(file, onDisk, wrong);
            onDisk = wrong;
            verifyPreserved(test, fixture, key);
        }
        Files.write(file, new byte[]{0, 1, 2, 3});
        verifyPreserved(test, fixture, "truncated file");
        test.succeed();
    }

    private static void verifyPreserved(GameTestHelper test, Fixture fixture, String reason) throws IOException {
        var bytes = Files.readAllBytes(fixture.checkpointFile());
        refuses(test, () -> fixture.reopen().read(), "Unreadable checkpoint was treated as missing: " + reason);
        refuses(test, () -> fixture.reopen().recordCurtain(fixture.sealed(), fixture.departure()),
                "An explicit opening replaced an unreadable checkpoint: " + reason);
        refuses(test, () -> fixture.reopen().recordDreamComplete(), "Dream write replaced a bad record: " + reason);
        refuses(test, () -> fixture.reopen().reconcileArrival(fixture::readPass),
                "Arrival recovery replaced a bad record: " + reason);
        test.assertTrue(Arrays.equals(bytes, Files.readAllBytes(fixture.checkpointFile())),
                "Original checkpoint bytes were preserved: " + reason);
    }

    private static void checkStage(GameTestHelper test, FirstArrival arrival, Stage stage) {
        test.assertTrue(arrival != null && arrival.stage() == stage, "Expected " + stage + ", received " + arrival);
    }

    @FunctionalInterface
    private interface IoOperation {
        void run() throws IOException;
    }

    private static void refuses(GameTestHelper test, IoOperation operation, String reason) {
        try {
            operation.run();
        } catch (IOException expected) {
            return;
        }
        test.fail(reason);
    }

    private static DemonLedger.Identity identity(UUID world) {
        return new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
    }

    @GameTest(template = "empty", batch = "demonFirstArrival")
    public static void publishedAudienceRecoversOnlyTheExactInterruptedChapter(GameTestHelper test) throws IOException {
        var data = Files.createTempDirectory(test.getLevel().getServer().getWorldPath(LevelResource.ROOT), "chapter-gap-")
                .resolve("data");
        var path = data.resolve(DemonLedger.FILE);
        var identity = identity(UUID.randomUUID());
        var atlas = new DemonAtlas(SEED);
        var before = DemonLedger.write(path, null, new DemonLedger.Snapshot(identity, atlas, null));
        UUID viewer = UUID.randomUUID(), guest = UUID.randomUUID(), late = UUID.randomUUID();
        var camp = atlas.marks().getFirst();
        var landing = new BlockPos(camp.x(), 75, camp.z());
        var abandoned = new DemonLedger.Departure(UUID.randomUUID(), viewer, false, List.of(viewer, late), landing);
        FirstArrival.stage(data, before, abandoned);
        test.assertFalse(DemonLedger.parse(DemonLedger.read(path), identity).open(), "Prewriting a roster cannot open the world");
        var committed = new DemonLedger.Departure(UUID.randomUUID(), viewer, false, List.of(viewer, guest), landing);
        FirstArrival.stage(data, before, committed);
        var opened = DemonLedger.write(path, before, new DemonLedger.Snapshot(identity, atlas, committed));
        // Simulate the crash after the global commit and before any personal records were written.
        for (var owner : List.of(viewer, guest)) {
            var reopened = new Store(data, DemonLedger.parse(DemonLedger.read(path), identity), owner);
            checkStage(test, reopened.read(), Stage.DREAM_PENDING);
            checkStage(test, reopened.recordDreamComplete(), Stage.DEPARTURE_PENDING);
            checkStage(test, new Store(data, opened, owner).read(), Stage.DEPARTURE_PENDING);
        }
        test.assertTrue(new Store(data, opened, late).read() == null, "Another batch's attendance cannot become this dream");
        refuses(test, () -> FirstArrival.stage(data, before, abandoned), "Stale preparation after OPEN");
        test.succeed();
    }

    private record Fixture(Path data, UUID player, DemonLedger.Snapshot sealed, DemonLedger.Departure departure) {
        static Fixture open(GameTestHelper test) throws IOException {
            var root = test.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            var data = Files.createTempDirectory(root, "first-arrival-check-").resolve("data");
            var path = data.resolve(DemonLedger.FILE);
            var identity = identity(UUID.randomUUID());
            var atlas = new DemonAtlas(SEED);
            var sealed = DemonLedger.write(path, null, new DemonLedger.Snapshot(identity, atlas, null));
            // Offline-profile UUIDs are valid player identities too.
            var player = UUID.nameUUIDFromBytes(identity.world().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var camp = atlas.marks().getFirst();
            var departure = new DemonLedger.Departure(UUID.randomUUID(), player, false,
                    List.of(player), new BlockPos(camp.x(), 75, camp.z()));
            DemonLedger.write(path, sealed, new DemonLedger.Snapshot(identity, atlas, departure));
            return new Fixture(data, player, sealed, departure);
        }

        Store reopen() throws IOException {
            var opened = DemonLedger.parse(DemonLedger.read(data.resolve(DemonLedger.FILE)), sealed.identity());
            return new Store(data, opened, player);
        }

        Path checkpointFile() {
            return data.resolve("jobless_first_arrival").resolve(player + ".dat");
        }

        Path voyageFile() {
            return data.resolve("jobless_voyage").resolve(player + ".dat");
        }

        VoyagePass outbound() throws IOException {
            var opened = reopen().opened();
            var home = VoyagePass.Place.at(opened.identity().home(), 0);
            var camp = VoyagePass.Place.at(departure.landing(), 0);
            return VoyagePass.intent(opened, player, null, home, camp, true);
        }

        VoyagePass readPass() throws IOException {
            var path = voyageFile();
            return Files.notExists(path) ? null : VoyagePass.parse(DemonLedger.read(path), reopen().opened(), player);
        }

        void publishPass(VoyagePass previous, VoyagePass next) throws IOException {
            DemonLedger.publish(voyageFile(), previous == null ? null : previous.save(), next.save());
        }
    }
}
