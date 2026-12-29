package dev.joblessreincarnation.worldgen.demon;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Recovery;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Spot;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Stage;
import dev.joblessreincarnation.worldgen.demon.ChapterOrigin.Store;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.Journal;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.Kind;
import dev.joblessreincarnation.worldgen.demon.ChapterReturnService.Proof;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JoblessReincarnation.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChapterReturnGameTests {
    private static final long SEED = 945601272413284209L;
    private static final Spot HOME = new Spot(Level.NETHER, new Vec3(36.5, 64, -82.5), -18, 20);
    private static final Spot FIELD = new Spot(Level.OVERWORLD, new Vec3(86.5, 71, -595.5), 180, 0);
    private static final Spot CAMP = new Spot(Level.OVERWORLD, new Vec3(4312.5, 76, 40008.5), 90, 0);

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void chapterReturnOfflineCanceledSurvivesLaterOpening(GameTestHelper h) throws IOException {
        for (boolean ack : new boolean[]{false, true}) {
            var f = Fixture.create(h);
            var old = f.prepare(ack);
            var later = f.open(UUID.randomUUID(), UUID.randomUUID());
            refuses(h, later::read);
            var journal = new Journal(f.sealed());
            h.assertTrue(journal.cancel(old) && journal.cancel(old), "An offline cancellation was not durable");
            var restored = later.read();
            h.assertTrue(restored.classify(FIELD) == Recovery.AT_FIELD, "No recovery from the old field");
            var pending = restored.changed(Stage.RETURNING, FIELD, HOME);
            later.write(restored, pending);
            var reopened = new Journal(later);
            var proof = reopened.start(pending, reopened.load(pending), null);
            h.assertTrue(proof.camp() == null && proof.kind() == Kind.ROLLBACK
                    && proof.matches(later.read()), "Canceled player accidentally got first travel");
            later.write(pending, pending.changed(Stage.HOME, FIELD, HOME));
            h.assertFalse(later.read().pending(), "Rollback did not settle after another group's OPEN");
            h.assertTrue(Files.notExists(f.passFile()), "Rollback produced camp rewards or a voyage pass");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void chapterReturnUnmovedAfterNewOpeningNeverTravels(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var old = f.prepare(false);
        var s = f.sealed();
        new Journal(s).cancel(old);
        var later = f.open(UUID.randomUUID(), UUID.randomUUID());
        var pending = later.read();
        h.assertTrue(pending.classify(HOME) == Recovery.UNMOVED, "Original dimension was lost");
        later.write(pending, pending.changed(Stage.HOME, null, null));
        h.assertTrue(!later.read().pending() && later.read().target() == null, "Unmoved cancellation needed a trip");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void chapterReturnRejectForeignSourceAndWorld(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var old = f.prepare(true);
        var s = f.sealed();
        new Journal(s).cancel(old);
        var path = s.file();
        var tag = DemonLedger.read(path);
        var corrupted = tag.copy();
        corrupted.getCompound("source").putDouble("x", HOME.feet().x + 1);
        DemonLedger.publish(path, tag, corrupted);
        var unchanged = Files.readAllBytes(path);
        refuses(h, s::read);
        refuses(h, () -> f.open(UUID.randomUUID(), UUID.randomUUID()).read());
        var sameSeed = new Fixture(f.data, UUID.randomUUID(), f.batch, f.player);
        refuses(h, () -> sameSeed.sealed().read());
        h.assertTrue(Arrays.equals(unchanged, Files.readAllBytes(path)), "Foreign origin was silently repaired");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void chapterReturnFirstVoyageOperationAndPartialCommit(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var r = f.prepare(true);
        var opened = f.open(f.batch, f.player);
        var j = new Journal(opened);
        h.assertFalse(j.cancel(r), "An OPEN player can never be rolled back");
        var pass = f.outbound(opened).arrive();
        DemonLedger.publish(f.passFile(), null, pass.save());
        h.assertTrue(ChapterReturnService.eligiblePass(opened, r, pass), "Valid arrival refused");
        h.assertFalse(ChapterReturnService.eligiblePass(opened, r, f.outbound(opened)), "Unconfirmed outward trip accepted");
        var pending = r.changed(Stage.RETURNING, CAMP, HOME);
        opened.write(r, pending);
        var first = j.start(pending, j.load(pending), pass);
        h.assertTrue(ChapterReturnService.retryHere(pending, first, CAMP), "Real source not recognized");
        h.assertFalse(ChapterReturnService.retryHere(pending, first, FIELD), "Unrelated spot could trigger a trip");
        refuses(h, () -> j.start(pending, first, f.outbound(opened).arrive()));
        var next = j.start(pending, first, pass);
        h.assertFalse(first.operation().equals(next.operation()), "A delayed operation can settle a newer return");
        refuses(h, () -> j.write(pending, first, new Proof(Kind.DONE, first.operation(), pass, CAMP, HOME)));
        var done = pending.changed(Stage.HOME, CAMP, HOME);
        opened.write(pending, done);
        h.assertFalse(ChapterReturnService.mayDock(opened), "Do not overwrite the pass before the return journal seals");
        var afterRestart = new Journal(f.open(f.batch, f.player)).load(done);
        h.assertTrue(afterRestart.matches(done) && afterRestart.camp().equals(pass), "Lost pass across split commit");
        var settled = afterRestart.settled();
        h.assertTrue(settled.operation().equals(next.operation()) && settled.leg() == VoyagePass.Leg.HOME
                && settled.home().equals(pass.home()) && settled.from().equals(pass.from()) && settled.to().equals(pass.to()),
                "Cross-dimensional coordinates leaked into the overworld-only pass");
        DemonLedger.publish(f.passFile(), pass.save(), settled.save());
        var bytes = Files.readAllBytes(f.passFile());
        j.write(done, next, new Proof(Kind.DONE, next.operation(), pass, CAMP, HOME));
        h.assertTrue(j.load(done).kind() == Kind.DONE && Arrays.equals(bytes, Files.readAllBytes(f.passFile())),
                "Sealing return repeated an earlier write");
        refuses(h, () -> j.start(pending, first, pass));
        h.assertTrue(ChapterReturnService.mayDock(opened), "A sealed return permits a new island hop");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void remoteTripDoesNotReplaceTheChapterReturn(GameTestHelper h) throws IOException {
        var f = Fixture.create(h);
        var origin = f.prepare(true);
        var opened = f.open(f.batch, f.player);
        h.assertTrue(ChapterReturnService.mayDock(opened), "A gathered opening member may still dock");
        var first = f.outbound(opened).arrive();
        var atlas = opened.snapshot().atlas();
        var wild = atlas.wild(2,0).orElseThrow();
        var island = VoyagePass.Place.at(new BlockPos(wild.x(),85,wild.z()), 15);
        var next = VoyagePass.remote(opened.snapshot(), f.player, first, island,
                VoyageLanding.campSpots(atlas).getFirst()).arrive();
        DemonLedger.publish(f.passFile(), null, next.save());
        h.assertTrue(ChapterReturnService.eligiblePass(opened, origin, next) && next.home().equals(first.home())
                && next.from().equals(island), "Remote docking must keep the original chapter return usable");
        var journal = new Journal(opened);
        var pending = origin.changed(Stage.RETURNING, CAMP, HOME);
        opened.write(origin, pending);
        var proof = journal.start(pending, journal.load(pending), next);
        h.assertFalse(ChapterReturnService.mayDock(opened), "A second island attempt must not strand this return");
        h.assertTrue(proof.camp().equals(next) && proof.target().equals(HOME)
                && proof.settled().home().equals(first.home()), "The actual Nether departure remains authoritative");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "chapterReturn04")
    public static void chapterReturnExactVanillaAckOnly(GameTestHelper h) {
        record State(int jr$chapterTeleportId, boolean jr$chapterPending) implements ChapterReturnService.TeleportState {}
        h.assertTrue(ChapterReturnService.accepted(new State(31, false), 31, 103, 200), "Valid ACK refused");
        h.assertFalse(ChapterReturnService.accepted(new State(30, false), 31, 103, 200), "A stale ACK survived");
        h.assertFalse(ChapterReturnService.accepted(new State(32, false), 31, 103, 200), "Another trip consumed our ACK");
        h.assertFalse(ChapterReturnService.accepted(new State(31, true), 31, 103, 200), "Unaccepted teleport");
        h.assertFalse(ChapterReturnService.accepted(new State(31, false), 31, 200, 200), "Expired teleport accepted");
        h.succeed();
    }

    @FunctionalInterface private interface Attempt { void run() throws IOException; }
    private static void refuses(GameTestHelper h, Attempt attempt) throws IOException {
        try { attempt.run(); }
        catch (IOException expected) { return; }
        h.fail("Unverified return accepted");
    }

    private record Fixture(Path data, UUID world, UUID batch, UUID player) {
        static Fixture create(GameTestHelper h) throws IOException {
            var root = h.getLevel().getServer().getWorldPath(LevelResource.ROOT);
            var data = Files.createTempDirectory(root, "chapter-return-04-").resolve("data");
            return new Fixture(data, UUID.randomUUID(), UUID.randomUUID(),
                    UUID.nameUUIDFromBytes("offline04".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        ChapterOrigin prepare(boolean gathered) throws IOException {
            var r = new ChapterOrigin(world, batch, player, Stage.PREPARED, HOME, HOME, FIELD, null, null);
            sealed().write(null, r);
            if (!gathered) return r;
            var after = r.changed(Stage.GATHERED, null, null);
            sealed().write(r, after);
            return after;
        }
        Store sealed() { return new Store(data, snapshot(null), player); }
        Store open(UUID opening, UUID participant) {
            var mark = new DemonAtlas(SEED).marks().getFirst();
            var departure = new DemonLedger.Departure(opening, participant, false, List.of(participant),
                    new BlockPos(mark.x(), 75, mark.z()));
            return new Store(data, snapshot(departure), player);
        }
        DemonLedger.Snapshot snapshot(DemonLedger.Departure departure) {
            var id = new DemonLedger.Identity(world, SEED, new UUID(1, 2), 1, 33L,
                    new BlockPos(177, 72, -651), new BlockPos(88, 73, 352), 44L);
            return new DemonLedger.Snapshot(id, new DemonAtlas(SEED), departure);
        }
        Path passFile() { return data.resolve("jobless_voyage").resolve(player + ".dat"); }
        VoyagePass outbound(Store s) {
            return VoyagePass.intent(s.snapshot(), player, null, VoyagePass.Place.at(BlockPos.containing(FIELD.feet()), 180),
                    VoyagePass.Place.at(BlockPos.containing(CAMP.feet()), 90), true);
        }
    }
}
